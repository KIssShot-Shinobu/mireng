// Tes invarian sumber PaymentListener/Crypto/Health untuk kelompok D:
// (1) fingerprint dedupe hanya dicatat sesudah enqueue+save sukses,
// (2) antrean gagal dekripsi tidak ditimpa antrean kosong.
// Logika Android-nya tidak bisa jalan di node; tes ini mengunci urutan
// dan jalur gagal di sumber supaya regresi terlihat di CI node.
// Jalankan: node --test tests/
import { test } from "node:test";
import assert from "node:assert";
import { readFileSync } from "node:fs";

const read = (name) =>
  readFileSync(new URL(`../src/id/mireng/app/${name}`, import.meta.url), "utf8");
const listener = read("PaymentListener.java");
const crypto = read("Crypto.java");
const health = read("Health.java");
const main = read("MainActivity.java");

// Potongan method: dari penanda awal sampai penanda berikutnya.
function section(src, start, end) {
  const a = src.indexOf(start);
  assert.notEqual(a, -1, `penanda tidak ditemukan: ${start}`);
  const b = end ? src.indexOf(end, a + start.length) : src.length;
  assert.notEqual(b, -1, `penanda akhir tidak ditemukan: ${end}`);
  return src.slice(a, b);
}

test("fingerprint dicatat hanya sesudah send() sukses", () => {
  const posted = section(listener, "String fingerprint = sbn.getKey()",
    "private static boolean isDuplicate");
  const sendAt = posted.indexOf("String id = send(this, title, text, false, appId, amount)");
  const recordAt = posted.indexOf("recordSeen(p, fingerprint)");
  assert.ok(sendAt !== -1 && recordAt > sendAt,
    "recordSeen harus sesudah send()");
  assert.match(posted, /if \(id != null\) \{\s*recordSeen/);
  assert.match(posted, /fingerprint tidak "\s*\+\s*"dicatat/);
});

test("isDuplicate murni cek, tidak menulis seen", () => {
  const dup = section(listener, "private static boolean isDuplicate",
    "private static void recordSeen");
  assert.doesNotMatch(dup, /putString\(SEEN_KEY/);
  assert.doesNotMatch(dup, /\.commit\(\)/);
});

test("seen gagal dekripsi: tidak memblokir dan raw tidak ditimpa", () => {
  const loadSeen = section(listener, "private static JSONArray loadSeen",
    "@Override public void onListenerConnected");
  assert.match(loadSeen, /if \(raw == null && Crypto\.isEncrypted\(stored\)\) return null;/);
  const record = section(listener, "private static void recordSeen",
    "private static JSONArray loadSeen");
  assert.match(record, /if \(seen == null\) \{[\s\S]*?return;\s*\}/);
  // Penulisan seen hanya sesudah cek null di atas.
  assert.ok(record.indexOf("if (seen == null)")
    < record.indexOf("putString(SEEN_KEY"));
});

test("antrean gagal dekripsi bukan antrean kosong", () => {
  assert.doesNotMatch(listener, /if \(raw == null\) raw = "\[\]"/);
  const load = section(listener, "private static JSONArray loadQueue",
    "private static JSONArray quarantineAndReset");
  assert.match(load, /if \(raw == null && Crypto\.isEncrypted\(stored\)\) \{[\s\S]*?quarantineAndReset\(p, QUEUE_UNDECRYPTABLE_KEY, stored,/);
  assert.match(load, /quarantineAndReset\(p, QUEUE_CORRUPT_KEY, stored,/);
});

test("karantina ter-commit dulu, baru reset; gagal karantina = null", () => {
  const reset = section(listener, "private static JSONArray quarantineAndReset",
    "private static boolean quarantineRaw");
  assert.ok(reset.indexOf("quarantineRaw(p, baseKey, stored)")
    < reset.indexOf("saveQueue(p, new JSONArray())"),
    "reset antrean tidak boleh mendahului karantina");
  assert.match(reset, /if \(!quarantineRaw[\s\S]*?return null;/);
  const raw = section(listener, "private static boolean quarantineRaw",
    "private static JSONArray recoverQuarantinedQueue");
  assert.match(raw, /\.putString\(quarantineKey\(baseKey, slot\), stored\)/);
  assert.match(raw, /\.commit\(\)/);
  // Karantina lama berbeda tidak ditimpa: slot terisi dilewati.
  assert.match(raw, /if \(stored\.equals\(existing\)\) return true;/);
});

test("semua pemanggil loadQueue menangani null (tidak menimpa raw)", () => {
  const guards = listener.match(/if \(q == null\)/g) ?? [];
  // send, queueSnapshot, flushLoop, bumpAttempt, setLastError,
  // removeFromQueue; queueSize memakai ternary di bawah.
  assert.ok(guards.length >= 6, `guard null hanya ${guards.length}`);
  assert.match(listener, /return q == null \? 0 : q\.length\(\);/);
  assert.match(listener, /JSONArray remaining = drained \? loadQueue\(p\) : null;/);
});

test("pemulihan karantina: dedup id dan bersih sesudah simpan gabungan", () => {
  const recover = section(listener,
    "private static JSONArray recoverQuarantinedQueue",
    "private static boolean queueQuarantinePresentAfter");
  assert.match(recover, /!containsItem\(merged, item, hadNoId\) && !containsItem\(q, item, hadNoId\)/);
  assert.ok(recover.indexOf("saveQueue(p, merged)")
    < recover.indexOf("editor.remove(key)"),
    "karantina dibersihkan hanya sesudah gabungan tersimpan");
  assert.match(recover, /if \(!saveQueue\(p, merged\)\) \{[\s\S]*?return q;/);
});

test("peringatan karantina terlihat di health dan layar utama", () => {
  assert.match(health, /static void warnQueueUndecryptable/);
  assert.match(health, /queueQuarantinePresent\(ctx\)/);
  assert.match(health, /BELUM terkirim dan tidak dibuang/);
  assert.match(main, /dikarantina \(belum terkirim, tidak /);
  assert.match(listener, /Health\.warnQueueUndecryptable\(ctx\)/);
});

test("Crypto membedakan gagal dekripsi dari nilai kosong", () => {
  assert.match(crypto, /static boolean isEncrypted\(String stored\)/);
  assert.match(crypto, /Mengembalikan null HANYA bila nilai/);
});
