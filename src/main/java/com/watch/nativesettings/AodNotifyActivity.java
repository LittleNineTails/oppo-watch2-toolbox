package com.watch.nativesettings;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AOD 二级页「通知」：两件事。
 *
 * <p><b>① 通知转发（v6.19.80，本页新增）</b> —— 授权、10 个 {@code nf_*} 开关、
 * 「最近通知」收件箱、「推送过的应用」名单、「全部应用」三态开关。
 * 裁决与存储全在 {@link NfPolicy}，监听侧全在 {@link NsxNotificationService}，本页只做界面。</p>
 *
 * <p><b>② 通知后自动回 AOD（v6.19.79，上一轮）</b> —— 8 个 {@code aodn_*} 开关，
 * 实现落在 {@link NsxAccessibilityService}（判据 + 恢复序列）与 {@link AodOverlay#reassertTop()}。
 * 这一段从字段到渲染逐项未动，只在方法层面让出了状态卡的第一、二行。</p>
 *
 * <h3>为什么"转发"的出口是本页的列表</h3>
 * <p>本机 SystemUI 只放行硬编码白名单里的包名，连本应用自己发的通知都进不了通知栏
 * （真机实测 {@code onNotificationPosted return, pkgName:android}）⇒ 出口只能是本应用自己的收件箱。
 * 本页「最近通知」就是那个收件箱；它同时是「通知后自动回 AOD」路线 A（{@code aodn_src=notif}）的数据源
 * （接入点 {@link NsxNotificationService#setSink} / {@link NsxNotificationService#lastAtElapsed()}）。</p>
 *
 * <h3>压暗的边界（有意为之，写在代码里免得后人当成漏了）</h3>
 * <p>{@code nf_on} 关掉时，转发相关的<b>设置项与两个列表</b>压暗且不可点（照抄其它页
 * {@code setAlpha(0.45f)} 的做法）；两处故意不压：①最上面的「通知使用权」行 —— 先授权再开总开关
 * 才是正常顺序；②「全部应用」列表 —— 它是配置项，允许用户先把名单设好再打开总开关。</p>
 *
 * <h3>三态开关怎么用一个开关表达</h3>
 * <p>开 = 明确允许，关 = 明确禁止；第三态「未设置」用<b>长按</b>回到（状态字会写出未设置时的默认结果）。
 * 这样每个应用只有一个开关（用户要的就是它），三态一个不少。</p>
 */
public class AodNotifyActivity extends Activity {

    private static final String TAG = "NativeSettings";

    // ==================== ② 通知后自动回 AOD（v6.19.79，字段未动）====================

    private TextView status;
    private SwitchView onSw, alertSw, vibSw, awakeSw;
    private View a11yRow;
    private Ui.RulerSlider delaySlider;
    private TextView[] actionChips, retryChips, srcChips;

    // ==================== ① 通知转发（v6.19.80）====================

    private View nfGrantRow, nfNoBodyWarn;
    private SwitchView nfOnSw, nfDefaultSw, nfAutoAddSw, nfShowSysSw, nfShowSilentSw,
            nfOngoingSw, nfOwnSw, nfNoBodySw;
    private TextView[] nfGrantChips, nfMaxChips, nfFilterChips;
    private LinearLayout nfRecentBox, nfSeenBox, nfAppsBox;
    private TextView nfRecentTitle, nfSeenTitle, nfAppsTitle;

    /**
     * {@code nf_on} 关掉时要压暗 + 不可点的行/区。
     *
     * <p>⚠️ 胶囊<b>不</b>放进来：{@link Ui#chipState} 自己就在写 alpha（1f / 0.6f），
     * 两处各写一次必然互相覆盖 —— 胶囊统一由 {@link #chipOn2} 处理。</p>
     */
    private final List<View> nfGated = new ArrayList<View>();
    /** 收件箱上次渲染用的原始串（内容没变就不重建，防每次 render 抖动）。 */
    private String recentKey;
    /** 名单上次渲染用的内容指纹。 */
    private String seenKey;

    private static class NfAppItem {
        String pkg;
        String label;
        boolean system;
        Drawable icon;
    }

    private static class NfAppRow {
        String pkg;
        SwitchView sw;
        TextView sub;
    }

    private final List<NfAppItem> appItems = new ArrayList<NfAppItem>();
    private final List<NfAppRow> appRows = new ArrayList<NfAppRow>();
    private boolean appsLoaded, appsLoading;
    private String appsBuildKey;
    /** 0 全部 / 1 已允许 / 2 已禁止（「全部应用」的三态筛选，做法同 AppManagerActivity 的筛选胶囊）。 */
    private int nfFilter;

    // ==================== 生命周期 ====================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_notify);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_notify_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_notify),
                getString(R.string.aod_notify_info));
        status = Ui.statusCard(box);

        buildForward(box);          // ① 通知转发（本页新增）

        // ==================== ② 通知后自动回 AOD（上一轮，逐项未动）====================

        // 依赖项：无障碍服务。它是"看出 AOD 上面盖着谁"的唯一来源
        Ui.section(box, getString(R.string.aodn_a11y_title));
        a11yRow = Ui.row(box, "verified_user", Ui.TEAL, getString(R.string.aodn_a11y_title),
                null, getString(R.string.aodn_a11y_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        KeepAlive.openAccessibilitySettings(AodNotifyActivity.this);
                    }
                });

        // 核心：开关 + 延迟刻度尺 + 恢复动作
        Ui.section(box, getString(R.string.aodn_on));
        onSw = Ui.switchRow(box, "visibility", Ui.CYAN, getString(R.string.aodn_on), null,
                getString(R.string.aodn_on_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNotifyReturn(AodNotifyActivity.this, checked);
                        render();
                    }
                });
        delaySlider = Ui.rulerSlider(box,
                getString(R.string.aodn_delay_title),
                getString(R.string.aodn_delay_info),
                " s", 0, AodPrefs.NOTIFY_DELAYS.length - 1, 1, 34f,
                AodPrefs.notifyDelayIndex(this),
                new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int index, boolean done) {
                        // 刻度是 6 个离散档（2/3/5/10/15/30 秒），读数按秒显示（助手只认识刻度下标）
                        int sec = secAt(index);
                        if (delaySlider != null) {
                            delaySlider.readout.setText(sec + " s");
                        }
                        if (!done) {
                            return;             // 拖动中只更新读数，松手吸附停稳才落盘
                        }
                        AodPrefs.setNotifyDelay(AodNotifyActivity.this, sec);
                        render();
                    }
                });
        actionChips = chipRow(box,
                new String[]{getString(R.string.aodn_action_top),
                        getString(R.string.aodn_action_top_back),
                        getString(R.string.aodn_action_top_back_home)},
                new View.OnClickListener[]{pickAction(AodPrefs.N_ACT_TOP),
                        pickAction(AodPrefs.N_ACT_TOP_BACK),
                        pickAction(AodPrefs.N_ACT_TOP_BACK_HOME)});

        // 重要提醒白名单（默认开：闹钟/倒计时/来电/通话中/微信通话 在顶层时直接放弃）
        Ui.section(box, getString(R.string.aodn_keep_alerts));
        alertSw = Ui.switchRow(box, "security", Ui.AMBER, getString(R.string.aodn_keep_alerts),
                null, getString(R.string.aodn_keep_alerts_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setKeepAlerts(AodNotifyActivity.this, checked);
                        render();
                    }
                });

        // 重试上限 + 震动提示
        Ui.section(box, getString(R.string.aodn_retry_title));
        retryChips = chipRow(box,
                new String[]{"0", "1", "2", "3"},
                new View.OnClickListener[]{pickRetry(0), pickRetry(1), pickRetry(2), pickRetry(3)});
        vibSw = Ui.switchRow(box, "bolt", Ui.PURPLE, getString(R.string.aodn_vibrate), null,
                getString(R.string.aodn_vibrate_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNotifyVibrate(AodNotifyActivity.this, checked);
                        render();
                    }
                });

        // 触发来源（默认「窗口」：零新权限）
        Ui.section(box, getString(R.string.aodn_src_title));
        srcChips = chipRow(box,
                new String[]{getString(R.string.aodn_src_window),
                        getString(R.string.aodn_src_notif),
                        getString(R.string.aodn_src_both)},
                new View.OnClickListener[]{pickSrc(AodPrefs.N_SRC_WINDOW),
                        pickSrc(AodPrefs.N_SRC_NOTIF),
                        pickSrc(AodPrefs.N_SRC_BOTH)});

        // 实验性：常亮（默认开 = 与加这个开关之前逐字相同）
        Ui.section(box, getString(R.string.aodn_keep_awake));
        awakeSw = Ui.switchRow(box, "wb_sunny", Ui.AMBER, getString(R.string.aodn_keep_awake),
                null, getString(R.string.aodn_keep_awake_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setKeepAwake(AodNotifyActivity.this, checked);
                        AodOverlay.get(AodNotifyActivity.this).applyKeepAwake();   // 已挂着的窗口就地改
                        render();
                    }
                });

        render();
        loadApps();         // 应用列表在后台线程读，读完自己刷（不卡本页首帧）
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();       // 从系统无障碍页 / 通知使用权页回来时状态要跟着变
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

    // ==================== ① 通知转发的界面骨架 ====================

    private void buildForward(LinearLayout box) {
        // ---- 通知使用权（依赖项，**故意不压暗**：先授权再开总开关才是正常顺序）----
        Ui.section(box, getString(R.string.nf_section));
        nfGrantRow = Ui.row(box, "vpn_key", Ui.BLUE,
                getString(R.string.nf_grant_row), null, getString(R.string.nf_grant_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestGrant();
                    }
                });
        nfGrantChips = chipRow(box,
                new String[]{getString(R.string.nf_grant_auto), getString(R.string.nf_grant_manual)},
                new View.OnClickListener[]{pickGrant(AodPrefs.NF_GRANT_AUTO),
                        pickGrant(AodPrefs.NF_GRANT_MANUAL)});

        // ---- 总开关 ----
        nfOnSw = Ui.switchRow(box, "unarchive", Ui.CYAN, getString(R.string.nf_on), null,
                getString(R.string.nf_on_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfOn(AodNotifyActivity.this, checked);
                        if (checked && !NfPolicy.granted(AodNotifyActivity.this)) {
                            requestGrant();         // §6.2：打开总开关就是"去授权"那颗按钮
                        }
                        render();
                    }
                });

        // ---- 裁决规则（压暗组）----
        gate(sectionTitle(box, getString(R.string.nf_default_allow)));
        nfDefaultSw = gated(Ui.switchRow(box, "tune", Ui.INDIGO,
                getString(R.string.nf_default_allow), null,
                getString(R.string.nf_default_allow_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfDefaultAllow(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfAutoAddSw = gated(Ui.switchRow(box, "add", Ui.GREEN,
                getString(R.string.nf_auto_add), null, getString(R.string.nf_auto_add_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfAutoAdd(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfShowSysSw = gated(Ui.switchRow(box, "android", Ui.TEAL,
                getString(R.string.nf_show_system), null, getString(R.string.nf_show_system_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfShowSystem(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfShowSilentSw = gated(Ui.switchRow(box, "brightness_2", Ui.SLATE,
                getString(R.string.nf_show_silent), null, getString(R.string.nf_show_silent_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfShowSilent(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfOngoingSw = gated(Ui.switchRow(box, "sync", Ui.AMBER,
                getString(R.string.nf_ignore_ongoing), null,
                getString(R.string.nf_ignore_ongoing_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfIgnoreOngoing(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfOwnSw = gated(Ui.switchRow(box, "phone_android", Ui.PURPLE,
                getString(R.string.nf_ignore_own), null, getString(R.string.nf_ignore_own_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfIgnoreOwn(AodNotifyActivity.this, checked);
                        render();
                    }
                }));

        // ---- 安全与容量（压暗组）----
        gate(sectionTitle(box, getString(R.string.nf_no_body)));
        nfNoBodySw = gated(Ui.switchRow(box, "lock", Ui.RED, getString(R.string.nf_no_body), null,
                getString(R.string.nf_no_body_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setNfNoBody(AodNotifyActivity.this, checked);
                        render();
                    }
                }));
        nfNoBodyWarn = gate(hint(box, getString(R.string.nf_no_body_warn), null));
        nfMaxChips = chipRow(box,
                new String[]{"50", "100", "200", "500"},
                new View.OnClickListener[]{pickMax(50), pickMax(100), pickMax(200), pickMax(500)});
        gate(Ui.row(box, "storage", Ui.SLATE, getString(R.string.nf_max_title), null,
                getString(R.string.nf_max_info), null));

        // ---- 出口：最近通知（收件箱，压暗组）----
        gate(nfRecentTitle = sectionTitle(box, getString(R.string.nf_recent_title)));
        gate(hint(box, getString(R.string.nf_recent_hint), getString(R.string.nf_recent_note)));
        gate(hint(box, getString(R.string.nf_scope_note), null));
        nfRecentBox = column(box);
        gate(nfRecentBox);

        // ---- 名单：推送过的应用（压暗组）----
        gate(nfSeenTitle = sectionTitle(box, getString(R.string.nf_seen_title)));
        gate(hint(box, getString(R.string.nf_seen_hint), null));
        nfSeenBox = column(box);
        gate(nfSeenBox);

        // ---- 全部应用（配置项，**故意不压暗**：允许先把名单设好再开总开关）----
        nfAppsTitle = sectionTitle(box, getString(R.string.nf_apps_title));
        nfFilterChips = chipRow(box,
                new String[]{getString(R.string.nf_apps_filter_all),
                        getString(R.string.nf_apps_filter_allow),
                        getString(R.string.nf_apps_filter_deny)},
                new View.OnClickListener[]{pickFilter(0), pickFilter(1), pickFilter(2)});
        hint(box, getString(R.string.nf_apps_hint), null);
        nfAppsBox = column(box);
    }

    /**
     * 一个竖排列表宿主。
     *
     * <p>⚠️ 列表里的行**不单独**登记进 {@link #nfGated}：宿主已经登记过，{@link #applyGate}
     * 的递归会走到当次重建出来的每一行；而且 {@code renderNf} 里压暗是**最后**一步做的。
     * 若每行都登记一次，列表每次重建都会往那张表里塞一批已经没人用的 View。</p>
     */
    private LinearLayout column(LinearLayout parent) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        parent.addView(l);
        return l;
    }

    /**
     * 分组小标题：外观就是 {@link Ui#section}（同一份实现），只是把那个 TextView 取回来，
     * 好让计数（N）能就地刷新 —— 这样不必为了一个返回值去改 Ui.java 的现有方法。
     */
    private TextView sectionTitle(LinearLayout box, CharSequence text) {
        Ui.section(box, text);
        return (TextView) box.getChildAt(box.getChildCount() - 1);
    }

    /** 三态筛选（0 全部 / 1 已允许 / 2 已禁止）——与 AppManagerActivity 的筛选胶囊同款做法。 */
    private View.OnClickListener pickFilter(final int f) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nfFilter = f;
                render();
            }
        };
    }

    private View.OnClickListener pickGrant(final String mode) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                AodPrefs.setNfGrant(AodNotifyActivity.this, mode);
                render();
            }
        };
    }

    private View.OnClickListener pickMax(final int v) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                AodPrefs.setNfMax(AodNotifyActivity.this, v);
                render();
            }
        };
    }

    /**
     * 授权：先试路线 1（零点击写 secure 键），失败自动落路线 2（跳系统「通知使用权」页）。
     *
     * <p>{@code nf_grant=manual} 时直接走路线 2；{@code auto} 且写入失败时把落盘值改成 manual
     * —— 让用户下次看到的授权方式与实际情况一致，不会每次都白试一遍。</p>
     */
    private void requestGrant() {
        if (NfPolicy.granted(this)) {
            toast(getString(R.string.nf_grant_ok));
            render();
            return;
        }
        if (AodPrefs.NF_GRANT_AUTO.equals(AodPrefs.nfGrant(this))) {
            if (NfPolicy.grantAuto(this)) {
                // 只追加不覆盖：grantAuto 内部已过 appendOnlyOk 自检（原有监听者必须逐字仍在）
                toast(getString(R.string.nf_grant_ok));
                render();
                return;
            }
            AodPrefs.setNfGrant(this, AodPrefs.NF_GRANT_MANUAL);
            toast(getString(R.string.nf_grant_fail));
        }
        NfPolicy.openGrantSettings(this);
        render();
    }

    // ==================== ① 通知转发的渲染 ====================

    private void renderNf() {
        boolean on = AodPrefs.nfOn(this);
        boolean granted = NfPolicy.granted(this);

        if (status != null) {
            long lastAt = NsxNotificationService.lastAt();
            status.setText(getString(R.string.nf_status_grant_fmt, getString(granted
                    ? R.string.nf_grant_on : R.string.nf_grant_off))
                    + "\n" + getString(R.string.nf_status_last_fmt, lastAt > 0
                    ? time(lastAt, "HH:mm:ss") : getString(R.string.nf_never))
                    + "\n" + aodStatusLines());
        }
        if (nfGrantRow != null) {
            Ui.setRowSub(nfGrantRow, getString(granted
                    ? R.string.nf_grant_on : R.string.nf_grant_off));
        }
        String gm = AodPrefs.nfGrant(this);
        chipOn2(nfGrantChips, AodPrefs.NF_GRANT_AUTO.equals(gm),
                AodPrefs.NF_GRANT_MANUAL.equals(gm));

        if (nfOnSw != null) {
            nfOnSw.setChecked(on);
            Ui.setSwitchSub(nfOnSw, getString(on
                    ? R.string.nf_on_sub_on : R.string.nf_on_sub_off));
        }
        if (nfDefaultSw != null) {
            boolean v = AodPrefs.nfDefaultAllow(this);
            nfDefaultSw.setChecked(v);
            Ui.setSwitchSub(nfDefaultSw, getString(v
                    ? R.string.nf_default_allow_on : R.string.nf_default_allow_off));
        }
        if (nfAutoAddSw != null) {
            boolean v = AodPrefs.nfAutoAdd(this);
            nfAutoAddSw.setChecked(v);
            Ui.setSwitchSub(nfAutoAddSw, getString(v
                    ? R.string.nf_auto_add_on : R.string.nf_auto_add_off));
        }
        if (nfShowSysSw != null) {
            boolean v = AodPrefs.nfShowSystem(this);
            nfShowSysSw.setChecked(v);
            Ui.setSwitchSub(nfShowSysSw, getString(v
                    ? R.string.nf_show_system_on : R.string.nf_show_system_off));
        }
        if (nfShowSilentSw != null) {
            boolean v = AodPrefs.nfShowSilent(this);
            nfShowSilentSw.setChecked(v);
            Ui.setSwitchSub(nfShowSilentSw, getString(v
                    ? R.string.nf_show_silent_on : R.string.nf_show_silent_off));
        }
        if (nfOngoingSw != null) {
            boolean v = AodPrefs.nfIgnoreOngoing(this);
            nfOngoingSw.setChecked(v);
            Ui.setSwitchSub(nfOngoingSw, getString(v
                    ? R.string.nf_ignore_ongoing_on : R.string.nf_ignore_ongoing_off));
        }
        if (nfOwnSw != null) {
            boolean v = AodPrefs.nfIgnoreOwn(this);
            nfOwnSw.setChecked(v);
            Ui.setSwitchSub(nfOwnSw, getString(v
                    ? R.string.nf_ignore_own_on : R.string.nf_ignore_own_off));
        }
        if (nfNoBodySw != null) {
            boolean v = AodPrefs.nfNoBody(this);
            nfNoBodySw.setChecked(v);
            Ui.setSwitchSub(nfNoBodySw, getString(v
                    ? R.string.nf_no_body_on : R.string.nf_no_body_off));
            if (nfNoBodyWarn != null) {
                nfNoBodyWarn.setVisibility(v ? View.GONE : View.VISIBLE);
            }
        }
        int mi = AodPrefs.nfMaxIndex(this);
        chipOn2(nfMaxChips, mi == 0, mi == 1, mi == 2, mi == 3);

        // 先重建列表、最后统一压暗：新建出来的行也要当场处在"该压暗"的状态
        renderRecent();
        renderSeen();
        renderApps();
        applyGate();
    }

    /** {@code nf_on} 关掉时压暗 + 不可点（0.45 与其它页逐字一致）。 */
    private void applyGate() {
        boolean on = AodPrefs.nfOn(this);
        for (View v : nfGated) {
            setGateDeep(v, on);
        }
    }

    private void setGateDeep(View v, boolean on) {
        if (v == null) {
            return;
        }
        v.setAlpha(on ? 1f : 0.45f);
        v.setEnabled(on);
        v.setClickable(on);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                setGateDeep(g.getChildAt(i), on);
            }
        }
    }

    private View gate(View v) {
        if (v != null) {
            nfGated.add(v);
        }
        return v;
    }

    /** 开关行：{@link Ui#switchRow} 返回的是开关本体，压暗要连它所在的整行一起。 */
    private SwitchView gated(SwitchView sw) {
        gate(sw);
        if (sw != null && sw.getParent() instanceof View) {
            gate((View) sw.getParent());
        }
        return sw;
    }

    /**
     * 胶囊的选中态 + {@code nf_on} 压暗合成到同一个 alpha 上。
     *
     * <p>不能像行那样"先 chipState 再 gate"：{@link Ui#chipState} 自己就在写 alpha（1f / 0.6f），
     * 两处各写一次必然互相覆盖。这里读回 chipState 刚写下的值再按总开关缩放。</p>
     */
    private void chipOn2(TextView[] chips, boolean... states) {
        if (chips == null) {
            return;
        }
        boolean on = AodPrefs.nfOn(this);
        for (int i = 0; i < chips.length; i++) {
            Ui.chipState(chips[i], i < states.length && states[i]);
            chips[i].setAlpha(on ? chips[i].getAlpha() : 0.35f);
            chips[i].setEnabled(on);
            chips[i].setClickable(on);
        }
    }

    // ==================== 最近通知（收件箱）====================

    private void renderRecent() {
        if (nfRecentBox == null) {
            return;
        }
        String raw = NfPolicy.recentRaw(this);
        if (raw.equals(recentKey)) {
            // 内容没变就不重建（本页每拨一次开关都会走 render，重建整列会明显卡）
            return;
        }
        recentKey = raw;
        nfRecentBox.removeAllViews();

        List<NfPolicy.Entry> all = NfPolicy.entries(this);
        if (nfRecentTitle != null) {
            nfRecentTitle.setText(getString(R.string.nf_recent_title_fmt, all.size()));
        }
        if (all.isEmpty()) {
            nfRecentBox.addView(dimText(getString(R.string.nf_recent_empty)));
            return;
        }
        // 时间倒序：最新一条在最上面
        for (int i = all.size() - 1; i >= 0; i--) {
            recentRow(all.get(i));
        }
    }

    private void recentRow(final NfPolicy.Entry e) {
        final String app = appLabel(e.pkg);
        // nf_no_body=开时 e.title 恒为 null（正文根本没被读进内存），这条只会显示 app 名与时间
        final String title = e.title == null || e.title.length() == 0 ? null : e.title;
        View.OnClickListener click = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDeleteRecent(e);
            }
        };
        if (title != null) {
            Ui.row(nfRecentBox, "description", Ui.CYAN, app, title, null, click);
            TextView t = dimText(time(e.at, "MM-dd HH:mm"));
            t.setPadding(Ui.dp(this, 46), 0, Ui.dp(this, 8), Ui.dp(this, 3));
            nfRecentBox.addView(t);
        } else {
            Ui.row(nfRecentBox, "description", Ui.CYAN, app, time(e.at, "MM-dd HH:mm"), null, click);
        }
    }

    private void confirmDeleteRecent(final NfPolicy.Entry e) {
        confirm(getString(R.string.nf_del_title),
                getString(R.string.nf_recent_del_msg_fmt),
                getString(R.string.nf_del_ok), new Runnable() {
                    @Override
                    public void run() {
                        NfPolicy.dropRecent(AodNotifyActivity.this, e.at, e.pkg, e.title);
                        recentKey = null;        // 强制重建
                        render();
                    }
                });
    }

    // ==================== 名单：推送过的应用 ====================

    private void renderSeen() {
        if (nfSeenBox == null) {
            return;
        }
        Set<String> seen = NfPolicy.seenSet(this);
        String key = seen.size() + "|" + fingerprint(seen);
        if (key.equals(seenKey)) {
            // 名单没变：只刷新每行开着关着（用户拨开关时走的是这一支）
            for (int i = 0; i < nfSeenBox.getChildCount(); i++) {
                View v = nfSeenBox.getChildAt(i);
                if (v.getTag() instanceof SwitchView) {
                    SwitchView sw = (SwitchView) v.getTag();
                    String pkg = (String) sw.getTag();
                    sw.setChecked(NfPolicy.state(this, pkg) == NfPolicy.ALLOW);
                }
            }
            return;
        }
        seenKey = key;
        nfSeenBox.removeAllViews();
        if (nfSeenTitle != null) {
            nfSeenTitle.setText(getString(R.string.nf_seen_title_fmt, seen.size()));
        }
        if (seen.isEmpty()) {
            nfSeenBox.addView(dimText(getString(R.string.nf_seen_empty)));
            return;
        }
        // 最近推送过的排在前面（时间戳大的在前；没有时间戳的按应用名排）
        final Map<String, Long> ts = NfPolicy.seenTs(this);
        List<String> list = new ArrayList<String>(seen);
        Collections.sort(list, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                Long ta = ts.get(a);
                Long tb = ts.get(b);
                long va = ta == null ? 0L : ta;
                long vb = tb == null ? 0L : tb;
                if (va != vb) {
                    return va > vb ? -1 : 1;
                }
                return appLabel(a).compareToIgnoreCase(appLabel(b));
            }
        });
        for (String pkg : list) {
            seenRow(pkg);
        }
    }

    private void seenRow(final String pkg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(Theme.cardBg(this));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 4);
        row.setLayoutParams(lp);
        row.addView(iconBox(pkg, 30));

        TextView title = new TextView(this);
        title.setText(appLabel(pkg));
        title.setTextSize(12f);
        title.setTextColor(Theme.text(this));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 10);
        texts.setLayoutParams(tlp);
        texts.addView(title);
        TextView sub = new TextView(this);
        sub.setTextSize(8.5f);
        sub.setTextColor(Theme.textDim(this));
        sub.setText(stateText(pkg));
        texts.addView(sub);
        row.addView(texts);

        final SwitchView sw = new SwitchView(this);
        sw.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 25)));
        sw.setChecked(NfPolicy.state(this, pkg) == NfPolicy.ALLOW);
        sw.setTag(pkg);
        sw.setOnCheckedChangeListener(new SwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(SwitchView v, boolean checked) {
                NfPolicy.setState(AodNotifyActivity.this, pkg, checked
                        ? NfPolicy.ALLOW : NfPolicy.DENY);
                sub.setText(stateText(pkg));
            }
        });
        row.addView(sw);
        row.setTag(sw);                 // 让 renderSeen 的"名单没变"分支能就地刷新开关

        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.setChecked(!sw.isChecked(), true);
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmDeleteSeen(pkg);
                return true;
            }
        });
        nfSeenBox.addView(row);
    }

    private void confirmDeleteSeen(final String pkg) {
        confirm(getString(R.string.nf_del_title),
                getString(R.string.nf_seen_del_msg_fmt, appLabel(pkg)),
                getString(R.string.nf_del_ok), new Runnable() {
                    @Override
                    public void run() {
                        NfPolicy.forget(AodNotifyActivity.this, pkg);   // 名单 + 三态 + 时间戳一起清
                        seenKey = null;
                        appsBuildKey = null;
                        render();
                    }
                });
    }

    // ==================== 全部应用（三态开关）====================

    private void loadApps() {
        if (appsLoaded || appsLoading) {
            return;
        }
        appsLoading = true;
        renderApps();           // 先显示"正在读取…"
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<NfAppItem> out = new ArrayList<NfAppItem>();
                try {
                    PackageManager pm = getPackageManager();
                    // targetSdk=28 ⇒ 包可见性过滤不适用，getInstalledPackages(0) 就是全量
                    List<PackageInfo> list = pm.getInstalledPackages(0);
                    for (PackageInfo pi : list) {
                        ApplicationInfo ai = pi.applicationInfo;
                        if (ai == null) {
                            continue;
                        }
                        NfAppItem it = new NfAppItem();
                        it.pkg = pi.packageName;
                        it.label = String.valueOf(pm.getApplicationLabel(ai));
                        it.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        try {
                            it.icon = pm.getApplicationIcon(it.pkg);
                        } catch (Throwable ignored) {
                        }
                        out.add(it);
                    }
                    final Collator col = Collator.getInstance(Locale.CHINA);
                    Collections.sort(out, new Comparator<NfAppItem>() {
                        @Override
                        public int compare(NfAppItem a, NfAppItem b) {
                            try {
                                int r = col.compare(a.label, b.label);
                                if (r != 0) {
                                    return r;
                                }
                            } catch (Throwable ignored) {
                            }
                            return a.label.compareToIgnoreCase(b.label);
                        }
                    });
                } catch (Throwable t) {
                    Log.i(TAG, "load apps fail: " + t);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        appItems.clear();
                        appItems.addAll(out);
                        appsLoaded = true;
                        appsLoading = false;
                        appsBuildKey = null;        // 数据到了 → 重建
                        render();
                    }
                });
            }
        }).start();
    }

    private void renderApps() {
        if (nfAppsBox == null) {
            return;
        }
        boolean sys = AodPrefs.nfShowSystem(this);
        String key = nfFilter + "/" + (sys ? 1 : 0) + "/" + (appsLoaded ? 1 : 0);
        if (key.equals(appsBuildKey)) {
            updateAppRows();
            countApps();
            return;
        }
        appsBuildKey = key;
        nfAppsBox.removeAllViews();
        appRows.clear();
        if (!appsLoaded) {
            nfAppsBox.addView(dimText(getString(R.string.nf_apps_loading)));
            countApps();
            return;
        }
        int shown = 0;
        for (NfAppItem it : appItems) {
            if (it.pkg.equals(getPackageName())) {
                // 本应用自己由 nf_ignore_own 单独管，这里不重复列它（免得两个开关打架）
                continue;
            }
            if (it.system && !sys) {
                continue;
            }
            int st = NfPolicy.state(this, it.pkg);
            if (nfFilter == 1 && st != NfPolicy.ALLOW) {
                continue;
            }
            if (nfFilter == 2 && st != NfPolicy.DENY) {
                continue;
            }
            appRow(it);
            shown++;
        }
        if (shown == 0) {
            nfAppsBox.addView(dimText(getString(R.string.nf_apps_empty)));
        }
        countApps();
    }

    private void countApps() {
        if (nfAppsTitle == null) {
            return;
        }
        boolean sys = AodPrefs.nfShowSystem(this);
        int total = 0;
        for (NfAppItem it : appItems) {
            if (it.pkg.equals(getPackageName())) {
                continue;
            }
            if (it.system && !sys) {
                continue;
            }
            int st = NfPolicy.state(this, it.pkg);
            if (nfFilter == 1 && st != NfPolicy.ALLOW) {
                continue;
            }
            if (nfFilter == 2 && st != NfPolicy.DENY) {
                continue;
            }
            total++;
        }
        nfAppsTitle.setText(getString(R.string.nf_apps_title_fmt, total));
        chipOn(nfFilterChips, nfFilter == 0, nfFilter == 1, nfFilter == 2);
    }

    /** 三态就地刷新：只改开关与状态字，不重建行（重建会打断用户正在拨的那个开关）。 */
    private void updateAppRows() {
        for (NfAppRow r : appRows) {
            r.sw.setChecked(NfPolicy.state(this, r.pkg) == NfPolicy.ALLOW);
            r.sub.setText(stateText(r.pkg));
        }
    }

    private void appRow(final NfAppItem it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(Theme.cardBg(this));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 4);
        row.setLayoutParams(lp);

        if (it.icon != null) {
            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
            iv.setImageDrawable(it.icon);
            row.addView(iv);
        } else {
            row.addView(iconBox(it.pkg, 30));
        }

        TextView title = new TextView(this);
        title.setText(it.label);
        title.setTextSize(12f);
        title.setTextColor(Theme.text(this));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 8);
        row.addView(title, tlp);

        final TextView sub = new TextView(this);
        sub.setTextSize(8f);
        sub.setTextColor(Theme.textDim(this));
        sub.setText(stateText(it.pkg));

        final SwitchView sw = new SwitchView(this);
        sw.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 25)));
        sw.setChecked(NfPolicy.state(this, it.pkg) == NfPolicy.ALLOW);
        sw.setOnCheckedChangeListener(new SwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(SwitchView v, boolean checked) {
                // 一次拨动 = 一次**明确**表态：开 = 允许，关 = 禁止（第三态靠长按）
                NfPolicy.setState(AodNotifyActivity.this, it.pkg, checked
                        ? NfPolicy.ALLOW : NfPolicy.DENY);
                sub.setText(stateText(it.pkg));
                countApps();
                if (nfFilter != 0) {
                    // 站在"已允许/已禁止"这两种筛选里，拨完这一下这一行就该离开列表 ⇒ 重建
                    appsBuildKey = null;
                    render();
                }
            }
        });
        LinearLayout tail = new LinearLayout(this);
        tail.setOrientation(LinearLayout.VERTICAL);
        tail.setGravity(Gravity.CENTER_VERTICAL);
        sub.setGravity(Gravity.RIGHT);
        tail.addView(sub);
        tail.addView(sw);
        row.addView(tail);

        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.setChecked(!sw.isChecked(), true);
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                // 长按 = 回到"未设置"（三态的第三态只有这个入口）
                NfPolicy.setState(AodNotifyActivity.this, it.pkg, NfPolicy.UNSET);
                toast(stateText(it.pkg));
                appsBuildKey = null;
                render();
                return true;
            }
        });

        NfAppRow r = new NfAppRow();
        r.pkg = it.pkg;
        r.sw = sw;
        r.sub = sub;
        appRows.add(r);
        nfAppsBox.addView(row);
    }

    // ==================== 三态文字 / 通用小件 ====================

    /** 三态 → 状态字（"未设置"那两行把 {@code nf_default_allow} 的结果也说出来）。 */
    private String stateText(String pkg) {
        int st = NfPolicy.state(this, pkg);
        if (st == NfPolicy.ALLOW) {
            return getString(R.string.nf_state_allow);
        }
        if (st == NfPolicy.DENY) {
            return getString(R.string.nf_state_deny);
        }
        return getString(AodPrefs.nfDefaultAllow(this)
                ? R.string.nf_state_unset_push : R.string.nf_state_unset_hold);
    }

    /** 包名 → 应用名（拿不到就显示包名，绝不显示空行）。 */
    private String appLabel(String pkg) {
        if (pkg == null) {
            return "";
        }
        for (NfAppItem it : appItems) {
            if (it.pkg.equals(pkg)) {
                return it.label;
            }
        }
        try {
            PackageManager pm = getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable t) {
            return pkg;
        }
    }

    private View iconBox(String pkg, int dp) {
        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, dp), Ui.dp(this, dp)));
        try {
            iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
        } catch (Throwable t) {
            iv.setImageResource(android.R.drawable.sym_def_app_icon);
        }
        return iv;
    }

    private TextView dimText(CharSequence text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(9.5f);
        tv.setTextColor(Theme.textDim(this));
        tv.setAlpha(0.9f);
        tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
        return tv;
    }

    /** 一行小字提示；给了 info 时长按弹完整说明（{@link Ui#info}，与全项目同一套弹窗）。 */
    private TextView hint(LinearLayout box, CharSequence text, final CharSequence infoText) {
        final TextView tv = dimText(text);
        if (infoText != null) {
            tv.setClickable(true);
            tv.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    Ui.info(AodNotifyActivity.this, getString(R.string.nf_section), infoText);
                    return true;
                }
            });
        }
        box.addView(tv);
        return tv;
    }

    // ==================== 卡片式确认弹窗 ====================

    /** 删除确认（照抄 CurveActivity.confirmDelete：应用统一的卡片弹窗，不用系统 AlertDialog 的灰框）。 */
    private void confirm(CharSequence title, CharSequence msg, CharSequence ok,
                         final Runnable action) {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(Theme.card(this));
        bg.setCornerRadius(18 * d);
        bg.setStroke((int) d, Theme.border(this));
        card.setBackground(bg);
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 10), Ui.dp(card, 12), Ui.dp(card, 10));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(Theme.text(this));
        t.setIncludeFontPadding(false);
        card.addView(t);

        TextView s = new TextView(this);
        s.setText(msg);
        s.setTextSize(10.5f);
        s.setAlpha(0.8f);
        s.setTextColor(Theme.text(this));
        s.setPadding(0, Ui.dp(s, 4), 0, Ui.dp(s, 8));
        card.addView(s);

        card.addView(dialogRow(Ui.RED, "delete", ok, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                if (action != null) {
                    action.run();
                }
            }
        }));
        card.addView(dialogRow(Ui.GREY, "close", getString(android.R.string.cancel),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                }));

        dialog.setContentView(card);
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.78f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private View dialogRow(int color, String icon, CharSequence text,
                           View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(row, 5), Ui.dp(row, 4), Ui.dp(row, 5), Ui.dp(row, 4));
        IconView iv = new IconView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));
        iv.set(icon, color);
        iv.setGlyphScale(0.5f);
        row.addView(iv);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTextColor(color == Ui.RED ? 0xFFE4573D : Theme.text(this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(row, 9);
        row.addView(tv, tlp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(click);
        return row;
    }

    // ==================== 控件助手（上一轮已有，逐字保留）====================

    /** 一排等宽胶囊档位（与「显示效果」页亮度那一排逐项一致）。 */
    private TextView[] chipRow(LinearLayout box, String[] labels, View.OnClickListener[] clicks) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView[] out = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < labels.length - 1) {
                lp.rightMargin = Ui.dp(this, 3);
            }
            out[i] = Ui.chip(this, labels[i]);
            if (clicks != null && clicks[i] != null) {
                out[i].setOnClickListener(clicks[i]);
            }
            row.addView(out[i], lp);
        }
        box.addView(row);
        return out;
    }

    private View.OnClickListener pickAction(final String v) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                AodPrefs.setNotifyAction(AodNotifyActivity.this, v);
                render();
            }
        };
    }

    private View.OnClickListener pickRetry(final int v) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                AodPrefs.setNotifyRetry(AodNotifyActivity.this, v);
                render();
            }
        };
    }

    private View.OnClickListener pickSrc(final String v) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                AodPrefs.setNotifySrc(AodNotifyActivity.this, v);
                render();
            }
        };
    }

    /** 刻度下标 → 秒数（越界夹回，杜绝读表读崩）。 */
    private static int secAt(int index) {
        int i = Math.max(0, Math.min(AodPrefs.NOTIFY_DELAYS.length - 1, index));
        return AodPrefs.NOTIFY_DELAYS[i];
    }

    // ==================== 渲染 ====================

    private void render() {
        // ---- ① 通知转发（v6.19.80，含状态卡前两行）----
        renderNf();

        // ---- ② 通知后自动回 AOD（v6.19.79，逐项未动）----
        boolean a11y = KeepAlive.isAccessibilityEnabled(this);
        boolean master = AodPrefs.isOn(this);
        boolean on = AodPrefs.isNotifyReturn(this);
        String src = srcLabel();

        if (a11yRow != null) {
            Ui.setRowSub(a11yRow, getString(a11y
                    ? R.string.aodn_a11y_on : R.string.aodn_a11y_off));
        }
        if (onSw != null) {
            onSw.setChecked(on);
            Ui.setSwitchSub(onSw, getString(on
                    ? R.string.aodn_on_sub_on : R.string.aodn_on_sub_off));
            // AOD 总开关关掉时本开关没有意义（§8.2 的联动），只压暗提示，不改用户的选择
            onSw.setAlpha(master ? 1f : 0.45f);
        }
        // 拖动中不回头改滑块（否则会和手指抢），只在外部值确实不一致时同步
        if (delaySlider != null && !delaySlider.ruler.isBusy()
                && delaySlider.value() != AodPrefs.notifyDelayIndex(this)) {
            delaySlider.setValue(AodPrefs.notifyDelayIndex(this));
        }
        if (delaySlider != null) {
            delaySlider.readout.setText(AodPrefs.notifyDelay(this) + " s");
        }
        String act = AodPrefs.notifyAction(this);
        chipOn(actionChips, AodPrefs.N_ACT_TOP.equals(act),
                AodPrefs.N_ACT_TOP_BACK.equals(act), AodPrefs.N_ACT_TOP_BACK_HOME.equals(act));
        if (alertSw != null) {
            boolean ka = AodPrefs.keepAlerts(this);
            alertSw.setChecked(ka);
            Ui.setSwitchSub(alertSw, getString(ka
                    ? R.string.aodn_keep_alerts_on : R.string.aodn_keep_alerts_off));
        }
        int retry = AodPrefs.notifyRetry(this);
        chipOn(retryChips, retry == 0, retry == 1, retry == 2, retry == 3);
        if (vibSw != null) {
            boolean vib = AodPrefs.notifyVibrate(this);
            vibSw.setChecked(vib);
            Ui.setSwitchSub(vibSw, getString(vib
                    ? R.string.aodn_vibrate_on : R.string.aodn_vibrate_off));
        }
        chipOn(srcChips, AodPrefs.N_SRC_WINDOW.equals(src),
                AodPrefs.N_SRC_NOTIF.equals(src), AodPrefs.N_SRC_BOTH.equals(src));
        if (awakeSw != null) {
            boolean keep = AodPrefs.keepAwake(this);
            awakeSw.setChecked(keep);
            Ui.setSwitchSub(awakeSw, getString(keep
                    ? R.string.aodn_keep_awake_on : R.string.aodn_keep_awake_off));
        }
    }

    /** 状态卡里属于「回 AOD」的那三行（无障碍 / AOD 总开关 / 触发来源）。 */
    private String aodStatusLines() {
        boolean a11y = KeepAlive.isAccessibilityEnabled(this);
        boolean master = AodPrefs.isOn(this);
        return getString(R.string.aodn_status_a11y_fmt, getString(a11y
                ? R.string.sub_tune_on : R.string.sub_sun_off))
                + "\n" + getString(R.string.aodn_status_aod_fmt, getString(master
                ? R.string.aodn_master_on : R.string.aodn_master_off))
                + "\n" + getString(R.string.aodn_status_src_fmt, srcLabel());
    }

    /** 触发来源的中文/英文名（同时承担"通知监听那条路还没接"的明示）。 */
    private String srcLabel() {
        String s = AodPrefs.notifySrc(this);
        if (AodPrefs.N_SRC_NOTIF.equals(s)) {
            return getString(R.string.aodn_src_notif);
        }
        return getString(AodPrefs.N_SRC_BOTH.equals(s) ? R.string.aodn_src_both
                : R.string.aodn_src_window);
    }

    private static void chipOn(TextView[] chips, boolean... states) {
        if (chips == null) {
            return;
        }
        for (int i = 0; i < chips.length && i < states.length; i++) {
            Ui.chipState(chips[i], states[i]);
        }
    }

    private String time(long at, String pattern) {
        if (at <= 0) {
            return getString(R.string.nf_never);
        }
        try {
            return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(at));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 名单的"内容变没变"指纹（顺序无关，防 HashSet 迭代顺序抖动导致无意义重建）。 */
    private static String fingerprint(Set<String> set) {
        List<String> l = new ArrayList<String>(set);
        Collections.sort(l);
        StringBuilder b = new StringBuilder();
        for (String s : l) {
            b.append(s).append(',');
        }
        return b.toString();
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
