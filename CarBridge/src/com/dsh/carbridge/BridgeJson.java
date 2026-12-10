package com.dsh.carbridge;

import android.content.Intent;
import android.os.Bundle;

import org.json.JSONObject;

/** 把一条高德导航广播转成一行精简 JSON，减少蓝牙/WiFi 传输量。 */
final class BridgeJson {

    private BridgeJson() {
    }

    static String fromIntent(Intent intent) throws Exception {
        JSONObject root = new JSONObject();
        root.put("t", System.currentTimeMillis());
        root.put("key", intent.getIntExtra("KEY_TYPE", 0));
        JSONObject extras = new JSONObject();
        Bundle bundle = intent.getExtras();
        if (bundle != null) {
            // 只对 10001 调用，这个帧本身很小；保留全部字段，避免以后加功能缺字段。
            for (String key : bundle.keySet()) {
                try {
                    Object value = bundle.get(key);
                    extras.put(key, value == null ? "" : String.valueOf(value));
                } catch (Throwable ignored) {
                    // 某一个奇怪的 Parcelable 不能让整条帧失败
                }
            }
        }
        root.put("extras", extras);
        return root.toString();
    }
}
