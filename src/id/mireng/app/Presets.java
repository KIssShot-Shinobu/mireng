package id.mireng.app;

import android.content.SharedPreferences;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Preset aplikasi pembayaran yang bisa dipilih pengguna (picker).
 *
 * Status jujur per preset, berdasarkan riset 30 Des 2026:
 * - "Terverifikasi": contoh notifikasi Android nyata teramati dan
 *   nominal rupiah terbaca di notifikasinya.
 * - "Beta": klaim kompetitor / listing resmi menyebut notifikasi,
 *   tapi teks + nominalnya belum diuji di HP nyata. Label Beta tidak
 *   boleh dinaikkan tanpa uji pembayaran nyata per aplikasi.
 *
 * Mireng bukan payment gateway resmi dan tidak terintegrasi resmi
 * dengan bank/e-wallet mana pun: ia hanya membaca notifikasi dari
 * aplikasi yang dipilih pengguna sendiri (opt-in per aplikasi).
 * Secara bawaan hanya GoPay Merchant yang aktif, sama seperti
 * perilaku versi sebelumnya.
 */
final class Presets {
    static final String CAT_MERCHANT = "Merchant QRIS";
    static final String CAT_WALLET = "E-wallet";
    static final String CAT_BANK = "Bank";

    static final String KEY_ENABLED = "presets_enabled";
    static final String KEY_MANUAL = "manual_enabled";
    static final String DEFAULT_ID = "gopay_merchant";

    static final class Preset {
        final String id;
        final String name;
        final String category;
        final String pkg;
        final String[] keywords; // salah satu cukup (huruf kecil)
        final boolean verified;
        final String example;
        final String note;

        Preset(String id, String name, String category, String pkg,
               String[] keywords, boolean verified, String example,
               String note) {
            this.id = id;
            this.name = name;
            this.category = category;
            this.pkg = pkg;
            this.keywords = keywords;
            this.verified = verified;
            this.example = example;
            this.note = note;
        }

        String statusLabel() { return verified ? "Terverifikasi" : "Beta"; }
    }

    // Kata yang menandakan BUKAN pembayaran masuk, untuk semua preset.
    private static final String[] NEGATIVE = {
        "gagal", "promo", "cashback", "pencairan", "dicairkan",
        "otp", "kode verifikasi", "saldo keluar", "transfer keluar",
        "pembayaran keluar", "tagihan"
    };

