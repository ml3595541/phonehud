package com.dsh.phonehud;

/**
 * 演示用导航数据：三条预设路线循环，距离随车速减少，到路口后自动切换。
 *
 * <p>这个类就是以后接真实导航时最该被替换的部分。真实实现只要按
 * {@link NavSource} 的约定把数据写进 {@link HudState} 即可。</p>
 */
public class MockNavSource implements NavSource {

    private static final class Route {
        final String kind;
        final float distanceM;
        final String road;
        final String next;
        final String incident;
        final float[] trafficKm;
        final int limit;
        final int etaMin;

        Route(String kind, float distanceM, String road, String next,
              String incident, float[] trafficKm, int limit, int etaMin) {
            this.kind = kind;
            this.distanceM = distanceM;
            this.road = road;
            this.next = next;
            this.incident = incident;
            this.trafficKm = trafficKm;
            this.limit = limit;
            this.etaMin = etaMin;
        }
    }

    private static final Route[] ROUTES = new Route[]{
            new Route("right", 300f, "中关村大街", "然后 直行 2.1 km",
                    "前方 1.2 km 事故 · 占用右侧车道", new float[]{3.1f, 1.4f, 0.7f}, 80, 12),
            new Route("straight", 200f, "京藏高速", "然后 靠右 1.2 km",
                    "前方 5 km 区间测速 · 限速 100", new float[]{12.0f, 6.4f, 2.6f}, 100, 26),
            new Route("left", 1200f, "学清路", "然后 右转 800 m",
                    "前方 3 km 施工 · 车道变窄", new float[]{1.2f, 3.4f, 3.8f}, 80, 18),
    };

    private static final int[][] LANE_PATTERNS = {
            {0},              // 1 车道
            {0, 0},           // 2 车道
            {1, 0, 3},        // 3 车道
            {1, 0, 0, 3},     // 4 车道
            {1, 1, 0, 3},     // 4 车道左转
            {1, 0, 0},        // 3 车道靠左
            {0, 0, 3},        // 3 车道靠右
            {1, 0}            // 2 车道左转
    };
    private static final int[] LANE_ADVISED = {0, 1, 1, 1, 0, 0, 2, 0};
    private static final String[] LANE_MANEUVERS = {
            "straight", "straight", "right", "right",
            "left", "keep_left", "keep_right", "left"
    };

    private final HudState state;
    private int index = 0;
    private int laneIndex = 0;
    private long lastLaneChangeMs = 0L;
    private float distanceM = ROUTES[0].distanceM;
    private boolean enabled = true;

    public MockNavSource(HudState state) {
        this.state = state;
        apply(ROUTES[0]);
    }

    @Override
    public void tick(float dtSec, float speedKmh) {
        if (!enabled) {
            return;
        }
        distanceM -= Math.max(0f, speedKmh) / 3.6f * dtSec * 0.28f;
        if (distanceM < 30f) {
            nextManeuver();
            return;
        }
        state.distanceM = distanceM;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastLaneChangeMs == 0L) {
            lastLaneChangeMs = now;
        } else if (now - lastLaneChangeMs >= 3000L) {
            lastLaneChangeMs = now;
            laneIndex = (laneIndex + 1) % LANE_PATTERNS.length;
            applyLanePattern(laneIndex);
        }
        applyDemoLights();
    }

    @Override
    public void nextManeuver() {
        if (!enabled) {
            return;
        }
        index = (index + 1) % ROUTES.length;
        distanceM = ROUTES[index].distanceM;
        apply(ROUTES[index]);
    }

    @Override
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        state.demo = enabled;
        state.navLinked = enabled;
        if (enabled) {
            distanceM = ROUTES[index].distanceM;
            apply(ROUTES[index]);
        }
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public String name() {
        return "演示数据（Mock）";
    }

    private void apply(Route r) {
        state.maneuver = r.kind;
        state.distanceM = distanceM;
        state.road = r.road;
        state.next = r.next;
        state.incident = r.incident;
        state.trafficKm = r.trafficKm;
        state.limit = r.limit;
        state.remainKm = sum(r.trafficKm);
        state.etaMin = r.etaMin;
        state.navLinked = true;
        lastLaneChangeMs = android.os.SystemClock.elapsedRealtime();
        applyLanePattern(laneIndex);
        applyDemoLights();
    }

    private void applyLanePattern(int patternIndex) {
        int[] pattern = LANE_PATTERNS[patternIndex];
        int advised = LANE_ADVISED[patternIndex];
        state.lanes.clear();
        for (int i = 0; i < pattern.length; i++) {
            state.lanes.add(new HudState.Lane(pattern[i], i == advised, true));
        }
        state.maneuver = LANE_MANEUVERS[patternIndex];
        state.lastLaneMs = android.os.SystemClock.elapsedRealtime();
        state.laneAnchorDistance = state.distanceM;
    }

    private void applyDemoLights() {
        long now = android.os.SystemClock.elapsedRealtime();
        int t = (int) ((now / 1000L) % 30L);
        int lightState;
        int seconds;
        if (t < 20) {
            lightState = 2; // 红
            seconds = 20 - t;
        } else if (t < 25) {
            lightState = 3; // 绿
            seconds = 25 - t;
        } else {
            lightState = 4; // 黄
            seconds = 30 - t;
        }
        state.lights.clear();
        state.lights.add(new HudState.LightPhase(0, lightState, seconds));
        state.lights.add(new HudState.LightPhase(1, lightState, seconds));
        state.lights.add(new HudState.LightPhase(2, lightState, seconds));
        state.lastLightMs = now;
    }

    private static float sum(float[] a) {
        float s = 0f;
        for (float v : a) {
            s += v;
        }
        return s;
    }
}
