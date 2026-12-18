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
    static volatile long lastUpdateMs;

    static void update(float speed, float rpm, float coolant, float voltage,
                       float avgFuel, float fuelLevel, float fuelRate) {
        speedKmh = speed;
        ObdStore.rpm = rpm;
        coolantC = coolant;
        voltageV = voltage;
        avgFuelL100 = avgFuel;
        fuelLevelPct = fuelLevel;
        fuelRateLph = fuelRate;
        lastUpdateMs = android.os.SystemClock.elapsedRealtime();
    }

    static boolean fresh() {
        return lastUpdateMs > 0L
                && android.os.SystemClock.elapsedRealtime() - lastUpdateMs < 6000L;
    }
}
