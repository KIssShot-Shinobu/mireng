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
 * "Pembayaran QRIS". Pengguna bisa memilih aplikasi pembayaran lain
 * di picker (lihat Presets.java, opt-in per aplikasi, status
 * Terverifikasi/Beta jujur), dan jalur manual lama (package + kata
 * kunci sendiri) tetap jalan untuk konfigurasi yang sudah ada.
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
    // Karantina raw antrean yang tidak terbaca (gagal dekripsi / JSON
    // rusak): raw tersimpan APA ADANYA di key terpisah ini (slot
    // berikutnya *_2..*_5 bila karantina lama berbeda), supaya antrean
    // baru tidak menghancurkannya dan item lama bisa dipulihkan
    // otomatis bila dekripsi nanti berhasil lagi.
    static final String QUEUE_CORRUPT_KEY = "queue_corrupt";
    static final String QUEUE_UNDECRYPTABLE_KEY = "queue_undecryptable";
    static final String QUEUE_QUARANTINE_TS_KEY = "queue_quarantine_ts";
    private static final int MAX_QUARANTINE_SLOTS = 5;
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
    // Raw antrean terakhir yang kegagalan bacanya sudah dicatat di log
    // proses ini, supaya loadQueue berulang (queueSize/UI) tidak
    // membanjiri log 5 baris. Dijaga LOCK.
    private static String lastQueueReadFailLoggedFor = null;

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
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

        String haystack = title + " " + text + " " + bigText + " " + extraText;
        // Jalur preset: aplikasi pembayaran pilihan pengguna di picker.
        Presets.Preset preset = Presets.match(p, sbn.getPackageName(), haystack);
        String appId;
        long amount;
        if (preset != null) {
            appId = preset.id;
            amount = Presets.parseAmount(haystack);
        } else {
            // Jalur manual lama: package + kata kunci sendiri, supaya
            // konfigurasi sebelum picker ada tidak rusak.
            if (!Presets.manualEnabled(p)) return;
            String pkg = p.getString("package", DEFAULT_PACKAGE);
            if (pkg == null || pkg.trim().isEmpty()) pkg = DEFAULT_PACKAGE;
            if (!pkg.trim().equals(sbn.getPackageName())) return;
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
            } else if (!haystack.toLowerCase(Locale.ROOT)
                    .contains(keyword.trim().toLowerCase(Locale.ROOT))) {
                Health.recordNotificationSkipped(this);
                return;
            }
            appId = "manual";
            amount = Presets.parseAmount(haystack);
        }
        // Dedupe: callback ini juga dipanggil saat notifikasi yang
        // sama diperbarui. Kunci+postTime+isi yang sama persis dalam
        // ingatan persisten = update, bukan pembayaran baru.
        // Fingerprint HANYA dicatat sesudah enqueue+saveQueue sukses:
        // bila enqueue gagal (antrean tidak terbaca, simpan gagal),
        // update notifikasi yang sama harus bisa masuk lagi, bukan
        // terbuang sebagai "duplikat" padahal belum pernah antre.
        // Cek+enqueue+catat di bawah LOCK yang sama supaya dua callback
        // bersamaan tidak sama-sama lolos (LOCK reentrant di send()).
        String fingerprint = sbn.getKey() + "|" + sbn.getPostTime()
            + "|" + title + "|" + text;
        synchronized (LOCK) {
            if (isDuplicate(p, fingerprint)) return;
            Health.recordNotificationCaptured(this);
            String id = send(this, title, text, false, appId, amount);
            if (id != null) {
                recordSeen(p, fingerprint);
            } else {
                log(p, "Notifikasi gagal masuk antrean, fingerprint tidak "
                    + "dicatat: update yang sama bisa masuk lagi");
            }
        }
    }

    /** Cek duplikat saja, tanpa mencatat. Pemanggil memegang LOCK. */
    private static boolean isDuplicate(SharedPreferences p, String fingerprint) {
        JSONArray seen = loadSeen(p);
        if (seen == null) return false; // seen tidak terbaca: jangan blokir pembayaran
        long now = System.currentTimeMillis();
        for (int i = 0; i < seen.length(); i++) {
            JSONObject entry = seen.optJSONObject(i);
            if (entry == null) continue;
            if (now - entry.optLong("ts", 0) > 24L * 3600_000L) continue;
            if (fingerprint.equals(entry.optString("fp"))) return true;
        }
        return false;
    }

    /**
     * Catat fingerprint sesudah enqueue sukses. Pemanggil memegang LOCK.
     * Gagal catat (seen tidak terbaca / commit gagal) hanya berisiko
     * duplikat kirim — server mendedup event — dan dicatat di log;
     * raw seen lama tidak ditimpa bila dekripsinya gagal.
     */
    private static void recordSeen(SharedPreferences p, String fingerprint) {
        JSONArray seen = loadSeen(p);
        if (seen == null) {
            log(p, "PERINGATAN: daftar dedupe tidak terbaca, fingerprint "
                + "tidak dicatat (raw lama dipertahankan)");
            return;
        }
        long now = System.currentTimeMillis();
        JSONArray kept = new JSONArray();
        for (int i = 0; i < seen.length(); i++) {
            JSONObject entry = seen.optJSONObject(i);
            if (entry == null) continue;
            if (now - entry.optLong("ts", 0) > 24L * 3600_000L) continue;
            if (fingerprint.equals(entry.optString("fp"))) return; // sudah tercatat
            kept.put(entry);
        }
        try { kept.put(new JSONObject().put("fp", fingerprint).put("ts", now)); }
        catch (Exception ignored) {}
        while (kept.length() > MAX_SEEN) kept.remove(0);
        if (!p.edit().putString(SEEN_KEY, Crypto.encrypt(kept.toString())).commit()) {
            log(p, "PERINGATAN: daftar dedupe gagal disimpan");
        }
    }

    /**
     * Daftar fingerprint tersimpan, atau null bila nilainya terenkripsi
     * tapi gagal didekripsi (bedakan dari kosong "[]": raw-nya tidak
     * boleh ditimpa). JSON rusak diperlakukan kosong — dedupe saja
     * yang hilang, bukan pembayaran.
     */
    private static JSONArray loadSeen(SharedPreferences p) {
        String stored = p.getString(SEEN_KEY, "[]");
        String raw = Crypto.decrypt(stored);
        if (raw == null && Crypto.isEncrypted(stored)) return null;
        try { return new JSONArray(raw); }
        catch (Exception e) { return new JSONArray(); }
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
        return send(ctx, title, text, isTest, "", -1);
    }

    static String send(Context ctx, String title, String text, boolean isTest,
                       String appId, long amount) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        String id = UUID.randomUUID().toString();
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            if (q == null) {
                // Antrean lama tidak terbaca DAN raw-nya gagal
                // dikarantina: enqueue tidak boleh menimpanya. Event
                // ditolak terlihat (fingerprint tidak dicatat, jadi
                // update notifikasi yang sama bisa masuk lagi).
                log(p, "Event ditolak: antrean lama tidak terbaca dan "
                    + "raw-nya belum aman dikarantina");
                Health.warnQueueUndecryptable(ctx);
                return null;
            }
            try {
                JSONObject item = new JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("text", text);
                if (appId != null && !appId.isEmpty()) item.put("app", appId);
                if (amount > 0) item.put("amount", amount);
                q.put(item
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
        // Antrean lama yang dikarantina tetap harus terlihat walaupun
        // event baru ini berhasil antre di antrean baru.
        if (queueQuarantinePresent(ctx)) Health.warnQueueUndecryptable(ctx);
        Health.checkQueueWarning(ctx);
        flush(ctx);
        return id;
    }

    /** Salinan antrean untuk ditampilkan di UI (tertua dulu). */
    static JSONArray queueSnapshot(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            if (q == null) return new JSONArray();
            try { return new JSONArray(q.toString()); }
            catch (Exception e) { return new JSONArray(); }
        }
    }

    /**
     * Jumlah item yang masih menunggu di antrean yang terbaca.
     * Item di karantina tidak terhitung; keberadaannya dilaporkan
     * terpisah lewat queueQuarantinePresent()/layar kesehatan.
     */
    static int queueSize(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        synchronized (LOCK) {
            JSONArray q = loadQueue(p);
            return q == null ? 0 : q.length();
        }
    }

    /** true bila ada raw antrean lama yang dikarantina belum pulih. */
    static boolean queueQuarantinePresent(Context ctx) {
        return queueQuarantinePresent(
            ctx.getSharedPreferences("cfg", MODE_PRIVATE));
    }

    static boolean queueQuarantinePresent(SharedPreferences p) {
        for (String base : new String[]{QUEUE_UNDECRYPTABLE_KEY, QUEUE_CORRUPT_KEY}) {
            for (int slot = 0; slot < MAX_QUARANTINE_SLOTS; slot++) {
                String v = p.getString(quarantineKey(base, slot), null);
                if (v != null && !v.isEmpty()) return true;
            }
        }
        return false;
    }

    private static String quarantineKey(String base, int slot) {
        return slot == 0 ? base : base + "_" + (slot + 1);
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
                    if (q == null) {
                        // Antrean tidak terbaca dan raw belum aman
                        // dikarantina: jangan sentuh, coba lagi nanti.
                        Health.warnQueueUndecryptable(ctx);
                        scheduleRetry(ctx, RETRY_ALARM_MS);
                        return;
                    }
                    if (queueQuarantinePresent(p)) {
                        Health.warnQueueUndecryptable(ctx);
                    }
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
                    code = post(url, secret, head, p.getBoolean("mask_text", false));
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
                JSONArray remaining = drained ? loadQueue(p) : null;
                restart = flushRequested
                    || (remaining != null && remaining.length() > 0);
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

    private static int post(String url, String secret, JSONObject item,
                            boolean maskText) throws Exception {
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
            .put("title", maskText ? maskLongNumbers(item.optString("title"))
                                   : item.optString("title"))
            .put("text", maskText ? maskLongNumbers(item.optString("text"))
                                  : item.optString("text"));
        // Field tambahan picker multi-aplikasi; server lama yang hanya
        // membaca id/ts/title/text tidak terpengaruh.
        if (!item.optString("app").isEmpty()) body.put("app", item.optString("app"));
        if (item.optLong("amount", -1) > 0) body.put("amount", item.optLong("amount"));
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

    /**
     * Samarkan rangkaian digit panjang (nomor rekening/telepon) di
     * payload, kecuali nominal sesudah "Rp" yang dibutuhkan server.
     * Hanya payload yang disamarkan; antrean lokal tetap apa adanya.
     */
    static String maskLongNumbers(String text) {
        if (text == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(\\d[\\d ]{7,}\\d)").matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String before = text.substring(Math.max(0, m.start() - 3),
                m.start());
            if (before.endsWith("Rp") || before.endsWith("Rp ")) {
                continue; // nominal pembayaran: jangan disamarkan
            }
            String digits = m.group(1).replaceAll("[^\\d]", "");
            String masked = digits.length() > 4
                ? "****" + digits.substring(digits.length() - 4) : "****";
            m.appendReplacement(sb,
                java.util.regex.Matcher.quoteReplacement(masked));
        }
        m.appendTail(sb);
        return sb.toString();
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
            if (q == null) return; // antrean terblokir: jangan timpa raw-nya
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
            if (q == null) return;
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

    /**
     * Baca antrean persisten. Pemanggil memegang LOCK.
     *
     * Mengembalikan null HANYA bila antrean lama tidak terbaca
     * (dekripsi gagal / JSON rusak) DAN raw-nya belum berhasil
     * dikarantina: pemanggil tidak boleh menyimpan antrean apa pun
     * dalam keadaan ini, karena itu menimpa pembayaran yang belum
     * terkirim. Bila karantina raw berhasil (commit), antrean
     * direset kosong supaya pembayaran baru tetap bisa antre tanpa
     * menghancurkan raw lama; item karantina dipulihkan otomatis
     * oleh recoverQuarantinedQueue() begitu bisa dibaca lagi.
     * Antrean yang memang kosong ("[]"/belum ada) bukan kegagalan.
     */
    private static JSONArray loadQueue(SharedPreferences p) {
        String stored = p.getString(QUEUE_KEY, "[]");
        if (stored == null || stored.isEmpty()) stored = "[]";
        String raw = Crypto.decrypt(stored);
        if (raw == null && Crypto.isEncrypted(stored)) {
            // Terenkripsi tapi gagal didekripsi (kunci Keystore
            // hilang/rusak): BUKAN antrean kosong. Jangan pernah
            // memperlakukannya sebagai "[]" lalu menimpanya.
            return quarantineAndReset(p, QUEUE_UNDECRYPTABLE_KEY, stored,
                "Antrean gagal didekripsi, raw dikarantina ke "
                    + QUEUE_UNDECRYPTABLE_KEY
                    + " (item lama belum terkirim, tidak dibuang)");
        }
        JSONArray q;
        try {
            q = new JSONArray(raw);
        } catch (Exception e) {
            return quarantineAndReset(p, QUEUE_CORRUPT_KEY, stored,
                "Antrean rusak, raw dikarantina ke " + QUEUE_CORRUPT_KEY
                    + " (item lama belum terkirim, tidak dibuang): "
                    + e.getMessage());
        }
        return recoverQuarantinedQueue(p, q);
    }

    /**
     * Karantina raw antrean tak terbaca apa adanya, baru reset antrean
     * aktif. Mengembalikan antrean kosong bila raw sudah aman di
     * karantina, atau null bila karantina gagal (slot penuh/commit
     * gagal) sehingga raw di QUEUE_KEY adalah satu-satunya salinan
     * dan tidak boleh ditimpa.
     */
    private static JSONArray quarantineAndReset(SharedPreferences p,
            String baseKey, String stored, String logMsg) {
        if (!quarantineRaw(p, baseKey, stored)) {
            logQueueReadFailOnce(p, stored,
                "PERINGATAN: antrean tidak terbaca dan raw-nya gagal "
                    + "dikarantina; antrean dipertahankan apa adanya, "
                    + "event baru ditolak sampai bisa diselamatkan");
            return null;
        }
        logQueueReadFailOnce(p, stored, logMsg);
        // Reset hanya SESUDAH karantina ter-commit. Reset yang gagal
        // tidak fatal: raw lama tetap di QUEUE_KEY + karantina, dan
        // load berikutnya mencoba lagi; saveQueue pemanggil (mis.
        // enqueue baru) juga aman karena raw sudah tersalin.
        saveQueue(p, new JSONArray());
        return new JSONArray();
    }

    /**
     * Salin raw ke slot karantina pertama yang kosong (atau yang sudah
     * berisi raw yang sama persis). Karantina lama yang berbeda tidak
     * pernah ditimpa. true hanya bila raw terbukti tersimpan.
     */
    private static boolean quarantineRaw(SharedPreferences p,
            String baseKey, String stored) {
        for (int slot = 0; slot < MAX_QUARANTINE_SLOTS; slot++) {
            String existing = p.getString(quarantineKey(baseKey, slot), null);
            if (stored.equals(existing)) return true;
            if (existing == null || existing.isEmpty()) {
                return p.edit()
                    .putString(quarantineKey(baseKey, slot), stored)
                    .putLong(QUEUE_QUARANTINE_TS_KEY,
                        System.currentTimeMillis())
                    .commit();
            }
        }
        return false;
    }

    /** Hapus karantina atas keputusan eksplisit pengguna (tombol
     *  konfirmasi dua ketuk di MainActivity): jalur bersih untuk
     *  karantina korup lama yang tidak akan pernah pulih sendiri.
     *  Tidak pernah dipanggil otomatis. */
    static boolean discardQuarantine(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("cfg", MODE_PRIVATE);
        synchronized (LOCK) {
            SharedPreferences.Editor editor = p.edit();
            for (String base : new String[]{QUEUE_UNDECRYPTABLE_KEY, QUEUE_CORRUPT_KEY})
                for (int slot = 0; slot < MAX_QUARANTINE_SLOTS; slot++)
                    editor.remove(quarantineKey(base, slot));
            editor.remove(QUEUE_QUARANTINE_TS_KEY);
            boolean ok = editor.commit();
            if (ok) log(p, "Karantina antrean dihapus atas keputusan pengguna");
            return ok;
        }
    }

    /**
     * Pulihkan item karantina yang sekarang bisa dibaca lagi (mis.
     * kunci Keystore kembali) ke depan antrean aktif — item lama
     * terkirim lebih dulu — tanpa duplikat per id. Karantina hanya
     * dibersihkan sesudah antrean gabungan ter-commit; bila simpan
     * gagal, antrean aktif dikembalikan apa adanya dan karantina
     * dipertahankan untuk percobaan berikutnya (mengembalikan item
     * pulihan tanpa menyimpannya bisa mengirim ulang tanpa henti).
     */
    private static JSONArray recoverQuarantinedQueue(
            SharedPreferences p, JSONArray q) {
        if (!queueQuarantinePresent(p)) return q;
        JSONArray merged = new JSONArray();
        java.util.List<String> recoveredKeys = new java.util.ArrayList<>();
        for (String base : new String[]{QUEUE_UNDECRYPTABLE_KEY, QUEUE_CORRUPT_KEY}) {
            for (int slot = 0; slot < MAX_QUARANTINE_SLOTS; slot++) {
                String key = quarantineKey(base, slot);
                String stored = p.getString(key, null);
                if (stored == null || stored.isEmpty()) continue;
                String raw = Crypto.decrypt(stored);
                if (raw == null) continue; // masih tidak terbaca: pertahankan
                JSONArray old;
                try { old = new JSONArray(raw); }
                catch (Exception e) { continue; } // masih rusak: pertahankan
                for (int i = 0; i < old.length(); i++) {
                    JSONObject item = old.optJSONObject(i);
                    if (item == null) continue;
                    boolean hadNoId = item.optString("id").isEmpty();
                    if (hadNoId) {
                        try { item.put("id", UUID.randomUUID().toString()); }
                        catch (Exception ignored) {}
                    }
                    if (!containsItem(merged, item, hadNoId) && !containsItem(q, item, hadNoId)) {
                        merged.put(item);
                    }
                }
                recoveredKeys.add(key);
            }
        }
        if (recoveredKeys.isEmpty()) return q;
        for (int i = 0; i < q.length(); i++) merged.put(q.opt(i));
        if (!saveQueue(p, merged)) {
            log(p, "PERINGATAN: antrean karantina terbaca lagi tapi "
                + "gagal digabung ke antrean aktif; karantina dipertahankan");
            return q;
        }
        SharedPreferences.Editor editor = p.edit();
        for (String key : recoveredKeys) editor.remove(key);
        if (!queueQuarantinePresentAfter(p, recoveredKeys)) {
            editor.remove(QUEUE_QUARANTINE_TS_KEY);
        }
        // Bila bersih-bersih ini gagal, load berikutnya menggabung
        // lagi tapi dedup per id mencegah duplikat, lalu mencoba lagi.
        editor.commit();
        log(p, "Antrean karantina pulih: " + merged.length()
            + " item di antrean aktif");
        return merged;
    }

    private static boolean queueQuarantinePresentAfter(
            SharedPreferences p, java.util.List<String> removedKeys) {
        for (String base : new String[]{QUEUE_UNDECRYPTABLE_KEY, QUEUE_CORRUPT_KEY}) {
            for (int slot = 0; slot < MAX_QUARANTINE_SLOTS; slot++) {
                String key = quarantineKey(base, slot);
                if (removedKeys.contains(key)) continue;
                String v = p.getString(key, null);
                if (v != null && !v.isEmpty()) return true;
            }
        }
        return false;
    }

    private static boolean containsItem(JSONArray q, JSONObject item, boolean itemHadNoId) {
        for (int i = 0; i < q.length(); i++) {
            JSONObject other = q.optJSONObject(i);
            if (other == null) continue;
            String id = item.optString("id");
            if (!id.isEmpty() && id.equals(other.optString("id"))) return true;
            // Item lama tanpa id mendapat id baru tiap pemulihan,
            // jadi id saja tidak cukup: judul+isi+ts masuk antrean
            // yang sama persis adalah item yang sama.
            if (itemHadNoId && item.optLong("ts") > 0
                    && item.optString("title").equals(other.optString("title"))
                    && item.optString("text").equals(other.optString("text"))
                    && item.optLong("ts") == other.optLong("ts")) return true;
        }
        return false;
    }

    private static void logQueueReadFailOnce(SharedPreferences p,
            String stored, String msg) {
        String marker = stored.length() + ":" + stored.hashCode();
        if (marker.equals(lastQueueReadFailLoggedFor)) return;
        lastQueueReadFailLoggedFor = marker;
        log(p, msg);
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
            if (q == null) return;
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
