package id.mireng.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Layar kesehatan Mireng (v0.2): membuat kegagalan terlihat, bukan diam-diam.
 *
 * Kelas ini hanya MEMBACA status antrean/webhook dan mencatat cap waktu
 * kejadian; ia tidak mengirim, menghapus, atau mengubah item antrean.
 * Titik catatnya dipanggil dari PaymentListener:
 *   recordNotificationCaptured() — notifikasi cocok tertangkap
 *   recordListenerConnected/Disconnected()
 *   recordWebhookAttempt(eventId, code, error) — code 0 = belum terkirim
 *       (konfigurasi salah), -1 = gagal jaringan, selain itu kode HTTP
 *   recordWebhookSuccess(eventId, code)
 *
 * Jumlah antrean dibaca lewat PaymentListener.queueSize(). Umur item
 * tertua dibaca read-only dari JSON antrean di SharedPreferences "cfg"
 * (key "queue", field "ts" per item) — andaian antarmuka untuk bagian
 * antrean: kalau penyimpanan antrean berubah, sediakan pengganti
 * oldestQueueTs() dan kelas ini tidak perlu tahu sisanya.
 */
final class Health {

    private Health() {}

    // Ambang peringatan antrean menumpuk: banyak item ATAU item tertua
    // sudah lama menunggu. Keduanya tanda macet yang perlu dilihat manusia.
    private static final int QUEUE_WARN_COUNT = 10;
    private static final long QUEUE_WARN_AGE_MS = 30L * 60_000L;

    // Peringatan yang sama tidak diulang lebih sering dari ini, supaya
    // HP merchant tidak dibanjiri notifikasi Mireng sendiri.
    private static final long WARN_THROTTLE_MS = 60L * 60_000L;

    private static final int WARN_NOTIFICATION_ID = 1001;
    private static final String WARN_CHANNEL = "mireng_health";

    // null = belum diketahui di proses ini (proses baru mulai, listener
    // mungkin sudah terhubung di proses sebelumnya). Jangan mengarang
    // status dari SharedPreferences: nilai tersimpan bisa basi persis
    // pada kegagalan yang ingin kita tampilkan.
    private static volatile Boolean listenerConnected = null;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    // --- Pencatatan kejadian (dipanggil PaymentListener) ---

    static void recordNotificationCaptured(Context ctx) {
        prefs(ctx).edit()
            .putLong("health_last_notification_ts", System.currentTimeMillis())
            .apply();
    }

    static void recordListenerConnected(Context ctx) {
        listenerConnected = Boolean.TRUE;
        prefs(ctx).edit()
            .putLong("health_listener_connected_ts", System.currentTimeMillis())
            .apply();
        cancelRebindSchedule();
        // Bersihkan peringatan listener, tapi jangan ikut menghapus
        // peringatan antrean yang masih berlaku.
        String kind = prefs(ctx).getString("health_last_warning_kind", "");
        if ("listener".equals(kind) || "access".equals(kind)) clearWarning(ctx);
        checkQueueWarning(ctx);
    }

    static void recordListenerDisconnected(Context ctx) {
        listenerConnected = Boolean.FALSE;
        prefs(ctx).edit()
            .putLong("health_listener_disconnected_ts", System.currentTimeMillis())
            .apply();
        scheduleRebind(ctx.getApplicationContext());
    }

    static void recordWebhookAttempt(Context ctx, String eventId, int code, String error) {
        prefs(ctx).edit()
            .putLong("health_last_attempt_ts", System.currentTimeMillis())
            .putString("health_last_attempt_id", eventId == null ? "" : eventId)
            .putInt("health_last_attempt_code", code)
            .putString("health_last_attempt_error", error == null ? "" : error)
            .apply();
    }

    static void recordWebhookSuccess(Context ctx, String eventId, int code) {
        prefs(ctx).edit()
            .putLong("health_last_success_ts", System.currentTimeMillis())
            .putString("health_last_success_id", eventId == null ? "" : eventId)
            .putInt("health_last_success_code", code)
            .apply();
        checkQueueWarning(ctx);
    }

    /** Mulai pelacakan tes ujung-ke-ujung untuk satu event tes. */
    static void beginTest(Context ctx, String eventId) {
        prefs(ctx).edit()
            .putString("health_test_id", eventId == null ? "" : eventId)
            .putLong("health_test_started_ts", System.currentTimeMillis())
            .apply();
    }

    // --- Pemeriksaan status ---

    /** null = belum diketahui di proses ini. Untuk kartu status UI. */
    static Boolean listenerConnected() { return listenerConnected; }

    static boolean notificationAccessGranted(Context ctx) {
        String enabled = Settings.Secure.getString(
            ctx.getContentResolver(), "enabled_notification_listeners");
        if (enabled == null || enabled.isEmpty()) return false;
        ComponentName mine = new ComponentName(ctx, PaymentListener.class);
        for (String flat : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(flat);
            if (mine.equals(cn)) return true;
        }
        return false;
    }

