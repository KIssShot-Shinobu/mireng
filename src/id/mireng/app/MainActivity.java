package id.mireng.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Layar utama Mireng versi komersial: Material Design 3 yang
 * diwujudkan dengan token warna/spacing dan komponen native sendiri
 * (tanpa library, APK tetap kecil; lihat Presets.java untuk status
 * Terverifikasi/Beta tiap aplikasi pembayaran).
 *
 * Menu bawah 5 tab: Beranda, Aplikasi (picker: pengguna memilih
 * sendiri aplikasi mana yang didengarkan), Riwayat, Webhook, Atur.
 * Ikon menu gaya Phosphor (house/squares-four/clock-counter-
 * clockwise/lightning/gear) digambar sebagai glyph garis setara
 * supaya tidak menambah library/font.
 *
 * Desain minimalis/ramping: skala teks 11/12/14/16/20/24, margin 16,
 * baris picker 60dp, tombol 48dp, tema gelap mengikuti sistem
 * (bisa dipaksa terang/gelap di tab Atur).
 *
 * Status harus jujur: hanya hijau bila akses notifikasi aktif,
 * listener tersambung, jalan di latar diizinkan, dan webhook sudah
 * terbukti menerima kiriman.
 */
public class MainActivity extends Activity {
    // java.util.function baru ada API 24; minSdk Mireng 21.
    private interface SaveAction { boolean run(); }
    private interface CheckedSave { void run(Runnable onSaved); }

    // Token Material 3, seed hijau Mireng. Diisi di onCreate sesuai tema.
    private boolean dark;
    private int primary, onPrimary, primaryContainer, onPrimaryContainer;
    private int bg, surface, surfaceContainer, ink, muted, line;
    private int red, amber;

    private SharedPreferences p;
    private int currentTab = 0;
    private final List<View> tabPages = new ArrayList<>();
    private final List<TextView> tabIcons = new ArrayList<>();
    private final List<TextView> tabLabels = new ArrayList<>();

    private TextView statusIcon;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView accessValue;
    private TextView batteryValue;
    private TextView webhookValue;
    private TextView appsValue;
    private TextView health;
    private TextView last;
    private TextView queueView;

    private EditText urlField;
    private EditText secretField;
    private EditText pkgField;
    private EditText keywordField;
    private Switch manualSwitch;
    private SaveAction saveConfig;
    private CheckedSave saveWithChecks;

