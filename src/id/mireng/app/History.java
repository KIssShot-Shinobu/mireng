package id.mireng.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Riwayat pengiriman webhook Mireng (backend; UI menyusul).
 *
 * Tiap percobaan kirim dicatat satu baris: jam, isi notifikasi
 * ringkas, kode HTTP, nomor percobaan, status sukses/gagal.
 * Item yang masih menunggu tidak disalin ke sini — status "antre"
 * dibaca langsung dari antrean aktif supaya tidak basi.
 *
 * Penyimpanan: JSON array di SharedPreferences "cfg", terenkripsi
 * lewat Crypto yang sama dengan antrean, maks 500 baris terbaru.
 * Secret dan URL webhook TIDAK pernah dicatat.
 *
 * Titik catat: Health.recordWebhookAttempt() memanggil
 * record(ctx, eventId, code, error) — saat itu item masih ada di
 * antrean (penghapusan sesudah sukses terjadi belakangan), jadi
 * judul/isi/attempt diambil dari antrean per eventId.
 */
final class History {

    private History() {}

    static final String KEY = "history_webhook";
    static final int MAX_ENTRIES = 500;
    static final int MAX_TEXT = 300;
    static final int MAX_ERROR = 200;

    static final String STATUS_SUKSES = "sukses";
    static final String STATUS_GAGAL = "gagal";
    static final String STATUS_ANTRE = "antre";
    static final String STATUS_SEMUA = "semua";

    static final String RANGE_HARI_INI = "hari_ini";
    static final String RANGE_7_HARI = "7_hari";
    static final String RANGE_SEMUA = "semua";

    private static final Object LOCK = new Object();

