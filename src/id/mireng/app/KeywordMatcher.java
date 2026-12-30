package id.mireng.app;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pencocokan kata kunci notifikasi.
 *
 * Kata kunci boleh berisi beberapa alternatif dipisah koma/titik
 * koma/baris baru: notifikasi cocok bila SALAH SATU alternatif
 * terkandung di judul+isi (tidak peka huruf besar/kecil).
 *
 * Kasus khusus kata kunci bawaan lama "Pembayaran QRIS": pembayaran
 * lewat fitur Tagih via QRIS / invoice GoPay Merchant notifikasinya
 * tidak selalu mengandung frasa persis itu (mis. "Tagihan QRIS ...
 * dibayar" atau "Pembayaran tagihan QRIS diterima"), jadi pembayaran
 * seperti itu dulu terlewat diam-diam. Untuk kata kunci bawaan
 * (lama maupun baru), notifikasi juga cocok bila mengandung "qris",
 * nominal "Rp ...", kata pembayaran/tagihan, dan kata tanda uang
 * masuk (diterima/dibayar/berhasil/masuk) — urutan katanya bebas.
 * Syarat nominal + tanda masuk menjaga promo/OTP yang menyebut QRIS
 * tidak ikut terkirim.
 *
 * Kata kunci khusus buatan pengguna dicocokkan apa adanya (alternatif
 * koma tetap berlaku), tanpa aturan QRIS di atas.
 */
final class KeywordMatcher {
    static final String LEGACY_DEFAULT_KEYWORD = "Pembayaran QRIS";
    static final String DEFAULT_KEYWORD = "Pembayaran QRIS, Tagihan QRIS";

    private static final Pattern NOMINAL =
        Pattern.compile("rp\\s*[\\d][\\d.,]*");

    private KeywordMatcher() {}

    /** true bila haystack (judul+isi notifikasi) cocok kata kunci. */
    static boolean matches(String keyword, String haystack) {
        if (keyword == null || haystack == null) return false;
        String hay = haystack.toLowerCase(Locale.ROOT);
        for (String alt : keyword.split("[,;\\n]")) {
            String a = alt.trim().toLowerCase(Locale.ROOT);
            if (!a.isEmpty() && hay.contains(a)) return true;
        }
        return isDefaultKeyword(keyword) && isQrisPaymentReceived(hay);
    }

    /** Kata kunci bawaan, versi lama atau baru (abaikan spasi/kapital). */
    static boolean isDefaultKeyword(String keyword) {
        if (keyword == null) return false;
        String k = keyword.trim().replaceAll("\\s+", " ");
        return k.equalsIgnoreCase(LEGACY_DEFAULT_KEYWORD)
            || k.equalsIgnoreCase(DEFAULT_KEYWORD);
    }

    /** Pembayaran QRIS masuk, termasuk tagihan/invoice, urutan bebas. */
    private static boolean isQrisPaymentReceived(String hayLower) {
        if (!hayLower.contains("qris")) return false;
        if (!NOMINAL.matcher(hayLower).find()) return false;
        if (!hayLower.contains("pembayaran") && !hayLower.contains("tagihan")) {
            return false;
        }
        // Pengingat tagihan belum dibayar / pembayaran gagal bukan
        // uang masuk, walau mengandung kata "dibayar"/"berhasil".
        if (hayLower.contains("belum") || hayLower.contains("gagal")
                || hayLower.contains("batal") || hayLower.contains("kedaluwarsa")
                || hayLower.contains("tidak berhasil")) {
            return false;
        }
        return hayLower.contains("diterima")
            || hayLower.contains("dibayar")
            || hayLower.contains("berhasil")
            || hayLower.contains("masuk");
    }
}
