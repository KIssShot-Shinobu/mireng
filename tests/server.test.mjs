// Tes contoh server: HMAC wajib, tanpa fallback secret body.
// Jalankan: node --test tests/server.test.mjs
import { test, before, after } from "node:test";
import assert from "node:assert";
import { spawn } from "node:child_process";
import { createHmac } from "node:crypto";

const PORT = 18787;
const SECRET = "dummy-secret-untuk-tes";
let proc;

before(async () => {
  proc = spawn("node", ["examples/server.mjs"], {
    env: { ...process.env, WEBHOOK_SECRET: SECRET, PORT: String(PORT) },
    stdio: "ignore",
  });
  for (let i = 0; i < 50; i++) {
    try {
      await fetch(`http://127.0.0.1:${PORT}/`, { method: "GET" });
      return;
    } catch { await new Promise((r) => setTimeout(r, 100)); }
  }
  throw new Error("server contoh tidak naik");
});
after(() => proc.kill());

async function post(body, headers = {}) {
  const raw = JSON.stringify(body);
  const res = await fetch(`http://127.0.0.1:${PORT}/webhook`, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...headers },
    body: raw,
  });
  return res.status;
}
function signed(body, ts = Date.now()) {
  const raw = JSON.stringify(body);
  const sig = "sha256=" + createHmac("sha256", SECRET)
    .update(`${ts}.${raw}`).digest("hex");
  return { "X-Mireng-Timestamp": String(ts), "X-Mireng-Signature": sig };
}
const tes = { id: "tes-1", event_id: "tes-1", attempt: 1, ts: Date.now(),
  title: "Pembayaran QRIS statis diterima", text: "Rp 999.999.999 di Toko Contoh. (tes)" };

test("HMAC benar diterima", async () => {
  assert.equal(await post(tes, signed(tes)), 200);
});
test("secret body tanpa HMAC ditolak", async () => {
  assert.equal(await post({ ...tes, id: "tes-2", secret: SECRET }), 401);
});
test("HMAC salah ditolak", async () => {
  const h = signed(tes);
  h["X-Mireng-Signature"] = "sha256=" + "0".repeat(64);
  assert.equal(await post(tes, h), 401);
});
test("timestamp basi ditolak", async () => {
  assert.equal(await post(tes, signed(tes, Date.now() - 10 * 60 * 1000)), 401);
});
