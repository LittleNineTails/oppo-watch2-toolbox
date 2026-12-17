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
 * 参数二级页（v6.23）：亮度缓冲 / 抗干扰 共用。
 *  · mode=0 亮度缓冲：开关 + 上升时长 / 下降时长（过渡快慢，ms）
 *  · mode=1 抗干扰：开关 + 变亮确认 / 变暗确认（大跳变要持续多久才算数，ms）
 * 数值都用刻度尺面板（RulerPicker）调节。
 */
public class TuneActivity extends Activity {

    static final String EXTRA_MODE = "mode";
    static final int MODE_SOFT = 0;
    static final int MODE_STABLE = 1;
    static final int MODE_HOLD = 2;
    /** v6.19.17：熄屏预调（开关 / 间隔 / 熄屏立即采样） */
    static final int MODE_PRE = 3;

    private int mode = MODE_SOFT;
    private TextView status;
    private SwitchView mainSw;
    private TextView upValue;
    private TextView downValue;
    private TextView smallUp;
    private TextView smallDown;
    private TextView bigUp;
    private TextView bigDown;
    private TextView thValue;
    private static final int KIND_SMALL_UP = 0;
    private static final int KIND_SMALL_DOWN = 1;
    private static final int KIND_BIG_UP = 2;
    private static final int KIND_BIG_DOWN = 3;
    private static final int KIND_STABLE_UP = 4;
    private static final int KIND_STABLE_DOWN = 5;
    private static final int KIND_HOLD_BAND = 6;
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
        mode = getIntent().getIntExtra(EXTRA_MODE, MODE_SOFT);
        setContentView(R.layout.activity_tune);
        LinearLayout box = (LinearLayout) findViewById(R.id.tune_box);

        boolean soft = mode == MODE_SOFT;
        int titleRes = soft ? R.string.ab_soft_title
                : (hold() ? R.string.ab_hold_title
                : (pre() ? R.string.ab_pre_title : R.string.ab_stable_title));
        int helpRes = soft ? R.string.help_soft
                : (hold() ? R.string.help_hold
                : (pre() ? R.string.help_pre : R.string.help_stable));
        // v6.19.32：阶梯算法的同名页面在标题栏加前缀，一眼看出在调哪一套
        String pageTitle = getString(titleRes);
        if (AutoBrightService.algoOf(this) == 1) {
            pageTitle = getString(R.string.algo_prefix) + " · " + pageTitle;
        }
        Ui.titleBar(this, box, pageTitle, getString(helpRes));
        status = Ui.statusCard(box);

