package com.watch.nativesettings;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

import java.util.List;

/**
 * 一次性传感器探针：实测本机能不能读到「步数 / 心率」。
 *
 * 存在的理由：表盘上那些小功能（步数、心率、卡路里…）在我们这里一直是空的。
 * 调研结论是官方那条路被 signatureOrSystem 权限封死，唯一自主可控的是**标准 Android 传感器**，
 * 但"设备有传感器"和"我们的应用能注册成功"是两件事（后者还牵涉权限授予），
 * 所以先做最小实测，再决定实现范围。
 *
 * 结果全部打到 logcat（TAG = SensorProbe），用 `logcat | grep SensorProbe` 看。
 * 只在每个进程里跑一次；任何异常都吞掉，绝不影响应用正常启动。
 */
final class SensorProbe {

    private static final String TAG = "SensorProbe";
    private static boolean ran;

    private SensorProbe() {
    }

    static void runOnce(Context c) {
        if (ran) {
            return;
        }
        ran = true;
        try {
            SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) {
                Log.i(TAG, "SensorManager = null（拿不到）");
                return;
            }

            List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
            Log.i(TAG, "传感器总数 = " + (all == null ? -1 : all.size()));

            // 只列我们关心的几类，避免刷屏
            int[] want = {
                    Sensor.TYPE_STEP_COUNTER,
                    Sensor.TYPE_STEP_DETECTOR,
                    Sensor.TYPE_HEART_RATE,
                    Sensor.TYPE_HEART_BEAT,
                    Sensor.TYPE_ACCELEROMETER,
                    Sensor.TYPE_AMBIENT_TEMPERATURE,
            };
            String[] names = {
                    "STEP_COUNTER", "STEP_DETECTOR", "HEART_RATE",
                    "HEART_BEAT", "ACCELEROMETER", "AMBIENT_TEMPERATURE",
            };
            for (int i = 0; i < want.length; i++) {
                Sensor s = sm.getDefaultSensor(want[i]);
                if (s == null) {
                    Log.i(TAG, names[i] + " (type=" + want[i] + ") : **不存在**");
                } else {
                    Log.i(TAG, names[i] + " (type=" + want[i] + ") : 存在"
                            + " name=" + s.getName()
                            + " vendor=" + s.getVendor()
                            + " maxRange=" + s.getMaximumRange()
                            + " minDelay=" + s.getMinDelay());
                }
            }

            // 真正注册一次，看会不会被权限/其它原因拒绝
            register(sm, Sensor.TYPE_STEP_COUNTER, "STEP_COUNTER");
            register(sm, Sensor.TYPE_HEART_RATE, "HEART_RATE");
        } catch (Throwable t) {
            Log.i(TAG, "探针异常（已吞）: " + t);
        }
    }

    private static void register(SensorManager sm, int type, final String label) {
        try {
            Sensor s = sm.getDefaultSensor(type);
            if (s == null) {
                Log.i(TAG, "注册 " + label + " : 跳过（传感器不存在）");
                return;
            }
            Log.i(TAG, label + " : maxDelay=" + s.getMaxDelay() + " minDelay=" + s.getMinDelay()
                    + " fifoMax=" + s.getFifoMaxEventCount() + " reportingMode=" + s.getReportingMode()
                    + " type=" + s.getStringType());
            // 多种采样率各试一次：有的 HAL 只接受特定速率
            int[] rates = {SensorManager.SENSOR_DELAY_FASTEST, SensorManager.SENSOR_DELAY_GAME,
                    SensorManager.SENSOR_DELAY_UI, SensorManager.SENSOR_DELAY_NORMAL};
            String[] rn = {"FASTEST", "GAME", "UI", "NORMAL"};
            for (int i = 0; i < rates.length; i++) {
                boolean ok = false;
                try {
                    ok = sm.registerListener(new SensorEventListener() {
                        @Override
                        public void onSensorChanged(SensorEvent e) {
                            Log.i(TAG, "★ " + label + " 收到数据: "
                                    + (e.values.length > 0 ? String.valueOf(e.values[0]) : "NaN"));
                        }

                        @Override
                        public void onAccuracyChanged(Sensor sensor, int accuracy) {
                        }
                    }, s, rates[i]);
                } catch (Throwable t) {
                    Log.i(TAG, "注册 " + label + " @ " + rn[i] + " : 抛异常 " + t);
                    continue;
                }
                Log.i(TAG, "注册 " + label + " @ " + rn[i] + " : " + (ok ? "**成功**" : "失败"));
                if (ok) {
                    break;                              // 成功就停，避免重复注册
                }
            }
        } catch (Throwable t) {
            Log.i(TAG, "注册 " + label + " : 外层异常（已吞） " + t);
        }
    }
}
