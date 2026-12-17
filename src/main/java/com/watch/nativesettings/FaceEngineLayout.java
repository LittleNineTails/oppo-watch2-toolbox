package com.watch.nativesettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 表盘自带引擎类声明的布局（R.dimen）——滚动生成的常量表，请勿手改。
 *
 * 生成器：verify/engine_layout_test/gen_engine_layout.py
 * 审计表：verify/engine_layout_test/ENGINE_LAYOUT_AUDIT.md（逐条含来源文件:行号与评据）
 * 背景：verify/FACE_ENGINE_MAP.md、verify/ELEMENT_SEMANTICS_APPLY.md
 *
 * 为什么是固化的表而不是读 APK 资源：
 *   这些 dimens 编译进了每个 APK 的 resources.arsc 的屏幕尺寸配置档（values-476x402 等），
 *   读它要么自己解析 arsc，要么靠 PackageManager 的配置匹配（不匹配时**静默**落到 values/ 默认档，
 *   恰恰就是任务书里那个 192 vs 188 的坑）。固化成常量表则确定、免 I/O、可审计。
 *
 * <p><b>⭐ 尺寸档是「按包名取」的，不是全局常量。</b>
 * 上一版把它写成了单一常量 476x402 —— 对 sportsnumber 是错的（它的素材栈与
 * 官方预览只有 430x372 一档）。现在每张表盘各自取它自己那一档，取不到就不套用。</p>
 */
final class FaceEngineLayout {

    private FaceEngineLayout() {
    }

    /**
     * 一行一个表盘的尺寸档：pkg|档|artw|arth。
     *
     * <p><b>v6.19.425：26 行 → 34 行</b>（= {@code verify/wfapks} 里 35 个 APK 的**全部不同包名**；
     * {@code officialbignumbers_from_device.apk} 与 {@code officialbignumbers.apk} 字节相同、
     * manifest 包名也相同，所以共用一行）。逐盘依据表见
     * {@code verify/fix425/FACE_ENGINE_COVERAGE.md}，两路判据：</p>
     * <ol>
     *   <li><b>素材坐标系（直接证据）</b>：{@code aapt2 dump resources} 里该盘被选中的
     *       {@code values-<档>} 桶中 {@code dimen/x402} 与 {@code dimen/y476} 的值
     *       —— 这两个名字在**每个档里都持有素材坐标系的宽/高**（476x402 档 = 402/476，
     *       430x372 档 = 372/430），已有行 healthscale 就是按这个映射验证过的；</li>
     *   <li><b>选档口径</b>：{@code drawable-*-<档>} 里 png/xml 条目数明显多于另一档
     *       （{@code FacePlan.entries()} 的同一套口径，且与
     *       {@code verify/engine_layout_test/bucket_table.md} 的独立统计逐格吻合）。</li>
     * </ol>
     * <p>两路一致才写入。生成器 {@code gen_engine_layout.py} 本轮**没有重跑**（它靠 jadx 代码链
     * 出 ROWS，手上没有这 8 个 APK 的 dex），所以这 8 行是**手加**的，格式与生成器逐字符一致。</p>
     */
    private static final String[] PROFILES = {
            "com.heytap.wearable.watchface.activity|476x402|402|476",
            "com.heytap.wearable.watchface.activitynew|430x372|372|430",
            "com.heytap.wearable.watchface.album|476x402|402|476",
            "com.heytap.wearable.watchface.aod|476x402|402|476",
            "com.heytap.wearable.watchface.balloon|430x372|372|430",
            "com.heytap.wearable.watchface.camouflagetrend|476x402|402|476",
            "com.heytap.wearable.watchface.classic|476x402|402|476",
            "com.heytap.wearable.watchface.classicmoonphase|430x372|372|430",
            "com.heytap.wearable.watchface.concisefunction|476x402|402|476",
            "com.heytap.wearable.watchface.digitalpower.steel|476x402|402|476",
            "com.heytap.wearable.watchface.diptyque|476x402|402|476",
            "com.heytap.wearable.watchface.foldoverfigure|476x402|402|476",
            "com.heytap.wearable.watchface.handpainted|476x402|402|476",
            "com.heytap.wearable.watchface.healthcodeblack|476x402|402|476",
            "com.heytap.wearable.watchface.healthscale|476x402|402|476",
            "com.heytap.wearable.watchface.minimalscaleblack|476x402|402|476",
            "com.heytap.wearable.watchface.mobius|476x402|402|476",
            "com.heytap.wearable.watchface.officialbignumbers|476x402|402|476",
            "com.heytap.wearable.watchface.outfit|476x402|402|476",
            "com.heytap.wearable.watchface.photographerpointer|476x402|402|476",
            "com.heytap.wearable.watchface.reanadigi|476x402|402|476",
            "com.heytap.wearable.watchface.rhythmscaleblack|476x402|402|476",
            "com.heytap.wearable.watchface.schoolmode|476x402|402|476",
            "com.heytap.wearable.watchface.smallvideo|476x402|402|476",
            "com.heytap.wearable.watchface.speedmaster|476x402|402|476",
            "com.heytap.wearable.watchface.sportsnumber|430x372|372|430",
            "com.heytap.wearable.watchface.starsmoonsnumber|476x402|402|476",
            "com.heytap.wearable.watchface.streamline|476x402|402|476",
            "com.heytap.wearable.watchface.swelldial|476x402|402|476",
            "com.heytap.wearable.watchface.swellnumber|430x372|372|430",
            "com.heytap.wearable.watchface.uranusdial|476x402|402|476",
            "com.heytap.wearable.watchface.vibrantmeterorange|476x402|402|476",
            "com.heytap.wearable.watchface.wallpaper|476x402|402|476",
            "com.heytap.wearable.watchface.xmultifunction|476x402|402|476",
    };

