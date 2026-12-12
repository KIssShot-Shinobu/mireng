# Keamanan

- Secret webhook adalah satu-satunya bukti bahwa POST benar dari HP
  listener-mu. Pakai secret acak yang panjang, simpan hanya di server
  (environment variable) dan di aplikasi Mireng di HP itu, dan jangan
  pernah commit secret, keystore, atau password-nya ke repo ini.
- Selalu pakai URL webhook `https://`. Lewat HTTP biasa, secret dan isi
  notifikasi bisa dibaca di tengah jalan.
- Server wajib memeriksa secret (bandingkan secara constant-time),
  membatasi ukuran body, dan menandai order lunas secara idempoten —
  notifikasi yang sama dapat terkirim lebih dari sekali.
- Kalau secret pernah terlihat orang lain (mis. di screenshot), ganti
  secret di server dan di aplikasi, lalu deploy ulang servernya.
- Mireng hanya meneruskan notifikasi dari package aplikasi yang kamu
  atur dan yang mengandung kata kunci yang kamu atur. Periksa
  `src/id/mireng/app/PaymentListener.java` — itu seluruh logikanya.
- Menemukan celah? Laporkan secara privat lewat GitHub Private
  Vulnerability Reporting (tab **Security → Report a vulnerability**)
  bila tersedia, supaya celahnya tidak terbuka sebelum diperbaiki.
  Issue publik hanya untuk hal yang tidak sensitif, dan jangan pernah
  menyertakan secret/data pribadi di mana pun.
