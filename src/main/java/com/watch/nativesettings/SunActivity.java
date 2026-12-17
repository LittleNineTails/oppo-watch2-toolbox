package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 阳光屏（v6.20）：二级页面 —— 开关 + 自定义触发阈值（默认 8000 lux）。
 * 环境光超过阈值 → 屏幕锁定最高亮度（不受偏移曲线影响）；
 * 该阈值同时是偏移曲线 100% 的量程端点（10 lux = 0%）。
 */
public class SunActivity extends Activity {

    private TextView status;
    private TextView valueView;
    private SwitchView sunSw;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sun);
        LinearLayout box = (LinearLayout) findViewById(R.id.sun_box);

        // v6.19.32：阶梯算法下标题加前缀（阳光屏设置两套独立）
        String pageTitle = getString(R.string.ab_sun_title);
        if (AutoBrightService.algoOf(this) == 1) {
            pageTitle = getString(R.string.algo_prefix) + " · " + pageTitle;
        }
        Ui.titleBar(this, box, pageTitle, getString(R.string.help_sun));
        status = Ui.statusCard(box);

        sunSw = Ui.switchRow(box, "wb_sunny", Ui.YELLOW, getString(R.string.ab_sun_title),
                null, getString(R.string.ab_sun_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AutoBrightService.setSunEnabled(SunActivity.this, checked);
                        AutoBrightService.refresh(SunActivity.this);
                        render();
                    }
                });

        buildThresholdValue(box);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 300);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }

    /** 触发阈值：开关下面直接显示数值，点数值弹出刻度尺面板（左右滑动调整）。 */
    private void buildThresholdValue(LinearLayout box) {
        LinearLayout card = Ui.card(box);
        card.setClickable(true);
        card.setFocusable(true);

        valueView = new TextView(this);
        valueView.setTextColor(Theme.text(this));
        valueView.setTextSize(21f);
        valueView.setTypeface(null, android.graphics.Typeface.BOLD);
        valueView.setGravity(Gravity.CENTER);
        valueView.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 2));
        valueView.setIncludeFontPadding(false);
        card.addView(valueView);

        TextView hint = new TextView(this);
        hint.setText(getString(R.string.ab_sun_th_tap));
        hint.setTextColor(Theme.textDim(this));
        hint.setTextSize(10f);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, 0, 0, Ui.dp(this, 5));
        card.addView(hint);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showThresholdPanel();
            }
        });
    }

    /** 调节面板（v6.22：改用通用刻度尺面板 RulerPicker）。 */
    private void showThresholdPanel() {
        RulerPicker.showLux(this, Math.round(AutoBrightService.sunLux(this)),
                Math.round(AutoBrightService.SUN_LUX_MIN),
                Math.round(AutoBrightService.SUN_LUX_MAX),
                new RulerPicker.OnPick() {
                    @Override
                    public void onPicked(int value, boolean done) {
                        AutoBrightService.setSunLux(SunActivity.this, value);   // 滑动中即时保存
                        if (done) {
                            AutoBrightService.refresh(SunActivity.this);        // 抬手才刷新服务
                            render();
                        }
                    }
                });
    }

    private void render() {
        if (sunSw != null) {
            sunSw.setChecked(AutoBrightService.isSunEnabled(this));
        }
        int th = Math.round(AutoBrightService.sunLux(this));
        if (valueView != null) {
            valueView.setText(getString(R.string.ab_sun_th_val_fmt, th));
        }
        if (status != null) {
            float lux = AutoBrightService.lastLux();
            boolean on = AutoBrightService.isSunEnabled(this);
            StringBuilder sb = new StringBuilder();
            sb.append(on ? getString(R.string.sub_sun_on) : getString(R.string.sub_sun_off));
            if (on && AutoBrightService.isSunlight()) {
                sb.append(" · ").append(getString(R.string.sub_sun_active));
            }
            sb.append('\n').append(getString(R.string.ab_sun_st_th_fmt, th));
            sb.append(" · ").append(getString(R.string.ab_sun_st_lux_fmt,
                    lux >= 0 ? String.valueOf(Math.round(lux)) : "暂无读数"));
            status.setText(sb.toString());
        }
    }
}