    /**
     * 一行一个元素：pkg|元素|dimen|值|来源(jadx 文件:行)|证据档(A/B)。
     *
     * 值取自**该表盘自己那一档**（见 PROFILES），不是一个全局档。
     * 证据档：A = 代码链 + 官方预览逐像素双确证；
     *         B = 只有代码链一路（数值自洽，但**缺预览那一路证据**）；
     *         L = 上一轮已固化（本轮不改）；
     *         D = 由已确证的 dimen **派生**（如格距 = 字形尺寸，词条写 `a-b`）。
     */
    private static final String[] ROWS = {
            "com.heytap.wearable.watchface.activitynew|mod.ic_battery.x|daily_activities_battery_x|136|c/d/a/c/a/a/a.java:70|L",
            "com.heytap.wearable.watchface.activitynew|mod.ic_battery.y|daily_activities_battery_y|12|c/d/a/c/a/a/a.java:71|L",
            "com.heytap.wearable.watchface.aod|digit.high_hour.hx|aod_high_hour_x_horizontal|60|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:86|B",
            "com.heytap.wearable.watchface.aod|digit.high_hour.hy|aod_high_hour_y_horizontal|281|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:90|B",
            "com.heytap.wearable.watchface.aod|digit.low_hour.hx|aod_low_hour_x_horizontal|134|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:87|B",
            "com.heytap.wearable.watchface.aod|digit.low_hour.hy|aod_low_hour_y_horizontal|281|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:91|B",
            "com.heytap.wearable.watchface.aod|digit.high_minute.hx|aod_high_minute_x_horizontal|268|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:88|B",
            "com.heytap.wearable.watchface.aod|digit.high_minute.hy|aod_high_minute_y_horizontal|281|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:92|B",
            "com.heytap.wearable.watchface.aod|digit.low_minute.hx|aod_low_minute_x_horizontal|342|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:89|B",
            "com.heytap.wearable.watchface.aod|digit.low_minute.hy|aod_low_minute_y_horizontal|281|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:93|B",
            "com.heytap.wearable.watchface.aod|txt.colon.hx|aod_colon_x_horizontal|201|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:94|B",
            "com.heytap.wearable.watchface.aod|txt.colon.hy|aod_colon_y_horizontal|263|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:95|B",
            "com.heytap.wearable.watchface.aod|digit.high_hour.vx|aod_high_hour_x_vertical|129|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:103|B",
            "com.heytap.wearable.watchface.aod|digit.high_hour.vy|aod_high_hour_y_vertical|208|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:107|B",
            "com.heytap.wearable.watchface.aod|digit.low_hour.vx|aod_low_hour_x_vertical|271|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:105|B",
            "com.heytap.wearable.watchface.aod|digit.low_hour.vy|aod_low_hour_y_vertical|208|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:108|B",
            "com.heytap.wearable.watchface.aod|digit.high_minute.vx|aod_high_minute_x_vertical|129|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:104|B",
            "com.heytap.wearable.watchface.aod|digit.high_minute.vy|aod_high_minute_y_vertical|442|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:109|B",
            "com.heytap.wearable.watchface.aod|digit.low_minute.vx|aod_low_minute_x_vertical|271|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:106|B",
            "com.heytap.wearable.watchface.aod|digit.low_minute.vy|aod_low_minute_y_vertical|442|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:110|B",
            "com.heytap.wearable.watchface.aod|time.px.horizontal|aod_time_text_size_horizontal|110|com/heytap/wearable/watchface/impl/aod/CreateMcuResourceFileImpl.java:226|B",
            "com.heytap.wearable.watchface.aod|time.px.vertical|aod_time_text_size_vertical|230|com/heytap/wearable/watchface/impl/aod/NumberTimeDrawable.java:111|B",
            "com.heytap.wearable.watchface.classic|mod.logo.cx|classic_widget_slot_3_x|201|com/heytap/wearable/watchface/impl/classic/ClassicWidgetSlot.java:4|A",
            "com.heytap.wearable.watchface.classic|mod.logo.cy|classic_widget_slot_3_y|133|com/heytap/wearable/watchface/impl/classic/ClassicWidgetSlot.java:4|A",
            "com.heytap.wearable.watchface.classic|mod.moon_week.cx|classic_widget_slot_14_x|201|com/heytap/wearable/watchface/impl/classic/ClassicWidgetSlot.java:4|A",
            "com.heytap.wearable.watchface.classic|mod.moon_week.cy|classic_widget_slot_14_y|373|com/heytap/wearable/watchface/impl/classic/ClassicWidgetSlot.java:4|A",
            "com.heytap.wearable.watchface.classic|hand.shadow.dx|classic_hand_shadow_offset_x|0|com/heytap/wearable/watchface/impl/classic/element/ClassicShadowHand.java:128|A",
            "com.heytap.wearable.watchface.classic|hand.shadow.dy|classic_hand_shadow_offset_y|6|com/heytap/wearable/watchface/impl/classic/element/ClassicShadowHand.java:129|A",
            "com.heytap.wearable.watchface.concisefunction|mod.widget_step.x|concise_first_rect_left|42|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:213|A",
            "com.heytap.wearable.watchface.concisefunction|mod.widget_step.y|concise_first_rect_top|180|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:214|A",
            "com.heytap.wearable.watchface.concisefunction|mod.widget_step.s|concise_first_width_height|116|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:215|A",
            "com.heytap.wearable.watchface.concisefunction|mod.widget_kcal.x|concise_second_rect_left|244|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:217|A",
            "com.heytap.wearable.watchface.concisefunction|mod.point_step.x|concise_first_point_left|92|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:221|A",
            "com.heytap.wearable.watchface.concisefunction|mod.point_kcal.x|concise_second_point_left|294|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:226|A",
            "com.heytap.wearable.watchface.concisefunction|mod.point.y|concise_point_top|180|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:222|A",
            "com.heytap.wearable.watchface.concisefunction|mod.point.w|concise_point_width|16|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:223|A",
            "com.heytap.wearable.watchface.concisefunction|txt.date.x|concise_small_left|178|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:229|A",
            "com.heytap.wearable.watchface.concisefunction|txt.date.y|concise_small_top|314|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:230|A",
            "com.heytap.wearable.watchface.concisefunction|txt.date.w|concise_small_width|46|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:231|A",
            "com.heytap.wearable.watchface.concisefunction|txt.date.h|concise_small_height|53|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:231|A",
            "com.heytap.wearable.watchface.concisefunction|txt.date.px|x44|44|com/heytap/wearable/watchface/impl/concisefunction/ConciseFunctionEngine.java:212|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.hour_high.x|hour_high_margin_left|85|c/d/a/b/a/a.java:107|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.hour_high.y|hour_high_margin_top|102|c/d/a/b/a/a.java:108|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.hour_low.x|hour_low_margin_left|201|c/d/a/b/a/a.java:109|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.hour_low.y|hour_low_margin_top|102|c/d/a/b/a/a.java:110|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.min_high.x|minute_high_margin_left|85|c/d/a/b/a/a.java:111|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.min_high.y|minute_high_margin_top|238|c/d/a/b/a/a.java:112|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.min_low.x|minute_low_margin_left|201|c/d/a/b/a/a.java:113|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.min_low.y|minute_low_margin_top|238|c/d/a/b/a/a.java:114|A",
            "com.heytap.wearable.watchface.foldoverfigure|digit.w|hour_low_margin_left - hour_high_margin_left|116|c/d/a/b/a/a.java:109 + c/d/a/b/a/a.java:107|D",
            "com.heytap.wearable.watchface.foldoverfigure|digit.h|minute_high_margin_top - hour_high_margin_top|136|c/d/a/b/a/a.java:112 + c/d/a/b/a/a.java:108|D",
            "com.heytap.wearable.watchface.healthscale|mod.battery.x|battery_x|62|c/d/a/b/a/c.java:338|L",
            "com.heytap.wearable.watchface.healthscale|mod.battery.y|battery_y|188|c/d/a/b/a/c.java:339|L",
            "com.heytap.wearable.watchface.healthscale|mod.week.x|week_x|240|c/d/a/b/a/c.java:336|L",
            "com.heytap.wearable.watchface.healthscale|mod.week.y|week_y|188|c/d/a/b/a/c.java:337|L",
            "com.heytap.wearable.watchface.healthscale|bat.x|battery_text_x|112|c/d/a/b/a/c.java:340|L",
            "com.heytap.wearable.watchface.healthscale|bat.y|battery_text_y|249|c/d/a/b/a/c.java:341|L",
            "com.heytap.wearable.watchface.healthscale|bat.px|text_size|28|c/d/a/b/a/c.java:352|L",
            "com.heytap.wearable.watchface.healthscale|date.x|day_x|290|c/d/a/b/a/c.java:342|L",
            "com.heytap.wearable.watchface.healthscale|date.y|day_y|250|c/d/a/b/a/c.java:343|L",
            "com.heytap.wearable.watchface.healthscale|step.x|step_text_x|112|c/d/a/b/a/c.java:348|L",
            "com.heytap.wearable.watchface.healthscale|step.y|step_text_y|129|c/d/a/b/a/c.java:349|L",
            "com.heytap.wearable.watchface.healthscale|kcal.x|calory_text_x|112|c/d/a/b/a/c.java:350|L",
            "com.heytap.wearable.watchface.healthscale|kcal.y|calory_text_y|309|c/d/a/b/a/c.java:351|L",
            "com.heytap.wearable.watchface.officialbignumbers|digit.x|orangesoda_hour_left_time1|18|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:81|L",
            "com.heytap.wearable.watchface.officialbignumbers|digit.y|orangesoda_hour_top_time1|70|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:81|L",
            "com.heytap.wearable.watchface.officialbignumbers|digit.w|orangesoda_hour_width_time1|90|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:81|L",
            "com.heytap.wearable.watchface.officialbignumbers|digit.h|orangesoda_hour_height_time1|276|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:81|L",
            "com.heytap.wearable.watchface.officialbignumbers|digit.pitch|orangesoda_hour_left_time2 - orangesoda_hour_left_time1|92|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:82 + com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:81|L",
            "com.heytap.wearable.watchface.reanadigi|mod.ic_battery.x|reanadigi_battery_left|38|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:200|A",
            "com.heytap.wearable.watchface.reanadigi|mod.ic_battery.y|reanadigi_battery_top|352|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:201|A",
            "com.heytap.wearable.watchface.reanadigi|mod.ic_battery.w|reanadigi_battery_width|102|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:202|A",
            "com.heytap.wearable.watchface.reanadigi|mod.ic_battery.h|reanadigi_battery_height|74|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:203|A",
            "com.heytap.wearable.watchface.reanadigi|txt.heart.cx|reanadigi_heart_left|89|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:207|A",
            "com.heytap.wearable.watchface.reanadigi|txt.heart.y|reanadigi_heart_top|313|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:208|A",
            "com.heytap.wearable.watchface.reanadigi|txt.temp.rx|reanadigi_temperature_left|295|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:209|A",
            "com.heytap.wearable.watchface.reanadigi|txt.temp.y|reanadigi_temperature_top|398|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:210|A",
            "com.heytap.wearable.watchface.reanadigi|digit.hour_high.cx|reanadigi_hour_left|218|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:192|A",
            "com.heytap.wearable.watchface.reanadigi|digit.hour_high.y|reanadigi_hour_top|313|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:193|A",
            "com.heytap.wearable.watchface.reanadigi|digit.hour_low.cx|reanadigi_hour_left2|244|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:194|A",
            "com.heytap.wearable.watchface.reanadigi|digit.hour_low.y|reanadigi_hour_top2|313|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:195|A",
            "com.heytap.wearable.watchface.reanadigi|digit.min_high.cx|reanadigi_minutes_left|297|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:196|A",
            "com.heytap.wearable.watchface.reanadigi|digit.min_high.y|reanadigi_minutes_top|313|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:197|A",
            "com.heytap.wearable.watchface.reanadigi|digit.min_low.cx|reanadigi_minutes_left2|323|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:198|A",
            "com.heytap.wearable.watchface.reanadigi|digit.min_low.y|reanadigi_minutes_top2|313|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:199|A",
            "com.heytap.wearable.watchface.reanadigi|hand.hour.x|reanadigi_hour_leftsz|104|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:186|A",
            "com.heytap.wearable.watchface.reanadigi|hand.hour.y|reanadigi_hour_topsz|36|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:187|A",
            "com.heytap.wearable.watchface.reanadigi|hand.minute.x|reanadigi_minute_leftfz|104|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:188|A",
            "com.heytap.wearable.watchface.reanadigi|hand.minute.y|reanadigi_minute_topfz|36|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:189|A",
            "com.heytap.wearable.watchface.reanadigi|hand.second.x|reanadigi_second_leftmz|270|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:190|A",
            "com.heytap.wearable.watchface.reanadigi|hand.second.y|reanadigi_second_topmz|36|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:191|A",
            "com.heytap.wearable.watchface.reanadigi|time.px|textsize|48|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:169|A",
            "com.heytap.wearable.watchface.reanadigi|txt.temp.px|textsizes|42|com/heytap/wearable/watchface/reanadigi/RenadigiWatchFaceEngine.java:181|A",
            "com.heytap.wearable.watchface.sportsnumber|digit.hour_high.x|hour_high_margin_left|24|c/d/a/c/a/c.java:138|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.hour_high.y|hour_high_margin_top|18|c/d/a/c/a/c.java:138|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.hour_low.x|hour_low_margin_left|124|c/d/a/c/a/c.java:139|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.hour_low.y|hour_low_margin_top|18|c/d/a/c/a/c.java:139|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.min_high.x|minute_high_margin_left|24|c/d/a/c/a/c.java:140|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.min_high.y|minute_high_margin_top|193|c/d/a/c/a/c.java:140|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.min_low.x|minute_low_margin_left|124|c/d/a/c/a/c.java:141|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.min_low.y|minute_low_margin_top|193|c/d/a/c/a/c.java:141|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.w|ic_time_number_width|100|c/d/a/c/a/c.java:138|B",
            "com.heytap.wearable.watchface.sportsnumber|digit.h|ic_time_number_height|175|c/d/a/c/a/c.java:138|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.hour_bg.w|ic_time_number_bg_width|200|c/d/a/c/a/c.java:142|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.mask.y|ic_time_mask_top|0|c/d/a/c/a/c.java:145|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.mask.h|ic_time_mask_height|430|c/d/a/c/a/c.java:145|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.battery.x|sportsnumber_battery_left|258|c/d/a/c/a/c.java:148|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.battery.y|sportsnumber_battery_top|384|c/d/a/c/a/c.java:148|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.battery.w|sportsnumber_battery_width|19|c/d/a/c/a/c.java:148|B",
            "com.heytap.wearable.watchface.sportsnumber|mod.battery.h|sportsnumber_battery_height|24|c/d/a/c/a/c.java:148|B",
            "com.heytap.wearable.watchface.sportsnumber|bat.y|sportsnumber_battery_text_baseline|407|c/d/a/c/a/c.java:149|B",
            "com.heytap.wearable.watchface.sportsnumber|date.y|date_text_baseline|407|c/d/a/c/a/c.java:146|B",
            "com.heytap.wearable.watchface.sportsnumber|date.px|date_textsize|28|c/d/a/c/a/c.java:147|B",
            "com.heytap.wearable.watchface.sportsnumber|date.x|date_text_x|96|c/d/a/c/a/c.java:151|B",
            "com.heytap.wearable.watchface.activity|txt.step.x|daily_activities_step_x|47|ActivityDataProgress.java:52;ActivityDataProgress.java:201|B",
            "com.heytap.wearable.watchface.activity|txt.calories.x|daily_activities_calories_x|169|ActivityDataProgress.java:53;ActivityDataProgress.java:203|B",
            "com.heytap.wearable.watchface.activity|txt.exercise.x|daily_activities_exercise_x|272|ActivityDataProgress.java:54;ActivityDataProgress.java:205|B",
            "com.heytap.wearable.watchface.activity|txt.activity.x|daily_activities_activity_x|358|ActivityDataProgress.java:55;ActivityDataProgress.java:207|B",
            "com.heytap.wearable.watchface.activity|txt.data.y|daily_activities_data_y|323|ActivityDataProgress.java:51;ActivityDataProgress.java:201|B",
            "com.heytap.wearable.watchface.activity|txt.data.px|daily_activities_data_text_size|28|ActivityDataProgress.java:50;ActivityDataProgress.java:50|B",
            "com.heytap.wearable.watchface.activity|digit.hour_high.cx|daily_activities_high_hour_x|136|DailyActivitiesWatchFaceEngine.java:185;DailyActivitiesWatchFaceEngine.java:427|B",
            "com.heytap.wearable.watchface.activity|digit.hour_low.cx|daily_activities_low_hour_x|170|DailyActivitiesWatchFaceEngine.java:186;DailyActivitiesWatchFaceEngine.java:428|B",
            "com.heytap.wearable.watchface.activity|digit.high_minute.cx|daily_activities_high_minute_x|232|DailyActivitiesWatchFaceEngine.java:187;DailyActivitiesWatchFaceEngine.java:430|B",
            "com.heytap.wearable.watchface.activity|digit.low_minute.cx|daily_activities_low_minute_x|266|DailyActivitiesWatchFaceEngine.java:188;DailyActivitiesWatchFaceEngine.java:431|B",
            "com.heytap.wearable.watchface.activity|digit.time.y|daily_activities_time_y|411|DailyActivitiesWatchFaceEngine.java:191;DailyActivitiesWatchFaceEngine.java:427|B",
            "com.heytap.wearable.watchface.activity|txt.colon.cx|daily_activities_colon_x|201|DailyActivitiesWatchFaceEngine.java:189;DailyActivitiesWatchFaceEngine.java:429|B",
            "com.heytap.wearable.watchface.activity|txt.colon.y|daily_activities_colon_y|411|DailyActivitiesWatchFaceEngine.java:190;DailyActivitiesWatchFaceEngine.java:429|B",
            "com.heytap.wearable.watchface.activity|txt.time.px|daily_activities_time_text_size|53|DailyActivitiesWatchFaceEngine.java:181;DailyActivitiesWatchFaceEngine.java:181|B",
            "com.heytap.wearable.watchface.activity|arc.progress.w1|daily_activities_progress_width_one|40|ActivityDataProgress.java:266;ActivityDataProgress.java:267|B",
            "com.heytap.wearable.watchface.activity|arc.progress.w0|daily_activities_progress_width_zero|60|ActivityDataProgress.java:269;ActivityDataProgress.java:269|B",
            "com.heytap.wearable.watchface.album|screen.w|x402|402|AlbumWatchEngine.java:102;AlbumWatchEngine.java:104|B",
            "com.heytap.wearable.watchface.album|screen.h|y476|476|AlbumWatchEngine.java:103;AlbumWatchEngine.java:104|B",
            "com.heytap.wearable.watchface.album|mod.time_bg_top.w|x402|402|AlbumWatchEngine.java:102;AlbumWatchEngine.java:105|B",
            "com.heytap.wearable.watchface.album|mod.time_bg_top.h|album_time_bg_height|198|AlbumWatchEngine.java:105;AlbumWatchEngine.java:151|B",
            "com.heytap.wearable.watchface.album|mod.time_bg_bottom.y|album_time_bg_top|278|AlbumWatchEngine.java:106;AlbumWatchEngine.java:153|B",
            "com.heytap.wearable.watchface.album|mod.time_bg_bottom.h|y476-album_time_bg_top|198|AlbumWatchEngine.java:103+AlbumWatchEngine.java:106;AlbumWatchEngine.java:153|B",
            "com.heytap.wearable.watchface.album|txt.time.cn.x|x19|19|AlbumWatchEngine.java:43;AlbumWatchEngine.java:1818|B",
            "com.heytap.wearable.watchface.album|txt.time.cn.y_top|y192|192|AlbumWatchEngine.java:45;AlbumWatchEngine.java:1814|B",
            "com.heytap.wearable.watchface.album|txt.time.cn.y_bottom|y85|85|AlbumWatchEngine.java:44;AlbumWatchEngine.java:1811|B",
            "com.heytap.wearable.watchface.album|txt.time.en.x|x19|19|AlbumWatchEngine.java:46;AlbumWatchEngine.java:1800|B",
            "com.heytap.wearable.watchface.album|txt.time.en.y_top|y126|126|AlbumWatchEngine.java:48;AlbumWatchEngine.java:1805|B",
            "com.heytap.wearable.watchface.album|txt.guide.w|x328|328|AlbumGuideElement.java:19;AlbumGuideElement.java:28|B",
            "com.heytap.wearable.watchface.album|txt.guide.h|y320|320|AlbumGuideElement.java:20;AlbumGuideElement.java:28|B",
            "com.heytap.wearable.watchface.album|txt.guide.title.x|album_text_left|24|AlbumGuideElement.java:18;AlbumGuideElement.java:57|B",
            "com.heytap.wearable.watchface.album|txt.guide.title.dy|y132|132|AlbumGuideElement.java:14;AlbumGuideElement.java:57|B",
            "com.heytap.wearable.watchface.album|txt.guide.title.h|y24|24|AlbumGuideElement.java:15;AlbumGuideElement.java:57|B",
            "com.heytap.wearable.watchface.album|txt.guide.title.px|x34|34|AlbumGuideElement.java:12;AlbumGuideElement.java:39|B",
            "com.heytap.wearable.watchface.album|txt.guide.content.dy|y130|130|AlbumGuideElement.java:16;AlbumGuideElement.java:58|B",
            "com.heytap.wearable.watchface.album|txt.guide.content.h|y60|60|AlbumGuideElement.java:17;AlbumGuideElement.java:58|B",
            "com.heytap.wearable.watchface.album|txt.guide.content.px|x25|25|AlbumGuideElement.java:13;AlbumGuideElement.java:42|B",
            "com.heytap.wearable.watchface.balloon|txt.time.cx|balloon_center_x|186|BalloonWatchFaceEngine.java:46;com/heytap/wearable/support/watchface/base/BaseWatchFaceEngine.java:105|B",
            "com.heytap.wearable.watchface.balloon|txt.time.y|balloon_time_y|360|BalloonWatchFaceEngine.java:47;com/heytap/wearable/support/watchface/base/BaseWatchFaceEngine.java:105|B",
            "com.heytap.wearable.watchface.balloon|txt.date.y|balloon_data_y|402|BalloonWatchFaceEngine.java:48;com/heytap/wearable/support/watchface/base/BaseWatchFaceEngine.java:111|B",
            "com.heytap.wearable.watchface.balloon|txt.time.px|balloon_time_text_size|78|BalloonWatchFaceEngine.java:33;BalloonWatchFaceEngine.java:33|B",
            "com.heytap.wearable.watchface.balloon|txt.date.px|balloon_data_text_size|30|BalloonWatchFaceEngine.java:42;BalloonWatchFaceEngine.java:42|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.ampm.x|camouflage_ampm_left|146|CamouflageWatchFaceEngine.java:179;CamouflageWatchFaceEngine.java:269|A",
            "com.heytap.wearable.watchface.camouflagetrend|mod.ampm.y|camouflage_ampm_top|112|CamouflageWatchFaceEngine.java:180;CamouflageWatchFaceEngine.java:269|A",
            "com.heytap.wearable.watchface.camouflagetrend|mod.ampm.w|camouflage_ampm_width|110|CamouflageWatchFaceEngine.java:181;CamouflageWatchFaceEngine.java:269|A",
            "com.heytap.wearable.watchface.camouflagetrend|mod.ampm.h|camouflage_ampm_height|19|CamouflageWatchFaceEngine.java:181;CamouflageWatchFaceEngine.java:269|A",
            "com.heytap.wearable.watchface.camouflagetrend|mod.time.x|camouflage_time_left|103|CamouflageWatchFaceEngine.java:175;CamouflageWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.time.y|camouflage_time_top|44|CamouflageWatchFaceEngine.java:176;CamouflageWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.time.w|camouflage_time_width|199|CamouflageWatchFaceEngine.java:177;CamouflageWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.time.h|camouflage_time_height|77|CamouflageWatchFaceEngine.java:177;CamouflageWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.camouflagetrend|txt.time.px|camouflage_time_textsize|64|CamouflageWatchFaceEngine.java:153;CamouflageWatchFaceEngine.java:153|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.calories.x|camouflage_calories_left|38|CamouflageWatchFaceEngine.java:183;CamouflageWatchFaceEngine.java:278|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.calories.y|camouflage_calories_top|181|CamouflageWatchFaceEngine.java:184;CamouflageWatchFaceEngine.java:278|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.calories.w|camouflage_calories_width|60|CamouflageWatchFaceEngine.java:185;CamouflageWatchFaceEngine.java:278|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.calories.h|camouflage_calories_height|30|CamouflageWatchFaceEngine.java:185;CamouflageWatchFaceEngine.java:278|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.steps.x|camouflage_steps_left|283|CamouflageWatchFaceEngine.java:187;CamouflageWatchFaceEngine.java:285|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.steps.y|camouflage_steps_top|181|CamouflageWatchFaceEngine.java:188;CamouflageWatchFaceEngine.java:285|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.steps.w|camouflage_steps_width|81|CamouflageWatchFaceEngine.java:189;CamouflageWatchFaceEngine.java:285|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.steps.h|camouflage_steps_height|30|CamouflageWatchFaceEngine.java:189;CamouflageWatchFaceEngine.java:285|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.heart.x|camouflage_heart_left|38|CamouflageWatchFaceEngine.java:191;CamouflageWatchFaceEngine.java:281|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.heart.y|camouflage_heart_top|239|CamouflageWatchFaceEngine.java:192;CamouflageWatchFaceEngine.java:281|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.heart.w|camouflage_heart_width|40|CamouflageWatchFaceEngine.java:193;CamouflageWatchFaceEngine.java:281|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.heart.h|camouflage_heart_height|30|CamouflageWatchFaceEngine.java:193;CamouflageWatchFaceEngine.java:281|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.activity.x|camouflage_activity_left|334|CamouflageWatchFaceEngine.java:195;CamouflageWatchFaceEngine.java:290|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.activity.y|camouflage_activity_top|239|CamouflageWatchFaceEngine.java:196;CamouflageWatchFaceEngine.java:290|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.activity.w|camouflage_activity_width|30|CamouflageWatchFaceEngine.java:197;CamouflageWatchFaceEngine.java:290|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.activity.h|camouflage_activity_height|30|CamouflageWatchFaceEngine.java:197;CamouflageWatchFaceEngine.java:290|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.months.x|camouflage_months_left|121|CamouflageWatchFaceEngine.java:199;CamouflageWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.months.y|camouflage_months_top|287|CamouflageWatchFaceEngine.java:200;CamouflageWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.months.w|camouflage_months_width|160|CamouflageWatchFaceEngine.java:201;CamouflageWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.months.h|camouflage_months_height|160|CamouflageWatchFaceEngine.java:201;CamouflageWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.week.x|camouflage_week_left|176|CamouflageWatchFaceEngine.java:203;CamouflageWatchFaceEngine.java:292|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.week.y|camouflage_week_top|338|CamouflageWatchFaceEngine.java:204;CamouflageWatchFaceEngine.java:292|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.week.w|camouflage_week_width|49|CamouflageWatchFaceEngine.java:205;CamouflageWatchFaceEngine.java:292|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.week.h|camouflage_week_height|30|CamouflageWatchFaceEngine.java:205;CamouflageWatchFaceEngine.java:292|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.day.x|camouflage_day_left|179|CamouflageWatchFaceEngine.java:207;CamouflageWatchFaceEngine.java:299|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.day.y|camouflage_day_top|369|CamouflageWatchFaceEngine.java:208;CamouflageWatchFaceEngine.java:299|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.day.w|camouflage_day_width|44|CamouflageWatchFaceEngine.java:209;CamouflageWatchFaceEngine.java:299|B",
            "com.heytap.wearable.watchface.camouflagetrend|mod.day.h|camouflage_day_height|30|CamouflageWatchFaceEngine.java:209;CamouflageWatchFaceEngine.java:299|B",
            "com.heytap.wearable.watchface.camouflagetrend|txt.data.px|camouflage_data_textsize|24|CamouflageWatchFaceEngine.java:160;CamouflageWatchFaceEngine.java:160|B",
            "com.heytap.wearable.watchface.camouflagetrend|hand.shadow.dy|y6|6|CamouflageWatchFaceEngine.java:333;CamouflageWatchFaceEngine.java:341|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.apm.x|glorious_rect_apm_1|248|c/d/a/c/a/a/a.java:286;c/d/a/c/a/a/a.java:370|A",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.apm.y|glorious_rect_apm_2|107|c/d/a/c/a/a/a.java:286;c/d/a/c/a/a/a.java:370|A",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.apm.w|(glorious_rect_apm_3-glorious_rect_apm_1)|103|c/d/a/c/a/a/a.java:286;c/d/a/c/a/a/a.java:370|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.apm.h|(glorious_rect_apm_4-glorious_rect_apm_2)|18|c/d/a/c/a/a/a.java:286;c/d/a/c/a/a/a.java:370|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.time.x|glorious_rect_time_1|188|c/d/a/c/a/a/a.java:280;c/d/a/c/a/a/a.java:329|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.time.y|glorious_rect_time_2|27|c/d/a/c/a/a/a.java:280;c/d/a/c/a/a/a.java:329|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.time.w|(glorious_rect_time_3-glorious_rect_time_1)|164|c/d/a/c/a/a/a.java:280;c/d/a/c/a/a/a.java:329|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.time.h|(glorious_rect_time_4-glorious_rect_time_2)|79|c/d/a/c/a/a/a.java:280;c/d/a/c/a/a/a.java:329|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.week.x|glorious_rect_week_1|46|c/d/a/c/a/a/a.java:279;c/d/a/c/a/a/a.java:327|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.week.y|glorious_rect_week_2|30|c/d/a/c/a/a/a.java:279;c/d/a/c/a/a/a.java:327|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.week.w|(glorious_rect_week_3-glorious_rect_week_1)|88|c/d/a/c/a/a/a.java:279;c/d/a/c/a/a/a.java:327|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.week.h|(glorious_rect_week_4-glorious_rect_week_2)|72|c/d/a/c/a/a/a.java:279;c/d/a/c/a/a/a.java:327|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.step.x|glorious_rect_step_1|296|c/d/a/c/a/a/a.java:281;c/d/a/c/a/a/a.java:337|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.step.y|glorious_rect_step_2|164|c/d/a/c/a/a/a.java:281;c/d/a/c/a/a/a.java:337|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.step.w|(glorious_rect_step_3-glorious_rect_step_1)|70|c/d/a/c/a/a/a.java:281;c/d/a/c/a/a/a.java:337|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.step.h|(glorious_rect_step_4-glorious_rect_step_2)|32|c/d/a/c/a/a/a.java:281;c/d/a/c/a/a/a.java:337|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.calorie.x|glorious_rect_calorie_1|315|c/d/a/c/a/a/a.java:282;c/d/a/c/a/a/a.java:344|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.calorie.y|glorious_rect_calorie_2|218|c/d/a/c/a/a/a.java:282;c/d/a/c/a/a/a.java:344|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.calorie.w|(glorious_rect_calorie_3-glorious_rect_calorie_1)|51|c/d/a/c/a/a/a.java:282;c/d/a/c/a/a/a.java:344|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.calorie.h|(glorious_rect_calorie_4-glorious_rect_calorie_2)|32|c/d/a/c/a/a/a.java:282;c/d/a/c/a/a/a.java:344|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.temp.x|glorious_rect_temp_1|301|c/d/a/c/a/a/a.java:283;c/d/a/c/a/a/a.java:346|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.temp.y|glorious_rect_temp_2|297|c/d/a/c/a/a/a.java:283;c/d/a/c/a/a/a.java:346|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.temp.w|(glorious_rect_temp_3-glorious_rect_temp_1)|61|c/d/a/c/a/a/a.java:283;c/d/a/c/a/a/a.java:346|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.temp.h|(glorious_rect_temp_4-glorious_rect_temp_2)|32|c/d/a/c/a/a/a.java:283;c/d/a/c/a/a/a.java:346|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.rate.x|glorious_rect_rate_1|156|c/d/a/c/a/a/a.java:284;c/d/a/c/a/a/a.java:351|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.rate.y|glorious_rect_rate_2|372|c/d/a/c/a/a/a.java:284;c/d/a/c/a/a/a.java:351|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.rate.w|(glorious_rect_rate_3-glorious_rect_rate_1)|56|c/d/a/c/a/a/a.java:284;c/d/a/c/a/a/a.java:351|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.rate.h|(glorious_rect_rate_4-glorious_rect_rate_2)|60|c/d/a/c/a/a/a.java:284;c/d/a/c/a/a/a.java:351|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.second.x|glorious_rect_second_1|103|c/d/a/c/a/a/a.java:285;c/d/a/c/a/a/a.java:285|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.second.y|glorious_rect_second_2|166|c/d/a/c/a/a/a.java:285;c/d/a/c/a/a/a.java:285|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.second.w|(glorious_rect_second_3-glorious_rect_second_1)|36|c/d/a/c/a/a/a.java:285;c/d/a/c/a/a/a.java:285|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.second.h|(glorious_rect_second_4-glorious_rect_second_2)|162|c/d/a/c/a/a/a.java:285;c/d/a/c/a/a/a.java:285|D",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.ic_battery.x|glorious_battery_x|310|c/d/a/c/a/a/a.java:366;c/d/a/c/a/a/a.java:366|B",
            "com.heytap.wearable.watchface.digitalpower.steel|mod.ic_battery.y|glorious_battery_y|375|c/d/a/c/a/a/a.java:366;c/d/a/c/a/a/a.java:366|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.time.x|time_left|270|c/d/a/c/a/a/a.java:329;c/d/a/c/a/a/a.java:329|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.week.cx|(glorious_rect_week_1+glorious_rect_week_3)/2|90|c/d/a/c/a/a/a.java:279;c/d/a/c/a/a/a.java:327|D",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.step.rx|glorious_rect_step_3|366|c/d/a/c/a/a/a.java:281;c/d/a/c/a/a/a.java:337|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.calorie.rx|glorious_rect_calorie_3|366|c/d/a/c/a/a/a.java:282;c/d/a/c/a/a/a.java:344|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.rate.rx|glorious_rect_rate_3|212|c/d/a/c/a/a/a.java:284;c/d/a/c/a/a/a.java:351|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.week.dy|glorious_veviation|4|c/d/a/c/a/a/a.java:177;c/d/a/c/a/a/a.java:327|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.time.px|glorious_time_size|66|c/d/a/c/a/a/a.java:202;c/d/a/c/a/a/a.java:202|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.week.px|glorious_week_size|60|c/d/a/c/a/a/a.java:189;c/d/a/c/a/a/a.java:189|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.step.px|glorious_step_size|26|c/d/a/c/a/a/a.java:209;c/d/a/c/a/a/a.java:209|B",
            "com.heytap.wearable.watchface.digitalpower.steel|txt.rate.px|glorious_rate_size|50|c/d/a/c/a/a/a.java:196;c/d/a/c/a/a/a.java:196|B",
            "com.heytap.wearable.watchface.healthcodeblack|mod.ic_battery.x|healthcodeblack_battery_left|48|c/d/a/c/a/a.java:251;c/d/a/c/a/a.java:251|A",
            "com.heytap.wearable.watchface.healthcodeblack|mod.ic_battery.y|healthcodeblack_battery_top|186|c/d/a/c/a/a.java:251;c/d/a/c/a/a.java:251|A",
            "com.heytap.wearable.watchface.healthcodeblack|date.x|(healthcodeblack_day_margin_left+healthcodeblack_day_margin_right)/2|301|c/d/a/c/a/a.java:341;c/d/a/c/a/a.java:255|D",
            "com.heytap.wearable.watchface.healthcodeblack|date.y|healthcodeblack_day_margin_top|271|c/d/a/c/a/a.java:255;c/d/a/c/a/a.java:255|B",
            "com.heytap.wearable.watchface.healthcodeblack|bat.x|(healthcodeblack_battery_left+healthcodeblack_battery_right)/2|101|c/d/a/c/a/a.java:342;c/d/a/c/a/a.java:258|D",
            "com.heytap.wearable.watchface.healthcodeblack|bat.y|healthcodeblack_battery_margin_top|248|c/d/a/c/a/a.java:258;c/d/a/c/a/a.java:258|B",
            "com.heytap.wearable.watchface.healthcodeblack|txt.week.cx|(healthcodeblack_day_margin_left+healthcodeblack_day_margin_right)/2|301|c/d/a/c/a/a.java:341;c/d/a/c/a/a.java:254|D",
            "com.heytap.wearable.watchface.healthcodeblack|txt.week.y|healthcodeblack_week_margin_top|239|c/d/a/c/a/a.java:254;c/d/a/c/a/a.java:254|B",
            "com.heytap.wearable.watchface.healthcodeblack|txt.step.y|healthcodeblack_step_margin_top|110|c/d/a/c/a/a.java:266;c/d/a/c/a/a.java:266|B",
            "com.heytap.wearable.watchface.healthcodeblack|txt.kcal.y|healthcodeblack_kcal_margin_top|306|c/d/a/c/a/a.java:267;c/d/a/c/a/a.java:267|B",
            "com.heytap.wearable.watchface.healthcodeblack|txt.day.box.h|healthcodeblack_day_margin_bottom-healthcodeblack_day_margin_top|8|c/d/a/c/a/a.java:341;c/d/a/c/a/a.java:341|D",
            "com.heytap.wearable.watchface.healthcodeblack|txt.battery.box.h|healthcodeblack_battery_bottom-healthcodeblack_battery_margin_top|42|c/d/a/c/a/a.java:342;c/d/a/c/a/a.java:342|D",
            "com.heytap.wearable.watchface.healthcodeblack|txt.px.main|healthcodeblacktext_size|28|c/d/a/c/a/a.java:178;c/d/a/c/a/a.java:255|B",
            "com.heytap.wearable.watchface.healthcodeblack|txt.px.step|healthcodeblackstep_size|20|c/d/a/c/a/a.java:190;c/d/a/c/a/a.java:266|B",
            "com.heytap.wearable.watchface.healthcodeblack|hand.shadow.dy|y6|6|c/d/a/c/a/a.java:309;c/d/a/c/a/a.java:317|B",
            "com.heytap.wearable.watchface.minimalscaleblack|date.x|(watchface_day_margin_left+watchface_day_margin_right)/2|290|c/d/a/c/a/a.java:305;c/d/a/c/a/a.java:222|D",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.day.box.y|watchface_day_margin_top|208|c/d/a/c/a/a.java:305;c/d/a/c/a/a.java:222|B",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.day.box.w|watchface_day_margin_right-watchface_day_margin_left|62|c/d/a/c/a/a.java:305;c/d/a/c/a/a.java:222|D",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.day.box.h|watchface_day_margin_bottom-watchface_day_margin_top|56|c/d/a/c/a/a.java:305;c/d/a/c/a/a.java:305|D",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.step.y|watchface_step_margin_top|119|c/d/a/c/a/a.java:230;c/d/a/c/a/a.java:230|B",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.kcal.y|watchface_kcal_margin_top|318|c/d/a/c/a/a.java:231;c/d/a/c/a/a.java:231|B",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.px.main|watchfacetext_size|34|c/d/a/c/a/a.java:160;c/d/a/c/a/a.java:160|B",
            "com.heytap.wearable.watchface.minimalscaleblack|txt.px.step|watchfacestep_size|20|c/d/a/c/a/a.java:165;c/d/a/c/a/a.java:165|B",
            "com.heytap.wearable.watchface.minimalscaleblack|hand.shadow.dy|y6|6|c/d/a/c/a/a.java:273;c/d/a/c/a/a.java:281|B",
            "com.heytap.wearable.watchface.photographerpointer|mod.bg.y|bg_margin_top|37|c/d/a/c/a/a.java:169;c/d/a/c/a/a.java:169|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.sunrise_label.x|sunrise_margin_left|20|c/d/a/c/a/a.java:173;c/d/a/c/a/a.java:173|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.sunrise_label.y|sunrise_margin_top|76|c/d/a/c/a/a.java:173;c/d/a/c/a/a.java:173|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.sunrise_value.y|sunrise_value_margin_top|48|c/d/a/c/a/a.java:175;c/d/a/c/a/a.java:175|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.wind_label.y|wind_margin_top|412|c/d/a/c/a/a.java:174;c/d/a/c/a/a.java:174|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.wind_value.y|wind_value_margin_top|447|c/d/a/c/a/a.java:177;c/d/a/c/a/a.java:177|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.sunset_label.rx|sunset_margin_left|382|c/d/a/c/a/a.java:180;c/d/a/c/a/a.java:180|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.date_key.px|date_key_size|24|c/d/a/c/a/a.java:96;c/d/a/c/a/a.java:96|B",
            "com.heytap.wearable.watchface.photographerpointer|txt.date_value.px|date_value_size|34|c/d/a/c/a/a.java:102;c/d/a/c/a/a.java:102|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.step_icon.x|step_image_x|104|RhythmscaleblackWatchFaceEngine.java:152;RhythmscaleblackWatchFaceEngine.java:254|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.step_icon.y|step_image_y|182|RhythmscaleblackWatchFaceEngine.java:153;RhythmscaleblackWatchFaceEngine.java:254|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.calories_icon.x|calories_image_x|282|RhythmscaleblackWatchFaceEngine.java:154;RhythmscaleblackWatchFaceEngine.java:262|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.calories_icon.y|calories_image_y|182|RhythmscaleblackWatchFaceEngine.java:155;RhythmscaleblackWatchFaceEngine.java:262|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.week_icon.x|week_image_x|195|RhythmscaleblackWatchFaceEngine.java:156;RhythmscaleblackWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|mod.week_icon.y|week_image_y|121|RhythmscaleblackWatchFaceEngine.java:157;RhythmscaleblackWatchFaceEngine.java:266|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.day.cx|rhythmscaleblack_day_left|201|RhythmscaleblackWatchFaceEngine.java:158;RhythmscaleblackWatchFaceEngine.java:310|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.day.y|rhythmscaleblack_day_top|346|RhythmscaleblackWatchFaceEngine.java:159;RhythmscaleblackWatchFaceEngine.java:310|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.step.cx|rhythmscaleblack_day_left4|112|RhythmscaleblackWatchFaceEngine.java:160;RhythmscaleblackWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.step.y|rhythmscaleblack_day_top4|216|RhythmscaleblackWatchFaceEngine.java:161;RhythmscaleblackWatchFaceEngine.java:246|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.kcal.cx|rhythmscaleblack_day_left5|290|RhythmscaleblackWatchFaceEngine.java:162;RhythmscaleblackWatchFaceEngine.java:247|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.kcal.y|rhythmscaleblack_day_top5|216|RhythmscaleblackWatchFaceEngine.java:163;RhythmscaleblackWatchFaceEngine.java:247|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.px.small|textsize|16|RhythmscaleblackWatchFaceEngine.java:167;RhythmscaleblackWatchFaceEngine.java:167|B",
            "com.heytap.wearable.watchface.rhythmscaleblack|txt.px.day|textsizes|44|RhythmscaleblackWatchFaceEngine.java:173;RhythmscaleblackWatchFaceEngine.java:173|B",
            "com.heytap.wearable.watchface.schoolmode|arc.circle.x|x34|34|SchoolModeEngine.java:159;SchoolModeEngine.java:161|B",
            "com.heytap.wearable.watchface.schoolmode|arc.circle.y|y71|71|SchoolModeEngine.java:160;SchoolModeEngine.java:161|B",
            "com.heytap.wearable.watchface.schoolmode|arc.circle.w|x334|334|SchoolModeEngine.java:161;SchoolModeEngine.java:161|B",
            "com.heytap.wearable.watchface.schoolmode|arc.circle.h|y334|334|SchoolModeEngine.java:161;SchoolModeEngine.java:161|B",
            "com.heytap.wearable.watchface.schoolmode|arc.circle.stroke|x28|28|SchoolModeEngine.java:288;SchoolModeEngine.java:288|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_battery.x|x183|183|SchoolModeEngine.java:162;SchoolModeEngine.java:297|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_battery.y|y53|53|SchoolModeEngine.java:163;SchoolModeEngine.java:297|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_battery.w|x36|36|SchoolModeEngine.java:164;SchoolModeEngine.java:297|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_battery.h|y36|36|SchoolModeEngine.java:164;SchoolModeEngine.java:297|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_phone.x|x20|20|SchoolModeEngine.java:165;SchoolModeEngine.java:167|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_phone.y|y384|384|SchoolModeEngine.java:166;SchoolModeEngine.java:167|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_phone.w|x72|72|SchoolModeEngine.java:167;SchoolModeEngine.java:167|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_phone.h|y72|72|SchoolModeEngine.java:167;SchoolModeEngine.java:167|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_message.x|x324|324|SchoolModeEngine.java:168;SchoolModeEngine.java:170|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_message.y|y384|384|SchoolModeEngine.java:169;SchoolModeEngine.java:170|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_message.w|x72|72|SchoolModeEngine.java:170;SchoolModeEngine.java:170|B",
            "com.heytap.wearable.watchface.schoolmode|mod.ic_message.h|y72|72|SchoolModeEngine.java:170;SchoolModeEngine.java:170|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget1.x|widget1_left|16|SmallVideoEngine.java:145;SmallVideoEngine.java:145|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget1.y|widget1_top|16|SmallVideoEngine.java:145;SmallVideoEngine.java:145|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget2.x|widget2_left|314|SmallVideoEngine.java:159;SmallVideoEngine.java:159|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget2.y|widget2_top|16|SmallVideoEngine.java:159;SmallVideoEngine.java:159|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget3.x|widget3_left|16|SmallVideoEngine.java:173;SmallVideoEngine.java:173|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget3.y|widget3_top|388|SmallVideoEngine.java:173;SmallVideoEngine.java:173|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget4.x|widget4_left|314|SmallVideoEngine.java:187;SmallVideoEngine.java:187|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget4.y|widget4_top|388|SmallVideoEngine.java:187;SmallVideoEngine.java:187|B",
            "com.heytap.wearable.watchface.smallvideo|mod.widget.s|widget_size|72|SmallVideoEngine.java:140;SmallVideoEngine.java:146|B",
            "com.heytap.wearable.watchface.smallvideo|txt.time.style0.cx|date_text_center|201|DateElement.java:68;DateElement.java:69|B",
            "com.heytap.wearable.watchface.smallvideo|txt.time.style0.y|style_0_hour_margin_top|403|DateElement.java:69;DateElement.java:69|B",
            "com.heytap.wearable.watchface.smallvideo|txt.date.style0.y|style_0_week_margin_top|453|DateElement.java:70;DateElement.java:70|B",
            "com.heytap.wearable.watchface.smallvideo|txt.time.style1.cx|date_text_center|201|DateElement.java:82;DateElement.java:83|B",
            "com.heytap.wearable.watchface.smallvideo|txt.time.style1.y|style_1_hour_margin_top|99|DateElement.java:83;DateElement.java:83|B",
            "com.heytap.wearable.watchface.smallvideo|txt.date.style1.y|style_1_week_margin_top|149|DateElement.java:84;DateElement.java:84|B",
            "com.heytap.wearable.watchface.smallvideo|txt.date.style3.cx|date_text_center|201|DateElement.java:76;DateElement.java:77|B",
            "com.heytap.wearable.watchface.smallvideo|txt.date.style3.y|style_3_date_margin_top|41|DateElement.java:77;DateElement.java:77|B",
            "com.heytap.wearable.watchface.smallvideo|txt.week.style3.y|style_3_week_margin_top|461|DateElement.java:78;DateElement.java:78|B",
            "com.heytap.wearable.watchface.smallvideo|txt.px.hour|time_hour_text_size|80|DateElement.java:21;DateElement.java:21|B",
            "com.heytap.wearable.watchface.smallvideo|txt.px.week|time_week_text_size|34|DateElement.java:25;DateElement.java:25|B",
            "com.heytap.wearable.watchface.smallvideo|txt.px.widget|date_text_size|34|DateElement.java:29;DateElement.java:29|B",
            "com.heytap.wearable.watchface.smallvideo|oobe.guide.x|press_guide_image_left|156|SmallVideoEngine.java:112;SmallVideoEngine.java:115|B",
            "com.heytap.wearable.watchface.smallvideo|oobe.guide.y|press_guide_image_top|193|SmallVideoEngine.java:115;SmallVideoEngine.java:115|B",
            "com.heytap.wearable.watchface.smallvideo|oobe.button.x|press_button_left|59|SmallVideoEngine.java:121;SmallVideoEngine.java:124|B",
            "com.heytap.wearable.watchface.smallvideo|oobe.button.y|press_button_top|374|SmallVideoEngine.java:124;SmallVideoEngine.java:124|B",
            "com.heytap.wearable.watchface.smallvideo|oobe.text.y|press_button_height|430|SmallVideoEngine.java:131;SmallVideoEngine.java:131|B",
            "com.heytap.wearable.watchface.smallvideo|screen.w|screen_width|402|CreateMcuResourceFileImpl.java:118;CreateMcuResourceFileImpl.java:118|B",
            "com.heytap.wearable.watchface.smallvideo|screen.h|screen_height|476|CreateMcuResourceFileImpl.java:121;CreateMcuResourceFileImpl.java:121|B",
            "com.heytap.wearable.watchface.speedmaster|date.x|day_x|290|c/d/a/c/a/c.java:285;c/d/a/c/a/c.java:227|B",
            "com.heytap.wearable.watchface.speedmaster|date.y|day_y|229|c/d/a/c/a/c.java:286;c/d/a/c/a/c.java:227|B",
            "com.heytap.wearable.watchface.speedmaster|txt.step.x|step_text_x|112|c/d/a/c/a/c.java:293;c/d/a/c/a/c.java:224|B",
            "com.heytap.wearable.watchface.speedmaster|txt.step.y|step_text_y|226|c/d/a/c/a/c.java:294;c/d/a/c/a/c.java:224|B",
            "com.heytap.wearable.watchface.speedmaster|txt.kcal.x|calory_text_x|112|c/d/a/c/a/c.java:295;c/d/a/c/a/c.java:225|B",
            "com.heytap.wearable.watchface.speedmaster|txt.kcal.y|calory_text_y|132|c/d/a/c/a/c.java:296;c/d/a/c/a/c.java:225|B",
            "com.heytap.wearable.watchface.speedmaster|mod.step_icon.x|step_image_x|95|c/d/a/c/a/c.java:287;c/d/a/c/a/c.java:234|B",
            "com.heytap.wearable.watchface.speedmaster|mod.step_icon.y|step_image_y|182|c/d/a/c/a/c.java:288;c/d/a/c/a/c.java:234|B",
            "com.heytap.wearable.watchface.speedmaster|mod.calories_icon.x|calories_image_x|192|c/d/a/c/a/c.java:289;c/d/a/c/a/c.java:242|B",
            "com.heytap.wearable.watchface.speedmaster|mod.calories_icon.y|calories_image_y|88|c/d/a/c/a/c.java:290;c/d/a/c/a/c.java:242|B",
            "com.heytap.wearable.watchface.speedmaster|mod.week_icon.x|week_image_x|192|c/d/a/c/a/c.java:291;c/d/a/c/a/c.java:246|B",
            "com.heytap.wearable.watchface.speedmaster|mod.week_icon.y|week_image_y|276|c/d/a/c/a/c.java:292;c/d/a/c/a/c.java:246|B",
            "com.heytap.wearable.watchface.speedmaster|txt.px.day|text_size|32|c/d/a/c/a/c.java:297;c/d/a/c/a/c.java:226|B",
            "com.heytap.wearable.watchface.speedmaster|txt.px.step|step_size|24|c/d/a/c/a/c.java:298;c/d/a/c/a/c.java:223|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.day.cx|moonsnumber_left1|246|c/d/a/c/a/e.java:147;c/d/a/c/a/e.java:219|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.day.y|moonsnumber_top1|127|c/d/a/c/a/e.java:148;c/d/a/c/a/e.java:219|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.month.cx|moonsnumber_left3|158|c/d/a/c/a/e.java:151;c/d/a/c/a/e.java:218|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.month.y|moonsnumber_top3|127|c/d/a/c/a/e.java:152;c/d/a/c/a/e.java:218|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.steps.cx|moonsnumber_left4|202|c/d/a/c/a/e.java:153;c/d/a/c/a/e.java:208|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.steps.y|moonsnumber_top4|169|c/d/a/c/a/e.java:154;c/d/a/c/a/e.java:208|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|mod.week_icon.x|week_image_x|183|c/d/a/c/a/e.java:149;c/d/a/c/a/e.java:211|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|mod.week_icon.y|week_image_y|283|c/d/a/c/a/e.java:150;c/d/a/c/a/e.java:211|B",
            "com.heytap.wearable.watchface.starsmoonsnumber|txt.px|textsizes|22|c/d/a/c/a/e.java:142;c/d/a/c/a/e.java:142|B",
            "com.heytap.wearable.watchface.uranusdial|txt.step.rx|uranusdial_step_left|377|c/d/a/c/a/h.java:97;c/d/a/c/a/h.java:266|B",
            "com.heytap.wearable.watchface.uranusdial|txt.step.y|uranusdial_step_top|45|c/d/a/c/a/h.java:98;c/d/a/c/a/h.java:266|B",
            "com.heytap.wearable.watchface.uranusdial|txt.kcal.x|uranusdial_calories_left|26|c/d/a/c/a/h.java:99;c/d/a/c/a/h.java:267|B",
            "com.heytap.wearable.watchface.uranusdial|txt.kcal.y|uranusdial_calories_top|45|c/d/a/c/a/h.java:100;c/d/a/c/a/h.java:267|B",
            "com.heytap.wearable.watchface.uranusdial|txt.temp.x|uranusdial_temp_left|26|c/d/a/c/a/h.java:101;c/d/a/c/a/h.java:265|B",
            "com.heytap.wearable.watchface.uranusdial|txt.temp.y|uranusdial_temp_top|451|c/d/a/c/a/h.java:102;c/d/a/c/a/h.java:265|B",
            "com.heytap.wearable.watchface.uranusdial|txt.heart.rx|uranusdial_heart_left|377|c/d/a/c/a/h.java:103;c/d/a/c/a/h.java:264|B",
            "com.heytap.wearable.watchface.uranusdial|txt.heart.y|uranusdial_heart_top|451|c/d/a/c/a/h.java:104;c/d/a/c/a/h.java:264|B",
            "com.heytap.wearable.watchface.uranusdial|mod.week_hand.x|uranusdial_hand_week_image_left|84|c/d/a/c/a/h.java:105;c/d/a/c/a/h.java:286|B",
            "com.heytap.wearable.watchface.uranusdial|mod.week_hand.y|uranusdial_hand_week_image_top|182|c/d/a/c/a/h.java:106;c/d/a/c/a/h.java:286|B",
            "com.heytap.wearable.watchface.uranusdial|mod.battery_hand.x|uranusdial_hand_battery_image_left|181|c/d/a/c/a/h.java:107;c/d/a/c/a/h.java:274|B",
            "com.heytap.wearable.watchface.uranusdial|mod.battery_hand.y|uranusdial_hand_battery_image_top|277|c/d/a/c/a/h.java:108;c/d/a/c/a/h.java:274|B",
            "com.heytap.wearable.watchface.uranusdial|mod.ampm_hand.x|uranusdial_hand_ampm_image_left|278|c/d/a/c/a/h.java:109;c/d/a/c/a/h.java:294|B",
            "com.heytap.wearable.watchface.uranusdial|mod.ampm_hand.y|uranusdial_hand_ampm_image_top|182|c/d/a/c/a/h.java:110;c/d/a/c/a/h.java:294|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_week_hand.x|uranusdial_hand_shadow_week_image_left|84|c/d/a/c/a/h.java:111;c/d/a/c/a/h.java:282|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_week_hand.y|uranusdial_hand_shadow_week_image_top|185|c/d/a/c/a/h.java:112;c/d/a/c/a/h.java:282|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_ampm_hand.x|uranusdial_hand_shadow_ampm_image_left|278|c/d/a/c/a/h.java:113;c/d/a/c/a/h.java:290|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_ampm_hand.y|uranusdial_hand_shadow_ampm_image_top|185|c/d/a/c/a/h.java:114;c/d/a/c/a/h.java:290|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_battery_hand.x|uranusdial_hand_shadow_battery_image_left|181|c/d/a/c/a/h.java:115;c/d/a/c/a/h.java:270|B",
            "com.heytap.wearable.watchface.uranusdial|mod.shadow_battery_hand.y|uranusdial_hand_shadow_battery_image_top|280|c/d/a/c/a/h.java:116;c/d/a/c/a/h.java:270|B",
            "com.heytap.wearable.watchface.uranusdial|txt.px|textsize|32|c/d/a/c/a/h.java:118;c/d/a/c/a/h.java:118|B",
            "com.heytap.wearable.watchface.uranusdial|anim.translate.dx|uranusdial_left|-944|c/d/a/c/a/h.java:181;c/d/a/c/a/h.java:183|B",
            "com.heytap.wearable.watchface.uranusdial|anim.translate.dy|uranusdial_top|476|c/d/a/c/a/h.java:182;c/d/a/c/a/h.java:184|B",
            "com.heytap.wearable.watchface.uranusdial|anim.translate.y2|uranusdial_top2|944|c/d/a/c/a/g.java:18;c/d/a/c/a/h.java:259|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.step_icon.x|step_image_x|181|c/d/a/b/a/f.java:354;c/d/a/b/a/f.java:278|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.step_icon.y|step_image_y|39|c/d/a/b/a/f.java:355;c/d/a/b/a/f.java:278|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.calories_icon.x|calories_image_x|289|c/d/a/b/a/f.java:356;c/d/a/b/a/f.java:286|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.calories_icon.y|calories_image_y|179|c/d/a/b/a/f.java:357;c/d/a/b/a/f.java:286|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.battery_icon.x|battery_image_x|181|c/d/a/b/a/f.java:358;c/d/a/b/a/f.java:290|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|mod.battery_icon.y|battery_image_y|324|c/d/a/b/a/f.java:359;c/d/a/b/a/f.java:290|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.step.cx|step_x|201|c/d/a/b/a/f.java:348;c/d/a/b/a/f.java:269|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.step.y|step_y|134|c/d/a/b/a/f.java:349;c/d/a/b/a/f.java:269|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.calories.cx|calories_x|309|c/d/a/b/a/f.java:350;c/d/a/b/a/f.java:270|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.calories.y|calories_y|280|c/d/a/b/a/f.java:351;c/d/a/b/a/f.java:270|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.battery.cx|battery_x|201|c/d/a/b/a/f.java:352;c/d/a/b/a/f.java:271|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.battery.y|battery_y|424|c/d/a/b/a/f.java:353;c/d/a/b/a/f.java:271|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.hour.cx|hour_x|87|c/d/a/b/a/f.java:340;c/d/a/b/a/f.java:300|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.hour.y|hour_y|228|c/d/a/b/a/f.java:341;c/d/a/b/a/f.java:300|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.minute.cx|minute_x|87|c/d/a/b/a/f.java:342;c/d/a/b/a/f.java:302|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.minute.y|minute_y|304|c/d/a/b/a/f.java:343;c/d/a/b/a/f.java:302|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.week_en.cx|week_en_x|88|c/d/a/b/a/f.java:344;c/d/a/b/a/f.java:294|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.week_en.y|week_en_y|148|c/d/a/b/a/f.java:345;c/d/a/b/a/f.java:294|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.month_en.cx|month_en_x|88|c/d/a/b/a/f.java:346;c/d/a/b/a/f.java:295|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.month_en.y|month_en_y|344|c/d/a/b/a/f.java:347;c/d/a/b/a/f.java:295|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.px.big|big_size|77|c/d/a/b/a/f.java:360;c/d/a/b/a/f.java:299|B",
            "com.heytap.wearable.watchface.vibrantmeterorange|txt.px.small|small_size|24|c/d/a/b/a/f.java:361;c/d/a/b/a/f.java:268|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.title.x|x22|22|WallpaperGuideElement.java:20;WallpaperGuideElement.java:42|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.title.y|y27|27|WallpaperGuideElement.java:25;WallpaperGuideElement.java:45|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.content.dy|y22|22|WallpaperGuideElement.java:23;WallpaperGuideElement.java:45|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.content.bottom|y446|446|WallpaperGuideElement.java:21;WallpaperGuideElement.java:47|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.content.w|x362|362|WallpaperGuideElement.java:22;WallpaperGuideElement.java:77|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.title.px|x34|34|WallpaperGuideElement.java:18;WallpaperGuideElement.java:31|B",
            "com.heytap.wearable.watchface.wallpaper|txt.guide.content.px|x28|28|WallpaperGuideElement.java:19;WallpaperGuideElement.java:34|B",
            "com.heytap.wearable.watchface.wallpaper|screen.w|x402|402|WallpaperWatchEngine.java:173;WallpaperWatchEngine.java:107|B",
            "com.heytap.wearable.watchface.wallpaper|screen.h|y476|476|WallpaperWatchEngine.java:174;WallpaperWatchEngine.java:107|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.calories.cx|x_multifunction_calories_data_x|76|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:44;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.calories.y|x_multifunction_calories_data_y|465|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:45;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.step.cx|x_multifunction_step_data_x|76|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:46;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.step.y|x_multifunction_step_data_y|31|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:47;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.activity.cx|x_multifunction_activity_data_x|325|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:48;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.activity.y|x_multifunction_activity_data_y|465|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:49;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.exercise.cx|x_multifunction_exercise_data_x|325|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:50;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.exercise.y|x_multifunction_exercise_data_y|31|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:51;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:124|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.data.px|x_multifunction_data_text_size|28|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:43;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:120|B",
            "com.heytap.wearable.watchface.xmultifunction|arc.progress.w|x_multifunction_progress_width|9|com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:37;com/heytap/wearable/watchface/impl/xmultifunction/DataProgress.java:37|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.time_bg.x|x_multifunction_background_left|0|XMultifunctionEngine.java:568;XMultifunctionEngine.java:368|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.time_bg.y|x_multifunction_background_top|191|XMultifunctionEngine.java:568;XMultifunctionEngine.java:368|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.time_bg.w|x_multifunction_background_width|402|XMultifunctionEngine.java:568;XMultifunctionEngine.java:368|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.time_bg.h|x_multifunction_background_height|94|XMultifunctionEngine.java:568;XMultifunctionEngine.java:368|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.moon.x|x_multifunction_moon_left|19|XMultifunctionEngine.java:569;XMultifunctionEngine.java:569|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.moon.y|x_multifunction_moon_top|208|XMultifunctionEngine.java:569;XMultifunctionEngine.java:569|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.moon.w|x_multifunction_moon_width|60|XMultifunctionEngine.java:569;XMultifunctionEngine.java:569|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.moon.h|x_multifunction_moon_height|60|XMultifunctionEngine.java:569;XMultifunctionEngine.java:569|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.weather.x|x_multifunction_weather_left|163|XMultifunctionEngine.java:604;XMultifunctionEngine.java:335|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.weather.y|x_multifunction_weather_top_zero|54|XMultifunctionEngine.java:604;XMultifunctionEngine.java:335|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.weather.y_style1|x_multifunction_weather_top_one|54|XMultifunctionEngine.java:609;XMultifunctionEngine.java:335|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.weather.w|x_multifunction_weather_width|76|XMultifunctionEngine.java:604;XMultifunctionEngine.java:335|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.weather.h|x_multifunction_weather_height|76|XMultifunctionEngine.java:604;XMultifunctionEngine.java:335|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.sunrise.x|x_multifunction_sunrise_left|177|XMultifunctionEngine.java:602;XMultifunctionEngine.java:603|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.sunrise.y|x_multifunction_sunrise_top_zero|361|XMultifunctionEngine.java:603;XMultifunctionEngine.java:603|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.sunrise.y_style1|x_multifunction_sunrise_top_one|361|XMultifunctionEngine.java:608;XMultifunctionEngine.java:608|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.sunrise.w|x_multifunction_sunrise_width|48|XMultifunctionEngine.java:603;XMultifunctionEngine.java:603|B",
            "com.heytap.wearable.watchface.xmultifunction|mod.sunrise.h|x_multifunction_sunrise_height|48|XMultifunctionEngine.java:603;XMultifunctionEngine.java:603|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.temperature.cx|x_multifunction_temperature_data_x|201|XMultifunctionEngine.java:572;XMultifunctionEngine.java:331|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.temperature.y|x_multifunction_temperature_data_y_zero|62|XMultifunctionEngine.java:605;XMultifunctionEngine.java:331|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.temperature.y_style1|x_multifunction_temperature_data_y_one|62|XMultifunctionEngine.java:610;XMultifunctionEngine.java:331|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.sunrise.y|x_multifunction_sunrise_data_y_zero|436|XMultifunctionEngine.java:606;XMultifunctionEngine.java:337|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.sunrise.y_style1|x_multifunction_sunrise_data_y_one|436|XMultifunctionEngine.java:611;XMultifunctionEngine.java:337|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.second_high.cx|x_multifunction_second_high_x|343|XMultifunctionEngine.java:574;XMultifunctionEngine.java:499|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.second_low.cx|x_multifunction_second_low_x|360|XMultifunctionEngine.java:575;XMultifunctionEngine.java:500|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.second.y|x_multifunction_second_y|261|XMultifunctionEngine.java:577;XMultifunctionEngine.java:499|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.ampm.cx|x_multifunction_day_time_x|348|XMultifunctionEngine.java:576;XMultifunctionEngine.java:507|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.ampm.y|x_multifunction_day_time_y|234|XMultifunctionEngine.java:578;XMultifunctionEngine.java:507|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.ampm.px|x_multifunction_day_time_text_size|24|XMultifunctionEngine.java:571;XMultifunctionEngine.java:505|B",
            "com.heytap.wearable.watchface.xmultifunction|txt.sunrise.cx|x_multifunction_sunrise_data_x|201|XMultifunctionEngine.java:573;XMultifunctionEngine.java:337|B",
    };

