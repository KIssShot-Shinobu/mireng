// Tes KeywordMatcher (Java murni, tanpa Android) lewat javac+java.
// Kasus utamanya: pembayaran Tagihan QRIS/invoice GoPay Merchant
// yang frasa notifikasinya bukan "Pembayaran QRIS" persis — dulu
// terlewat diam-diam walau uangnya masuk.
// Jalankan: node --test tests/
import { test } from "node:test";
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const root = new URL("..", import.meta.url).pathname;

test("KeywordMatcher: tagihan QRIS tertangkap, promo/OTP tidak", () => {
  const out = mkdtempSync(join(tmpdir(), "mireng-km-"));
  execFileSync("javac", [
    "-encoding", "UTF-8", "-d", out,
    join(root, "src/id/mireng/app/KeywordMatcher.java"),
    join(root, "tests/KeywordMatcherTest.java"),
  ], { stdio: "pipe" });
  const stdout = execFileSync("java",
    ["-cp", out, "id.mireng.app.KeywordMatcherTest"],
    { encoding: "utf8" });
  assert.match(stdout, /KeywordMatcherTest OK/);
});

test("listener memakai KeywordMatcher, bukan contains frasa persis", () => {
  const listener = readFileSync(
    join(root, "src/id/mireng/app/PaymentListener.java"), "utf8");
  assert.match(listener, /KeywordMatcher\.matches\(keyword, haystack\)/);
  assert.doesNotMatch(listener,
    /haystack\.contains\(keyword\.trim\(\)\.toLowerCase/);
});
