package id.mireng.app;

/**
 * Tes KeywordMatcher tanpa Android: javac + java biasa.
 * Dijalankan lewat tests/keyword.test.mjs (node --test tests/).
 */
public class KeywordMatcherTest {
    private static int gagal = 0;

    private static void cocok(String keyword, String haystack) {
        if (!KeywordMatcher.matches(keyword, haystack)) {
            gagal++;
            System.out.println("GAGAL harusnya cocok: keyword=<" + keyword
                + "> notifikasi=<" + haystack + ">");
        }
    }

    private static void tidak(String keyword, String haystack) {
        if (KeywordMatcher.matches(keyword, haystack)) {
            gagal++;
            System.out.println("GAGAL harusnya TIDAK cocok: keyword=<" + keyword
                + "> notifikasi=<" + haystack + ">");
        }
    }

    public static void main(String[] args) {
        String lama = "Pembayaran QRIS"; // tersimpan di HP pengguna lama
        String baru = KeywordMatcher.DEFAULT_KEYWORD;

        // QRIS statis: format yang selama ini tertangkap.
        cocok(lama, "Pembayaran QRIS statis diterima Rp 1.004 di Tsuki shop.");
        cocok(baru, "Pembayaran QRIS statis diterima Rp 1.004 di Tsuki shop.");

        // Tagihan QRIS / invoice: dulu terlewat karena frasanya beda.
        cocok(lama, "Tagihan QRIS Rp 1.046 sudah dibayar di Tsuki shop.");
        cocok(lama, "Pembayaran tagihan QRIS diterima Rp 1.007 di Tsuki shop.");
        cocok(lama, "Tagihanmu via QRIS berhasil dibayar Rp1.046");
        cocok(baru, "Tagihan QRIS Rp 1.046 sudah dibayar di Tsuki shop.");
        cocok(baru, "Pembayaran invoice QRIS Rp 9.047 diterima");

        // Bukan pembayaran masuk: jangan ikut terkirim.
        tidak(lama, "Promo QRIS: cashback sampai Rp 10.000 minggu ini!");
        tidak(lama, "Tagihan QRIS Rp 1.046 belum dibayar, ingatkan pelanggan?");
        tidak(lama, "Kode OTP GoPay Merchant kamu 123456. Jangan bagikan.");
        tidak(lama, "Pencairan Rp 11.112 berhasil ke rekening bank kamu.");
        tidak(baru, "Promo QRIS: cashback sampai Rp 10.000 minggu ini!");

        // Kata kunci khusus pengguna: apa adanya, koma = atau,
        // tanpa aturan QRIS bawaan.
        cocok("Transfer masuk, Dana masuk", "Dana masuk Rp 50.000 dari Budi");
        tidak("Transfer masuk", "Tagihan QRIS Rp 1.046 sudah dibayar");
        tidak("Pembayaran QRIS statis", "Tagihan QRIS Rp 1.046 sudah dibayar");

        if (gagal > 0) {
            System.out.println(gagal + " tes KeywordMatcher gagal");
            System.exit(1);
        }
        System.out.println("KeywordMatcherTest OK");
    }
}