    private static Map<String, List<String[]>> cache;
    private static Map<String, String[]> pmap;
    private static Map<String, List<String[]>> ncache;
    private static Map<String, String[]> npmap;

    /**
     * 包名规范化：`com.heytap.wearable.watchface.impl.&lt;x&gt;` → `com.heytap.wearable.watchface.&lt;x&gt;`。
     *
     * 表键是**应用包名**（= APK 的 manifest 包名，生成期有 fail-closed 断言钉住），
     * 运行期传进来的也是应用包名。这一层只是**兜底**：原样查不到时，再按「去掉 impl. 段」
     * 的形态查一次，免得某个表盘的包名形态特殊时**静默失效**。
     * 兜底不取代正确的键 —— 主键错了生成期就会炸（见 gen_engine_layout.py。）
     */
    private static String canon(String pkg) {
        return pkg.replace("com.heytap.wearable.watchface.impl.",
                "com.heytap.wearable.watchface.");
    }

    /** 该表盘的目标尺寸档（如 "476x402"）；表里没有它就返回 null。 */
    static String profileOf(String pkg) {
        String[] p = profileRow(pkg);
        return p == null ? null : p[1];
    }

    /** 该表盘目标档的素材坐标系宽；表里没有它就返回 0。 */
    static int artWOf(String pkg) {
        String[] p = profileRow(pkg);
        return p == null ? 0 : Integer.parseInt(p[2]);
    }

