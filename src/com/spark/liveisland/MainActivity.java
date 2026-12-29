package com.spark.liveisland;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import java.util.function.IntConsumer;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int OK_GREEN = 0xFF33C07A;
    private static final String REPO = "https://github.com/6I0IM77/atom-island-notification";
    private static final String RELEASES_API = "https://api.github.com/repos/6I0IM77/atom-island-notification/releases/latest";
    private static final int WARN_AMBER = 0xFFF2A33C;

    private SharedPreferences p;
    private LinearLayout col;
    private ScrollView scroll;
    private LinearLayout previewHost;
    private TextView scopeSummary;
    private Button segMsg;
    private Button segCall;
    private String previewKind = "message";
    private boolean statusExpanded = false;
    private boolean tipsExpanded = false;
    private boolean dark;

    private int bg, card, cardAlt, capsule, pillBg, border, text, sub, accent, accent2, disabled;
    private int glassTop, glassBottom, glassStroke, softAccent, segBg, stripIcon;
    private float u = 1f;

    @Override protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        p = P.prefs(this);
        if (!p.getBoolean(P.KEY_BLOCK_RESET, false)) {
            p.edit().remove(P.KEY_BLOCK_BANNER).putBoolean(P.KEY_BLOCK_RESET, true).apply();
        }
        Island.channels(this);
        setContentView(build());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        App.rebind(getApplication());
        KeepAlive.start(this);
        applyRecents(p.getBoolean(P.KEY_HIDE_BG, false));
        Pickup.migrate(this);
        ListenerGuard.ensure(this);
        ListenerGuard.ensurePromoted(this);
        int y = scroll != null ? scroll.getScrollY() : 0;
        setContentView(build());
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void rebuildKeepingScroll() {
        int y = scroll != null ? scroll.getScrollY() : 0;
        setContentView(build());
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void applyTheme() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = mode == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = 0xFF16202E;
            card = 0xFF1F2B3D;
            cardAlt = 0xFF253244;
            capsule = 0xFF2A3850;
            pillBg = 0xFF32425A;
            border = 0xFF3D4E66;
            text = 0xFFF2F6FB;
            sub = 0xFFA6B6C7;
            accent = 0xFF6FA8FF;
            accent2 = 0xFFFF87AE;
            disabled = 0xFF6F7E8D;
            glassTop = 0xE61F2B3D;
            glassBottom = 0xD218222F;
            glassStroke = 0x2BFFFFFF;
            softAccent = 0x266FA8FF;
            segBg = 0xFF304054;
            stripIcon = 0xFF1C2719;
        } else {
            bg = 0xFFEDF1F7;
            card = 0xFFFFFFFF;
            cardAlt = 0xFFF2F6FC;
            capsule = 0xFFFFFFFF;
            pillBg = 0xFFF2F6FC;
            border = 0xFFE2E8F1;
            text = 0xFF16202C;
            sub = 0xFF6B7C8F;
            accent = 0xFF2F7BFF;
            accent2 = 0xFFFF6E92;
            disabled = 0xFFA5B1BF;
            glassTop = 0xFCFFFFFF;
            glassBottom = 0xF2FAFDFF;
            glassStroke = 0x99FFFFFF;
            softAccent = 0x1F2F7BFF;
            segBg = 0xFFE6ECF5;
            stripIcon = 0xFF1C2719;
        }
    }

    private GradientDrawable stripBackground() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF9DBE8F);
        g.setCornerRadius(dp(12));
        return g;
    }

    private void applySystemBars() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        View decor = getWindow().getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (dark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        decor.setSystemUiVisibility(flags);
    }

    private View build() {
        applyTheme();
        applySystemBars();
        float wdp = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density;
        u = Math.max(0.1f, (wdp - 72f) / 1440f);

        FrameLayout root = new FrameLayout(this);
        root.addView(new Backdrop(this, dark), new FrameLayout.LayoutParams(-1, -1));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int statusPad = getResources().getDimensionPixelSize(
                getResources().getIdentifier("status_bar_height", "dimen", "android"));
        col.setPadding(dp(20), statusPad + dp(14), dp(20), dp(30));
        scroll.addView(col);

        col.addView(titleBar());
        col.addView(previewCard(), gap(26));
        col.addView(messageCard(), gap(14));
        col.addView(pickupCard(), gap(14));
        col.addView(callCard(), gap(14));
        col.addView(downloadCard(), gap(14));
        col.addView(chargingCard(), gap(14));
        col.addView(retentionCard(), gap(14));
        col.addView(tipsCard(), gap(14));
        col.addView(footer(), gap(18));

        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        return root;
    }

    private int[] glowColors() {
        if (dark) return new int[]{0x332E63FF, 0x2E5B3CFF, 0x1A1F6BFF};
        return new int[]{0x339FC3FF, 0x26FFC49B, 0x149FB8FF};
    }

    /** 固定不随内容滚动的柔光背景层。 */
    private static final class Glow extends View {
        private final int base;
        private final int[] colors;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[][] spots = {
                {0.02f, 0.0f, 0.62f},
                {1.0f, 0.06f, 0.58f},
                {0.5f, 0.66f, 0.75f}
        };

        Glow(Context c, int base, int[] colors) {
            super(c);
            this.base = base;
            this.colors = colors;
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            canvas.drawColor(base);
            float r = Math.max(w, h);
            for (int i = 0; i < spots.length && i < colors.length; i++) {
                float cx = w * spots[i][0];
                float cy = h * spots[i][1];
                paint.setShader(new RadialGradient(cx, cy, r * spots[i][2], colors[i],
                        Color.TRANSPARENT, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
            }
            paint.setShader(null);
        }
    }

    /**
     * 全屏背景：用户提供的蓝色渐变壁纸，按屏幕比例居中裁切。
     * 浅色模式铺一层由浅到深的白色薄纱，深色模式压一层深蓝黑遮罩，保证两种模式下文字都可读。
     */
    private static final class Backdrop extends View {
        private final Bitmap bmp;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private final int topColor, bottomColor;
        private Shader veil;

        Backdrop(Context c, boolean darkMode) {
            super(c);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            bmp = BitmapFactory.decodeResource(c.getResources(), R.drawable.app_bg, o);
            // 深色：60% → 80% 深蓝遮罩；浅色：8% → 55% 白色薄纱
            topColor = darkMode ? 0x99101A29 : 0x1AFFFFFF;
            bottomColor = darkMode ? 0xCC0A1220 : 0x8CFFFFFF;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            veil = new LinearGradient(0, 0, 0, Math.max(1, h), topColor, bottomColor,
                    Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (bmp != null && !bmp.isRecycled() && w > 0 && h > 0) {
                float scale = Math.max(w / (float) bmp.getWidth(), h / (float) bmp.getHeight());
                float dx = (w - bmp.getWidth() * scale) / 2f;
                float dy = (h - bmp.getHeight() * scale) / 2f;
                matrix.setScale(scale, scale);
                matrix.postTranslate(dx, dy);
                canvas.drawBitmap(bmp, matrix, paint);
            }
            if (veil != null) {
                veilPaint.setShader(veil);
                canvas.drawRect(0, 0, w, h, veilPaint);
            }
        }
    }

    private LinearLayout titleBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(2), 0, dp(10));

        LinearLayout leftSlot = new LinearLayout(this);
        leftSlot.setGravity(Gravity.CENTER);
        leftSlot.addView(iconView(R.drawable.ic_app_badge, 26),
                new LinearLayout.LayoutParams(dp(26), dp(26)));
        bar.addView(leftSlot, new LinearLayout.LayoutParams(dp(32), dp(42)));

        TextView title = line("原子岛通知", 17, text, true);
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView more = iconView(R.drawable.ic_more, 22);
        more.setOnClickListener(v -> moreDialog());
        bar.addView(more, new LinearLayout.LayoutParams(dp(32), dp(42)));
        return bar;
    }

    private AlertDialog currentDialog;

    private void moreDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(10), pad, dp(10));

        LinearLayout.LayoutParams r0 = new LinearLayout.LayoutParams(-1, -2);
        r0.bottomMargin = dp(10);
        box.addView(moreRow(R.drawable.ic_msg, "选择应用", "已选择 " + P.scope(this).size() + " 个应用", v -> {
            dismissCurrent();
            AppPicker.show(this, () -> {
                Bridge.reload();
                BannerBlocker.onScopeChanged(MainActivity.this);
                updateScopeSummary();
                refreshPreview();
                // 从设置页进入应用选择，完成后回到设置页，而不是直接落在主菜单。
                rebuildKeepingScroll();
                moreDialog();
            });
        }), r0);
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(-1, -2);
        r2.topMargin = dp(10);
        r2.bottomMargin = dp(10);
        box.addView(moreRow(R.drawable.ic_check, "权限申请与运行状态", "通知使用权、无障碍、实时活动等", v -> {
            dismissCurrent(); statusDialog();
        }), r2);
        LinearLayout.LayoutParams r4 = new LinearLayout.LayoutParams(-1, -2);
        r4.topMargin = dp(10);
        box.addView(moreRow(R.drawable.ic_info, "关于", "版本与应用说明", v -> {
            dismissCurrent(); about();
        }), r4);

        // 隐藏后台放到设置页最底部，避免夹在权限和关于之间。
        LinearLayout.LayoutParams r5 = new LinearLayout.LayoutParams(-1, -2);
        r5.topMargin = dp(10);
        LinearLayout hide = new LinearLayout(this);
        hide.setOrientation(LinearLayout.VERTICAL);
        hide.setPadding(dp(14), dp(2), dp(14), dp(2));
        hide.setBackground(round(softAccent, 18));
        hide.addView(switchRow("隐藏软件的后台", "开启后不出现在最近任务（多任务）列表；常驻固定通知与后台服务照旧", P.KEY_HIDE_BG, false));
        box.addView(hide, r5);

        currentDialog = new AlertDialog.Builder(this).setView(box).create();
        currentDialog.show();
        currentDialog.getWindow().setBackgroundDrawable(glassCard());
    }

    private void dismissCurrent() {
        if (currentDialog != null) { currentDialog.dismiss(); currentDialog = null; }
    }

    private LinearLayout moreRow(int iconRes, String title, String detail, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(round(softAccent, 18));
        row.addView(iconView(iconRes, 22));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1);
        tp.leftMargin = dp(12);
        texts.addView(line(title, 15, text, true));
        TextView d2 = line(detail, 12, sub, false);
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(-1, -2);
        dp2.topMargin = dp(3);
        texts.addView(d2, dp2);
        row.addView(texts, tp);

        TextView arrow = line("›", 18, disabled, false);
        arrow.setPadding(dp(8), 0, 0, 0);
        row.addView(arrow);
        row.setOnClickListener(click);
        pressFeedback(row);
        return row;
    }

    private void testDialog() {
        ScrollView sv = new ScrollView(this);
        sv.addView(testCard());
        int pad = dp(16);
        sv.setPadding(pad, pad, pad, pad);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("自检与测试")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .create();
        d.show();
        d.getWindow().setBackgroundDrawable(glassCard());
    }

    private void statusDialog() {
        statusExpanded = true;
        ScrollView sv = new ScrollView(this);
        sv.addView(statusCard());
        int pad = dp(16);
        sv.setPadding(pad, pad, pad, pad);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("权限申请与运行状态")
                .setView(sv)
                .setPositiveButton("完成", (dialog, which) -> {
                    dialog.dismiss();
                    // 和选择应用一致：二级页操作完成后回到设置页。
                    moreDialog();
                })
                .create();
        d.show();
        d.getWindow().setBackgroundDrawable(glassCard());
    }

    private void about() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));

        TextView msg = line("版本 " + versionName() + "\n6I0IM77\n\n独立免 root 版，通过通知使用权与无障碍让消息、通话以实时活动方式上岛。", 13, text, false);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.bottomMargin = dp(12);
        box.addView(msg, mp);

        box.addView(moreRow(R.drawable.ic_info, "GitHub 仓库",
                "github.com/6I0IM77/atom-island-notification", v -> openUrl(REPO)));

        final TextView result = line("点击下方按钮检测 GitHub 上的最新版本", 12, sub, false);
        result.setPadding(0, dp(10), 0, 0);
        result.setLineSpacing(dp(3), 1);
        final TextView check = line("检测更新", 15, Color.WHITE, true);
        check.setGravity(Gravity.CENTER);
        check.setMinHeight(dp(48));
        check.setPadding(dp(14), dp(12), dp(14), dp(12));
        check.setBackground(round(accent, 14));
        check.setOnClickListener(v -> checkLatest(check, result));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(14);
        box.addView(check, cp);
        box.addView(result);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("关于原子岛通知")
                .setView(box)
                .setPositiveButton("关闭", null)
                .create();
        d.show();
        d.getWindow().setBackgroundDrawable(glassCard());
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "1.0.4"; }
    }

    private void checkLatest(TextView button, TextView result) {
        if (!button.isEnabled()) return;
        button.setEnabled(false);
        button.setAlpha(.58f);
        button.setText("检测中…");
        result.setTextColor(sub);
        result.setText("正在连接 GitHub…");
        result.setClickable(false);
        new Thread(() -> {
            String tag = null, html = REPO, asset = null, error = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES_API).openConnection();
                c.setConnectTimeout(9000);
                c.setReadTimeout(9000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "Atom-Island-Notification/" + versionName());
                int code = c.getResponseCode();
                if (code == 200) {
                    JSONObject o = new JSONObject(read(c.getInputStream()));
                    tag = o.optString("tag_name", "");
                    if (tag.isEmpty()) tag = null;
                    String h = o.optString("html_url", "");
                    if (!h.isEmpty()) html = h;
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) for (int i = 0; i < assets.length(); i++) {
                        JSONObject item = assets.optJSONObject(i);
                        String name = item == null ? null : item.optString("name", "");
                        if (name != null && name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                            asset = item.optString("browser_download_url", "");
                            break;
                        }
                    }
                } else {
                    error = "HTTP " + code;
                }
                c.disconnect();
            } catch (Exception e) {
                error = e.getClass().getSimpleName();
            }
            final String ft = tag, fh = html, fa = asset, fe = error;
            runOnUiThread(() -> {
                button.setEnabled(true);
                button.setAlpha(1f);
                button.setText("检测更新");
                if (ft == null) {
                    result.setTextColor(sub);
                    result.setText("检测失败，请检查网络后重试" + (fe == null ? "" : "（" + fe + "）"));
                    return;
                }
                int cmp = compareVersions(ft, versionName());
                if (cmp > 0) {
                    final String url = fa == null || fa.isEmpty() ? fh : fa;
                    result.setTextColor(accent);
                    result.setText("发现新版本 " + ft + "  ·  点击这里打开下载页");
                    result.setClickable(true);
                    result.setOnClickListener(v -> openUrl(url));
                } else {
                    result.setTextColor(sub);
                    result.setText("已是最新版本  ·  " + ft);
                    result.setClickable(false);
                }
            });
        }, "update-check").start();
    }

    private static String read(InputStream in) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) out.append(line);
            return out.toString();
        }
    }

    private static int compareVersions(String a, String b) {
        String[] x = a.replaceFirst("^[vV]", "").split("[.-]");
        String[] y = b.replaceFirst("^[vV]", "").split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? parseInt(x[i]) : 0;
            int yi = i < y.length ? parseInt(y[i]) : 0;
            if (xi != yi) return xi > yi ? 1 : -1;
        }
        return 0;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9].*", "")); }
        catch (Exception e) { return 0; }
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Throwable t) { toast("未找到可打开链接的应用"); }
    }

    // ---------------- 实时预览 ----------------

    private LinearLayout previewCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        box.setPadding(dp(16), dp(16), dp(16), dp(14));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.HORIZONTAL);
        titleWrap.setGravity(Gravity.CENTER_VERTICAL);
        titleWrap.addView(dot(7, accent));
        TextView title = line("实时预览", 16, text, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(8);
        titleWrap.addView(title, tp);
        header.addView(titleWrap, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(segment());
        box.addView(header);

        previewHost = new LinearLayout(this);
        previewHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = dp(14);
        box.addView(previewHost, hp);
        renderPreview();
        return box;
    }

    private LinearLayout segment() {
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.HORIZONTAL);
        holder.setGravity(Gravity.CENTER_VERTICAL);
        holder.setBackground(round(segBg, 999));
        holder.setPadding(dp(3), dp(3), dp(3), dp(3));

        segMsg = segButton("消息", "message");
        segCall = segButton("通话", "call");
        holder.addView(segMsg, new LinearLayout.LayoutParams(dp(58), dp(30)));
        holder.addView(segCall, new LinearLayout.LayoutParams(dp(58), dp(30)));
        styleSegments();
        return holder;
    }

    private Button segButton(String label, String kind) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> {
            previewKind = kind;
            renderPreview();
        });
        return b;
    }

    private void styleSegments() {
        if (segMsg == null || segCall == null) return;
        applySegment(segMsg, "message".equals(previewKind));
        applySegment(segCall, "call".equals(previewKind));
    }

    private void applySegment(Button b, boolean on) {
        b.setTextColor(on ? Color.WHITE : sub);
        b.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setBackground(on ? round(accent, 999) : null);
    }

    private void refreshPreview() {
        if (previewHost != null) renderPreview();
    }

    private void renderPreview() {
        if (previewHost == null) return;
        previewHost.removeAllViews();
        styleSegments();
        if (!P.on(this, "enabled", true)) {
            previewHost.addView(statusStrip(fallbackAvatar("通", dpx(100)), "已关闭", null, false));
            return;
        }
        if ("call".equals(previewKind)) renderCallPreview();
        else renderMessagePreview();
    }

    /** 按截图 1440×161 等比缩放的真实状态栏 + 原子岛胶囊。 */
    private FrameLayout statusStrip(View avatar, String text, String badge, boolean on) {
        FrameLayout strip = new FrameLayout(this);
        strip.setBackground(stripBackground());
        strip.setLayoutParams(new LinearLayout.LayoutParams(-1, dpx(161)));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        left.addView(line("21:48", dsp(50), stripIcon, true));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.START | Gravity.CENTER_VERTICAL);
        lp.leftMargin = dpx(77);
        strip.addView(left, lp);

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dpx(517), dpx(127), Gravity.CENTER);
        strip.addView(islandPill(avatar, text, badge, on), pp);

        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.END | Gravity.CENTER_VERTICAL);
        rp.rightMargin = dpx(79);
        strip.addView(rightStatus(), rp);
        return strip;
    }

    private LinearLayout islandPill(View avatar, String text, String badge, boolean on) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(round(on ? 0xFF000000 : 0xFF3C3C3C, 999));
        pill.setPadding(dpx(16), 0, dpx(33), 0);
        pill.addView(avatar);

        View spacer = new View(this);
        pill.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));

        TextView label = line(text, dsp(56), on ? Color.WHITE : 0xFFC6C6C6, true);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setMaxWidth(dpx(270));
        pill.addView(label);

        if (badge != null) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.leftMargin = dpx(15);
            pill.addView(countBadge(badge), blp);
        }
        return pill;
    }

    private TextView countBadge(String s) {
        int d2 = s != null && s.length() > 1 ? dpx(70) : dpx(53);
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(dsp(30));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFF323232);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(d2, dpx(53)));
        return t;
    }

    private LinearLayout rightStatus() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        row.addView(new StatusIcon(this, StatusIcon.BARS, stripIcon),
                new LinearLayout.LayoutParams(dpx(55), dpx(42)));

        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dpx(46), dpx(46));
        rp.leftMargin = dpx(18);
        row.addView(new StatusIcon(this, StatusIcon.RING, stripIcon), rp);
        return row;
    }

    private void renderMessagePreview() {
        String app = "微信";
        String sender = "m雪";
        int unread = 1;
        boolean avatarLeft = Display.avatarLeft(this);
        boolean contentRight = Display.contentRight(this);

        if (!P.scope(this).contains("com.tencent.mm")) {
            previewHost.addView(statusStrip(fallbackAvatar("微", dpx(100)), "未选中", null, false));
            return;
        }

        boolean showCount = P.on(this, "show_count", true);
        String body = "晚上见";
        String text = contentRight ? body : sender;
        String badge = showCount && unread > 0 ? Display.unreadLabel(unread) : null;

        previewHost.addView(statusStrip(avatarFor(avatarLeft, "微", dpx(100)), text, badge, true));
    }

    private void renderCallPreview() {
        if (!P.on(this, "call_island", true)) {
            previewHost.addView(statusStrip(fallbackAvatar("话", dpx(100)), "通话关闭", null, false));
            return;
        }

        boolean contactAvatar = P.on(this, "call_contact_avatar", true) && Display.avatarLeft(this);
        // 开：联系人头像样例；关：应用图标，与消息预览同一套左侧显示切换逻辑。
        previewHost.addView(statusStrip(avatarFor(contactAvatar, "微", dpx(100)), "00:12", null, true));
    }

    // ---------------- 消息岛 · 内容 ----------------

    private LinearLayout messageCard() {
        LinearLayout box = section(R.drawable.ic_msg, "消息岛 · 内容");
        box.addView(switchRow("启用原子岛通知", "支持符合条件的应用消息上岛", "enabled", true));
        box.addView(divider());
        box.addView(scopeRow());
        box.addView(divider());
        box.addView(displayLeftRow());
        box.addView(divider());
        box.addView(displayRightRow());
        box.addView(divider());
        box.addView(switchRow("显示未读数量", "在原子岛上显示未读消息数量", "show_count", true));
        return box;
    }

    private LinearLayout pickupCard() {
        LinearLayout box = section(R.drawable.ic_check, "取件码 · 快递与驿站");
        box.addView(switchRow("自动识别取件码", "购物 / 快递通知、短信和聊天转发都会识别；没有取件码时显示“待取件”", "pickup_enabled", true));
        return box;
    }

    private LinearLayout callCard() {
        LinearLayout box = section(R.drawable.ic_call, "通话岛 · 实时状态");
        box.addView(switchRow("通话上岛", "微信、QQ、TIM 及其他第三方通话", "call_island", true));
        box.addView(divider());
        box.addView(switchRow("显示通话联系人头像", "取不到头像时回退应用图标", "call_contact_avatar", true));
        box.addView(divider());
        box.addView(switchRow("所有应用通话上岛", "关闭后仅微信、QQ、TIM；系统电话不接管", "call_island_all", true));
        box.addView(divider());
        box.addView(sliderRow("计时延迟补偿", "call_settle_ms", 2000, 0, 3000, 100, "毫秒"));
        box.addView(divider());
        return box;
    }

    private LinearLayout downloadCard() {
        LinearLayout box = section(R.drawable.ic_timer, "下载岛 · 下载进度");
        box.addView(switchRow("下载进度上岛", "选中应用出现下载进度通知时优先显示，左侧应用图标、右侧圆环进度；下载期间消息暂存，结束后恢复显示", "download_island", true));
        return box;
    }

    private LinearLayout chargingCard() {
        LinearLayout box = section(R.drawable.ic_charge_island, "充电岛 · 充电状态");
        box.addView(switchRow("充电常驻", "插电显示当前电量与超快充电状态，使用官方单/双闪电图标；默认关闭，避免与系统原生充电岛重叠", "charging_island", false));
        return box;
    }

    private LinearLayout retentionCard() {
        LinearLayout box = section(R.drawable.ic_timer, "停留与消失");
        box.addView(switchRow("消息结束驻留", "消息结束后，保持上岛一段时间", "permanent", false));
        box.addView(divider());
        box.addView(sliderRow("显示时长", "show_seconds", 8, 3, 30, 1, "秒"));
        return box;
    }

    // ---------------- 自检 ----------------

    private LinearLayout testCard() {
        LinearLayout box = section(R.drawable.ic_spark, "自检与测试");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(12);
        rp.bottomMargin = dp(10);
        box.addView(row, rp);

        row.addView(chip("发一条测试消息卡", v -> {
            Island.testMessage(this); toast("已投递，回到桌面看顶部胶囊");
        }), weight(0));
        row.addView(chip("发一张计时中通话卡", v -> {
            Island.testCall(this); toast("已投递，回到桌面看计时胶囊");
        }), weight(6));
        row.addView(chip("发一张挂断通话卡", v -> {
            Island.testHangup(this); toast("已投递挂断状态测试卡");
        }), weight(6));
        return box;
    }

    private LinearLayout.LayoutParams weight(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1);
        lp.leftMargin = dp(leftMargin);
        return lp;
    }

    private TextView chip(String label, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(10);
        t.setTextColor(accent);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setBackground(round(softAccent, 14));
        t.setPadding(dp(6), 0, dp(6), 0);
        t.setOnClickListener(click);
        pressFeedback(t);
        return t;
    }

    // ---------------- 说明 / 权限 ----------------

    private LinearLayout tipsCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        box.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconView(R.drawable.ic_info, 19));
        TextView title = line("能力边界与提示", 16, text, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1);
        tp.leftMargin = dp(8);
        header.addView(title, tp);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setVisibility(tipsExpanded ? View.VISIBLE : View.GONE);
        ImageView arrow = iconView(R.drawable.ic_chevron, 18);
        arrow.setRotation(tipsExpanded ? 180 : 0);
        header.addView(arrow);
        header.setOnClickListener(v -> {
            tipsExpanded = !tipsExpanded;
            arrow.animate().rotation(tipsExpanded ? 180 : 0).setDuration(160).start();
            content.setVisibility(tipsExpanded ? View.VISIBLE : View.GONE);
        });
        box.addView(header);
        String[] tips = {
                "首次使用：开启通知使用权、无障碍、“显示实时活动”，再退出本 App 查看原子岛。",
                "通知只在本机处理，不上传；点击卡片进入原会话或通话页。",
                "多岛同屏、胶囊宽度、计时和卡片外观由 OriginOS 官方实时活动渲染。",
                "无 root 无法复刻自绘渐变卡、左右半区宽度、长按小窗回复与滑动手势。",
                "微信接通判定不能使用 SystemUI 的特权音频通道信息，只能依据通知状态。",
                "包名声明为 com.google.android.apps.maps 是为了进入系统原子岛白名单，与地图功能无关。",
                "装好后必须在系统设置里为本应用打开「显示实时活动」，否则原子岛不会显示卡片。"
        };
        for (String s : tips) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(7), 0, dp(7));
            row.addView(line("·", 12, accent, true));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1);
            sp.leftMargin = dp(6);
            row.addView(line(s, 12.5f, sub, false), sp);
            content.addView(row);
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(8);
        box.addView(content, cp);
        return box;
    }

    private LinearLayout statusCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        box.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconView(R.drawable.ic_check, 19));
        TextView title = line("权限申请与运行状态", 16, text, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1);
        tp.leftMargin = dp(8);
        header.addView(title, tp);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setVisibility(statusExpanded ? View.VISIBLE : View.GONE);
        ImageView arrow = iconView(R.drawable.ic_chevron, 18);
        arrow.setRotation(statusExpanded ? 180 : 0);
        header.addView(arrow);
        header.setOnClickListener(v -> {
            statusExpanded = !statusExpanded;
            arrow.animate().rotation(statusExpanded ? 180 : 0).setDuration(160).start();
            content.setVisibility(statusExpanded ? View.VISIBLE : View.GONE);
        });
        box.addView(header);
        content.setPadding(0, dp(10), 0, 0);

        boolean granted = listenerOn();
        boolean connected = Bridge.connected();
        boolean a11y = a11yOn();
        boolean promoted = Island.allowed(this);
        boolean battery = batteryOk();
        boolean allow = notificationsOn();

        String listenerText = connected ? "已授权，监听服务已连接"
                : granted ? "已授权但服务未连接，正在自动重绑" : "已被系统关闭，收不到通知";
        // 不管当前是否已连接，都直接跳到系统的「通知使用权」页面；
        // OEM 经常在重启后把这里关掉，行内不再做“立即重绑”的误导性操作。
        content.addView(stateRow("通知使用权", listenerText, "去设置", connected,
                v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        content.addView(stateRow("无障碍保活", a11y ? "已开启，后台不易被清理" : "未开启，后台容易被清理",
                a11y ? null : "去开启", a11y, v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        content.addView(stateRow("系统「显示实时活动」", promoted ? "已具备上岛资格，若岛上无卡片请到系统设置确认开关"
                        : "需在系统设置中开启，否则原子岛不显示卡片",
                "去设置", promoted, v -> openNotificationSettings()));
        content.addView(stateRow("电池优化", battery ? "已不限制，后台可稳定运行" : "仍受限，建议设为不限制",
                battery ? null : "去设置", battery, v -> askBattery()));
        content.addView(stateRow("允许通知", allow ? "系统通知总开关已允许" : "已关闭，收不到任何通知",
                allow ? null : "去设置", allow, v -> openNotificationSettings()));

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        box.addView(content, cp);
        return box;
    }

    // ---------------- 底部 ----------------

    private LinearLayout footer() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(7), dp(12), dp(7));
        row.setBackground(round(dark ? 0x33000000 : 0x59FFFFFF, 999));

        row.addView(iconView(R.drawable.ic_heart, 15));
        TextView t = line("支持作者", 12, sub, false);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(6);
        row.addView(t, tp);

        View sp = new View(this);
        row.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));

        row.addView(footerLink("微信赞赏", v -> showQr(R.drawable.donate_qr, "微信赞赏码")));
        return row;
    }

    private TextView footerLink(String s, View.OnClickListener click) {
        TextView t = line(s, 12, accent, false);
        t.setPadding(dp(2), dp(3), dp(2), dp(3));
        t.setOnClickListener(click);
        return t;
    }

    // ---------------- 通用组件 ----------------

    private LinearLayout section(int iconRes, String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        box.setPadding(dp(18), dp(16), dp(18), dp(8));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconView(iconRes, 22));
        TextView titleView = line(title, 16, text, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1);
        tp.leftMargin = dp(8);
        header.addView(titleView, tp);
        box.addView(header);
        return box;
    }

    private GradientDrawable glassCard() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{glassTop, glassBottom});
        g.setCornerRadius(dp(26));
        g.setStroke(Math.max(1, dp(1)), glassStroke);
        return g;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(border);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        return v;
    }

    private View scopeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(line("选择应用", 15, text, true));
        scopeSummary = line("已选择 " + P.scope(this).size() + " 个应用", 12, sub, false);
        texts.addView(scopeSummary, gap(3));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        TextView arrow = line("›", 18, disabled, false);
        arrow.setPadding(dp(8), 0, 0, 0);
        row.addView(arrow);
        row.setOnClickListener(v -> AppPicker.show(this, () -> {
            Bridge.reload();
            BannerBlocker.onScopeChanged(MainActivity.this);
            updateScopeSummary();
            refreshPreview();
        }));
        return row;
    }

    private void updateScopeSummary() {
        if (scopeSummary != null) {
            scopeSummary.setText("已选择 " + P.scope(this).size() + " 个应用");
        }
    }

    private View displayLeftRow() {
        return segmentedRow("左侧显示", "优先显示联系人头像，取不到时退回应用图标",
                new String[]{"联系人头像", "应用图标"}, Display.avatarLeft(this) ? 0 : 1, which -> {
                    p.edit().putString(Display.LEFT, which == 0 ? Display.LEFT_AVATAR : Display.LEFT_ICON).apply();
                    Bridge.reload();
                    refreshPreview();
                });
    }

    private View displayRightRow() {
        return segmentedRow("右侧显示", "选消息内容时，联系人名字自动放到左侧",
                new String[]{"联系人名字", "消息内容"}, Display.contentRight(this) ? 1 : 0, which -> {
                    p.edit().putString(Display.RIGHT, which == 0 ? Display.RIGHT_NAME : Display.RIGHT_CONTENT).apply();
                    Bridge.reload();
                    refreshPreview();
                });
    }

    /** 标题 + 说明 + 两选一的分段控件，与页面其它设置行同一套排版。 */
    private View segmentedRow(String title, String detail, String[] labels, int selected, IntConsumer pick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.addView(line(title, 15, text, true));
        row.addView(line(detail, 12, sub, false), gap(3));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(10);
        row.addView(chips, cp);

        TextView[] cells = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView chip = line(labels[i], 13, sub, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(9), 0, dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(8);
            chips.addView(chip, lp);
            cells[i] = chip;
            final int index = i;
            chip.setOnClickListener(v -> {
                pick.accept(index);
                paintSegment(cells, index);
            });
        }
        paintSegment(cells, selected);
        return row;
    }

    private void paintSegment(TextView[] cells, int selected) {
        for (int i = 0; i < cells.length; i++) {
            boolean on = i == selected;
            cells[i].setTextColor(on ? Color.WHITE : sub);
            cells[i].setBackground(round(on ? accent : (dark ? 0xFF2D3C50 : 0xFFEDF1F7), 12));
        }
    }

    private View actionRow(String title, String detail, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(line(title, 15, text, true));
        texts.addView(line(detail, 12, sub, false), gap(3));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        TextView arrow = line("›", 18, disabled, false);
        arrow.setPadding(dp(8), 0, 0, 0);
        row.addView(arrow);
        row.setOnClickListener(click);
        return row;
    }

    private LinearLayout stateRow(String title, String detail, String action, boolean ok, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(10);
        row.addView(dot(8, ok ? OK_GREEN : WARN_AMBER), dlp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(line(title, 14.5f, text, true));
        texts.addView(line(detail, 11.5f, sub, false), gap(3));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        if (action != null) {
            TextView link = line(action, 12, accent, false);
            link.setPadding(dp(10), dp(6), 0, dp(6));
            row.addView(link);
        }
        if (click != null) row.setOnClickListener(click);
        return row;
    }

    private View sliderRow(String title, String key, int def, int min, int max, int step, String unit) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(13), 0, dp(6));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(line(title, 15, text, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView val = line(valueText(p.getInt(key, def), unit), 12.5f, sub, false);
        top.addView(val);
        row.addView(top);

        SeekBar bar = new SeekBar(this);
        bar.setMax((max - min) / step);
        bar.setProgress(Math.max(0, Math.min(max, p.getInt(key, def)) - min) / step);
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(border));
        bar.setSplitTrack(false);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int n, boolean u) {
                val.setText(valueText(min + n * step, unit));
            }
            public void onStartTrackingTouch(SeekBar s) {
            }
            public void onStopTrackingTouch(SeekBar s) {
                p.edit().putInt(key, min + s.getProgress() * step).apply();
                Bridge.reload();
                refreshPreview();
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(34));
        bp.topMargin = dp(2);
        row.addView(bar, bp);
        return row;
    }

    private String valueText(int value, String unit) {
        if (unit.equals("秒")) return value + " 秒";
        return value == 0 ? "不补偿" : value + " ms";
    }

    /** 把本应用的任务从最近任务（多任务）列表里隐藏 / 恢复。 */
    private void applyRecents(boolean exclude) {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            java.util.List<android.app.ActivityManager.AppTask> tasks = am.getAppTasks();
            int n = tasks == null ? 0 : tasks.size();
            if (tasks != null) for (android.app.ActivityManager.AppTask t : tasks) t.setExcludeFromRecents(exclude);
            android.util.Log.i("LI", "recents exclude=" + exclude + " tasks=" + n);
        } catch (Throwable t) {
            android.util.Log.w("LI", "recents exclude failed", t);
        }
    }

    private View switchRow(String title, String detail, String key, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(line(title, 15, text, true));
        texts.addView(line(detail, 12, sub, false), gap(3));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        Switch sw = new Switch(this);
        sw.setChecked(p.getBoolean(key, def));
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, dark ? 0xFF3F4E62 : 0xFFCFD8E3}));
        sw.setOnCheckedChangeListener((v, checked) -> {
            p.edit().putBoolean(key, checked).apply();
            if (P.KEY_BLOCK_BANNER.equals(key)) {
                BannerBlocker.setEnabled(MainActivity.this, checked);
            } else {
                if (P.KEY_HIDE_BG.equals(key)) {
                    applyRecents(checked);
                } else if (key.equals("enabled")) {
                    KeepAlive.start(this);
                }
                Bridge.reload();
            }
            refreshPreview();
            sw.setTrackTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, new int[]{}},
                    new int[]{accent, dark ? 0xFF3F4E62 : 0xFFCFD8E3}));
        });
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private void showQr(int res, String title) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(res);
        iv.setAdjustViewBounds(true);
        int pad = dp(16);
        iv.setPadding(pad, pad, pad, pad);
        iv.setOnLongClickListener(v -> { saveQr(res); return true; });
        new AlertDialog.Builder(this).setTitle(title).setMessage("长按二维码保存到相册")
                .setView(iv).setPositiveButton("关闭", null).show();
    }

    private void saveQr(int res) {
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "原子岛通知-支持二维码-" + System.currentTimeMillis() + ".png");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/原子岛通知");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("相册写入失败");
            Bitmap bitmap = BitmapFactory.decodeResource(getResources(), res);
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, ready, null, null);
            toast("二维码已保存到相册");
        } catch (Throwable t) {
            if (uri != null) try { getContentResolver().delete(uri, null, null); } catch (Throwable ignored) {}
            toast("保存失败");
        }
    }

    private Button actionButton(String text, View.OnClickListener click) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(14);
        btn.setTextColor(Color.WHITE);
        btn.setBackground(round(accent, 16));
        btn.setMinHeight(dp(44));
        btn.setOnClickListener(click);
        btn.setPadding(dp(14), dp(10), dp(14), dp(10));
        pressFeedback(btn);
        return btn;
    }

    private void pressFeedback(View v) {
        v.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
            } else if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    // ---------------- 状态检测 ----------------

    private void openNotificationSettings() {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        try {
            startActivity(i);
        } catch (Throwable t) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    private void askBattery() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private boolean listenerOn() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(this, Bridge.class).flattenToString());
    }

    private boolean a11yOn() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
        return flat != null && flat.contains(new ComponentName(this, A11y.class).flattenToString());
    }

    private boolean batteryOk() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean notificationsOn() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return nm != null && nm.areNotificationsEnabled();
    }

    // ---------------- 小工具 ----------------

    private View dot(int size, int color) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return v;
    }

    private TextView badgeView(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(11);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(accent2);
        t.setBackground(g);
        int w = dp(s != null && s.length() > 1 ? 30 : 22);
        t.setLayoutParams(new LinearLayout.LayoutParams(w, dp(22)));
        return t;
    }

    private View avatarFor(boolean person, String fallback, int px) {
        if (person) return squareAvatar(R.drawable.sample_avatar, px);
        if ("微".equals(fallback)) return circleAvatar(R.drawable.ic_wechat, px);
        return fallbackAvatar(fallback, px);
    }

    /** 应用图标：圆形裁切。 */
    private ImageView circleAvatar(int res, int px) {
        Bitmap src = BitmapFactory.decodeResource(getResources(), res);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(roundSquare(src, 1 << 20));
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return iv;
    }

    private TextView fallbackAvatar(String s, int px) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * 0.36f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF5B8CFF, 0xFF7BB6FF});
        g.setCornerRadius(px / 2f);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return t;
    }

    private ImageView squareAvatar(int res, int px) {
        Bitmap src = BitmapFactory.decodeResource(getResources(), res);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(roundSquare(src, 1 << 20));
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return iv;
    }

    private Bitmap roundSquare(Bitmap src, int radius) {
        if (src == null) src = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        int w = src.getWidth(), h = src.getHeight(), side = Math.min(w, h);
        int x = (w - side) / 2, y = (h - side) / 2;
        Bitmap square = Bitmap.createBitmap(src, x, y, side, side);
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(square, BitmapShader.TileMode.CLAMP, BitmapShader.TileMode.CLAMP));
        float r = radius >= side ? side / 2f : radius;
        canvas.drawRoundRect(new android.graphics.RectF(0, 0, side, side), r, r, paint);
        return out;
    }

    private Bitmap circleBitmap(Bitmap src) {
        if (src == null) src = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        int w = src.getWidth(), h = src.getHeight(), side = Math.min(w, h);
        int x = (w - side) / 2, y = (h - side) / 2;
        Bitmap square = Bitmap.createBitmap(src, x, y, side, side);
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(square, BitmapShader.TileMode.CLAMP, BitmapShader.TileMode.CLAMP));
        canvas.drawCircle(side / 2f, side / 2f, side / 2f, paint);
        return out;
    }

    private ImageView iconView(int res, int sizeDp) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        v.setLayoutParams(lp);
        return v;
    }

    private TextView line(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(dp(2), 1f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout.LayoutParams gap(int v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(v);
        return lp;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius >= 999 ? dp(64) : dp(radius));
        return g;
    }

    private int tint(int color, int alpha) {
        return ((alpha & 0xff) << 24) | (color & 0xffffff);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 设计稿（1440 宽）像素 → 屏幕 dp。 */
    private int dpx(float designPx) {
        return dp((int) Math.round(designPx * u));
    }

    /** 设计稿字号 → sp。 */
    private float dsp(float designPx) {
        return designPx * u;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 状态栏小图标：全部 Canvas 绘制，避免依赖表情字体。 */
    private static final class StatusIcon extends View {
        static final int BUBBLES = 0, RING = 1, BARS = 2, DIAMOND = 3, SPEED = 4;

        private final int kind;
        private final int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;

        StatusIcon(Context c, int kind, int color) {
            super(c);
            this.kind = kind;
            this.color = color;
            this.d = c.getResources().getDisplayMetrics().density;
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
            if (kind == BUBBLES) {
                canvas.drawCircle(w * 0.32f, h * 0.62f, h * 0.36f, paint);
                canvas.drawCircle(w * 0.72f, h * 0.38f, h * 0.26f, paint);
            } else if (kind == RING) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.min(w, h) * 0.13f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                float r = Math.min(w, h) / 2f * 0.87f;
                canvas.drawArc(new android.graphics.RectF(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r),
                        -75f, 305f, false, paint);
            } else if (kind == BARS) {
                float bw = w / 9f;
                float step = w / 3.5f;
                float[] hs = {0.42f, 0.62f, 0.82f, 1f};
                for (int i = 0; i < 4; i++) {
                    float left = i * step;
                    canvas.drawRoundRect(new android.graphics.RectF(left, h - h * hs[i], left + bw, h),
                            bw / 2f, bw / 2f, paint);
                }
            } else if (kind == DIAMOND) {
                canvas.save();
                canvas.translate(w / 2f, h / 2f);
                canvas.rotate(45f);
                float s = Math.min(w, h) * 0.5f;
                canvas.drawRect(-s, -s, s, s, paint);
                canvas.restore();
            } else if (kind == SPEED) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.17f);
                for (int i = 0; i < 3; i++) {
                    float x = i * (w / 4.2f);
                    canvas.drawLine(x, h, x + w / 5.5f, 0, paint);
                }
            }
        }
    }
}
