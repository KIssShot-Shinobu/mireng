// Contoh penerima webhook Mireng (Node.js, tanpa dependency).
//
//   WEBHOOK_SECRET=secret-acak-panjang node examples/server.mjs
//
// Mireng mengirim POST JSON: { id, event_id, attempt, ts, title, text,
// app?, amount? } — app = id preset aplikasi pembayaran (mis.
// "gopay_merchant", "dana", "manual"), amount = nominal terparse di HP.
// Secret TIDAK ada di body (sejak 0.2.0); keaslian hanya header HMAC.
// Contoh text: "Rp 1.037 di Toko Contoh."
// "id" adalah UUID per notifikasi dan "ts" waktu notifikasi masuk
// antrean Mireng (epoch ms). Keduanya tambahan: payload lama tanpa
// id/ts tetap diterima contoh ini.
//
// Teks berpenanda "(tes)" (tombol tes Mireng, nominal Rp 999.999.999)
// BUKAN pembayaran: contoh ini mencatatnya sebagai tes, membalas 200
// supaya Mireng tidak retry, dan tidak menganggapnya pembayaran.
// Server aslimu juga wajib mengabaikan penanda "(tes)" seperti itu.
//
// Mireng menyimpan notifikasi di antrean persisten dan mengirim ulang
// sampai server membalas 2xx, jadi POST yang sama BISA sampai lebih
// dari sekali (mis. server memproses lalu koneksi putus sebelum balasan
// sampai). Karena itu server wajib menolak duplikat berdasarkan "id"
// DAN menandai order lunas secara idempoten.
//
// Di aplikasi aslimu, setelah secret cocok dan id belum pernah
// diproses, cocokkan nominal dengan order yang masih pending (mis.
// nominal unik Rp1.000 + kode), tandai lunas SEKALI saja, dan simpan
// id-nya BERSAMAAN/SETELAH pelunasan berhasil — jangan catat id
// sebelum pemrosesan: bila pemrosesan gagal, retry Mireng harus
// diproses ulang, bukan dibalas duplicate. Baru setelah itu balas 200.
import { createServer } from "node:http";
import { createHmac, timingSafeEqual } from "node:crypto";

const SECRET = process.env.WEBHOOK_SECRET;
if (!SECRET) { console.error("Set WEBHOOK_SECRET dulu."); process.exit(1); }
const PORT = Number(process.env.PORT || 8787);

// Id yang sudah diproses, untuk menolak pengiriman ulang dari antrean
// Mireng. Contoh ini menyimpannya di memori (hilang saat restart dan
// dibatasi 10.000 id tertua dibuang); di production simpan id di
// database bersama status order-nya, dalam satu transaksi, supaya
// dedup tetap berlaku setelah server restart.
const idSudahDiproses = new Set();
const MAKS_ID_INGAT = 10000;

// Tanda tangan HMAC Mireng WAJIB: header X-Mireng-Timestamp (epoch ms
// saat percobaan kirim) dan X-Mireng-Signature: sha256=<hex
// HMAC-SHA256(secret, timestamp + "." + body mentah)>. Timestamp lebih
// tua dari 5 menit ditolak supaya request lama tidak bisa di-replay.
// Tanpa header tanda tangan = ditolak 401, tidak ada fallback secret
// di body (dihapus di 0.2.0; server lama harus pindah ke HMAC dulu).
const MAKS_UMUR_MS = 5 * 60 * 1000;
function tandaTanganCocok(req, raw) {
  const sig = req.headers["x-mireng-signature"];
  if (sig === undefined) return false; // HMAC wajib, tanpa fallback
  const ts = Number(req.headers["x-mireng-timestamp"]);
  if (!Number.isFinite(ts) || Math.abs(Date.now() - ts) > MAKS_UMUR_MS) return false;
  const harap = "sha256=" + createHmac("sha256", SECRET)
    .update(`${req.headers["x-mireng-timestamp"]}.${raw}`).digest("hex");
  const a = Buffer.from(String(sig));
  const b = Buffer.from(harap);
  return a.length === b.length && timingSafeEqual(a, b);
}

