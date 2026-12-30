package id.mireng.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Layar utama Mireng, tampilan "hijau bersih".
 *
 * Urutan layar: header hijau, kartu status, kartu checklist, tombol tes
 * besar, lalu tautan Pengaturan webhook yang membuka-tutup field
 * URL/secret/package/kata kunci dan tombol-tombol pendukung. Detail
 * kesehatan, antrean, dan riwayat terakhir tetap ditampilkan di kartu
 * bawah supaya tidak ada informasi v0.2 yang hilang.
 *
 * Status harus jujur: kartu dan checklist hanya hijau bila akses
 * notifikasi aktif, listener tersambung, jalan di latar diizinkan, dan
 * webhook sudah terbukti menerima kiriman. Keadaan lain ditampilkan
 * apa adanya (merah/kuning) beserta penyebabnya.
 */
public class MainActivity extends Activity {
    // java.util.function baru ada API 24; minSdk Mireng 21.
    private interface SaveAction { boolean run(); }
    private interface CheckedSave { void run(Runnable onSaved); }

    private static final int GREEN = Color.parseColor("#15803D");
    private static final int BG = Color.parseColor("#F4F7F4");
    private static final int INK = Color.parseColor("#1A2E1F");
    private static final int MUTED = Color.parseColor("#5B6B5E");
    private static final int RED = Color.parseColor("#B91C1C");
    private static final int AMBER = Color.parseColor("#B45309");

