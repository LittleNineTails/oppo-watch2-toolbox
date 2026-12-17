package com.watch.nativesettings;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * v6.22：通用「数值 + 刻度尺」调节面板（阳光屏阈值 / 曲线偏移点共用）。
 *  · 上面显示当前数值，下面横向刻度尺（滑动实时预览，抬手生效）；
 *  · showLux = 双行（上排 100/格，下排无极精调 10/格，联动）；
 *  · show = 单行（自定义范围，例如偏移量 -50..+50）。
 */
final class RulerPicker {

    interface OnPick {
        void onPicked(int value, boolean done);
    }

    private RulerPicker() {
    }

    /** 单行刻度尺。 */
    static void show(final Activity a, String title, int min, int max, int step,
                     float spacingDp, int value, int labelEvery, final OnPick cb) {
        final Dialog dialog = baseDialog(a);
        LinearLayout card = baseCard(a, dialog, title);

        final TextView valueView = (TextView) card.getChildAt(1);
        final RulerView ruler = new RulerView(a);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 76));
        rlp.topMargin = Ui.dp(a, 8);
        ruler.setLayoutParams(rlp);
        ruler.setRange(min, max, step);
        ruler.setStepSpacing(spacingDp);
        ruler.setLabelEvery(labelEvery);
        ruler.setValue(value);
        valueView.setText(String.valueOf(ruler.getValue()));
        ruler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int val, boolean done) {
                valueView.setText(String.valueOf(val));
                if (cb != null) {
                    cb.onPicked(val, done);
                }
            }
        });
        card.addView(ruler);
        finish(a, dialog, card);
    }

    /** 双行刻度尺（lux 值：上排 100 一格，下排无极 10 一格，互相随动）。 */
    static void showLux(final Activity a, int value, int min, int max, final OnPick cb) {
        showDual(a, a.getString(R.string.picker_lux_title), min, max, 100, 10, value, false, null, cb);
    }

    /**
     * v6.19.35：阶梯边界专用 lux 双行尺 —— 按区间宽度自动选步进与刻度间距。
     * （旧版固定 100/10 步进：窄区间里只有一两个刻度，行程极短拖不动。）
     */
    static void showLuxEdge(final Activity a, int value, int min, int max, final OnPick cb) {
        final Dialog dialog = baseDialog(a);
        LinearLayout card = baseCard(a, dialog, a.getString(R.string.picker_lux_title));
        final TextView valueView = (TextView) card.getChildAt(1);

        int len = Math.max(1, max - min);
        final int coarseStep = niceStep(Math.max(1, len / 10));
        final int fineStep = Math.max(1, coarseStep / 10);
        float coarseSpacing = Math.max(14f, Math.min(56f,
                260f / Math.max(1f, len / (float) coarseStep)));

        final int[] hold = new int[]{Math.max(min, Math.min(max, value))};

        final RulerView coarse = new RulerView(a);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 74));
        clp.topMargin = Ui.dp(a, 8);
        coarse.setLayoutParams(clp);
        coarse.setRange((min / coarseStep) * coarseStep,
                ((max + coarseStep - 1) / coarseStep) * coarseStep, coarseStep);
        coarse.setStepSpacing(coarseSpacing);
        coarse.setMagnet(0.4f);
        coarse.setVibType(Vib.TYPE_BIG);
        coarse.setValue(hold[0] / coarseStep * coarseStep);

        final RulerView fine = new RulerView(a);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 44));
        flp.topMargin = Ui.dp(a, 2);
        fine.setLayoutParams(flp);
        // v6.19.36：细调尺网格按步进对齐（否则值会带 +1 零头：3501 而不是 3500）
        int fMin = (min / fineStep) * fineStep;
        int fMax = ((max + fineStep - 1) / fineStep) * fineStep;
        fine.setRange(fMin, Math.max(fMin + fineStep, fMax), fineStep);
        fine.setStepSpacing(12);
        fine.setLabelsVisible(false);
        fine.setFineMode(true);
        fine.setMagnet(0f);
        fine.setVibType(Vib.TYPE_SMALL);
        fine.setValue(hold[0]);

        RulerView.OnValueChanged listener = new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int val, boolean done) {
                // v6.19.36：不再携带余数偏移 —— 大尺拖出来的就是整步长的数值
                if (v == coarse) {
                    hold[0] = Math.max(min, Math.min(max, val));
                } else {
                    hold[0] = Math.max(min, Math.min(max, val));
                }
                valueView.setText(hold[0] + " lux");
                if (v == coarse) {
                    fine.setValueAnimated(hold[0]);
                } else {
                    coarse.setValueAnimated(hold[0] / coarseStep * coarseStep);
                }
                if (cb != null) {
                    cb.onPicked(hold[0], done);
                }
            }
        };
        coarse.setOnValueChanged(listener);
        fine.setOnValueChanged(listener);
        valueView.setText(hold[0] + " lux");
        card.addView(coarse);
        card.addView(fine);
        finish(a, dialog, card);
    }

    /** 1 / 2 / 5 ×10^n 的「好看步进」。 */
    private static int niceStep(int v) {
        int p = 1;
        while (p * 10 <= v) {
            p *= 10;
        }
        if (v <= p) {
            return p;
        }
        if (v <= p * 2) {
            return p * 2;
        }
        if (v <= p * 5) {
            return p * 5;
        }
        return p * 10;
    }

    /** 单行毫秒刻度尺（v6.19.9：采样时间用，顶部数值显示「xxx 毫秒」）。 */
    static void showMs(final Activity a, String title, int minMs, int maxMs, int stepMs, int valueMs,
                       final OnPick cb) {
        final Dialog dialog = baseDialog(a);
        LinearLayout card = baseCard(a, dialog, title);

        final TextView valueView = (TextView) card.getChildAt(1);
        final RulerView ruler = new RulerView(a);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 76));
        rlp.topMargin = Ui.dp(a, 8);
        ruler.setLayoutParams(rlp);
        ruler.setRange(minMs, maxMs, stepMs);
        ruler.setStepSpacing(22f);
        ruler.setLabelEvery(2);
        ruler.setValue(valueMs);
        valueView.setText(valueMs + " 毫秒");
        ruler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int val, boolean done) {
                valueView.setText(val + " 毫秒");
                if (cb != null) {
                    cb.onPicked(val, done);
                }
            }
        });
        card.addView(ruler);
        finish(a, dialog, card);
    }

    /** 双行刻度尺（时间：上排 1 秒一格，下排 0.1 秒一格，联动）。 */
    static void showTime(final Activity a, String title, int minMs, int maxMs, int valueMs,
                         final OnPick cb) {
        showDual(a, title, minMs, maxMs, 1000, 100, valueMs, true, null, cb);
    }

    /**
     * 双行刻度尺（通用）：上排 = 大刻度（coarseStep），下排 = 无极精调（fineStep），两者联动；
     * asSeconds=true 时顶部数值显示成「x.x 秒」。
     */
    static void showDual(final Activity a, String title, int min, int max,
                         int coarseStep, int fineStep, int value, final boolean asSeconds,
                         final String unit,
                         final OnPick cb) {
        final Dialog dialog = baseDialog(a);
        LinearLayout card = baseCard(a, dialog, title);

        final int[] hold = new int[]{Math.max(min, Math.min(max, value / fineStep * fineStep))};
        final TextView valueView = (TextView) card.getChildAt(1);

        final RulerView coarse = new RulerView(a);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 74));
        clp.topMargin = Ui.dp(a, 8);
        coarse.setLayoutParams(clp);
        // v6.23.1：刻度范围按步长对齐（否则 200 起的秒尺会落在 0.2/1.2 秒上，数值和刻度对不上）
        int cMin = (min / coarseStep) * coarseStep;
        int cMax = ((max + coarseStep - 1) / coarseStep) * coarseStep;
        coarse.setRange(cMin, cMax, coarseStep);
        coarse.setStepSpacing(asSeconds ? 24 : 12);
        coarse.setLabelSize(10);
        coarse.setMagnet(0.4f);
        coarse.setVibType(Vib.TYPE_BIG);   // v6.35：粗尺 = 大刻度震动
        if (asSeconds) {
            coarse.setLabelEvery(1);
            coarse.setLabelDivisor(1000);   // 标签直接显示秒数
            coarse.setSubTicks(1);          // v6.24：1 秒之间插一根 0.5 秒中刻度
        }
        coarse.setValue(hold[0] / coarseStep * coarseStep);

        final RulerView fine = new RulerView(a);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 44));
        flp.topMargin = Ui.dp(a, 2);
        fine.setLayoutParams(flp);
        int fMin = (min / fineStep) * fineStep;
        int fMax = ((max + fineStep - 1) / fineStep) * fineStep;
        fine.setRange(fMin, fMax, fineStep);
        fine.setStepSpacing(12);
        fine.setLabelsVisible(false);
        fine.setFineMode(true);
        fine.setMagnet(0f);
        fine.setVibType(Vib.TYPE_SMALL);   // v6.35：精调尺 = 小刻度震动
        fine.setValue(hold[0]);

        RulerView.OnValueChanged listener = new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int val, boolean done) {
                if (v == coarse) {
                    int total = val + (hold[0] % coarseStep);
                    hold[0] = Math.max(min, Math.min(max, total));
                } else {
                    hold[0] = Math.max(min, Math.min(max, val));
                }
                valueView.setText(display(a, hold[0], asSeconds, unit));
                if (v == coarse) {
                    fine.setValueAnimated(hold[0]);
                } else {
                    coarse.setValueAnimated(hold[0] / coarseStep * coarseStep);
                }
                if (cb != null) {
                    cb.onPicked(hold[0], done);
                }
            }
        };
        coarse.setOnValueChanged(listener);
        fine.setOnValueChanged(listener);
        valueView.setText(display(a, hold[0], asSeconds, unit));
        card.addView(coarse);
        card.addView(fine);
        finish(a, dialog, card);
    }

    private static String display(Activity a, int value, boolean asSeconds, String unit) {
        if (asSeconds) {
            return String.format(java.util.Locale.ROOT, "%.1f 秒", value / 1000f);
        }
        if (unit != null && unit.length() > 0) {
            return value + unit;           // v6.19.33：自定义单位（如「%」）
        }
        return a.getString(R.string.ab_sun_th_val_fmt, value);
    }

    private static Dialog baseDialog(Activity a) {
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        return dialog;
    }

    private static LinearLayout baseCard(Activity a, final Dialog dialog, String title) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        float d = a.getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(Theme.card(a));
        bg.setCornerRadius(18 * d);
        bg.setStroke((int) d, Theme.border(a));
        card.setBackground(bg);
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 10), Ui.dp(card, 12), Ui.dp(card, 10));

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(10.5f);
        t.setAlpha(0.8f);
        t.setTextColor(Theme.text(a));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        card.addView(t);

        TextView value = new TextView(a);
        value.setTextSize(21f);
        value.setTypeface(null, android.graphics.Typeface.BOLD);
        value.setGravity(Gravity.CENTER);
        value.setTextColor(Theme.text(a));
        value.setIncludeFontPadding(false);
        value.setPadding(0, Ui.dp(value, 4), 0, 0);
        card.addView(value);
        return card;
    }

    private static void finish(final Activity a, final Dialog dialog, LinearLayout card) {
        TextView doneBtn = new TextView(a);
        doneBtn.setText(a.getString(R.string.ab_sun_done));
        doneBtn.setTextSize(12f);
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setTextColor(0xFFFFFFFF);
        doneBtn.setPadding(0, Ui.dp(doneBtn, 7), 0, Ui.dp(doneBtn, 7));
        android.graphics.drawable.GradientDrawable dbg =
                new android.graphics.drawable.GradientDrawable();
        dbg.setColor(Ui.BLUE);
        dbg.setCornerRadius(14 * a.getResources().getDisplayMetrics().density);
        doneBtn.setBackground(dbg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(doneBtn, 8);
        doneBtn.setLayoutParams(dlp);
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        card.addView(doneBtn);

        dialog.setContentView(card);
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }
}
