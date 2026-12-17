package com.watch.nativesettings;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;

/**
 * v6.18：全局主题 —— 背景 / 卡片 / 边框 三个颜色自由搭配（另附几套预设，含「纯黑」贴合表盘）。
 *  · 颜色存在 SharedPreferences("nsx")，改完 sGen +1，各页面回前台时自动重建（见 NsxApp）；
 *  · 卡片背景统一走 {@link #cardBg}，所以整个 App 的卡片、开关、状态卡、日志卡一起生效。
 */
final class Theme {

    static final String P_BG = "theme_bg";
    static final String P_CARD = "theme_card";
    static final String P_BORDER = "theme_border";

    /** v6.18：默认就是「纯黑」——OLED 省电、也和手表表盘最贴合 */
    static final int DEF_BG = 0xFF000000;
    static final int DEF_CARD = 0xFF0B0E12;
    static final int DEF_BORDER = 0xFF20262E;

    /** 预设：[名字, 背景, 卡片, 边框] */
    static final Object[][] PRESETS = {
            {"纯黑（默认）", DEF_BG, DEF_CARD, DEF_BORDER},
            {"深蓝灰（原）", 0xFF12161C, 0xFF1C222B, 0xFF2A323D},
            {"白色（日间）", 0xFFF2F4F7, 0xFFFFFFFF, 0xFFD3D8E0},
            {"藏青", 0xFF0B1524, 0xFF152238, 0xFF24365A},
            {"暗紫", 0xFF15101F, 0xFF221A33, 0xFF3A2C55},
            {"深绿", 0xFF0A1613, 0xFF12241E, 0xFF1F3D33},
            {"暖棕", 0xFF1A1512, 0xFF261E19, 0xFF3D2F26},
    };

    /** 调色板（自定义时用） */
    static final int[] PALETTE = {
            0xFF000000, 0xFF0B0E12, 0xFF12161C, 0xFF1C222B,
            0xFF0B1524, 0xFF152238, 0xFF24365A, 0xFF2A323D,
            0xFF15101F, 0xFF221A33, 0xFF3A2C55, 0xFF101820,
            0xFF0A1613, 0xFF12241E, 0xFF1F3D33, 0xFF1A1512,
            0xFF261E19, 0xFF3D2F26, 0xFFF2F4F7, 0xFFFFFFFF,
            0xFFE8ECF2, 0xFFD3D8E0, 0xFF9AA4B2, 0xFF5B6B7C,
    };

    /** 正文颜色：亮色背景自动用深色字，暗色背景用浅色字（不用用户操心）。 */
    static int text(Context c) {
        return isLight(c) ? 0xFF16202B : 0xFFE9EEF5;
    }

    /** 次要文字（说明、状态小字）。 */
    static int textDim(Context c) {
        return isLight(c) ? 0xB316202B : 0xB3E9EEF5;
    }

    static boolean isLight(Context c) {
        return luminance(bg(c)) > 0.55f;
    }

    private static float luminance(int color) {
        float r = ((color >> 16) & 0xFF) / 255f;
        float g = ((color >> 8) & 0xFF) / 255f;
        float b = (color & 0xFF) / 255f;
        return 0.299f * r + 0.587f * g + 0.114f * b;
    }

    /**
     * 悬浮顶栏那层渐变遮罩（跟着背景色走，亮色主题也不会变黑条）。
     * v6.19.4.1：实色段压到顶部 34%，渐变区拉长到剩余 66%（止于顶栏底边，不出顶栏）。
     * 自绘实现：GradientDrawable.setColors(int[],float[]) 在 API 27 是隐藏方法
     * （编译 SDK 33 能过、真机 NoSuchMethodError），所以这里用公开的 LinearGradient 自绘，
     * 位置精确可控，且高度变化时自动重建 shader。
     */
    static android.graphics.drawable.Drawable scrim(Context c) {
        final int bgc = bg(c);
        final int transparent = bgc & 0x00FFFFFF;
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint paint = new android.graphics.Paint();
            private android.graphics.LinearGradient shader;
            private int shaderTop = Integer.MIN_VALUE;
            private int shaderBottom = Integer.MIN_VALUE;

            @Override
            public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                if (b.height() <= 0) {
                    return;
                }
                if (shader == null || shaderTop != b.top || shaderBottom != b.bottom) {
                    shader = new android.graphics.LinearGradient(0, b.top, 0, b.bottom,
                            new int[]{bgc, bgc, transparent},
                            new float[]{0f, 0.34f, 1f},
                            android.graphics.Shader.TileMode.CLAMP);
                    shaderTop = b.top;
                    shaderBottom = b.bottom;
                }
                paint.setShader(shader);
                canvas.drawRect(b.left, b.top, b.right, b.bottom, paint);
            }

            @Override
            public void setAlpha(int alpha) {
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter cf) {
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** 主题版本号：每次改主题 +1，页面回前台时用它判断要不要重建。 */
    static int sGen = 1;

    private Theme() {
    }

    static int bg(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(P_BG, DEF_BG);
    }

    static int card(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(P_CARD, DEF_CARD);
    }

    static int border(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(P_BORDER, DEF_BORDER);
    }

    static void set(Context c, int bg, int card, int border) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_BG, bg)
                .putInt(P_CARD, card)
                .putInt(P_BORDER, border)
                .apply();
        sGen++;
    }

    static void reset(Context c) {
        set(c, DEF_BG, DEF_CARD, DEF_BORDER);
    }

    /** 当前主题对应哪个预设名（没有就返回 null）。 */
    static String presetName(Context c) {
        int b = bg(c), k = card(c), o = border(c);
        for (Object[] p : PRESETS) {
            if ((Integer) p[1] == b && (Integer) p[2] == k && (Integer) p[3] == o) {
                return (String) p[0];
            }
        }
        return null;
    }

    /** 页面背景（窗口底色）。 */
    static void apply(Activity a) {
        try {
            a.getWindow().getDecorView().setBackgroundColor(bg(a));
        } catch (Throwable ignored) {
        }
    }

    /** 卡片背景：常态 + 按下态（按下时略亮），带 1px 边框。 */
    static android.graphics.drawable.Drawable cardBg(Context c) {
        return shapeBg(c, 12);
    }

    /** 首页那种大圆角方块（tile）。 */
    static android.graphics.drawable.Drawable tileBg(Context c) {
        return shapeBg(c, 16);
    }

    private static android.graphics.drawable.Drawable shapeBg(Context c, float radiusDp) {
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_pressed},
                cardShape(c, lighten(card(c)), border(c), radiusDp));
        sl.addState(new int[]{}, cardShape(c, card(c), border(c), radiusDp));
        return sl;
    }

    /** 圆形/胶囊背景（页码圆点、色块等）。 */
    static GradientDrawable roundRect(Context c, int color, int borderColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        if (borderColor != 0) {
            d.setStroke(Math.max(1, dp(c, 0.8f)), borderColor);
        }
        return d;
    }

    private static GradientDrawable cardShape(Context c, int color, int borderColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        d.setStroke(Math.max(1, dp(c, 0.8f)), borderColor);
        return d;
    }

    private static int lighten(int color) {
        int r = Math.min(255, (int) (((color >> 16) & 0xFF) * 1.12f + 10));
        int g = Math.min(255, (int) (((color >> 8) & 0xFF) * 1.12f + 10));
        int b = Math.min(255, (int) ((color & 0xFF) * 1.12f + 10));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