    /**
     * Catat satu percobaan kirim. code 2xx = sukses, selain itu
     * (termasuk 0 konfigurasi belum beres dan -1 gagal jaringan)
     * = gagal. Mengembalikan false bila riwayat lama tidak terbaca
     * (raw terenkripsi dipertahankan, tidak ditimpa) atau simpan
     * gagal — kegagalan mencatat riwayat tidak boleh mengganggu
     * pengiriman itu sendiri.
     */
    static boolean record(Context ctx, String eventId, int code, String error) {
        try {
            JSONObject item = findQueueItem(ctx, eventId);
            JSONObject entry = new JSONObject()
                .put("id", eventId == null ? "" : eventId)
                .put("ts", System.currentTimeMillis())
                .put("queued_ts", item == null ? 0 : item.optLong("ts", 0))
                .put("title", truncate(item == null ? "" : item.optString("title"), MAX_TEXT))
                .put("text", truncate(item == null ? "" : item.optString("text"), MAX_TEXT))
                .put("code", code)
                .put("attempt", item == null ? 0 : item.optInt("attempt", 0))
                .put("test", item != null && item.optBoolean("test", false))
                .put("status", code >= 200 && code < 300 ? STATUS_SUKSES : STATUS_GAGAL)
                .put("error", truncate(error == null ? "" : error, MAX_ERROR));
            synchronized (LOCK) {
                SharedPreferences p = prefs(ctx);
                JSONArray history = load(p);
                if (history == null) return false; // raw lama jangan ditimpa
                history.put(entry);
                while (history.length() > MAX_ENTRIES) history.remove(0);
                return p.edit()
                    .putString(KEY, Crypto.encrypt(history.toString()))
                    .commit();
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Riwayat tersimpan, terbaru dulu. Kosong bila belum ada/tidak terbaca. */
    static JSONArray snapshot(Context ctx) {
        synchronized (LOCK) {
            JSONArray history = load(prefs(ctx));
            JSONArray out = new JSONArray();
            if (history == null) return out;
            for (int i = history.length() - 1; i >= 0; i--) {
                JSONObject entry = history.optJSONObject(i);
                if (entry != null) out.put(entry);
            }
            return out;
        }
    }

    /** Item antrean aktif sebagai baris status "antre", terbaru dulu. */
    static JSONArray queueEntries(Context ctx) {
        JSONArray q = PaymentListener.queueSnapshot(ctx);
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < q.length(); i++) {
            JSONObject item = q.optJSONObject(i);
            if (item == null) continue;
            try {
                rows.add(new JSONObject()
                    .put("id", item.optString("id"))
                    .put("ts", item.optLong("ts", 0))
                    .put("queued_ts", item.optLong("ts", 0))
                    .put("title", truncate(item.optString("title"), MAX_TEXT))
                    .put("text", truncate(item.optString("text"), MAX_TEXT))
                    .put("code", 0)
                    .put("attempt", item.optInt("attempt", 0))
                    .put("test", item.optBoolean("test", false))
                    .put("status", STATUS_ANTRE)
                    .put("error", truncate(item.optString("last_error"), MAX_ERROR)));
            } catch (Exception ignored) {}
        }
        Collections.reverse(rows);
        JSONArray out = new JSONArray();
        for (JSONObject row : rows) out.put(row);
        return out;
    }

    /** Riwayat + antrean aktif digabung, terbaru dulu. */
    static JSONArray allEntries(Context ctx) {
        List<JSONObject> rows = new ArrayList<>();
        JSONArray history = snapshot(ctx);
        for (int i = 0; i < history.length(); i++) {
            JSONObject entry = history.optJSONObject(i);
            if (entry != null) rows.add(entry);
        }
        JSONArray queue = queueEntries(ctx);
        for (int i = 0; i < queue.length(); i++) {
            JSONObject entry = queue.optJSONObject(i);
            if (entry != null) rows.add(entry);
        }
        Collections.sort(rows, (a, b) ->
            Long.compare(b.optLong("ts", 0), a.optLong("ts", 0)));
        JSONArray out = new JSONArray();
        for (JSONObject row : rows) out.put(row);
        return out;
    }

    /**
     * Filter untuk halaman riwayat. status: semua/sukses/gagal/antre.
     * range: hari_ini (sejak tengah malam lokal) / 7_hari / semua.
     * query: cari teks di judul, isi, error, dan kode HTTP.
     * Nilai tak dikenal diperlakukan sebagai "semua".
     */
    static JSONArray filter(JSONArray entries, String status, String query,
                            String range, long now) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        long since = sinceFor(range, now);
        JSONArray out = new JSONArray();
        if (entries == null) return out;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            if (status != null && !STATUS_SEMUA.equals(status)
                    && !status.equals(entry.optString("status"))) continue;
            if (since > 0 && entry.optLong("ts", 0) < since) continue;
            if (!q.isEmpty()) {
                String haystack = (entry.optString("id") + " "
                    + entry.optString("title") + " "
                    + entry.optString("text") + " "
                    + entry.optString("error") + " HTTP "
                    + entry.optInt("code", 0)).toLowerCase(Locale.ROOT);
                if (!haystack.contains(q)) continue;
            }
            out.put(entry);
        }
        return out;
    }

    private static long sinceFor(String range, long now) {
        if (RANGE_7_HARI.equals(range)) return now - 7L * 24 * 3600_000L;
        if (RANGE_HARI_INI.equals(range)) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(now);
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            return cal.getTimeInMillis();
        }
        return 0;
    }

    private static JSONObject findQueueItem(Context ctx, String eventId) {
        if (eventId == null || eventId.isEmpty()) return null;
        JSONArray q = PaymentListener.queueSnapshot(ctx);
        for (int i = 0; i < q.length(); i++) {
            JSONObject item = q.optJSONObject(i);
            if (item != null && eventId.equals(item.optString("id"))) return item;
        }
        return null;
    }

    /**
     * Baca riwayat tersimpan (tertua dulu). Null hanya bila nilai
     * terenkripsi gagal didekripsi: raw-nya tidak boleh ditimpa
     * oleh catatan baru. JSON rusak diperlakukan kosong.
     */
    private static JSONArray load(SharedPreferences p) {
        String stored = p.getString(KEY, "[]");
        if (stored == null || stored.isEmpty()) stored = "[]";
        String raw = Crypto.decrypt(stored);
        if (raw == null && Crypto.isEncrypted(stored)) return null;
        try { return new JSONArray(raw); }
        catch (Exception e) { return new JSONArray(); }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
