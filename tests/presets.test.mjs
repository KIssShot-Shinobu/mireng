// Tes invarian preset multi-aplikasi (picker komersial):
// default hanya GoPay Merchant, label Beta jujur, package unik dan
// terdaftar di <queries>, listener memeriksa preset aktif + nominal,
// payload lama tidak hilang.
// Jalankan: node --test tests/*.test.mjs
import { test } from "node:test";
import assert from "node:assert";
import { readFileSync } from "node:fs";

const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const presets = read("../src/id/mireng/app/Presets.java");
const listener = read("../src/id/mireng/app/PaymentListener.java");
const main = read("../src/id/mireng/app/MainActivity.java");
const manifest = read("../AndroidManifest.xml");

// Ambil tiap entri preset: id, nama, kategori, package, verified.
const entries = [...presets.matchAll(
  /new Preset\("([^"]+)", "([^"]+)", (CAT_\w+),\s*\n?\s*"([^"]+)",[\s\S]*?,\s*(true|false),/g,
)].map((m) => ({ id: m[1], name: m[2], category: m[3], pkg: m[4],
  verified: m[5] === "true" }));

test("daftar preset terbaca dan tidak kosong", () => {
  assert.ok(entries.length >= 15, `preset hanya ${entries.length}`);
});

test("default hanya GoPay Merchant yang aktif", () => {
  assert.match(presets, /DEFAULT_ID = "gopay_merchant"/);
  assert.match(presets,
    /if \(saved == null\) return DEFAULT_ID\.equals\(id\);/);
});

test("package preset tidak kosong dan tidak duplikat", () => {
  const pkgs = entries.map((e) => e.pkg);
  assert.ok(pkgs.every((p) => p.length > 3 && p.includes(".")));
  assert.equal(new Set(pkgs).size, pkgs.length);
  const ids = entries.map((e) => e.id);
  assert.equal(new Set(ids).size, ids.length);
});

test("preset Terverifikasi hanya yang contohnya nyata; sisanya Beta", () => {
  const verified = entries.filter((e) => e.verified).map((e) => e.id);
  assert.deepEqual(verified.sort(), [
    "brimo", "dana", "gopay", "gopay_merchant", "livin", "ovo",
    "seabank", "wondr",
  ].sort());
  assert.match(presets, /return verified \? "Terverifikasi" : "Beta";/);
  // Peringatan ambang wondr wajib ada.
  assert.match(presets, /ambang nominal minimum/);
});

test("semua package preset terdaftar di <queries> manifest", () => {
  assert.doesNotMatch(manifest, /uses-permission[^>]*QUERY_ALL_PACKAGES/);
  for (const e of entries) {
    assert.ok(manifest.includes(`<package android:name="${e.pkg}" />`),
      `${e.pkg} belum di <queries>`);
  }
});

test("listener mencocokkan preset aktif + nominal, manual tetap jalan", () => {
  assert.match(listener,
    /Presets\.match\(p, sbn\.getPackageName\(\), haystack\)/);
  assert.match(presets, /if \(preset == null \|\| !isEnabled\(p, preset\.id\)\) return null;/);
  assert.match(presets, /if \(parseAmount\(haystack\) <= 0\) return null;/);
  assert.match(listener, /if \(!Presets\.manualEnabled\(p\)\) return;/);
  // Kata negatif promo/gagal/pencairan wajib menyaring preset.
  assert.match(presets, /"gagal", "promo", "cashback", "pencairan"/);
});

test("payload lama tetap ada, app/amount hanya tambahan", () => {
  for (const field of ["id", "event_id", "attempt", "ts", "title", "text"]) {
    assert.match(listener, new RegExp(`\\.put\\("${field}"`));
  }
  assert.match(listener, /body\.put\("app", item\.optString\("app"\)\)/);
  assert.match(listener, /body\.put\("amount", item\.optLong\("amount"\)\)/);
});

test("parser nominal menangani desimal ,00 dan ribuan titik", () => {
  assert.match(presets, /decimals\.length\(\) == 2/);
  assert.match(presets, /raw = raw\.replace\("\.", ""\);/);
});

test("picker: opt-in per aplikasi, disclosure jujur, menu 5 tab", () => {
  assert.match(main, /Presets\.setEnabled\(p, preset\.id, isChecked\)/);
  assert.match(main, /Android memberi Mireng akses/);
  assert.match(main, /tidak pernah meminta PIN\/OTP/);
  for (const tab of ["Beranda", "Aplikasi", "Riwayat", "Webhook", "Atur"]) {
    assert.ok(main.includes(`"${tab}"`), `tab ${tab} hilang`);
  }
  // Fungsi lama tidak boleh hilang.
  for (const label of ["Kirim Tes ke Webhook", "Lihat Riwayat Pengiriman",
      "Sambung Ulang Listener", "Kirim Ulang Antrean",
      "Hapus Karantina Antrean Rusak"]) {
    assert.ok(main.includes(label), `${label} hilang`);
  }
});
