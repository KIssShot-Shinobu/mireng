package id.mireng.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Halaman riwayat pengiriman webhook, sesuai mockup Tsukihi:
 * header hijau tua, ringkasan Sukses/Gagal/Antre, cari, chip status
 * (default Sukses), chip tanggal (default Hari ini), kartu per
 * pengiriman, tap kartu untuk detail.
 */
public class HistoryActivity extends Activity {
    private static final int HEADER = Color.parseColor("#0B5C42");
    private static final int GREEN = Color.parseColor("#12805C");
    private static final int BG = Color.parseColor("#F2F7F3");
    private static final int INK = Color.parseColor("#14231B");
    private static final int MUTED = Color.parseColor("#5B6B5E");
    private static final int RED = Color.parseColor("#B91C1C");
    private static final int AMBER = Color.parseColor("#B45309");
    private static final int CHIP_BORDER = Color.parseColor("#C9D8CC");
    private static final int GREEN_SOFT = Color.parseColor("#DDF0E6");
    private static final Pattern NOMINAL =
        Pattern.compile("Rp\\s?[0-9][0-9.]*");

    private String status = History.STATUS_SUKSES;
    private String range = History.RANGE_HARI_INI;
    private String query = "";
    private LinearLayout listHost;
    private TextView footer;
    private TextView countSukses;
    private TextView countGagal;
    private TextView countAntre;
    private LinearLayout statusChips;
    private LinearLayout rangeChips;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView text(LinearLayout parent, String value, int size,
                          int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(t);
        return t;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(HEADER);
        header.setPadding(dp(8), dp(18), dp(20), dp(18));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(Color.WHITE);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Kembali");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        text(titles, "Riwayat Pengiriman", 22, Color.WHITE, true);
        text(titles, "Webhook Mireng", 13, Color.parseColor("#BFE3D2"), false);
        header.addView(titles);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Ringkasan.
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(LinearLayout.HORIZONTAL);
        summary.setBackground(rounded(Color.WHITE, 16, CHIP_BORDER));
        summary.setPadding(dp(18), dp(14), dp(18), dp(14));
        countSukses = summaryCol(summary, "Sukses", GREEN);
        countGagal = summaryCol(summary, "Gagal", RED);
        countAntre = summaryCol(summary, "Antre", AMBER);
        body.addView(summary);

        EditText search = new EditText(this);
        search.setHint("Cari nominal, event ID, tujuan...");
        search.setTextSize(15);
        search.setTextColor(INK);
        search.setSingleLine(true);
        search.setBackground(rounded(Color.WHITE, 14, CHIP_BORDER));
        search.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(0, dp(14), 0, 0);
        body.addView(search, searchLp);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) {
                query = s.toString();
                render();
            }
            public void afterTextChanged(Editable s) {}
        });

        statusChips = chipRow(body);
        rangeChips = chipRow(body);
        buildChips();

        listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        body.addView(listHost);
        footer = text(body, "", 13, MUTED, false);
        footer.setPadding(dp(4), dp(14), 0, 0);

        setContentView(root);
        render();
    }

    private TextView summaryCol(LinearLayout parent, String label, int color) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        text(col, label, 13, MUTED, true);
        TextView count = text(col, "0", 30, color, true);
        parent.addView(col, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return count;
    }

    private LinearLayout chipRow(LinearLayout body) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        hsv.addView(row);
        body.addView(hsv);
        return row;
    }

    private void chip(LinearLayout row, String label, boolean selected,
                      boolean filled, Runnable onTap) {
        TextView c = new TextView(this);
        c.setText(label);
        c.setTextSize(15);
        c.setGravity(Gravity.CENTER);
        c.setMinHeight(dp(44));
        c.setPadding(dp(18), dp(10), dp(18), dp(10));
        if (selected && filled) {
            c.setBackground(rounded(GREEN, 22, 0));
            c.setTextColor(Color.WHITE);
            c.setTypeface(Typeface.DEFAULT_BOLD);
        } else if (selected) {
            c.setBackground(rounded(GREEN_SOFT, 12, GREEN));
            c.setTextColor(HEADER);
            c.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            c.setBackground(rounded(Color.WHITE, filled ? 22 : 12, CHIP_BORDER));
            c.setTextColor(filled ? INK : MUTED);
            if (filled) c.setTypeface(Typeface.DEFAULT_BOLD);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        c.setOnClickListener(v -> { onTap.run(); buildChips(); render(); });
        row.addView(c, lp);
    }

    private void buildChips() {
        statusChips.removeAllViews();
        chip(statusChips, "Semua", History.STATUS_SEMUA.equals(status), true,
            () -> status = History.STATUS_SEMUA);
        chip(statusChips, "Sukses", History.STATUS_SUKSES.equals(status), true,
            () -> status = History.STATUS_SUKSES);
        chip(statusChips, "Gagal", History.STATUS_GAGAL.equals(status), true,
            () -> status = History.STATUS_GAGAL);
        chip(statusChips, "Antre", History.STATUS_ANTRE.equals(status), true,
            () -> status = History.STATUS_ANTRE);
        rangeChips.removeAllViews();
        chip(rangeChips, "Hari ini", History.RANGE_HARI_INI.equals(range), false,
            () -> range = History.RANGE_HARI_INI);
        chip(rangeChips, "7 hari", History.RANGE_7_HARI.equals(range), false,
            () -> range = History.RANGE_7_HARI);
        chip(rangeChips, "Semua tanggal", History.RANGE_SEMUA.equals(range), false,
            () -> range = History.RANGE_SEMUA);
    }

    private String host() {
        String url = getSharedPreferences("cfg", MODE_PRIVATE)
            .getString("url", "");
        try {
            String h = new URI(url).getHost();
            return h == null ? "webhook" : h;
        } catch (Exception e) {
            return "webhook";
        }
    }

    private String nominal(JSONObject e) {
        String all = e.optString("title") + " " + e.optString("text");
        Matcher m = NOMINAL.matcher(all);
        if (m.find()) return m.group().replace(" ", "");
        String t = e.optString("title");
        return t.isEmpty() ? "Pengiriman" : t;
    }

    private void render() {
        JSONArray all = History.allEntries(this);
        int sukses = 0, gagal = 0, antre = 0;
        for (int i = 0; i < all.length(); i++) {
            String s = all.optJSONObject(i) == null ? ""
                : all.optJSONObject(i).optString("status");
            if (History.STATUS_SUKSES.equals(s)) sukses++;
            else if (History.STATUS_GAGAL.equals(s)) gagal++;
            else if (History.STATUS_ANTRE.equals(s)) antre++;
        }
        countSukses.setText(String.valueOf(sukses));
        countGagal.setText(String.valueOf(gagal));
        countAntre.setText(String.valueOf(antre));

        JSONArray rows = History.filter(all, status, query, range,
            System.currentTimeMillis());
        listHost.removeAllViews();
        String host = host();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject e = rows.optJSONObject(i);
            if (e != null) listHost.addView(card(e, host));
        }
        if (rows.length() == 0) {
            TextView empty = text(listHost,
                "Belum ada pengiriman yang cocok dengan filter ini.",
                14, MUTED, false);
            empty.setPadding(dp(4), dp(18), 0, 0);
        }
        String label = History.STATUS_SUKSES.equals(status) ? " sukses"
            : History.STATUS_GAGAL.equals(status) ? " gagal"
            : History.STATUS_ANTRE.equals(status) ? " antre" : "";
        footer.setText("Menampilkan " + rows.length() + " dari "
            + all.length() + " pengiriman" + label);
    }

    private View card(JSONObject e, String host) {
        String st = e.optString("status");
        boolean ok = History.STATUS_SUKSES.equals(st);
        boolean queued = History.STATUS_ANTRE.equals(st);
        int color = ok ? GREEN : queued ? AMBER : RED;
        String badge = ok ? "Sukses" : queued ? "Antre" : "Gagal";

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setBackground(rounded(Color.WHITE, 16, CHIP_BORDER));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(12), 0, 0);
        card.setLayoutParams(lp);

        TextView icon = new TextView(this);
        icon.setText(ok ? "✓" : queued ? "…" : "!");
        icon.setTextSize(15);
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        icon.setTextColor(color);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(rounded(ok ? GREEN_SOFT : Color.parseColor("#F7E8E8"),
            14, 0));
        card.addView(icon, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        text(mid, nominal(e) + (e.optBoolean("test") ? " (tes)" : ""),
            19, INK, true);
        int code = e.optInt("code", 0);
        text(mid, host + (code > 0 ? " · HTTP " + code
            : queued ? " · menunggu terkirim" : " · belum terkirim"),
            14, MUTED, false);
        String id = e.optString("id");
        text(mid, "Percobaan " + Math.max(1, e.optInt("attempt", 0))
            + (id.isEmpty() ? "" : " · " + shortId(id)), 14, MUTED, false);
        card.addView(mid, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        TextView time = text(right, new SimpleDateFormat("HH.mm",
            Locale.getDefault()).format(new Date(e.optLong("ts"))),
            14, MUTED, false);
        time.setGravity(Gravity.END);
        TextView badgeView = new TextView(this);
        badgeView.setText(badge);
        badgeView.setTextSize(13);
        badgeView.setTypeface(Typeface.DEFAULT_BOLD);
        badgeView.setTextColor(color);
        badgeView.setBackground(rounded(
            ok ? GREEN_SOFT : Color.parseColor("#F7E8E8"), 14, 0));
        badgeView.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(6), 0, 0);
        right.addView(badgeView, blp);
        card.addView(right);

        card.setOnClickListener(v -> detail(e, host, badge));
        return card;
    }

    private String shortId(String id) {
        return id.length() <= 12 ? id : id.substring(0, 12);
    }

    private void detail(JSONObject e, String host, String badge) {
        StringBuilder sb = new StringBuilder();
        sb.append("Status: ").append(badge).append("\n");
        sb.append("Waktu: ").append(new SimpleDateFormat(
            "dd MMM yyyy HH.mm:ss", Locale.getDefault())
            .format(new Date(e.optLong("ts")))).append("\n");
        sb.append("Tujuan: ").append(host).append("\n");
        int code = e.optInt("code", 0);
        if (code > 0) sb.append("Kode HTTP: ").append(code).append("\n");
        sb.append("Percobaan: ").append(Math.max(1, e.optInt("attempt", 0)))
            .append("\n");
        if (!e.optString("id").isEmpty())
            sb.append("Event ID: ").append(e.optString("id")).append("\n");
        if (!e.optString("title").isEmpty())
            sb.append("\n").append(e.optString("title"));
        if (!e.optString("text").isEmpty())
            sb.append("\n").append(e.optString("text"));
        if (!e.optString("error").isEmpty())
            sb.append("\n\nCatatan: ").append(e.optString("error"));
        new AlertDialog.Builder(this)
            .setTitle(nominal(e))
            .setMessage(sb.toString())
            .setPositiveButton("Tutup", null)
            .show();
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }
}
