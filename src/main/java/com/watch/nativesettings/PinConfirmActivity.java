package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;

/** 系统若以 Activity 方式投递钉扎请求，走这里。 */
public class PinConfirmActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PinUtil.accept(this, getIntent());
        finish();
    }
}
