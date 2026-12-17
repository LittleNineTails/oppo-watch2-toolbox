package com.watch.nativesettings;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.ScrollView;

/** 支持左滑手势的菜单根布局。 */
public class SwipeMenuLayout extends ScrollView {

    public interface OnSwipeLeftListener {
        void onSwipeLeft();
    }

    public interface OnSwipeRightListener {
        void onSwipeRight();
    }

    private OnSwipeLeftListener listener;
    private OnSwipeRightListener listenerR;
    private float downX;
    private float downY;

    public SwipeMenuLayout(Context context) {
        super(context);
    }

    public SwipeMenuLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setOnSwipeLeftListener(OnSwipeLeftListener l) {
        listener = l;
    }

    public void setOnSwipeRightListener(OnSwipeRightListener l) {
        listenerR = l;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                break;
            case MotionEvent.ACTION_UP:
                float dx = downX - e.getX();
                float dy = Math.abs(downY - e.getY());
                if (dy < 100 && dx > 120 && listener != null) {
                    listener.onSwipeLeft();
                    return true;
                }
                if (dy < 100 && dx < -120 && listenerR != null) {
                    listenerR.onSwipeRight();
                    return true;
                }
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(e);
    }
}