package com.watch.nativesettings;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;

/**
 * 【可行性探针】试着在**我们自己的进程里**把官方表盘引擎跑起来，而不是继续逆向合成。
 *
 * <p>若能跑通，AOD 就可以直接贴引擎画出来的 Bitmap —— 0 逆向、0 猜测、所有表盘一次到位。</p>
 *
 * <p>本类只做"试探 + 打日志"，不改动现有渲染链路；任何一步失败都只记一行日志。</p>
 *
 * <p>测试顺序：</p>
 * <ol>
 *   <li>DexClassLoader 挂 launcher APK + 表盘 APK；</li>
 *   <li>从表盘 dex 里找出 {@code *WatchFaceEngine} 类名；</li>
 *   <li>Class.forName 加载（同时验证框架类是否齐全）；</li>
 *   <li>列出构造器与 public 方法（看框架约定）；</li>
 *   <li>尝试实例化，并试着把 Canvas 交给可能的绘制方法。</li>
 * </ol>
 */
final class EngineProbe {

    private static final String TAG = "FaceDbg";
    private static final String LAUNCHER_APK = "/system/priv-app/HeyLauncher/HeyLauncher.apk";

    private EngineProbe() {
    }

    static void run(final Context ctx, final String pkg) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    probe(ctx, pkg);
                } catch (Throwable t) {
                    android.util.Log.i(TAG, "probe: 顶层异常 " + t);
                }
            }
        }, "engine-probe").start();
    }

    private static void probe(Context ctx, String pkg) {
        String faceApk;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            faceApk = ai.sourceDir;
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: 取表盘 APK 失败 " + t);
            return;
        }
        android.util.Log.i(TAG, "probe: face=" + faceApk);

        // ① 找出引擎类名（扫表盘 dex 字符串池）
        Set<String> cands = new LinkedHashSet<String>();
        try {
            ZipFile z = new ZipFile(faceApk);
            byte[] d = null;
            java.util.zip.ZipEntry e = z.getEntry("classes.dex");
            if (e != null) {
                java.io.InputStream in = z.getInputStream(e);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int rd;
                while ((rd = in.read(buf)) > 0) {
                    bo.write(buf, 0, rd);
                }
                in.close();
                d = bo.toByteArray();
            }
            z.close();
            if (d != null && d.length > 0x40) {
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
                    if (ln <= 0 || k + ln > d.length || ln > 120) {
                        continue;
                    }
                    String s = new String(d, k, ln, "UTF-8");
                    if (s.startsWith("L") && s.endsWith(";") && s.contains("WatchFaceEngine")) {
                        cands.add(s.substring(1, s.length() - 1).replace('/', '.'));
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: 扫 dex 失败 " + t);
        }
        android.util.Log.i(TAG, "probe: 候选引擎类 " + cands);

        // ② 挂 classloader
        ClassLoader cl;
        try {
            String path = LAUNCHER_APK + java.io.File.pathSeparator + faceApk;
            cl = new dalvik.system.DexClassLoader(path,
                    ctx.getCodeCacheDir().getAbsolutePath(), null, ClassLoader.getSystemClassLoader());
            android.util.Log.i(TAG, "probe: DexClassLoader ok");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: DexClassLoader 失败 " + t);
            return;
        }

        // ③ 先看框架基类能不能加载（这一步决定整条路是否成立）
        Class<?> base = null;
        try {
            base = Class.forName("com.heytap.wearable.support.watchface.base.BaseWatchFaceEngine", true, cl);
            android.util.Log.i(TAG, "probe: 基类加载 ok = " + base);
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: 基类加载失败 " + t);
            return;
        }

        // ④ 逐个加载候选引擎类（触发父类链/依赖检查）
        // 只认【表盘自己包里的】引擎类：com.heytap.wearable.watchface.<face>.XXXWatchFaceEngine
        // （其它候选都是框架类/lambda，实例化它们没有意义 —— 上一次探针就是在这里跑偏的）
        Class<?> engine = null;
        for (String cn : cands) {
            if (!cn.startsWith(pkg + ".") || !cn.endsWith("WatchFaceEngine")) {
                continue;
            }
            try {
                engine = Class.forName(cn, true, cl);
                android.util.Log.i(TAG, "probe: ★表盘引擎 = " + cn + " extends " + engine.getSuperclass());
            } catch (Throwable t) {
                android.util.Log.i(TAG, "probe: 表盘引擎加载失败 " + cn + " -> " + t);
            }
            break;
        }
        for (String cn : cands) {
            try {
                Class<?> c = Class.forName(cn, true, cl);
                android.util.Log.i(TAG, "probe: 引擎类 ok " + cn + " extends " + c.getSuperclass());
                if (engine == null) {
                    engine = c;
                }
            } catch (Throwable t) {
                android.util.Log.i(TAG, "probe: 引擎类加载失败 " + cn + " -> " + t);
            }
        }
        if (engine == null) {
            android.util.Log.i(TAG, "probe: 没有可用引擎类");
            return;
        }

        // ⑤ 列构造器与 public 方法（看框架约定）
        try {
            Constructor<?>[] cs = engine.getDeclaredConstructors();
            for (Constructor<?> c : cs) {
                android.util.Log.i(TAG, "probe: 构造器 " + c);
            }
            Method[] ms = engine.getMethods();
            List<String> names = new ArrayList<String>();
            for (Method m : ms) {
                String n = m.getName();
                if (n.contains("raw") || n.contains("init") || n.contains("on") || n.contains("Draw")
                        || n.contains("create") || n.contains("set")) {
                    names.add(n);
                }
            }
            android.util.Log.i(TAG, "probe: 关键方法 " + names);
            // 完整签名（只挑可能跟绘制/时间/生命周期有关的，避免刷屏）
            for (Method m : ms) {
                String n = m.getName().toLowerCase();
                if (n.contains("draw") || n.contains("oncreate") || n.contains("init")
                        || n.contains("time") || n.contains("layer") || n.contains("active")
                        || n.contains("surface") || n.contains("canvas")) {
                    android.util.Log.i(TAG, "probe: SIG " + m);
                }
            }
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: 反射失败 " + t);
        }

        // ⑥ 尝试实例化 + 交给它一张 Canvas
        Object inst = null;
        try {
            Constructor<?> c0 = engine.getDeclaredConstructor();
            c0.setAccessible(true);
            inst = c0.newInstance();
            android.util.Log.i(TAG, "probe: 无参实例化 ok");
        } catch (Throwable t) {
            android.util.Log.i(TAG, "probe: 无参实例化失败 " + t);
            try {
                Constructor<?> c1 = engine.getDeclaredConstructor(Context.class);
                c1.setAccessible(true);
                inst = c1.newInstance(ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY));
                android.util.Log.i(TAG, "probe: Context 实例化 ok");
            } catch (Throwable t2) {
                android.util.Log.i(TAG, "probe: Context 实例化失败 " + t2);
                Throwable cc = t2;
                for (int i = 0; i < 5 && cc != null; i++) {
                    android.util.Log.i(TAG, "probe: cause[" + i + "] " + cc);
                    cc = cc.getCause();
                }
                return;
            }
        }

        Bitmap bmp = Bitmap.createBitmap(402, 476, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(0xFF000000);
        int called = 0;
        for (Method m : engine.getMethods()) {
            if (!m.getName().equals("onDraw") && !m.getName().equals("draw")) {
                continue;
            }
            Class<?>[] ps = m.getParameterTypes();
            try {
                m.setAccessible(true);
                Object r;
                if (ps.length == 1 && ps[0] == Canvas.class) {
                    r = m.invoke(inst, cv);
                } else if (ps.length == 2 && ps[0] == Canvas.class) {
                    r = m.invoke(inst, cv, null);
                } else {
                    continue;
                }
                called++;
                android.util.Log.i(TAG, "probe: 调用 " + m.getName() + " 返回 " + r);
            } catch (Throwable t) {
                android.util.Log.i(TAG, "probe: 调用 " + m.getName() + " 失败 " + t);
            }
        }
        android.util.Log.i(TAG, "probe: 结束，调用次数=" + called
                + " 画布非空像素=" + (bmp.getPixel(201, 238) != 0xFF000000));
    }
}
