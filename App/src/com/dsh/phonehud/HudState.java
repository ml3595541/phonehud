package com.dsh.phonehud;

/**
 * 屏幕渲染所需的全部数据。由导航源 / GPS / 系统状态写入，HudView 只读它。
 */
public class HudState {

    // 车速
    public float speedKmh = 0f;
    public float gpsSpeedKmh = 0f;
    public float linkSpeedKmh = 0f;
    public long lastLinkSpeedMs = 0L;
    public boolean linkSpeedValid = false;
    public long lastCarSpeedMs = 0L;
    public long lastNonZeroCarSpeedMs = 0L;
    public boolean carSpeedValid = false;
    public float carSpeedKmh = 0f;
    // 车机端 OBD 页转发过来的数据
    public float obdSpeedKmh = 0f;
    public float obdRpm = 0f;
    public float obdRpmMax = 6500f;
    public boolean obdSpeedValid = false;
    public boolean obdRpmValid = false;
    public boolean obdCoolantValid = false;
    public boolean obdVoltageValid = false;
    public boolean obdAvgValid = false;
    public boolean obdFuelRateValid = false;
    public boolean obdFuelLevelValid = false;
    public boolean obdMapValid = false;
    public boolean obdIatValid = false;
    public boolean obdAmbientValid = false;
    public boolean obdCabinValid = false;
    public boolean obdTpmsValid = false;
    public float obdCoolantC = 0f;
    public float obdVoltageV = 0f;
    public float obdAvgFuelL100 = 0f;
    public float obdFuelRateLph = 0f;
    public float obdFuelLevelPct = 0f;
    public float obdMapKpa = 0f;
    public float obdIatC = 0f;
    public float obdAmbientC = 0f;
    public float obdCabinC = 0f;
    public final float[] obdTpmsKpa = new float[4];
    public final float[] obdTpmsTempC = new float[4];
    public long lastObdMs = 0L;
    public int cameraDistM = 0;
    public long lastCameraMs = 0L;
    public int cameraSpeedKmh = 0;
    public int cameraType = 0;
    public int nextSegRemainM = 0;
    public int limit = 80;
    public boolean limitKnown = true;

    // 导航（当前由 MockNavSource 写入）
    public String maneuver = "right";          // right / left / straight
    public float distanceM = 300f;
    public String road = "中关村大街";
    public String next = "然后 直行 2.1 km";
    public String incident = "前方 1.2 km 事故 · 占用右侧车道";
    public float[] trafficKm = new float[]{3.1f, 1.4f, 0.7f};
    public long lastTmcMs = 0L;

    /** 13012 车道引导 */
    public static class Lane {
        public final int icon;
        public final boolean advised;
        public final boolean enabled;

        public Lane(int icon, boolean advised, boolean enabled) {
            this.icon = icon;
            this.advised = advised;
            this.enabled = enabled;
        }
    }

    public final java.util.List<Lane> lanes = new java.util.concurrent.CopyOnWriteArrayList<>();
    public long lastLaneMs = 0L;
    public int laneFrames = 0;
    public String lastLaneData = "";
    public float laneAnchorDistance = 0f;

    /** 13011 前方有序分段：status 1绿 2黄 3/4红；km 为段长 */
    public static class TmcSegment {
        public final int status;
        public final float km;

        public TmcSegment(int status, float km) {
            this.status = status;
            this.km = km;
        }
    }

    public final java.util.List<TmcSegment> tmcSegments = new java.util.concurrent.CopyOnWriteArrayList<>();
    public float remainKm = 5.2f;
    public int etaMin = 12;

    // 导航是否已接入（演示模式为 true；关闭演示后显示“导航未接入”）
    public boolean navLinked = true;
    public boolean demo = true;
    public boolean demoSpeed = true;

    /** 0 自动，1 高德原版，2 猴哥魔改 */
    public int navVendorPref = 0;
    public boolean lightDebug = false;
    /** 红绿灯显示补偿，正数增加显示秒数，负数减少 */
    public int lightOffsetSec = 0;
    /** 高德 10019 EXTRA_STATE=38 夜间 / 37 白天 */
    public boolean nightMode = false;
    /** 最近一次 10019 昼夜帧时间（elapsedRealtime） */
    public long lastDayNightMs = 0L;
    /** 最近一次 60021/巡航帧时间，用于防止巡航/导航来回闪 */
    public long lastCruiseFrameMs = 0L;
    /** 进入过巡航后，至少保持到该时间，避免 10001 单帧切回导航 */
    public long cruiseHoldUntilMs = 0L;
    /** 最近一次 10001 导航帧时间，防止 60021 的旧车速覆盖 */
    public long lastNavFrameMs = 0L;
    /** 收到导航结束帧后的等待时间，避免等待页和巡航页闪烁 */
    public long navEndPendingMs = 0L;

    /** demo / car / none */
    public String source = "demo";
    public boolean autoMode = false;
    public boolean cruise = false;
    public String currentRoad = "";
    public String cruiseRoad = "";
    public String exit12011Label = "";
    public int exit12011Distance = 0;
    public boolean intervalActive = false;
    public long lastIntervalMs = 0L;
    public int intervalAvgSpeed = 0;
    public int intervalLimit = 0;
    public String intervalStartText = "";
    public String intervalEndText = "";
    public long lastCarFrameMs = 0L;
    public long lastBtFrameMs = 0L;
    public long lastWifiFrameMs = 0L;
    public boolean wifiConnected = false;
    public boolean btConnected = false;
    public String wifiStatus = "";
    public int lastIcon = -1;
    public int lastNewIcon = -1;
    public String lastRoad = "";
    public String lastExitName = "";
    public String lastExitDir = "";

    /** 红绿灯相位：kind 0=左 1=直 2=右；state 1=灭 2=红 3=绿 4=黄 */
    public static class LightPhase {
        public int kind;
        public int state;
        public int seconds;

        public LightPhase(int kind, int state, int seconds) {
            this.kind = kind;
            this.state = state;
            this.seconds = seconds;
        }
    }

    public final java.util.List<LightPhase> lights = new java.util.concurrent.CopyOnWriteArrayList<>();
    public long lastLightMs = 0L;
    public String lastLightRaw = "";
    public int lightFrames = 0;
    public String lastLightData = "";
    public long lastLinkFrameMs = 0L;

    // 显示 / 系统
    public boolean mirror = false;
    public String clock = "--:--";
    public int battery = 100;

    // GPS
    public boolean gpsOn = false;
    public int sats = 0;
    public int satsUsed = 0;
    public long lastGpsMs = 0L;

    // 行程
    public float tripKm = 0f;
    public String tripTime = "00:00";
}
