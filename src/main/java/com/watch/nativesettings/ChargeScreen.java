package com.watch.nativesettings;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/**
 * 充电动画开关（v4.8）
 *
 * 【原理：真机逆向 HeySystemUI 得到】
 * 充电时那块「充电动画」由 SystemUI 的 ChargeManager 负责；它在每次准备显示之前会检查一个系统设置：
 *     Settings.Global.getInt(cr, "aging_test_systemui", -1)
 * 只要该值 == 1，就直接 return（日志里能看到 [ChargeManager]startCharge return, aging test），
 * 于是「插电」和「熄屏」两条触发路径都不会再出现充电动画。
 * （同一判定链上还有 publish 的其它分支：special top activity / sell mode / 点了 5 次，
 *   其中「点 5 下充电界面」也是官方隐藏手势：相邻两次点击间隔 ≤2 秒、累计 5 次即永久关闭动画。）
 *
 * 【授权】
 * 写 Settings.Global 需要 WRITE_SECURE_SETTINGS —— 一次性 adb 授权，永久有效（重启/升级都保留）：
 *     adb shell pm grant com.watch.nativesettings android.permission.WRITE_SECURE_SETTINGS
 *
 * 【副作用（很小，可随时恢复）】
 * aging_test_systemui=1 时，SystemUI 的关机对话框会隐藏「腕带」布局（GlobalActionsDialogNorm
 * 的 "aging test hide wrist band layout"）。除了这两处，launcher / Settings / 设备管理 等 APK
 * 都搜不到这个键（已实测）。
 */
final class ChargeScreen {

    /** SystemUI ChargeManager 读的那个 Global 设置项。 */
    static final String KEY = "aging_test_systemui";

    private ChargeScreen() {
    }

    /** 充电动画是否已被关掉（true = 不再显示）。 */
    static boolean isOff(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), KEY, 0) == 1;
        } catch (Throwable t) {
            Log.i("NativeSettings", "read " + KEY + " fail: " + t);
            return false;
        }
    }

    /** 关 / 开 充电动画；返回是否写入成功（失败基本都是缺 WRITE_SECURE_SETTINGS）。 */
    static boolean setOff(Context ctx, boolean off) {
        try {
            Settings.Global.putInt(ctx.getContentResolver(), KEY, off ? 1 : 0);
            return true;
        } catch (Throwable t) {
            Log.i("NativeSettings", "write " + KEY + " fail: " + t);
            return false;
        }
    }
}