    /** 该表盘目标档的素材坐标系高；表里没有它就返回 0。 */
    static int artHOf(String pkg) {
        String[] p = profileRow(pkg);
        return p == null ? 0 : Integer.parseInt(p[3]);
    }

    private static String[] profileRow(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return null;
        }
        Map<String, String[]> m = pmap;
        Map<String, String[]> n = npmap;
        if (m == null) {
            m = new HashMap<String, String[]>();
            n = new HashMap<String, String[]>();
            for (int i = 0; i < PROFILES.length; i++) {
                String[] f = PROFILES[i].split("\\|");
                if (f.length < 4) {
                    continue;
                }
                m.put(f[0], f);
                n.put(canon(f[0]), f);
            }
            pmap = m;
            npmap = n;
        }
        String[] r = m.get(pkg);
        return r != null ? r : n.get(canon(pkg));
    }

    /** 某个包名声明的元素行（没有则 null）。 */
    static List<String[]> forPkg(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return null;
        }
        Map<String, List<String[]>> m = cache;
        Map<String, List<String[]>> n = ncache;
        if (m == null) {
            m = new HashMap<String, List<String[]>>();
            n = new HashMap<String, List<String[]>>();
            for (int i = 0; i < ROWS.length; i++) {
                String[] f = ROWS[i].split("\\|");
                if (f.length < 5) {
                    continue;
                }
                add(m, f[0], f);
                add(n, canon(f[0]), f);
            }
            cache = m;
            ncache = n;
        }
        List<String[]> l = m.get(pkg);
        return l != null ? l : n.get(canon(pkg));
    }

    private static void add(Map<String, List<String[]>> m, String k, String[] f) {
        List<String[]> l = m.get(k);
        if (l == null) {
            l = new ArrayList<String[]>();
            m.put(k, l);
        }
        l.add(f);
    }
}
