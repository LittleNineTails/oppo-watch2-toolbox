package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AOD 二级页「显示效果」（v6.19.78）：亮度 + 防烧屏偏移 + 秒针。
 *
 * <p><b>防烧屏幅度改量程</b>：原来是 ±4 / ±8 / ±16 三个 chip，用户反馈「5PX 以上都太大了」，
 * 现在是 <b>0-5 px 的通栏标尺滑块</b>（{@link Ui#rulerSlider}，外观/手感与「自动亮度」的手动
 * 亮度卡逐项一致：plain 滚轮样式、每格 30dp、吸附 0.35、拨轮震动、右上角实时读数）。
 * {@code 0 px} = 完全不偏移 —— 与渲染端 {@code AodContentView.shift()} 里
 * {@code amplitude <= 0} 的分支逐字一致（scale=1、translationX/Y=0）。</p>
 *
 * <p>偏好的键名与默认值都没动；只在读数前把 4/8/16 时代落盘的越界值收敛到新上限，
 * 见 {@link AodSettingsActivity#shiftAmpUi}。</p>
 *
 * <p><b>v6.19.81 新增「子组件降白」</b>（{@link AodPrefs#P_SUB_DIM} + {@link AodPrefs#P_SUB_DIM_TIME}）：
 * 同一条 {@link Ui#rulerSlider}（0-100%、步进 5）+ 一个内嵌**实时预览** + 一个「连时间一起降白」开关。
 * 两条落盘约定都与防烧屏那块一致：<b>拖动中只改预览（零成本），松手吸附停稳才落盘</b>，落盘后调
 * {@link FaceView#subDimLive()} / {@link AodTemplateView#subDimLive()} 让正在显示的 AOD 立刻变
 * （两条渲染路径各一个注册表，都不需要重建 AodContentView）。</p>
 *
 * <p><b>v6.19.82 新增「AOD 亮度跟随 + 采样频率 + 与自动亮度的关系」</b>：
 * ① 自动档上限（1~255，默认 40）—— 原来写死在 {@link AodContentView#brightness()} 里；
 * ② 采样频率（<b>5/10/15/30/60 秒，默认 15</b>）—— AOD 显示期间按需单帧采光；
 * ③ 冲突策略三选一（{@link AodPrefs#P_POLICY}：AOD 优先 / 采样共用 / 各自独立）。
 * 三者改完都调 {@link AodContentView#brightLive()}，正在显示的 AOD 立刻跟着变（没有 AOD 时是空操作）。</p>
 */
public class AodDisplayActivity extends Activity {

    private TextView status, brightAuto, brightFixed;
    private SwitchView shiftSw, secondSw;
    private View fixedRow;
    private Ui.RulerSlider ampSlider;
    /** v6.19.82：自动档上限（1~255）+ 采样频率（5/10/15/30/60 秒）+ 冲突策略三个胶囊。 */
    private Ui.RulerSlider autoMaxSlider, sampleSlider;
    private TextView polFirst, polShared, polIndep;
    /** 子组件降白：强度标尺 + 时间开关（v6.19.81）。 */
    private Ui.RulerSlider subDimSlider;
    private SwitchView subTimeSw;
    /**
     * 内嵌实时预览：**按用户当前那条 AOD 路径**建（内置模板 / 视频表盘回退 → {@link AodTemplateView}，
     * 跟随表盘 → {@link FaceView}）。两条都为 null = 没有可预览的内容（拿不到表盘素材）。
     *
     * <p>为什么不是固定一只 FaceView：视频表盘回退**默认就生效**（{@link AodPrefs#isVideoFallback}），
     * 那种情况下用户的 AOD 其实是内置模板 —— 拿合成表盘去预览会预览出他没在看的画面。</p>
     */
    private FaceView subPreviewFace;
    private AodTemplateView subPreviewTpl;

    /** v6.19.83 离腕关闭：「当前佩戴状态」那一行的实时刷新（1 秒一次，仅在本页可见时跑）。 */
    private SwitchView offBodySw;
    private Ui.RulerSlider offBodyNSlider, offBodyGraceSlider;
    /** 心率突发间隔的五个挡位胶囊（30/60/120/300/600 秒）＋「当前挡位」那一行小字。 */
    private TextView[] obSecChips;
    private TextView obSecNow;
    private final android.os.Handler wearUi = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable wearUiTick = new Runnable() {
        @Override
        public void run() {
            try {
                render();                       // 只读偏好 + 读状态，零传感器成本
            } catch (Throwable ignored) {
            }
            wearUi.postDelayed(this, 1000);
        }
    };

    /**
     * v6.19.85 佩戴传感器测量台：按钮行 + 三行读数 + 计数/注册/文件三行小字。
     * 刷新复用上面那个 1 秒 {@link #wearUiTick}（{@link #render()} 每拍调一次），<b>不开新线程</b>。
     */
    private View probeRow;
    private TextView probeLlob, probePpg, probeHr, probeCount, probeReg, probeFile;

    /**
     * 「当前佩戴状态」这一行 —— 用户**不用 adb 就能验证**的唯一入口。
     * 三态与 {@link WearState} 一一对应；功能没开就明说"已关闭"，免得看起来像"未知"。
     *
     * <p>v6.19.86：判据只剩心率，所以状态后面挂的是这一拍的**心率判据摘要**
     * （{@link WearState#evidence()}）—— 四种取值正好对应四种诊断行。
     * v6.19.87：两个方向的样本门槛不对称（全 0 方向 1 个样本就够），所以"未佩戴"这一行
     * 不再要求 ≥3 个样本，而"未知"区分为「有 &gt;0 但样本不够」与「一个样本都没有」两种：</p>
     * <pre>
     *   当前：佩戴中 · HR=104              ← n&gt;=3 且有 &gt;0 的样本
     *   当前：未佩戴 · HR=0                ← n&gt;=1 且全为 0（全 0 方向门槛放宽到 1）
     *   当前：未知（按佩戴处理）· 样本不足 2/3   ← 有 &gt;0 但不足 3 个，按佩戴处理
     *   当前：未知（按佩戴处理）· 无样本     ← n==0，这一轮一个样本都没收到
     *   当前：未启用                        ← 开关关着
     * </pre>
     */
    private CharSequence wearLine() {
        try {
            if (!AodPrefs.isOffBody(this)) {
                return getString(R.string.aod_offbody_state_off);
            }
            int s = WearState.state();
            CharSequence stateText;
            if (s == WearState.WORN) {
                stateText = getString(R.string.aod_offbody_state_worn);
            } else if (s == WearState.NOT_WORN) {
                stateText = getString(R.string.aod_offbody_state_not);
            } else {
                stateText = getString(R.string.aod_offbody_state_unknown);
            }
            String ev = WearState.evidence();
            CharSequence evText;
            if (ev == null || ev.length() == 0) {
                evText = getString(R.string.aod_offbody_ev_none);
            } else if (ev.startsWith("n=")) {
                // WearState 只吐 ASCII 标记（n=2/3），译文在这里拼，日志里保持可 grep
                evText = getString(R.string.aod_offbody_ev_short_fmt, ev.substring(2));
            } else {
                evText = ev;
            }
            return stateText + " · " + evText;
        } catch (Throwable t) {
            return getString(R.string.aod_offbody_state_unknown);
        }
    }

    private void putBool(String k, boolean v) {
        getSharedPreferences("nsx", MODE_PRIVATE).edit().putBoolean(k, v).apply();
    }

    private void putInt(String k, int v) {
        getSharedPreferences("nsx", MODE_PRIVATE).edit().putInt(k, v).apply();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_display);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_display_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_display),
                getString(R.string.aod_display_info));
        status = Ui.statusCard(box);

        // ── 亮度（自动 / 固定 + 固定档位）─────────────────────────
        Ui.section(box, getString(R.string.aod_sec_bright));
        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        modes.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        brightAuto = Ui.chip(this, getString(R.string.aod_bright_auto));
        brightFixed = Ui.chip(this, getString(R.string.aod_bright_fixed));
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        c1.rightMargin = Ui.dp(this, 3);
        modes.addView(brightAuto, c1);
        modes.addView(brightFixed, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(modes);
        brightAuto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                putBool(AodPrefs.P_FIXED, false);
                AodContentView.brightLive();     // v6.19.82：立刻开始跟随（固定档本来不采样）
                render();
            }
        });
        brightFixed.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                putBool(AodPrefs.P_FIXED, true);
                AodContentView.brightLive();     // v6.19.82：立刻切到固定档，并停掉采样
                render();
            }
        });
        fixedRow = Ui.row(box, "brightness_high", Ui.AMBER, getString(R.string.aod_fixed_row),
                null, getString(R.string.aod_fixed_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        RulerPicker.show(AodDisplayActivity.this,
                                getString(R.string.aod_fixed_row), 1, 255, 5, 22f,
                                AodPrefs.level(AodDisplayActivity.this), 10,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        putInt(AodPrefs.P_LEVEL, value);
                                        if (done) {
                                            AodContentView.brightLive();   // 立刻按新档位重写
                                            render();
                                        }
                                    }
                                });
                    }
                });

        // v6.19.82 缺陷 2：自动档上限**可配**。
        // 改动前这里写死 40（`1 + round(pos * 39)`），而固定档允许到 255 ⇒
        // 自动档白天最亮也只有 15.7%，用户会觉得「自动档太暗 / 没反应」。
        autoMaxSlider = Ui.rulerSlider(box,
                getString(R.string.aod_auto_max_title),
                getString(R.string.aod_auto_max_info),
                " 档", 1, 255, 5, 6f,
                AodPrefs.autoMax(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        if (!done) {
                            return;         // 拖动中只更新读数，松手吸附停稳才落盘
                        }
                        AodPrefs.setAutoMax(AodDisplayActivity.this, value);
                        AodContentView.brightLive();    // AOD 正显示 ⇒ 立刻按新上限重算
                        render();
                    }
                });

        // v6.19.82 缺陷 3：采样频率档位（5/10/15/30/60 秒，默认 15）。
        // 非等距档位 ⇒ 走 Ui.rulerSliderSteps（外观/手感与上面那条完全一致，刻度按**下标**走）。
        sampleSlider = Ui.rulerSliderSteps(box,
                getString(R.string.aod_sample_title),
                getString(R.string.aod_sample_info),
                " 秒", AodPrefs.SAMPLE_SECS, 30f,
                AodPrefs.sampleSec(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        if (!done) {
                            return;
                        }
                        AodPrefs.setSampleSec(AodDisplayActivity.this, value);
                        if (AodPrefs.sharedSample(AodDisplayActivity.this)) {
                            // 「采样频率共用」：两边同一份参数 —— 改 AOD 这一条，熄屏预调也一起变
                            AutoBrightService.setPreSeconds(AodDisplayActivity.this, value);
                        }
                        AodContentView.brightLive();    // 立刻按新间隔重排采样
                        render();
                    }
                });

        // ── 与自动亮度的关系（v6.19.82）：用户原话里的二选一 + 不推荐的第三条 ──
        Ui.section(box, getString(R.string.aod_sec_policy));
        LinearLayout policies = new LinearLayout(this);
        policies.setOrientation(LinearLayout.HORIZONTAL);
        policies.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        polFirst = Ui.chip(this, getString(R.string.aod_pol_first));
        polShared = Ui.chip(this, getString(R.string.aod_pol_shared));
        polIndep = Ui.chip(this, getString(R.string.aod_pol_indep));
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p1.rightMargin = Ui.dp(this, 3);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p2.rightMargin = Ui.dp(this, 3);
        policies.addView(polFirst, p1);
        policies.addView(polShared, p2);
        policies.addView(polIndep, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(policies);
        polFirst.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AodPrefs.setAodPolicy(AodDisplayActivity.this, AodPrefs.POL_AOD_FIRST);
                AodContentView.brightLive();
                render();
            }
        });
        polShared.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AodPrefs.setAodPolicy(AodDisplayActivity.this, AodPrefs.POL_SHARED);
                AodContentView.brightLive();
                render();
            }
        });
        polIndep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AodPrefs.setAodPolicy(AodDisplayActivity.this, AodPrefs.POL_INDEPENDENT);
                AodContentView.brightLive();
                render();
            }
        });
        TextView polInfo = new TextView(this);
        polInfo.setText(getString(R.string.aod_pol_info));
        polInfo.setTextSize(10.5f);
        polInfo.setTextColor(Theme.textDim(this));
        polInfo.setIncludeFontPadding(false);
        Ui.card(box).addView(polInfo);

        // ── 防烧屏偏移（开关 + 0-5 px 标尺滑块）────────────────────
        Ui.section(box, getString(R.string.aod_shift_title));
        shiftSw = Ui.switchRow(box, "swap_horiz", Ui.CYAN, getString(R.string.aod_shift_title),
                null, getString(R.string.aod_shift_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        putBool(AodPrefs.P_SHIFT, checked);
                        // 立刻重画：防烧屏的缩放/偏移是画上去才看得见的（原行为）
                        AodScreenActivity.refreshIfVisible(AodDisplayActivity.this);
                        render();
                    }
                });
        ampSlider = Ui.rulerSlider(box,
                getString(R.string.aod_shift_amp_title),
                getString(R.string.aod_shift_amp_info),
                " px", 0, AodSettingsActivity.SHIFT_AMP_MAX, 1, 30f,
                AodSettingsActivity.shiftAmpUi(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        if (!done) {
                            return;         // 拖动中只更新读数（助手已做），松手吸附停稳才落盘
                        }
                        putInt(AodPrefs.P_SHIFT_AMP, value);
                        AodScreenActivity.refreshIfVisible(AodDisplayActivity.this);
                        render();
                    }
                });

        // ── 子组件降白（防烧屏）：强度标尺 + 内嵌实时预览 + 时间层开关 ──────
        Ui.section(box, getString(R.string.aod_sub_dim_title));
        LinearLayout pvCard = Ui.card(box);
        TextView pvCap = new TextView(this);
        pvCap.setText(getString(R.string.aod_sub_dim_preview));
        pvCap.setTextSize(10.5f);
        pvCap.setTextColor(Theme.textDim(this));
        pvCap.setIncludeFontPadding(false);
        pvCard.addView(pvCap);
        FrameLayout pvBox = new FrameLayout(this);
        LinearLayout.LayoutParams pvlp = new LinearLayout.LayoutParams(
                Ui.dp(this, 126), Ui.dp(this, 150));
        pvlp.gravity = Gravity.CENTER_HORIZONTAL;
        pvlp.topMargin = Ui.dp(this, 4);
        pvBox.setLayoutParams(pvlp);
        pvCard.addView(pvBox);
        buildSubPreview(pvBox);             // 按用户当前 AOD 路径建（拿不到素材就什么都不加）
        subDimSlider = Ui.rulerSlider(box,
                getString(R.string.aod_sub_dim_amp_title),
                getString(R.string.aod_sub_dim_info),
                "%", 0, 100, 5, 20f,
                AodPrefs.subDim(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        subPreviewPercent(value);       // 拖动中：只改内嵌预览（改一个系数 + invalidate）
                        if (!done) {
                            return;         // 松手吸附停稳才落盘（与防烧屏那块同一约定）
                        }
                        AodPrefs.setSubDim(AodDisplayActivity.this, value);
                        FaceView.subDimLive();              // AOD 正显示 ⇒ 立刻变（两条路径各一个注册表）
                        AodTemplateView.subDimLive();       // 内置模板 / 视频表盘回退那条
                        render();
                    }
                });
        subTimeSw = Ui.switchRow(box, "brightness_low", Ui.AMBER,
                getString(R.string.aod_sub_dim_time_title), null,
                getString(R.string.aod_sub_dim_time_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setSubDimTime(AodDisplayActivity.this, checked);
                        subPreviewTime(checked);            // 内嵌预览立刻反映
                        FaceView.subDimLive();              // 正在显示的 AOD 立刻变
                        AodTemplateView.subDimLive();
                        render();
                    }
                });

        // ── 离腕关闭 AOD（v6.19.83，v6.19.86 判据换成心率）─────────────
        // 需求：只在佩戴时显示 AOD。判定状态机在 WearState（TAG = NsxWear），这里只管三件事：
        // ① 开关 + 心率突发间隔（挡位）+ 连续次数 + 宽限期；② **把当前佩戴状态与判据实时显示出来**
        // （不用 adb 也能验证 —— 这一行就是验收入口）；③ 开着就把判定模块拉起来。
        Ui.section(box, getString(R.string.aod_offbody_title));
        offBodySw = Ui.switchRow(box, "visibility", Ui.CYAN,
                getString(R.string.aod_offbody_title), wearLine(),
                getString(R.string.aod_offbody_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setOffBody(AodDisplayActivity.this, checked);
                        WearState.sync(AodDisplayActivity.this);   // 开=起传感器；关=全部放掉
                        render();
                    }
                });
        // ── 心率突发间隔（挡位胶囊，照「熄屏预调」那组 chips 的做法）──────
        // 判据已换成心率（唯一判据），所以这里不再有「判定源」选择器：
        // 留着 auto/llob/ppg/heart 四个 chip 只会让用户以为切了有用。
        Ui.section(box, getString(R.string.aod_offbody_sec_title));
        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        obSecChips = new TextView[AodPrefs.OB_SECS.length];
        for (int i = 0; i < AodPrefs.OB_SECS.length; i++) {
            final int sec = AodPrefs.OB_SECS[i];
            TextView chip = Ui.chip(this, getString(R.string.aod_offbody_sec_fmt, sec));
            chip.setTextSize(10f);              // 五列并排，字号比两列的小一号
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < AodPrefs.OB_SECS.length - 1) {
                clp.rightMargin = Ui.dp(this, 3);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AodPrefs.setOffBodySec(AodDisplayActivity.this, sec);
                    WearState.stop();           // 周期变了：把本轮突发整体放掉，按新挡位重排
                    WearState.sync(AodDisplayActivity.this);
                    render();
                }
            });
            obSecChips[i] = chip;
            secRow.addView(chip);
        }
        box.addView(secRow);
        // 「当前挡位」+ 代价说明（每次突发真吃 6 秒 ⇒ 占空比 = 6 / 间隔）
        obSecNow = new TextView(this);
        obSecNow.setTextColor(Theme.textDim(this));
        obSecNow.setTextSize(9.5f);
        obSecNow.setLineSpacing(Ui.dp(this, 1), 1f);
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nowLp.topMargin = Ui.dp(this, 4);
        obSecNow.setLayoutParams(nowLp);
        box.addView(obSecNow);
        offBodyNSlider = Ui.rulerSlider(box,
                getString(R.string.aod_offbody_n_title),
                getString(R.string.aod_offbody_n_info),
                " ×", AodPrefs.OB_N_MIN, AodPrefs.OB_N_MAX, 1, 30f,
                AodPrefs.offBodyN(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        if (!done) {
                            return;         // 松手吸附停稳才落盘（与上面几条同一约定）
                        }
                        AodPrefs.setOffBodyN(AodDisplayActivity.this, value);
                        render();
                    }
                });
        offBodyGraceSlider = Ui.rulerSlider(box,
                getString(R.string.aod_offbody_grace_title),
                getString(R.string.aod_offbody_grace_info),
                " 秒", 0, AodPrefs.OB_GRACE_MAX, 5, 20f,
                AodPrefs.offBodyGrace(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int value, boolean done) {
                        if (!done) {
                            return;
                        }
                        AodPrefs.setOffBodyGrace(AodDisplayActivity.this, value);
                        render();
                    }
                });

        // ── 秒针 ──────────────────────────────────────────────
        Ui.section(box, getString(R.string.aod_second));
        secondSw = Ui.switchRow(box, "timer", Ui.PURPLE, getString(R.string.aod_second), null,
                getString(R.string.aod_second_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        putBool(AodPrefs.P_SECOND, checked);
                        AodScreenActivity.refreshIfVisible(AodDisplayActivity.this);   // 立刻生效
                        render();
                    }
                });

        // ── 佩戴传感器测量（v6.19.85，v6.19.86 挪到页面最下面）──────────────
        // 它是唯一的真机自检手段，但**不是功能项**：挡在亮度/离腕/秒针中间只会让人以为要调它。
        // 所以放在最后一个 section，文案里也写明「仅供排查」。
        // 真机结论（2026-10 两次 60 秒测量）：LLOB(34) 注册成功但一帧都不推；PPG_WEAR(69634)
        // 戴着 avg≈4.64M / 波动 13.8 万、摘下 avg≈4.08M / 波动 601 万；HEART_RATE 戴着 100+、
        // 摘下恰好 0 —— 判据就定在心率上（见 WearState）。这张卡只用来复核这三条。
        // 判定逻辑一行不参与：测量在 WearState.Probe 里，与 vote()/finishBurst() 零耦合。
        Ui.section(box, getString(R.string.wear_probe_title));
        LinearLayout probeCard = Ui.card(box);
        TextView probeGuide = new TextView(this);
        probeGuide.setText(getString(R.string.wear_probe_guide));
        probeGuide.setTextColor(Theme.textDim(this));
        probeGuide.setTextSize(9.5f);
        probeGuide.setLineSpacing(Ui.dp(this, 1), 1f);
        probeCard.addView(probeGuide);
        probeRow = Ui.primary(probeCard, "visibility", Ui.CYAN,
                getString(R.string.wear_probe_btn_start), getString(R.string.wear_probe_state_idle),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            if (WearState.Probe.running()) {
                                WearState.Probe.stop();          // 提前结束也要收尾落盘
                            } else {
                                WearState.Probe.start(AodDisplayActivity.this);
                            }
                        } catch (Throwable ignored) {
                        }
                        render();
                    }
                });
        probeLlob = probeLine(probeCard);
        probePpg = probeLine(probeCard);
        probeHr = probeLine(probeCard);
        probeCount = probeLine(probeCard);
        probeReg = probeLine(probeCard);
        probeFile = probeLine(probeCard);

        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        WearState.sync(this);               // 功能开着就把判定拉起来（设置页要看真实状态）
        wearUi.removeCallbacks(wearUiTick);
        wearUi.post(wearUiTick);            // 「当前佩戴状态」每秒刷新
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        wearUi.removeCallbacks(wearUiTick); // 离开页面就停刷新（判定本身照常跑在后台）
    }

    /**
     * 建内嵌实时预览 —— **按用户当前那条 AOD 路径**（与 {@code AodContentView.build()} 同一个判据）：
     * 内置模板 / 视频表盘回退 → {@link AodTemplateView}，跟随表盘 → {@link FaceView}。
     *
     * <p>拿不到表盘素材（{@code FaceView.load()} 失败）时**什么都不加**：宁可空着，也不放一张假的画面。</p>
     */
    private void buildSubPreview(FrameLayout box) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (AodPrefs.isTemplate(this) || (AodPrefs.isVideoFallback(this)
                && FacePlan.isVideoFace(this, FaceArt.currentPkg(this)))) {
            AodTemplateView t = new AodTemplateView(this, AodPrefs.template(this));
            box.addView(t, lp);
            subPreviewTpl = t;
            return;
        }
        FaceView f = new FaceView(this);
        if (!f.load()) {
            return;
        }
        box.addView(f, lp);
        subPreviewFace = f;
    }

    /** 拖动中的预览：只改内嵌视图的系数（两条路径的方法同名）。 */
    private void subPreviewPercent(int percent) {
        if (subPreviewFace != null) {
            subPreviewFace.setSubDimPercent(percent);
        }
        if (subPreviewTpl != null) {
            subPreviewTpl.setSubDimPercent(percent);
        }
    }

    /** 时间层开关的预览（不落盘；落盘在开关的监听里）。 */
    private void subPreviewTime(boolean on) {
        if (subPreviewFace != null) {
            subPreviewFace.setSubDimTime(on);
        }
        if (subPreviewTpl != null) {
            subPreviewTpl.setSubDimTime(on);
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

    private void render() {
        boolean fixed = AodPrefs.isFixed(this);
        boolean shift = AodPrefs.isShift(this);
        boolean sec = AodPrefs.isSecond(this);
        int amp = AodSettingsActivity.shiftAmpUi(this);
        int sd = AodPrefs.subDim(this);
        boolean sdt = AodPrefs.isSubDimTime(this);
        int autoMax = AodPrefs.autoMax(this);
        int sampleSec = effectiveSampleSec();
        String policy = AodPrefs.aodPolicy(this);
        boolean shared = AodPrefs.POL_SHARED.equals(policy);
        boolean follow = AodPrefs.follow(this);

        Ui.chipState(brightAuto, !fixed);
        Ui.chipState(brightFixed, fixed);
        if (fixedRow != null) {
            fixedRow.setAlpha(fixed ? 1f : 0.45f);
            Ui.setRowSub(fixedRow, String.valueOf(AodPrefs.level(this)));
        }
        // 自动档上限：固定档时用不上 → 与「亮度档位」行对称地压暗
        if (autoMaxSlider != null) {
            if (!autoMaxSlider.ruler.isBusy() && autoMaxSlider.value() != autoMax) {
                autoMaxSlider.setValue(autoMax);
            }
            setCardAlpha(autoMaxSlider, fixed ? 0.45f : 1f);
        }
        // 采样频率：固定档（亮度是常数）与「各自独立」档都不采样 → 压暗
        if (sampleSlider != null) {
            if (!sampleSlider.ruler.isBusy() && sampleSlider.value() != sampleSec) {
                sampleSlider.setValue(sampleSec);
            }
            setCardAlpha(sampleSlider, follow && !fixed ? 1f : 0.45f);
        }
        Ui.chipState(polFirst, AodPrefs.POL_AOD_FIRST.equals(policy));
        Ui.chipState(polShared, shared);
        Ui.chipState(polIndep, !follow);
        if (shiftSw != null) {
            shiftSw.setChecked(shift);
            Ui.setSwitchSub(shiftSw, getString(R.string.aod_shift_sub_fmt, amp) + " px");
        }
        // 拖动中不回头改滑块（否则会和手指抢），只在外部值确实不一致时同步
        if (ampSlider != null && !ampSlider.ruler.isBusy() && ampSlider.value() != amp) {
            ampSlider.setValue(amp);
        }
        if (secondSw != null) {
            secondSw.setChecked(sec);
            Ui.setSwitchSub(secondSw, getString(sec
                    ? R.string.aod_second_on : R.string.aod_second_off));
        }
        // 子组件降白：滑块同样「拖动中不回头改」（否则会和手指抢）
        if (subDimSlider != null && !subDimSlider.ruler.isBusy() && subDimSlider.value() != sd) {
            subDimSlider.setValue(sd);
        }
        if (subTimeSw != null) {
            subTimeSw.setChecked(sdt);
            Ui.setSwitchSub(subTimeSw, getString(sdt
                    ? R.string.aod_sub_dim_time_on : R.string.aod_sub_dim_time_off));
        }
        // 内嵌预览始终反映**已落盘**的值（拖动中由回调直接推给预览，不走这里）
        subPreviewPercent(sd);
        subPreviewTime(sdt);
        // 离腕关闭：开关状态 + 间隔挡位胶囊 + 两条滑块 + 「当前佩戴状态」实时小字
        boolean ob = AodPrefs.isOffBody(this);
        int obSec = AodPrefs.offBodySec(this);
        int obN = AodPrefs.offBodyN(this);
        int obGrace = AodPrefs.offBodyGrace(this);
        if (offBodySw != null) {
            if (offBodySw.isChecked() != ob) {
                offBodySw.setChecked(ob);
            }
            Ui.setSwitchSub(offBodySw, wearLine());
        }
        if (obSecChips != null) {
            for (int i = 0; i < obSecChips.length && i < AodPrefs.OB_SECS.length; i++) {
                Ui.chipState(obSecChips[i], AodPrefs.OB_SECS[i] == obSec);
                // 功能关着时挡位仍可点（改的是下次生效的值），但压暗表示"现在没用上"
                obSecChips[i].setAlpha(ob ? (AodPrefs.OB_SECS[i] == obSec ? 1f : 0.6f) : 0.35f);
            }
        }
        if (obSecNow != null) {
            // 「每次突发真吃 6 秒」这个代价必须写出来：占空比 = 6 / 间隔
            obSecNow.setText(getString(R.string.aod_offbody_sec_now_fmt,
                    obSec, Math.round(600f / obSec)));
        }
        if (offBodyNSlider != null) {
            if (!offBodyNSlider.ruler.isBusy() && offBodyNSlider.value() != obN) {
                offBodyNSlider.setValue(obN);
            }
            setCardAlpha(offBodyNSlider, ob ? 1f : 0.45f);
        }
        if (offBodyGraceSlider != null) {
            if (!offBodyGraceSlider.ruler.isBusy() && offBodyGraceSlider.value() != obGrace) {
                offBodyGraceSlider.setValue(obGrace);
            }
            setCardAlpha(offBodyGraceSlider, ob ? 1f : 0.45f);
        }
        if (status != null) {
            // 采样那一行：共用档说的是「熄屏预调那一份」；固定档不采样，就不占一行
            String sampleLine = shared
                    ? getString(R.string.aod_sample_shared_fmt, sampleSec)
                    : (fixed ? "" : getString(R.string.aod_status_ext_fmt, autoMax, sampleSec));
            status.setText(getString(R.string.aod_sec_bright) + " · "
                    + getString(fixed ? R.string.aod_bright_fixed : R.string.aod_bright_auto)
                    + (fixed ? " " + AodPrefs.level(this) : "")
                    + (sampleLine.length() == 0 ? "" : "\n" + sampleLine)
                    + "\n" + getString(R.string.aod_status_pol_fmt, getString(policyName(policy)))
                    + "\n" + getString(R.string.aod_shift_title) + " · "
                    + (shift ? getString(R.string.aod_shift_sub_fmt, amp) + " px"
                    : getString(R.string.sub_sun_off))
                    + "\n" + getString(R.string.aod_second) + " · "
                    + getString(sec ? R.string.sub_tune_on : R.string.sub_sun_off)
                    + "\n" + getString(R.string.aod_sub_dim_title) + " · " + sd + "%"
                    + (sdt ? " + " + getString(R.string.aod_sub_dim_time_title)
                    : " (" + getString(R.string.aod_sub_dim_time_short_off) + ")")
                    // v6.19.83：离腕关闭这一行在状态卡里也留一份 —— 用户常见的入口是顶部那张卡
                    + "\n" + getString(R.string.aod_offbody_title) + " · "
                    + (ob ? wearLine() + " · " + obN + "×/" + obGrace + "s"
                    : getString(R.string.aod_offbody_state_off)));
        }
        renderProbe();                      // 同一拍里顺手刷测量卡（只在跑的时候数字才变）
    }

    /**
     * 测量卡的四种状态 + 三行实时读数。**跟着本页 1 秒节拍刷新**
     * （{@link #wearUiTick} → {@link #render()} → 这里），不订阅传感器、不开线程：
     * 读数全部来自 {@link WearState.Probe} 里那几个 volatile 字段。
     *
     * <p>四种状态文案：<b>未开始</b> / <b>测量中 · 剩 N 秒</b> / <b>已完成 · LLOB N 帧 / PPG N 帧 /
     * HR N 样本</b> / <b>失败：&lt;原因&gt;</b>（拿不到 SensorManager、三个注册全被拒、start 抛异常）。
     * 按钮文字在「开始 60 秒测量」与「停止测量（剩 N 秒）」之间切换。</p>
     */
    private void renderProbe() {
        try {
            if (probeRow == null) {
                return;
            }
            boolean running = WearState.Probe.running();
            boolean ran = running || WearState.Probe.finished();
            int left = WearState.Probe.remainSec();
            String fail = WearState.Probe.fail();
            CharSequence state;
            if (running) {
                state = getString(R.string.wear_probe_state_run_fmt, left);
            } else if (fail.length() > 0) {
                state = getString(R.string.wear_probe_state_fail_fmt, fail);
            } else if (WearState.Probe.finished()) {
                state = getString(R.string.wear_probe_state_done_fmt,
                        WearState.Probe.llobFrames(), WearState.Probe.ppgFrames(),
                        WearState.Probe.hrSamples());
            } else {
                state = getString(R.string.wear_probe_state_idle);
            }
            Ui.setRowText(probeRow, getString(running
                    ? R.string.wear_probe_btn_stop_fmt : R.string.wear_probe_btn_start, left), state);
            setIfChanged(probeLlob, getString(R.string.wear_probe_llob_fmt,
                    orNone(WearState.Probe.llobText(), R.string.wear_probe_none_llob)));
            setIfChanged(probePpg, getString(R.string.wear_probe_ppg_fmt,
                    orNone(WearState.Probe.ppgText(), R.string.wear_probe_none_ppg)));
            setIfChanged(probeHr, getString(R.string.wear_probe_hr_fmt,
                    orNone(WearState.Probe.hrText(), R.string.wear_probe_none_hr)));
            setIfChanged(probeCount, getString(R.string.wear_probe_count_fmt,
                    WearState.Probe.llobFrames(), WearState.Probe.ppgFrames(),
                    WearState.Probe.hrSamples()));
            setIfChanged(probeReg, getString(R.string.wear_probe_reg_fmt, WearState.Probe.regText()));
            setIfChanged(probeFile, ran && !WearState.Probe.fileOk()
                    ? getString(R.string.wear_probe_file_fail)
                    : getString(R.string.wear_probe_file_fmt, WearState.Probe.PATH));
        } catch (Throwable ignored) {
        }
    }

    /** 空串 → 「无帧 / 无数据 / 无样本」（还没收到过任何帧时显示）。 */
    private String orNone(String value, int noneRes) {
        return value == null || value.length() == 0 ? getString(noneRes) : value;
    }

    /** 每秒刷新时内容没变就不 setText（否则整页反复重新布局，滑动会卡 —— 与 {@link Ui#setRowSub} 同一约定）。 */
    private void setIfChanged(TextView tv, CharSequence text) {
        if (tv == null) {
            return;
        }
        if (text.equals(tv.getText())) {
            return;
        }
        tv.setText(text);
    }

    /** 测量卡里的一行小字（读数 / 计数 / 注册返回值 / 文件）。 */
    private TextView probeLine(LinearLayout card) {
        TextView tv = new TextView(this);
        tv.setTextColor(Theme.text(this));
        tv.setTextSize(10.5f);
        tv.setLineSpacing(Ui.dp(this, 1), 1f);
        card.addView(tv);
        return tv;
    }

    /**
     * 页面上显示的采样间隔：共用档显示的是**熄屏预调那一份**（两边本来就是同一个值），
     * 其余档显示 AOD 自己那一档。
     */
    private int effectiveSampleSec() {
        if (AodPrefs.sharedSample(this)) {
            return AutoBrightService.preSeconds(this);
        }
        return AodPrefs.sampleSec(this);
    }

    private int policyName(String policy) {
        if (AodPrefs.POL_SHARED.equals(policy)) {
            return R.string.aod_pol_shared;
        }
        if (AodPrefs.POL_INDEPENDENT.equals(policy)) {
            return R.string.aod_pol_indep;
        }
        return R.string.aod_pol_first;
    }

    /** 把刻度尺那张卡整体压暗 —— 该控件在当前设置下用不上（与「亮度档位」行的处理对称）。 */
    private void setCardAlpha(Ui.RulerSlider slider, float alpha) {
        ViewParent p = slider.ruler.getParent();
        if (p instanceof View) {
            ((View) p).setAlpha(alpha);
        }
    }
}
