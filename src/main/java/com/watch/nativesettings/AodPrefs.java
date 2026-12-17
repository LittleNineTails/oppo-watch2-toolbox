package com.watch.nativesettings;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.io.File;
import java.util.Calendar;

/**
 * 熄屏显示（AOD）：偏好设置 + 门控判据 + 素材路径。
 *
 * 纯静态工具类，不持有任何服务实例 —— 引擎（AodEngineService）与界面（AodScreenActivity）
 * 都从这里取值。偏好 key 与工具箱既有设置页保持一致，保证用户已有的设置不丢。
 */
final class AodPrefs {

    static final String P_ON = "aod_on";
    static final String P_FIXED = "aod_fixed";
    static final String P_LEVEL = "aod_level";
    static final String P_SHIFT = "aod_shift";
    static final String P_SHIFT_AMP = "aod_shift_amp";
    static final String P_SCHED = "aod_sched";
    static final String P_SCHED_START = "aod_sched_start";
    static final String P_SCHED_END = "aod_sched_end";
    static final String P_CHARGE_SKIP = "aod_charge_skip";
    static final String P_LAST_CAP = "aod_last_capture";
    static final String P_FOLLOW = "aod_follow";
    static final String P_SECOND = "aod_second";
    /** 内容来源：true = 内置模板（艾凡 12 套），false = 跟随表盘。默认 false，即沿用既有行为。 */
    static final String P_TPL_SRC = "aod_tpl_src";
    /** 内置模板下标 0..11（= 参数表 sid - 1）。 */
    static final String P_TPL_IDX = "aod_tpl_idx";
    /** 视频表盘时改用内置样式（v6.19.71）。 */
    static final String P_VIDEO_TPL = "aod_video_tpl";
    /**
     * 缺失值画占位（v6.19.75）。
     *
     * <p>见 {@link #isMissPlaceholder(Context)}：默认**开**（用户明确要求「有总比空着好」）。</p>
     */
    static final String P_MISS_PH = "aod_miss_ph";
    /**
     * 子组件降白（防烧屏）：**子组件亮度上限**，百分数 0..100。
     *
     * <p>用户原话：「很多子功能都是白色的，白色会导致屏幕老化」。</p>
     *
     * <p><b>默认 100 = 不改变现状</b>：100% 时渲染端一个字节都不换（见 {@link #dimLevel(int)}
     * 与 FaceView.subColor / FaceView.subBmp 的恒等早退），所以不设这项的用户看到的画面与
     * 加这项之前**逐像素相同**。</p>
     *
     * <p>只作用于**子组件**（电量/日期/星期/步数/心率/卡路里数字、模块图标、占位 {@code --}、
     * 日期星期文本行）；**表盘底图、遮罩、刻度与指针一律不在变换范围内**（FaceView 类注释里有
     * 逐条清单）。0 = 子组件全黑（等于不显示子组件）。</p>
     */
    static final String P_SUB_DIM = "aod_sub_dim";
    /** 心率突发读取的间隔（秒；0 = 不自动读，只显示上次读到的值）。默认 300 s = 5 分钟。 */
    static final String P_HR_SEC = "aod_hr_sec";
    /** 步数「当日基线」与它所属的日期（YYYY*1000+DOY）：TYPE_STEP_COUNTER 是开机累计，要减基线。 */
    static final String P_STEP_BASE = "aod_step_base";
    static final String P_STEP_DAY = "aod_step_day";
    /** 已落盘的 plan.txt 属于哪一代（老 plan.txt 没有小功能位置字段，需要重解析一次）。 */
    static final String P_PLAN_VER = "aod_plan_ver";
    /**
     * 表盘渲染器选择（v6.19.91）：{@code true = 通用渲染器}（{@link StyleView} 直接读
     * {@code style0.bin}），{@code false = 旧的分层合成}（{@link FacePlan} 产出的 plan.txt）。
     *
     * <p><b>默认 true</b>。理由不是"新东西更好"，而是旧路线在原理上覆盖不了需求：
     * plan.txt 是**离线**产物，只对"已经被分析过的表盘"存在；表盘商店新下的那张没有 plan.txt，
     * {@code FaceView.load()} 直接 false ⇒ 回退内置样式 ⇒ 画错。通用渲染器不需要任何离线产物。</p>
     *
     * <p><b>旧能力一个都没删</b>：开关置 false 立刻回到逐像素的旧行为；
     * 并且通用渲染器**自己**也会在"一条都画不出来"（{@link StyleView.Frame#elementCount()} == 0，
     * 例如该表盘这个桶里根本没有 style0.bin）时自动回退 plan.txt。两条兜底同时存在。</p>
     */
    static final String P_STYLE_RT = "aod_style_rt";

    // ---------- 离腕关闭 AOD（v6.19.83，键名一律 aodn_offbody*，与旧键零冲突）----------
    //
    // 用户需求：只在佩戴时显示 AOD。判据与状态机在 WearState 里（TAG = NsxWear），
    // 本类只负责取值与"要不要显示"的最后一道闸。
    //
    // 默认值原则：主开关**默认关** ⇒ 不设这一项的用户拿到的 shouldShowNow() 结果
    // 与加这个功能之前**逐字节相同**（isOffBody 为 false 时下面 wearOk() 直接短路成 true）。

    /** 离腕关闭（核心开关）。默认**关**。 */
    static final String P_OFFBODY = "aodn_offbody";
    /** 判定源：auto（默认）/ llob / ppg / heart —— 见 {@link #OB_SRCS}。 */
    static final String P_OFFBODY_SRC = "aodn_offbody_src";
    /** 连续判定"未佩戴"多少次才动手。默认 2（隐藏要慢）。 */
    static final String P_OFFBODY_N = "aodn_offbody_n";
    /** 宽限秒数：判定未佩戴之后再等这么久才真正隐藏。默认 15。 */
    static final String P_OFFBODY_GRACE = "aodn_offbody_grace";
    /**
     * 心率突发间隔（秒），**只新增**这一个键：{@code aodn_offbody_sec}。
     *
     * <p>为什么值域是 30~600 而不是「熄屏预调」那套 5/10/15/30/60：判据是<b>光学</b>心率，
     * 每次突发要真吃 6 秒（见 {@code WearState} 的 BURST_MS），5/10/15 秒的占空比会超过 50%，
     * 那是拿电池换刷新率，不划算。默认 60 秒 ⇒ 占空比 6/60 = 10%。</p>
     */
    static final String P_OFFBODY_SEC = "aodn_offbody_sec";

