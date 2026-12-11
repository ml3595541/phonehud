package com.dsh.carbridge;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/** 无障碍保活：不读取窗口内容，只让系统把 CarBridge 当辅助功能常驻。 */
public class KeepAliveAccessibilityService extends AccessibilityService {

    private static final String TAG = "CarBridge";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Log.d(TAG, "accessibility connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
