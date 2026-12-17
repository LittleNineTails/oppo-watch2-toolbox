package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 震动强度二级页（v6.36）：拨轮 / 大刻度 / 小刻度 共用。
 *  布局：顶部震动数值 → 数值下方滚轮调整 → 中间手感测试（拖一拖就能感受）→ 底部确认。
 *  调整和应用都是实时的（每次跨格都会按当前强度震动；免打扰下不震）。
 */
public class VibActivity extends Activity {

    static final String EXTRA_TYPE = "type";

    private int type = Vib.TYPE_BIG;
    private TextView valueView;
    private RulerView adjustRuler;
    private RulerView demoRuler;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        type = getIntent().getIntExtra(EXTRA_TYPE, Vib.TYPE_BIG);
        setContentView(R.layout.activity_vib);
        final LinearLayout box = (LinearLayout) findViewById(R.id.vib_box);

        LinearLayout bar = Ui.titleBar(this, box, getString(titleOf(type)), getString(infoOf(type)));
        // v6.44：恢复默认放到标题栏（和 ⓘ 同款胶囊）
        Ui.titleAction(bar, "sync", 0x33FFFFFF, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Vib.setStrength(VibActivity.this, type, Vib.DEFAULTS[type]);
                if (adjustRuler != null) {
                    adjustRuler.setValue(Vib.DEFAULTS[type]);
                }
                renderValue();
                Vib.tick(VibActivity.this, type);
            }
        });
        // v6.45：强度数值和「调整强度」同一行（不再单独占一张卡）
        LinearLayout adjustCard = Ui.card(box);
        LinearLayout cap = new LinearLayout(this);
        cap.setOrientation(LinearLayout.HORIZONTAL);
        // v6.46：和手动亮度卡完全同款 —— 标题行（标题 + 数值）+ 通栏滚轮
        TextView capText = new TextView(this);
        capText.setText(getString(R.string.vib_adjust_cap));
        capText.setTextSize(12.5f);
        capText.setTypeface(null, android.graphics.Typeface.BOLD);
        capText.setTextColor(Theme.text(this));
        capText.setIncludeFontPadding(false);
        cap.addView(capText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        valueView = new TextView(this);
        valueView.setTextSize(12.5f);
        valueView.setTypeface(null, android.graphics.Typeface.BOLD);
        valueView.setTextColor(Theme.text(this));
        valueView.setGravity(Gravity.RIGHT);
        valueView.setIncludeFontPadding(false);
        cap.addView(valueView);
        adjustCard.addView(cap);

        adjustRuler = new RulerView(this);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 40));
        alp.topMargin = Ui.dp(this, 2);
        adjustRuler.setLayoutParams(alp);
        adjustRuler.setRange(Vib.MIN, Vib.MAX, 5);
        adjustRuler.setLabelEvery(2);
        adjustRuler.setMagnet(0.4f);
        applyStyle(adjustRuler, Vib.TYPE_WHEEL);   // v6.40：调整强度统一用滚轮
        adjustRuler.setVibType(type);
        adjustRuler.setValue(Vib.strength(this, type));
        adjustRuler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int value, boolean done) {
                Vib.setStrength(VibActivity.this, type, value);   // 实时保存（打点强度立即变）
                renderValue();
            }
        });
        adjustCard.addView(adjustRuler);

        // 3) 中间：手感测试（拖一拖，按当前强度打点，不改数值）
        LinearLayout demoCard = Ui.card(box);
        TextView demoTitle = new TextView(this);
        demoTitle.setText(getString(R.string.vib_demo_line));
        demoTitle.setTextSize(11.5f);
        demoTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        demoTitle.setTextColor(Theme.text(this));
        demoTitle.setIncludeFontPadding(false);
        demoCard.addView(demoTitle);

        RulerView demo = new RulerView(this);
        demoRuler = demo;
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 40));
        dlp.topMargin = Ui.dp(this, 2);
        demo.setLayoutParams(dlp);
        demo.setRange(0, 100, 5);
        demo.setLabelEvery(2);
        demo.setMagnet(0.4f);
        applyStyle(demo, type);
        demo.setValue(50);
        demoCard.addView(demo);

        renderValue();
    }

    /** v6.39：按类型用对应样式 —— 滚轮=均匀细齿滚轮；大刻度=标准刻度（带蓝线/数字）；小刻度=细刻度。 */
    private void applyStyle(RulerView r, int type) {
        r.setPlain(type == Vib.TYPE_WHEEL);
        r.setFineMode(type == Vib.TYPE_SMALL);
        r.setLabelsVisible(type == Vib.TYPE_BIG);
        r.setSubTicks(type == Vib.TYPE_SMALL ? 1 : 0);
        // v6.47：统一 8.5dp —— 19 格刚好铺满可用宽度（大/小标尺之前 12dp 太散，做回来）
        r.setStepSpacing(8.5f);
        r.setVibType(type);
    }

    private void renderValue() {
        if (valueView != null) {
            valueView.setText(getString(R.string.vib_value_short, Vib.strength(this, type)));
        }
    }

    private static int titleOf(int type) {
        return type == Vib.TYPE_WHEEL ? R.string.vib_wheel_title
                : (type == Vib.TYPE_BIG ? R.string.vib_big_title : R.string.vib_small_title);
    }

    private static int infoOf(int type) {
        return type == Vib.TYPE_WHEEL ? R.string.vib_wheel_info
                : (type == Vib.TYPE_BIG ? R.string.vib_big_info : R.string.vib_small_info);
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
}
