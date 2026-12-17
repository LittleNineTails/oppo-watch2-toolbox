package com.watch.nativesettings;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/** 用显式 ComponentName 启动 com.android.settings 中的页面。 */
final class Launcher {

    static final String SETTINGS_PKG = "com.android.settings";

    private Launcher() {
    }

    /** 启动成功返回 null；失败返回原因（用于 Toast）。 */
    static String start(Context ctx, String className) {
        MenuActivity.markLaunched();
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(SETTINGS_PKG, className));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return null;
        } catch (SecurityException e) {
            return "已阻止（活动未导出）";
        } catch (ActivityNotFoundException e) {
            return "活动不存在或已禁用";
        } catch (RuntimeException e) {
            return "启动失败：" + e.getClass().getSimpleName();
        }
    }

    /** 按顺序尝试多个候选类名；全部失败时返回最后一条原因。 */
    static String startFirst(Context ctx, String... classNames) {
        String last = null;
        for (String name : classNames) {
            last = start(ctx, name);
            if (last == null) {
                return null;
            }
        }
        return last;
    }

    /**
     * v6.19.4.8：带目标包名启动 —— 系统「应用信息」这类页面需要知道显示哪个应用。
     * data 用 package: 方案，另外把 "package" 也塞进 extra（两种实现都能读到）。
     */
    static String startWithPackage(Context ctx, String className, String pkg) {
        MenuActivity.markLaunched();
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(SETTINGS_PKG, className));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pkg != null) {
                intent.setData(android.net.Uri.parse("package:" + pkg));
                intent.putExtra("package", pkg);
            }
            ctx.startActivity(intent);
            return null;
        } catch (SecurityException e) {
            return "已阻止（活动未导出）";
        } catch (ActivityNotFoundException e) {
            return "活动不存在或已禁用";
        } catch (RuntimeException e) {
            return "启动失败：" + e.getClass().getSimpleName();
        }
    }
}
