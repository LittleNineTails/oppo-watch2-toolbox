package com.watch.nativesettings;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * v6.35：刻度尺打点震动（三档可自定义）。
 *  · 拨轮（手动亮度滚轮）最轻、大刻度略微有刻度感、小刻度比大刻度再轻一点；
 *  · 免打扰 / 睡眠模式下 OPPO 系统会拦截一切自定义震动（VibratorService: mDisturbMode, ignoring），
 *    所以这时直接不震（不再退回偏重的系统触感）。
 * 强度 = 振幅百分比（5~100），时长固定很短（10~12ms）。
 */
final class Vib {

    static final int TYPE_WHEEL = 0;   // 拨轮（滚轮）
    static final int TYPE_BIG = 1;     // 大刻度（主刻度/粗调尺）
    static final int TYPE_SMALL = 2;   // 小刻度（精调尺）

    static final String[] KEYS = {"vib_wheel", "vib_big", "vib_small"};
    static final int[] DEFAULTS = {25, 60, 45};      // v6.37：整体略加大（原 15/45/30）
    static final int[] OLD_DEFAULTS = {15, 45, 30};
    static final int MIN = 5;
    static final int MAX = 100;

    private Vib() {
    }

    /** 一次性迁移：把还停留在旧默认值的项升到新默认（用户手动改过的不动）。 */
    private static void migrate(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        if (sp.getBoolean("vib_migrated_v2", false)) {
            return;
        }
        android.content.SharedPreferences.Editor e = sp.edit();
        for (int t = 0; t < KEYS.length; t++) {
            int cur = sp.getInt(KEYS[t], OLD_DEFAULTS[t]);
            if (cur == OLD_DEFAULTS[t]) {
                e.putInt(KEYS[t], DEFAULTS[t]);
            }
        }
        e.putBoolean("vib_migrated_v2", true).apply();
    }

    static int strength(Context c, int type) {
        migrate(c);
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(KEYS[type], DEFAULTS[type]);
        return Math.max(MIN, Math.min(MAX, v));
    }

    static void setStrength(Context c, int type, int value) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(KEYS[type], Math.max(MIN, Math.min(MAX, value))).apply();
    }

    /** v6.37：滚轮撞到两端时的"到底撞击"——比正常打点更重、更长一点（同一档强度换算）。 */
    static void impact(Context c, int type) {
        try {
            boolean dnd = android.provider.Settings.System.getInt(c.getContentResolver(),
                    "disturb_mode", 0) == 1;
            if (dnd) {
                return;
            }
            Vibrator vib = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) {
                return;
            }
            int amp = Math.min(255, Math.round(strength(c, type) * 1.6f / 100f * 255f));
            if (Build.VERSION.SDK_INT >= 26) {
                VibrationEffect e = vib.hasAmplitudeControl()
                        ? VibrationEffect.createOneShot(22, Math.max(1, amp))
                        : VibrationEffect.createOneShot(22, VibrationEffect.DEFAULT_AMPLITUDE);
                vib.vibrate(e);
            } else {
                vib.vibrate(22);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 打点：免打扰下不震；否则按该类别的强度发一条极短的震动。 */
    static void tick(Context c, int type) {
        try {
            // 免打扰 / 睡眠模式：系统会忽略一切自定义震动 —— 直接不震
            boolean dnd = android.provider.Settings.System.getInt(c.getContentResolver(),
                    "disturb_mode", 0) == 1;
            if (dnd) {
                return;
            }
            Vibrator vib = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) {
                return;
            }
            int amp = Math.round(strength(c, type) / 100f * 255f);
            int ms = type == TYPE_WHEEL ? 10 : 12;
            if (Build.VERSION.SDK_INT >= 26) {
                VibrationEffect e = vib.hasAmplitudeControl()
                        ? VibrationEffect.createOneShot(ms, Math.max(1, amp))
                        : VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE);
                vib.vibrate(e);
            } else {
                vib.vibrate(ms);
            }
        } catch (Throwable ignored) {
        }
    }
}
