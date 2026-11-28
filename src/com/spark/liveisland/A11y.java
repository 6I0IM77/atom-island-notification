package com.spark.liveisland;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;

/** 只做保活：不读屏幕、不模拟点击。 */
public final class A11y extends AccessibilityService {
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        KeepAlive.start(this);
        KeepAlive.arm(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        KeepAlive.start(this);
        return super.onUnbind(intent);
    }
}
