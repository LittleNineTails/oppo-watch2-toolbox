package com.watch.nativesettings;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import java.util.WeakHashMap;

/**
 * v6.18：全局主题的落地点 —— 每个页面创建时套用主题底色；
 * 主题被改过（Theme.sGen 变了）时，页面回到前台会自动重建，颜色立刻生效。
 */
public class NsxApp extends Application {

    private final WeakHashMap<Activity, Integer> gens = new WeakHashMap<Activity, Integer>();

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle b) {
                Theme.apply(a);
                gens.put(a, Theme.sGen);
            }

            @Override
            public void onActivityStarted(Activity a) {
            }

            @Override
            public void onActivityResumed(Activity a) {
                Integer was = gens.get(a);
                if (was != null && was != Theme.sGen) {
                    gens.put(a, Theme.sGen);
                    Theme.apply(a);
                    a.recreate();          // 主题变了 → 重建页面，卡片颜色一起刷新
                }
            }

            @Override
            public void onActivityPaused(Activity a) {
            }

            @Override
            public void onActivityStopped(Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle b) {
            }

            @Override
            public void onActivityDestroyed(Activity a) {
                gens.remove(a);
            }
        });
    }
}
