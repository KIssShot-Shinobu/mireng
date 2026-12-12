# Changelog

## 1.0.0 — 2026-12-12

- Rilis open source pertama sebagai **Mireng**.
- Mendengarkan notifikasi GoPay Merchant berisi "Pembayaran QRIS"
  (package dan kata kunci bisa diganti) dan meneruskannya sebagai
  POST JSON `{title, text, secret}` ke webhook, retry 3x.
- Layar konfigurasi: URL webhook, secret, package, kata kunci,
  tombol akses notifikasi, izin latar belakang, dan kirim tes.
- Build tanpa Gradle (`build.sh`) + GitHub Actions.
- Berjalan di Android 5.0+ (minSdk 21), ukuran APK belasan KB.
- Tidak crash di Android 5.0–5.1 (guard API untuk tombol akses
  notifikasi/baterai), URL webhook non-https ditolak, contoh server
  tidak crash oleh body `null`, `build.sh` memberi pesan bantuan bila
  SDK tidak lengkap.
- Retry berhenti di HTTP 3xx dan 4xx (selain 408/429); jeda hanya
  antar-percobaan. Izin `POST_NOTIFICATIONS` yang tidak dipakai
  dihapus; tombol tes menyimpan konfigurasi otomatis dan mengirim
  nominal tes Rp 999.999.999 berpenanda `(tes)` yang diabaikan contoh
  server, supaya tes tidak bisa melunasi order sungguhan.
