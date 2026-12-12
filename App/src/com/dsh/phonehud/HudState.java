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

    public final java.util.List<Lane> lanes = new java.util.ArrayList<>();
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

    public final java.util.List<TmcSegment> tmcSegments = new java.util.ArrayList<>();
    public float remainKm = 5.2f;
    public int etaMin = 12;

    // 导航是否已接入（演示模式为 true；关闭演示后显示“导航未接入”）
    public boolean navLinked = true;
    public boolean demo = true;
    public boolean demoSpeed = true;

    /** 0 自动，1 高德原版，2 猴哥魔改 */
    public int navVendorPref = 0;
    public boolean lightDebug = false;
    /** 高德 10019 EXTRA_STATE=38 夜间 / 37 白天 */
    public boolean nightMode = false;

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

    public final java.util.List<LightPhase> lights = new java.util.ArrayList<>();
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