    private LinearLayout pickerList;
    private String pickerQuery = "";
    private String pickerCategory = "Semua";

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private void initColors() {
        String mode = p.getString("theme_mode", "system");
        boolean systemDark = (getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        dark = "dark".equals(mode) || ("system".equals(mode) && systemDark);
        if (dark) {
            primary = Color.parseColor("#6FDBB8");
            onPrimary = Color.parseColor("#00382A");
            primaryContainer = Color.parseColor("#00513C");
            onPrimaryContainer = Color.parseColor("#A9F0D4");
            bg = Color.parseColor("#0F1512");
            surface = Color.parseColor("#171F1B");
            surfaceContainer = Color.parseColor("#1E2823");
            ink = Color.parseColor("#DFE8E1");
            muted = Color.parseColor("#A8B8AE");
            line = Color.parseColor("#3A4740");
            red = Color.parseColor("#FFB4AB");
            amber = Color.parseColor("#F5C542");
        } else {
            primary = Color.parseColor("#006B4F");
            onPrimary = Color.WHITE;
            primaryContainer = Color.parseColor("#A9F0D4");
            onPrimaryContainer = Color.parseColor("#00382A");
            bg = Color.parseColor("#F6FAF7");
            surface = Color.WHITE;
            surfaceContainer = Color.parseColor("#EAF2ED");
            ink = Color.parseColor("#17211B");
            muted = Color.parseColor("#4C5A51");
            line = Color.parseColor("#C3CFC7");
            red = Color.parseColor("#BA1A1A");
            amber = Color.parseColor("#7A5900");
        }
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
        c.setBackground(rounded(surface, 16));
        c.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(8), dp(16), 0);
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

    private TextView checkRow(LinearLayout parent, String label,
                              View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        if (onClick != null) row.setOnClickListener(onClick);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(14);
        l.setTextColor(ink);
        row.addView(l, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(this);
        v.setTextSize(14);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.END);
        row.addView(v);
        parent.addView(row);
        return v;
    }

    private Button button(LinearLayout parent, String label, boolean primaryBtn) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinHeight(dp(48));
        if (primaryBtn) {
            b.setBackground(rounded(primary, 24));
            b.setTextColor(onPrimary);
            b.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            b.setBackground(rounded(surfaceContainer, 24));
            b.setTextColor(ink);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        parent.addView(b, lp);
        return b;
    }

    private LinearLayout page() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(8), 0, dp(24));
        return page;
    }

    private void pageTitle(LinearLayout page, String title, String sub) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(16), dp(8), dp(16), dp(4));
        text(head, title, 20, ink, true);
        if (sub != null) text(head, sub, 12, muted, false);
        page.addView(head);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Layar ini menampilkan secret/antrean/log pembayaran:
        // jangan masuk screenshot/recent-apps thumbnail.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE);
        p = getSharedPreferences("cfg", MODE_PRIVATE);
        initColors();
        requestNotificationPermission();
        buildSaveActions();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        FrameLayout pages = new FrameLayout(this);
        tabPages.add(buildBeranda());
        tabPages.add(buildPicker());
        tabPages.add(new LinearLayout(this)); // Riwayat: activity sendiri
        tabPages.add(buildWebhook());
        tabPages.add(buildAtur());
        for (View tabPage : tabPages) pages.addView(tabPage);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(pages);
        root.addView(scroll, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(buildBottomNav());
        setContentView(root);
        showTab(0);
        maybeOnboard();
    }

    // ---------------- Menu bawah ----------------

    private View buildBottomNav() {
        String[][] tabs = {
            {"⌂", "Beranda"}, {"▦", "Aplikasi"}, {"◷", "Riwayat"},
            {"⚡", "Webhook"}, {"⚙", "Atur"}
        };
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(surfaceContainer);
        nav.setPadding(0, dp(6), 0, dp(6));
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(48));
            TextView icon = new TextView(this);
            icon.setText(tabs[i][0]);
            icon.setTextSize(16);
            icon.setGravity(Gravity.CENTER);
            TextView label = new TextView(this);
            label.setText(tabs[i][1]);
            label.setTextSize(11);
            label.setGravity(Gravity.CENTER);
            item.addView(icon);
            item.addView(label);
            item.setOnClickListener(v -> {
                if (index == 2) {
                    startActivity(new Intent(this, HistoryActivity.class));
                } else {
                    showTab(index);
                }
            });
            tabIcons.add(icon);
            tabLabels.add(label);
            nav.addView(item, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return nav;
    }

    private void showTab(int index) {
        currentTab = index;
        for (int i = 0; i < tabPages.size(); i++) {
            tabPages.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
            int color = i == index ? primary : muted;
            tabIcons.get(i).setTextColor(color);
            tabLabels.get(i).setTextColor(color);
            tabLabels.get(i).setTypeface(i == index
                ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (index == 1) rebuildPickerList();
        refreshLast();
    }

    // ---------------- Beranda ----------------

    private View buildBeranda() {
        LinearLayout page = page();
        pageTitle(page, "Mireng", "Pembayaran masuk ke webhook kamu");

        LinearLayout statusCard = card(page);
        statusCard.setBackground(rounded(primary, 16));
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusIcon = new TextView(this);
        statusIcon.setTextSize(20);
        statusIcon.setTextColor(onPrimary);
        statusRow.addView(statusIcon);
        LinearLayout statusTexts = new LinearLayout(this);
        statusTexts.setOrientation(LinearLayout.VERTICAL);
        statusTexts.setPadding(dp(12), 0, 0, 0);
        statusTitle = text(statusTexts, "", 16, onPrimary, true);
        statusDetail = text(statusTexts, "", 12, onPrimary, false);
        statusRow.addView(statusTexts);
        statusCard.addView(statusRow);

        LinearLayout checkCard = card(page);
        accessValue = checkRow(checkCard, "Akses notifikasi", v -> openAccess());
        batteryValue = checkRow(checkCard, "Jalan di latar", v -> openBattery());
        webhookValue = checkRow(checkCard, "Webhook", v -> showTab(3));
        appsValue = checkRow(checkCard, "Aplikasi didengarkan", v -> showTab(1));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(dp(16), dp(8), dp(16), 0);
        page.addView(actions);
        Button test = button(actions, "Kirim Tes ke Webhook", true);
        test.setOnClickListener(v -> runTest());
        Button historyBtn = button(actions, "Lihat Riwayat Pengiriman", false);
        historyBtn.setOnClickListener(v ->
            startActivity(new Intent(this, HistoryActivity.class)));
        return page;
    }

    private void runTest() {
        saveWithChecks.run(() -> {
            // Nominal tes sengaja jauh di luar rentang order wajar dan
            // berpenanda "(tes)": server wajib mengabaikannya (contoh
            // server melakukannya), jadi menekan tes saat sistem sudah
            // live tidak bisa melunasi order sungguhan.
            String testId = PaymentListener.send(this,
                "Pembayaran QRIS statis diterima",
                "Rp 999.999.999 di Toko Contoh. (tes)",
                true, "test", 999999999L);
            Health.beginTest(this, testId);
            if (testId == null) Toast.makeText(this,
                "Event tes gagal masuk antrean — lihat tab Atur",
                Toast.LENGTH_LONG).show();
            refreshLast();
            for (long d = 2000; d <= 60000; d += 2000)
                if (last != null) last.postDelayed(this::refreshLast, d);
        });
    }

    // ---------------- Picker aplikasi ----------------

    private View buildPicker() {
        LinearLayout page = page();
        pageTitle(page, "Aplikasi",
            "Pilih yang mau kamu pakai. Sisanya tidak dibaca.");

        EditText search = new EditText(this);
        search.setHint("Cari aplikasi pembayaran…");
        search.setTextSize(14);
        search.setTextColor(ink);
        search.setHintTextColor(muted);
        search.setSingleLine(true);
        search.setBackground(rounded(surfaceContainer, 22));
        search.setPadding(dp(16), dp(10), dp(16), dp(10));
        search.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(dp(16), dp(8), dp(16), 0);
        page.addView(search, searchLp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a,
                    int b, int c) {
                pickerQuery = s.toString().trim().toLowerCase(Locale.ROOT);
                rebuildPickerList();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(16), dp(10), dp(16), 0);
        page.addView(chips);
        String[] categories = {"Semua", Presets.CAT_MERCHANT,
            Presets.CAT_WALLET, Presets.CAT_BANK};
        for (String category : categories) {
            TextView chip = new TextView(this);
            chip.setText(category);
            chip.setTextSize(12);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setOnClickListener(v -> {
                pickerCategory = category;
                rebuildPickerList();
                paintChips(chips, categories);
            });
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLp.setMargins(0, 0, dp(8), 0);
            chips.addView(chip, chipLp);
        }
        paintChips(chips, categories);

        pickerList = new LinearLayout(this);
        pickerList.setOrientation(LinearLayout.VERTICAL);
        pickerList.setPadding(0, dp(4), 0, 0);
        page.addView(pickerList);
        return page;
    }

    private void paintChips(LinearLayout chips, String[] categories) {
        for (int i = 0; i < chips.getChildCount(); i++) {
            TextView chip = (TextView) chips.getChildAt(i);
            boolean selected = categories[i].equals(pickerCategory);
            chip.setBackground(rounded(selected
                ? primaryContainer : surface, 16));
            chip.setTextColor(selected ? onPrimaryContainer : muted);
            chip.setTypeface(selected ? Typeface.DEFAULT_BOLD
                : Typeface.DEFAULT);
        }
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void rebuildPickerList() {
        if (pickerList == null) return;
        pickerList.removeAllViews();
        List<Presets.Preset> shown = new ArrayList<>();
        for (Presets.Preset preset : Presets.ALL) {
            if (!"Semua".equals(pickerCategory)
                    && !preset.category.equals(pickerCategory)) continue;
            if (!pickerQuery.isEmpty()
                    && !preset.name.toLowerCase(Locale.ROOT)
                        .contains(pickerQuery)) continue;
            shown.add(preset);
        }
        // Terpasang di HP ini di atas, lalu Terverifikasi, lalu nama.
        Collections.sort(shown, (a, b) -> {
            boolean ia = isInstalled(a.pkg), ib = isInstalled(b.pkg);
            if (ia != ib) return ia ? -1 : 1;
            if (a.verified != b.verified) return a.verified ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        if (shown.isEmpty()) {
            LinearLayout empty = card(pickerList);
            text(empty, "Tidak ada aplikasi yang cocok.", 14, muted, false);
            return;
        }
        boolean headerInstalled = false;
        boolean headerOther = false;
        for (Presets.Preset preset : shown) {
            boolean installed = isInstalled(preset.pkg);
            if (installed && !headerInstalled) {
                pickerSection("TERPASANG DI HP INI");
                headerInstalled = true;
            }
            if (!installed && !headerOther) {
                pickerSection("BELUM TERPASANG / LAINNYA");
                headerOther = true;
            }
            pickerList.addView(pickerRow(preset, installed));
        }
    }

    private void pickerSection(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(11);
        t.setTextColor(muted);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(16), dp(12), dp(16), dp(2));
        pickerList.addView(t);
    }

    private View pickerRow(final Presets.Preset preset, boolean installed) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(surface, 14));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setMinimumHeight(dp(60));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(6), dp(16), 0);
        row.setLayoutParams(lp);

        TextView avatar = new TextView(this);
        avatar.setText(preset.name.substring(0, 1));
        avatar.setTextSize(14);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setTextColor(onPrimaryContainer);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(rounded(primaryContainer, 12));
        row.addView(avatar, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        text(texts, preset.name, 14, ink, true);
        TextView sub = new TextView(this);
        sub.setText(preset.category + " · " + preset.statusLabel()
            + (installed ? "" : " · belum terpasang"));
        sub.setTextSize(11);
        sub.setTextColor(preset.verified ? primary : amber);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(this);
        toggle.setChecked(Presets.isEnabled(p, preset.id));
        toggle.setContentDescription("Dengarkan " + preset.name);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!Presets.setEnabled(p, preset.id, isChecked)) {
                Toast.makeText(this, "GAGAL menyimpan pilihan aplikasi",
                    Toast.LENGTH_LONG).show();
                toggle.setChecked(!isChecked);
                return;
            }
            refreshStatus();
        });
        row.addView(toggle);
        row.setOnClickListener(v -> showPresetDetail(preset, installed));
        return row;
    }

    private void showPresetDetail(Presets.Preset preset, boolean installed) {
        StringBuilder keywords = new StringBuilder();
        for (String keyword : preset.keywords) {
            if (keywords.length() > 0) keywords.append(", ");
            keywords.append("“").append(keyword).append("”");
        }
        String message = "Status: " + preset.statusLabel()
            + (preset.verified
                ? " (contoh notifikasi nyata, nominal terbaca)"
                : " (format belum diuji di HP nyata)")
            + "\n\nContoh notifikasi:\n" + preset.example
            + "\n\nKata kunci: " + keywords
            + "\nNominal rupiah wajib terbaca; promo/gagal/pencairan "
            + "diabaikan. Nominal bisa bersih setelah MDR."
            + (preset.note.isEmpty() ? "" : "\n\n" + preset.note)
            + "\n\nPackage: " + preset.pkg
            + (installed ? "" : "\nAplikasi ini belum terpasang di HP ini.");
        new android.app.AlertDialog.Builder(this)
            .setTitle(preset.name)
            .setMessage(message)
            .setPositiveButton("Tutup", null)
            .show();
    }

    // ---------------- Webhook ----------------

    private void buildSaveActions() {
        urlField = new EditText(this);
        secretField = new EditText(this);
        pkgField = new EditText(this);
        keywordField = new EditText(this);
        // commit(), bukan apply(): konfigurasi jarang disimpan dan
        // murah; item tes masuk antrean secara sinkron, jadi URL/secret
        // hasil edit tidak boleh kalah persisten dari itemnya bila
        // proses mati tepat setelah tombol tes ditekan. Hasil commit
        // dicek: UI tidak boleh bilang "Tersimpan" bila gagal.
        saveConfig = () -> {
            String kw = keywordField.getText().toString().trim();
            boolean ok = p.edit()
                .putString("url", urlField.getText().toString().trim())
                .putString("secret",
                    Crypto.encrypt(secretField.getText().toString().trim()))
                .putString("package", pkgField.getText().toString().trim())
                .putString("keyword", kw)
                .putBoolean(Presets.KEY_MANUAL,
                    manualSwitch != null && manualSwitch.isChecked())
                .putBoolean("keyword_empty_confirmed",
                    kw.isEmpty() && p.getBoolean("keyword_empty_confirmed", false))
                .commit();
            if (!ok) {
                Toast.makeText(this, "GAGAL menyimpan konfigurasi ke disk",
                    Toast.LENGTH_LONG).show();
            }
            return ok;
        };
        saveWithChecks = onSaved -> {
            String urlText = urlField.getText().toString().trim();
            if (!urlText.isEmpty() && !PaymentListener.isValidHttpsUrl(urlText)) {
                Toast.makeText(this,
                    "URL webhook tidak valid: wajib https:// dengan host yang benar",
                    Toast.LENGTH_LONG).show();
                return;
            }
            boolean manualOn = manualSwitch != null && manualSwitch.isChecked();
            if (manualOn && keywordField.getText().toString().trim().isEmpty()
                    && !p.getBoolean("keyword_empty_confirmed", false)) {
                new android.app.AlertDialog.Builder(this)
                    .setTitle("Kata kunci kosong?")
                    .setMessage("Semua notifikasi dari package manual ini "
                        + "akan diteruskan ke webhook, termasuk OTP, saldo, "
                        + "dan promo. Lanjutkan?")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Ya, teruskan semua", (d, w) -> {
                        p.edit().putBoolean("keyword_empty_confirmed", true)
                            .commit();
                        if (saveConfig.run()) onSaved.run();
                    })
                    .show();
                return;
            }
            if (saveConfig.run()) onSaved.run();
        };
    }

    private View buildWebhook() {
        LinearLayout page = page();
        pageTitle(page, "Webhook", "Tujuan pengiriman pembayaran");
        LinearLayout form = card(page);
        field(form, urlField, "URL webhook (wajib https://)",
            "https://domainmu.example/webhook", p.getString("url", ""));
        urlField.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field(form, secretField, "Secret webhook (sama dengan di server)",
            "Secret webhook", secretValue());
        secretField.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_PASSWORD
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        Button save = button(form, "Simpan", true);
        save.setOnClickListener(v -> saveWithChecks.run(() -> {
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show();
            PaymentListener.flush(this);
            refreshLast();
        }));
        Button test = button(form, "Kirim Tes ke Webhook", false);
        test.setOnClickListener(v -> runTest());

        LinearLayout manual = card(page);
        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualRow.setGravity(Gravity.CENTER_VERTICAL);
        manualRow.setMinimumHeight(dp(48));
        TextView manualLabel = new TextView(this);
        manualLabel.setText("Mode manual (package + kata kunci sendiri)");
        manualLabel.setTextSize(14);
        manualLabel.setTextColor(ink);
        manualRow.addView(manualLabel, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        manualSwitch = new Switch(this);
        manualSwitch.setChecked(Presets.manualEnabled(p));
        manualSwitch.setContentDescription("Mode manual");
        manualRow.addView(manualSwitch);
        manual.addView(manualRow);
        text(manual, "Untuk aplikasi di luar daftar preset, atau "
            + "konfigurasi lama. Preset di tab Aplikasi tetap jalan "
            + "terpisah.", 12, muted, false);
        field(manual, pkgField, "Package aplikasi",
            "Package aplikasi",
            p.getString("package", PaymentListener.DEFAULT_PACKAGE));
        field(manual, keywordField,
            "Kata kunci notifikasi (kosong = semua, perlu konfirmasi)",
            "Kata kunci notifikasi",
            p.getString("keyword", PaymentListener.DEFAULT_KEYWORD));

        LinearLayout tools = card(page);
        text(tools, "Perawatan", 14, ink, true);
        Button access = button(tools, "1. Beri Akses Notifikasi", false);
        access.setOnClickListener(v -> openAccess());
        Button battery = button(tools, "2. Izinkan Jalan di Latar Belakang",
            false);
        battery.setOnClickListener(v -> openBattery());
        Button rebind = button(tools,
            "Sambung Ulang Listener (kalau terputus)", false);
        rebind.setOnClickListener(v -> {
            if (!Health.notificationAccessGranted(this)) {
                Toast.makeText(this, "Beri akses notifikasi dulu (tombol 1)",
                    Toast.LENGTH_LONG).show();
            } else if (Health.requestRebind(this)) {
                Toast.makeText(this, "Menyambung ulang listener…",
                    Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Android ini tidak mendukung sambung "
                    + "ulang otomatis: toggle akses notifikasi Mireng "
                    + "off-on di Pengaturan", Toast.LENGTH_LONG).show();
            }
            for (long d : new long[]{2000, 5000, 10000})
                if (health != null) health.postDelayed(this::refreshLast, d);
        });
        Button resend = button(tools, "Kirim Ulang Antrean", false);
        resend.setOnClickListener(v -> saveWithChecks.run(() -> {
            if (PaymentListener.queueSize(this) == 0
                    && PaymentListener.queueQuarantinePresent(this)) {
                Toast.makeText(this, "Antrean lama tidak terbaca dan "
                    + "dikarantina — lihat tab Atur", Toast.LENGTH_LONG).show();
                PaymentListener.flush(this);
            } else if (PaymentListener.queueSize(this) == 0) {
                Toast.makeText(this, "Antrean kosong", Toast.LENGTH_SHORT).show();
            } else {
                PaymentListener.flush(this);
                Toast.makeText(this, "Mengirim ulang antrean...",
                    Toast.LENGTH_SHORT).show();
            }
            for (long d : new long[]{3000, 8000, 15000})
                if (last != null) last.postDelayed(this::refreshLast, d);
        }));
        Button discardQuarantine = button(tools,
            "Hapus Karantina Antrean Rusak", false);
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
        return page;
    }

    private void field(LinearLayout parent, EditText e, String label,
                       String hint, String value) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(12);
        l.setTextColor(muted);
        l.setPadding(0, dp(10), 0, dp(2));
        parent.addView(l);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(14);
        e.setTextColor(ink);
        e.setHintTextColor(muted);
        e.setSingleLine(true);
        // Matikan autocorrect/autocapitalize: keyboard tidak boleh
        // mengubah URL, secret, atau package diam-diam.
        e.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        parent.addView(e);
    }

    // ---------------- Atur ----------------

    private View buildAtur() {
        LinearLayout page = page();
        pageTitle(page, "Pengaturan", "Kesehatan listener & privasi");

        LinearLayout detail = card(page);
        text(detail, "Kesehatan Mireng", 14, ink, true);
        health = text(detail, "", 12, muted, false);
        queueView = text(detail, "", 12, muted, false);
        last = text(detail, "", 12, muted, false);

        LinearLayout privacy = card(page);
        text(privacy, "Privasi", 14, ink, true);
        LinearLayout maskRow = new LinearLayout(this);
        maskRow.setOrientation(LinearLayout.HORIZONTAL);
        maskRow.setGravity(Gravity.CENTER_VERTICAL);
        maskRow.setMinimumHeight(dp(48));
        TextView maskLabel = new TextView(this);
        maskLabel.setText("Samarkan nomor panjang di payload");
        maskLabel.setTextSize(14);
        maskLabel.setTextColor(ink);
        maskRow.addView(maskLabel, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch maskSwitch = new Switch(this);
        maskSwitch.setChecked(p.getBoolean("mask_text", false));
        maskSwitch.setContentDescription("Samarkan nomor panjang di payload");
        maskSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
            p.edit().putBoolean("mask_text", isChecked).commit());
        maskRow.addView(maskSwitch);
        privacy.addView(maskRow);
        text(privacy, "Nomor rekening/telepon panjang di judul/isi "
            + "notifikasi disamarkan sebelum dikirim ke webhook; "
            + "nominal pembayaran tetap utuh. Mireng tidak pernah "
            + "meminta PIN/OTP.", 12, muted, false);

        LinearLayout display = card(page);
        text(display, "Tampilan", 14, ink, true);
        Button theme = button(display, "Tema: " + themeLabel(), false);
        theme.setOnClickListener(v -> {
            String mode = p.getString("theme_mode", "system");
            String next = "system".equals(mode) ? "light"
                : "light".equals(mode) ? "dark" : "system";
            p.edit().putString("theme_mode", next).commit();
            recreate();
        });
        text(display, "Ikuti sistem, terang, atau gelap. "
            + "Warna dinamis Material You belum dipakai supaya warna "
            + "status tetap terkendali.", 12, muted, false);

        LinearLayout about = card(page);
        text(about, "Tentang", 14, ink, true);
        text(about, "Mireng mendengarkan notifikasi aplikasi pembayaran "
            + "pilihanmu dan meneruskannya ke webhook milikmu. Bukan "
            + "payment gateway resmi dan tidak terintegrasi resmi "
            + "dengan bank/e-wallet mana pun; uang tetap langsung ke "
            + "akunmu. Preset Beta berarti format notifikasinya belum "
            + "diuji di HP nyata.", 12, muted, false);
        return page;
    }

    private String themeLabel() {
        String mode = p.getString("theme_mode", "system");
        return "light".equals(mode) ? "Terang"
            : "dark".equals(mode) ? "Gelap" : "Ikuti sistem";
    }

    private void maybeOnboard() {
        if (p.getBoolean("onboarded_picker", false)) return;
        new android.app.AlertDialog.Builder(this)
            .setTitle("Pilih aplikasi pembayaranmu")
            .setMessage("Jujur soal izin: Android memberi Mireng akses "
                + "ke semua notifikasi. Mireng berjanji hanya memproses "
                + "aplikasi yang kamu pilih sendiri di tab Aplikasi — "
                + "sisanya tidak dibaca isinya dan tidak dikirim ke "
                + "mana pun. Mireng tidak pernah meminta PIN/OTP.\n\n"
                + "Secara bawaan hanya GoPay Merchant yang aktif.")
            .setNegativeButton("Nanti", (d, w) ->
                p.edit().putBoolean("onboarded_picker", true).commit())
            .setPositiveButton("Pilih Aplikasi", (d, w) -> {
                p.edit().putBoolean("onboarded_picker", true).commit();
                showTab(1);
            })
            .show();
    }

    // ---------------- Status & util ----------------

    private String secretValue() {
        String value = Crypto.decrypt(p.getString("secret", ""));
        return value == null ? "" : value;
    }

    /** Android 13+: izin notifikasi peringatan harus diminta runtime. */
    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[]{"android.permission.POST_NOTIFICATIONS"}, 1002);
        }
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
            Toast.makeText(this, "Tidak perlu di Android ini",
                Toast.LENGTH_SHORT).show();
            return;
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            startActivity(new Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
        } else Toast.makeText(this, "Sudah diizinkan", Toast.LENGTH_SHORT).show();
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
        int apps = Presets.enabledCount(p)
            + (Presets.manualEnabled(p) ? 1 : 0);

        setValue(accessValue, access ? "Aktif" : "Belum aktif",
            access ? primary : red);
        setValue(batteryValue, battery ? "Diizinkan" : "Belum diizinkan",
            battery ? primary : red);
        boolean webhookOk = configured && successTs > 0 && successTs >= attemptTs;
        if (!configured) setValue(webhookValue, "Belum diatur", red);
        else if (webhookOk) setValue(webhookValue, "Terhubung", primary);
        else if (attemptTs > successTs && (attemptCode > 0
                || (attemptError != null && !attemptError.isEmpty())))
            setValue(webhookValue, "Bermasalah", red);
        else setValue(webhookValue, "Belum dites", amber);
        setValue(appsValue, apps + " aktif ›", apps > 0 ? primary : red);

        boolean ready = access && Boolean.TRUE.equals(listener)
            && battery && webhookOk && queue == 0 && apps > 0;
        if (statusIcon == null) return;
        statusIcon.setText(ready ? "✓" : "!");
        statusTitle.setText(ready ? "Mireng mendengarkan"
            : "Perlu perhatian");
        String listenerText = !access
            ? "Listener mati: akses notifikasi belum diberikan"
            : Boolean.TRUE.equals(listener) ? "Listener tersambung"
            : Boolean.FALSE.equals(listener)
                ? "Listener terputus, sambung ulang dicoba otomatis"
                : "Listener belum diketahui di proses ini";
        statusDetail.setText(listenerText
            + "\n" + apps + " aplikasi aktif · pembayaran terakhir "
            + "terkirim: " + fmt(successTs)
            + (queue > 0 ? "\nAntrean belum terkirim: " + queue : ""));
    }

    private void refreshLast() {
        if (p == null) return;
        refreshStatus();
        if (health != null) health.setText(Health.summary(this)
            + Health.testSummary(this) + "\n");
        if (last != null) last.setText("\nTerakhir: "
            + PaymentListener.lastLog(this));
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
              .append(new Date(item.optLong("ts")))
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
        for (long d : new long[]{3000, 8000, 15000})
            if (last != null) last.postDelayed(this::refreshLast, d);
    }
}
