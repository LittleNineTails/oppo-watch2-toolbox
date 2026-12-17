package com.watch.nativesettings;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * v6.18：主题设置页。
 *  · 预设：纯黑（默认，贴表盘、OLED 省电）/ 白色（日间）/ 深蓝灰（原配色）/ 藏青 / 暗紫 / 深绿 / 暖棕；
 *  · 自定义：背景色 / 卡片色 / 边框色 三个颜色各自挑（调色板）；
 *  · 文字颜色自动跟着背景深浅走，不用手动调；
 *  · 改完立即生效（各页面回前台重建），本页也会自己重建一次。
 */
public class ThemeActivity extends Activity {

    private LinearLayout box;

    /** 0=背景 1=卡片 2=边框 */
    private int pickingRole;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_theme);
        box = (LinearLayout) findViewById(R.id.theme_box);
        build();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }

    private void build() {
        box.removeAllViews();
        Ui.titleBar(this, box, getString(R.string.theme_title), getString(R.string.help_theme));

        // 预览卡：三个色块 + 一行示例文字
        LinearLayout preview = Ui.card(box);
        TextView cap = new TextView(this);
        cap.setText(getString(R.string.theme_preview));
        cap.setTextColor(Theme.textDim(this));
        cap.setTextSize(10f);
        preview.addView(cap);
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        swatches.setPadding(0, Ui.dp(swatches, 6), 0, 0);
        swatches.addView(swatch(getString(R.string.theme_color_bg), Theme.bg(this)));
        swatches.addView(swatch(getString(R.string.theme_color_card), Theme.card(this)));
        swatches.addView(swatch(getString(R.string.theme_color_border), Theme.border(this)));
        preview.addView(swatches);

        String cur = Theme.presetName(this);
        TextView now = new TextView(this);
        now.setText(getString(R.string.theme_now, cur == null ? getString(R.string.theme_custom) : cur));
        now.setTextColor(Theme.text(this));
        now.setTextSize(11f);
        now.setPadding(0, Ui.dp(now, 6), 0, 0);
        preview.addView(now);



        // 预设
        Ui.section(box, getString(R.string.theme_preset_section));
        for (final Object[] p : Theme.PRESETS) {
            final String name = (String) p[0];
            final int b = (Integer) p[1], k = (Integer) p[2], o = (Integer) p[3];
            boolean active = b == Theme.bg(this) && k == Theme.card(this) && o == Theme.border(this);
            View row = Ui.row(box, active ? "check" : "palette", active ? Ui.GREEN : Ui.PURPLE,
                    name, active ? getString(R.string.theme_active) : null,
                    getString(R.string.theme_click_apply), new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Theme.set(ThemeActivity.this, b, k, o);
                            recreate();
                        }
                    });
            if (active) {
                row.setBackgroundResource(R.drawable.row_bg_primary);
            }
        }

        // 自定义三色
        Ui.section(box, getString(R.string.theme_custom_section));
        colorRow(R.string.theme_color_bg, 0, Theme.bg(this));
        colorRow(R.string.theme_color_card, 1, Theme.card(this));
        colorRow(R.string.theme_color_border, 2, Theme.border(this));

        Ui.row(box, "sync", Ui.RED, getString(R.string.theme_reset), null,
                getString(R.string.theme_reset_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Theme.reset(ThemeActivity.this);
                        recreate();
                    }
                });
    }

    /** 一个颜色行：左边色块 + 名字，点了弹调色板。 */
    private void colorRow(int titleRes, final int role, int color) {
        LinearLayout row = Ui.card(box);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(dot, 26), Ui.dp(dot, 26));
        dot.setLayoutParams(dlp);
        dot.setBackground(Theme.roundRect(this, color, Theme.border(this), 7));
        row.addView(dot);
        TextView tv = new TextView(this);
        tv.setText(getString(titleRes));
        tv.setTextColor(Theme.text(this));
        tv.setTextSize(12.5f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(row, 10);
        row.addView(tv, tlp);
        TextView hex = new TextView(this);
        hex.setText(String.format("#%06X", 0xFFFFFF & color));
        hex.setTextColor(Theme.textDim(this));
        hex.setTextSize(9.5f);
        row.addView(hex);
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickColor(role);
            }
        });
    }

    private View swatch(String label, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        box.setLayoutParams(lp);
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(v, 34)));
        v.setBackground(Theme.roundRect(this, color, Theme.border(this), 8));
        box.addView(v);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Theme.textDim(this));
        tv.setTextSize(9f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, Ui.dp(tv, 4), 0, 0);
        box.addView(tv);
        return box;
    }

    /** 调色板弹窗：挑一个颜色立即应用。 */
    private void pickColor(final int role) {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.cardBg(this));
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 11), Ui.dp(card, 12), Ui.dp(card, 11));
        TextView title = new TextView(this);
        title.setText(role == 0 ? getString(R.string.theme_color_bg)
                : role == 1 ? getString(R.string.theme_color_card)
                : getString(R.string.theme_color_border));
        title.setTextColor(Theme.text(this));
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        int perRow = 5;
        LinearLayout line = null;
        for (int i = 0; i < Theme.PALETTE.length; i++) {
            if (i % perRow == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, Ui.dp(line, 6), 0, 0);
                card.addView(line);
            }
            final int color = Theme.PALETTE[i];
            View sw = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(sw, 34), 1f);
            lp.rightMargin = Ui.dp(sw, 5);
            sw.setLayoutParams(lp);
            GradientDrawable d = Theme.roundRect(this, color, 0xFF8A97A8, 8);
            sw.setBackground(d);
            sw.setClickable(true);
            sw.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int b = Theme.bg(ThemeActivity.this), k = Theme.card(ThemeActivity.this),
                            o = Theme.border(ThemeActivity.this);
                    if (role == 0) {
                        b = color;
                    } else if (role == 1) {
                        k = color;
                    } else {
                        o = color;
                    }
                    Theme.set(ThemeActivity.this, b, k, o);
                    dialog.dismiss();
                    recreate();
                }
            });
            line.addView(sw);
        }
        dialog.setContentView(card);
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

}
