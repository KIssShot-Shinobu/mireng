package id.mireng.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    // java.util.function baru ada API 24; minSdk Mireng 21.
    private interface SaveAction { boolean run(); }
    private interface CheckedSave { void run(Runnable onSaved); }

    private TextView health;
    private TextView last;
    private TextView queueView;
    private SharedPreferences p;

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
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView info = new TextView(this);
        info.setText("Mireng\nMeneruskan notifikasi pembayaran merchant "
            + "(bawaan: GoPay Merchant, \"Pembayaran QRIS\") ke webhook milikmu.\n");
        root.addView(info);

        health = new TextView(this);
        root.addView(health);

        EditText url = field(root, "URL webhook (wajib https://)",
            "https://domainmu.example/webhook", p.getString("url", ""));
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText secret = field(root, "Secret webhook (sama dengan di server)",
            "Secret webhook", secretValue());
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pkg = field(root, "Package aplikasi merchant", "Package aplikasi merchant",
            p.getString("package", PaymentListener.DEFAULT_PACKAGE));
        EditText keyword = field(root, "Kata kunci notifikasi (kosong = semua, perlu konfirmasi)",
            "Kata kunci notifikasi",
            p.getString("keyword", PaymentListener.DEFAULT_KEYWORD));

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
        Button save = new Button(this); save.setText("Simpan");
        save.setOnClickListener(v -> saveWithChecks.run(() -> {
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show();
            PaymentListener.flush(this);
            refreshLast();
        }));
        root.addView(save);

        Button access = new Button(this); access.setText("1. Beri Akses Notifikasi");
        access.setOnClickListener(v -> {
            // ACTION_NOTIFICATION_LISTENER_SETTINGS baru ada di API 22.
            if (Build.VERSION.SDK_INT >= 22) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } else {
                Toast.makeText(this, "Di Android ini: Pengaturan > Keamanan > "
                    + "Akses notifikasi, lalu aktifkan Mireng", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            }
        });
        root.addView(access);

        Button battery = new Button(this); battery.setText("2. Izinkan Jalan di Latar Belakang");
        battery.setOnClickListener(v -> {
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
        });
        root.addView(battery);

        Button rebind = new Button(this);
        rebind.setText("Sambung Ulang Listener (kalau terputus)");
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
        root.addView(rebind);

        Button test = new Button(this); test.setText("3. Kirim Tes ke Webhook");
        test.setOnClickListener(v -> saveWithChecks.run(() -> {
            // tes selalu memakai isi field saat ini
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
        root.addView(test);

        Button resend = new Button(this); resend.setText("Kirim Ulang Antrean");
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
        root.addView(resend);

        Button discardQuarantine = new Button(this);
        discardQuarantine.setText("Hapus Karantina Antrean Rusak");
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
        root.addView(discardQuarantine);

        queueView = new TextView(this);
        root.addView(queueView);

        last = new TextView(this);
        root.addView(last);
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

    private EditText field(LinearLayout root, String label, String hint, String value) {
        TextView l = new TextView(this);
        l.setText(label);
        root.addView(l);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        // Matikan autocorrect/autocapitalize: keyboard tidak boleh mengubah
        // URL, secret, atau package diam-diam.
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(e);
        return e;
    }

    private void refreshLast() {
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