createServer((req, res) => {
  if (req.method !== "POST") { res.writeHead(405).end(); return; }
  let raw = "";
  let terlaluBesar = false;
  req.on("error", () => { if (!res.headersSent) res.writeHead(400).end(); });
  req.on("data", (c) => {
    if (terlaluBesar) return; // buang sisanya, jangan ditumpuk di memori
    raw += c;
    if (raw.length > 16384) { terlaluBesar = true; raw = ""; }
  });
  req.on("end", () => {
    // 413 (bukan putus koneksi) supaya Mireng tidak retry payload yang
    // tidak akan pernah diterima.
    if (terlaluBesar) { res.writeHead(413).end(); return; }
    let body;
    try { body = JSON.parse(raw); } catch { res.writeHead(400).end(); return; }
    if (!body || typeof body !== "object" || Array.isArray(body)) {
      res.writeHead(400).end(); return;
    }
    if (!tandaTanganCocok(req, raw)) { res.writeHead(401).end(); return; }

    // Dedup berdasarkan id antrean Mireng. Payload lama tanpa id (atau
    // id bukan string wajar) tetap diterima seperti sebelumnya.
    const rawId = typeof body.event_id === "string" ? body.event_id : body.id;
    const id = typeof rawId === "string" && rawId.length > 0 && rawId.length <= 128
      ? rawId : null;
    const attempt = Number.isInteger(body.attempt) ? body.attempt : null;
    if (id !== null && idSudahDiproses.has(id)) {
      console.log("Duplikat diabaikan (id sudah diproses):", { id, text: body.text });
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: true, duplicate: true, nominal: null }));
      return;
    }
    // PENTING: id dicatat SETELAH pemrosesan berhasil (lihat
    // catatId() di bawah), bukan di sini. Mencatatnya sebelum
    // pelunasan berarti kegagalan pemrosesan (DB error, order tidak
    // ketemu) membuat retry Mireng dibalas duplicate:true dan item
    // dihapus dari antrean padahal order belum pernah lunas.
    // Handler ini sinkron penuh (tanpa await setelah body terbaca),
    // jadi pencatatan di akhir tetap atomik terhadap duplikat
    // bersamaan di Node.
    const catatId = () => {
      if (id === null) return;
      idSudahDiproses.add(id);
      if (idSudahDiproses.size > MAKS_ID_INGAT) {
        // Set menjaga urutan masuk: buang yang tertua.
        idSudahDiproses.delete(idSudahDiproses.values().next().value);
      }
    };

    const text = String(body.text ?? "");
    if (text.includes("(tes)")) {
      // Tombol tes Mireng: catat saja, balas 200, JANGAN dianggap
      // pembayaran / jangan cocokkan dengan order mana pun.
      console.log("Tes webhook diterima (diabaikan, bukan pembayaran):",
        { title: body.title, text: body.text });
      catatId();
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: true, test: true, nominal: null }));
      return;
    }

    // Nominal ribuan boleh berpisah titik (Rp1.037) atau koma (Rp1,037).
    const m = text.match(/Rp\s*(\d{1,3}(?:[.,]\d{3})+|\d+)/);
    const dariTeks = m ? Number(m[1].replaceAll(".", "").replaceAll(",", "")) : null;
    // amount dari Mireng (preset) didahulukan; teks tetap cadangan.
    // Nominal bisa bersih setelah MDR: beri toleransi saat mencocokkan.
    const nominal = Number.isFinite(body.amount) && body.amount > 0
      ? body.amount : dariTeks;
    if (nominal === null) {
      // Tetap balas 200 di bawah (Mireng tidak akan retry), tapi jangan
      // diam: pembayaran ini tidak akan cocok dengan order mana pun.
      console.warn("PERINGATAN: nominal tidak terbaca dari teks notifikasi!",
        { title: body.title, text: body.text });
    }
    console.log("Pembayaran masuk:", { app: body.app ?? null, title: body.title, text: body.text, nominal, attempt });

    // TODO: cocokkan `nominal` dengan order pending di database-mu,
    // tandai lunas secara idempoten di sini. Di production, simpan
    // `id` bersamaan dengan penandaan lunas itu (satu transaksi)
    // menggantikan Set in-memory di atas. Bila pemrosesanmu bisa
    // gagal, balas 5xx dan JANGAN catat id-nya: Mireng akan
    // mengirim ulang item yang sama untuk diproses lagi.

    catatId(); // setelah pemrosesan berhasil, sebelum balas 200
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ ok: true, nominal }));
  });
}).listen(PORT, () => console.log(`Webhook Mireng dengar di :${PORT}`));
