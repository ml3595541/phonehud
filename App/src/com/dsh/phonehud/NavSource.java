package com.dsh.phonehud;

/**
 * 导航数据源接口。
 *
 * <p>目前只有 {@link MockNavSource}（演示数据）。后续接入高德 / 百度 / 自绘导航时，
 * 新写一个实现类，在 MainActivity 里替换即可，HudView 不需要改动。</p>
 *
 * <p>实现类负责把数据写进 {@link HudState}：maneuver / distanceM / road / next /
 * incident / trafficKm / remainKm / etaMin。</p>
 */
public interface NavSource {

    /** 主线程定时调用，dt 单位秒，speedKmh 为当前车速。 */
    void tick(float dtSec, float speedKmh);

    /** 跳到下一个路口（设置面板里的调试按钮）。 */
    void nextManeuver();

    /** 打开 / 关闭该数据源。关闭后 HUD 显示“导航未接入”。 */
    void setEnabled(boolean enabled);

    boolean isEnabled();

    /** 数据源名称，显示在设置面板里。 */
    String name();
}
