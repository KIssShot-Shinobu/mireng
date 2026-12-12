package id.mireng.app;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Mireng — meneruskan notifikasi pembayaran merchant ke webhook milikmu.
 *
 * Secara bawaan hanya mendengarkan GoPay Merchant
 * (com.gojek.gopaymerchant) dan hanya notifikasi yang mengandung
 * "Pembayaran QRIS". Package aplikasi dan kata kuncinya bisa diganti
 * di layar utama, misalnya untuk aplikasi merchant lain.
 *
 * Notifikasi lain tidak dibaca isinya lebih jauh dan tidak dikirim
 * ke mana pun.
 */
public class PaymentListener extends NotificationListenerService {
    static final String DEFAULT_PACKAGE = "com.gojek.gopaymerchant";
    static final String DEFAULT_KEYWORD = "Pembayaran QRIS";

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        String pkg = p.getString("package", DEFAULT_PACKAGE);
        if (pkg == null || pkg.trim().isEmpty()) pkg = DEFAULT_PACKAGE;
        if (!pkg.trim().equals(sbn.getPackageName())) return;

        Bundle ex = sbn.getNotification() == null ? null : sbn.getNotification().extras;
        if (ex == null) return;
        String title = str(ex.getCharSequence(Notification.EXTRA_TITLE, ""));
        String text = str(ex.getCharSequence(Notification.EXTRA_TEXT, ""));
        String bigText = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT, ""));
        // Teks ringkas kadang tidak memuat nominal, atau nominalnya
        // terpotong; kalau teks panjangnya memuat nominal "Rp ..." yang
        // lebih lengkap (digit lebih banyak), kirim yang panjang.
        if (nominalDigits(bigText) > nominalDigits(text)) text = bigText;
        else if (text.isEmpty()) text = bigText;

        String keyword = p.getString("keyword", DEFAULT_KEYWORD);
        if (keyword != null && !keyword.trim().isEmpty()
                && !(title + " " + text + " " + bigText).contains(keyword.trim())) return;
        send(this, title, text);
    }

    private static String str(CharSequence cs) { return cs == null ? "" : cs.toString(); }

    /** Jumlah digit nominal "Rp ..." pertama; 0 bila tidak ada. */
    private static int nominalDigits(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("Rp\\s*([\\d][\\d.,]*)").matcher(s);
        return m.find() ? m.group(1).replaceAll("[^\\d]", "").length() : 0;
    }

    /** Kirim satu notifikasi ke webhook. Retry 3x dengan jeda naik. */
    static void send(Context ctx, String title, String text) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        String url = p.getString("url", ""), secret = p.getString("secret", "");
        if (url.isEmpty() || secret.isEmpty()) { log(p, "URL/secret belum diisi"); return; }
        // Secret tidak boleh jalan lewat HTTP polos. usesCleartextTraffic=false
        // di manifest baru berlaku API 23+, jadi guard ini menutup API 21-22.
        if (!url.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) {
            log(p, "URL harus https:// (ditolak, tidak dikirim)");
            return;
        }
        new Thread(() -> {
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    JSONObject body = new JSONObject()
                        .put("title", title).put("text", text).put("secret", secret);
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setRequestMethod("POST");
                    // Redirect tidak diikuti: URL webhook harus endpoint
                    // final, bukan alamat yang me-redirect (3xx).
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setConnectTimeout(10000); c.setReadTimeout(10000);
                    c.setDoOutput(true);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                    int code = c.getResponseCode();
                    log(p, "POST " + text + " -> HTTP " + code);
                    if (code >= 200 && code < 300) return;
                    // 3xx tidak diikuti dan 4xx (mis. 401 secret salah)
                    // tidak akan berubah di-retry, kecuali 408/429 yang
                    // memang sementara.
                    if (code >= 300 && code < 400) return;
                    if (code >= 400 && code < 500 && code != 408 && code != 429) return;
                } catch (Exception e) {
                    log(p, "Gagal kirim (" + attempt + "): " + e.getMessage());
                }
                if (attempt < 3) { // jeda hanya antar-percobaan: 5 lalu 10 detik
                    try { Thread.sleep(5000L * attempt); }
                    catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    static void log(SharedPreferences p, String msg) {
        p.edit().putString("last", new java.util.Date() + "  " + msg).apply();
    }
}
