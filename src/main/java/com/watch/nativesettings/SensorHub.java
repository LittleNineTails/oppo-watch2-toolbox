package com.watch.nativesettings;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.Calendar;

/**
 * v6.19.66：表盘「小功能」的数据源 —— 步数 / 心率。
 *
 * 为什么自己做：官方那条路（complication provider）被 signatureOrSystem 权限封死，
 * 唯一自主可控的是**标准 Android 传感器**。真机实测（见 verify/AOD_项目进展.md）：
 *  · {@code TYPE_STEP_COUNTER}(19) 存在、注册成功 → 低功耗传感器，可以常驻注册；
 *    它是**开机以来的累计值**，所以「今日步数」必须自己拿基线减（见 {@link #stepsToday}）；
 *  · {@code TYPE_HEART_RATE}(21) 存在，但**必须**用 {@code SENSOR_DELAY_FASTEST} 注册
 *    （用 NORMAL 直接返回 false），而且是危险权限 {@code BODY_SENSORS}；
 *    心率传感器很费电 → 只做「按需突发读取」，取到值立刻注销；
 *  · 温度 / 天气**读不到**（前者设备上没有该传感器，后者 provider 走调用方白名单），
 *    本类不提供、不伪造。
 *
 * 线程模型：注册都发生在主线程（AOD 的绘制路径），SensorManager 的回调因此也在主线程，
 * 字段用 volatile 只是让「读」不依赖回调顺序，不需要任何锁。
 *
 * 韧性：所有异常一律吞掉 —— 拿不到就返回「未知」(-1)，绝不让 AOD 崩或卡。
 */
final class SensorHub {

    private static final String TAG = "NsxSensor";
    /** 心率是危险权限；manifest 里已声明（实测也可 adb pm grant 授予）。 */
    private static final String PERM_HR = "android.permission.BODY_SENSORS";
    /** 一次心率突发最多开 20 s：真机上首个读数要几秒，拿不到就放弃，绝不长期占着传感器。 */
    private static final long HR_BURST_MS = 20000L;

    private SensorHub() {
    }