    private TextView statusIcon;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView accessValue;
    private TextView batteryValue;
    private TextView webhookValue;
    private TextView health;
    private TextView last;
    private TextView queueView;
    private LinearLayout settings;
    private TextView settingsToggle;
    private SharedPreferences p;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(Color.WHITE, 16));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(12), dp(16), 0);
        root.addView(c, lp);
        return c;
    }

    private TextView text(LinearLayout parent, String value, int sizeSp,
                          int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(t);
        return t;
    }

    /** Satu baris checklist: label di kiri, nilai berwarna di kanan. */
    private TextView checkRow(LinearLayout parent, String label,
                              View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        if (onClick != null) row.setOnClickListener(onClick);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(15);
        l.setTextColor(INK);
        row.addView(l, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(this);
        v.setTextSize(15);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.END);
        row.addView(v);
        parent.addView(row);
        return v;
    }

    private Button button(LinearLayout parent, String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        if (primary) {
            b.setBackground(rounded(GREEN, 12));
            b.setTextColor(Color.WHITE);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(16), dp(14), dp(16), dp(14));
        } else {
            b.setBackground(rounded(Color.parseColor("#E7EFE7"), 12));
            b.setTextColor(INK);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        parent.addView(b, lp);
        return b;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Layar ini menampilkan secret/antrean/log pembayaran:
        // jangan masuk screenshot/recent-apps thumbnail.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE);
        p = getSharedPreferences("cfg", MODE_PRIVATE);
        requestNotificationPermission();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(0, 0, 0, dp(24));

        // Header hijau.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(GREEN);
        header.setPadding(dp(20), dp(24), dp(20), dp(24));
        text(header, "Mireng", 26, Color.WHITE, true);
        text(header, "Notifikasi QRIS ke webhook kamu", 14,
            Color.parseColor("#D9EAD9"), false);
        root.addView(header);

        // Kartu status.
        LinearLayout statusCard = card(root);
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusIcon = new TextView(this);
        statusIcon.setTextSize(28);
        statusIcon.setTextColor(GREEN);
        statusRow.addView(statusIcon);
        LinearLayout statusTexts = new LinearLayout(this);
        statusTexts.setOrientation(LinearLayout.VERTICAL);
        statusTexts.setPadding(dp(12), 0, 0, 0);
        statusTitle = text(statusTexts, "", 18, INK, true);
        statusDetail = text(statusTexts, "", 13, MUTED, false);
        statusRow.addView(statusTexts);
        statusCard.addView(statusRow);

        // Kartu checklist. Baris bisa diketuk untuk membetulkan masalahnya.
        LinearLayout checkCard = card(root);
        accessValue = checkRow(checkCard, "Akses notifikasi", v -> openAccess());
        batteryValue = checkRow(checkCard, "Jalan di latar", v -> openBattery());
        webhookValue = checkRow(checkCard, "Webhook", v -> setSettingsOpen(true));

        // Field pengaturan dibuat lebih dulu supaya saveConfig bisa
        // dirujuk tombol tes; tampilannya masuk bagian Pengaturan.
        LinearLayout settingsHost = new LinearLayout(this);
        settingsHost.setOrientation(LinearLayout.VERTICAL);
        EditText url = field(settingsHost, "URL webhook (wajib https://)",
            "https://domainmu.example/webhook", p.getString("url", ""));
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText secret = field(settingsHost, "Secret webhook (sama dengan di server)",
            "Secret webhook", secretValue());
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pkg = field(settingsHost, "Package aplikasi merchant", "Package aplikasi merchant",
            p.getString("package", PaymentListener.DEFAULT_PACKAGE));
        // Kata kunci bawaan lama ditampilkan sebagai bawaan baru
        // (sudah termasuk Tagihan QRIS), supaya sekali simpan
        // konfigurasinya ikut termigrasi. Matcher-nya sendiri juga
        // memperluas bawaan lama, jadi pembayaran tagihan tertangkap
        // walau pengguna belum pernah membuka pengaturan ini.
        String storedKeyword = p.getString("keyword", PaymentListener.DEFAULT_KEYWORD);
        if (KeywordMatcher.isDefaultKeyword(storedKeyword)) {
            storedKeyword = PaymentListener.DEFAULT_KEYWORD;
        }
        EditText keyword = field(settingsHost,
            "Kata kunci notifikasi (pisah koma = atau; kosong = semua, perlu konfirmasi)",
            "Kata kunci notifikasi", storedKeyword);

        // commit(), bukan apply(): konfigurasi jarang disimpan dan
        // murah; item tes masuk antrean secara sinkron, jadi URL/secret
        // hasil edit tidak boleh kalah persisten dari itemnya bila
        // proses mati tepat setelah tombol tes ditekan. Hasil commit
        // dicek: UI tidak boleh bilang "Tersimpan" bila gagal.
        SaveAction saveConfig = () -> {
            String kw = keyword.getText().toString().trim();
            boolean ok = p.edit()
                .putString("url", url.getText().toString().trim())
                .putString("secret", Crypto.encrypt(secret.getText().toString().trim()))
                .putString("package", pkg.getText().toString().trim())
                .putString("keyword", kw)
                .putBoolean("keyword_empty_confirmed",
                    kw.isEmpty() && p.getBoolean("keyword_empty_confirmed", false))
                .commit();
            if (!ok) {
                Toast.makeText(this, "GAGAL menyimpan konfigurasi ke disk",
                    Toast.LENGTH_LONG).show();
            }
            return ok;
        };
        // Simpan dengan konfirmasi keyword kosong + validasi URL.
        // onSaved jalan hanya bila benar-benar tersimpan.
        CheckedSave saveWithChecks = onSaved -> {
            String urlText = url.getText().toString().trim();
            if (!urlText.isEmpty() && !PaymentListener.isValidHttpsUrl(urlText)) {
                Toast.makeText(this,
                    "URL webhook tidak valid: wajib https:// dengan host yang benar",
                    Toast.LENGTH_LONG).show();
                return;
            }
            if (keyword.getText().toString().trim().isEmpty()
                    && !p.getBoolean("keyword_empty_confirmed", false)) {
                new android.app.AlertDialog.Builder(this)
                    .setTitle("Kata kunci kosong?")
                    .setMessage("Semua notifikasi dari package ini akan "
                        + "diteruskan ke webhook, termasuk OTP, saldo, dan "
                        + "promo. Lanjutkan?")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Ya, teruskan semua", (d, w) -> {
                        p.edit().putBoolean("keyword_empty_confirmed", true).commit();
                        if (saveConfig.run()) onSaved.run();
                    })
                    .show();
                return;
            }
            if (saveConfig.run()) onSaved.run();
        };
        // Tombol tes besar.
        LinearLayout actionHost = new LinearLayout(this);
        actionHost.setOrientation(LinearLayout.VERTICAL);
        actionHost.setPadding(dp(16), dp(4), dp(16), 0);
        root.addView(actionHost);
        Button test = button(actionHost, "Kirim Tes ke Webhook", true);
        test.setOnClickListener(v -> saveWithChecks.run(() -> {
            // Nominal tes sengaja jauh di luar rentang order wajar dan
            // berpenanda "(tes)": server wajib mengabaikannya (contoh
            // server melakukannya), jadi menekan tes saat sistem sudah
            // live tidak bisa melunasi order sungguhan.
            String testId = PaymentListener.send(this,
                "Pembayaran QRIS statis diterima", "Rp 999.999.999 di Toko Contoh. (tes)",
                true);
            Health.beginTest(this, testId);
            if (testId == null) Toast.makeText(this,
                "Event tes gagal masuk antrean — lihat baris Terakhir",
                Toast.LENGTH_LONG).show();
            refreshLast();
            // Webhook lambat/timeout + retry bisa makan puluhan detik;
            // refresh berkala supaya tiga tahap tes terlihat bergerak.
            for (long d = 2000; d <= 60000; d += 2000)
                last.postDelayed(this::refreshLast, d);
        }));

        Button historyBtn = button(actionHost, "Lihat Riwayat Pengiriman", false);
        historyBtn.setOnClickListener(v ->
            startActivity(new Intent(this, HistoryActivity.class)));

        // Tautan Pengaturan webhook (buka-tutup).
        settingsToggle = new TextView(this);
        settingsToggle.setTextSize(15);
        settingsToggle.setTextColor(GREEN);
        settingsToggle.setGravity(Gravity.CENTER);
        settingsToggle.setPadding(dp(16), dp(16), dp(16), dp(4));
        settingsToggle.setOnClickListener(v ->
            setSettingsOpen(settings.getVisibility() != View.VISIBLE));
        root.addView(settingsToggle);

        settings = card(root);
        settings.addView(settingsHost);
        Button save = button(settings, "Simpan", false);
        save.setOnClickListener(v -> saveWithChecks.run(() -> {
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show();
            PaymentListener.flush(this);
            refreshLast();
        }));
        Button access = button(settings, "1. Beri Akses Notifikasi", false);
        access.setOnClickListener(v -> openAccess());
        Button battery = button(settings, "2. Izinkan Jalan di Latar Belakang", false);
        battery.setOnClickListener(v -> openBattery());
        Button rebind = button(settings, "Sambung Ulang Listener (kalau terputus)", false);
        rebind.setOnClickListener(v -> {
            if (!Health.notificationAccessGranted(this)) {
                Toast.makeText(this, "Beri akses notifikasi dulu (tombol 1)",
                    Toast.LENGTH_LONG).show();
            } else if (Health.requestRebind(this)) {
                Toast.makeText(this, "Menyambung ulang listener…",
                    Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Android ini tidak mendukung sambung ulang "
                    + "otomatis: toggle akses notifikasi Mireng off-on di Pengaturan",
                    Toast.LENGTH_LONG).show();
            }
            for (long d : new long[]{2000, 5000, 10000})
                health.postDelayed(this::refreshLast, d);
        });
        Button resend = button(settings, "Kirim Ulang Antrean", false);
        resend.setOnClickListener(v -> saveWithChecks.run(() -> {
            if (PaymentListener.queueSize(this) == 0
                    && PaymentListener.queueQuarantinePresent(this)) {
                Toast.makeText(this, "Antrean lama tidak terbaca dan "
                    + "dikarantina — lihat Kesehatan Mireng di atas",
                    Toast.LENGTH_LONG).show();
                PaymentListener.flush(this);
            } else if (PaymentListener.queueSize(this) == 0) {
                Toast.makeText(this, "Antrean kosong", Toast.LENGTH_SHORT).show();
            } else {
                PaymentListener.flush(this);
                Toast.makeText(this, "Mengirim ulang antrean...", Toast.LENGTH_SHORT).show();
            }
            for (long d : new long[]{3000, 8000, 15000})
                last.postDelayed(this::refreshLast, d);
        }));
        Button discardQuarantine = button(settings, "Hapus Karantina Antrean Rusak", false);
        final long[] discardArmAt = {0};
        discardQuarantine.setOnClickListener(v -> {
            if (!PaymentListener.queueQuarantinePresent(this)) {
                Toast.makeText(this, "Tidak ada karantina antrean",
                    Toast.LENGTH_SHORT).show();
            } else if (System.currentTimeMillis() - discardArmAt[0] > 10000) {
                discardArmAt[0] = System.currentTimeMillis();
                Toast.makeText(this, "Item karantina belum terkirim dan "
                    + "akan hilang permanen. Ketuk lagi untuk menghapus.",
                    Toast.LENGTH_LONG).show();
            } else if (PaymentListener.discardQuarantine(this)) {
                discardArmAt[0] = 0;
                Toast.makeText(this, "Karantina antrean dihapus",
                    Toast.LENGTH_SHORT).show();
                refreshLast();
            } else Toast.makeText(this, "Gagal menghapus karantina",
                Toast.LENGTH_LONG).show();
        });
        // Pengaturan terbuka bila webhook belum diatur, tertutup bila sudah.
        boolean configured = !p.getString("url", "").isEmpty()
            && !secretValue().isEmpty();
        setSettingsOpen(!configured);

        // Kartu detail: kesehatan, antrean, riwayat terakhir (v0.2).
        LinearLayout detailCard = card(root);
        text(detailCard, "Detail", 15, INK, true);
        health = text(detailCard, "", 13, MUTED, false);
        queueView = text(detailCard, "", 13, MUTED, false);
        last = text(detailCard, "", 13, MUTED, false);

        setContentView(new ScrollView(this) {{ addView(root); }});
    }

    private String secretValue() {
        String value = Crypto.decrypt(p.getString("secret", ""));
        return value == null ? "" : value;
    }

    /** Android 13+: izin notifikasi peringatan harus diminta runtime. */
    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[]{"android.permission.POST_NOTIFICATIONS"}, 1002);
        }
    }
    private void setSettingsOpen(boolean open) {
        if (settings == null) return;
        settings.setVisibility(open ? View.VISIBLE : View.GONE);
        settingsToggle.setText(open ? "Pengaturan webhook ▴" : "Pengaturan webhook ▾");
    }

    private void openAccess() {
        // ACTION_NOTIFICATION_LISTENER_SETTINGS baru ada di API 22.
        if (Build.VERSION.SDK_INT >= 22) {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } else {
            Toast.makeText(this, "Di Android ini: Pengaturan > Keamanan > "
                + "Akses notifikasi, lalu aktifkan Mireng", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        }
    }

    private void openBattery() {
        // isIgnoringBatteryOptimizations baru ada di API 23; di bawah itu
        // belum ada optimasi baterai Doze, jadi tidak perlu izin apa pun.
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "Tidak perlu di Android ini", Toast.LENGTH_SHORT).show();
            return;
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
        } else Toast.makeText(this, "Sudah diizinkan", Toast.LENGTH_SHORT).show();
    }

    private EditText field(LinearLayout root, String label, String hint, String value) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(MUTED);
        l.setPadding(0, dp(10), 0, dp(2));
        root.addView(l);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(15);
        e.setTextColor(INK);
        e.setSingleLine(true);
        // Matikan autocorrect/autocapitalize: keyboard tidak boleh mengubah
        // URL, secret, atau package diam-diam.
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(e);
        return e;
    }

    private String fmt(long ts) {
        if (ts <= 0) return "belum pernah";
        return new SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())
            .format(new Date(ts));
    }

    private void setValue(TextView v, String value, int color) {
        if (v == null) return;
        v.setText(value);
        v.setTextColor(color);
    }

    private void refreshStatus() {
        boolean access = Health.notificationAccessGranted(this);
        Boolean listener = Health.listenerConnected();
        boolean battery = Health.batteryExempt(this);
        String url = p.getString("url", "");
        boolean configured = url.toLowerCase(Locale.ROOT).startsWith("https://")
            && !p.getString("secret", "").isEmpty();
        long successTs = p.getLong("health_last_success_ts", 0);
        long attemptTs = p.getLong("health_last_attempt_ts", 0);
        int attemptCode = p.getInt("health_last_attempt_code", 0);
        String attemptError = p.getString("health_last_attempt_error", "");
        int queue = PaymentListener.queueSize(this);

        setValue(accessValue, access ? "Aktif" : "Belum aktif",
            access ? GREEN : RED);
        setValue(batteryValue, battery ? "Diizinkan" : "Belum diizinkan",
            battery ? GREEN : RED);
        boolean webhookOk = configured && successTs > 0 && successTs >= attemptTs;
        if (!configured) setValue(webhookValue, "Belum diatur", RED);
        else if (webhookOk) setValue(webhookValue, "Terhubung", GREEN);
        else if (attemptTs > successTs && (attemptCode > 0
                || (attemptError != null && !attemptError.isEmpty())))
            setValue(webhookValue, "Bermasalah", RED);
        else setValue(webhookValue, "Belum dites", AMBER);

        boolean ready = access && Boolean.TRUE.equals(listener)
            && battery && webhookOk && queue == 0;
        if (statusIcon == null) return;
        if (ready) {
            statusIcon.setText("✓");
            statusIcon.setTextColor(GREEN);
            statusTitle.setText("Siap menerima");
        } else {
            statusIcon.setText("!");
            statusIcon.setTextColor(AMBER);
            statusTitle.setText("Perlu perhatian");
        }
        String listenerText = !access
            ? "Listener mati: akses notifikasi belum diberikan"
            : Boolean.TRUE.equals(listener) ? "Listener tersambung"
            : Boolean.FALSE.equals(listener)
                ? "Listener terputus, sambung ulang dicoba otomatis"
                : "Listener belum diketahui di proses ini";
        statusDetail.setText(listenerText
            + "\nPembayaran terakhir terkirim: " + fmt(successTs)
            + (queue > 0 ? "\nAntrean belum terkirim: " + queue : ""));
    }

    private void refreshLast() {
        refreshStatus();
        if (health != null) health.setText(Health.summary(this)
            + Health.testSummary(this) + "\n");
        if (last != null) last.setText("\nTerakhir: " + PaymentListener.lastLog(this));
        if (queueView == null) return;
        JSONArray q = PaymentListener.queueSnapshot(this);
        if (q.length() == 0) {
            queueView.setText(PaymentListener.queueQuarantinePresent(this)
                ? "\nAntrean aktif: kosong, tapi antrean lama tidak "
                    + "terbaca dan dikarantina (belum terkirim, tidak "
                    + "dibuang) — lihat Kesehatan Mireng di atas"
                : "\nAntrean: kosong");
            return;
        }
        StringBuilder sb = new StringBuilder("\nAntrean (tertua dulu):");
        for (int i = 0; i < q.length(); i++) {
            JSONObject item = q.optJSONObject(i);
            if (item == null) continue;
            String text = item.optString("text");
            if (text.length() > 80) text = text.substring(0, 80) + "...";
            sb.append("\n").append(i + 1).append(". ")
              .append(new java.util.Date(item.optLong("ts")))
              .append(" | attempt ").append(item.optInt("attempt", 0))
              .append(" | ").append(text);
            String error = item.optString("last_error");
            if (!error.isEmpty()) sb.append("\n   menunggu: ").append(error);
        }
        queueView.setText(sb.toString());
    }

    @Override protected void onResume() {
        super.onResume();
        // Membuka aplikasi adalah pemicu flush: antrean tertinggal
        // (server sempat mati, konfigurasi baru dibetulkan) dikirim lagi.
        PaymentListener.flush(this);
        Health.checkQueueWarning(this);
        refreshLast();
        // Hasil flush async; refresh lagi supaya jumlah antrean dan
        // baris "Terakhir:" tidak basi.
        for (long d : new long[]{3000, 8000, 15000})
            last.postDelayed(this::refreshLast, d);
    }
}