    /**
     * 判定源的四个取值。
     *
     * <p>{@code auto} = 有 LLOB 走 LLOB 那条腿（常驻、免费、由心率确证方向），
     * 没有 LLOB 就自动降级到心率/PPG 突发；{@code llob} = 强制 LLOB 腿；
     * {@code ppg} = 不做 LLOB，只用心率+PPG 突发；{@code heart} = 只用心率突发。</p>
     */
    static final String[] OB_SRCS = {"auto", "llob", "ppg", "heart"};
    static final String OB_SRC_AUTO = "auto";
    static final String OB_SRC_LLOB = "llob";
    static final String OB_SRC_PPG = "ppg";
    static final String OB_SRC_HEART = "heart";
    /** 连续判定次数的默认值与合法范围（刻度尺就是这几档）。 */
    static final int OB_N_DEF = 2;
    static final int OB_N_MIN = 1;
    static final int OB_N_MAX = 5;
    /** 宽限秒数的默认值与合法范围。 */
    static final int OB_GRACE_DEF = 15;
    static final int OB_GRACE_MAX = 60;
    /**
     * 心率突发间隔的全部挡位（秒）—— **照「熄屏预调」的挡位式设计**，只是值域不同：
     * 那边是 5/10/15/30/60，这边是 30/60/120/300/600（理由见 {@link #P_OFFBODY_SEC}）。
     * 非法落盘值一律收敛回 {@link #OB_SEC_DEF}。
     */
    static final int[] OB_SECS = {30, 60, 120, 300, 600};
    /** 默认挡：60 秒 ⇒ 占空比 6/60 = 10%。 */
    static final int OB_SEC_DEF = 60;

    // ---------- 通知后自动回 AOD（v6.19.79，键名一律 aodn_*，与旧键零冲突）----------
    //
    // 用户报的 bug：AOD 期间来通知，通知浮层会一直盖着 AOD 不走，直到手动关闭。
    // 修复思路：检测到"有东西盖在 AOD 上面"满 N 秒后，只做三种动作把自己弄回最前面
    // （重排本层 / BACK / HOME）—— **通知一条都不删**（见 NsxAccessibilityService 的硬不变量）。
    //
    // 默认值原则：除 P_N_ON 外**全部取"不改变现状行为"**。唯一默认开的是 P_N_ON，
    // 因为它修的是用户明确报的 bug，且它的最低档动作（reassertTop）零副作用。

    /** 通知后自动回 AOD（核心开关）。默认**开**。 */
    static final String P_N_ON = "aodn_on";
    /** 触发来源：window（无障碍看顶层窗口，零新权限，推荐）/ notif（通知监听）/ both。默认 window。 */
    static final String P_N_SRC = "aodn_src";
    /** 延迟秒数：被盖住多少秒之后才动手。取值见 {@link #NOTIFY_DELAYS}，默认 5。 */
    static final String P_N_DELAY = "aodn_delay";
    /** 恢复动作：top / top_back / top_back_home（默认）。 */
    static final String P_N_ACTION = "aodn_action";
    /** 重要提醒不抢回（闹钟/倒计时/来电/来电/微信通话）。默认**开**。 */
    static final String P_N_KEEP_ALERTS = "aodn_keep_alerts";
    /** 最多重试轮数（0 = 只做一次尝试）。取值 0/1/2/3，默认 2。 */
    static final String P_N_RETRY = "aodn_retry";
    /** 抢回时震动。默认**关**。 */
    static final String P_N_VIBRATE = "aodn_vibrate";
    /** AOD 期间保持常亮（**实验性**，默认**开** = 现状）。 */
    static final String P_N_KEEP_AWAKE = "aodn_keep_awake";