    static final Preset[] ALL = {
        // --- Terverifikasi (contoh notifikasi nyata, nominal terbaca) ---
        new Preset("gopay_merchant", "GoPay Merchant", CAT_MERCHANT,
            "com.gojek.gopaymerchant",
            new String[]{"pembayaran qris"}, true,
            "Pembayaran QRIS statis diterima Rp 50.000 di Toko Contoh.",
            "Aktifkan notifikasi pembayaran di aplikasi merchant."),
        new Preset("dana", "DANA / DANA Bisnis", CAT_WALLET,
            "id.dana",
            new String[]{"telah diterima", "pembayaran masuk"}, true,
            "Rp15.000 telah diterima dari [nama pengirim].",
            "Format DANA Bisnis bisa berbeda dari personal."),
        new Preset("brimo", "BRImo", CAT_BANK,
            "id.co.bri.brimo",
            new String[]{"masuk ke rekening"}, true,
            "Sobat BRI! Dana Rp515.536 masuk ke rekening … KET.:…",
            "Periksa KET. untuk membedakan QRIS dan transfer."),
        new Preset("livin", "Livin' by Mandiri", CAT_BANK,
            "id.bmri.livin",
            new String[]{"masuk ke rek"}, true,
            "Dana Rp 3.632.858,00 masuk ke rek. ****3046.",
            "Nominal memakai desimal ,00; parser menanganinya."),
        new Preset("seabank", "SeaBank", CAT_BANK,
            "id.co.bankbkemobile.digitalbank",
            new String[]{"transfer masuk", "menerima transfer"}, true,
            "Transfer Masuk — menerima transfer saldo senilai Rp1.650.000 …",
            ""),
        new Preset("wondr", "wondr by BNI", CAT_BANK,
            "id.bni.wondr",
            new String[]{"transaksi diterima", "baru aja terima"}, true,
            "Transaksi diterima! Kamu baru aja terima Rp3.011.384.",
            "PERINGATAN: notifikasi wondr harus diaktifkan manual dan "
                + "punya ambang nominal minimum (panduan pengguna "
                + "menyebut Rp500rb–10jt); pembayaran di bawah ambang "
                + "tidak memunculkan notifikasi sama sekali."),
        new Preset("gopay", "GoPay", CAT_WALLET,
            "com.gojek.gopay",
            new String[]{"menerima gopay", "telah diterima"}, true,
            "Anda telah menerima GoPay sebanyak Rp6.666.000.",
            "Sumber contoh tunggal; uji nominal kecil dulu."),
        new Preset("ovo", "OVO", CAT_WALLET,
            "ovo.id",
            new String[]{"menerima ovo", "telah diterima"}, true,
            "Anda telah menerima OVO sebanyak Rp3.780.000.",
            "Sumber contoh tunggal; uji nominal kecil dulu."),

        // --- Beta (klaim kompetitor / listing, belum uji HP nyata) ---
        new Preset("shopee_partner", "Shopee Partner", CAT_MERCHANT,
            "com.shopeepay.merchant.id",
            new String[]{"pembayaran qris", "pembayaran diterima"}, false,
            "Format belum terverifikasi; Shopee menyebut notifikasi "
                + "otomatis untuk pembayaran QRIS.",
            "Aktifkan notifikasi di Merchant Saya > Pengaturan."),
        new Preset("merchant_bca", "Merchant BCA", CAT_MERCHANT,
            "com.bca.msb",
            new String[]{"menerima pembayaran qris", "pembayaran qris"}, false,
            "Klaim kompetitor: \"Anda telah menerima pembayaran QRIS "
                + "sebesar Rp 10.081 dari GOPAY\".",
            ""),
        new Preset("mybca", "myBCA", CAT_BANK,
            "com.bca.mybca.omni.android",
            new String[]{"dana masuk", "transfer masuk", "pembayaran qris"},
            false,
            "Format belum terverifikasi; kompetitor mengklaim sudah dites.",
            "Aktifkan notifikasi transaksi di myBCA."),
        new Preset("bri_merchant", "BRImerchant", CAT_MERCHANT,
            "id.co.bri.merchant",
            new String[]{"purchase", "transaksi qris"}, false,
            "Klaim kompetitor: \"Jenis Transaksi PURCHASE … SUKSES\".",
            ""),
        new Preset("bni_merchant", "BNI Merchant", CAT_MERCHANT,
            "id.co.bni.merchant",
            new String[]{"transaksi sebesar", "pembayaran qris"}, false,
            "Klaim kompetitor: \"Transaksi Sebesar … telah berhasil\".",
            ""),
        new Preset("livin_merchant", "Livin' Merchant", CAT_MERCHANT,
            "id.bmri.livinmerchant",
            new String[]{"pembayaran qris", "qris masuk",
                "pembayaran diterima"}, false,
            "Notifikasi suara nominal resmi Mandiri; teks notifikasi "
                + "belum terverifikasi.",
            ""),
        new Preset("jago", "Bank Jago", CAT_BANK,
            "com.jago.digitalBanking",
            new String[]{"dana masuk", "transfer masuk", "telah diterima"},
            false,
            "Format belum terverifikasi; kompetitor mengklaim sudah dites.",
            ""),
        new Preset("grab_merchant", "GrabMerchant", CAT_MERCHANT,
            "com.grab.merchant",
            new String[]{"pembayaran qris", "pembayaran diterima"}, false,
            "Format belum terverifikasi.",
            "Hati-hati: notifikasi pesanan GrabFood bukan pembayaran QRIS."),
        new Preset("dana_kasir", "DANA Kasir", CAT_MERCHANT,
            "id.dana.kasir",
            new String[]{"pembayaran masuk", "pembayaran qris"}, false,
            "Format belum terverifikasi.",
            ""),
        new Preset("shopeepay", "ShopeePay", CAT_WALLET,
            "com.shopeepay.id",
            new String[]{"pembayaran diterima", "dana masuk",
                "telah diterima"}, false,
            "Format pembayaran masuk belum terverifikasi.",
            "Notifikasi pencairan sengaja diabaikan."),
        new Preset("bca_mobile", "BCA mobile", CAT_BANK,
            "com.bca",
            new String[]{"dana masuk", "transfer masuk", "pembayaran qris"},
            false,
            "Format belum terverifikasi.",
            ""),
        new Preset("byond", "BYOND by BSI", CAT_BANK,
            "co.id.bankbsi.superapp",
            new String[]{"dana masuk", "transfer masuk", "pembayaran qris"},
            false,
            "Format belum terverifikasi.",
            ""),
        new Preset("linkaja", "LinkAja", CAT_WALLET,
            "com.telkom.mwallet",
            new String[]{"dana masuk", "pembayaran diterima",
                "telah diterima"}, false,
            "Format belum terverifikasi.",
            ""),
    };

    private Presets() {}

