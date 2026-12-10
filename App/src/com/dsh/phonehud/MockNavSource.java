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

    private final HudState state;
    private int index = 0;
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
    }

    private static float sum(float[] a) {
        float s = 0f;
        for (float v : a) {
            s += v;
        }
        return s;
    }
}
