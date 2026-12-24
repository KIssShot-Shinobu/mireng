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
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private TextView health;
    private TextView last;
    private TextView queueView;
    private SharedPreferences p;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("cfg", MODE_PRIVATE);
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
            "Secret webhook", p.getString("secret", ""));
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pkg = field(root, "Package aplikasi merchant", "Package aplikasi merchant",
            p.getString("package", PaymentListener.DEFAULT_PACKAGE));
        EditText keyword = field(root, "Kata kunci notifikasi (kosongkan = semua)",
            "Kata kunci notifikasi",
            p.getString("keyword", PaymentListener.DEFAULT_KEYWORD));

        // commit(), bukan apply(): konfigurasi jarang disimpan dan
        // murah; item tes masuk antrean secara sinkron, jadi URL/secret
        // hasil edit tidak boleh kalah persisten dari itemnya bila
        // proses mati tepat setelah tombol tes ditekan.
        Runnable saveConfig = () -> p.edit()
                .putString("url", url.getText().toString().trim())
                .putString("secret", secret.getText().toString().trim())
                .putString("package", pkg.getText().toString().trim())
                .putString("keyword", keyword.getText().toString().trim()).commit();
        Button save = new Button(this); save.setText("Simpan");
        save.setOnClickListener(v -> {
            saveConfig.run();
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show();
        });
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
        test.setOnClickListener(v -> {
            saveConfig.run(); // tes selalu memakai isi field saat ini
            // Nominal tes sengaja jauh di luar rentang order wajar dan
            // berpenanda "(tes)": server wajib mengabaikannya (contoh
            // server melakukannya), jadi menekan tes saat sistem sudah
            // live tidak bisa melunasi order sungguhan.
            String testId = PaymentListener.send(this,
                "Pembayaran QRIS statis diterima", "Rp 999.999.999 di Toko Contoh. (tes)");
            Health.beginTest(this, testId);
            if (testId == null) Toast.makeText(this,
                "Event tes gagal masuk antrean — lihat baris Terakhir",
                Toast.LENGTH_LONG).show();
            refreshLast();
            // Webhook lambat/timeout + retry bisa makan puluhan detik;
            // refresh berkala supaya tiga tahap tes terlihat bergerak.
            for (long d = 2000; d <= 60000; d += 2000)
                last.postDelayed(this::refreshLast, d);
        });
        root.addView(test);

        Button resend = new Button(this); resend.setText("Kirim Ulang Antrean");
        resend.setOnClickListener(v -> {
            saveConfig.run();
            if (PaymentListener.queueSize(this) == 0) {
                Toast.makeText(this, "Antrean kosong", Toast.LENGTH_SHORT).show();
            } else {
                PaymentListener.flush(this);
                Toast.makeText(this, "Mengirim ulang antrean...", Toast.LENGTH_SHORT).show();
            }
            for (long d : new long[]{3000, 8000, 15000})
                last.postDelayed(this::refreshLast, d);
        });
        root.addView(resend);

        queueView = new TextView(this);
        root.addView(queueView);

        last = new TextView(this);
        root.addView(last);
        setContentView(new ScrollView(this) {{ addView(root); }});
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
        if (last != null) last.setText("\nTerakhir: " + p.getString("last", "-"));
        if (queueView == null) return;
        JSONArray q = PaymentListener.queueSnapshot(this);
        if (q.length() == 0) {
            queueView.setText("\nAntrean: kosong");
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
