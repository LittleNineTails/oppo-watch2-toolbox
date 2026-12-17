package com.watch.nativesettings;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 用【官方表盘引擎自己】渲染一张预览图（不改动现有合成链路，仅验证/预览）。
 *
 * <p>API 来自探针实测：</p>
 * <pre>
 *   new XXXWatchFaceEngine(faceContext)
 *   onCreate() → initAfterOnCreate() → onActive() → onTimeChanged()
 *   onDrawBackLayer(Canvas, Rect) → onDrawFrontLayer(Canvas)
 * </pre>
 *
 * <p>两个实测坑：① 引擎构造器会 new Handler ⇒ 必须跑在有 Looper 的线程（HandlerThread）；
 * ② 引擎类可能在 classes2.dex，且名字不一定以 WatchFaceEngine 结尾 ⇒ 扫全部 dex、按包名前缀匹配。</p>
 */
final class EngineRender {

    private static final String TAG = "FaceDbg";
    private static final String LAUNCHER_APK = "/system/priv-app/HeyLauncher/HeyLauncher.apk";
    static final String OUT_DIR = "/sdcard/engine_preview";

    private EngineRender() {
    }

    static void renderAsync(final Context ctx, final String pkg) {
        android.os.HandlerThread t = new android.os.HandlerThread("engine",
                android.os.Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        new android.os.Handler(t.getLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    render(ctx, pkg);
                } catch (Throwable t) {
                    android.util.Log.i(TAG, "engine: 顶层异常 " + pkg + " -> " + t);
                }
            }
        });
    }

    static boolean render(Context ctx, String pkg) {
        String faceApk;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            faceApk = ai.sourceDir;
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: 取 APK 失败 " + pkg);
            return false;
        }

        ClassLoader cl;
        try {
            cl = new dalvik.system.DexClassLoader(LAUNCHER_APK + File.pathSeparator + faceApk,
                    ctx.getCodeCacheDir().getAbsolutePath(), null, ClassLoader.getSystemClassLoader());
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: loader 失败 " + t);
            return false;
        }

        Set<String> engines = findEngines(faceApk, pkg);
        android.util.Log.i(TAG, "engine: " + pkg + " 候选=" + engines);
        Set<String> layouts = findLayouts(faceApk);
        android.util.Log.i(TAG, "engine: " + pkg + " 布局候选=" + layouts);

        // ★ 正确入口：表盘的 WatchFaceLayout 子类。它内部会 createEngine()，并把 layout/config 都准备好。
        for (String ln : layouts) {
            if (tryLayout(ctx, pkg, cl, ln)) {
                return true;
            }
        }

        if (engines.isEmpty()) {
            return false;
        }

        for (String engineName : engines) {
            if (drawOne(ctx, pkg, cl, engineName)) {
                return true;
            }
        }
        return false;
    }

    /** 用表盘自己的 WatchFaceLayout 驱动：new Layout(ctx,0) → onCreate() → createEngine() → 引擎生命周期 → 绘制。 */
    private static boolean tryLayout(Context ctx, String pkg, ClassLoader cl, String layoutName) {
        Object layout;
        try {
            Class<?> lc = Class.forName(layoutName, true, cl);
            Constructor<?> c = lc.getDeclaredConstructor(Context.class, int.class);
            c.setAccessible(true);
            layout = c.newInstance(ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY), 0);
            android.util.Log.i(TAG, "engine: 布局实例化 ok " + layoutName);
        } catch (Throwable t) {
            Throwable cc = t;
            for (int i = 0; i < 3 && cc != null; i++) {
                android.util.Log.i(TAG, "engine: 布局实例化失败[" + i + "] " + layoutName + " -> " + cc);
                cc = cc.getCause();
            }
            return false;
        }
        for (String m : new String[]{"onCreate"}) {
            try {
                Method mm = layout.getClass().getMethod(m);
                mm.setAccessible(true);
                mm.invoke(layout);
                android.util.Log.i(TAG, "engine: layout." + m + " ok");
            } catch (Throwable t) {
                android.util.Log.i(TAG, "engine: layout." + m + " 失败 " + t);
            }
        }
        Object eng = null;
        try {
            Method ce = layout.getClass().getMethod("createEngine", Context.class);
            ce.setAccessible(true);
            eng = ce.invoke(layout, ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY));
            android.util.Log.i(TAG, "engine: createEngine -> " + (eng == null ? "null" : eng.getClass().getName()));
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: createEngine 失败 " + t);
        }
        if (eng == null) {
            return false;
        }
        return drive(ctx, pkg, cl, eng, layoutName.substring(layoutName.lastIndexOf('.') + 1));
    }

    /** 布局实现不在表盘里：在 HeyUIEngine.apk（WatchFaceService$AbsWatchFaceLayout）。 */
    private static final String UIENGINE_APK = "/system/app/HeyUIEngine/HeyUIEngine.apk";

    private static Set<String> findLayouts(String faceApk) {
        Set<String> out = new LinkedHashSet<String>();
        out.addAll(findClasses(faceApk, "WatchFaceLayout", false));
        out.addAll(findClasses(UIENGINE_APK, "AbsWatchFaceLayout", true));
        out.addAll(findClasses(UIENGINE_APK, "WatchFaceLayout", true));
        return out;
    }

    private static Set<String> findClasses(String apk, String suffix, boolean allowInner) {
        Set<String> out = new LinkedHashSet<String>();
        ZipFile z = null;
        try {
            z = new ZipFile(apk);
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.getName().matches("classes\\d*\\.dex")) {
                    continue;
                }
                byte[] d = readAll(z, ze);
                if (d == null || d.length < 0x40 || d[0] != 'd') {
                    continue;
                }
                int n = (d[0x38] & 0xFF) | ((d[0x39] & 0xFF) << 8) | ((d[0x3A] & 0xFF) << 16) | ((d[0x3B] & 0xFF) << 24);
                int off = (d[0x3C] & 0xFF) | ((d[0x3D] & 0xFF) << 8) | ((d[0x3E] & 0xFF) << 16) | ((d[0x3F] & 0xFF) << 24);
                for (int i = 0; i < n; i++) {
                    int p = (d[off + 4 * i] & 0xFF) | ((d[off + 4 * i + 1] & 0xFF) << 8)
                            | ((d[off + 4 * i + 2] & 0xFF) << 16) | ((d[off + 4 * i + 3] & 0xFF) << 24);
                    if (p <= 0 || p >= d.length) {
                        continue;
                    }
                    int k = p, shift = 0, ln = 0;
                    while (k < d.length) {
                        int b = d[k++] & 0xFF;
                        ln |= (b & 0x7F) << shift;
                        if ((b & 0x80) == 0) {
                            break;
                        }
                        shift += 7;
                    }
                    if (ln <= 0 || k + ln > d.length || ln > 160) {
                        continue;
                    }
                    String s = new String(d, k, ln, "UTF-8");
                    if (s.startsWith("L") && s.endsWith(";")) {
                        String cn = s.substring(1, s.length() - 1).replace('/', '.');
                        if (cn.endsWith(suffix) && (allowInner || !cn.contains("$"))) {
                            out.add(cn);
                        }
                    }
                }
            }
        } catch (Throwable t) {
        } finally {
            try { if (z != null) z.close(); } catch (Throwable ignored) { }
        }
        return out;
    }

    /** 跑引擎生命周期 + 绘制 + 存图（引擎实例已经拿到）。 */
    private static boolean drive(Context ctx, String pkg, ClassLoader cl, Object eng, String tag) {
        try {
            Class<?> cfgCls = Class.forName("com.heytap.wearable.support.watchface.runtime.config.WatchFaceConfig",
                    true, cl);
            java.lang.reflect.Constructor<?> cc = cfgCls.getDeclaredConstructor();
            cc.setAccessible(true);
            Object cfg = cc.newInstance();
            Method set = eng.getClass().getMethod("setWatchFaceConfig", cfgCls);
            set.setAccessible(true);
            set.invoke(eng, cfg);
            android.util.Log.i(TAG, "engine: setWatchFaceConfig ok (" + tag + ")");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: setWatchFaceConfig 跳过 " + t);
        }
        for (String m : new String[]{"onCreate", "onMcuResourceReady", "initAfterOnCreate", "onActive"}) {
            try {
                Method mm = eng.getClass().getMethod(m);
                mm.setAccessible(true);
                mm.invoke(eng);
                android.util.Log.i(TAG, "engine: " + m + " ok (" + tag + ")");
            } catch (Throwable t) {
                android.util.Log.i(TAG, "engine: " + m + " 失败 (" + tag + ") " + t);
                Throwable c2 = t.getCause();
                for (int i = 0; i < 2 && c2 != null; i++) {
                    android.util.Log.i(TAG, "engine: " + m + " cause[" + i + "] " + c2);
                    c2 = c2.getCause();
                }
            }
        }
        try {
            Method m = eng.getClass().getMethod("onTimeChanged");
            m.setAccessible(true);
            m.invoke(eng);
        } catch (Throwable ignored) {
        }

        Bitmap bmp = Bitmap.createBitmap(402, 476, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(0xFF000000);
        boolean drew = false;
        try {
            Method m = eng.getClass().getMethod("onDrawBackLayer", Canvas.class, Rect.class);
            m.setAccessible(true);
            m.invoke(eng, cv, new Rect(0, 0, 402, 476));
            drew = true;
            android.util.Log.i(TAG, "engine: onDrawBackLayer ok (" + tag + ")");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: onDrawBackLayer 失败 (" + tag + ") " + t);
            Throwable c2 = t.getCause();
            for (int i = 0; i < 2 && c2 != null; i++) {
                android.util.Log.i(TAG, "engine: draw cause[" + i + "] " + c2);
                c2 = c2.getCause();
            }
        }
        try {
            Method m = eng.getClass().getMethod("onDrawFrontLayer", Canvas.class);
            m.setAccessible(true);
            m.invoke(eng, cv);
        } catch (Throwable ignored) {
        }
        try {
            File base = ctx.getExternalFilesDir(null);
            File d = new File(base == null ? ctx.getFilesDir() : base, "engine_preview");
            if (!d.isDirectory()) {
                d.mkdirs();
            }
            File out = new File(d, tag + ".png");
            FileOutputStream fo = new FileOutputStream(out);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();
            android.util.Log.i(TAG, "engine: 已保存 " + out.getAbsolutePath() + " drew=" + drew);
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: 保存失败 " + t);
        }
        return drew;
    }

    private static boolean drawOne(Context ctx, String pkg, ClassLoader cl, String engineName) {
        Object eng;
        try {
            Class<?> ec = Class.forName(engineName, true, cl);
            Constructor<?> c = ec.getDeclaredConstructor(Context.class);
            c.setAccessible(true);
            eng = c.newInstance(ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY));
            android.util.Log.i(TAG, "engine: 实例化 ok " + engineName);
        } catch (Throwable t) {
            Throwable cc = t;
            for (int i = 0; i < 4 && cc != null; i++) {
                android.util.Log.i(TAG, "engine: 实例化失败[" + i + "] " + engineName + " -> " + cc);
                cc = cc.getCause();
            }
            return false;
        }

        // ① 注入 WatchFaceConfig（反射构造一个空配置；框架正常流程就是先 set 再 onCreate）
        try {
            Class<?> cfgCls = Class.forName("com.heytap.wearable.support.watchface.runtime.config.WatchFaceConfig",
                    true, cl);
            Object cfg = null;
            try {
                java.lang.reflect.Constructor<?> cc = cfgCls.getDeclaredConstructor();
                cc.setAccessible(true);
                cfg = cc.newInstance();
            } catch (Throwable t) {
                android.util.Log.i(TAG, "engine: WatchFaceConfig 无参构造失败 " + t);
            }
            if (cfg != null) {
                Method set = eng.getClass().getMethod("setWatchFaceConfig", cfgCls);
                set.setAccessible(true);
                set.invoke(eng, cfg);
                android.util.Log.i(TAG, "engine: setWatchFaceConfig ok");
            }
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: setWatchFaceConfig 失败 " + t);
        }

        for (String m : new String[]{"onCreate", "onMcuResourceReady", "initAfterOnCreate", "onActive"}) {
            try {
                Method mm = eng.getClass().getMethod(m);
                mm.setAccessible(true);
                mm.invoke(eng);
                android.util.Log.i(TAG, "engine: " + m + " ok");
            } catch (Throwable t) {
                android.util.Log.i(TAG, "engine: " + m + " 失败 " + t);
                Throwable cc = t.getCause();
                for (int i = 0; i < 3 && cc != null; i++) {
                    android.util.Log.i(TAG, "engine: " + m + " cause[" + i + "] " + cc);
                    cc = cc.getCause();
                }
            }
        }
        try {
            Method m = eng.getClass().getMethod("onTimeChanged");
            m.setAccessible(true);
            m.invoke(eng);
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: onTimeChanged 失败 " + t);
        }

        Bitmap bmp = Bitmap.createBitmap(402, 476, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(0xFF000000);
        boolean drew = false;
        try {
            Method m = eng.getClass().getMethod("onDrawBackLayer", Canvas.class, Rect.class);
            m.setAccessible(true);
            m.invoke(eng, cv, new Rect(0, 0, 402, 476));
            drew = true;
            android.util.Log.i(TAG, "engine: onDrawBackLayer ok");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: onDrawBackLayer 失败 " + t);
            Throwable cc = t.getCause();
            for (int i = 0; i < 3 && cc != null; i++) {
                android.util.Log.i(TAG, "engine: draw cause[" + i + "] " + cc);
                cc = cc.getCause();
            }
        }
        try {
            Method m = eng.getClass().getMethod("onDrawFrontLayer", Canvas.class);
            m.setAccessible(true);
            m.invoke(eng, cv);
            android.util.Log.i(TAG, "engine: onDrawFrontLayer ok");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: onDrawFrontLayer 失败 " + t);
        }

        try {
            // 输出到应用自己的外部目录：/sdcard/Android/data/<pkg>/files/engine_preview
            // （Android 11 不允许随便写 /sdcard 根目录，这里不需要任何权限且 adb 可直接 pull）
            File base = ctx.getExternalFilesDir(null);
            File d = new File(base == null ? ctx.getFilesDir() : base, "engine_preview");
            if (!d.isDirectory()) {
                d.mkdirs();
            }
            String shortName = pkg.substring(pkg.lastIndexOf('.') + 1);
            if (!engineName.endsWith(pkg.substring(pkg.lastIndexOf('.') + 1) + "WatchFaceEngine")) {
                shortName = shortName + "_" + engineName.substring(engineName.lastIndexOf('.') + 1);
            }
            File f = new File(d, shortName + ".png");
            FileOutputStream fo = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();
            android.util.Log.i(TAG, "engine: 已保存 " + f.getAbsolutePath() + " drew=" + drew);
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: 保存失败 " + t);
        }
        return drew;
    }

    /** 把框架类里所有 set/bind/attach/init/update/config/layout 方法打出来（找该注入什么）。 */
    static void dumpFramework(final Context ctx) {
        android.os.HandlerThread th = new android.os.HandlerThread("dump");
        th.start();
        new android.os.Handler(th.getLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    ClassLoader cl = new dalvik.system.DexClassLoader(LAUNCHER_APK + File.pathSeparator + UIENGINE_APK,
                            ctx.getCodeCacheDir().getAbsolutePath(), null,
                            ClassLoader.getSystemClassLoader());
                    String[] classes = new String[]{
                            "com.heytap.wearable.support.watchface.base.WatchFaceService$AbsWatchFaceLayout",
                            "com.heytap.wearable.support.watchface.customize.CustomizeSkuWatchFaceService$CustomWatchFaceLayout",
                    };
                    for (String cn : classes) {
                        try {
                            Class<?> c = Class.forName(cn, false, cl);
                            Class<?> cc0 = Class.forName(cn, false, cl);
                            android.util.Log.i(TAG, "fw: ==== " + cn + " abstract=" + java.lang.reflect.Modifier.isAbstract(cc0.getModifiers()));
                            for (java.lang.reflect.Constructor<?> cc : c.getDeclaredConstructors()) {
                                android.util.Log.i(TAG, "fw: CTOR " + cc);
                            }
                            for (Method m : c.getDeclaredMethods()) {
                                android.util.Log.i(TAG, "fw: M " + m);
                            }
                        } catch (Throwable tt) {
                            android.util.Log.i(TAG, "fw: 加载失败 " + cn + " -> " + tt);
                        }
                    }
                } catch (Throwable tt) {
                    android.util.Log.i(TAG, "fw: dump 失败 " + tt);
                }
            }
        });
    }

    /** 从表盘所有 dex 里找引擎类。 */
    private static Set<String> findEngines(String apk, String pkg) {
        Set<String> out = new LinkedHashSet<String>();
        ZipFile z = null;
        try {
            z = new ZipFile(apk);
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.getName().matches("classes\\d*\\.dex")) {
                    continue;
                }
                byte[] d = readAll(z, ze);
                if (d == null || d.length < 0x40 || d[0] != 'd' || d[3] != 0x0A) {
                    continue;
                }
                int n = (d[0x38] & 0xFF) | ((d[0x39] & 0xFF) << 8) | ((d[0x3A] & 0xFF) << 16) | ((d[0x3B] & 0xFF) << 24);
                int off = (d[0x3C] & 0xFF) | ((d[0x3D] & 0xFF) << 8) | ((d[0x3E] & 0xFF) << 16) | ((d[0x3F] & 0xFF) << 24);
                if (off <= 0 || off + 4L * n > d.length) {
                    continue;
                }
                for (int i = 0; i < n; i++) {
                    int p = (d[off + 4 * i] & 0xFF) | ((d[off + 4 * i + 1] & 0xFF) << 8)
                            | ((d[off + 4 * i + 2] & 0xFF) << 16) | ((d[off + 4 * i + 3] & 0xFF) << 24);
                    if (p <= 0 || p >= d.length) {
                        continue;
                    }
                    int k = p, shift = 0, ln = 0;
                    while (k < d.length) {
                        int b = d[k++] & 0xFF;
                        ln |= (b & 0x7F) << shift;
                        if ((b & 0x80) == 0) {
                            break;
                        }
                        shift += 7;
                    }
                    if (ln <= 0 || k + ln > d.length || ln > 120) {
                        continue;
                    }
                    String s = new String(d, k, ln, "UTF-8");
                    if (!s.startsWith("L") || !s.endsWith(";")) {
                        continue;
                    }
                    String cn = s.substring(1, s.length() - 1).replace('/', '.');
                    // 放宽：不要求包名前缀（有的盘的引擎类放在 ...impl.xxx 下），
                    // 只要是 WatchFaceEngine 结尾的具体类就收；后续会逐个试。
                    if (cn.endsWith("WatchFaceEngine") && !cn.contains("$")) {
                        out.add(cn);
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.i(TAG, "engine: 扫 dex 失败 " + t);
        } finally {
            try { if (z != null) z.close(); } catch (Throwable ignored) { }
        }
        return out;
    }

    private static byte[] readAll(ZipFile z, ZipEntry e) {
        java.io.InputStream in = null;
        try {
            in = z.getInputStream(e);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int rd;
            while ((rd = in.read(buf)) > 0) {
                bo.write(buf, 0, rd);
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }
}
