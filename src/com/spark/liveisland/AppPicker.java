package com.spark.liveisland;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 搜索、全选、反选；批量操作只影响当前搜索结果，搜索外的勾选保持不变。 */
final class AppPicker {
    private static final class Row {
        ApplicationInfo info;
        String label, pkg;
    }

    static void show(Activity activity, Runnable saved) {
        new Thread(() -> {
            List<Row> rows = load(activity);
            activity.runOnUiThread(() -> dialog(activity, rows, saved));
        }).start();
    }

    private static List<Row> load(Context c) {
        PackageManager pm = c.getPackageManager();
        Set<String> launchers = new HashSet<>();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(main, 0)) launchers.add(r.activityInfo.packageName);
        Set<String> selected = P.scope(c);
        List<Row> rows = new ArrayList<>();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            if (!info.enabled || c.getPackageName().equals(info.packageName)) continue;
            if ((system || updated) && !launchers.contains(info.packageName)) continue;
            Row row = new Row();
            row.info = info;
            row.pkg = info.packageName;
            row.label = String.valueOf(pm.getApplicationLabel(info));
            rows.add(row);
        }
        Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(rows, (a, b) -> {
            boolean as = selected.contains(a.pkg), bs = selected.contains(b.pkg);
            if (as != bs) return as ? -1 : 1;
            return collator.compare(a.label, b.label);
        });
        return rows;
    }

    private static void dialog(Activity a, List<Row> rows, Runnable saved) {
        boolean dark = (a.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int card = dark ? 0xFF1C283A : 0xFFFFFFFF;
        int cardAlt = dark ? 0xFF22303F : 0xFFF2F6FC;
        int border = dark ? 0xFF35445A : 0xFFE2E8F1;
        int text = dark ? 0xFFF2F6FB : 0xFF16202C;
        int sub = dark ? 0xFF9DADBE : 0xFF6B7C8F;
        int accent = dark ? 0xFF6FA8FF : 0xFF2F7BFF;
        int segBg = dark ? 0xFF2A3849 : 0xFFE6ECF5;
        int softAccent = dark ? 0x246FA8FF : 0x1F2F7BFF;

        Set<String> draft = new HashSet<>(P.scope(a));
        draft.retainAll(packages(rows));

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(a, 16);
        root.setPadding(pad, dp(a, 8), pad, dp(a, 8));
        root.setBackground(round(a, card, 26));

        EditText search = new EditText(a);
        search.setHint("搜索应用名或包名");
        search.setHintTextColor(sub);
        search.setTextColor(text);
        search.setSingleLine(true);
        search.setBackground(round(a, segBg, 14));
        search.setPadding(dp(a, 14), dp(a, 11), dp(a, 14), dp(a, 11));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = dp(a, 12);
        root.addView(search, sp);

        LinearLayout bulk = new LinearLayout(a);
        bulk.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView all = chip(a, "全选", softAccent, accent);
        TextView inverse = chip(a, "反选", softAccent, accent);
        bulk.addView(all);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-2, -2);
        ip.leftMargin = dp(a, 10);
        bulk.addView(inverse, ip);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.bottomMargin = dp(a, 12);
        root.addView(bulk, bp);

        ListView list = new ListView(a);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        Adapter adapter = new Adapter(a, rows, draft, cardAlt, border, text, sub, accent);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, dp(a, 340)));
        root.addView(bannerSection(a, dark, text, sub, accent));

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) { adapter.filter(s.toString()); }
            public void afterTextChanged(Editable s) {}
        });
        all.setOnClickListener(v -> adapter.bulk(false));
        inverse.setOnClickListener(v -> adapter.bulk(true));

        AlertDialog d = new AlertDialog.Builder(a).setTitle("选择消息来源应用").setView(root)
                .setPositiveButton("完成", (dlg, w) -> {
                    P.scope(a, draft);
                    saved.run();
                }).setNegativeButton("取消", null).create();
        d.show();
        d.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(accent);
        d.getButton(DialogInterface.BUTTON_NEGATIVE).setTextColor(sub);
    }

    private static View bannerSection(Activity a, boolean dark, int text, int sub, int accent) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(a, 14);
        box.setLayoutParams(bp);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 10), 0, dp(a, 6));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText("屏蔽原应用悬浮通知");
        t.setTextSize(15);
        t.setTextColor(text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        TextView d = new TextView(a);
        d.setText("关闭已上岛应用的顶部悬浮通知横幅，保留通知栏、声音与震动；需 Shizuku 授权");
        d.setTextSize(12);
        d.setTextColor(sub);
        texts.addView(t);
        texts.addView(d);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        Switch sw = new Switch(a);
        sw.setChecked(P.on(a, P.KEY_BLOCK_BANNER, false));
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, dark ? 0xFF3A4859 : 0xFFCFD8E3}));
        row.addView(sw);
        box.addView(row);

        TextView stateLine = new TextView(a);
        stateLine.setTextSize(12);
        stateLine.setTextColor(sub);
        Runnable refresh = () -> stateLine.setText(ShizukuBridge.stateText(ShizukuBridge.state()));
        refresh.run();
        stateLine.setOnClickListener(v -> {
            if (ShizukuBridge.state() == ShizukuBridge.State.NOT_AUTHORIZED) {
                ShizukuBridge.requestPermission();
            }
        });
        box.addView(stateLine);

        sw.setOnCheckedChangeListener((v, checked) -> {
            P.prefs(a).edit().putBoolean(P.KEY_BLOCK_BANNER, checked).apply();
            BannerBlocker.setEnabled(a, checked);
            refresh.run();
        });
        return box;
    }

    private static Set<String> packages(List<Row> rows) {
        Set<String> out = new HashSet<>();
        for (Row row : rows) out.add(row.pkg);
        return out;
    }

    private static TextView chip(Context c, String label, int bg, int fg) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(fg);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(12);
        t.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        t.setBackground(round(c, bg, 14));
        return t;
    }

    private static GradientDrawable round(Context c, int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    private static final class Adapter extends BaseAdapter {
        final Activity activity;
        final List<Row> all;
        final List<Row> shown = new ArrayList<>();
        final Set<String> selected;
        final int card, border, text, sub, accent;

        Adapter(Activity a, List<Row> rows, Set<String> selected,
                int card, int border, int text, int sub, int accent) {
            activity = a; all = rows; this.selected = selected; shown.addAll(rows);
            this.card = card; this.border = border; this.text = text; this.sub = sub; this.accent = accent;
        }

        void filter(String query) {
            shown.clear();
            String q = query.trim().toLowerCase(Locale.ROOT);
            for (Row row : all) if (q.isEmpty() || row.label.toLowerCase(Locale.ROOT).contains(q)
                    || row.pkg.toLowerCase(Locale.ROOT).contains(q)) shown.add(row);
            notifyDataSetChanged();
        }

        void bulk(boolean inverse) {
            for (Row row : shown) {
                if (inverse) { if (!selected.remove(row.pkg)) selected.add(row.pkg); }
                else selected.add(row.pkg);
            }
            notifyDataSetChanged();
        }

        public int getCount() { return shown.size(); }
        public Row getItem(int pos) { return shown.get(pos); }
        public long getItemId(int pos) { return pos; }

        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout row = convert instanceof LinearLayout ? (LinearLayout) convert : new LinearLayout(activity);
            row.removeAllViews();
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setColor(card);
            rowBg.setCornerRadius(dp(activity, 20));
            rowBg.setStroke(Math.max(1, dp(activity, 1)), border);
            row.setBackground(rowBg);
            row.setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = dp(activity, 10);
            row.setLayoutParams(rlp);

            Row item = getItem(pos);
            ImageView icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            try { icon.setImageDrawable(activity.getPackageManager().getApplicationIcon(item.info)); }
            catch (Throwable ignored) {}
            row.addView(icon, new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40)));

            LinearLayout texts = new LinearLayout(activity);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(activity, 12), 0, dp(activity, 8), 0);
            TextView label = new TextView(activity);
            label.setText(item.label);
            label.setTextSize(15);
            label.setTextColor(text);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setSingleLine(true);
            TextView pkg = new TextView(activity);
            pkg.setText(item.pkg);
            pkg.setTextSize(11);
            pkg.setTextColor(sub);
            pkg.setSingleLine(true);
            texts.addView(label);
            texts.addView(pkg);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

            ImageView check = new ImageView(activity);
            check.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            boolean on = selected.contains(item.pkg);
            applyCheck(check, on);
            row.addView(check, new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24)));

            View.OnClickListener toggle = v -> {
                boolean now;
                if (!selected.remove(item.pkg)) { selected.add(item.pkg); now = true; } else now = false;
                applyCheck(check, now);
            };
            row.setOnClickListener(toggle);
            check.setOnClickListener(toggle);
            return row;
        }

        private void applyCheck(ImageView check, boolean on) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            if (on) {
                g.setColor(accent);
                check.setImageResource(R.drawable.ic_check_white);
                int p = dp(activity, 3);
                check.setPadding(p, p, p, p);
            } else {
                g.setColor(Color.TRANSPARENT);
                g.setStroke(dp(activity, 1.5f), border);
                check.setImageDrawable(null);
                check.setPadding(0, 0, 0, 0);
            }
            check.setBackground(g);
        }
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
