package com.spark.liveisland;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Switch;

/** UI-only surfaces. Cache edge shaders at layout time, not while scrolling. */
final class Glass extends GradientDrawable {
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edge = new RectF();
    private final Paint bevel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF inner = new RectF();
    private final float radius;
    private final boolean dark;

    private Glass(Context c, boolean dark, int radiusDp, int... colors) {
        super(Orientation.TL_BR, colors);
        this.dark = dark;
        float density = c.getResources().getDisplayMetrics().density;
        radius = radiusDp * density;
        setCornerRadius(radius);
        bevel.setStyle(Paint.Style.STROKE);
        bevel.setStrokeWidth(density * (radiusDp == 26 ? 3.5f : 1.7f));
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1f, density * (radiusDp == 26 ? 1.15f : .85f)));
    }

    @Override protected void onBoundsChange(Rect b) {
        super.onBoundsChange(b);
        if (b.isEmpty()) return;
        float inset = rim.getStrokeWidth() / 2f;
        edge.set(b);
        edge.inset(inset, inset);
        // A narrow, cool reflection inside the rim gives the lens a rounded edge.
        inner.set(edge);
        float offset = inset + bevel.getStrokeWidth() / 2f;
        inner.inset(offset, offset);
        bevel.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                dark ? new int[]{0x30EEFFFF, 0x059DDDFF, 0x026778FF, 0x209CBFFF}
                     : new int[]{0x70FFFFFF, 0x0EE6FCFF, 0x0A6D8CF5, 0x44E9FFFF},
                new float[]{0f, .2f, .72f, 1f}, Shader.TileMode.CLAMP));
        rim.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                dark ? new int[]{0xA9EDFFFF, 0x385DCFFF, 0x16FFFFFF, 0x728FAFFF, 0xA1FFFFFF}
                     : new int[]{0xFFFFFFFF, 0xA9FFFFFF, 0x38E9F6FF, 0x89F0F4FF, 0xFFFFFFFF},
                new float[]{0f, .20f, .48f, .78f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas canvas) {
        super.draw(canvas);
        if (getBounds().isEmpty()) return;
        float r = radius - rim.getStrokeWidth() / 2f;
        float innerRadius = radius - rim.getStrokeWidth() - bevel.getStrokeWidth() / 2f;
        if (!inner.isEmpty()) canvas.drawRoundRect(inner, innerRadius, innerRadius, bevel);
        canvas.drawRoundRect(edge, r, r, rim);
    }

    static Glass panel(Context c, boolean dark) {
        return dark ? new Glass(c, true, 26, 0xBE30476B, 0xA412213D, 0xAD232C51)
                    : new Glass(c, false, 26, 0xDBFFFFFF, 0x9BF6FAFF, 0xB6F3F7FF);
    }

    // Dialogs float over other text, so their backing needs to be nearly opaque.
    static Glass dialog(Context c, boolean dark) {
        return dark ? new Glass(c, true, 26, 0xFC1F304E, 0xFA141D36)
                    : new Glass(c, false, 26, 0xFCFCFFFF, 0xFAE6EEFF);
    }

    static Glass lens(Context c, boolean dark, int radius) {
        return dark ? new Glass(c, true, radius, 0x454F79AD, 0x1C9DBBFF)
                    : new Glass(c, false, radius, 0xC7FFFFFF, 0x56F3FAFF);
    }

    static Glass track(Context c, boolean dark) {
        return dark ? new Glass(c, true, 40, 0x7D030D22, 0x44223C62)
                    : new Glass(c, false, 40, 0x29426AAB, 0x1C819BDE);
    }

    static Glass active(Context c) {
        return new Glass(c, true, 40, 0xFF1877E2, 0xFF255AEA, 0xFF6350E4);
    }

    static Glass preview(Context c, boolean dark) {
        return dark ? new Glass(c, true, 22, 0xAC247C99, 0xA238539C, 0xB057408B)
                    : new Glass(c, false, 22, 0xCE99EFF1, 0xB595CAFF, 0xCEC3ADFF);
    }

    static void styleSwitch(Switch sw, boolean dark) {
        Context c = sw.getContext();
        float d = c.getResources().getDisplayMetrics().density;
        int size = Math.round(26 * d);
        GradientDrawable thumb = new GradientDrawable(Orientation.TOP_BOTTOM,
                new int[]{Color.WHITE, 0xFFE7F0FF});
        thumb.setShape(OVAL);
        thumb.setSize(size, size);
        thumb.setStroke(Math.max(1, Math.round(d)), Color.WHITE);
        StateListDrawable rail = new StateListDrawable();
        rail.addState(new int[]{android.R.attr.state_checked}, active(c));
        rail.addState(new int[]{}, dark ? new Glass(c, true, 24, 0xFF40506F, 0xFF596783)
                                        : new Glass(c, false, 24, 0xFF97ABCA, 0xFFB6C9DE));
        sw.setShowText(false);
        sw.setSplitTrack(false);
        sw.setThumbTintList(null);
        sw.setTrackTintList(null);
        sw.setTrackDrawable(rail);
        sw.setThumbDrawable(new InsetDrawable(thumb, Math.round(3 * d)));
        sw.setSwitchMinWidth(Math.round(48 * d));
        sw.setMinimumHeight(Math.round(44 * d));
    }
}
