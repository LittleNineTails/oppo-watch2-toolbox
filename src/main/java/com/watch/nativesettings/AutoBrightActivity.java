package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 自动亮度板块（v6.8 版式重构：二级页面统一设计语言）：
 *   第 0 页（默认）＝ 顶栏（含 ⓘ 教程）→ 当前状态 → 控制（开关 / 滑块 / 曲线）
 *   第 1 页（左滑）＝ 运行输出：所有日志、每次操作的结果都在这里
 * 按钮文案从简，详细说明一律放在长按弹窗里。
 */
public class AutoBrightActivity extends Activity implements SensorEventListener {

    private final Handler ui = new Handler(Looper.getMainLooper());

    private TilePager pager;
    private TextView status;
    private TextView logView;
    private boolean logStarted;

    private SwitchView sw;
    private View softRow;
    private View stableRow;
    private View sunRow;
    /** v6.19.9：采样时间行（亮屏采光周期） */
    private View rateRow;
    /** v6.19.82：AOD 接管提示 + 跳转那一行（只读不写） */
    private View aodRow;
    private View holdRow;
    private SwitchView sleepSw;
    /** v6.19.17：熄屏预调改二级页面后，主页面只留入口行 */
    private View preRow;

    private RulerView brightRuler;
    private TextView brightValue;
    private View floorRow;
    private boolean brightSliderTouched;

    private LinearLayout curveCard;
    private CurveChartView chart;

    /** v6.20：亮度算法（0=传统，1=阶梯 —— 阶梯算法还在设计中） */
    static final String P_ALGO = "ab_algo";
    private static final int ALGO_TRADITIONAL = 0;
    private static final int ALGO_LADDER = 1;
    private LinearLayout ctrlBox;
    private TextView algoChipTrad;
    private TextView algoChipLadder;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float lux = -1f;
    private float lastNorm = -2f;
    /** 睡眠模式状态（状态卡显示用） */
    private boolean sleepState;

