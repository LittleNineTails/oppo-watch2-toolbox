package com.watch.nativesettings;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 系统若以广播方式投递钉扎请求，走这里。 */
public class PinConfirmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        PinUtil.accept(context, intent);
    }
}
