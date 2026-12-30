# Changelog

## 1.3.0-beta — belum rilis (draft)

- Picker multi-aplikasi pembayaran: preset merchant QRIS/e-wallet/bank
  dengan toggle opt-in per aplikasi, cari + filter kategori, aplikasi
  terpasang di atas (deteksi via `<queries>`, tanpa
  `QUERY_ALL_PACKAGES`), label status Terverifikasi/Beta jujur, detail
  contoh notifikasi + kata kunci per preset. Bawaan hanya GoPay
  Merchant aktif; jalur manual lama (package + kata kunci) tetap jalan.
- Listener mencocokkan preset aktif mana pun (package + kata kunci +
  nominal rupiah terbaca; promo/gagal/pencairan diabaikan). Payload
  webhook menambah `app` dan `amount`, field lama tidak berubah.
  Antrean/dedupe/HMAC tidak berubah perilakunya.
- UI Material Design 3 minimalis tanpa library: menu bawah 5 tab
  berikon (Beranda, Aplikasi, Riwayat, Webhook, Atur), tema gelap
  mengikuti sistem (bisa dipaksa), onboarding disclosure izin,
  opsi samarkan nomor panjang di payload.
- versionCode 5. Preset Beta belum diuji di HP nyata; nominal
  notifikasi bisa bersih setelah MDR.

## 1.2.0 — 2026-12-30

- Layar kesehatan: status listener/antrean/webhook, peringatan lokal,
  tes tiga tahap terikat event tes sendiri. Tes membuktikan antrean +
  webhook + server, bukan akses notifikasi/package/kata kunci.
- HMAC-SHA256 wajib (`X-Mireng-Timestamp`/`X-Mireng-Signature`).
  **Breaking:** secret tidak lagi dikirim di body dan contoh server
  tidak lagi menerima fallback secret body. Server lama yang hanya
  memeriksa secret body harus pindah ke HMAC sebelum APK ini dipasang.
- Dedupe notifikasi yang sama (key+postTime+isi, ringkasan grup
  diabaikan), kata kunci tidak peka huruf besar/kecil dan membaca
  sub-text/text-lines/MessagingStyle. Kata kunci kosong hanya jalan
  sesudah konfirmasi eksplisit. Fingerprint dedupe hanya dicatat
  sesudah notifikasi berhasil masuk antrean persisten; enqueue yang
  gagal tidak membuat update notifikasi yang sama terbuang sebagai
  duplikat.
- Antrean yang gagal didekripsi/rusak tidak lagi diperlakukan sebagai
  antrean kosong: raw-nya dikarantina apa adanya ke key terpisah
  (`queue_undecryptable`/`queue_corrupt`) sebelum antrean aktif
  direset, diperingatkan di layar kesehatan + notifikasi lokal, dan
  itemnya dipulihkan otomatis ke antrean aktif begitu bisa dibaca
  lagi. Bila karantina gagal, event baru ditolak terlihat daripada
  menimpa raw lama.
- Retry terjadwal (alarm 15 menit + setelah restart) sesudah backoff
  habis; URL webhook tidak valid ditolak sebagai konfigurasi salah.
- Antrean maks 500; item tes maks 3 dan tidak menggeser pembayaran
  asli; kegagalan simpan antrean/konfigurasi terlihat di UI.
- Secret/antrean/log terenkripsi Android Keystore (API 23+), layar
  utama FLAG_SECURE, izin notifikasi Android 13+ diminta runtime.
- Tampilan hijau bersih + halaman riwayat pengiriman webhook:
  ringkasan Sukses/Gagal/Antre, pencarian, filter status + tanggal,
  kartu per pengiriman dengan detail (riwayat terenkripsi maks 500,
  tanpa secret/URL).
- versionCode 4. APK rilis debug-signed untuk sideload pemakaian
  sendiri; build sendiri dengan keystore tetap bila ingin update
  mulus (lihat README/SECURITY).

## 1.1.0 — 2026-12-14

- Antrean persisten: notifikasi yang cocok disimpan di HP sebelum
  dikirim dan hanya dihapus setelah server membalas 2xx, jadi
  pembayaran tidak hilang saat server/webhook mati sementara;
  kirim ulang dengan backoff dan saat aplikasi dibuka/notifikasi
  baru masuk. Payload menambah `id` UUID (kunci idempotensi, sama
  di setiap kirim ulang) dan `ts`; contoh server mendedup `id`.
- Ikon aplikasi vektor (termasuk adaptive icon), tanpa file biner.
- CI diperbarui: `actions/checkout@v7`, `actions/setup-java@v6`,
  `actions/upload-artifact@v7` (Node 24).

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