    /**
     * 实时刷新（v6.19.15：1.5 秒 → 400 毫秒）。
     * 只有本页面可见时才跑（onPause 即停），刷新只发生在「用户正看着这一页」的时候，
     * 配合 Ui.setRowSub 的「内容没变不 setText」保护，高频刷新不会引起整页重排。
     */
    private static final long TICK_MS = 400;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, TICK_MS);
        }
    };

    /**
     * v6.19.21：自动亮度调整时「联动波轮」——
     * 125ms 一看服务最近一次写入的亮度（AutoBrightService.lastApplied，服务写值即更新、零开销），
     * 用 80ms 平滑动画把波轮转过去；服务没跑时改看系统亮度（降频到 400ms 读一次）。
     * 拖动中 / 动画中（isBusy）一律不插手 —— 这也是「波轮动画卡」的根因修复：
     * 旧版 400ms 的整页刷新会用它拿到的值把正在滑行的波轮直接吸到格子上，看着一卡一卡。
     */
    private static final long WHEEL_MS = 125;
    private long lastOffRead;
    private final Runnable wheelFollow = new Runnable() {
        @Override
        public void run() {
            followWheel();
            ui.postDelayed(this, WHEEL_MS);
        }
    };

    private void followWheel() {
        if (brightRuler == null || brightSliderTouched || brightRuler.isBusy()) {
            return;
        }
        int target = -1;
        if (AutoBrightService.isRunning()) {
            target = AutoBrightService.lastApplied();
        } else {
            long now = System.currentTimeMillis();
            if (now - lastOffRead < 400) {
                return;
            }
            lastOffRead = now;
            try {
                target = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, -1);
            } catch (Throwable ignored) {
            }
        }
        if (target > 0 && target != brightRuler.getValue()) {
            brightRuler.setValueAnimated(target);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_autobright);

        LinearLayout box = (LinearLayout) findViewById(R.id.ab_box);
        LinearLayout out = (LinearLayout) findViewById(R.id.ab_out);
        pager = (TilePager) findViewById(R.id.ab_pager);

        // ---------------- 第 0 页：顶栏 → 当前状态 → 控制 ----------------
        Ui.titleBar(this, box, getString(R.string.tile_ab), getString(R.string.help_ab));
        // v6.19.18：状态卡撤掉 —— 环境光/目标亮度/实际亮度曲线图里都有（蓝线/蓝点/绿线），
        // 开关状态在总开关行、阳光屏/睡眠状态在各自的行小字里，这里不再重复一遍。

        // v6.23 版式：信息 → 手动亮度 → 自动亮度（统一总开关）→ 亮度算法 → 亮度曲线 → 其余控制
        buildManualCard(box);
        buildMasterSwitch(box);
        buildAodPolicyRow(box);     // v6.19.82：AOD 接管提示 + 跳转（**只读不写**，不改本页既有行为）
        buildRateRow(box);          // v6.19.9：采样时间（总开关下方，两种算法共用）
        buildAlgoCard(box);
        ctrlBox = new LinearLayout(this);
        ctrlBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(ctrlBox);
        buildAlgoControls();


        Ui.row(box, "verified_user", Ui.PURPLE, getString(R.string.ab_keep),
                getString(R.string.sub_keep), getString(R.string.info_ab_keep),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(AutoBrightActivity.this, SettingsActivity.class));
                    }
                });
        Ui.swipeHint(box, getString(R.string.swipe_for_output), pager, 1,
                getString(R.string.swipe_for_output_info));

        // ---------------- 第 1 页（左滑）：运行输出 ----------------
        Ui.titleBar(this, out, getString(R.string.output_title), getString(R.string.help_output));
        logView = Ui.logCard(out);
        logView.setText(getString(R.string.output_empty));

        Ui.bindPager(pager, (LinearLayout) findViewById(R.id.ab_pages),
                (LinearLayout) findViewById(R.id.ab_dots));

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        lightSensor = sensorManager == null
                ? null : sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        render();
        // 布局自检（只打日志）：量各控件真实宽度，用于排查横向溢出
        box.postDelayed(new Runnable() {
            @Override
            public void run() {
                layoutProbe();
            }
        }, 200);
        box.postDelayed(new Runnable() {
            @Override
            public void run() {
                layoutProbe();
            }
        }, 3000);
    }

    /**
     * v6.19.82：AOD 与自动亮度的冲突提示 + 跳转（用户原话：「…那边的选项暂时不生效，
     * 并提示并给予跳转选项」）。
     *
     * <p><b>这一行只读不写</b>：不改本页任何既有行为 —— 它只把「现在谁在管屏幕亮度」说出来，
     * 点一下跳到 AOD 的「显示效果」页去改（三个策略选哪一个是那边的事）。
     * 文案随 {@link AodPrefs#P_POLICY} 与 {@link AodScreenActivity#sVisible} 变，
     * 刷新点在 {@link #renderStatusText()}（与其它状态小字同一个节奏）。</p>
     */
    private void buildAodPolicyRow(LinearLayout box) {
        aodRow = Ui.row(box, "swap_horiz", Ui.INDIGO, getString(R.string.ab_aod_row),
                getString(R.string.ab_aod_sub_first), getString(R.string.ab_aod_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(AutoBrightActivity.this,
                                AodDisplayActivity.class));
                    }
                });
    }

    /** 那一行的状态小字：策略 → 文案；AOD 正显示时再补一个「正在接管」。 */
    private void renderAodRow() {
        if (aodRow == null) {
            return;
        }
        String policy = AodPrefs.aodPolicy(this);
        String sub;
        if (AodPrefs.POL_INDEPENDENT.equals(policy)) {
            sub = getString(R.string.ab_aod_sub_indep);
        } else if (AodPrefs.POL_SHARED.equals(policy)) {
            sub = getString(R.string.ab_aod_sub_shared, AutoBrightService.preSeconds(this));
        } else if (!AodPrefs.isOn(this)) {
            sub = getString(R.string.ab_aod_sub_off);
        } else {
            sub = getString(R.string.ab_aod_sub_first);
            if (AodScreenActivity.sVisible) {
                sub = sub + getString(R.string.ab_aod_now);
            }
        }
        Ui.setRowSub(aodRow, sub);
    }

    private void layoutProbe() {
        try {
            StringBuilder sb = new StringBuilder();
            View v = (View) findViewById(R.id.ab_box);
            for (int i = 0; i < 6 && v != null; i++) {
                android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
                sb.append(v.getClass().getSimpleName()).append("[w=").append(v.getWidth())
                        .append(",lp=").append(lp == null ? "?" : lp.width).append("] ");
                android.view.ViewParent p = v.getParent();
                v = (p instanceof View) ? (View) p : null;
            }
            android.util.Log.i("NsxLayout", "probe: " + sb.toString());
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 300);
        ui.removeCallbacks(wheelFollow);
        ui.postDelayed(wheelFollow, 200);
        if (algo() == ALGO_LADDER) {
            // v6.19.32：从挡位编辑页回来时刷新阶梯曲线
            if (chart != null) {
                chart.setLadder(AutoBrightService.ladderEdges(this),
                        AutoBrightService.ladderVals(this),
                        AutoBrightService.ladHystPct(this) / 100f);
            }
        } else {
            applyChartPoints();   // v6.22：从曲线编辑页回来时刷新曲线
        }
        if (sensorManager != null && lightSensor != null) {
            // v6.19.15：本页自带的读数兜底也提到 500ms（服务运行时实际用的是服务的 200ms 读数）
            sensorManager.registerListener(this, lightSensor, 500000);
        }
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(wheelFollow);
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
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

    // ---------------- 控制卡片 ----------------

    /**
     * v6.19.4.5：滑块卡片自家的标题行（粗体标题 + ⓘ 帮助，长按整行也能看说明）。
     * 不能复用 Ui.titleBar —— 同一页面第二次调用会被「重复顶栏」保护逻辑忽略（返回 null），
     * 标题就整个不渲染（用户反馈的「手动亮度 / 最低亮度」文案丢失就是这个原因）。
     */
    private void addCardTitle(LinearLayout card, int titleRes, int infoRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(Theme.text(this));
        title.setTextSize(12.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setIncludeFontPadding(false);
        row.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        IconView ic = new IconView(this);
        int size = Ui.dp(this, 20);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
        ilp.leftMargin = Ui.dp(this, 6);
        ic.setLayoutParams(ilp);
        ic.set("info_outline", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        ic.setClickable(true);
        ic.setFocusable(true);
        final String help = getString(infoRes);
        ic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.info(AutoBrightActivity.this, getString(R.string.help_title), help);
            }
        });
        row.addView(ic);
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(AutoBrightActivity.this, getString(R.string.help_title), help);
                return true;
            }
        });
        card.addView(row, 0);
    }

    /** 手动亮度卡：标题（点 ⓘ / 长按看说明）+ 滑块 + 当前值。 */
    private void buildManualCard(LinearLayout box) {
        LinearLayout card = card(box);
        // v6.27：标题行里带百分比（同一行），下面通栏刻度尺
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView mTitle = new TextView(this);
        mTitle.setText(getString(R.string.ab_manual_title));
        mTitle.setTextSize(12.5f);
        mTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        mTitle.setTextColor(Theme.text(this));
        mTitle.setIncludeFontPadding(false);
        titleRow.addView(mTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        brightValue = new TextView(this);
        brightValue.setTextSize(12.5f);
        brightValue.setTypeface(null, android.graphics.Typeface.BOLD);
        brightValue.setTextColor(Theme.text(this));
        brightValue.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        brightValue.setIncludeFontPadding(false);
        titleRow.addView(brightValue);
        IconView mInfo = new IconView(this);
        int mSize = Ui.dp(this, 20);
        LinearLayout.LayoutParams mIlp = new LinearLayout.LayoutParams(mSize, mSize);
        mIlp.leftMargin = Ui.dp(this, 7);
        mInfo.setLayoutParams(mIlp);
        mInfo.set("info_outline", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        mInfo.setClickable(true);
        mInfo.setFocusable(true);
        mInfo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.info(AutoBrightActivity.this, getString(R.string.ab_manual_title),
                        getString(R.string.ab_manual_hint));
            }
        });
        titleRow.addView(mInfo);
        card.addView(titleRow);

        // v6.27：通栏刻度尺（每格 5 档，10 档一根长刻度，读数在图上的百分比里看）
        brightRuler = new RulerView(this);
        LinearLayout.LayoutParams mRlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 40));
        mRlp.topMargin = Ui.dp(this, 8);
        brightRuler.setLayoutParams(mRlp);
        brightRuler.setRange(AutoBrightService.minBrightness(), AutoBrightService.maxBrightness(), 5);
        brightRuler.setStepSpacing(6f);
        brightRuler.setLabelEvery(2);
        brightRuler.setLabelsVisible(false);
        brightRuler.setMagnet(0.35f);
        brightRuler.setPlain(true);   // v6.28：透明底 + 无指示线 + 均匀细齿（滚轮感）
        brightRuler.setVibType(Vib.TYPE_WHEEL);   // v6.35：拨轮震动（最轻）
        card.addView(brightRuler);

        brightRuler.setValue(AutoBrightService.minBrightness() < 0 ? 1
                : Math.min(AutoBrightService.maxBrightness(),
                Math.max(1, Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, 100))));
        brightRuler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int value, boolean done) {
                brightSliderTouched = !done;   // 拖动中不同步系统值；松手后恢复同步
                // v6.19.32：只有真的把数值拖到别处才算「改手动亮度」——
                // 落点与当前系统亮度一致（±1 以内）的回调直接忽略，不再误关自动亮度
                int curSys = -1;
                try {
                    curSys = Settings.System.getInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, -1);
                } catch (Throwable ignored) {
                }
                if (curSys > 0 && Math.abs(value - curSys) <= 1) {
                    brightValue.setText(brightPct(value));
                    renderStatusText();
                    return;
                }
                render();   // 立刻把上面的自动亮度开关同步成关闭状态
                if (AutoBrightService.isRunning()) {
                    AutoBrightService.stop(AutoBrightActivity.this);
                    logLine("切换为手动亮度（自动亮度已关闭）");
                }
                try {
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, value);
                } catch (Throwable t) {
                    logLine("✘ 写亮度失败：" + t);
                }
                brightValue.setText(brightPct(value));
                renderStatusText();
            }
        });
    }


    /**
     * v6.9.3：最低亮度卡 —— 全黑时允许暗到哪一档。
     * 默认沿用旧的「量程 5%」保护（255 档 → 14），觉得不够暗就往左拖（最小 1）。
     * v6.19.31：改成二级页面入口 —— 主页只留一行（右侧小字显示当前档位），
     * 滚轮刻度尺挪进 FloorActivity 页面。
     */
    private void buildFloorCard(LinearLayout box) {
        floorRow = Ui.row(box, "brightness_low", Ui.AMBER, getString(R.string.ab_floor_title),
                getString(R.string.sub_floor_fmt, AutoBrightService.floorOf(this)),
                getString(R.string.ab_floor_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new android.content.Intent(
                                AutoBrightActivity.this, FloorActivity.class));
                    }
                });
    }

    /** v6.22：主页面只放一个只读「亮度曲线」图，点它进二级编辑页（添加/调整偏移点）。 */
    private void buildCurveEditor() {
        if (curveCard == null) {
            return;
        }
        curveCard.removeAllViews();
        addCardTitle(curveCard, R.string.ab_curve_card_title, R.string.ab_curve_hint);
        chart = new CurveChartView(this);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(curveCard, 122));
        chlp.topMargin = Ui.dp(curveCard, 6);
        chart.setLayoutParams(chlp);
        chart.setBrightnessRange(AutoBrightService.minBrightness(),
                AutoBrightService.maxBrightness());
        chart.setMode(CurveChartView.MODE_BRIGHTNESS);
        applyChartPoints();
        curveCard.addView(chart);
        curveCard.setClickable(true);
        curveCard.setFocusable(true);
        curveCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(AutoBrightActivity.this, CurveActivity.class));
            }
        });
    }

    /** 把当前偏移点列表喂给图表。 */
    void applyChartPoints() {
        if (chart == null) {
            return;
        }
        int[][] pts = AutoBrightService.chartPoints(this);   // v6.22：超出量程的点不进图
        int[] lux = new int[pts.length];
        int[] off = new int[pts.length];
        for (int i = 0; i < pts.length; i++) {
            lux[i] = pts[i][0];
            off[i] = pts[i][1];
        }
        chart.setPoints(lux, off);
        chart.setCurrentLux(lux0());
        // v6.25：恒定亮度开启时，把「保持范围」显示到曲线图上
        chart.setHoldBand(AutoBrightService.isHoldEnabled(this) ? AutoBrightService.holdAnchor() : -1f,
                AutoBrightService.holdBandLux(this));      // v6.19.13：范围改为按百分比缩放
        updateChartIndicators();                            // v6.19.14：免确认区 + 实际亮度
    }

    /**
     * v6.19.14：曲线图的两个新指示 ——
     * ① 青色竖带 = 抗干扰「免确认区」（锚点 ± 百分比，仅在抗干扰开启且已锚定时画）；
     * ② 绿色横线 = 屏幕当前实际亮度（可能还在过渡中，与蓝点「目标亮度」不重合）。
     */
    private void updateChartIndicators() {
        if (chart == null) {
            return;
        }
        float ca = AutoBrightService.confirmAnchor();
        // v6.19.35：阶梯算法不画青色「免确认区」带（阶梯没有这个概念）
        if (algo() != ALGO_LADDER && AutoBrightService.isStableEnabled(this) && ca > 0f) {
            chart.setConfirmBand(ca * AutoBrightService.bandLo(this),
                    ca * AutoBrightService.bandHi(this));
        } else {
            chart.setConfirmBand(-1f, -1f);
        }
        int actual = -1;
        try {
            actual = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {
        }
        chart.setActualBrightness(actual);
    }

    private float lux0() {
        // v6.19.15：服务在跑时优先用它的 200ms 读数（比本页自带的 500ms 兜底更新鲜）
        float sLux = AutoBrightService.lastLux();
        if (AutoBrightService.isRunning() && sLux >= 0f) {
            return sLux;
        }
        return lux >= 0 ? lux : sLux;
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


    /** v6.20：手动亮度按 255 级量化成百分比显示（88 → 35%）。 */
    private String brightPct(int value) {
        int max = Math.max(1, AutoBrightService.maxBrightness());
        return Math.round(value * 100f / max) + "%";
    }

    /** 页面上的卡片容器（统一的圆角卡片）。 */
    private LinearLayout card(LinearLayout box) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.row_bg);
        card.setPadding(Ui.dp(card, 10), Ui.dp(card, 7), Ui.dp(card, 10), Ui.dp(card, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(card, 6);
        card.setLayoutParams(lp);
        box.addView(card);
        return card;
    }

    // ---------------- 状态刷新 ----------------

    private void render() {
        // 自愈：pref 说开着但服务没跑（被杀 / 被 force-stop）→ 拉起来
        if (getSharedPreferences("nsx", MODE_PRIVATE).getBoolean(AutoBrightService.P_ON, false)
                && !AutoBrightService.isRunning()) {
            AutoBrightService.start(this);
        }
        sleepState = AutoBrightService.isSleeping(this);
        // v6.23：自动亮度总开关（两种算法共用，固定常驻）
        if (sw != null) {
            boolean on = AutoBrightService.isRunning();
            sw.setChecked(on);
            // v6.19.27：状态小字只留一行，详情看长按 / ⓘ
            Ui.setSwitchSub(sw, on ? "已开启" : "已关闭");
        }
        // 算法相关控件（切到阶梯算法时不存在 —— 判空）
        if (softRow != null) {
            boolean soft = AutoBrightService.isSoftEnabled(this);
            Ui.setRowSub(softRow, soft
                    ? getString(R.string.sub_soft_on_fmt, TuneActivity.fmt(AutoBrightService.softUpMs(this)),
                    TuneActivity.fmt(AutoBrightService.softDownMs(this)))
                    : getString(R.string.sub_sun_off));
        }
        if (rateRow != null) {
            // v6.19.9：采样时间
            Ui.setRowSub(rateRow, getString(R.string.sub_rate_fmt, AutoBrightService.onRateMs(this)));
        }
        if (holdRow != null) {
            boolean hOn = AutoBrightService.isHoldEnabled(this);
            Ui.setRowSub(holdRow, hOn
                    ? getString(R.string.sub_hold_on_fmt, AutoBrightService.holdBandPct(this))
                    : getString(R.string.sub_sun_off));
        }
        if (stableRow != null) {
            boolean stable = AutoBrightService.isStableEnabled(this);
            Ui.setRowSub(stableRow, stable
                    ? getString(R.string.sub_stable_on_fmt,
                    TuneActivity.fmt(AutoBrightService.stableUpMs(this)),
                    TuneActivity.fmt(AutoBrightService.stableDownMs(this)))
                    : getString(R.string.sub_sun_off));
        }
        if (sleepSw != null) {
            boolean sleepDim = AutoBrightService.isSleepDimEnabled(this);
            boolean sleepingNow = AutoBrightService.isSleepDimActive();
            sleepSw.setChecked(sleepDim);
            Ui.setSwitchSub(sleepSw, !sleepDim ? getString(R.string.sub_sleep_off)
                    : (sleepingNow ? getString(R.string.sub_sleep_active)
                    : getString(R.string.sub_sleep_ready)));
        }
        if (sunRow != null) {
            String sunSub = !AutoBrightService.isSunEnabled(this) ? getString(R.string.sub_sun_off)
                    : (AutoBrightService.isSunlight() ? getString(R.string.sub_sun_active)
                    : getString(R.string.sub_sun_ready_fmt,
                    Math.round(AutoBrightService.sunLux(this))));
            Ui.setRowSub(sunRow, sunSub);
        }
        if (preRow != null) {
            // v6.19.17：熄屏预调入口行的小字（二级页面里改，这里跟着动）
            if (!AutoBrightService.isPreEnabled(this)) {
                Ui.setRowSub(preRow, getString(R.string.sub_pre_off));
            } else if (AutoBrightService.isPreSnapEnabled(this)) {
                Ui.setRowSub(preRow, getString(R.string.sub_pre_row_snap_fmt,
                        AutoBrightService.preSeconds(this)));
            } else {
                Ui.setRowSub(preRow, getString(R.string.sub_pre_on_fmt,
                        AutoBrightService.preSeconds(this)));
            }
        }
        renderStatusText();
    }

    private void renderStatusText() {
        int min = AutoBrightService.minBrightness();
        int max = AutoBrightService.maxBrightness();
        int current = -1;
        try {
            current = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {
        }
        // v6.19.21：标尺随动改由 125ms 的 wheelFollow 来做（带 80ms 平滑动画）；
        // 这里不再 400ms 硬吸一次 —— 旧写法会在波轮滑行中把它一把拽到格子上（卡顿来源）。
        if (brightValue != null) {
            brightValue.setText(current > 0 ? brightPct(current) : "--");
        }

        // v6.9.2：全黑时读数就是 0，不能当成「没读数」（之前会误显示「暂无读数」，也看不到预计值）
        // v6.19.15：服务在跑时优先用服务的 200ms 读数，页面刷新更快也更跟手
        float sLux = AutoBrightService.lastLux();
        float luxNow = (AutoBrightService.isRunning() && sLux >= 0f)
                ? sLux : (lux >= 0 ? lux : sLux);
        boolean hasLux = luxNow >= 0;
        int off = hasLux ? Math.round(AutoBrightService.offsetAt(this, luxNow)) : 0;
        int floorNow = AutoBrightService.floorOf(this);
        if (floorRow != null) {
            Ui.setRowSub(floorRow, getString(R.string.sub_floor_fmt, floorNow));
        }
        int target = hasLux ? AutoBrightService.mapLux(luxNow, off, min, max, floorNow) : -1;
        // v6.9：睡眠调暗生效时，这里的「预计」也要跟着压暗，跟实际写入保持一致
        if (target > 0 && sleepState && AutoBrightService.isSleepDimEnabled(this)
                && hasLux && luxNow < AutoBrightService.SLEEP_DIM_LUX) {
            target = Math.max(floorNow, Math.round(target * AutoBrightService.SLEEP_DIM_FACTOR));
        }
        // v6.19.18：状态卡已撤（信息都在曲线图/各行小字里）；status 为 null 时这段自动跳过
        if (status != null) {
            String state = AutoBrightService.isRunning() ? "自动亮度已开启" : "自动亮度已关闭";
            if (AutoBrightService.isRunning() && AutoBrightService.isSunlight()) {
                state = state + " · 阳光屏满亮";
            }
            if (sleepState) {
                state = state + (AutoBrightService.isSleepDimActive()
                        ? " · 睡眠调暗中" : " · 睡眠模式");
            }
            StringBuilder sb = new StringBuilder();
            sb.append(state);
            sb.append('\n').append("环境光 ").append(hasLux
                    ? (Math.round(luxNow) + " lux" + (luxNow <= 1 ? "（全黑）" : "")) : "暂无读数")
                    .append(" · 偏移 ").append(off > 0 ? "+" : "").append(off);
            sb.append('\n').append("当前亮度 ").append(current > 0 ? String.valueOf(current) : "--");
            if (target > 0) {
                sb.append(" · 预计 ").append(target);
            }
            // v6.8.2：只有真的变了才刷新（拖动页面时不会因为每秒改文字而重新布局、掉帧）
            String text = sb.toString();
            if (!text.equals(status.getText() == null ? "" : status.getText().toString())) {
                status.setText(text);
            }
        }
        renderAodRow();     // v6.19.82：AOD 接管提示（策略 / AOD 是否正显示都会变）
        if (chart != null) {
            if (algo() == ALGO_LADDER) {
                // v6.19.32：阶梯曲线数据随设置实时刷新
                chart.setLadder(AutoBrightService.ladderEdges(this),
                        AutoBrightService.ladderVals(this),
                        AutoBrightService.ladHystPct(this) / 100f);
            }
            // v6.19.38：大/小变化区分阈值（量程 %）画到图上（绿线上下淡色带）；
            // v6.19.39：阶梯模式没有这个概念（按挡位距离判快慢），不画
            chart.setBigThreshold(algo() == ALGO_LADDER
                    ? -1 : AutoBrightService.softThPercent(this));
            float norm = hasLux ? AutoBrightService.normalize(luxNow) : -1f;
            if (Math.abs(norm - lastNorm) > 0.004f) {
                lastNorm = norm;
                chart.setCurrentLux(hasLux ? luxNow : -1f);   // v6.22.2：图表蓝线按 lux 定位
            }
            // v6.25.1：恒定亮度范围跟着刷新（仅传统算法有恒定亮度；阶梯算法不画）
            chart.setHoldBand(algo() == ALGO_TRADITIONAL && AutoBrightService.isHoldEnabled(this)
                    ? AutoBrightService.holdAnchor() : -1f, AutoBrightService.holdBandLux(this));
            updateChartIndicators();   // v6.19.14：免确认区 + 实际亮度
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_LIGHT && event.values.length > 0) {
            lux = event.values[0];
            renderStatusText();
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    /** 输出页：一行日志。 */
    private void logLine(String s) {
        if (logView == null) {
            return;
        }
        if (!logStarted) {
            logStarted = true;
            logView.setText("");
        }
        Ui.appendLog(logView, "· " + s);
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }


    // ---------------- v6.20：亮度算法切换 ----------------

    private int algo() {
        return AutoBrightService.algoOf(this);   // v6.19.32：算法存到服务侧（两种算法独立设置）
    }

    /** v6.23：自动亮度 = 两种算法共用的总开关（固定放在手动亮度下面）。 */
    private void buildMasterSwitch(LinearLayout box) {
        sw = Ui.switchRow(box, "bolt", Ui.AMBER, getString(R.string.ab_switch), null,
                getString(R.string.info_ab_switch), new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        if (checked) {
                            AutoBrightService.start(AutoBrightActivity.this);
                            logLine("自动亮度：已开启");
                        } else {
                            AutoBrightService.stop(AutoBrightActivity.this);
                            logLine("自动亮度：已关闭");
                        }
                        ui.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                render();
                            }
                        }, 600);
                    }
                });
    }

    /**
     * v6.19.9：采样时间（亮屏采光周期）——放在自动亮度总开关下面，两种算法共用。
     * 点开用刻度尺调（100~1000 毫秒，默认 200）；改完立刻按新周期重新注册光感。
     */
    private void buildRateRow(LinearLayout box) {
        rateRow = Ui.row(box, "timer", Ui.TEAL, getString(R.string.ab_rate_title),
                getString(R.string.sub_rate_fmt, AutoBrightService.onRateMs(this)),
                getString(R.string.info_ab_rate), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        RulerPicker.showMs(AutoBrightActivity.this,
                                getString(R.string.ab_rate_title),
                                AutoBrightService.ON_RATE_MIN_MS,
                                AutoBrightService.ON_RATE_MAX_MS, 100,
                                AutoBrightService.onRateMs(AutoBrightActivity.this),
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        AutoBrightService.setOnRateMs(AutoBrightActivity.this, value);
                                        if (done) {
                                            AutoBrightService.refresh(AutoBrightActivity.this);
                                        }
                                        render();
                                    }
                                });
                    }
                });
    }

    /** v6.23：亮度算法切换卡（传统算法 / 阶梯算法）。 */
    private void buildAlgoCard(LinearLayout box) {
        LinearLayout card = card(box);
        TextView title = new TextView(this);
        title.setText(getString(R.string.ab_algo_title));
        title.setTextColor(Theme.text(this));
        title.setTextSize(11f);
        title.setAlpha(0.85f);
        card.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(row, 6), 0, 0);
        algoChipTrad = modeChip(getString(R.string.ab_algo_trad));
        algoChipLadder = modeChip(getString(R.string.ab_algo_ladder));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        algoChipTrad.setLayoutParams(lp1);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = Ui.dp(row, 4);
        algoChipLadder.setLayoutParams(lp2);
        algoChipTrad.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAlgo(ALGO_TRADITIONAL);
            }
        });
        algoChipLadder.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setAlgo(ALGO_LADDER);
            }
        });
        row.addView(algoChipTrad);
        row.addView(algoChipLadder);
        card.addView(row);
        refreshAlgoChips();
    }

    private void refreshAlgoChips() {
        boolean trad = algo() == ALGO_TRADITIONAL;
        if (algoChipTrad != null) {
            algoChipTrad.setBackgroundResource(trad ? R.drawable.row_bg_primary : R.drawable.row_bg);
            algoChipTrad.setAlpha(trad ? 1f : 0.55f);
        }
        if (algoChipLadder != null) {
            algoChipLadder.setBackgroundResource(trad ? R.drawable.row_bg : R.drawable.row_bg_primary);
            algoChipLadder.setAlpha(trad ? 0.55f : 1f);
        }
    }

    private void setAlgo(int a) {
        if (algo() == a) {
            return;
        }
        AutoBrightService.setAlgo(this, a);
        logLine(a == ALGO_LADDER
                ? getString(R.string.ab_algo_ladder)
                : getString(R.string.ab_algo_trad));
        refreshAlgoChips();
        buildAlgoControls();
        AutoBrightService.refresh(this);   // v6.19.32：切换后立刻按新算法应用一次
        render();
    }

    /** 控制区随算法重建：传统 = 现有全部控制；阶梯 = 设计中的占位说明。 */
    private void buildAlgoControls() {
        if (ctrlBox == null) {
            return;
        }
        ctrlBox.removeAllViews();
        if (algo() == ALGO_LADDER) {
            buildLadderControls(ctrlBox);
        } else {
            buildTraditionalControls(ctrlBox);
        }
    }

    /** 阶梯算法（v6.19.32）：七挡曲线 + 独立的一套控制（缓冲 / 抗干扰 / 睡眠 / 阳光屏 / 熄屏预调 / 最低亮度）。 */
    private void buildLadderControls(LinearLayout box) {
        curveCard = card(box);
        buildLadderCurveEditor();
        softRow = Ui.row(box, "tune", Ui.CYAN, getString(R.string.ab_soft_title),
                getString(R.string.sub_soft_row), getString(R.string.ab_soft_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_SOFT);
                        startActivity(i);
                    }
                });
        stableRow = Ui.row(box, "security", Ui.INDIGO, getString(R.string.ab_stable_title),
                getString(R.string.sub_stable_row), getString(R.string.ab_stable_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_STABLE);
                        startActivity(i);
                    }
                });
        sunRow = Ui.row(box, "wb_sunny", Ui.YELLOW, getString(R.string.ab_sun_title),
                getString(R.string.sub_sun_row), getString(R.string.ab_sun_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(AutoBrightActivity.this, SunActivity.class));
                    }
                });
        sleepSw = Ui.switchRow(box, "brightness_2", Ui.INDIGO, getString(R.string.ab_sleep_title),
                null, getString(R.string.ab_sleep_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AutoBrightService.setSleepDimEnabled(AutoBrightActivity.this, checked);
                        AutoBrightService.refresh(AutoBrightActivity.this);
                        logLine(checked ? "睡眠调暗：开" : "睡眠调暗：关");
                    }
                });
        sleepSw.setChecked(AutoBrightService.isSleepDimEnabled(this));
        preRow = Ui.row(box, "visibility", Ui.TEAL, getString(R.string.ab_pre_title),
                getString(R.string.sub_pre_off), getString(R.string.ab_pre_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_PRE);
                        startActivity(i);
                    }
                });
        buildFloorCard(box);
    }

    /** v6.19.32：阶梯亮度曲线（只读预览；点图表进「阶梯挡位」编辑页）。 */
    private void buildLadderCurveEditor() {
        if (curveCard == null) {
            return;
        }
        curveCard.removeAllViews();
        addCardTitle(curveCard, R.string.ab_curve_card_title, R.string.help_ladder);
        chart = new CurveChartView(this);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(curveCard, 122));
        chlp.topMargin = Ui.dp(curveCard, 6);
        chart.setLayoutParams(chlp);
        chart.setBrightnessRange(AutoBrightService.minBrightness(),
                AutoBrightService.maxBrightness());
        chart.setMode(CurveChartView.MODE_LADDER);
        chart.setLadder(AutoBrightService.ladderEdges(this), AutoBrightService.ladderVals(this),
                AutoBrightService.ladHystPct(this) / 100f);
        curveCard.addView(chart);
        curveCard.setClickable(true);
        curveCard.setFocusable(true);
        curveCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(AutoBrightActivity.this, LadderActivity.class));
            }
        });
    }

    /** 传统算法：现有全部控制（自动亮度 / 缓冲 / 抗干扰 / 阳光屏 / 睡眠调暗 / 熄屏预调 / 手动 / 最低亮度 / 偏移曲线）。 */
    private void buildTraditionalControls(LinearLayout box) {
        // v6.23：亮度曲线跟随算法 —— 传统算法有自己的一张（放在算法卡下面第一块）
        curveCard = card(box);
        buildCurveEditor();

            // v6.23：亮度缓冲 / 抗干扰都改成二级页入口（开关 + 上升/下降数值在里面调）
        softRow = Ui.row(box, "tune", Ui.CYAN, getString(R.string.ab_soft_title),
                getString(R.string.sub_soft_row), getString(R.string.ab_soft_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_SOFT);
                        startActivity(i);
                    }
                });
        stableRow = Ui.row(box, "security", Ui.INDIGO, getString(R.string.ab_stable_title),
                getString(R.string.sub_stable_row), getString(R.string.ab_stable_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_STABLE);
                        startActivity(i);
                    }
                });
        // v6.20：阳光屏改成二级页面入口（开关 + 触发阈值自定义都在里面）
        sunRow = Ui.row(box, "wb_sunny", Ui.YELLOW, getString(R.string.ab_sun_title),
                getString(R.string.sub_sun_row), getString(R.string.ab_sun_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(AutoBrightActivity.this, SunActivity.class));
                    }
                });
        // v6.25：恒定亮度（二级页：开关 + 波动范围 ±lux）
        holdRow = Ui.row(box, "lock", Ui.AMBER, getString(R.string.ab_hold_title),
                getString(R.string.sub_hold_row), getString(R.string.ab_hold_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                        i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_HOLD);
                        startActivity(i);
                    }
                });
        sleepSw = Ui.switchRow(box, "brightness_2", Ui.INDIGO, getString(R.string.ab_sleep_title),
                    null, getString(R.string.ab_sleep_info),
                    new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                            AutoBrightService.setSleepDimEnabled(AutoBrightActivity.this, checked);
                            AutoBrightService.refresh(AutoBrightActivity.this);
                            logLine(checked ? "睡眠调暗：开" : "睡眠调暗：关");
                    }
                });
            sleepSw.setChecked(AutoBrightService.isSleepDimEnabled(this));
            // v6.19.17：熄屏预调改成标准二级页面入口（开关 / 间隔 / 熄屏立即采样都在里面）
            preRow = Ui.row(box, "visibility", Ui.TEAL, getString(R.string.ab_pre_title),
                    getString(R.string.sub_pre_off), getString(R.string.ab_pre_info),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Intent i = new Intent(AutoBrightActivity.this, TuneActivity.class);
                            i.putExtra(TuneActivity.EXTRA_MODE, TuneActivity.MODE_PRE);
                            startActivity(i);
                        }
                    });

            buildFloorCard(box);
    }

}
