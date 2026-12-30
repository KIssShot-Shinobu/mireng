# Mireng

[![Build APK](https://github.com/KIssShot-Shinobu/mireng/actions/workflows/build.yml/badge.svg)](https://github.com/KIssShot-Shinobu/mireng/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**Mireng** (Jawa: *mendengarkan*) adalah aplikasi Android super kecil yang
mendengarkan notifikasi pembayaran dari aplikasi merchant — bawaan:
**GoPay Merchant**, notifikasi berisi **"Pembayaran QRIS"** — lalu
meneruskannya ke webhook milikmu. Dengan itu servermu bisa memverifikasi
pembayaran QRIS secara otomatis, tanpa payment gateway, tanpa MacroDroid,
dan tanpa APK modifikasi yang tidak jelas isinya.

> *Mireng is a tiny Android app (2 Java files, no libraries, ~21 KB APK)
> that listens for merchant payment notifications (GoPay Merchant QRIS by
> default) and forwards them as a JSON POST to your webhook, so your server
> can confirm QRIS payments automatically.*

## Cara kerja

```mermaid
sequenceDiagram
    participant Pembeli
    participant Merchant as GoPay Merchant (HP listener)
    participant Mireng as Mireng (HP yang sama)
    participant Server as Server kamu
    Pembeli->>Merchant: Bayar QRIS (mis. Rp1.037)
    Merchant->>Mireng: Notifikasi "Pembayaran QRIS statis diterima / Rp 1.037 di Toko Contoh."
    Mireng->>Server: POST {id, ts, title, text} + header HMAC
    Server->>Server: Verifikasi HMAC, baca nominal, cocokkan order pending Rp1.037
    Server-->>Mireng: HTTP 200 (order ditandai lunas)
```

Trik yang biasa dipakai: setiap order diberi **nominal unik**
(mis. harga Rp1.000 + kode 1–99 → Rp1.037). Begitu notifikasi
"Rp 1.037" masuk, server tahu persis order mana yang lunas.
Mireng hanya mengantar notifikasinya; pencocokan order adalah tugas servermu
(lihat [contoh server](#contoh-server)).

## Fitur

- **Kecil dan bisa diaudit** — 2 file Java, tanpa library luar, APK sekitar 21 KB.
  Seluruh logika dengar-dan-kirim ada di
  [`PaymentListener.java`](src/id/mireng/app/PaymentListener.java).
- **Sempit dengan sengaja** — hanya package aplikasi yang kamu atur
  (bawaan `com.gojek.gopaymerchant`) dan hanya notifikasi yang mengandung
  kata kunci yang kamu atur (bawaan `Pembayaran QRIS`). Notifikasi lain
  tidak dikirim ke mana pun.
- **Bisa diganti target** — package dan kata kunci bisa diubah di layar
  utama, jadi aplikasi merchant lain pun bisa, selama format notifikasinya
  memuat nominal.
- **Picker multi-aplikasi (1.3.0-beta)** — tab **Aplikasi** berisi preset
  aplikasi pembayaran Indonesia (merchant QRIS, e-wallet, bank) dengan
  toggle per aplikasi: kamu memilih sendiri mana yang didengarkan,
  sisanya tidak dibaca. Bawaan hanya GoPay Merchant aktif, sama seperti
  versi sebelumnya. Status preset jujur: **Terverifikasi** berarti
  contoh notifikasi nyata teramati dan nominal terbaca (GoPay Merchant,
  DANA, BRImo, Livin', SeaBank, wondr — dengan peringatan ambang
  minimum — GoPay, OVO); **Beta** berarti formatnya belum diuji di HP
  nyata (antara lain Shopee Partner, Merchant BCA, myBCA, BRImerchant,
  BNI Merchant, Livin' Merchant, Jago, GrabMerchant, DANA Kasir,
  ShopeePay, BCA mobile, BYOND, LinkAja). Mireng bukan payment gateway
  resmi dan tidak terintegrasi resmi dengan bank/e-wallet mana pun.
  Payload webhook menambah field `app` dan `amount` tanpa menghapus
  field lama.
- **Antrean persisten** — notifikasi yang cocok disimpan dulu di HP
  (maks 100, urutan FIFO) dan baru dihapus setelah server membalas
  2xx (atau menolak isi payloadnya: 400/413/422). Server mati, HP
  restart, atau konfigurasi belum beres (termasuk secret salah/401)
  tidak menghilangkan pembayaran: item menunggu dan dikirim ulang dengan
  backoff (30 detik, 2, 5, 15, lalu 30 menit) dan pada pemicu
  berikutnya (notifikasi baru, listener terhubung, aplikasi dibuka,
  tombol tes). Jumlah yang menunggu tampil di layar utama.
- **ID idempotensi** — tiap notifikasi membawa `id` UUID yang sama
  pada setiap pengiriman ulang, supaya server bisa menolak duplikat
  dengan pasti.
- **Izin minimal** — hanya `INTERNET` dan
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Tanpa SMS, kontak, lokasi,
  accessibility, atau overlay.
- **HP lama tetap bisa** — Mireng sendiri jalan di Android 5.0+
  (minSdk 21), jadi HP bekas cocok jadi HP listener khusus yang selalu
  menyala dan online. Tapi lantai praktisnya ditentukan aplikasi
  merchant yang harus terpasang dan login di HP yang sama (umumnya
  jauh di atas 5.0), dan HP sangat tua bisa menolak sertifikat HTTPS
  server modern — lihat "Yang kamu butuhkan" dan Troubleshooting.
- **Mode Jangan Ganggu (DND) aman** — DND hanya membisukan suara/tampilan;
  notifikasinya tetap dibuat sistem dan tetap diteruskan Mireng.

## Yang kamu butuhkan

1. HP Android yang selalu menyala dan online — sebut saja **HP listener**.
   Mireng sendiri mendukung Android 5.0+, tapi lantai praktisnya adalah
   versi Android terendah yang didukung aplikasi merchant-mu, karena
   aplikasi itu harus terpasang dan login di HP yang sama. HP sangat tua
   juga bisa gagal TLS ke server HTTPS modern (root CA lama) walau URL
   benar — tombol tes di langkah 8 membuktikannya dari HP itu sendiri:
   kalau tes gagal handshake/SSL, HP-nya terlalu tua untuk server itu.
2. Aplikasi merchant (bawaan: GoPay Merchant) terpasang dan login di HP itu,
   dengan notifikasi pembayaran aktif. Di Android 13+, izinkan juga izin
   notifikasi (runtime) untuk aplikasi merchant itu, kalau tidak
   notifikasi pembayarannya tidak akan pernah dibuat.
3. Server dengan endpoint webhook `https://` yang memeriksa secret dan
   mencocokkan nominal dengan order (contoh di bawah).

## Instalasi

### Dari build GitHub Actions

Setiap push ke `main` membangun APK di GitHub Actions. Buka tab
**Actions → Build APK → run terbaru → artifact `mireng-apk`**, unduh
artifact-nya (berupa file **zip**), ekstrak dulu, lalu pasang
`mireng.apk` di HP listener. APK ini ditandatangani debug keystore,
cukup untuk pemakaian sendiri.

> **Peringatan update APK dari CI:** setiap run Actions membuat debug
> keystore baru, jadi tanda tangan (signature) APK antar-run berbeda.
> Memasang APK CI yang lebih baru di atas yang lama akan gagal
> (signature mismatch) — kamu harus **uninstall dulu**, dan uninstall
> menghapus konfigurasi URL/secret **serta antrean pembayaran yang
> belum terkirim**. Sebelum uninstall, buka Mireng dan pastikan
> **Antrean menunggu: 0**; kalau masih di atas 0, betulkan dulu
> server/konfigurasinya sampai antrean terkirim, atau pembayaran
> tertunda itu ikut terbuang. Untuk update yang
> mulus tanpa uninstall, build sendiri dengan keystore tetap milikmu
> seperti di bawah.

### Build sendiri

Butuh JDK 17+, `zip`, dan Android SDK (build-tools 34 atau lebih baru
dan platform android-34 atau lebih baru; `build.sh` memakai yang
terbaru yang terpasang).
Tanpa keystore rilis, `build.sh` membuat debug keystore otomatis;
password debug `android` yang dipakai di `build.sh` adalah konvensi
publik Android, bukan secret. Tanpa Gradle:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"   # sesuaikan
# kalau belum ada: sdkmanager "build-tools;34.0.0" "platforms;android-34"
bash build.sh
# hasil: build/mireng.apk
```

Untuk rilis yang dibagikan ke orang lain, tandatangani dengan keystore
milikmu sendiri (simpan baik-baik — update APK wajib keystore yang sama;
keystore dan password-nya **jangan** di-commit):

```bash
keytool -genkeypair -keystore release.keystore -alias mireng \
  -keyalg RSA -keysize 2048 -validity 10000
KEYSTORE=release.keystore KEYSTORE_PASS=... KEY_ALIAS=mireng KEY_PASS=... \
  bash build.sh
```

Memasang APK sideload mungkin memicu peringatan Play Protect / sumber
tidak dikenal — itu wajar untuk APK di luar Play Store. Karena source-nya
terbuka, kamu bisa membaca dan membangunnya sendiri sebelum memasang.

## Cara penggunaan

Di HP listener, buka **Mireng**, lalu:

1. **Isi URL webhook** — endpoint servermu, wajib `https://`,
   mis. `https://tokomu.example/api/webhook/qris`. URL `http://`
   ditolak aplikasi dan tidak dikirim, supaya secret tidak bocor.
2. **Isi secret** — string acak yang panjang, sama persis dengan yang
   diperiksa server (simpan di server sebagai environment variable).
   Jangan pakai secret yang pernah terlihat di screenshot/chat; kalau
   pernah, buat yang baru.
3. **Package aplikasi merchant** — biarkan `com.gojek.gopaymerchant`
   untuk GoPay Merchant, atau ganti untuk aplikasi merchant lain.
   Dikosongkan pun tidak apa-apa: package kosong kembali ke bawaan
   `com.gojek.gopaymerchant` (GoPay Merchant).
4. **Kata kunci notifikasi** — biarkan `Pembayaran QRIS`, atau sesuaikan
   (pencocokan peka huruf besar/kecil). Kosongkan bila semua notifikasi
   dari aplikasi itu mau diteruskan (tidak disarankan).
5. Ketuk **Simpan**. (Tombol tes di langkah 8 juga menyimpan otomatis,
   jadi tes selalu memakai isi field saat itu.)
6. Ketuk **1. Beri Akses Notifikasi**, lalu aktifkan **Mireng** di daftar
   akses notifikasi Android. (Di Android 5.0 tombol ini membuka
   Pengaturan → Keamanan; aktifkan akses notifikasi Mireng dari sana.)
   **Android 13+:** karena Mireng dipasang di luar Play Store (sideload),
   akses notifikasi adalah *restricted setting* — tombolnya bisa abu-abu
   dan tidak bisa diaktifkan. Buka dulu **Pengaturan → Aplikasi →
   Mireng → ⋮ (tiga titik) → Izinkan pengaturan terbatas** (*Allow
   restricted settings*), baru kembali ke daftar akses notifikasi dan
   aktifkan Mireng.
7. Ketuk **2. Izinkan Jalan di Latar Belakang** dan setujui, supaya
   Android tidak mematikan Mireng demi hemat baterai. (Di Android
   5.0–5.1 izin ini belum ada dan tombolnya akan bilang tidak perlu.) Di beberapa merek HP,
   sekalian kunci Mireng di daftar aplikasi berjalan / izinkan autostart.
8. Ketuk **3. Kirim Tes ke Webhook**. Buka lagi Mireng dan lihat baris
   **Terakhir:** — harus tertulis
   `POST Rp 999.999.999 di Toko Contoh. (tes) -> HTTP 200`.
   Nominal tes sengaja jauh di luar rentang order wajar dan berpenanda
   `(tes)`: servermu **wajib mengabaikan** teks berpenanda `(tes)` dan
   tidak menganggapnya pembayaran (contoh server di bawah sudah begitu,
   sambil tetap membalas 200 supaya tidak di-retry). Dengan begitu
   menekan tes saat sistem sudah live tidak bisa melunasi order
   sungguhan. Kalau bukan 200, perbaiki URL/secret/server dulu sebelum
   lanjut.
9. Tes pembayaran sungguhan nominal kecil ke QRIS merchant-mu. Notifikasi
   masuk → Mireng meneruskan → servermu menandai order lunas. Selesai:
   biarkan HP itu menyala, online, dan terhubung charger.

Konfigurasi dan antrean tersimpan lokal di HP itu saja
(`allowBackup=false`), tidak dikirim ke mana pun selain secret yang
ikut di body webhook ke servermu. Layar utama menampilkan baris
**Antrean menunggu:** — angka di atas 0 berarti ada notifikasi yang
belum berhasil terkirim (server mati, konfigurasi salah, dsb.) dan
akan dicoba lagi otomatis; membuka aplikasi juga memicu pengiriman
ulang.

## Format webhook

Mireng mengirim `POST` dengan `Content-Type: application/json`:

```json
{
  "id": "3f6b2c1e-0000-4000-8000-000000000000",
  "ts": 1765680000000,
  "title": "Pembayaran QRIS statis diterima",
  "text": "Rp 1.037 di Toko Contoh."
}
```

`id`/`event_id` adalah UUID per notifikasi (sama pada setiap
pengiriman ulang item yang sama), `attempt` naik tiap percobaan, dan
`ts` waktu notifikasi masuk antrean Mireng (epoch milidetik).
Secret tidak ada di body sejak 0.2.0.

Request membawa tanda tangan HMAC-SHA256 wajib di header:

- `X-Mireng-Timestamp` — epoch milidetik saat percobaan kirim ini
  (bukan `ts` notifikasi; item yang menunggu lama di antrean tetap
  bertanda tangan segar pada tiap pengiriman ulang).
- `X-Mireng-Signature` — `sha256=` diikuti hex
  `HMAC-SHA256(secret, timestamp + "." + body mentah)`.

Server wajib memverifikasi tanda tangan itu secara constant-time dan
menolak timestamp yang lebih tua dari 5 menit, supaya request lama
tidak bisa di-replay. **Breaking change 0.2.0:** field `secret` di
body dihapus dan tidak ada fallback; server lama yang hanya memeriksa
secret body harus pindah ke HMAC sebelum APK 0.2.0 dipasang. Contoh
penerima di `examples/server.mjs` mewajibkan HMAC.

- Balas **HTTP 2xx** bila diterima; hanya setelah itu item dihapus
  dari antrean persisten Mireng. Kegagalan sementara (error jaringan,
  HTTP 5xx, 408, 429) membuat item **tetap di antrean** dan dikirim
  ulang dengan backoff 30 detik, 2, 5, 15, lalu 30 menit dalam satu
  proses, dan lagi pada pemicu berikutnya (notifikasi baru, listener
  terhubung lagi, aplikasi dibuka, tombol tes, alarm terjadwal
  15 menit, sesudah HP restart). Antrean urut FIFO:
  item yang gagal sementara memblokir item di belakangnya supaya
  urutan pembayaran tidak tertukar. Maksimal 500 item; item tes maksimal 3 dan tidak menggeser
  pembayaran asli. Bila penuh, item tes tertua dibuang dulu;
  pembayaran asli yang terbuang dicatat dan diperingatkan. Notifikasi baru yang masuk saat server mati juga
  membangunkan pengiriman ulang lebih awal dari jadwal backoff
  (dengan jeda minimum 10 detik antarpercobaan), jadi selama
  notifikasi terus berdatangan, item terdepan bisa dicoba lagi
  kira-kira tiap 10 detik.
- **Penolakan karena konfigurasi tidak membuang item**: HTTP 401/403
  (secret salah atau baru dirotasi), 404 (path URL salah), 3xx
  (endpoint me-redirect), dan 4xx lain selain 408/429 membuat item
  **tetap di antrean** — sama seperti URL/secret yang belum diisi atau
  URL non-`https://`. Flush berhenti dan baris **Terakhir:** menyebut
  alasannya; betulkan konfigurasi, lalu buka Mireng (atau tekan tombol
  tes) dan semua item terkirim dengan `id` yang sama. Konsekuensinya
  antrean bisa macet di item pertama selama konfigurasi salah — itu
  disengaja dan terlihat dari **Antrean menunggu:**, lebih baik
  daripada pembayaran hilang diam-diam.
- **Yang dibuang permanen hanya penolakan atas isi payload**: HTTP
  400, 413, dan 422 tidak akan berubah oleh perbaikan konfigurasi
  apa pun, jadi itemnya dibuang dan dicatat di baris **Terakhir:**
  supaya tidak memblokir antrean selamanya.
- **Redirect (HTTP 3xx) tidak diikuti.** URL webhook harus endpoint
  final yang langsung menjawab — bukan alamat yang me-redirect
  (mis. http→https di proxy, atau trailing-slash redirect).
- Teks berpenanda `(tes)` adalah kiriman tombol tes
  (`Rp 999.999.999 di Toko Contoh. (tes)`), **bukan pembayaran**: catat
  saja sebagai tes, balas 200, dan jangan cocokkan dengan order mana pun.
- Notifikasi yang sama **bisa sampai lebih dari sekali**: antrean
  mengirim ulang sampai menerima 2xx, jadi bila server sudah memproses
  tapi balasannya hilang di jalan, POST yang sama datang lagi dengan
  `id` yang sama. Server **wajib menolak duplikat berdasarkan `id`**
  (simpan id yang sudah diproses secara persisten, bersama status
  order) dan tetap idempoten: order yang sudah lunas tidak boleh
  dikreditkan dua kali.
- Judul/isi persisnya mengikuti aplikasi merchant dan bisa berubah
  sewaktu-waktu oleh penyedianya. Parse nominalnya secara toleran,
  jangan bergantung pada satu kalimat persis.

## Contoh server

[`examples/server.mjs`](examples/server.mjs) — Node.js tanpa dependency,
memeriksa secret secara constant-time dan membaca nominal dari teks:

```bash
WEBHOOK_SECRET=secret-acak-panjang node examples/server.mjs
# Webhook Mireng dengar di :8787
```

Contoh ini sudah mengabaikan kiriman tes berpenanda `(tes)` (dicatat
sebagai tes, dibalas 200, tidak dianggap pembayaran) dan menolak
duplikat berdasarkan `id` (pengiriman ulang dibalas 200 dengan
`duplicate: true`). Contoh ini mencatat `id` **setelah** pemrosesan
berhasil — jangan catat id sebelum pelunasan, atau kegagalan
pemrosesan akan membuat retry dibalas duplikat padahal order belum
lunas. Dedup contoh ini in-memory — di production simpan
id di database bersama status order, dalam satu transaksi, supaya
tetap berlaku setelah server restart. Tinggal isi bagian `TODO`-nya:
cocokkan nominal dengan order pending di database-mu dan tandai lunas
secara idempoten. Untuk production taruh di
belakang HTTPS (reverse proxy / platform hosting-mu) — jangan expose
HTTP polos ke internet.

## Keamanan

Baca juga [SECURITY.md](SECURITY.md). Intinya:

- Secret adalah satu-satunya bukti POST benar dari HP listener-mu.
  Pakai yang acak dan panjang, periksa di server, ganti kalau bocor.
- Selalu `https://` — aplikasi menolak URL `http://` dan tidak
  mengirim apa pun. Lewat HTTP, secret dan isi notifikasi bisa dibaca
  di tengah jalan.
- Jangan pasang APK modifikasi (termasuk automation app bajakan) di HP
  yang memegang akun merchant-mu. Mireng ada justru supaya kamu tidak
  perlu itu: kecil, terbuka, dan izinnya bisa kamu periksa sendiri.
- HP listener memegang akun merchant — kunci layarnya, dan perlakukan
  seperti kasir tokomu.

## Troubleshooting

| Gejala | Kemungkinan penyebab & perbaikan |
| --- | --- |
| Antrean menunggu tidak turun ke 0 | Server/webhook belum membalas 2xx: cek URL, secret, dan log server, lalu buka Mireng (membuka aplikasi memicu kirim ulang). Baris **Terakhir:** menyebut alasan terakhir. Item tetap aman di antrean; yang dibuang permanen hanya penolakan isi payload (400/413/422), sedangkan 401/403/404/3xx berarti konfigurasi perlu dibetulkan lalu buka Mireng lagi. |
| Tes webhook bukan HTTP 200 | URL/secret tidak sama dengan server, server belum deploy, atau endpoint menolak. Cek log server. |
| Tes gagal SSL/handshake padahal URL benar | HP listener terlalu tua untuk sertifikat HTTPS servermu (root CA lama di Android lama). Pakai HP yang lebih baru, atau server dengan rantai sertifikat yang diterima HP itu. |
| Tes berhenti di HTTP 3xx | URL webhook me-redirect; Mireng tidak mengikuti redirect dan item tetap di antrean. Pakai URL endpoint final yang langsung menjawab 200, lalu buka Mireng lagi untuk mengirim ulang antrean. |
| Akses notifikasi Mireng abu-abu / tidak bisa diaktifkan (Android 13+) | Itu *restricted setting* untuk aplikasi sideload. Pengaturan → Aplikasi → Mireng → ⋮ → **Izinkan pengaturan terbatas**, baru aktifkan akses notifikasinya. |
| Tes 200 tapi pembayaran asli tidak diteruskan | Akses notifikasi Mireng belum aktif (di Android 13+ cek *restricted setting* di atas), izin notifikasi aplikasi merchant belum diberikan/dimatikan, atau kata kunci tidak cocok dengan teks notifikasi. |
| Kadang telat / hilang saat layar mati | Optimasi baterai mematikan Mireng atau aplikasi merchant. Izinkan jalan di latar belakang untuk keduanya; di HP merek tertentu aktifkan autostart dan kunci aplikasinya. |
| Berhenti setelah HP restart | Buka Mireng sekali dan pastikan akses notifikasi masih aktif; beberapa ROM mencabutnya. |
| Nominal terbaca tapi order tidak lunas | Itu sisi server: nominal unik tidak ada yang pending, sudah kedaluwarsa, atau parsing nominalmu beda format. Log `title`/`text` mentahnya untuk memeriksa. |
| DND menyala, apakah tetap jalan? | Tetap. DND membisukan tampilan/suara, notifikasinya tetap dibuat dan diteruskan. |

Keterbatasan yang jujur: Mireng membaca judul, teks, dan teks panjang
(`EXTRA_BIG_TEXT`) notifikasi; nominal yang hanya ada di sub-text atau
baris inbox tidak dibaca. Rantai ini juga bergantung pada notifikasi
aplikasi merchant. Kalau HP mati, offline, logout, atau penyedia mengubah format
notifikasi, verifikasi otomatis berhenti — sediakan jalur manual
(cek mutasi, tombol "saya sudah bayar" + verifikasi admin) sebagai cadangan.
Untuk volume besar atau kebutuhan resmi, payment gateway tetap pilihan
yang benar.

## Struktur proyek

```text
AndroidManifest.xml                  izin + deklarasi service
src/id/mireng/app/
  MainActivity.java                  layar konfigurasi
  PaymentListener.java               dengar notifikasi -> POST webhook
build.sh                             build APK tanpa Gradle
examples/server.mjs                  contoh penerima webhook (Node.js)
.github/workflows/build.yml          CI: build APK tiap push
```

## Kontribusi

Lihat [CONTRIBUTING.md](CONTRIBUTING.md). Format notifikasi merchant lain
(package + contoh judul/isi, tanpa data pribadi) sangat diterima.

## Lisensi & disclaimer

[MIT](LICENSE) — pakai, ubah, dan sebarkan bebas, termasuk untuk komersial.

Mireng adalah proyek independen, tidak berafiliasi dengan GoPay, Gojek,
atau penyedia QRIS mana pun. Nama aplikasi merchant disebut hanya untuk
menjelaskan kompatibilitas. Gunakan sesuai ketentuan layanan merchant-mu
dan tanggung jawabmu sendiri.
