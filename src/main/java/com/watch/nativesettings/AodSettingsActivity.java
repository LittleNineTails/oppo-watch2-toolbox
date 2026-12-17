package com.watch.nativesettings;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 熄屏显示（AOD）设置入口（v6.19.78：重构成「三大类 + 二级菜单」）。
 *
 * <p>顶层只留三样东西：主开关 + 状态卡 + 六个入口行。原来的 20 来行控件全部按大类搬进二级页：</p>
 * <ul>
 *   <li>三个「表盘来源」大类（互斥，行上直接标出当前生效的那一个）：
 *       跟随表盘 {@link AodFollowActivity} / 自定义图片表盘 {@link AodPicActivity} /
 *       内置默认表盘 {@link AodTplActivity}</li>
 *   <li>三个「参数」分组：显示效果 {@link AodDisplayActivity} / 时间与场景 {@link AodSceneActivity} /
 *       数据 {@link AodDataActivity}</li>
 * </ul>
 *
 * <p><b>偏好键与默认值一个都没动</b>（AodPrefs 只读，键名/默认值/落盘格式全都不变），
 * 二级页也没有新增或改名任何偏好。</p>
 *
 * <p>抓表盘 / 自选图 / 屏幕捕获授权这几条链路是多页共用的，所以以静态工具方法的形式留在这里
 * （与 {@code AodScreenActivity.refreshIfVisible} 同一种做法）——不新开非 Activity 的类，
 * 避免把「共用工具」散到任务边界之外。</p>
 */
public class AodSettingsActivity extends Activity {

    /**
     * 防烧屏幅度的新量程上限（px）。键名与 AodPrefs 里的默认值都没动，见 {@link #shiftAmpUi}。
     */
    static final int SHIFT_AMP_MAX = 5;

    static final int REQ_PICK = 0x4141;
    static final int REQ_PROJ = 0x4142;