        mainSw = Ui.switchRow(box, soft ? "tune" : (hold() ? "lock" : (pre() ? "visibility" : "security")),
                soft ? Ui.CYAN : (hold() ? Ui.AMBER : (pre() ? Ui.TEAL : Ui.INDIGO)),
                getString(titleRes), null, getString(soft ? R.string.ab_soft_info
                        : (hold() ? R.string.ab_hold_info
                        : (pre() ? R.string.ab_pre_info : R.string.ab_stable_info))),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        // v6.19.32：写入「当前算法」的键（传统 / 阶梯各存各的）
                        if (soft()) {
                            AutoBrightService.setSoftEnabled(TuneActivity.this, checked);
                        } else if (hold()) {
                            AutoBrightService.setHoldEnabled(TuneActivity.this, checked);
                        } else if (pre()) {
                            AutoBrightService.setPreEnabled(TuneActivity.this, checked);
                        } else {
                            AutoBrightService.setStableEnabled(TuneActivity.this, checked);
                        }
                        AutoBrightService.refresh(TuneActivity.this);
                        render();
                    }
                });

        if (hold()) {
            // v6.25：恒定亮度 —— 一个波动范围参数
            upValue = buildParamCard(box, R.string.hold_band_title, R.string.hold_band_info,
                    KIND_HOLD_BAND);
        } else if (soft) {
            // v6.24：阈值 + 两套速度（小变化 / 大变化）
            buildPreemptSwitch(box);       // v6.19.22：新变化优先
            // v6.19.39：阶梯算法的快慢按「挡位距离」判定，不需要「大变化阈值」（量程 %）
            if (AutoBrightService.algoOf(this) != 1) {
                buildThresholdCard(box);
            }
            Ui.section(box, getString(R.string.tune_sec_small));
            smallUp = buildParamCard(box, R.string.tune_up_title, R.string.tune_up_info, KIND_SMALL_UP);
            smallDown = buildParamCard(box, R.string.tune_down_title, R.string.tune_down_info, KIND_SMALL_DOWN);
            Ui.section(box, getString(R.string.tune_sec_big));
            bigUp = buildParamCard(box, R.string.tune_big_up_title, R.string.tune_big_up_info, KIND_BIG_UP);
            bigDown = buildParamCard(box, R.string.tune_big_down_title, R.string.tune_big_down_info, KIND_BIG_DOWN);
        } else if (pre()) {
            buildPreSection(box);          // v6.19.17：间隔挡位 + 熄屏立即采样
        } else {
            upValue = buildParamCard(box, R.string.tune_bright_title, R.string.tune_bright_info, KIND_STABLE_UP);
            downValue = buildParamCard(box, R.string.tune_dim_title, R.string.tune_dim_info, KIND_STABLE_DOWN);
            buildMedianCard(box);          // v6.19.10：尖峰忽略（中值窗 1/3/5 点）
            // v6.19.35：阶梯算法不需要「免确认区」（换挡已由边界 ±防抖控制）
            if (AutoBrightService.algoOf(this) != 1) {
                buildBandCard(box);        // v6.19.12：免确认区（±10/15/25/40%）
            }
        }
        render();
    }

    // ---------------- v6.19.10：尖峰忽略（中值窗） ----------------

    private TextView medChipOff;
    private TextView medChip3;
    private TextView medChip5;

    /** 尖峰忽略：中值窗 1/3/5 点 —— 挡单帧/双帧毛刺，代价是给所有变化加帧延迟。 */
    private void buildMedianCard(LinearLayout box) {
        LinearLayout card = Ui.card(box);
        TextView title = new TextView(this);
        title.setText(getString(R.string.tune_med_title));
        title.setTextSize(12.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        card.addView(title);

        TextView hint = new TextView(this);
        hint.setText(getString(R.string.tune_med_sub));
        hint.setTextSize(10.5f);
        hint.setAlpha(0.8f);
        hint.setTextColor(Theme.text(this));
        hint.setIncludeFontPadding(false);
        hint.setPadding(0, Ui.dp(hint, 3), 0, 0);
        card.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(row, 7), 0, 0);
        medChipOff = modeChip(getString(R.string.tune_med_off));
        medChip3 = modeChip(getString(R.string.tune_med_3));
        medChip5 = modeChip(getString(R.string.tune_med_5));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        medChipOff.setLayoutParams(lp1);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = Ui.dp(row, 4);
        medChip3.setLayoutParams(lp2);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp3.leftMargin = Ui.dp(row, 4);
        medChip5.setLayoutParams(lp3);
        medChipOff.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMed(1);
            }
        });
        medChip3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMed(3);
            }
        });
        medChip5.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMed(5);
            }
        });
        row.addView(medChipOff);
        row.addView(medChip3);
        row.addView(medChip5);
        card.addView(row);
        refreshMedChips();
    }

    private void setMed(int n) {
        if (AutoBrightService.medianN(this) == n) {
            return;
        }
        AutoBrightService.setMedianN(this, n);
        AutoBrightService.refresh(this);
        refreshMedChips();
    }

    private void refreshMedChips() {
        int n = AutoBrightService.medianN(this);
        chipState(medChipOff, n == 1);
        chipState(medChip3, n == 3);
        chipState(medChip5, n == 5);
    }

    private void chipState(TextView chip, boolean on) {
        if (chip == null) {
            return;
        }
        chip.setBackgroundResource(on ? R.drawable.row_bg_primary : R.drawable.row_bg);
        chip.setAlpha(on ? 1f : 0.55f);
    }

    private TextView modeChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Ui.dp(tv, 6), Ui.dp(tv, 7), Ui.dp(tv, 6), Ui.dp(tv, 7));
        tv.setBackgroundResource(R.drawable.row_bg);
        tv.setClickable(true);
        return tv;
    }

    // ---------------- v6.19.12：免确认区（±10/15/25/40%） ----------------

    private TextView bandChip10;
    private TextView bandChip15;
    private TextView bandChip25;
    private TextView bandChip40;

    /** 免确认区：这个幅度以内的光变化「直接跟随、不等确认」；超出的一律走确认时长。 */
    private void buildBandCard(LinearLayout box) {
        LinearLayout card = Ui.card(box);
        TextView title = new TextView(this);
        title.setText(getString(R.string.tune_band_title));
        title.setTextSize(12.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        card.addView(title);

        TextView hint = new TextView(this);
        hint.setText(getString(R.string.tune_band_sub));
        hint.setTextSize(10.5f);
        hint.setAlpha(0.8f);
        hint.setTextColor(Theme.text(this));
        hint.setIncludeFontPadding(false);
        hint.setPadding(0, Ui.dp(hint, 3), 0, 0);
        card.addView(hint);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(row, 7), 0, 0);
        bandChip10 = modeChip(getString(R.string.tune_band_val_fmt, 10));
        bandChip15 = modeChip(getString(R.string.tune_band_val_fmt, 15));
        bandChip25 = modeChip(getString(R.string.tune_band_val_fmt, 25));
        bandChip40 = modeChip(getString(R.string.tune_band_val_fmt, 40));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bandChip10.setLayoutParams(lp1);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = Ui.dp(row, 4);
        bandChip15.setLayoutParams(lp2);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp3.leftMargin = Ui.dp(row, 4);
        bandChip25.setLayoutParams(lp3);
        LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp4.leftMargin = Ui.dp(row, 4);
        bandChip40.setLayoutParams(lp4);
        bandChip10.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBand(10);
            }
        });
        bandChip15.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBand(15);
            }
        });
        bandChip25.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBand(25);
            }
        });
        bandChip40.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBand(40);
            }
        });
        row.addView(bandChip10);
        row.addView(bandChip15);
        row.addView(bandChip25);
        row.addView(bandChip40);
        card.addView(row);
        refreshBandChips();
    }

    private void setBand(int pct) {
        if (AutoBrightService.bandPct(this) == pct) {
            return;
        }
        AutoBrightService.setBandPct(this, pct);
        AutoBrightService.refresh(this);
        refreshBandChips();
    }

    private void refreshBandChips() {
        int p = AutoBrightService.bandPct(this);
        chipState(bandChip10, p == 10);
        chipState(bandChip15, p == 15);
        chipState(bandChip25, p == 25);
        chipState(bandChip40, p == 40);
    }

    private boolean soft() {
        return mode == MODE_SOFT;
    }

    private boolean hold() {
        return mode == MODE_HOLD;
    }

    private boolean pre() {
        return mode == MODE_PRE;
    }

    // ---------------- v6.19.22：新变化优先（亮度缓冲页） ----------------

    private SwitchView preemptSw;

    private void buildPreemptSwitch(LinearLayout box) {
        preemptSw = Ui.switchRow(box, "sync_alt", Ui.CYAN,
                getString(R.string.tune_preempt_title), null, getString(R.string.tune_preempt_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        getSharedPreferences("nsx", MODE_PRIVATE).edit()
                                .putBoolean(AutoBrightService.P_PREEMPT, checked).apply();
                        AutoBrightService.refresh(TuneActivity.this);
                        render();
                    }
                });
    }

    // ---------------- v6.19.17：熄屏预调（间隔挡位 + 熄屏立即采样） ----------------

    private SwitchView snapSw;
    private TextView[] preChips;
    private static final int[] PRE_SECS = {5, 10, 15, 30, 60};

    private void buildPreSection(LinearLayout box) {
        // 采样间隔挡位（从主页面搬过来的那组 chips）
        Ui.section(box, getString(R.string.ab_pre_sec_title));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        preChips = new TextView[PRE_SECS.length];
        for (int i = 0; i < PRE_SECS.length; i++) {
            final int sec = PRE_SECS[i];
            TextView chip = modeChip(getString(R.string.ab_pre_sec_fmt, sec));
            chip.setTextSize(10f);
            chip.setPadding(0, Ui.dp(chip, 6), 0, Ui.dp(chip, 6));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < PRE_SECS.length - 1) {
                clp.rightMargin = Ui.dp(row, 3);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AutoBrightService.setPreSeconds(TuneActivity.this, sec);
                    AutoBrightService.refresh(TuneActivity.this);
                    refreshPreChips();
                    render();
                }
            });
            preChips[i] = chip;
            row.addView(chip);
        }
        box.addView(row);

        // 熄屏立即采样
        snapSw = Ui.switchRow(box, "timer", Ui.TEAL,
                getString(R.string.ab_pre_snap_title), null, getString(R.string.ab_pre_snap_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AutoBrightService.setPreSnapEnabled(TuneActivity.this, checked);
                        AutoBrightService.refresh(TuneActivity.this);
                        render();
                    }
                });
        refreshPreChips();
    }

    private void refreshPreChips() {
        if (preChips == null) {
            return;
        }
        int cur = AutoBrightService.preSeconds(this);
        boolean on = AutoBrightService.isPreEnabled(this);
        for (int i = 0; i < preChips.length; i++) {
            preChips[i].setBackgroundResource(PRE_SECS[i] == cur
                    ? R.drawable.row_bg_primary : R.drawable.row_bg);
            preChips[i].setAlpha(on ? 1f : 0.4f);
        }
    }

    /** 大变化阈值卡（5~50% 量程，步进 5）。 */
    private void buildThresholdCard(LinearLayout box) {
        LinearLayout card = Ui.card(box);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(getString(R.string.tune_th_title));
        title.setTextSize(12.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        texts.addView(title);
        thValue = new TextView(this);
        thValue.setTextSize(11f);
        thValue.setAlpha(0.85f);
        thValue.setTextColor(Theme.text(this));
        thValue.setPadding(0, Ui.dp(thValue, 3), 0, 0);
        texts.addView(thValue);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        IconView reset = new IconView(this);
        int size = Ui.dp(this, 20);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(size, size);
        rlp.leftMargin = Ui.dp(this, 6);
        reset.setLayoutParams(rlp);
        reset.set("sync", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        reset.setGlyphScale(0.62f);
        reset.setClickable(true);
        reset.setFocusable(true);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AutoBrightService.setInt(TuneActivity.this, AutoBrightService.P_SOFT_TH, 15,
                        AutoBrightService.SOFT_TH_MIN, AutoBrightService.SOFT_TH_MAX);
                AutoBrightService.refresh(TuneActivity.this);
                render();
                toast(getString(R.string.tune_reset_done));
            }
        });
        row.addView(reset);

        IconView ic = new IconView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
        ilp.leftMargin = Ui.dp(this, 6);
        ic.setLayoutParams(ilp);
        ic.set("info_outline", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        ic.setClickable(true);
        ic.setFocusable(true);
        ic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.info(TuneActivity.this, getString(R.string.tune_th_title),
                        getString(R.string.tune_th_info));
            }
        });
        row.addView(ic);
        card.addView(row);

        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // v6.24：阈值尺改成细刻度（每 1% 细格、每 5% 大格带数字），不再一坨高柱子
                RulerPicker.show(TuneActivity.this, getString(R.string.tune_th_title),
                        AutoBrightService.SOFT_TH_MIN, AutoBrightService.SOFT_TH_MAX, 1, 8f,
                        AutoBrightService.softThPercent(TuneActivity.this), 5,
                        new RulerPicker.OnPick() {
                            @Override
                            public void onPicked(int value, boolean done) {
                                AutoBrightService.setInt(TuneActivity.this, AutoBrightService.P_SOFT_TH,
                                        value, AutoBrightService.SOFT_TH_MIN, AutoBrightService.SOFT_TH_MAX);
                                if (done) {
                                    AutoBrightService.refresh(TuneActivity.this);
                                    render();
                                } else {
                                    renderValues();
                                }
                            }
                        });
            }
        });
    }

    /** 一行参数卡：标题 + ⓘ，点整行用刻度尺面板调数值。 */
    private TextView buildParamCard(LinearLayout box, final int titleRes, final int infoRes,
                                    final int kind) {
        LinearLayout card = Ui.card(box);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(getString(titleRes));
        title.setTextSize(12.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        texts.addView(title);
        final TextView value = new TextView(this);
        value.setTextSize(11f);
        value.setAlpha(0.85f);
        value.setTextColor(Theme.text(this));
        value.setPadding(0, Ui.dp(value, 3), 0, 0);
        texts.addView(value);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // v6.23.2：卡片内自带「恢复默认」（和 ⓘ 同款小胶囊）
        IconView reset = new IconView(this);
        int size = Ui.dp(this, 20);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(size, size);
        rlp.leftMargin = Ui.dp(this, 6);
        reset.setLayoutParams(rlp);
        reset.set("sync", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        reset.setGlyphScale(0.62f);
        reset.setClickable(true);
        reset.setFocusable(true);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resetParam(kind);
            }
        });
        row.addView(reset);

        IconView ic = new IconView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
        ilp.leftMargin = Ui.dp(this, 6);
        ic.setLayoutParams(ilp);
        ic.set("info_outline", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        ic.setClickable(true);
        ic.setFocusable(true);
        ic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.info(TuneActivity.this, getString(titleRes), getString(infoRes));
            }
        });
        row.addView(ic);
        card.addView(row);

        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPicker(titleRes, kind);
            }
        });
        return value;
    }

    private void openPicker(int titleRes, final int kind) {
        int cur = valueOf(kind);
        if (kind == KIND_HOLD_BAND) {
            // v6.19.13：波动范围改成百分比（10~100%，步进 10）
            RulerPicker.show(this, getString(titleRes), minOf(kind), maxOf(kind), 10, 26f, cur, 2,
                    new RulerPicker.OnPick() {
                        @Override
                        public void onPicked(int value, boolean done) {
                            AutoBrightService.setMs(TuneActivity.this, keyOf(kind), value,
                                    minOf(kind), maxOf(kind));
                            if (done) {
                                AutoBrightService.refresh(TuneActivity.this);
                                render();
                            } else {
                                renderValues();
                            }
                        }
                    });
            return;
        }
        RulerPicker.showTime(this, getString(titleRes), minOf(kind), maxOf(kind), cur,
                new RulerPicker.OnPick() {
                    @Override
                    public void onPicked(int value, boolean done) {
                        AutoBrightService.setMs(TuneActivity.this, keyOf(kind), value,
                                minOf(kind), maxOf(kind));
                        if (done) {
                            AutoBrightService.refresh(TuneActivity.this);
                            render();
                        } else {
                            renderValues();
                        }
                    }
                });
    }

    private String keyOf(int kind) {
        boolean lad = AutoBrightService.algoOf(this) == 1;   // v6.19.32：按当前算法取键
        switch (kind) {
            case KIND_SMALL_UP: return lad
                    ? AutoBrightService.P_LAD_SOFT_UP : AutoBrightService.P_SOFT_UP;
            case KIND_SMALL_DOWN: return lad
                    ? AutoBrightService.P_LAD_SOFT_DOWN : AutoBrightService.P_SOFT_DOWN;
            case KIND_BIG_UP: return lad
                    ? AutoBrightService.P_LAD_SOFT_BIG_UP : AutoBrightService.P_SOFT_BIG_UP;
            case KIND_BIG_DOWN: return lad
                    ? AutoBrightService.P_LAD_SOFT_BIG_DOWN : AutoBrightService.P_SOFT_BIG_DOWN;
            case KIND_STABLE_UP: return lad
                    ? AutoBrightService.P_LAD_STABLE_UP : AutoBrightService.P_STABLE_UP;
            case KIND_HOLD_BAND: return AutoBrightService.P_HOLD_PCT;
            default: return lad
                    ? AutoBrightService.P_LAD_STABLE_DOWN : AutoBrightService.P_STABLE_DOWN;
        }
    }

    private int minOf(int kind) {
        if (kind == KIND_HOLD_BAND) {
            return AutoBrightService.HOLD_PCT_MIN;
        }
        return (kind == KIND_BIG_UP || kind == KIND_BIG_DOWN)
                ? AutoBrightService.SOFT_BIG_MS_MIN
                : (kind >= KIND_STABLE_UP ? AutoBrightService.STABLE_MS_MIN : AutoBrightService.SOFT_MS_MIN);
    }

    private int maxOf(int kind) {
        if (kind == KIND_HOLD_BAND) {
            return AutoBrightService.HOLD_PCT_MAX;
        }
        return (kind == KIND_BIG_UP || kind == KIND_BIG_DOWN)
                ? AutoBrightService.SOFT_BIG_MS_MAX
                : (kind >= KIND_STABLE_UP ? AutoBrightService.STABLE_MS_MAX : AutoBrightService.SOFT_MS_MAX);
    }

    private int valueOf(int kind) {
        switch (kind) {
            case KIND_SMALL_UP: return AutoBrightService.softUpMs(this);
            case KIND_SMALL_DOWN: return AutoBrightService.softDownMs(this);
            case KIND_BIG_UP: return AutoBrightService.softBigUpMs(this);
            case KIND_BIG_DOWN: return AutoBrightService.softBigDownMs(this);
            case KIND_STABLE_UP: return AutoBrightService.stableUpMs(this);
            case KIND_HOLD_BAND: return AutoBrightService.holdBandPct(this);
            default: return AutoBrightService.stableDownMs(this);
        }
    }

    private void render() {
        if (mainSw != null) {
            mainSw.setChecked(soft() ? AutoBrightService.isSoftEnabled(this)
                    : (hold() ? AutoBrightService.isHoldEnabled(this)
                    : (pre() ? AutoBrightService.isPreEnabled(this)
                    : AutoBrightService.isStableEnabled(this))));
        }
        if (pre()) {
            // v6.19.17：熄屏立即采样 + 间隔挡位
            if (snapSw != null) {
                boolean snap = AutoBrightService.isPreSnapEnabled(this);
                snapSw.setChecked(snap);
                Ui.setSwitchSub(snapSw, getString(snap
                        ? R.string.sub_pre_snap_on : R.string.sub_pre_off));
            }
            refreshPreChips();
        }
        if (soft() && preemptSw != null) {
            // v6.19.22：新变化优先
            boolean pe = AutoBrightService.isPreemptEnabled(this);
            preemptSw.setChecked(pe);
            Ui.setSwitchSub(preemptSw, getString(pe
                    ? R.string.sub_preempt_on : R.string.sub_sun_off));
        }
        if (mode == MODE_STABLE) {
            refreshMedChips();             // v6.19.10：尖峰忽略
            refreshBandChips();            // v6.19.12：免确认区
        }
        renderValues();
        if (status != null) {
            boolean on = soft() ? AutoBrightService.isSoftEnabled(this)
                    : (hold() ? AutoBrightService.isHoldEnabled(this)
                    : (pre() ? AutoBrightService.isPreEnabled(this)
                    : AutoBrightService.isStableEnabled(this)));
            // v6.19.27：状态卡只留一行状态，参数详情看下面的数值行 / 右上角 ⓘ
            status.setText(getString(on ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
    }

    private void renderValues() {
        if (hold()) {
            if (upValue != null) {
                upValue.setText(getString(R.string.hold_band_val_fmt,
                        AutoBrightService.holdBandPct(this)));
            }
            return;
        }
        if (soft()) {
            if (thValue != null) {
                thValue.setText(getString(R.string.tune_th_val_fmt,
                        AutoBrightService.softThPercent(this)));
            }
            if (smallUp != null) {
                smallUp.setText(fmt(AutoBrightService.softUpMs(this)));
            }
            if (smallDown != null) {
                smallDown.setText(fmt(AutoBrightService.softDownMs(this)));
            }
            if (bigUp != null) {
                bigUp.setText(fmt(AutoBrightService.softBigUpMs(this)));
            }
            if (bigDown != null) {
                bigDown.setText(fmt(AutoBrightService.softBigDownMs(this)));
            }
        } else {
            if (upValue != null) {
                upValue.setText(fmt(AutoBrightService.stableUpMs(this)));
            }
            if (downValue != null) {
                downValue.setText(fmt(AutoBrightService.stableDownMs(this)));
            }
        }
    }

    /** v6.23.2：单个参数恢复默认值。 */
    private void resetParam(int kind) {
        int def;
        switch (kind) {
            case KIND_SMALL_UP: def = 1500; break;
            case KIND_SMALL_DOWN: def = 2000; break;
            case KIND_BIG_UP: def = 1000; break;
            case KIND_BIG_DOWN: def = 1200; break;
            case KIND_STABLE_UP: def = 1500; break;
            case KIND_HOLD_BAND: def = AutoBrightService.HOLD_PCT_DEFAULT; break;
            default: def = 2200; break;
        }
        AutoBrightService.setMs(this, keyOf(kind), def, minOf(kind), maxOf(kind));
        AutoBrightService.refresh(this);
        render();
        toast(getString(R.string.tune_reset_done));
    }

    /** v6.23：把当前页的参数恢复默认（缓冲 1.5/2.0 秒；抗干扰 变亮1.5/变暗2.2 秒）。 */
    private void resetDefaults() {
        if (soft()) {
            AutoBrightService.setMs(this, keyOf(KIND_SMALL_UP), 1500,
                    AutoBrightService.SOFT_MS_MIN, AutoBrightService.SOFT_MS_MAX);
            AutoBrightService.setMs(this, keyOf(KIND_SMALL_DOWN), 2000,
                    AutoBrightService.SOFT_MS_MIN, AutoBrightService.SOFT_MS_MAX);
        } else {
            AutoBrightService.setMs(this, keyOf(KIND_STABLE_UP), 1500,
                    AutoBrightService.STABLE_MS_MIN, AutoBrightService.STABLE_MS_MAX);
            AutoBrightService.setMs(this, keyOf(KIND_STABLE_DOWN), 2200,
                    AutoBrightService.STABLE_MS_MIN, AutoBrightService.STABLE_MS_MAX);
        }
        AutoBrightService.refresh(this);
        render();
        toast(getString(R.string.tune_reset_done));
    }

    static String fmt(int ms) {
        return String.format(java.util.Locale.ROOT, "%.1f 秒", ms / 1000f);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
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
        ui.postDelayed(tick, 1000);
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
}