    static Preset byId(String id) {
        for (Preset preset : ALL) if (preset.id.equals(id)) return preset;
        return null;
    }

    static Preset byPackage(String pkg) {
        if (pkg == null) return null;
        for (Preset preset : ALL) if (preset.pkg.equals(pkg)) return preset;
        return null;
    }

    /** Pilihan pengguna; belum pernah memilih = hanya GoPay Merchant. */
    static boolean isEnabled(SharedPreferences p, String id) {
        String saved = p.getString(KEY_ENABLED, null);
        if (saved == null) return DEFAULT_ID.equals(id);
        for (String part : saved.split(",")) {
            if (part.trim().equals(id)) return true;
        }
        return false;
    }

    static int enabledCount(SharedPreferences p) {
        int count = 0;
        for (Preset preset : ALL) if (isEnabled(p, preset.id)) count++;
        return count;
    }

    /** Simpan toggle satu preset; commit supaya tidak kalah persisten
     *  dari pembayaran yang masuk tepat sesudahnya. */
    static boolean setEnabled(SharedPreferences p, String id, boolean on) {
        StringBuilder sb = new StringBuilder();
        for (Preset preset : ALL) {
            boolean enabled = preset.id.equals(id) ? on : isEnabled(p, preset.id);
            if (!enabled) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(preset.id);
        }
        return p.edit().putString(KEY_ENABLED, sb.toString()).commit();
    }

    /**
     * Jalur manual lama (package + kata kunci sendiri) tetap jalan
     * supaya konfigurasi lama tidak rusak: aktif bila pengguna
     * menyalakannya eksplisit, atau bila konfigurasi lama memang
     * sudah diganti dari bawaan sebelum picker ada. Konfigurasi
     * bawaan GoPay Merchant ditangani preset, bukan jalur manual,
     * supaya toggle picker benar-benar mematikan aplikasi itu.
     */
    static boolean manualEnabled(SharedPreferences p) {
        if (p.contains(KEY_MANUAL)) return p.getBoolean(KEY_MANUAL, false);
        String pkg = p.getString("package", PaymentListener.DEFAULT_PACKAGE);
        String keyword = p.getString("keyword", PaymentListener.DEFAULT_KEYWORD);
        boolean pkgCustom = pkg != null && !pkg.trim().isEmpty()
            && !PaymentListener.DEFAULT_PACKAGE.equals(pkg.trim());
        boolean keywordCustom = keyword == null
            || !PaymentListener.DEFAULT_KEYWORD.equals(keyword.trim());
        return pkgCustom || keywordCustom;
    }

    /**
     * Cocokkan notifikasi ke preset AKTIF: package sama, salah satu
     * kata kunci positif ada, tidak ada kata negatif, dan nominal
     * rupiah terbaca. Mengembalikan preset-nya atau null.
     */
    static Preset match(SharedPreferences p, String pkg, String haystack) {
        Preset preset = byPackage(pkg);
        if (preset == null || !isEnabled(p, preset.id)) return null;
        String lower = haystack.toLowerCase(Locale.ROOT);
        for (String negative : NEGATIVE) {
            if (lower.contains(negative)) return null;
        }
        boolean keywordHit = false;
        for (String keyword : preset.keywords) {
            if (lower.contains(keyword)) { keywordHit = true; break; }
        }
        if (!keywordHit) return null;
        if (parseAmount(haystack) <= 0) return null;
        return preset;
    }

    private static final Pattern AMOUNT =
        Pattern.compile("Rp\\s*([0-9][0-9.,]*)");

    /**
     * Nominal rupiah pertama yang terbaca, atau -1. Menangani pemisah
     * ribuan titik dan desimal ,00 (mis. Livin' "Rp 3.632.858,00").
     * Nominal bisa bersih setelah MDR; pencocokan order di server
     * sebaiknya memberi toleransi selisih.
     */
    static long parseAmount(String text) {
        if (text == null) return -1;
        Matcher m = AMOUNT.matcher(text);
        if (!m.find()) return -1;
        String raw = m.group(1);
        while (raw.endsWith(".") || raw.endsWith(",")) {
            raw = raw.substring(0, raw.length() - 1);
        }
        int comma = raw.lastIndexOf(',');
        if (comma >= 0) {
            String decimals = raw.substring(comma + 1);
            // ",00" = desimal; koma lain diperlakukan pemisah ribuan.
            raw = decimals.length() == 2
                ? raw.substring(0, comma)
                : raw.replace(",", "");
        }
        raw = raw.replace(".", "");
        if (raw.isEmpty()) return -1;
        try {
            long value = Long.parseLong(raw);
            return value > 0 ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