    private TextView status;
    private SwitchView mainSw;
    private View followRow, picRow, tplRow, dispRow, sceneRow, dataRow;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /**
     * 视频表盘回退当下是否真的在生效 —— 每次 onResume 只算一次。
     * 判定要打开表盘 APK 扫一遍 res/raw/*.mp4（FacePlan.isVideoFace），
     * 不能放进每 1.5 秒一次的 render()：判定「拿不到」时它不进缓存，会变成每 1.5 秒扫一次 APK。
     */
    private boolean videoFallbackNow;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod);
        android.widget.LinearLayout box =
                (android.widget.LinearLayout) findViewById(R.id.aod_box);

        Ui.titleBar(this, box, getString(R.string.tile_aod), getString(R.string.help_aod));
        status = Ui.statusCard(box);

        mainSw = Ui.switchRow(box, "watch", Ui.PURPLE, getString(R.string.tile_aod), null,
                getString(R.string.help_aod), new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setOn(AodSettingsActivity.this, checked);
                        if (checked) {
                            AodEngineService.start(AodSettingsActivity.this);
                            if (ScreenCap.supported(AodSettingsActivity.this)
                                    && !ScreenCap.granted()) {
                                ui.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (ScreenCap.supported(AodSettingsActivity.this)
                                                && !ScreenCap.granted()) {
                                            requestProjection(AodSettingsActivity.this, REQ_PROJ);
                                        }
                                    }
                                }, 600);
                            }
                        } else {
                            AodEngineService.stop(AodSettingsActivity.this);
                        }
                        render();
                    }
                });

        // ── 三大类：表盘来源（互斥，行上带「当前使用」标记）──────────────
        Ui.section(box, getString(R.string.aod_sec_face_src));
        followRow = Ui.row(box, "sync", Ui.CYAN, getString(R.string.aod_cat_follow), null,
                getString(R.string.aod_follow_info), go(AodFollowActivity.class));
        picRow = Ui.row(box, "image", Ui.BLUE, getString(R.string.aod_cat_pic), null,
                getString(R.string.aod_pick_info), go(AodPicActivity.class));
        tplRow = Ui.row(box, "palette", Ui.PURPLE, getString(R.string.aod_cat_tpl), null,
                getString(R.string.aod_src_tpl_info), go(AodTplActivity.class));

        // ── 手动重新同步 ────────────────────────────────────────
        // 为什么需要：plan.txt 只在【换表盘】时重建，而新版可能新增了解析字段（例如 daterow）。
        // 以前只能靠"切到别的表盘再切回来"触发，很不方便，所以这里给一个独立入口。
        Ui.row(box, "refresh", Ui.GREEN, "重新同步表盘数据", "重建 plan.txt（读到新字段后立即生效）",
                "重新读取当前跟随的表盘 APK：重新解析 style0.bin / configs JSON / 预览图，"
                        + "重建 plan.txt 并刷新 AOD。换版本或改了表盘资源后点这里，不用来回切表盘。",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        resyncNow();
                    }
                });

        // ── 引擎探针（可行性验证，不影响现有链路）──────────────
        // 目的：验证能不能直接在我们进程里跑官方表盘引擎；若可行则可彻底告别逆向合成。
        Ui.row(box, "probe", Ui.AMBER, "引擎探针（试验）", "验证能否直接运行官方表盘引擎",
                "只在日志里输出结果，不改变任何现有行为。",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String pkg = FaceArt.currentPkg(AodSettingsActivity.this);
                        EngineProbe.run(AodSettingsActivity.this, pkg);
                        toast(AodSettingsActivity.this, "探针已启动，看日志 probe:");
                    }
                });

        // ── 表盘级自动校准 ─────────────────────────────────────
        // 有一类表盘把时间交给引擎自己画，字号/坐标只存在于引擎代码或 UFL 位图字体里，
        // style0 / configs / arsc 都没有声明（实证 reanadigi：我们 23px，官方约 33px）。
        // 这类盘没法读、只能量 ⇒ 这里让应用自己去官方表盘上量一次，结果按包名存运行期数据。
        Ui.row(box, "calibrate", Ui.GREEN, "校准当前表盘", "切到官方表盘后自动量字号/位置并保存",
                "点这里 → 切到官方的同一张表盘 → 无障碍服务截到图后自动测量时间文字的大小与位置，"
                        + "按包名保存。之后这张盘的数字就会按官方比例显示，无需再操作。",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        calibrateNow();
                    }
                });

        // ── 另外三个分组：参数类设置 ───────────────────────────────
        Ui.section(box, getString(R.string.aod_sec_more));
        dispRow = Ui.row(box, "brightness_high", Ui.AMBER, getString(R.string.aod_cat_display),
                null, getString(R.string.aod_display_info), go(AodDisplayActivity.class));
        sceneRow = Ui.row(box, "timer", Ui.TEAL, getString(R.string.aod_cat_scene), null,
                getString(R.string.aod_scene_info), go(AodSceneActivity.class));
        dataRow = Ui.row(box, "dashboard", Ui.INDIGO, getString(R.string.aod_cat_data), null,
                getString(R.string.aod_data_info), go(AodDataActivity.class));

        shiftAmpUi(this);       // 存量 8/16 px 收敛到新量程（幂等，只写一次）
        render();
    }

    /** 顶层六个入口行都是「点一下进二级页」，写法统一在这里。 */
    private View.OnClickListener go(final Class<?> page) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(AodSettingsActivity.this, page));
            }
        };
    }

    /**
     * 防烧屏幅度：读出来给界面用，并把**越出新量程的存量值**收敛到上限。
     *
     * <p>键名（{@code AodPrefs.P_SHIFT_AMP}）与 AodPrefs 里的默认值一个都没动 ——
     * 这里只把 4/8/16 时代落盘的 8、16 夹到 {@link #SHIFT_AMP_MAX}。不夹的话
     * 界面按 0-5 px 显示、画面却仍按 8 px 在跳，读数与真正生效的偏移量就对不上了。</p>
     *
     * <p>由顶层页与「显示效果」页各调一次；写一次即收敛（再次调用不再写盘）。</p>
     */
    static int shiftAmpUi(Context c) {
        int amp = AodPrefs.shiftAmp(c);
        if (amp > SHIFT_AMP_MAX) {
            amp = SHIFT_AMP_MAX;
            c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putInt(AodPrefs.P_SHIFT_AMP, amp).apply();
        }
        return amp;
    }

    // ==================== 多页共用的抓取 / 授权链路 ====================

    /** 弹出系统屏幕捕获授权框（顶层首次开启会顺带引导，跟随表盘页也单独有一行入口）。 */
    static void requestProjection(Activity a, int req) {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    a.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                toast(a, a.getString(R.string.aod_proj_fail));
                return;
            }
            a.startActivityForResult(mpm.createScreenCaptureIntent(), req);
        } catch (Throwable t) {
            toast(a, a.getString(R.string.aod_proj_fail));
        }
    }

    /** 屏幕捕获授权的回包处理；返回 true = 这个 req 由这里处理掉了。 */
    static boolean onProjectionResult(Activity a, int req, int res, Intent data) {
        if (req != REQ_PROJ) {
            return false;
        }
        if (res == RESULT_OK && data != null) {
            ScreenCap.grant(res, data);
            toast(a, a.getString(R.string.aod_proj_ok));
        } else {
            toast(a, a.getString(R.string.aod_proj_fail));
        }
        return true;
    }

    /**
     * 立即抓取表盘：有屏幕捕获授权走授权路径，否则回退无线 ADB。两条路都会回到调用页并回调 done。
     *
     * <p>逐字保留原有行为差异：只有无线 ADB 那条路在成功后会清掉「合成表盘」的包名标记
     * （明确抓了新图 ⇒ 图优先），屏幕捕获那条路不清。</p>
     */
    static void grabFace(final Activity a, final Runnable done) {
        if (ScreenCap.granted()) {
            grabViaProjection(a, done);
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = AodCapture.captureNow(a);
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            FaceArt.sp(a).edit().putString(FaceArt.P_PKG, "").apply();
                        }
                        toast(a, a.getString(ok
                                ? R.string.aod_capture_ok : R.string.aod_capture_fail));
                        if (done != null) {
                            done.run();
                        }
                    }
                });
            }
        }).start();
    }

    /** 屏幕捕获路径：调用页临时退后露出真实表盘 → 抓一帧 → 回到调用页。 */
    private static void grabViaProjection(final Activity a, final Runnable done) {
        try {
            a.moveTaskToBack(true);
        } catch (Throwable ignored) {
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(900);          // 等 launcher 表盘重新绘制
                } catch (InterruptedException ignored) {
                }
                Bitmap bm = ScreenCap.grab(a, 120);
                final boolean ok = bm != null && ScreenCap.save(a, bm);
                ScreenCap.release();
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        bringSelfBack(a);
                        toast(a, a.getString(ok
                                ? R.string.aod_capture_ok : R.string.aod_capture_fail));
                        if (done != null) {
                            done.run();
                        }
                    }
                });
            }
        }, "aod-cap").start();
    }

    private static void bringSelfBack(Activity a) {
        try {
            Intent i = new Intent(a, a.getClass());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            a.startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把选中的图片复制为 AOD 表盘图（简单校验能否解码）。
     * 自选图页（AodPicActivity）复用；成功后同样退出「合成表盘」模式，图优先。
     */
    static boolean copyAsAodFace(Context c, String src) {
        try {
            File in = new File(src);
            if (!(in.exists() && in.length() > 0)) {
                return false;
            }
            if (BitmapFactory.decodeFile(src) == null) {
                return false;
            }
            File dst = new File(AodPrefs.facePath(c));
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            java.io.FileInputStream ins = new java.io.FileInputStream(in);
            java.io.FileOutputStream outs = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int n;
            while ((n = ins.read(buf)) > 0) {
                outs.write(buf, 0, n);
            }
            outs.close();
            ins.close();
            c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putLong(AodPrefs.P_LAST_CAP, System.currentTimeMillis()).apply();
            FaceArt.sp(c).edit().putString(FaceArt.P_PKG, "").apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static void toast(Context c, String s) {
        android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    // ==================== 生命周期 ====================

    @Override
    protected void onResume() {

        super.onResume();
        autoProbe();   // 临时：跑一次引擎探针（测完删除）
        // 视频表盘回退：判定要读表盘 APK，所以只在进页面时算一次，render() 里只读结果
        videoFallbackNow = !AodPrefs.isTemplate(this)
                && AodPrefs.isVideoFallback(this)
                && FacePlan.isVideoFace(this, FaceArt.currentPkg(this));
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 300);
        render();
        upgradePlan();
    }

    /**
     * 一次性升级：老版本落盘的 plan.txt 里没有「小功能位置」这些字段（step_x / kcal_ / cmp，以及后来的
     * bat_ / date_），而 plan.txt 只在换表盘时重解析 —— 不补这一次，用户装了新版在当前表盘上
     * 也看不到数值，得先手动换一次表盘。所以进设置页时补做一次（放后台线程：解析要跑图像分析，会卡 UI）。
     * 失败静默、下次进页面再试；优先级是「手测兜底 &gt; 引擎 dimen(476x402) &gt; style0.bin &gt; configs JSON
     * &gt; 预览图反推」（见 FacePlan.engineLayout）；v4 起坐标会变（引擎值覆盖 / 模块成组容差修正），故需重解析。
     */
    /**
     * 手动「重新同步表盘数据」：强制重跑 {@link FaceArt#extract}，重建 plan.txt。
     *
     * <p>与 {@link #upgradePlan()} 的区别：那个只在 planVer 落后时跑一次（自动升级），
     * 这个是用户主动点、**每次都会跑**（用于验证新解析字段、或表盘资源更新后立即生效）。</p>
     */
    /**
     * 开始一次「表盘级自动校准」：让应用自己量出时间文字的字号与位置。
     *
     * <p>流程：点这里 → 切到官方的同一张表盘 → 无障碍服务截到图后自动测量并保存
     * （见 {@link FaceCal}）。结果按包名存运行期数据，源码里没有逐盘常量。</p>
     */
    /** 临时：设置页打开时自动跑一次引擎探针（测完删除）。 */
    /** 临时：用官方引擎渲染几张表盘预览图（验证用；合成链路完全不动）。 */
    private void enginePreviewAll() {
        final String[] faces = new String[]{
                "com.heytap.wearable.watchface.reanadigi",
                "com.heytap.wearable.watchface.healthscale",
                "com.heytap.wearable.watchface.activity",
                "com.heytap.wearable.watchface.officialbignumbers",
                "com.heytap.wearable.watchface.photographerpointer",
        };
        for (final String p : faces) {
            EngineRender.renderAsync(this, p);
        }
    }

    private void autoProbe() {
        try {
            EngineRender.dumpFramework(this);   // 临时：确认布局类是否抽象
        } catch (Throwable ignored) {
        }
    }

    private void calibrateNow() {
        String pkg = FaceArt.currentPkg(this);
        if (pkg == null || pkg.length() == 0) {
            toast(this, "还没选择跟随的表盘");
            return;
        }
        FaceCal.begin(this);
        toast(this, "请切到官方表盘，1~2 秒后自动测量并保存");
    }

    private void resyncNow() {
        final String pkg = FaceArt.currentPkg(this);
        if (pkg == null || pkg.length() == 0) {
            toast(this, "还没选择跟随的表盘");
            return;
        }
        toast(this, "正在重新同步…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = FaceArt.extract(AodSettingsActivity.this, pkg);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            AodPrefs.setPlanVer(AodSettingsActivity.this, AodPrefs.PLAN_VER);
                            toast(AodSettingsActivity.this, "已重新同步：" + FaceArt.label(
                                    AodSettingsActivity.this, pkg));
                        } else {
                            toast(AodSettingsActivity.this, "同步失败：读不到表盘资源");
                        }
                        render();
                    }
                });
            }
        }).start();
    }

    private void upgradePlan() {
        try {
            android.util.Log.i("FaceDbg", "upgradePlan: planVer=" + AodPrefs.planVer(this)
                    + " PLAN_VER=" + AodPrefs.PLAN_VER
                    + " pkg=" + FaceArt.currentPkg(this));
            if (AodPrefs.planVer(this) >= AodPrefs.PLAN_VER) {
                return;
            }
            final String pkg = FaceArt.currentPkg(this);
            if (pkg == null || pkg.length() == 0) {
                return;                             // 还没选过表盘：没有可升级的东西
            }
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final boolean ok = FaceArt.extract(AodSettingsActivity.this, pkg);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (ok) {
                                AodPrefs.setPlanVer(AodSettingsActivity.this, AodPrefs.PLAN_VER);
                                toast(AodSettingsActivity.this,
                                        getString(R.string.aod_plan_upgraded));
                                render();
                            }
                        }
                    });
                }
            }).start();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (onProjectionResult(this, req, res, data)) {
            render();
        }
    }

    @Override
    protected void onPause() {

        super.onPause();
        ui.removeCallbacks(tick);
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

    // ==================== 渲染 ====================

    /**
     * 三大类里当前**真正在画**的是哪一个 —— 判据与 {@code AodContentView.build()} 逐条对应：
     * ① 来源=内置模板 → 内置；② 视频表盘回退生效 → 内置；③ 合成表盘就绪 → 跟随；④ 有表盘图 → 图片。
     * 顺序不能改，否则行上的标记会和屏幕上的画面不一致。
     */
    private int activeSource() {
        if (AodPrefs.isTemplate(this) || videoFallbackNow) {
            return 2;
        }
        if (FaceArt.ready(this)) {
            return 0;
        }
        File f = new File(AodPrefs.facePath(this));
        return f.exists() && f.length() > 0 ? 1 : -1;
    }

    private String mark(int src, int mine) {
        return getString(src == mine ? R.string.aod_sel_now : R.string.aod_sel_idle);
    }

    private void render() {
        if (mainSw != null) {
            boolean on = AodPrefs.isOn(this);
            mainSw.setChecked(on);
            Ui.setSwitchSub(mainSw, getString(on ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
        if (status != null) {
            long cap = AodPrefs.lastCapture(this);
            String time = cap > 0
                    ? new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(cap))
                    : getString(R.string.aod_status_none);
            boolean adb = false;
            for (int p : LocalAdb.PORTS) {
                if (LocalAdb.isListening(p)) {
                    adb = true;
                    break;
                }
            }
            String src;
            if (ScreenCap.supported(this)) {
                if (ScreenCap.granted()) {
                    src = getString(R.string.aod_cap_src_proj);
                } else if (adb) {
                    src = getString(R.string.aod_adb_ok);
                } else {
                    src = getString(R.string.aod_cap_src_none);
                }
            } else {
                src = getString(adb ? R.string.aod_adb_ok : R.string.aod_adb_no);
            }
            status.setText((isServiceRunning() ? getString(R.string.aod_status_run)
                    : getString(R.string.aod_status_off))
                    + " · " + getString(R.string.aod_status_cap_fmt, time)
                    + " · " + src);
        }

        int src = activeSource();

        // ① 跟随表盘：还额外说清楚现在跟的是哪张表盘 / 为什么没在跟
        if (followRow != null) {
            StringBuilder s = new StringBuilder(mark(src, 0));
            if (videoFallbackNow) {
                s.append(" · ").append(getString(R.string.aod_video_tpl));
            } else if (FaceArt.ready(this)) {
                s.append(" · ").append(FaceArt.label(this, FaceArt.currentPkg(this)));
            } else {
                s.append(" · ").append(getString(R.string.aod_art_none));
            }
            Ui.setRowSub(followRow, s.toString());
        }

        // ② 自定义图片表盘：带上这张图的落盘时间，一眼能看出是不是刚抓/刚选的那张
        if (picRow != null) {
            StringBuilder s = new StringBuilder(mark(src, 1));
            File img = new File(AodPrefs.facePath(this));
            if (img.exists() && img.length() > 0) {
                s.append(" · ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT)
                        .format(new Date(img.lastModified())));
            } else {
                s.append(" · ").append(getString(R.string.aod_status_none));
            }
            Ui.setRowSub(picRow, s.toString());
        }

        // ③ 内置默认表盘：带上选中的是哪一套
        if (tplRow != null) {
            Ui.setRowSub(tplRow, mark(src, 2) + " · "
                    + AodTplActivity.tplName(this, AodPrefs.template(this)));
        }

        int amp = shiftAmpUi(this);
        if (dispRow != null) {
            Ui.setRowSub(dispRow, getString(R.string.aod_sec_bright) + " "
                    + getString(AodPrefs.isFixed(this)
                    ? R.string.aod_bright_fixed : R.string.aod_bright_auto)
                    + " · " + getString(R.string.aod_shift_title) + " ±" + amp + " px"
                    + " · " + getString(R.string.aod_second) + " "
                    + getString(AodPrefs.isSecond(this)
                    ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
        if (sceneRow != null) {
            Ui.setRowSub(sceneRow, getString(R.string.aod_sched_title) + " "
                    + getString(AodPrefs.isSched(this)
                    ? R.string.sub_tune_on : R.string.sub_sun_off)
                    + " · " + getString(R.string.aod_charge_title) + " "
                    + getString(AodPrefs.isChargeSkip(this)
                    ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
        if (dataRow != null) {
            int hrSec = AodPrefs.heartSec(this);
            Ui.setRowSub(dataRow, AodDataActivity.hrLabel(this, hrSec)
                    + " · " + getString(SensorHub.heartPermitted(this)
                    ? R.string.aod_hr_perm_state_ok : R.string.aod_hr_perm_state_no)
                    + " · " + getString(R.string.aod_miss_ph) + " "
                    + getString(AodPrefs.isMissPlaceholder(this)
                    ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
    }

    private boolean isServiceRunning() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningServiceInfo> rs = am.getRunningServices(64);
                for (ActivityManager.RunningServiceInfo r : rs) {
                    if (r.service != null
                            && AodEngineService.class.getName().equals(r.service.getClassName())) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
