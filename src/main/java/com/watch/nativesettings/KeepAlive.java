package com.watch.nativesettings;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

/**
 * 后台保活工具箱（v6.0）：把各种「防杀后台」手段做成可开关的功能。
 *
 *  · 前台服务保活   → KeepAliveService（常驻通知 + START_STICKY）
 *  · 开机自启       → 启用/禁用 BootReceiver 组件
 *  · 隐藏最近任务   → AppTask.setExcludeFromRecents（运行时设置，可随时改）
 *  · 无障碍保活     → 启用本应用的 AccessibilityService（被系统长期绑定）
 *  · 设备管理器保活 → 激活 DeviceAdminReceiver（更难被强制停止）
 *  · 电池白名单     → 忽略电池优化（系统不会因为省电杀它）
 */
final class KeepAlive {

    static final String K_SERVICE = "keep_service";
    static final String K_BOOT = "keep_boot";
    static final String K_NORECENTS = "keep_norecents";

    private static final String TAG = "NativeSettings";

    private KeepAlive() {
    }

    static boolean get(Context c, String key, boolean def) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getBoolean(key, def);
    }

    static void put(Context c, String key, boolean value) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putBoolean(key, value).apply();
    }

    // ---------- 开机自启（组件开关） ----------

    static boolean isBootEnabled(Context c) {
        try {
            int state = c.getPackageManager().getComponentEnabledSetting(
                    new ComponentName(c, BootReceiver.class));
            return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Throwable t) {
            return true;
        }
    }

    static void setBootEnabled(Context c, boolean on) {
        try {
            c.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(c, BootReceiver.class),
                    on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
            put(c, K_BOOT, on);
        } catch (Throwable t) {
            Log.i(TAG, "setBootEnabled fail: " + t);
        }
    }

    // ---------- 最近任务卡片 ----------

    /** 把应用自己的任务从「最近任务」里隐藏 / 恢复（运行时可改）。 */
    static void applyRecentsPreference(Activity a) {
        boolean hide = get(a, K_NORECENTS, false);
        try {
            ActivityManager am = (ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (ActivityManager.AppTask task : am.getAppTasks()) {
                    task.setExcludeFromRecents(hide);
                }
            }
            Log.i(TAG, "recents exclude = " + hide);
        } catch (Throwable t) {
            Log.i(TAG, "applyRecentsPreference fail: " + t);
        }
    }

    // ---------- 无障碍 ----------

    static boolean isAccessibilityEnabled(Context c) {
        try {
            String enabled = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) {
                return false;
            }
            String full = c.getPackageName() + "/" + NsxAccessibilityService.class.getName();
            String shortName = c.getPackageName() + "/.NsxAccessibilityService";
            return enabled.contains(full) || enabled.contains(shortName);
        } catch (Throwable t) {
            return false;
        }
    }

    static void openAccessibilitySettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            Log.i(TAG, "open accessibility settings fail: " + t);
        }
    }

    // ---------- 设备管理器 ----------

    private static ComponentName adminComponent(Context c) {
        return new ComponentName(c, NsxDeviceAdminReceiver.class);
    }

    static boolean isAdminActive(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(adminComponent(c));
        } catch (Throwable t) {
            return false;
        }
    }

    static void activateAdmin(Activity a) {
        try {
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(a));
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    a.getString(R.string.keep_admin_explain));
            a.startActivity(i);
        } catch (Throwable t) {
            Log.i(TAG, "activate admin fail: " + t);
        }
    }

    static void deactivateAdmin(Activity a) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) a.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm != null) {
                dpm.removeActiveAdmin(adminComponent(a));
            }
        } catch (Throwable t) {
            Log.i(TAG, "deactivate admin fail: " + t);
        }
    }

    // ---------- 电池白名单 ----------

    static boolean isBatteryWhitelisted(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    static void requestBatteryWhitelist(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
        } catch (Throwable t) {
            Log.i(TAG, "request battery whitelist fail: " + t);
            try {
                Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                a.startActivity(i);
            } catch (Throwable t2) {
                Log.i(TAG, "open battery settings fail: " + t2);
            }
        }
    }

    // ---------- 前台服务保活 ----------

    static boolean isKeepServiceRunning(Context c) {
        return KeepAliveService.isWanted(c);
    }
}