    /** 延迟秒数的合法取值 = 刻度尺的 6 个刻度（顺序即刻度顺序）。 */
    static final int[] NOTIFY_DELAYS = {2, 3, 5, 10, 15, 30};
    /** 延迟的默认秒数（也是越界值的收敛目标）。 */
    static final int NOTIFY_DELAY_DEF = 5;
    /** 触发来源的三个取值。 */
    static final String N_SRC_WINDOW = "window";
    static final String N_SRC_NOTIF = "notif";
    static final String N_SRC_BOTH = "both";
    /** 恢复动作的三个取值。 */
    static final String N_ACT_TOP = "top";
    static final String N_ACT_TOP_BACK = "top_back";
    static final String N_ACT_TOP_BACK_HOME = "top_back_home";
    /**
     * 当前代号：v2 = plan.txt 里有 step_x/step_y、kcal_*、cmp= 这些「小功能位置」字段；
     * v3 = 再多 bat_x/bat_y/bat_px（电量数字）与 date_x/date_y/date_px（当月日期数字）；
     * v4 = 接入表盘自带引擎类的 dimen 布局（最高优先级来源，见 FacePlan.engineLayout）
     *      ＋ 修掉模块成组的 1px 尺寸容差（reanadigi 因此从 430x372 素材栈回到 476x402 栈）
     *      ＋ 多一行 `# eng:` 诊断注释。**坐标可能变**，所以必须重解析一次。
     * v5 = ① **尺寸档改成按包名取**（不再是全局常量 476x402：sportsnumber 的目标档是 430x372）
     *      ＋ 标签从 24 条扩到 92 条（classic/reanadigi/concisefunction/foldoverfigure/aod/sportsnumber）
     *      ＋ 修掉指针闸门（reanadigi 的 28x156 三支针以前被 h>=0.4*屏高 判掉 ⇒ 整张脸没有指针）
     *      ＋ 新增 plan 字段 `hpx/hpy/mpx/mpy/spx/spy`（指针枢轴）与 `digit_x0..3`（逐槽 x）。
     *      **坐标会变**（reanadigi 多了三支针、sportsnumber/foldoverfigure 的数字盒），必须重解析一次。
     * v6 = ① **尺寸档目录从「写死两条」改成声明表**（`FacePlan.BUCKETS`：476x402 / 430x372 允许当画布，
     *      496x378 / 360x320 只登记、不当画布；补充素材的准入由 `SUPP_RULES` 逐条声明 —— 本批为空，全部拒绝）
     *      ＋ 新增一行 `# supp:` 诊断注释（只对真有「补充素材候选」的 3 张表盘写）
     *      ＋ foldoverfigure 的 `digit_w/h`：从 style0.bin 的 133x155 改成引擎格距 **116x136**
     *      ＋ `assets/mcu-<档>/bg0.bin` 的查找顺序改为「先该表盘自己那一档」。
     *      **坐标会变**（foldoverfigure 的字形尺寸），必须重解析一次。
     * v7 = ① **补上两条缺失的绘制路径**：绕盒心旋转的模块位图（新字段 `modp=`）、
     *      逐位/单条 drawText 文字层（新字段 `dtext_*` / `stext_*` / `step_base` / `step_px`）；
     *      ＋ activity 的时间从系统字体兜底换成引擎声明的逐位 drawText 锚点（基线 411、字号 53）；
     *      ＋ balloon 的时间换成引擎声明的单条 drawText 锚点（居中 x=186、基线 360、字号 78）；
     *      ＋ healthcodeblack / minimalscaleblack 的步数文字改用引擎基线 + 引擎字号。
     *      **坐标会变**（这几张表盘的时间/步数位置与字号），必须重解析一次。
     *
     * <p><b>ver 8</b>（本轮：官方字体 + 官方字形）：plan.txt 新增 `glyph=style0`、
     * `font_time=` / `font_num=` / `txt&lt;i&gt;_font=` 四个**新增**字段（老字段名一个没删没改），
     * files/face/ 下新增 `g_0..9.png` 与 `font_*.ttf`。老 plan 里没有这些字段 ⇒ 渲染端
     * 逐项走改动前的路径，**不会画错**；但要让它们生效必须重解析一次（否则白装）。</p>
     *
     * <p><b>v6.19.75 不做版本推进</b>（PLAN_VER 保持 8）：本轮改的是**导出语义与渲染端**
     * （{@code StyleBin.argb} 的 fmt=9 由「白+alpha」更正为**不透明灰度** ⇒ g_&lt;k&gt;.png 就是官方渐变；
     * 渲染端数字优先用 g_&lt;k&gt;.png、缺失回退 num_&lt;k&gt;.png；拿不到值改画占位 {@code --}）
     * 与一个**新开关**，plan.txt 的**字段与值一个都没变**（officialbignumbers 两张只多一行解释性注释
     * {@code # glyph-fmt9:}）⇒ 已落盘的 plan.txt 直接可用，不必重解析。</p>
     *
     * <p>注：设备上**已经落盘的 {@code g_&lt;k&gt;.png}** 是按旧语义（白+alpha）写的。它在**纯黑底**
     * 上观感与新语义（不透明灰度）**完全一样**（白×alpha 叠黑 = 灰度值），所以不重导也不会画错；
     * 换一次表盘就会用新语义重写。想立刻让盘上的文件也正确，换一次表盘即可。</p>
     */
    static final int PLAN_VER = 41;  // v30：plan 多出 font_digit（表盘声明的段码字体）  // v29：txt_font  // v29：plan 多出 txt_font（表盘声明的系统字体族）  // v20：确保重抽带上 txt_y（v19 那次被同版本构建用掉了）  // v19：plan 多出 txt_y（style0 的默认桶 y 换算到本机桶）  // v18：txt_px 移出 daterow 的 if（第 3 次同类修正）  // v16：plan 多出 txt_px（从 dex+dimen 反推的文本行字号）  // v15：撤销逐盘适配（日期行字号/颜色/字体表行），plan 不再含 daterow_color  // v14：activity 日期行字体回到 sys-sans-en（盘内数字字体观感更差）  // v13：activity 日期行改用盘内数字字体（试）  // v12：plan 多出 daterow_color（引擎写死的日期行颜色）  // v11：日期行字体回到 NORMAL（BOLD 实测更宽）  // v10：字体表带样式（#bold）   // v9：字体表支持"系统族名"；plan 多出 font_date

    private AodPrefs() {
    }

