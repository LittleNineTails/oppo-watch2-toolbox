package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Typeface;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 图标字体（v5.5）：Google Material Icons（Apache License 2.0）
 * 字体文件：assets/fonts/MaterialIcons-Regular.ttf
 * 用法：Icons.glyph("settings") → 对应字形；IconView 负责画彩色圆角底 + 白色图标。
 */
final class Icons {

    private static Typeface sTypeface;

    private static final Map<String, String> MAP = new HashMap<String, String>();

    static {
        // 首页板块
        MAP.put("settings", "\ue8b8");
        MAP.put("wifi", "\ue63e");
        MAP.put("bolt", "\uea0b");
        MAP.put("info", "\ue88e");
        MAP.put("bluetooth", "\ue1a7");
        // 原生设置面板
        MAP.put("settings_applications", "\ue8b9");
        MAP.put("edit", "\ue3c9");
        MAP.put("developer_mode", "\ue1b0");
        MAP.put("language", "\ue894");
        MAP.put("signal_wifi_4_bar", "\ue1d8");
        MAP.put("dashboard", "\ue871");
        MAP.put("home", "\ue88a");
        MAP.put("list", "\ue896");
        MAP.put("watch", "\ue334");
        // 无线 ADB
        MAP.put("network_check", "\ue640");
        MAP.put("construction", "\uea3c");
        MAP.put("usb", "\ue1e0");
        MAP.put("lock", "\ue897");
        MAP.put("lock_open", "\ue898");
        MAP.put("electrical_services", "\uf102");
        MAP.put("battery_full", "\ue1a4");
        // 充电动画
        MAP.put("vpn_key", "\ue0da");
        MAP.put("content_copy", "\ue14d");
        MAP.put("flash_on", "\ue3e7");
        // 关于 / 蓝牙页 / 其它
        MAP.put("description", "\ue873");
        MAP.put("help_outline", "\ue8fd");
        MAP.put("lightbulb_outline", "\ue90f");
        MAP.put("sync", "\ue627");
        MAP.put("power_settings_new", "\ue8ac");
        MAP.put("memory", "\ue322");
        // v6.8.5：补上「后台保活」用的盾牌勾（原来用的 shield 不在字体里，画出来是个小圆点）
        MAP.put("verified_user", "\ue8e8");
        // v6.8.13：睡眠调暗用的月亮
        MAP.put("brightness_2", "\ue3a7");
        // v6.10：熄屏预调用的眼睛
        MAP.put("visibility", "\ue8f4");
        // v6.11：应用管理重做用的图标
        MAP.put("play_arrow", "\ue037");
        MAP.put("save_alt", "\ue171");
        // v6.18：主题相关图标
        MAP.put("palette", "\ue40a");
        MAP.put("color_lens", "\ue3b7");
        // v6.19.41：AOD「选择表盘图」
        MAP.put("image", "\ue3f4");
        MAP.put("photo", "\ue413");
        MAP.put("check", "\ue5ca");
        // v6.12：标题栏返回键
        MAP.put("arrow_back", "\ue5c4");
        MAP.put("arrow_forward_ios", "\ue5e1");
        MAP.put("tune", "\ue429");
        MAP.put("phone_android", "\ue324");
        MAP.put("storage", "\ue1db");
        MAP.put("security", "\ue32a");
        // v6.1 起新增（标题栏 / 应用管理 / 文件管理 / 网页互传等）
        MAP.put("info_outline", "\ue88f");
        MAP.put("brightness_high", "\ue1ac");
        MAP.put("wb_sunny", "\ue430");
        MAP.put("folder", "\ue2c7");
        MAP.put("folder_open", "\ue2c8");
        MAP.put("create_new_folder", "\ue2cc");
        MAP.put("insert_drive_file", "\ue24d");
        MAP.put("content_paste", "\ue14f");
        MAP.put("delete", "\ue872");
        MAP.put("drive_file_rename_outline", "\ue9a2");
        MAP.put("search", "\ue8b6");
        MAP.put("filter_list", "\ue152");
        MAP.put("sort", "\ue164");
        MAP.put("apps", "\ue5c3");
        MAP.put("android", "\ue859");
        MAP.put("inventory_2", "\ue1a1");
        MAP.put("cloud_upload", "\ue2c3");
        MAP.put("wifi_tethering", "\ue1e2");
        MAP.put("sd_storage", "\ue1c2");
        MAP.put("download", "\uf090");
        MAP.put("upload", "\uf09b");
        MAP.put("open_in_new", "\ue89e");
        MAP.put("share", "\ue80d");
        MAP.put("check_circle", "\ue86c");
        MAP.put("qr_code", "\uef6b");
        MAP.put("link", "\ue157");
        MAP.put("sync_alt", "\uea18");
        MAP.put("swap_horiz", "\ue8d4");
        MAP.put("home_repair_service", "\uf100");
        MAP.put("smartphone", "\ue32c");
        MAP.put("devices", "\ue1b1");
        MAP.put("hardware", "\uea59");
        MAP.put("unarchive", "\ue169"); 
        // v6.19.9：采样时间
        MAP.put("timer", "\ue425");
        // v6.19.30：补两个漏收录的名字（未知名字会被兜底画成一个小圆点 ——
        // 「添加偏移点」的 ＋、「取消」的 × 之前就是这样）
        MAP.put("add", "\ue145");
        MAP.put("close", "\ue5cd");
        // v6.19.31：最低亮度二级页入口图标
        MAP.put("brightness_low", "\ue1ad");
    }
    private Icons() {
    }

    static Typeface typeface(Context c) {
        if (sTypeface == null) {
            synchronized (Icons.class) {
                if (sTypeface == null) {
                    try {
                        // 字体放在 res/raw：先拷到缓存再加载，兼容所有版本（assets 里 aapt2 会写成反斜杠路径）
                        File f = new File(c.getCacheDir(), "materialicons.ttf");
                        if (!f.exists() || f.length() < 10000) {
                            InputStream in = c.getResources().openRawResource(R.raw.materialicons);
                            FileOutputStream out = new FileOutputStream(f);
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                            out.close();
                            in.close();
                        }
                        sTypeface = Typeface.createFromFile(f);
                        Log.i("NativeSettings", "icon font loaded: " + sTypeface);
                    } catch (Throwable t) {
                        Log.i("NativeSettings", "icon font FAIL: " + t);
                        sTypeface = Typeface.DEFAULT;
                    }
                }
            }
        }
        return sTypeface;
    }

    /** 图标名 → 字形；未知名字返回一个圆点，避免界面空白。 */
    static CharSequence glyph(String name) {
        String g = MAP.get(name);
        return g == null ? "•" : g;
    }
}
