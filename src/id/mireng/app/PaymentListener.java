package id.mireng.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Parcelable;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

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
 *
 * Notifikasi yang cocok masuk antrean persisten (SharedPreferences)
 * SEBELUM dikirim, dan baru dihapus setelah server membalas 2xx —
 * atau penolakan atas isi payload itu sendiri (400/413/422) yang
 * tidak akan berubah oleh perbaikan konfigurasi apa pun. Penolakan
 * yang penyebabnya konfigurasi (401/403/404/3xx, secret/URL salah)
 * TIDAK membuang item: item ditahan sampai konfigurasi dibetulkan.
 * Jadi server mati / HP restart tidak menghilangkan
 * pembayaran: item menunggu di antrean sampai flush berikutnya
 * berhasil. Tiap item punya id UUID supaya server bisa menolak
 * duplikat (pengiriman ulang memang mungkin terjadi).
 */
public class PaymentListener extends NotificationListenerService {
    static final String DEFAULT_PACKAGE = "com.gojek.gopaymerchant";
    static final String DEFAULT_KEYWORD = "Pembayaran QRIS";

    private static final String QUEUE_KEY = "queue";
    private static final int MAX_QUEUE = 500;
    private static final int MAX_TEST_ITEMS = 3;
    private static final String SEEN_KEY = "seen_notifications";
    private static final int MAX_SEEN = 200;
    private static final long RETRY_ALARM_MS = 15L * 60_000L;
    // Jeda antar-percobaan ulang dalam satu proses flush. Setelah jeda
    // terakhir habis, flush berhenti; item tetap di antrean dan dicoba
    // lagi pada flush berikutnya (notifikasi baru, listener terhubung,
    // aplikasi dibuka, tombol tes).
    private static final long[] BACKOFF_MS = {30_000L, 120_000L, 300_000L, 900_000L, 1_800_000L};