    private static boolean getBool(Context c, String k, boolean def) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getBoolean(k, def);
    }

    private static void putBool(Context c, String k, boolean v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putBoolean(k, v).apply();
    }

    private static int getInt(Context c, String k, int def) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(k, def);
    }

    private static String getStr(Context c, String k, String def) {
        String v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getString(k, def);
        return v == null || v.length() == 0 ? def : v;
    }

    private static void putStr(Context c, String k, String v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putString(k, v).apply();
    }

    // ---------- 开关与外观 ----------

    static boolean isOn(Context c) {
        return getBool(c, P_ON, false);
    }

    static void setOn(Context c, boolean v) {
        putBool(c, P_ON, v);
    }

    /** 固定亮度档（false = 跟随环境光）。 */
    static boolean isFixed(Context c) {
        return getBool(c, P_FIXED, false);
    }

    static int level(Context c) {
        return clamp(getInt(c, P_LEVEL, 20), 1, 255);
    }

    /** 防烧屏偏移。 */
    static boolean isShift(Context c) {
        return getBool(c, P_SHIFT, true);
    }

    static int shiftAmp(Context c) {
        return clamp(getInt(c, P_SHIFT_AMP, 8), 0, 40);
    }

    // ---------- 时段 / 充电 ----------

    static boolean isSched(Context c) {
        return getBool(c, P_SCHED, true);
    }

    static int schedStart(Context c) {
        return clamp(getInt(c, P_SCHED_START, 23), 0, 23);
    }

    static int schedEnd(Context c) {
        return clamp(getInt(c, P_SCHED_END, 7), 0, 23);
    }

    /** 充电时视为未佩戴，不显示 AOD。 */
    static boolean isChargeSkip(Context c) {
        return getBool(c, P_CHARGE_SKIP, true);
    }

    /** 「跟随表盘变化」总开关（无障碍读表盘选择器）。 */
    static boolean isFollow(Context c) {
        return getBool(c, P_FOLLOW, true);
    }

    // ---------- 通知后自动回 AOD（v6.19.79）----------

    /**
     * 无障碍服务现在还需不需要干活：**「跟随表盘」∥「通知后自动回 AOD」**。
     *
     * <p>这里是一个必须修的旧坑：改之前 {@code NsxAccessibilityService.onAccessibilityEvent}
     * 的第一行是 {@code if (!isFollow(this)) return;} ——「跟随表盘」没开时**整个服务什么都不做**，
     * 新的"回 AOD"逻辑挂在它下面就会被一起短路（两个开关互不相干的，不能互相绑死）。</p>
     */
    static boolean a11yNeeded(Context c) {
        return isFollow(c) || isNotifyReturn(c);
    }

    static boolean isNotifyReturn(Context c) {
        return getBool(c, P_N_ON, true);
    }

    static void setNotifyReturn(Context c, boolean v) {
        putBool(c, P_N_ON, v);
    }

    /** 触发来源（只可能是三个取值之一，落盘值非法时一律当 window）。 */
    static String notifySrc(Context c) {
        String s = getStr(c, P_N_SRC, N_SRC_WINDOW);
        if (N_SRC_NOTIF.equals(s) || N_SRC_BOTH.equals(s)) {
            return s;
        }
        return N_SRC_WINDOW;
    }

    static void setNotifySrc(Context c, String v) {
        putStr(c, P_N_SRC, N_SRC_NOTIF.equals(v) || N_SRC_BOTH.equals(v) ? v : N_SRC_WINDOW);
    }

    /** 本版只用得上"无障碍看顶层窗口"这条口径：window 与 both 都包含它。 */
    static boolean notifySrcUsesWindow(Context c) {
        return !N_SRC_NOTIF.equals(notifySrc(c));
    }

    /** 延迟秒数（只可能是 {@link #NOTIFY_DELAYS} 里的值；非法值收敛到默认 5 s）。 */
    static int notifyDelay(Context c) {
        int v = getInt(c, P_N_DELAY, NOTIFY_DELAY_DEF);
        for (int d : NOTIFY_DELAYS) {
            if (d == v) {
                return d;
            }
        }
        return NOTIFY_DELAY_DEF;
    }

    static void setNotifyDelay(Context c, int v) {
        int use = NOTIFY_DELAY_DEF;
        for (int d : NOTIFY_DELAYS) {
            if (d == v) {
                use = v;
                break;
            }
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_N_DELAY, use).apply();
    }

    /** 延迟秒数在刻度尺上的刻度下标（0..5）。 */
    static int notifyDelayIndex(Context c) {
        int d = notifyDelay(c);
        for (int i = 0; i < NOTIFY_DELAYS.length; i++) {
            if (NOTIFY_DELAYS[i] == d) {
                return i;
            }
        }
        return 2;
    }

    /** 恢复动作（非法值一律当 top_back_home）。 */
    static String notifyAction(Context c) {
        String s = getStr(c, P_N_ACTION, N_ACT_TOP_BACK_HOME);
        if (N_ACT_TOP.equals(s) || N_ACT_TOP_BACK.equals(s)) {
            return s;
        }
        return N_ACT_TOP_BACK_HOME;
    }

    static void setNotifyAction(Context c, String v) {
        putStr(c, P_N_ACTION,
                N_ACT_TOP.equals(v) || N_ACT_TOP_BACK.equals(v) ? v : N_ACT_TOP_BACK_HOME);
    }

    /** 重要提醒（闹钟/倒计时/来电/来电/微信通话）在顶层时不抢回。默认开。 */
    static boolean keepAlerts(Context c) {
        return getBool(c, P_N_KEEP_ALERTS, true);
    }

    static void setKeepAlerts(Context c, boolean v) {
        putBool(c, P_N_KEEP_ALERTS, v);
    }

    /** 最多重试轮数（0..3，默认 2；0 = 只做一次尝试）。 */
    static int notifyRetry(Context c) {
        return clamp(getInt(c, P_N_RETRY, 2), 0, 3);
    }

    static void setNotifyRetry(Context c, int v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_N_RETRY, clamp(v, 0, 3)).apply();
    }

    /** 抢回时震动。默认关。 */
    static boolean notifyVibrate(Context c) {
        return getBool(c, P_N_VIBRATE, false);
    }

    static void setNotifyVibrate(Context c, boolean v) {
        putBool(c, P_N_VIBRATE, v);
    }

    /** AOD 期间保持常亮（实验性）。默认**开 = 与加这个开关之前逐字相同**。 */
    static boolean keepAwake(Context c) {
        return getBool(c, P_N_KEEP_AWAKE, true);
    }

    static void setKeepAwake(Context c, boolean v) {
        putBool(c, P_N_KEEP_AWAKE, v);
    }

    // ---------- 通知转发（v6.19.80，键名一律 nf_*，与旧键零冲突）----------
    //
    // 出口说明（见 verify\NF_FORWARD_EVIDENCE.md）：本机 SystemUI 只放行硬编码白名单里的包名，
    // 我们自己发通知也进不了通知栏 ⇒「转发」的出口是**本应用自己的收件箱**（本页的「最近通知」），
    // 不是系统通知栏。读取侧走 NotificationListenerService（一次授权、永久有效）。
    //
    // 默认值原则：除「自动收录」「忽略常驻」「忽略自己」「正文不落盘」外一律取"做得更少"的一侧；
    // 总开关 nf_on 默认**关** —— 未授权前它什么也不做，默认开反而会让人以为功能已生效。

    /** 通知转发总开关。默认**关**。 */
    static final String P_NF_ON = "nf_on";
    /** 授权方式：auto（直接写 secure 键，失败自动落 manual）/ manual（跳系统「通知使用权」页）。默认 auto。 */
    static final String P_NF_GRANT = "nf_grant";
    /** 未设置的默认是否推送。默认**关**（"没明确说就不推"）。 */
    static final String P_NF_DEFAULT_ALLOW = "nf_default_allow";
    /** 自动收录（推送过的 app 自动进"名单"）。默认**开**；只进名单，**不**自动进 nf_allow。 */
    static final String P_NF_AUTO_ADD = "nf_auto_add";
    /** 「全部应用」列表里是否显示系统应用。默认**关**。 */
    static final String P_NF_SHOW_SYSTEM = "nf_show_system";
    /** 是否保留静音（低重要度）通知。默认**关**。 */
    static final String P_NF_SHOW_SILENT = "nf_show_silent";
    /** 忽略常驻通知（FLAG_ONGOING_EVENT）。默认**开**。 */
    static final String P_NF_IGNORE_ONGOING = "nf_ignore_ongoing";
    /** 忽略本应用自己的通知。默认**开**。 */
    static final String P_NF_IGNORE_OWN = "nf_ignore_own";
    /** 正文不落盘（安全项）。默认**开** = 只写 pkg + postTime，正文连内存里也不缓存。 */
    static final String P_NF_NO_BODY = "nf_no_body";
    /** 保留条目上限。取值见 {@link #NF_MAXES}，默认 200。 */
    static final String P_NF_MAX = "nf_max";

    /** 授权方式的两个取值。 */
    static final String NF_GRANT_AUTO = "auto";
    static final String NF_GRANT_MANUAL = "manual";
    /** 保留条目上限的合法取值（顺序即胶囊顺序）。 */
    static final int[] NF_MAXES = {50, 100, 200, 500};
    /** 保留条目上限的默认值（也是越界值的收敛目标）。 */
    static final int NF_MAX_DEF = 200;

    /** 通知转发总开关（默认关）。 */
    static boolean nfOn(Context c) {
        return getBool(c, P_NF_ON, false);
    }

    static void setNfOn(Context c, boolean v) {
        putBool(c, P_NF_ON, v);
    }

    /** 授权方式（非法落盘值一律当 auto）。 */
    static String nfGrant(Context c) {
        String s = getStr(c, P_NF_GRANT, NF_GRANT_AUTO);
        return NF_GRANT_MANUAL.equals(s) ? NF_GRANT_MANUAL : NF_GRANT_AUTO;
    }

    static void setNfGrant(Context c, String v) {
        putStr(c, P_NF_GRANT, NF_GRANT_MANUAL.equals(v) ? NF_GRANT_MANUAL : NF_GRANT_AUTO);
    }

    /** 未设置的应用默认是否推送（默认关）。 */
    static boolean nfDefaultAllow(Context c) {
        return getBool(c, P_NF_DEFAULT_ALLOW, false);
    }

    static void setNfDefaultAllow(Context c, boolean v) {
        putBool(c, P_NF_DEFAULT_ALLOW, v);
    }

    /** 自动收录（默认开）。 */
    static boolean nfAutoAdd(Context c) {
        return getBool(c, P_NF_AUTO_ADD, true);
    }

    static void setNfAutoAdd(Context c, boolean v) {
        putBool(c, P_NF_AUTO_ADD, v);
    }

    /** 全部应用列表里显示系统应用（默认关）。 */
    static boolean nfShowSystem(Context c) {
        return getBool(c, P_NF_SHOW_SYSTEM, false);
    }

    static void setNfShowSystem(Context c, boolean v) {
        putBool(c, P_NF_SHOW_SYSTEM, v);
    }

    /** 保留静音通知（默认关）。 */
    static boolean nfShowSilent(Context c) {
        return getBool(c, P_NF_SHOW_SILENT, false);
    }

    static void setNfShowSilent(Context c, boolean v) {
        putBool(c, P_NF_SHOW_SILENT, v);
    }

    /** 忽略常驻通知（默认开）。 */
    static boolean nfIgnoreOngoing(Context c) {
        return getBool(c, P_NF_IGNORE_ONGOING, true);
    }

    static void setNfIgnoreOngoing(Context c, boolean v) {
        putBool(c, P_NF_IGNORE_ONGOING, v);
    }

    /** 忽略本应用自己的通知（默认开）。 */
    static boolean nfIgnoreOwn(Context c) {
        return getBool(c, P_NF_IGNORE_OWN, true);
    }

    static void setNfIgnoreOwn(Context c, boolean v) {
        putBool(c, P_NF_IGNORE_OWN, v);
    }

    /** 正文不落盘（安全项，默认开）。 */
    static boolean nfNoBody(Context c) {
        return getBool(c, P_NF_NO_BODY, true);
    }

    static void setNfNoBody(Context c, boolean v) {
        putBool(c, P_NF_NO_BODY, v);
    }

    /** 保留条目上限（只可能是 {@link #NF_MAXES} 里的值；非法值收敛到 200）。 */
    static int nfMax(Context c) {
        int v = getInt(c, P_NF_MAX, NF_MAX_DEF);
        for (int m : NF_MAXES) {
            if (m == v) {
                return m;
            }
        }
        return NF_MAX_DEF;
    }

    static void setNfMax(Context c, int v) {
        int use = NF_MAX_DEF;
        for (int m : NF_MAXES) {
            if (m == v) {
                use = v;
                break;
            }
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putInt(P_NF_MAX, use).apply();
    }

    /** 保留条目上限在胶囊排上的下标（0..3）。 */
    static int nfMaxIndex(Context c) {
        int v = nfMax(c);
        for (int i = 0; i < NF_MAXES.length; i++) {
            if (NF_MAXES[i] == v) {
                return i;
            }
        }
        return 2;
    }

    /**
     * 秒针。默认**关**：本机不是 LTPO 屏，整张表盘 1Hz 重绘明显费电；
     * 关掉之后除秒针外的所有元素都只在每分钟动一次。
     */
    static boolean isSecond(Context c) {
        return getBool(c, P_SECOND, false);
    }

    static long lastCapture(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getLong(P_LAST_CAP, 0);
    }

    static void markCaptured(Context c) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putLong(P_LAST_CAP, System.currentTimeMillis()).apply();
    }

    // ---------- 内容来源：跟随表盘 / 内置模板（新增，不动已有键的语义）----------

    /**
     * true = AOD 用「内置模板」渲染（艾凡 12 套样式）；false = 「跟随表盘」。
     *
     * **默认 false** —— 与加这个开关之前的行为逐字节一致：老用户升级上来仍然是
     * 合成表盘 / 静态图 / 数字时钟那条老链路。
     */
    static boolean isTemplate(Context c) {
        return getBool(c, P_TPL_SRC, false);
    }

    static void setTemplate(Context c, boolean v) {
        putBool(c, P_TPL_SRC, v);
    }

    /** 内置模板下标 0..11（越界一律夹回，杜绝参数表读崩）。 */
    static int template(Context c) {
        return clamp(getInt(c, P_TPL_IDX, 0), 0, AodStyle.COUNT - 1);
    }

    static void setTemplateIndex(Context c, int v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_TPL_IDX, clamp(v, 0, AodStyle.COUNT - 1)).apply();
    }

    /**
     * 视频表盘回退（v6.19.71）：来源 = 跟随表盘、**且当前表盘是视频表盘**时，
     * AOD 改用**用户已选中的那套内置样式**渲染（判据见 {@link FacePlan#videoIn}：
     * 表盘 APK 里有 {@code res/raw/*.mp4}）。
     *
     * **默认 true** —— 视频表盘的画面来自视频帧，合成路径只拿得到 bg + 零星模块
     *（diptyque/mobius/swelldial 连时间层都没有），画出来就是用户说的「半成品脸」；
     * 回退到内置样式至少是一张完整、能看时间的脸。
     *
     * 关掉它 = 回到加这个开关之前的行为（合成路径逐字节不变）：
     * AodContentView.build() 里是 {@code isVideoFallback() && isVideoFace()}，
     * 开关关掉时短路，连 APK 都不读。
     */
    static boolean isVideoFallback(Context c) {
        return getBool(c, P_VIDEO_TPL, true);
    }

    static void setVideoFallback(Context c, boolean v) {
        putBool(c, P_VIDEO_TPL, v);
    }

    // ---------- 缺失值画占位（v6.19.75）----------

    /**
     * 运行时拿不到值的**已声明数据位**画占位 {@code --}（图形类画该控件自己的最低档）。
     *
     * <p><b>默认 true</b>：用户明确要求「有总比空着好」，此前「宁可不画」的口径按这一条改掉。</p>
     *
     * <p>只影响**渲染端已经画的那几个位**（{@code cmp=}/{@code step_}/{@code bat_}/{@code kcal_}），
     * 占位只可能是 {@code --}：**绝不折算、绝不写 0 冒充真实值**（步数显示 0 时是真 0，照旧画 "0"）。</p>
     *
     * <p>关掉 = 回到加这个开关之前的行为（拿不到值就整项不画）。与「不编数值」的旧口径相比，
     * 唯一多出来的东西就是 {@code --} 本身。</p>
     *
     * <p><b>本次交付故意不在设置页加控件</b>：那一页即将整体重构成「三大类 + 二级菜单」的磁贴风格，
     * 现在加一行只会被立刻替换掉。偏好键 / 默认值 / 中英文案（{@code R.string.aod_miss_ph*}）都已备好，
     * 新页面直接接 {@link #setMissPlaceholder} 即可；在此之前按默认值（开）生效。</p>
     */
    static boolean isMissPlaceholder(Context c) {
        return getBool(c, P_MISS_PH, true);
    }

    static void setMissPlaceholder(Context c, boolean v) {
        putBool(c, P_MISS_PH, v);
    }

    // ---------- 表盘渲染器（v6.19.91）----------

    /**
     * 是否走**运行时通用渲染器**（{@link StyleView} 直接读 {@code style0.bin}）。**默认 true**。
     *
     * <p>关掉 = 完全回到旧的分层合成（plan.txt），用于对比与回滚。
     * 渲染端只在 {@code FaceView.load()} 里读一次；改完要重建视图才生效。</p>
     */
    static boolean isStyleRuntime(Context c) {
        return getBool(c, P_STYLE_RT, true);
    }

    static void setStyleRuntime(Context c, boolean v) {
        putBool(c, P_STYLE_RT, v);
    }

    // ---------- 子组件降白（防烧屏）----------

    /**
     * 子组件亮度上限（%）。**默认 100**（= 不降白 = 与改动前逐像素相同）；越界一律夹回 0..100。
     *
     * <p>设置页的滑块直接读写这个值；渲染端在 FaceView.load() 里读一次（onDraw 是最烫的路径，
     * 不在每帧读 SharedPreferences），改完调 {@code FaceView.subDimLive()} 立刻生效。</p>
     */
    static int subDim(Context c) {
        return clamp(getInt(c, P_SUB_DIM, 100), 0, 100);
    }

    static void setSubDim(Context c, int v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_SUB_DIM, clamp(v, 0, 100)).apply();
    }

    /**
     * 「亮度上限 %」→ 0..255 的灰度系数。
     *
     * <p><b>纯函数</b>（不碰 Context），渲染端与离线台共用同一份判据 —— 与
     * {@link FacePlan#placeholder} / {@code glyphUsable} 同一套路，避免两边各写各的式子。</p>
     *
     * <p>100% → 255（**恒等**：渲染端在 255 时走早退，不做任何颜色运算）；
     * 60% → 153（白色 255,255,255 → 暗白 153,153,153）；0% → 0（子组件全黑）。
     * 取整是**向下**截断，所以任何百分数都不会算出比设定值更亮的系数。</p>
     */
    static int dimLevel(int percent) {
        int p = clamp(percent, 0, 100);
        return p * 255 / 100;
    }

    /**
     * 时间层也一起降白（v6.19.81）。**默认关 = 不动时间 = 与加这个开关之前逐像素相同**。
     *
     * <p>为什么要给它一个独立开关：用户原话是「仅仅影响子组件，**表盘和指针不受影响**」，
     * 而数字表盘上的 HH:MM 既是「表盘主体」的一次绘制、又是整张脸上**面积最大、烧屏风险最高的
     * 白色区域**。两者冲突时不给用户拍板，而是给开关：默认按用户原话（时间不动），
     * 需要连时间一起压暗的人自己打开。</p>
     *
     * <p>只作用于 <b>3 条时间绘制路径</b>（{@code drawTimeText} 系统字体兜底 /
     * {@code drawDeclaredTime} 引擎声明的逐位与单条文本层 / {@code drawDigits} 的数字字形与冒号）；
     * <b>指针（{@code drawHands}/{@code hand}/{@code spin}）永远不在它的作用范围内</b> ——
     * 那几条路径与降白的两个入口无交集（方法级归属断言见 verify/plan_dump/subdim_test.txt）。</p>
     *
     * <p>关着的时候：三条路径拿到的仍是 {@code Color.WHITE} / 改动前那只画笔本身；
     * 开着的时候：{@code Color.WHITE} 过 {@code subColor(...)}、字形位图那条把绘制画笔换成
     * {@code subBmp(paint)}。强度仍是上面那个 0..100 的 {@link #P_SUB_DIM}（两个开关不各带一套系数）。</p>
     */
    static final String P_SUB_DIM_TIME = "aod_sub_dim_time";

    static boolean isSubDimTime(Context c) {
        return getBool(c, P_SUB_DIM_TIME, false);
    }

    static void setSubDimTime(Context c, boolean v) {
        putBool(c, P_SUB_DIM_TIME, v);
    }

    // ---------- AOD 亮度跟随 / 采样频率 / 与自动亮度的冲突策略（v6.19.82）----------
    //
    // 用户原话：AOD 的亮度调节与采样频率「参考隔壁板块的自动亮度设计」；而两边的关系要给出
    // 「AOD 优先（那边暂时不生效 + 提示 + 跳转）」还是「采用相同的采样频率」的选择开关。
    //
    // 三个键的默认值都取**不改变结果**的一侧：
    //  · {@link #P_AUTO_MAX} 默认 40 = 改动前写死的那个上限（原式 `1 + round(pos * 39)`）；
    //  · {@link #P_POLICY} 默认 aod_first = 改动前那套「AOD 期间自动亮度主动停采样」的隐式行为，
    //    只是补上了原本完全缺失的提示与跳转（运行行为等价、UI 有新增）；
    //  · {@link #P_SAMPLE_SEC} 默认 15 与 {@link AutoBrightService#preSeconds} 的默认档同值。

    /** AOD 自动档的上限档位（1~255）。默认 40 —— 与改动前写死的上限一致。 */
    static final String P_AUTO_MAX = "aod_auto_max";
    /** AOD 显示期间的采样间隔（秒）。取值见 {@link #SAMPLE_SECS}，默认 15。 */
    static final String P_SAMPLE_SEC = "aod_sample_sec";
    /**
     * AOD 与自动亮度板块的冲突策略。取值见下面三个常量，默认 {@link #POL_AOD_FIRST}。
     *
     * <p>键名用 {@code ab_} 前缀是刻意的：它同时被两个板块读（AOD 侧决定采不采样、
     * 自动亮度页决定提示什么），按设计文档的命名归到「跨板块」那一类。</p>
     */
    static final String P_POLICY = "ab_aod_policy";

    /** AOD 优先：AOD 显示期间由熄屏显示接管亮度，自动亮度板块的选项暂不生效（**默认**）。 */
    static final String POL_AOD_FIRST = "aod_first";
    /** 采样频率共用：AOD 与「熄屏预调」用同一份采样参数（改任一边两边都变）。 */
    static final String POL_SHARED = "shared_sample";
    /** 各自独立（**不推荐**）：AOD 不跟随环境光，退回改动前的一帧残值。 */
    static final String POL_INDEPENDENT = "independent";

    /** AOD 采样间隔的合法档位（顺序即刻度尺顺序）。 */
    static final int[] SAMPLE_SECS = {5, 10, 15, 30, 60};
    /** AOD 采样间隔的默认秒数（也是越界值的收敛目标）。 */
    static final int SAMPLE_SEC_DEF = 15;
    /** AOD 自动档上限的默认档位（= 改动前写死的 40）。 */
    static final int AUTO_MAX_DEF = 40;

    /** AOD 自动档上限（越界一律夹回 1~255，与固定档同一个量程）。 */
    static int autoMax(Context c) {
        return clamp(getInt(c, P_AUTO_MAX, AUTO_MAX_DEF), 1, 255);
    }

    static void setAutoMax(Context c, int v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_AUTO_MAX, clamp(v, 1, 255)).apply();
    }

    /** AOD 采样间隔（秒）：只可能是 {@link #SAMPLE_SECS} 里的值；非法落盘值收敛到 15 s。 */
    static int sampleSec(Context c) {
        int v = getInt(c, P_SAMPLE_SEC, SAMPLE_SEC_DEF);
        for (int s : SAMPLE_SECS) {
            if (s == v) {
                return s;
            }
        }
        return SAMPLE_SEC_DEF;
    }

    static void setSampleSec(Context c, int v) {
        int use = SAMPLE_SEC_DEF;
        for (int s : SAMPLE_SECS) {
            if (s == v) {
                use = v;
                break;
            }
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_SAMPLE_SEC, use).apply();
    }

    /** 冲突策略（非法落盘值一律当 AOD 优先）。 */
    static String aodPolicy(Context c) {
        String s = getStr(c, P_POLICY, POL_AOD_FIRST);
        return POL_SHARED.equals(s) || POL_INDEPENDENT.equals(s) ? s : POL_AOD_FIRST;
    }

    static void setAodPolicy(Context c, String v) {
        putStr(c, P_POLICY,
                POL_SHARED.equals(v) || POL_INDEPENDENT.equals(v) ? v : POL_AOD_FIRST);
    }

    /** 采样参数是否与「熄屏预调」共用同一份（{@link #POL_SHARED}）。 */
    static boolean sharedSample(Context c) {
        return POL_SHARED.equals(aodPolicy(c));
    }

    /**
     * AOD 显示期间是否自己采光跟随环境光。
     *
     * <p>{@link #POL_INDEPENDENT} = 不跟随 —— 退回改动前的行为：AOD 全程用进 AOD 那一帧的
     * 残值（由自动亮度服务的熄屏预调采到的那一帧），既不轮询传感器也不重算亮度。</p>
     */
    static boolean follow(Context c) {
        return !POL_INDEPENDENT.equals(aodPolicy(c));
    }

    // ---------- 表盘小功能：步数 / 心率（v6.19.66）----------

    /**
     * 心率读取间隔（秒）。**默认 300（5 分钟）**：心率传感器是全表盘里最费电的一个，
     * 所以默认「每 5 分钟开一次、拿到值立刻关」，用户以后可以自己调（0 = 不自动读）。
     * 允许值只有下面这几个档，越界一律夹回默认档，杜绝把传感器挂死。
     */
    static int heartSec(Context c) {
        int v = getInt(c, P_HR_SEC, 300);
        return v == 0 || v == 60 || v == 300 || v == 900 || v == 1800 ? v : 300;
    }

    static void setHeartSec(Context c, int v) {
        int g = v == 0 || v == 60 || v == 300 || v == 900 || v == 1800 ? v : 300;
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putInt(P_HR_SEC, g).apply();
    }

    /** 步数当日基线（开机累计值；-1 = 还没落盘）。 */
    static long stepBase(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getLong(P_STEP_BASE, -1L);
    }

    static int stepDay(Context c) {
        return getInt(c, P_STEP_DAY, -1);
    }

    static void setStepBase(Context c, long base, int day) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putLong(P_STEP_BASE, base).putInt(P_STEP_DAY, day).apply();
    }

    /** 已落盘的 plan.txt 是哪一代（0 = 老版本装的，没有小功能位置字段）。 */
    static int planVer(Context c) {
        return getInt(c, P_PLAN_VER, 0);
    }

    static void setPlanVer(Context c, int v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putInt(P_PLAN_VER, v).apply();
    }

    /** 表盘截图 / 自选图的落盘路径（优先应用外部目录，失败回退内部 files）。 */
    static String facePath(Context c) {
        File d = c.getExternalFilesDir(null);
        if (d == null) {
            d = c.getFilesDir();
        }
        return new File(d, "aod_face.png").getAbsolutePath();
    }

    /** 当前小时是否落在时段内（支持跨零点，例如 23~7）。 */
    static boolean inSchedule(Context c) {
        if (!isSched(c)) {
            return true;
        }
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int s = schedStart(c);
        int e = schedEnd(c);
        if (s == e) {
            return true;
        }
        return s < e ? (h >= s && h < e) : (h >= s || h < e);
    }

    /** 是否插着充电（读当前电量广播，不注册常驻接收器）。 */
    static boolean plugged(Context c) {
        try {
            Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                return b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 离腕关闭：主开关（默认关 = 不改变现状）。 */
    static boolean isOffBody(Context c) {
        return getBool(c, P_OFFBODY, false);
    }

    static void setOffBody(Context c, boolean v) {
        putBool(c, P_OFFBODY, v);
    }

    /** 判定源：只可能是 {@link #OB_SRCS} 里的值；非法落盘值收敛回 auto。 */
    static String offBodySrc(Context c) {
        String v = getStr(c, P_OFFBODY_SRC, OB_SRC_AUTO);
        for (String s : OB_SRCS) {
            if (s.equals(v)) {
                return v;
            }
        }
        return OB_SRC_AUTO;
    }

    static void setOffBodySrc(Context c, String v) {
        String out = OB_SRC_AUTO;
        for (String s : OB_SRCS) {
            if (s.equals(v)) {
                out = v;
            }
        }
        putStr(c, P_OFFBODY_SRC, out);
    }

    /** 连续判定次数（1~5，默认 2）。 */
    static int offBodyN(Context c) {
        return clamp(getInt(c, P_OFFBODY_N, OB_N_DEF), OB_N_MIN, OB_N_MAX);
    }

    static void setOffBodyN(Context c, int v) {
        clampPut(c, P_OFFBODY_N, v, OB_N_MIN, OB_N_MAX);
    }

    /** 宽限秒数（0~60，默认 15）。 */
    static int offBodyGrace(Context c) {
        return clamp(getInt(c, P_OFFBODY_GRACE, OB_GRACE_DEF), 0, OB_GRACE_MAX);
    }

    static void setOffBodyGrace(Context c, int v) {
        clampPut(c, P_OFFBODY_GRACE, v, 0, OB_GRACE_MAX);
    }

    /**
     * 心率突发间隔（秒）：只可能是 {@link #OB_SECS} 里的挡位，<b>非法值一律收敛回 {@link #OB_SEC_DEF}</b>。
     *
     * <p>落盘值被外力改坏（手改 prefs、旧版本残留）时不能把传感器挂死，所以读的一侧也要收敛。</p>
     */
    static int offBodySec(Context c) {
        int v = getInt(c, P_OFFBODY_SEC, OB_SEC_DEF);
        for (int s : OB_SECS) {
            if (s == v) {
                return v;
            }
        }
        return OB_SEC_DEF;
    }

    static void setOffBodySec(Context c, int v) {
        int out = OB_SEC_DEF;
        for (int s : OB_SECS) {
            if (s == v) {
                out = v;
            }
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putInt(P_OFFBODY_SEC, out).apply();
    }

    private static void clampPut(Context c, String k, int v, int lo, int hi) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(k, clamp(v, lo, hi)).apply();
    }

    /**
     * 现在是否该显示 AOD：开关开 + 在时段内 + 没在充电（或未启用充电暂停）
     * **+ 没有确凿判到"未佩戴"**（v6.19.83 追加，只追加不移除）。
     *
     * <p>最后一项的真实判据在 {@link WearState#shouldShow}：它只在"确凿未佩戴"时返回 false，
     * 未开启本功能 / 传感器缺失 / 没权限 / 还没拿到证据时**一律 true**（fail-open）。
     * 外面再包一层 try/catch —— 判定模块任何意外都必须落回"照常显示"。</p>
     */
    static boolean shouldShowNow(Context c) {
        return isOn(c) && inSchedule(c) && !(isChargeSkip(c) && plugged(c)) && wearOk(c);
    }

    /** 离腕判据的安全包装：任何异常、任何"判不出来"都当作佩戴（= 照常显示）。 */
    private static boolean wearOk(Context c) {
        try {
            return WearState.shouldShow(c);
        } catch (Throwable t) {
            return true;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
