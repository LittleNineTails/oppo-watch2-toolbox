package com.watch.nativesettings;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

/**
 * 字体图标视图（v5.5）：彩色圆角方块 + 居中的白色 Material 图标。
 * XML：<com.watch.nativesettings.IconView iconName="settings" iconBg="#3D7EFF" ... />
 * 代码：new IconView(ctx).set("settings", 0xFF3D7EFF)
 */
public class IconView extends TextView {

    private String iconName;
    private int iconBg;
    /** v6.12：只画图标、不画背景（标题栏返回键用） */
    private boolean flat;
    private float glyphScale = 0.56f;

    public IconView(Context context) {
        super(context);
        init(null);
    }

    public IconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(attrs);
    }

    private void init(AttributeSet attrs) {
        if (attrs != null) {
            TypedArray ta = getContext().obtainStyledAttributes(attrs, R.styleable.IconView);
            iconName = ta.getString(R.styleable.IconView_iconName);
            iconBg = ta.getColor(R.styleable.IconView_iconBg, 0);
            ta.recycle();
        }
        setTypeface(Icons.typeface(getContext()));
        setGravity(Gravity.CENTER);
        setIncludeFontPadding(false);
        setTextColor(Color.WHITE);
        setText(Icons.glyph(iconName));
    }

    /** 代码里设置图标名与底色。 */
    public void set(String name, int bg) {
        iconName = name;
        iconBg = bg;
        setText(Icons.glyph(name));
        updateBackground();
    }

    /** v6.12：只要一个图标，不带任何背景（返回键这种）。 */
    public void setFlat(String name, int color) {
        iconName = name;
        iconBg = 0;
        flat = true;
        setTextColor(color);
        setText(Icons.glyph(name));
        setBackground(null);
        setAlpha(1f);
    }

    /** 图标相对方块的比例（默认 0.56）。 */
    public void setGlyphScale(float s) {
        glyphScale = s;
        requestLayout();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // 图标大小跟着方块走（约 56%），保证任何尺寸下比例一致
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(w, h) * glyphScale);
        updateBackground();
    }

    private void updateBackground() {
        if (iconBg == 0) {
            setBackground(null);
            setAlpha(flat ? 1f : 0.45f);
            return;
        }
        int w = getWidth();
        int h = getHeight();
        float radius = Math.min(w, h) * 0.28f;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(radius <= 0 ? 18f : radius);
        d.setColor(iconBg);
        setBackground(d);
    }
}