    // Semua baca/tulis antrean di bawah kunci ini: enqueue bisa datang
    // dari thread notifikasi sementara flush jalan di thread sendiri.
    private static final Object LOCK = new Object();
    private static boolean flushing = false; // dijaga LOCK
    private static Thread flushThread = null; // dijaga LOCK
    // Pemicu flush yang datang selagi flush jalan: jangan sampai hilang
    // di jalur keluar mana pun (konfigurasi salah, backoff habis, dst).
    private static boolean flushRequested = false; // dijaga LOCK
    // Id item yang sedang dikirim/ditunggu retry oleh flush: antrean
    // penuh tidak boleh membuang item ini (kegagalan sementaranya
    // nanti tidak akan ada yang mengulang).
    private static String inFlightId = null; // dijaga LOCK

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        String pkg = p.getString("package", DEFAULT_PACKAGE);
        if (pkg == null || pkg.trim().isEmpty()) pkg = DEFAULT_PACKAGE;
        if (!pkg.trim().equals(sbn.getPackageName())) return;
        // Ringkasan grup bukan pembayaran itu sendiri; isinya duplikat
        // notifikasi anak yang juga datang terpisah.
        Notification notif = sbn.getNotification();
        if (notif != null && (notif.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle ex = notif == null ? null : notif.extras;
        if (ex == null) return;
        String title = str(ex.getCharSequence(Notification.EXTRA_TITLE, ""));
        String text = str(ex.getCharSequence(Notification.EXTRA_TEXT, ""));
        String bigText = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT, ""));
        String subText = str(ex.getCharSequence(Notification.EXTRA_SUB_TEXT, ""));
        StringBuilder extra = new StringBuilder(subText);
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence line : lines) extra.append(' ').append(str(line));
        // MessagingStyle: pesan-pesan di EXTRA_MESSAGES (Bundle per pesan).
        Parcelable[] messages = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (Parcelable parcel : messages) {
                if (parcel instanceof Bundle) {
                    extra.append(' ').append(str(((Bundle) parcel)
                        .getCharSequence(Notification.EXTRA_TEXT, "")));
                }
            }
        }
        String extraText = extra.toString().trim();
        // Teks ringkas kadang tidak memuat nominal, atau nominalnya
        // terpotong; kalau teks panjangnya memuat nominal "Rp ..." yang
        // lebih lengkap (digit lebih banyak), kirim yang panjang.
        if (nominalDigits(bigText) > nominalDigits(text)) text = bigText;
        else if (text.isEmpty()) text = bigText;
        if (nominalDigits(extraText) > nominalDigits(text)) text = extraText;
        else if (text.isEmpty()) text = extraText;

        String keyword = p.getString("keyword", DEFAULT_KEYWORD);
        boolean keywordEmpty = keyword == null || keyword.trim().isEmpty();
        if (keywordEmpty) {
            // Keyword kosong = semua notifikasi package diteruskan,
            // termasuk OTP/saldo/promo. Hanya jalan bila user sudah
            // mengonfirmasinya eksplisit di layar utama.
            if (!p.getBoolean("keyword_empty_confirmed", false)) {
                log(p, "Keyword kosong belum dikonfirmasi: notifikasi "
                    + sbn.getPackageName() + " tidak diteruskan");
                return;
            }
        } else {
            String haystack = (title + " " + text + " " + bigText + " " + extraText)
                .toLowerCase(Locale.ROOT);
            if (!haystack.contains(keyword.trim().toLowerCase(Locale.ROOT))) {
                Health.recordNotificationSkipped(this);
                return;
            }
        }
        // Dedupe: callback ini juga dipanggil saat notifikasi yang
        // sama diperbarui. Kunci+postTime+isi yang sama persis dalam
        // ingatan persisten = update, bukan pembayaran baru.
        if (isDuplicate(p, sbn, title, text)) return;
        Health.recordNotificationCaptured(this);
        send(this, title, text, false);
    }

    private static boolean isDuplicate(SharedPreferences p,
            StatusBarNotification sbn, String title, String text) {
        String fingerprint = sbn.getKey() + "|" + sbn.getPostTime()
            + "|" + title + "|" + text;
        synchronized (LOCK) {
            JSONArray seen;
            try {
                String raw = Crypto.decrypt(p.getString(SEEN_KEY, "[]"));
                seen = new JSONArray(raw == null ? "[]" : raw);
            } catch (Exception e) { seen = new JSONArray(); }
            long now = System.currentTimeMillis();
            JSONArray kept = new JSONArray();
            boolean duplicate = false;
            for (int i = 0; i < seen.length(); i++) {
                JSONObject entry = seen.optJSONObject(i);
                if (entry == null) continue;
                if (now - entry.optLong("ts", 0) > 24L * 3600_000L) continue;
                if (fingerprint.equals(entry.optString("fp"))) duplicate = true;
                kept.put(entry);
            }
            if (!duplicate) {
                try { kept.put(new JSONObject().put("fp", fingerprint).put("ts", now)); }
                catch (Exception ignored) {}
                while (kept.length() > MAX_SEEN) kept.remove(0);
                p.edit().putString(SEEN_KEY, Crypto.encrypt(kept.toString())).commit();
            }
            return duplicate;
        }
    }

    @Override public void onListenerConnected() {
        Health.recordListenerConnected(this);
        // Listener baru terhubung (mis. setelah HP restart): kirim
        // antrean yang mungkin tertinggal.
        flush(this);
    }

    @Override public void onListenerDisconnected() {
        // Kegagalan diam-diam yang paling berbahaya: catat, coba
        // sambung ulang otomatis, dan peringatkan lokal bila tetap mati.
        Health.recordListenerDisconnected(this);
    }

    private static String str(CharSequence cs) { return cs == null ? "" : cs.toString(); }

    /** Jumlah digit nominal "Rp ..." pertama; 0 bila tidak ada. */
    private static int nominalDigits(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("Rp\\s*([\\d][\\d.,]*)").matcher(s);
        return m.find() ? m.group(1).replaceAll("[^\\d]", "").length() : 0;
    }

    /**
     * Masukkan satu notifikasi ke antrean persisten, lalu flush.
     * Item tersimpan dulu (commit sinkron) sebelum percobaan kirim
     * pertama, jadi proses mati di tengah jalan tidak menghilangkannya.
     *
     * Mengembalikan id event (null bila gagal masuk antrean) supaya
     * tombol tes bisa melacak event-nya sendiri di layar kesehatan.
     */
    static String send(Context ctx, String title, String text) {
        return send(ctx, title, text, false);
    }

    static String send(Context ctx, String title, String text, boolean isTest) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        String id = UUID.randomUUID().toString();
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            try {
                q.put(new JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("text", text)
                    .put("attempt", 0)
                    .put("test", isTest)
                    .put("last_error", "")
                    .put("ts", System.currentTimeMillis()));
            } catch (Exception e) {
                log(p, "Gagal masuk antrean: " + e.getMessage());
                return null;
            }
            // Item tes dibatasi dan tidak pernah menggeser pembayaran
            // asli: antrean penuh / tes menumpuk = tes ditolak.
            int testCount = 0;
            for (int i = 0; i < q.length(); i++) {
                JSONObject item = q.optJSONObject(i);
                if (item != null && item.optBoolean("test", false)) testCount++;
            }
            if (isTest && (testCount > MAX_TEST_ITEMS || q.length() > MAX_QUEUE)) {
                log(p, "Event tes ditolak: antrean penuh/tes menumpuk ("
                    + q.length() + " menunggu)");
                return null;
            }
            // Antrean penuh: buang item tes tertua dulu. Pembayaran
            // asli hanya dibuang bila antrean penuh pembayaran asli
            // semua, dan itu dicatat + diperingatkan, tidak diam-diam.
            while (q.length() > MAX_QUEUE) {
                int dropIdx = -1;
                for (int i = 0; i < q.length(); i++) {
                    JSONObject cand = q.optJSONObject(i);
                    if (cand == null) continue;
                    String candId = cand.optString("id");
                    if (inFlightId != null && inFlightId.equals(candId)) continue;
                    if (cand.optBoolean("test", false)) { dropIdx = i; break; }
                    if (dropIdx < 0) dropIdx = i;
                }
                if (dropIdx < 0) break;
                JSONObject dropped = q.optJSONObject(dropIdx);
                q.remove(dropIdx);
                boolean wasTest = dropped != null && dropped.optBoolean("test", false);
                if (!wasTest) {
                    int droppedCount = p.getInt("queue_dropped_count", 0) + 1;
                    p.edit().putInt("queue_dropped_count", droppedCount).commit();
                    Health.warnQueueDropped(ctx, droppedCount);
                }
                log(p, "Antrean penuh (" + MAX_QUEUE + "), item "
                    + (wasTest ? "tes " : "pembayaran ") + "tertua dibuang: "
                    + (dropped == null ? "?" : dropped.optString("text")));
            }
            if (!saveQueue(p, q)) {
                log(p, "Gagal menyimpan antrean: event tidak masuk antrean");
                return null;
            }
        }
        Health.checkQueueWarning(ctx);
        flush(ctx);
        return id;
    }

    /** Salinan antrean untuk ditampilkan di UI (tertua dulu). */
    static JSONArray queueSnapshot(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        synchronized (LOCK) {
            try { return new JSONArray(loadQueue(p).toString()); }
            catch (Exception e) { return new JSONArray(); }
        }
    }

    /** Jumlah item yang masih menunggu di antrean. */
    static int queueSize(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        synchronized (LOCK) { return loadQueue(p).length(); }
    }

    /**
     * Mulai flush antrean bila belum ada yang jalan. Satu flush pada
     * satu waktu: panggilan bersamaan tidak mengirim item yang sama
     * dua kali; item baru yang masuk saat flush jalan akan diambil
     * flush yang sedang berjalan itu (urutan FIFO tetap terjaga).
     */
    static void flush(Context ctx) {
        Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            if (flushing) {
                // Flush sedang jalan, mungkin tidur backoff lama.
                // Catat pemicunya (supaya tidak hilang bila flush lama
                // sedang di jalur pulang) dan bangunkan supaya
                // percobaan berikutnya sekarang juga: pemicu flush
                // (aplikasi dibuka, tombol tes, notifikasi baru) adalah
                // tanda keadaan mungkin sudah berubah, mis. konfigurasi
                // baru saja dibetulkan.
                flushRequested = true;
                if (flushThread != null) flushThread.interrupt();
                return;
            }
            flushing = true;
            flushThread = new Thread(() -> flushLoop(app));
            flushThread.start();
        }
    }

    private static void flushLoop(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        int backoff = 0;
        boolean drained = false;
        synchronized (LOCK) { flushRequested = false; }
        try {
            while (true) {
                JSONObject head;
                synchronized (LOCK) {
                    JSONArray q = loadQueue(p);
                    if (q.length() == 0) { drained = true; return; }
                    head = q.optJSONObject(0);
                    if (head == null) { // item rusak: buang, jangan macet selamanya
                        q.remove(0);
                        saveQueue(p, q);
                        log(p, "Item antrean rusak dibuang");
                        continue;
                    }
                    if (head.optString("id").isEmpty()) {
                        // Item lama/rusak tanpa id: beri id sekarang dan
                        // simpan, supaya dedup server dan penghapusan
                        // per-id bekerja (id "" bisa menghapus item lain).
                        try { head.put("id", UUID.randomUUID().toString()); }
                        catch (Exception ignored) {}
                        saveQueue(p, q);
                    }
                    inFlightId = head.optString("id");
                }

                // Konfigurasi dibaca ulang tiap percobaan: pengguna bisa
                // membetulkan URL/secret selagi item menunggu. Konfigurasi
                // salah BUKAN alasan membuang item.
                String url = p.getString("url", "");
                String secret = Crypto.decrypt(p.getString("secret", ""));
                if (secret == null) secret = "";
                if (url.isEmpty() || secret.isEmpty()) {
                    Health.recordWebhookAttempt(ctx, head.optString("id"), 0,
                        "URL/secret belum diisi");
                    setLastError(p, head, "URL/secret belum diisi");
                    log(p, "URL/secret belum diisi — " + queueSize(ctx)
                        + " item tetap di antrean");
                    clearInFlight(head);
                    scheduleRetry(ctx, RETRY_ALARM_MS);
                    return;
                }
                // Secret tidak boleh jalan lewat HTTP polos.
                // usesCleartextTraffic=false di manifest baru berlaku
                // API 23+, jadi guard ini menutup API 21-22.
                if (!isValidHttpsUrl(url)) {
                    Health.recordWebhookAttempt(ctx, head.optString("id"), 0,
                        "URL webhook tidak valid (wajib https:// + host)");
                    setLastError(p, head, "URL harus https://");
                    log(p, "URL webhook tidak valid (ditolak) — " + queueSize(ctx)
                        + " item tetap di antrean");
                    clearInFlight(head);
                    scheduleRetry(ctx, RETRY_ALARM_MS);
                    return;
                }

                int code;
                String attemptError = "";
                // Nomor attempt dinaikkan dan disimpan SEBELUM POST:
                // proses mati di tengah kirim tetap terhitung, dan
                // server melihat attempt yang naik pada event_id yang
                // sama (sinyal retry, bukan pembayaran baru).
                bumpAttempt(p, head);
                long attemptStart = System.currentTimeMillis();
                try {
                    code = post(url, secret, head);
                } catch (Exception e) {
                    code = -1;
                    attemptError = String.valueOf(e.getMessage());
                    setLastError(p, head, "Gagal kirim: " + e.getMessage());
                    log(p, "Gagal kirim " + head.optString("text") + ": " + e.getMessage()
                        + " — tetap di antrean (" + queueSize(ctx) + " menunggu)");
                }
                Health.recordWebhookAttempt(ctx, head.optString("id"), code, attemptError);

                if (code >= 200 && code < 300) {
                    Health.recordWebhookSuccess(ctx, head.optString("id"), code);
                    log(p, "POST " + head.optString("text") + " -> HTTP " + code);
                    removeFromQueue(p, head.optString("id"));
                    Health.checkQueueWarning(ctx);
                    clearInFlight(head);
                    backoff = 0;
                    continue;
                }
                // Hanya penolakan atas ISI payload itu sendiri yang
                // dibuang permanen: 400/413/422 tidak akan berubah oleh
                // perbaikan konfigurasi apa pun.
                if (code == 400 || code == 413 || code == 422) {
                    setLastError(p, head, "HTTP " + code + " (payload ditolak permanen)");
                    log(p, "POST " + head.optString("text") + " -> HTTP " + code
                        + " (payload ditolak permanen, dibuang dari antrean)");
                    Health.recordWebhookDropped(ctx, head.optString("id"), code);
                    removeFromQueue(p, head.optString("id"));
                    clearInFlight(head);
                    backoff = 0;
                    continue;
                }
                // 401/403 (secret salah/rotasi), 404 (path URL salah),
                // 3xx (endpoint redirect), dan 4xx lain selain 408/429:
                // penyebabnya konfigurasi yang BISA dibetulkan user, jadi
                // item DITAHAN di antrean — sama seperti URL/secret
                // kosong. Flush berhenti (tanpa hammering backoff);
                // setelah konfigurasi dibetulkan, pemicu berikutnya
                // (aplikasi dibuka/tombol tes/notifikasi baru) mengirim
                // semuanya dengan id yang sama. Antrean yang macet
                // terlihat di UI; pembayaran yang terbuang tidak.
                if (code >= 300 && code < 500 && code != 408 && code != 429) {
                    setLastError(p, head, "HTTP " + code + " — cek URL/secret");
                    log(p, "POST " + head.optString("text") + " -> HTTP " + code
                        + " — cek URL/secret; " + queueSize(ctx)
                        + " item tetap di antrean");
                    clearInFlight(head);
                    scheduleRetry(ctx, RETRY_ALARM_MS);
                    return;
                }

                // Kegagalan sementara (jaringan, 5xx, 408, 429): berhenti
                // di item ini — jangan lompat ke item berikutnya (FIFO) —
                // tunggu backoff, lalu coba lagi item yang sama.
                if (code > 0) {
                    setLastError(p, head, "HTTP " + code);
                    log(p, "POST " + head.optString("text") + " -> HTTP " + code
                        + " — tetap di antrean (" + queueSize(ctx) + " menunggu)");
                }
                if (backoff >= BACKOFF_MS.length) {
                    clearInFlight(head);
                    scheduleRetry(ctx, RETRY_ALARM_MS);
                    return; // flush berikutnya mencoba lagi
                }
                Thread.interrupted(); // buang interrupt basi dari saat POST
                try { Thread.sleep(BACKOFF_MS[backoff++]); }
                catch (InterruptedException e) {
                    // Dibangunkan flush() baru: coba lagi, backoff mulai
                    // dari awal — tapi beri jeda minimum 10 detik sejak
                    // percobaan terakhir, supaya notifikasi yang sering
                    // masuk saat server mati tidak memukul head yang
                    // sama terus-menerus.
                    backoff = 0;
                    long sisa = attemptStart + 10_000L - System.currentTimeMillis();
                    while (sisa > 0) {
                        try { Thread.sleep(sisa); break; }
                        catch (InterruptedException ignored) {
                            sisa = attemptStart + 10_000L - System.currentTimeMillis();
                        }
                    }
                }
            }
        } finally {
            boolean restart;
            synchronized (LOCK) {
                flushing = false;
                flushThread = null;
                inFlightId = null;
                // Pemicu yang datang selagi flush ini jalan (termasuk
                // di jalur pulang konfigurasi-salah/backoff-habis)
                // tidak boleh hilang; item yang masuk persis saat
                // antrean terlihat kosong juga tidak. Restart sekali:
                // flush berikutnya membersihkan flag di awal, jadi
                // konfigurasi salah tidak berputar selamanya.
                restart = flushRequested
                    || (drained && loadQueue(p).length() > 0);
                flushRequested = false;
            }
            if (restart) flush(ctx);
        }
    }

    /**
     * Satu percobaan POST. Mengembalikan kode HTTP.
     *
     * Request membawa
     * tanda tangan HMAC-SHA256 di header:
     *   X-Mireng-Timestamp: <epoch ms saat percobaan kirim ini>
     *   X-Mireng-Signature: sha256=<hex HMAC(secret, timestamp + "." + body)>
     * Server yang sudah mendukung HMAC wajib memverifikasi tanda
     * tangan itu (constant-time) dan menolak timestamp yang terlalu
     * tua (mis. > 5 menit) supaya request lama tidak bisa di-replay.
     * Timestamp adalah waktu KIRIM, bukan "ts" notifikasi: item yang
     * menunggu lama di antrean tetap bertanda tangan segar pada tiap
     * percobaan ulang, jadi batas umur tidak membuang pembayaran sah.
     */
    static boolean isValidHttpsUrl(String url) {
        if (url == null) return false;
        try {
            URL parsed = new URL(url.trim());
            return "https".equalsIgnoreCase(parsed.getProtocol())
                && parsed.getHost() != null && !parsed.getHost().isEmpty()
                && parsed.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Jadwalkan flush terjadwal; alarm inexact, tanpa izin khusus. */
    static void scheduleRetry(Context ctx, long delayMs) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(ctx, RetryReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 2001, intent, flags);
            long at = System.currentTimeMillis() + delayMs;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Exception ignored) {
            // Alarm gagal bukan alasan crash; pemicu lain tetap ada.
        }
    }

    static void scheduleRetryIfQueued(Context ctx) {
        if (queueSize(ctx) > 0) scheduleRetry(ctx, RETRY_ALARM_MS);
    }

    private static int post(String url, String secret, JSONObject item) throws Exception {
        // "id" dipertahankan untuk server lama; "event_id" adalah nama
        // yang sama untuk dedupe, "attempt" naik tiap percobaan kirim
        // event yang sama. Title/text dikirim apa adanya (raw): parsing
        // nominal urusan server, event yang tidak terbaca nominalnya
        // tetap sampai, bukan dibuang di HP.
        JSONObject body = new JSONObject()
            .put("id", item.optString("id"))
            .put("event_id", item.optString("id"))
            .put("attempt", item.optInt("attempt", 1))
            .put("ts", item.optLong("ts"))
            .put("title", item.optString("title"))
            .put("text", item.optString("text"));
        // Secret TIDAK lagi dikirim di body (sejak 0.2.0): bukti
        // keaslian hanya header HMAC di bawah. BREAKING: server lama
        // yang hanya memeriksa secret body harus pindah ke HMAC dulu
        // sebelum APK ini dipasang.
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(System.currentTimeMillis());
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        // Redirect tidak diikuti: URL webhook harus endpoint final,
        // bukan alamat yang me-redirect (3xx).
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("X-Mireng-Timestamp", timestamp);
        c.setRequestProperty("X-Mireng-Signature",
            "sha256=" + hmacSha256Hex(secret, timestamp + "." + body.toString()));
        c.setConnectTimeout(10000); c.setReadTimeout(10000);
        c.setDoOutput(true);
        try (OutputStream os = c.getOutputStream()) {
            os.write(payload);
        }
        int code = c.getResponseCode();
        c.disconnect();
        return code;
    }

    /** HMAC-SHA256 sebagai hex huruf kecil. */
    private static String hmacSha256Hex(String secret, String data) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
            secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    // --- Antrean persisten: JSON array di SharedPreferences "cfg" ---
    // Semua pemanggil memegang LOCK.

    /** Naikkan attempt item ini di antrean persisten, sebelum POST. */
    private static void bumpAttempt(SharedPreferences p, JSONObject head) {
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            for (int i = 0; i < q.length(); i++) {
                JSONObject item = q.optJSONObject(i);
                if (item != null && head.optString("id").equals(item.optString("id"))) {
                    int attempt = item.optInt("attempt", 0) + 1;
                    try {
                        item.put("attempt", attempt);
                        item.put("last_attempt_ts", System.currentTimeMillis());
                        head.put("attempt", attempt);
                    } catch (Exception ignored) {}
                    saveQueue(p, q);
                    return;
                }
            }
        }
    }

    /** Catat penyebab item ini masih menunggu, untuk UI antrean. */
    private static void setLastError(SharedPreferences p, JSONObject head, String error) {
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            for (int i = 0; i < q.length(); i++) {
                JSONObject item = q.optJSONObject(i);
                if (item != null && head.optString("id").equals(item.optString("id"))) {
                    try {
                        item.put("last_error", error == null ? "" : error);
                        head.put("last_error", error == null ? "" : error);
                    } catch (Exception ignored) {}
                    saveQueue(p, q);
                    return;
                }
            }
        }
    }

    private static void clearInFlight(JSONObject head) {
        synchronized (LOCK) {
            if (head != null && head.optString("id").equals(inFlightId)) inFlightId = null;
        }
    }

    private static JSONArray loadQueue(SharedPreferences p) {
        String raw = Crypto.decrypt(p.getString(QUEUE_KEY, "[]"));
        if (raw == null) raw = "[]";
        try {
            return new JSONArray(raw == null ? "[]" : raw);
        } catch (Exception e) {
            // Antrean rusak tidak boleh memacetkan pengiriman selamanya,
            // tapi jangan hilang tanpa jejak: karantina raw-nya sekali
            // ke key lain supaya bisa diselamatkan manual, baru reset.
            if (raw != null && !raw.equals(p.getString("queue_corrupt", null))) {
                p.edit().putString("queue_corrupt", Crypto.encrypt(raw)).commit();
                log(p, "Antrean rusak, raw dikarantina ke queue_corrupt, direset: "
                    + e.getMessage());
            }
            return new JSONArray();
        }
    }

    private static boolean saveQueue(SharedPreferences p, JSONArray q) {
        // commit(), bukan apply(): item harus benar-benar tersimpan
        // sebelum dianggap masuk antrean / terhapus. Hasilnya dicek:
        // commit gagal (mis. disk penuh) tidak boleh diam-diam
        // menggugurkan janji "tersimpan sebelum kirim".
        boolean ok = p.edit()
            .putString(QUEUE_KEY, Crypto.encrypt(q.toString())).commit();
        if (!ok) log(p, "PERINGATAN: antrean gagal disimpan ke disk!");
        return ok;
    }

    private static void removeFromQueue(SharedPreferences p, String id) {
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            for (int i = 0; i < q.length(); i++) {
                JSONObject item = q.optJSONObject(i);
                if (item != null && id.equals(item.optString("id"))) {
                    q.remove(i);
                    break;
                }
            }
            saveQueue(p, q);
        }
    }

    // Riwayat singkat (terbaru di atas, maks 5 baris): log penting
    // (item dibuang, antrean rusak) tidak langsung tertimpa log POST
    // rutin berikutnya sebelum sempat dibaca user.
    static String lastLog(Context ctx) {
        String raw = Crypto.decrypt(
            ctx.getSharedPreferences("cfg", MODE_PRIVATE).getString("last", "-"));
        return raw == null ? "-" : raw;
    }

    static void log(SharedPreferences p, String msg) {
        synchronized (LOCK) {
            String line = new java.util.Date() + "  " + msg;
            String old = Crypto.decrypt(p.getString("last", ""));
            if (old == null) old = "";
            String[] lines = (old == null || old.isEmpty())
                ? new String[0] : old.split("\n");
            StringBuilder sb = new StringBuilder(line);
            for (int i = 0; i < lines.length && i < 4; i++) {
                sb.append("\n").append(lines[i]);
            }
            p.edit().putString("last", Crypto.encrypt(sb.toString())).apply();
        }
    }
}
