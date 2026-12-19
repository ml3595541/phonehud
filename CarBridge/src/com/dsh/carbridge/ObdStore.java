package com.dsh.carbridge;

/** OBD 页面与桥接服务共享的最近数据。 */
final class ObdStore {
    private ObdStore() {
    }

    static volatile float speedKmh;
    static volatile float rpm;
    static volatile float coolantC;
    static volatile float voltageV;
    static volatile float avgFuelL100;
    static volatile float fuelLevelPct;
    static volatile float fuelRateLph;
    static volatile float mapKpa;
    static volatile float iatC;
    static volatile float ambientC;
    static volatile float cabinC;
    static volatile boolean ambientValid;
    static volatile boolean cabinValid;
    static volatile boolean tpmsValid;
    static final float[] tpmsKpa = new float[4];
    static final float[] tpmsTempC = new float[4];
    static volatile float rpmMax = 6500f;
    static volatile long lastUpdateMs;

    static void update(float speed, float rpm, float coolant, float voltage,
                       float avgFuel, float fuelLevel, float fuelRate, float maxRpm) {
        speedKmh = speed;
        ObdStore.rpm = rpm;
        coolantC = coolant;
        voltageV = voltage;
        avgFuelL100 = avgFuel;
        fuelLevelPct = fuelLevel;
        fuelRateLph = fuelRate;
        if (maxRpm > 1000f && maxRpm < 20000f) {
            rpmMax = maxRpm;
        }
        lastUpdateMs = android.os.SystemClock.elapsedRealtime();
    }

    static boolean fresh() {
        return lastUpdateMs > 0L
                && android.os.SystemClock.elapsedRealtime() - lastUpdateMs < 6000L;
    }
}