    static boolean batteryExempt(Context ctx) {
        // Di bawah API 23 belum ada optimasi baterai Doze.
        if (Build.VERSION.SDK_INT < 23) return true;
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
    }

    /** Umur antrean: waktu item tertua masuk, 0 bila antrean kosong. */
    static long oldestQueueTs(Context ctx) {
        String raw = prefs(ctx).getString("queue", "[]");
        try {
            JSONArray q = new JSONArray(raw == null ? "[]" : raw);
            long oldest = 0;
            for (int i = 0; i < q.length(); i++) {
                JSONObject item = q.optJSONObject(i);
                if (item == null) continue;
                long ts = item.optLong("ts", 0);
                if (ts > 0 && (oldest == 0 || ts < oldest)) oldest = ts;
            }
            return oldest;
        } catch (Exception e) {
            return 0; // antrean rusak ditangani bagian antrean, bukan di sini
        }
    }

    // --- Sambung ulang listener ---

    /**
     * Minta sistem menyambung ulang listener. Hanya bekerja bila akses
     * notifikasi masih diberikan; requestRebind baru ada di API 24.
     * Mengembalikan false bila tidak bisa (API lama / akses mati) —
     * pemanggil menampilkan arahan manual (toggle akses di Pengaturan).
     */
    static boolean requestRebind(Context ctx) {
        if (Build.VERSION.SDK_INT < 24) return false;
        if (!notificationAccessGranted(ctx)) return false;
        NotificationListenerService.requestRebind(
            new ComponentName(ctx, PaymentListener.class));
        return true;
    }

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable rebindTask = null;

    /**
     * Setelah disconnect: coba rebind pada 5/30/120 detik, dan bila
     * setelah ~30 detik listener masih mati, tampilkan peringatan lokal.
     * Jeda peringatan menghindari alarm palsu saat sistem memang sedang
     * menyambung ulang sendiri (mis. setelah update aplikasi).
     */
    private static synchronized void scheduleRebind(final Context app) {
        cancelRebindScheduleLocked();
        final long[] delays = {5_000L, 30_000L, 120_000L};
        rebindTask = new Runnable() {
            private int step = 0;
            @Override public void run() {
                if (Boolean.TRUE.equals(listenerConnected)) return;
                if (!notificationAccessGranted(app)) {
                    warn(app, "access",
                        "Mireng berhenti mendengarkan",
                        "Akses notifikasi Mireng mati. Ketuk untuk membuka Mireng, "
                            + "lalu aktifkan lagi akses notifikasinya.");
                    return;
                }
                requestRebind(app);
                if (step == 1) { // ~35 detik masih mati: buat terlihat
                    warn(app, "listener",
                        "Mireng terputus dari notifikasi",
                        "Listener Mireng belum tersambung lagi. Pembayaran QRIS "
                            + "bisa terlewat. Ketuk untuk membuka Mireng.");
                }
                if (step < delays.length - 1) {
                    HANDLER.postDelayed(this, delays[++step] - delays[step - 1]);
                }
            }
        };
        HANDLER.postDelayed(rebindTask, delays[0]);
    }

    private static synchronized void cancelRebindSchedule() {
        cancelRebindScheduleLocked();
    }

    private static void cancelRebindScheduleLocked() {
        if (rebindTask != null) {
            HANDLER.removeCallbacks(rebindTask);
            rebindTask = null;
        }
    }

    // --- Peringatan lokal ---

    /** Peringatkan bila antrean menumpuk; bersihkan bila sudah surut. */
    static void checkQueueWarning(Context ctx) {
        int count = PaymentListener.queueSize(ctx);
        long oldest = oldestQueueTs(ctx);
        long age = oldest == 0 ? 0 : System.currentTimeMillis() - oldest;
        if (count >= QUEUE_WARN_COUNT || age >= QUEUE_WARN_AGE_MS) {
            warn(ctx, "queue",
                "Antrean webhook Mireng menumpuk",
                count + " pembayaran belum terkirim ke webhook"
                    + (oldest == 0 ? "." : ", yang tertua sejak " + fmt(oldest) + ".")
                    + " Ketuk untuk membuka Mireng.");
        } else if (count == 0) {
            clearWarning(ctx);
        }
    }

