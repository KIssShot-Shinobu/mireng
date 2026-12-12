// Contoh penerima webhook Mireng (Node.js, tanpa dependency).
//
//   WEBHOOK_SECRET=secret-acak-panjang node examples/server.mjs
//
// Mireng mengirim POST JSON: { title, text, secret }
// Contoh text: "Rp 1.037 di Toko Contoh."
//
// Teks berpenanda "(tes)" (tombol tes Mireng, nominal Rp 999.999.999)
// BUKAN pembayaran: contoh ini mencatatnya sebagai tes, membalas 200
// supaya Mireng tidak retry, dan tidak menganggapnya pembayaran.
// Server aslimu juga wajib mengabaikan penanda "(tes)" seperti itu.
//
// Di aplikasi aslimu, setelah secret cocok dan nominal terbaca,
// cocokkan nominal itu dengan order yang masih pending (mis. nominal
// unik Rp1.000 + kode), tandai lunas SEKALI saja (idempoten: notifikasi
// yang sama bisa terkirim ulang), lalu balas 200.
import { createServer } from "node:http";
import { timingSafeEqual } from "node:crypto";

const SECRET = process.env.WEBHOOK_SECRET;
if (!SECRET) { console.error("Set WEBHOOK_SECRET dulu."); process.exit(1); }
const PORT = Number(process.env.PORT || 8787);

function secretCocok(dikirim) {
  const a = Buffer.from(String(dikirim ?? ""));
  const b = Buffer.from(SECRET);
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
    if (!secretCocok(body.secret)) { res.writeHead(401).end(); return; }

    const text = String(body.text ?? "");
    if (text.includes("(tes)")) {
      // Tombol tes Mireng: catat saja, balas 200, JANGAN dianggap
      // pembayaran / jangan cocokkan dengan order mana pun.
      console.log("Tes webhook diterima (diabaikan, bukan pembayaran):",
        { title: body.title, text: body.text });
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ ok: true, test: true, nominal: null }));
      return;
    }

    // Nominal ribuan boleh berpisah titik (Rp1.037) atau koma (Rp1,037).
    const m = text.match(/Rp\s*(\d{1,3}(?:[.,]\d{3})+|\d+)/);
    const nominal = m ? Number(m[1].replaceAll(".", "").replaceAll(",", "")) : null;
    if (nominal === null) {
      // Tetap balas 200 di bawah (Mireng tidak akan retry), tapi jangan
      // diam: pembayaran ini tidak akan cocok dengan order mana pun.
      console.warn("PERINGATAN: nominal tidak terbaca dari teks notifikasi!",
        { title: body.title, text: body.text });
    }
    console.log("Pembayaran masuk:", { title: body.title, text: body.text, nominal });

    // TODO: cocokkan `nominal` dengan order pending di database-mu,
    // tandai lunas secara idempoten di sini.

    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ ok: true, nominal }));
  });
}).listen(PORT, () => console.log(`Webhook Mireng dengar di :${PORT}`));