    private static SensorManager mgr(Context c) {
        try {
            return (SensorManager) c.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 心率权限是否已授予（没授予时连注册都不试）。 */
    static boolean heartPermitted(Context c) {
        try {
            return c.checkSelfPermission(PERM_HR) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用户刚在设置页授过权：清掉「试过就放弃」的标记，下一帧就能重新读。 */
    static void notePermissionChanged(Context c) {
        if (heartPermitted(c)) {
            hrDenied = false;
        }
    }

    // ======================= 步数（常驻注册） =======================

    private static int users;                               // 视图挂载引用计数
    private static Context appCtx;                          // 只存 Application（不会泄漏）
    private static SensorEventListener stepCb;
    private static volatile float stepRaw = -1f;            // 开机以来累计（未知 = -1）
    private static volatile long stepRawAt;                 // 最后一次读数的时间（诊断用）

    /** 视图挂上窗口时调：引用计数到 1 才真正注册步数传感器。 */
    static void attach(Context c) {
        try {
            if (appCtx == null && c != null) {
                appCtx = c.getApplicationContext();
            }
            users++;
            if (users == 1) {
                registerSteps(c);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 视图离开窗口时调：最后一个视图走了就注销（AOD 不显示时不必占着传感器）。 */
    static void detach(Context c) {
        try {
            if (users > 0) {
                users--;
            }
            if (users == 0) {
                unregisterSteps();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void registerSteps(Context c) {
        try {
            SensorManager m = mgr(c);
            if (m == null || stepCb != null) {
                return;
            }
            Sensor s = m.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            if (s == null) {
                Log.i(TAG, "步数：设备无 TYPE_STEP_COUNTER");
                return;
            }
            stepCb = new SensorEventListener() {
                @Override
                public void onSensorChanged(SensorEvent e) {
                    try {
                        if (e != null && e.values != null && e.values.length > 0) {
                            stepRaw = e.values[0];
                            stepRawAt = System.currentTimeMillis();
                        }
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onAccuracyChanged(Sensor sensor, int accuracy) {
                }
            };
            // 实测：步数用 FASTEST 注册成功（minDelay=20000，HAL 自己会限流）
            if (!m.registerListener(stepCb, s, SensorManager.SENSOR_DELAY_FASTEST)) {
                stepCb = null;
                Log.w(TAG, "步数：注册失败");
            }
        } catch (Throwable t) {
            stepCb = null;
        }
    }

    private static void unregisterSteps() {
        try {
            SensorEventListener cb = stepCb;
            stepCb = null;
            if (cb != null && appCtx != null) {
                SensorManager m = mgr(appCtx);
                if (m != null) {
                    m.unregisterListener(cb);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 今日步数（拿不到返回 -1）。
     *
     * {@code TYPE_STEP_COUNTER} 给的是**开机以来**的累计值，所以这里维护一个「当日基线」：
     *  · 跨天 / 基线缺失 / 计数变小（重启或传感器归零）→ 就地重设基线，返回 0；
     *  · 否则返回 当前累计 - 基线。
     *
     * **口径说明**：基线是在「当天第一次读到传感器」时落的盘（持久化在 nsx 偏好里，
     * 进程重启不会丢）。所以只要 AOD 整天都在跑，这个数就是「今天走的步数」；
     * 如果当天很晚才第一次亮屏，则只统计基线之后的步数（会偏小）—— 这是标准
     * TYPE_STEP_COUNTER 的固有限制，官方表盘背后是健康服务在整天累计。
     */
    static int stepsToday(Context c) {
        try {
            float raw = stepRaw;
            if (raw < 0f) {
                return -1;
            }
            long now = (long) raw;
            int day = dayKey();
            long base = AodPrefs.stepBase(c);
            if (AodPrefs.stepDay(c) != day || base < 0 || now < base) {
                AodPrefs.setStepBase(c, now, day);
                return 0;
            }
            long d = now - base;
            return d > 999999L ? 999999 : (int) d;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 最后一步数读数的时间（毫秒 wall clock；0 = 还没有读数）。诊断用。 */
    static long stepAt() {
        return stepRawAt;
    }

    private static int dayKey() {
        Calendar k = Calendar.getInstance();
        return k.get(Calendar.YEAR) * 1000 + k.get(Calendar.DAY_OF_YEAR);
    }

    // ======================= 心率（按需突发） =======================

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile int hr = -1;                    // 最后一次读到的值
    private static volatile long hrAtElapsed;               // 成功读数的 elapsedRealtime
    private static volatile long hrAtWall;                  // 成功读数的 wall clock
    private static volatile long hrTryElapsed;              // 上次**尝试**的时间（失败也要计，免得每帧重试）
    private static volatile boolean hrBusy;
    private static volatile boolean hrDenied;                // 没权限 / 没传感器 / 器件拒收：不再重试
    private static SensorEventListener hrCb;

    /**
     * 心率：取回上次数值（未知 = -1）。到点就顺手起一次**突发读取**。
     *
     * 频率由偏好 {@link AodPrefs#heartSec} 决定（0 = 不自动读，只显示缓存值）：
     * 每 N 秒最多起一次突发，每次最多占传感器 {@link #HR_BURST_MS} 毫秒，**读到值立刻注销**。
     * 返回值直接来自缓存 —— 绘制路径不做任何阻塞等待。
     */
    static int heartRate(Context c) {
        try {
            int iv = AodPrefs.heartSec(c);
            if (iv > 0 && !hrBusy && !hrDenied) {
                long now = SystemClock.elapsedRealtime();
                if (hrTryElapsed == 0 || now - hrTryElapsed >= iv * 1000L) {
                    burst(c);
                }
            }
        } catch (Throwable ignored) {
        }
        return hr;
    }

    /** 最后一次心率的 wall clock（0 = 从未读到）。设置页用来显示状态。 */
    static long heartWall() {
        return hrAtWall;
    }

    /** 心率是否处于「读不了」状态（没权限/没传感器），设置页提示用。 */
    static boolean heartUnavailable() {
        return hrDenied;
    }

    private static void burst(Context c) {
        try {
            hrTryElapsed = SystemClock.elapsedRealtime();
            if (!heartPermitted(c)) {
                hrDenied = true;
                Log.i(TAG, "心率：没有 BODY_SENSORS 权限，跳过");
                return;
            }
            final SensorManager m = mgr(c);
            if (m == null) {
                return;
            }
            Sensor s = m.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            if (s == null) {
                hrDenied = true;
                Log.i(TAG, "心率：设备无 TYPE_HEART_RATE");
                return;
            }
            final SensorEventListener cb = new SensorEventListener() {
                @Override
                public void onSensorChanged(SensorEvent e) {
                    try {
                        if (e != null && e.values != null && e.values.length > 0 && e.values[0] > 0f) {
                            hr = Math.round(e.values[0]);
                            hrAtElapsed = SystemClock.elapsedRealtime();
                            hrAtWall = System.currentTimeMillis();
                            hrDenied = false;
                            stopBurst(m, this);         // 心率很费电：拿到值立刻注销
                        }
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onAccuracyChanged(Sensor sensor, int accuracy) {
                }
            };
            hrBusy = true;
            hrCb = cb;
            // 实测：心率**必须** FASTEST；SENSOR_DELAY_NORMAL 会返回 false
            if (!m.registerListener(cb, s, SensorManager.SENSOR_DELAY_FASTEST)) {
                stopBurst(m, cb);
                hrDenied = true;
                Log.w(TAG, "心率：FASTEST 注册也失败（器件拒收）");
                return;
            }
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    stopBurst(m, cb);               // 20 s 还没读数：放弃，下个间隔再试
                }
            }, HR_BURST_MS);
        } catch (Throwable t) {
            hrCb = null;
            hrBusy = false;
        }
    }

    /** 只注销自己那一次突发的回调（连发两次突发时，先到的超时不能把后一次掐掉）。 */
    private static void stopBurst(SensorManager m, SensorEventListener only) {
        try {
            if (hrCb == only) {
                hrCb = null;
                hrBusy = false;
            }
            if (m != null) {
                m.unregisterListener(only);
            }
        } catch (Throwable ignored) {
        }
    }
}