    private static void warn(Context ctx, String kind, String title, String text) {
        SharedPreferences p = prefs(ctx);
        long now = System.currentTimeMillis();
        boolean sameKind = kind.equals(p.getString("health_last_warning_kind", ""));
        long lastWarn = p.getLong("health_last_warning_ts", 0);
        if (sameKind && now - lastWarn < WARN_THROTTLE_MS) return;
        p.edit()
            .putString("health_last_warning_kind", kind)
            .putLong("health_last_warning_ts", now)
            .apply();

        NotificationManager nm =
            (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                WARN_CHANNEL, "Peringatan Mireng", NotificationManager.IMPORTANCE_HIGH));
        }
        Intent open = new Intent(ctx, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
            | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(ctx, WARN_CHANNEL)
            : new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true);
        try {
            nm.notify(WARN_NOTIFICATION_ID, b.build());
        } catch (SecurityException e) {
            // Izin notifikasi dicabut pengguna: peringatan lokal memang
            // tidak bisa tampil; status tetap terlihat di layar utama.
        }
    }

    private static void clearWarning(Context ctx) {
        NotificationManager nm =
            (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(WARN_NOTIFICATION_ID);
        prefs(ctx).edit().remove("health_last_warning_kind").apply();
    }

    // --- Teks untuk layar utama ---

    private static String mark(boolean ok) { return ok ? "✓" : "✗"; }

    private static String fmt(long ts) {
        if (ts <= 0) return "belum pernah";
        return new SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())
            .format(new Date(ts));
    }

    static String summary(Context ctx) {
        SharedPreferences p = prefs(ctx);
        boolean access = notificationAccessGranted(ctx);
        String listener;
        if (!access) listener = "✗ Listener: akses notifikasi belum diberikan";
        else if (Boolean.TRUE.equals(listenerConnected)) listener = "✓ Listener tersambung";
        else if (Boolean.FALSE.equals(listenerConnected))
            listener = "✗ Listener terputus (sambung ulang otomatis dicoba; "
                + "bila tetap mati, toggle akses notifikasi off-on)";
        else listener = "? Listener: belum diketahui di proses ini "
            + "(tunggu sebentar atau tekan Sambung Ulang Listener)";

        int queue = PaymentListener.queueSize(ctx);
        long oldest = oldestQueueTs(ctx);
        StringBuilder sb = new StringBuilder("Kesehatan Mireng\n");
        sb.append(mark(access)).append(" Akses notifikasi: ")
            .append(access ? "aktif" : "BELUM aktif").append('\n');
        sb.append(listener).append('\n');
        sb.append(mark(batteryExempt(ctx)))
            .append(" Pengecualian baterai: ")
            .append(batteryExempt(ctx) ? "diizinkan jalan di latar belakang"
                                         : "BELUM diizinkan").append('\n');
        sb.append("Notifikasi pembayaran terakhir tertangkap: ")
            .append(fmt(p.getLong("health_last_notification_ts", 0))).append('\n');
        sb.append("Webhook terakhir sukses: ")
            .append(fmt(p.getLong("health_last_success_ts", 0)));
        int successCode = p.getInt("health_last_success_code", 0);
        if (successCode > 0) sb.append(" (HTTP ").append(successCode).append(')');
        sb.append('\n');
        sb.append("Antrean belum terkirim: ").append(queue);
        if (queue > 0 && oldest > 0) sb.append(" (tertua sejak ").append(fmt(oldest)).append(')');
        return sb.toString();
    }

    /**
     * Tiga tahap tes ujung-ke-ujung. Catatan jujur: event tes dibuat
     * langsung oleh tombol tes, jadi tahap 1 membuktikan event masuk
     * antrean, bukan notifikasi merchant tertangkap — penangkapan
     * notifikasi asli terlihat dari baris checklist listener dan
     * "notifikasi terakhir tertangkap" di summary().
     */
    static String testSummary(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String testId = p.getString("health_test_id", "");
        if (testId == null || testId.isEmpty()) return "";
        long started = p.getLong("health_test_started_ts", 0);
        String attemptId = p.getString("health_last_attempt_id", "");
        String successId = p.getString("health_last_success_id", "");
        int attemptCode = p.getInt("health_last_attempt_code", 0);
        String attemptError = p.getString("health_last_attempt_error", "");

        StringBuilder sb = new StringBuilder("\nTes terakhir (")
            .append(fmt(started)).append("):\n");
        sb.append("✓ 1. Event tes masuk antrean\n");
        if (testId.equals(successId)) {
            sb.append("✓ 2. Webhook terkirim\n");
            sb.append("✓ 3. Server membalas sukses (HTTP ")
                .append(p.getInt("health_last_success_code", 0)).append(')');
        } else if (testId.equals(attemptId) && attemptCode == 0) {
            sb.append("✗ 2. Webhook belum terkirim: ")
                .append(attemptError == null || attemptError.isEmpty()
                    ? "konfigurasi belum beres" : attemptError)
                .append("\n… 3. Server membalas sukses: menunggu");
        } else if (testId.equals(attemptId)) {
            sb.append("✓ 2. Webhook terkirim");
            if (attemptCode > 0) sb.append(" (HTTP ").append(attemptCode).append(')');
            else if (attemptError != null && !attemptError.isEmpty())
                sb.append(" (gagal: ").append(attemptError).append(')');
            sb.append("\n… 3. Server membalas sukses: belum, akan dicoba lagi "
                + "selama event masih di antrean");
        } else {
            sb.append("… 2. Webhook terkirim: menunggu giliran antrean (")
                .append(PaymentListener.queueSize(ctx)).append(" menunggu)\n");
            sb.append("… 3. Server membalas sukses: menunggu");
        }
        return sb.toString();
    }
}
