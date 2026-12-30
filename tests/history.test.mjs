import { test } from "node:test";
import assert from "node:assert";
import { readFileSync } from "node:fs";
const read=(n)=>readFileSync(new URL(`../src/id/mireng/app/${n}`,import.meta.url),"utf8");
const history=read("History.java"), health=read("Health.java"),
  ui=read("HistoryActivity.java"), main=read("MainActivity.java");
const manifest=readFileSync(new URL("../AndroidManifest.xml",import.meta.url),"utf8");
test("hook riwayat di recordWebhookAttempt",()=>{
  assert.match(health,/History\.record\(ctx, eventId, code, error\)/);});
test("riwayat terenkripsi maks 500 tanpa secret/url",()=>{
  assert.match(history,/MAX_ENTRIES = 500/);
  assert.match(history,/Crypto\.encrypt\(history\.toString\(\)\)/);
  assert.doesNotMatch(history,/putString\("url"|secretValue/);});
test("filter status cari tanggal",()=>{
  for(const s of ["STATUS_SUKSES","STATUS_GAGAL","STATUS_ANTRE","RANGE_HARI_INI","RANGE_7_HARI"])
    assert.ok(history.includes(s),s);
  assert.match(history,/optString\("id"\)/);});
test("UI mockup: default Sukses+Hari ini, chip, detail",()=>{
  assert.match(ui,/status = History\.STATUS_SUKSES/);
  assert.match(ui,/range = History\.RANGE_HARI_INI/);
  assert.match(ui,/Riwayat Pengiriman/);
  assert.match(ui,/setOnClickListener\(v -> detail/);
  assert.match(ui,/Menampilkan /);});
test("masuk dari layar utama + manifest",()=>{
  assert.match(main,/Lihat Riwayat Pengiriman/);
  assert.match(manifest,/HistoryActivity/);});
