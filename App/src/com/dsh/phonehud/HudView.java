package com.dsh.phonehud;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 2400×1080 设计稿的 Canvas 实现。按屏幕等比缩放并居中，镜像时整体水平翻转。
 */
public class HudView extends View {

    public interface Listener {
        void onToggleMirror();
        void onToggleDemoCruise();

        void onOpenSettings();
    }

    private static final int BG = 0xFF04070B;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int CYAN = 0xFF3AE2FF;
    private static final int MUTED = 0xFF7E94A8;
    private static final int DIM = 0xFF586C80;
    private static final int GREEN = 0xFF00D678;
    private static final int AMBER = 0xFFFFBA28;
    private static final int RED = 0xFFFF4A42;
    /** 距离下一个转弯/掉头超过这个值，先显示直行；进入 1.5 km 内再提示转弯。 */
    private static final float TURN_HINT_DISTANCE_M = 1500f;
    private boolean turnHintActive;

    private static final Typeface SANS_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface MONO = Typeface.create("monospace", Typeface.BOLD);

    private final HudState state;
    private final Listener listener;

    private final Paint pDigit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pReg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pMono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final GestureDetector gestures;
    private static final float TAN_25 = 0.46630766f;
    private final java.util.HashMap<Integer, android.graphics.Bitmap> laneBitmaps =
            new java.util.HashMap<>();
    private final Paint lanePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF settingsButton = new RectF(270f, 108f, 534f, 184f);
    private float laneMix = 0f;
    private long laneMixMs = 0L;
    private List<HudState.Lane> laneSnapshot = new ArrayList<>();
    private long laneSnapshotMs = 0L;

    public HudView(Context context, HudState state, Listener listener) {
        super(context);
        this.state = state;
        this.listener = listener;

        pDigit.setTypeface(SANS_BOLD);
        pReg.setTypeface(SANS);
        pMono.setTypeface(MONO);
        pText.setTypeface(SANS_BOLD);
        pStroke.setStyle(Paint.Style.STROKE);
        pFill.setStyle(Paint.Style.FILL);

        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (state.demo && speedArea(e)) {
                    listener.onToggleDemoCruise();
                    return true;
                }
                listener.onToggleMirror();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                // 设置改为“车速”旁的按钮，长按不再呼出
            }
        });
        setBackgroundColor(BG);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(BG);

        float s = Math.min(getWidth() / 2400f, getHeight() / 1080f);
        int save = canvas.save();
        canvas.translate((getWidth() - 2400f * s) / 2f, (getHeight() - 1080f * s) / 2f);
        canvas.scale(s, s);
        if (state.mirror) {
            canvas.translate(2400f, 0f);
            canvas.scale(-1f, 1f);
        }

        applyPendingNavEnd();
        drawBackground(canvas);
        drawTopBar(canvas);
        if (state.cruise && state.navLinked) {
            if (hasLanes()) {
                drawSpeed(canvas);
                drawCruiseLanes(canvas);
                drawCruiseRoad(canvas);
                drawLights(canvas);
            } else {
                drawSpeedCruise(canvas);
                drawLights(canvas);
            }
        } else {
            drawSpeed(canvas);
            boolean laneTarget = hasLanes();
            updateLaneSnapshot(laneTarget);
            updateLaneMix(laneTarget);
            if (laneMix > 0.001f) {
                int layer = canvas.saveLayerAlpha(0f, 0f, 2400f, 1080f,
                        Math.round(laneMix * 255f));
                drawLaneGuidance(canvas, laneSnapshot);
                canvas.restoreToCount(layer);
            }
            if (laneMix < 0.999f) {
                int layer = canvas.saveLayerAlpha(0f, 0f, 2400f, 1080f,
                        Math.round((1f - laneMix) * 255f));
                drawNavigation(canvas);
                drawTraffic(canvas);
                canvas.restoreToCount(layer);
            }
        }
        drawBrackets(canvas);
        drawLightDebug(canvas);
        drawVignette(canvas);
        drawNightDim(canvas);

        canvas.restoreToCount(save);
    }

    private void drawLightDebug(Canvas c) {
        if (!state.lightDebug || state.lastLightData.isEmpty()) {
            return;
        }
        String text = state.lastLightData;
        if (text.length() > 120) {
            text = text.substring(0, 120) + "...";
        }
        setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
        c.drawText(text, 80f, 1050f, pText);
    }

    private boolean speedArea(MotionEvent event) {
        float s = Math.min(getWidth() / 2400f, getHeight() / 1080f);
        float x = (event.getX() - (getWidth() - 2400f * s) / 2f) / s;
        float y = (event.getY() - (getHeight() - 1080f * s) / 2f) / s;
        // 演示模式双击速度数字区域：切换巡航/导航演示
        return y >= 220f && y <= 820f && x >= 0f && x <= 1800f;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float s = Math.min(getWidth() / 2400f, getHeight() / 1080f);
            float x = (event.getX() - (getWidth() - 2400f * s) / 2f) / s;
            float y = (event.getY() - (getHeight() - 1080f * s) / 2f) / s;
            if (state.mirror) {
                x = 2400f - x;
            }
            if (settingsButton.contains(x, y)) {
                listener.onOpenSettings();
                return true;
            }
        }
        gestures.onTouchEvent(event);
        return true;
    }

    // ---------------------------------------------------------------- scene

    private void applyPendingNavEnd() {
        if (state.navEndPendingMs <= 0L) {
            return;
        }
        if (android.os.SystemClock.elapsedRealtime() - state.navEndPendingMs >= 2000L) {
            state.navEndPendingMs = 0L;
            state.navLinked = false;
            state.cruise = false;
            state.lanes.clear();
            state.lastLaneMs = 0L;
        }
    }

    private void drawNightDim(Canvas c) {
        if (!state.nightMode) {
            return;
        }
        // 跟随高德夜间模式：整屏压暗，降低夜间刺眼亮度
        pFill.setColor(0x66000000);
        c.drawRect(0f, 0f, 2400f, 1080f, pFill);
    }

    private void drawBackground(Canvas c) {
        pFill.setShader(new RadialGradient(620f, 540f, 820f,
                0x2E1A546E, 0x001A546E, Shader.TileMode.CLAMP));
        c.drawCircle(620f, 540f, 820f, pFill);
        pFill.setShader(new RadialGradient(1700f, 300f, 720f,
                0x2D126082, 0x00126082, Shader.TileMode.CLAMP));
        c.drawCircle(1700f, 300f, 720f, pFill);
        pFill.setShader(null);

        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeWidth(1f);
        pStroke.setColor(0x0A5AA0BE);
        for (int x = 0; x <= 2400; x += 120) {
            c.drawLine(x, 0, x, 1080, pStroke);
        }
        for (int y = 0; y <= 1080; y += 120) {
            c.drawLine(0, y, 2400, y, pStroke);
        }
    }

    private void drawTopBar(Canvas c) {
        if (!intervalOn()) {
        // 六边形 logo
        path.reset();
        for (int i = 0; i < 6; i++) {
            double a = Math.toRadians(60 * i - 90);
            float x = 82f + 14f * (float) Math.cos(a);
            float y = 72f + 14f * (float) Math.sin(a);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        path.close();
        pStroke.setColor(0xBF3AE2FF);
        pStroke.setStrokeWidth(2f);
        c.drawPath(path, pStroke);

        path.reset();
        for (int i = 0; i < 6; i++) {
            double a = Math.toRadians(60 * i - 90);
            float x = 82f + 4f * (float) Math.cos(a);
            float y = 72f + 4f * (float) Math.sin(a);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        path.close();
        pFill.setColor(0xE63AE2FF);
        c.drawPath(path, pFill);

        setText(pText, 23f, 0xFFFFFFFF, Paint.Align.LEFT);
        float w = spaced(c, "NIGHT HUD", 112f, 79f, pText, 5.5f);
        if (state.demo) {
            setText(pText, 18f, 0xB3FFBA28, Paint.Align.LEFT);
            spaced(c, "DEMO", 112f + w + 22f, 79f, pText, 3f);
        } else if ("car".equals(state.source)) {
            setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "CAR", 112f + w + 22f, 79f, pText, 3f);
        } else if ("link".equals(state.source)) {
            setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "LINK", 112f + w + 22f, 79f, pText, 3f);
        } else if ("bt".equals(state.source)) {
            setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "BT", 112f + w + 22f, 79f, pText, 3f);
        } else if ("wifi".equals(state.source)) {
            setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "WIFI", 112f + w + 22f, 79f, pText, 3f);
        } else if ("auto".equals(state.source)) {
            setText(pText, 18f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "AUTO", 112f + w + 22f, 79f, pText, 3f);
        }

        }

        // 顶部数据栏：只显示有数据的 OBD 项，并让组居中
        boolean obd = obdFresh();
        List<String> texts = new ArrayList<>();
        List<Float> sizes = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        List<Float> gaps = new ArrayList<>();
        // 时间在最左，之后依次是车内外温度、燃油液位、油耗、电压、水温。
        texts.add(state.clock); sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
        texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
        if (obd) {
            StringBuilder env = new StringBuilder();
            if (state.obdCabinValid) {
                env.append(String.format(Locale.US, "内%.0f°", state.obdCabinC));
            }
            if (state.obdAmbientValid) {
                if (env.length() > 0) env.append(' ');
                env.append(String.format(Locale.US, "外%.0f°", state.obdAmbientC));
            }
            if (env.length() > 0) {
                texts.add(env.toString());
                sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
                texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
            }
        }
        if (obd && state.obdAvgValid) {
            texts.add(String.format(Locale.US, "%.1f", state.obdAvgFuelL100));
            sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
            texts.add("L/100km"); sizes.add(26f); colors.add(0xFFA8C0D0); gaps.add(10f);
            texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
        } else if (obd && state.obdFuelRateValid) {
            texts.add(String.format(Locale.US, "%.1f", state.obdFuelRateLph));
            sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
            texts.add("L/h"); sizes.add(26f); colors.add(0xFFA8C0D0); gaps.add(10f);
            texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
        }
        if (obd && state.obdVoltageValid) {
            texts.add(String.format(Locale.US, "%.1fV", state.obdVoltageV));
            sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
            texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
        }
        if (obd && state.obdCoolantValid) {
            texts.add(String.format(Locale.US, "%.0f°C", state.obdCoolantC));
            sizes.add(58f); colors.add(0xFFE2F0FA); gaps.add(10f);
            texts.add("/"); sizes.add(58f); colors.add(0xFF3AE2FF); gaps.add(10f);
        }
        if (!texts.isEmpty()) {
            gaps.set(gaps.size() - 1, 0f);
        }
        float total = 0f;
        for (int i = 0; i < texts.size(); i++) {
            setText(pMono, sizes.get(i), colors.get(i), Paint.Align.LEFT);
            total += pMono.measureText(texts.get(i)) + gaps.get(i);
        }
        float half = Math.max(300f, total / 2f + 100f);
        rect.set(1200f - half, 18f, 1200f + half, 140f);
        pFill.setShader(new LinearGradient(1200f - half, 0f, 1200f + half, 0f,
                new int[]{0x00125069, 0x6E125069, 0x00125069},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, pFill);
        pFill.setShader(null);
        float x = 1200f - total / 2f;
        for (int i = 0; i < texts.size(); i++) {
            setText(pMono, sizes.get(i), colors.get(i), Paint.Align.LEFT);
            c.drawText(texts.get(i), x, 108f, pMono);
            x += pMono.measureText(texts.get(i)) + gaps.get(i);
        }

        // GPS
        setText(pText, 21f, 0xFFFFFFFF, Paint.Align.LEFT);
        spaced(c, "GPS", 2038f, 79f, pText, 3.5f);
        setText(pMono, 25f, 0xFFFFFFFF, Paint.Align.LEFT);
        String gps = state.gpsOn ? (state.sats + "/" + state.satsUsed) : "--/--";
        c.drawText(gps, 2106f, 80f, pMono);

        // 电池
        pStroke.setColor(0xBE687C8E);
        pStroke.setStrokeWidth(2f);
        rect.set(2274f, 58f, 2330f, 86f);
        c.drawRoundRect(rect, 6f, 6f, pStroke);
        int level = Math.max(0, Math.min(100, state.battery));
        pFill.setColor(0xCC6ED6BA);
        rect.set(2278f, 62f, 2278f + 44f * level / 100f, 82f);
        c.drawRoundRect(rect, 3f, 3f, pFill);
        pFill.setColor(0xBE687C8E);
        c.drawRect(2332f, 67f, 2337f, 77f, pFill);
    }

    private void drawSettingsButton(Canvas c) {
        rect.set(settingsButton);
        pFill.setColor(0xCC0B1620);
        c.drawRoundRect(rect, 10f, 10f, pFill);
        pStroke.setColor(0xAA3AE2FF);
        pStroke.setStrokeWidth(1.5f);
        c.drawRoundRect(rect, 10f, 10f, pStroke);
        setText(pText, 42f, 0xFF3AE2FF, Paint.Align.LEFT);
        String label = "设置";
        float tracking = 7f;
        float textWidth = pText.measureText(label) + tracking * (label.length() - 1);
        float textX = settingsButton.centerX() - textWidth / 2f;
        Paint.FontMetrics fm = pText.getFontMetrics();
        float baseline = settingsButton.centerY() - (fm.ascent + fm.descent) / 2f;
        spaced(c, label, textX, baseline, pText, tracking);
    }

    private void drawSpeedScaleFlow(Canvas c) {
        if (!rpmValid()) return;
        float x0 = 70f;
        float x1 = 970f;
        float y0 = 748f;
        float y1 = 776f;
        float maxRpm = rpmMax();
        float rpm = obdFresh() ? Math.max(0f, state.obdRpm) : 0f;
        float frac = Math.max(0f, Math.min(1f, rpm / maxRpm));
        int zoneColor;
        int zoneLight;
        int zoneDark;
        if (frac < 0.5f) {
            zoneDark = 0xFF063B2C;
            zoneColor = 0xFF22D67A;
            zoneLight = 0xFF9BFFD0;
        } else if (frac < 0.75f) {
            zoneDark = 0xFF4A3A06;
            zoneColor = 0xFFFFC02E;
            zoneLight = 0xFFFFE7A0;
        } else {
            zoneDark = 0xFF4A1014;
            zoneColor = 0xFFFF4A42;
            zoneLight = 0xFFFFA39A;
        }

        // 刻度：8 等分，颜色不再跟车速/超速关联
        pStroke.setStrokeWidth(1.5f);
        for (int i = 0; i <= 8; i++) {
            float x = x0 + (x1 - x0) * i / 8f;
            boolean major = i == 0 || i == 4 || i == 8;
            pStroke.setColor(major ? 0xCC3AE2FF : 0x553A8EAA);
            c.drawLine(x, major ? 706f : 714f, x, 732f, pStroke);
        }

        rect.set(x0, y0, x1, y1);
        pFill.setColor(0xFF07141E);
        c.drawRoundRect(rect, 14f, 14f, pFill);

        float fillX = x0 + (x1 - x0) * frac;
        if (fillX > x0 + 2f) {
            rect.set(x0, y0, fillX, y1);
            pFill.setShader(new LinearGradient(x0, y0, fillX, y0,
                    new int[]{zoneDark, zoneColor, zoneLight},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, 14f, 14f, pFill);
            pFill.setShader(null);

            // 当前 RPM 位置：加粗光斑，颜色跟随转速区间
            float cy = (y0 + y1) / 2f;
            long t = android.os.SystemClock.elapsedRealtime();
            float pulse = 0.5f + 0.5f * (float) Math.sin(t / 220.0);
            float radius = 24f + pulse * 3f;
            pFill.setShader(new RadialGradient(fillX, cy, radius,
                    new int[]{0xFFFFFFFF, 0xEE000000 | (zoneLight & 0xFFFFFF),
                            0xAA000000 | (zoneColor & 0xFFFFFF),
                            0x00000000 | (zoneColor & 0xFFFFFF)},
                    new float[]{0f, 0.32f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(fillX, cy, radius, pFill);
            pFill.setShader(null);
            pFill.setColor(zoneLight);
            rect.set(fillX - 8f, cy - 14f, fillX + 8f, cy + 14f);
            c.drawRoundRect(rect, 8f, 8f, pFill);
            pFill.setColor(0xFFFFFFFF);
            c.drawCircle(fillX, cy, 3f, pFill);
        }

        pStroke.setColor(zoneColor);
        pStroke.setStrokeWidth(2f);
        rect.set(x0, y0, x1, y1);
        c.drawRoundRect(rect, 14f, 14f, pStroke);

        // 光斑正下方：实际转速数字，单位 RPM
        String rpmText = String.valueOf(Math.round(rpm));
        String rpmUnit = "RPM";
        setText(pMono, 42f, 0xFFFFFFFF, Paint.Align.LEFT);
        float rw = pMono.measureText(rpmText);
        setText(pText, 18f, 0xFFA8C0D0, Paint.Align.LEFT);
        float uw = pText.measureText(rpmUnit);
        float total = rw + 10f + uw;
        float tx = Math.max(70f, Math.min(970f - total, fillX - total / 2f));
        setText(pMono, 42f, 0xFFFFFFFF, Paint.Align.LEFT);
        c.drawText(rpmText, tx, 818f, pMono);
        setText(pText, 18f, 0xFFA8C0D0, Paint.Align.LEFT);
        c.drawText(rpmUnit, tx + rw + 10f, 818f, pText);

        postInvalidateOnAnimation();
    }

    private void drawSpeedCruise(Canvas c) {
        if (!intervalOn()) {
            drawSettingsButton(c);
            setText(pReg, 40f, 0xFFFFFFFF, Paint.Align.CENTER);
            c.drawText("车速", 1200f, 176f, pReg);
            setText(pText, 22f, 0xFFFFFFFF, Paint.Align.CENTER);
            spaced(c, "SPEED", 1200f, 220f, pText, 6f);
        }

        String value = String.valueOf(Math.round(Math.max(0f, state.speedKmh)));
        pDigit.setLetterSpacing(-0.01f);
        float size = 560f;
        setText(pDigit, size, speedColor(), Paint.Align.LEFT);
        while (pDigit.measureText(value) > 900f && size > 320f) {
            size -= 10f;
            pDigit.setTextSize(size);
        }
        float w = pDigit.measureText(value);
        pDigit.setShadowLayer(cameraAlert() ? 56f : 34f, 0f, 0f,
                cameraAlert() ? 0xCCFF4A42 : 0x553AE2FF);
        c.drawText(value, 1200f - w / 2f, 690f, pDigit);
        pDigit.clearShadowLayer();
        drawCameraBadge(c);

        boolean lights = lightsVisible();
        setText(pReg, 48f, 0xFFFFFFFF, Paint.Align.CENTER);
        c.drawText("km/h", 1200f, lights ? 760f : 728f, pReg);
        String cruiseRoad = currentRoadText();
        if (!cruiseRoad.isEmpty()) {
            if (lights) {
                // 有红绿灯：缩小并停在灯框上方，避免重合
                setText(pReg, 68f, 0xFFFFFFFF, Paint.Align.CENTER);
                c.drawText(ellipsize(pReg, cruiseRoad, 700f), 1200f, 820f, pReg);
            } else {
                // 无红绿灯：占用红绿灯那一排，文字高度接近灯框 190
                // 左侧必须给“里程/用时”留空间：一旦居中会压到左侧，就整体靠右
                setText(pReg, 200f, 0xFFFFFFFF, Paint.Align.CENTER);
                float fullW = pReg.measureText(cruiseRoad);
                float centeredLeft = 1200f - fullW / 2f;
                if (centeredLeft < 1080f) {
                    String shown = ellipsize(pReg, cruiseRoad, 1250f);
                    setText(pReg, 200f, 0xFFFFFFFF, Paint.Align.RIGHT);
                    c.drawText(shown, 2352f, 1012f, pReg);
                } else {
                    c.drawText(cruiseRoad, 1200f, 1012f, pReg);
                }
            }
        }
        drawIntervalBar(c);

        if (state.limitKnown) {
            pFill.setColor(0xFF0A0E14);
            c.drawCircle(168f, 930f, 82f, pFill);
            pStroke.setColor(0xE6FF4A42);
            pStroke.setStrokeWidth(12f);
            c.drawCircle(168f, 930f, 82f, pStroke);
            pStroke.setColor(0x1AFFFFFF);
            pStroke.setStrokeWidth(1f);
            c.drawCircle(168f, 930f, 64f, pStroke);
            setText(pDigit, state.limit >= 100 ? 52f : 62f, WHITE, Paint.Align.CENTER);
            c.drawText(String.valueOf(state.limit), 168f, 952f, pDigit);
            setText(pReg, 22f, 0xFFFFFFFF, Paint.Align.CENTER);
            c.drawText("限速", 168f, 1048f, pReg);
        }

        drawTripStats(c, state.limitKnown ? 320f : 168f, state.limitKnown ? 660f : 560f);
    }

    private void drawSpeed(Canvas c) {
        if (!intervalOn()) {
            drawSettingsButton(c);
            pFill.setColor(0xE63AE2FF);
            c.drawRect(64f, 146f, 70f, 184f, pFill);
            setText(pReg, 32f, 0xFFFFFFFF, Paint.Align.LEFT);
            c.drawText("车速", 92f, 176f, pReg);
            setText(pText, 21f, 0xFFFFFFFF, Paint.Align.LEFT);
            spaced(c, "SPEED", 166f, 176f, pText, 5.4f);
        }

        String value = String.valueOf(Math.round(Math.max(0f, state.speedKmh)));
        setText(pDigit, 560f, speedColor(), Paint.Align.LEFT);
        pDigit.setLetterSpacing(-0.01f);
        float size = 560f;
        while (pDigit.measureText(value) > 820f && size > 320f) {
            size -= 10f;
            pDigit.setTextSize(size);
        }
        pDigit.setShadowLayer(cameraAlert() ? 56f : 34f, 0f, 0f,
                cameraAlert() ? 0xCCFF4A42 : 0x553AE2FF);
        c.drawText(value, 64f, 690f, pDigit);
        pDigit.clearShadowLayer();
        drawCameraBadge(c);

        float w = pDigit.measureText(value);
        setText(pReg, 46f, 0xFFFFFFFF, Paint.Align.LEFT);
        c.drawText("km/h", 64f + w + 22f, 688f, pReg);

        // 有 OBD 转速时才显示转速表；没有数据时隐藏
        if (rpmValid()) {
            drawSpeedScaleFlow(c);
            setText(pMono, 22f, 0xFFFFFFFF, Paint.Align.LEFT);
            c.drawText("0", 64f, 802f, pMono);
            setText(pMono, 22f, 0xFFFFFFFF, Paint.Align.RIGHT);
            c.drawText(String.valueOf(Math.round(rpmMax())), 982f, 802f, pMono);
        }

        drawIntervalBar(c);

        // 限速牌：没有收到 LIMITED_SPEED 就整个不画，不猜数字
        if (state.limitKnown) {
            pFill.setColor(0xFF0A0E14);
            c.drawCircle(168f, 930f, 82f, pFill);
            pStroke.setColor(0xE6FF4A42);
            pStroke.setStrokeWidth(12f);
            c.drawCircle(168f, 930f, 82f, pStroke);
            pStroke.setColor(0x1AFFFFFF);
            pStroke.setStrokeWidth(1f);
            c.drawCircle(168f, 930f, 64f, pStroke);
            setText(pDigit, state.limit >= 100 ? 52f : 62f, WHITE, Paint.Align.CENTER);
            c.drawText(String.valueOf(state.limit), 168f, 952f, pDigit);
            setText(pReg, 22f, 0xFFFFFFFF, Paint.Align.CENTER);
            c.drawText("限速", 168f, 1048f, pReg);
        }

        // 里程 / 用时
        drawTripStats(c, state.limitKnown ? 320f : 168f, state.limitKnown ? 660f : 560f);
    }

    private boolean rpmValid() {
        return obdFresh() && state.obdRpmValid;
    }

    private float rpmMax() {
        return state.obdRpmMax > 1000f && state.obdRpmMax < 20000f
                ? state.obdRpmMax : 6500f;
    }

    private boolean obdFresh() {
        return state.lastObdMs > 0L
                && android.os.SystemClock.elapsedRealtime() - state.lastObdMs < 5000L;
    }

    private void drawTripStats(Canvas c, float kmX, float timeX) {
        // 每 15 秒切换一组：里程+胎压 / 行驶时间+剩余油量。
        boolean first = ((android.os.SystemClock.elapsedRealtime() / 15000L) & 1L) == 0L;
        boolean showTime = !first;
        setText(pText, 76f, 0xFFFFFFFF, Paint.Align.LEFT);
        spaced(c, showTime ? "用时" : "里程", kmX, 905f, pText, 7f);
        String value = showTime
                ? state.tripTime
                : String.format(Locale.US, "%.1f", state.tripKm);
        float valueSize = 100f;
        setText(pMono, valueSize, WHITE, Paint.Align.LEFT);
        while (pMono.measureText(value) > 250f && valueSize > 64f) {
            valueSize -= 6f;
            pMono.setTextSize(valueSize);
        }
        c.drawText(value, kmX, 1010f, pMono);
        if (!showTime) {
            float kw = pMono.measureText(value);
            setText(pReg, 46f, 0xFFFFFFFF, Paint.Align.LEFT);
            c.drawText("km", kmX + kw + 14f, 1008f, pReg);
        }

        if (first) {
            drawTirePressure(c, timeX);
        } else {
            drawFuelLevel(c, timeX);
        }
    }

    private void drawFuelLevel(Canvas c, float x) {
        setText(pText, 76f, 0xFFFFFFFF, Paint.Align.LEFT);
        spaced(c, "剩余油量", x, 905f, pText, 7f);
        String value = state.obdFuelLevelValid
                ? String.format(Locale.US, "%.0f%%", state.obdFuelLevelPct)
                : "--";
        setText(pMono, 100f, WHITE, Paint.Align.LEFT);
        c.drawText(value, x, 1010f, pMono);
    }

    private void drawTirePressure(Canvas c, float x) {
        if (!obdFresh() || !state.obdTpmsValid) {
            setText(pMono, 100f, MUTED, Paint.Align.CENTER);
            c.drawText("--", x + 183f, 980f, pMono);
            return;
        }
        // 竖置简易底盘：车身/传动轴/后桥 + 四轮；胎压数字在轮胎外侧。
        pFill.setColor(0xFF0F1D27);
        rect.set(x + 161f, 860f, x + 205f, 920f);
        c.drawRoundRect(rect, 10f, 10f, pFill);
        pStroke.setColor(0xFF3E7088);
        pStroke.setStrokeWidth(3f);
        c.drawRoundRect(rect, 10f, 10f, pStroke);

        pStroke.setColor(0xFF315A6E);
        pStroke.setStrokeWidth(8f);
        c.drawLine(x + 138f, 885f, x + 228f, 885f, pStroke);
        c.drawLine(x + 138f, 1005f, x + 228f, 1005f, pStroke);

        pStroke.setStrokeWidth(6f);
        c.drawLine(x + 183f, 920f, x + 183f, 1005f, pStroke);

        pFill.setColor(0xFF142632);
        rect.set(x + 167f, 989f, x + 199f, 1021f);
        c.drawOval(rect, pFill);
        pStroke.setStrokeWidth(3f);
        c.drawOval(rect, pStroke);

        drawTire(c, x + 102f, 850f, state.obdTpmsKpa[0]);
        drawTire(c, x + 228f, 850f, state.obdTpmsKpa[1]);
        drawTire(c, x + 102f, 970f, state.obdTpmsKpa[2]);
        drawTire(c, x + 228f, 970f, state.obdTpmsKpa[3]);

        drawTireLabel(c, x - 20f, 855f, state.obdTpmsKpa[0]);
        drawTireLabel(c, x + 286f, 855f, state.obdTpmsKpa[1]);
        drawTireLabel(c, x - 20f, 975f, state.obdTpmsKpa[2]);
        drawTireLabel(c, x + 286f, 975f, state.obdTpmsKpa[3]);
    }

    private void drawTire(Canvas c, float x, float y, float kpa) {
        float bar = kpa / 100f;
        pFill.setColor(tireColor(bar));
        rect.set(x, y, x + 36f, y + 70f);
        c.drawRoundRect(rect, 9f, 9f, pFill);
        pStroke.setColor(0xDC081016);
        pStroke.setStrokeWidth(2f);
        c.drawRoundRect(rect, 9f, 9f, pStroke);
        pStroke.setColor(0x50081016);
        pStroke.setStrokeWidth(1f);
        for (float yy = y + 11f; yy + 1f < y + 61f; yy += 8f) {
            c.drawLine(x + 7f, yy, x + 29f, yy, pStroke);
        }
    }

    private void drawTireLabel(Canvas c, float x, float y, float kpa) {
        // 桥接发送 kPa；HUD 统一换算为 bar 显示（283 kPa = 2.83 bar）。
        float bar = kpa / 100f;
        int color = tireColor(bar);
        pFill.setColor(0xF2070E14);
        rect.set(x, y, x + 100f, y + 60f);
        c.drawRoundRect(rect, 12f, 12f, pFill);
        pStroke.setColor(color);
        pStroke.setStrokeWidth(2f);
        c.drawRoundRect(rect, 12f, 12f, pStroke);

        setText(pMono, 38f, WHITE, Paint.Align.CENTER);
        Paint.FontMetrics fm = pMono.getFontMetrics();
        c.drawText(String.format(Locale.US, "%.2f", bar),
                x + 50f, y + 23f - (fm.ascent + fm.descent) / 2f, pMono);
        setText(pText, 16f, MUTED, Paint.Align.CENTER);
        Paint.FontMetrics ufm = pText.getFontMetrics();
        c.drawText("bar", x + 50f, y + 47f - (ufm.ascent + ufm.descent) / 2f, pText);
    }

    private int tireColor(float bar) {
        if (bar < 2.0f || bar > 2.8f) return RED;
        if (bar < 2.2f) return AMBER;
        return GREEN;
    }

    private boolean intervalOn() {
        return state.intervalActive && state.lastIntervalMs > 0L
                && android.os.SystemClock.elapsedRealtime() - state.lastIntervalMs < 5000L;
    }

    private boolean cameraOn() {
        return state.cameraSpeedKmh > 0 && state.cameraDistM > 0
                && state.lastCameraMs > 0L
                && android.os.SystemClock.elapsedRealtime() - state.lastCameraMs < 5000L;
    }

    private boolean cameraAlert() {
        return cameraOn() && state.cameraDistM <= 500
                && state.speedKmh > state.cameraSpeedKmh;
    }

    private int speedColor() {
        if (cameraAlert()) {
            return ((android.os.SystemClock.elapsedRealtime() / 300L) & 1L) == 0L
                    ? 0xFFFF4A42 : WHITE;
        }
        return state.limitKnown && state.speedKmh > state.limit ? 0xFFFF4A42 : WHITE;
    }

    private void drawCameraBadge(Canvas c) {
        if (!cameraOn()) {
            return;
        }
        boolean alert = cameraAlert();
        int color = alert ? 0xFFFF4A42 : 0xFF3AE2FF;
        float x = 930f;
        float y = 210f;
        rect.set(x, y, x + 72f, y + 48f);
        pFill.setColor(0xCC0B1620);
        c.drawRoundRect(rect, 8f, 8f, pFill);
        pStroke.setColor(color);
        pStroke.setStrokeWidth(3f);
        c.drawRoundRect(rect, 8f, 8f, pStroke);
        pFill.setColor(color);
        c.drawCircle(x + 54f, y + 24f, 10f, pFill);
        pFill.setColor(0xFF0B1620);
        c.drawCircle(x + 54f, y + 24f, 5f, pFill);
        c.drawRect(x + 14f, y + 12f, x + 36f, y + 34f, pStroke);
        setText(pDigit, 26f, color, Paint.Align.LEFT);
        c.drawText(String.valueOf(state.cameraSpeedKmh), x + 84f, y + 34f, pDigit);
        if (state.cameraDistM > 0) {
            setText(pReg, 21f, alert ? 0xFFFF8A80 : 0xFFFFFFFF, Paint.Align.LEFT);
            String d = state.cameraDistM >= 1000
                    ? String.format(java.util.Locale.US, "%.1fkm", state.cameraDistM / 1000f)
                    : state.cameraDistM + "m";
            c.drawText(d, x + 84f, y + 58f, pReg);
        }
        if (alert) {
            postInvalidateOnAnimation();
        }
    }

    private void drawIntervalBar(Canvas c) {
        if (!intervalOn()) {
            return;
        }
        float x0 = 112f;
        float x1 = 1040f;
        float y0 = 30f;
        float y1 = 184f;
        boolean over = state.intervalLimit > 0 && state.intervalAvgSpeed > state.intervalLimit;
        boolean blink = over && ((android.os.SystemClock.elapsedRealtime() / 900L) & 1L) == 0L;

        rect.set(x0, y0, x1, y1);
        pFill.setColor(0x803AE2FF);
        c.drawRoundRect(rect, 12f, 12f, pFill);
        pStroke.setColor(0xCCBFEFFF);
        pStroke.setStrokeWidth(2.5f);
        c.drawRoundRect(rect, 12f, 12f, pStroke);

        String pre;
        String num = "";
        String post = "";
        if (state.intervalAvgSpeed > 0) {
            pre = "区间 ";
            num = String.valueOf(state.intervalAvgSpeed);
            if (!state.intervalEndText.isEmpty()) {
                post = "  剩余 " + state.intervalEndText;
            }
        } else if (!state.intervalStartText.isEmpty()) {
            pre = "区间 前方 " + state.intervalStartText;
        } else {
            pre = "区间测速";
        }

        float maxW = (x1 - x0) - 36f;
        float maxH = (y1 - y0) - 20f;
        float numSize = num.isEmpty() ? 90f : 130f;
        float labelSize = num.isEmpty() ? numSize : numSize * 0.72f;
        while (numSize > 30f) {
            labelSize = num.isEmpty() ? numSize : numSize * 0.72f;
            setText(pReg, labelSize, WHITE, Paint.Align.LEFT);
            float preW = pReg.measureText(pre);
            float postW = pReg.measureText(post);
            setText(pReg, numSize, WHITE, Paint.Align.LEFT);
            float numW = num.isEmpty() ? 0f : pReg.measureText(num);
            if (preW + numW + postW <= maxW && numSize <= maxH) {
                break;
            }
            numSize -= 2f;
        }

        setText(pReg, labelSize, WHITE, Paint.Align.LEFT);
        float preW = pReg.measureText(pre);
        float postW = pReg.measureText(post);
        setText(pReg, numSize, WHITE, Paint.Align.LEFT);
        float numW = num.isEmpty() ? 0f : pReg.measureText(num);
        float totalW = preW + numW + postW;
        float tx = x0 + (x1 - x0 - totalW) / 2f;
        setText(pReg, numSize, WHITE, Paint.Align.LEFT);
        android.graphics.Paint.FontMetrics fm = pReg.getFontMetrics();
        float ty = (y0 + y1) / 2f - (fm.ascent + fm.descent) / 2f;

        setText(pReg, labelSize, WHITE, Paint.Align.LEFT);
        c.drawText(pre, tx, ty, pReg);
        if (!num.isEmpty()) {
            int numColor = over ? (blink ? 0xFFFF4A42 : 0x22FF4A42) : WHITE;
            setText(pReg, numSize, numColor, Paint.Align.LEFT);
            if (over && blink) {
                pReg.setShadowLayer(30f, 0f, 0f, 0xCCFF4A42);
            }
            c.drawText(num, tx + preW, ty, pReg);
            pReg.clearShadowLayer();
        }
        if (!post.isEmpty()) {
            setText(pReg, labelSize, WHITE, Paint.Align.LEFT);
            c.drawText(post, tx + preW + numW, ty, pReg);
        }
        if (over) {
            postInvalidateOnAnimation();
        }
    }

    private void drawCruiseLanes(Canvas c) {
        java.util.List<HudState.Lane> lanes = new java.util.ArrayList<>(state.lanes);
        int n = lanes.size();
        if (n == 0) {
            return;
        }
        float x0 = 1102f;
        float x1 = 2352f;
        float spacing = (x1 - x0) / n;
        float arrowLength = n <= 3 ? 440f : (n <= 5 ? 420f : (n == 6 ? 380f : 340f));
        float center = (x0 + x1) / 2f;
        boolean anyAdvised = false;
        for (HudState.Lane lane : lanes) {
            if (lane.advised) {
                anyAdvised = true;
                break;
            }
        }
        for (int i = 0; i < n; i++) {
            HudState.Lane lane = lanes.get(i);
            float cx = center + (i - (n - 1) / 2f) * spacing;
            int color;
            if (!lane.enabled) {
                color = 0x803AE2FF;
            } else if (anyAdvised && !lane.advised) {
                color = 0xCC3AE2FF;
            } else {
                color = 0xFF3AE2FF;
            }
            android.graphics.Bitmap bmp = laneBitmap(lane.icon);
            if (bmp != null) {
                drawLaneBitmap(c, bmp, cx, 452f, spacing, arrowLength, color);
            }
        }
    }

    private void drawCruiseRoad(Canvas c) {
        String road = currentRoadText();
        if (road.isEmpty()) {
            return;
        }
        // 巡航车道模式：道路名放在红绿灯卡片正上方
        setText(pReg, 136f, 0xFFFFFFFF, Paint.Align.CENTER);
        c.drawText(ellipsize(pReg, road, 1220f), 1727f, 805f, pReg);
    }

    private boolean lightsVisible() {
        return state.lights != null && !state.lights.isEmpty()
                && state.lastLightMs > 0L
                && android.os.SystemClock.elapsedRealtime() - state.lastLightMs <= 30000L;
    }

    private String currentRoadText() {
        if (state.currentRoad != null && !state.currentRoad.isEmpty()) {
            return state.currentRoad;
        }
        if (state.cruiseRoad != null && !state.cruiseRoad.isEmpty()) {
            return state.cruiseRoad;
        }
        if (state.road != null && !state.road.isEmpty()) {
            return state.road;
        }
        return state.lastRoad == null ? "" : state.lastRoad;
    }

    private void drawCurrentRoadLine(Canvas c, float x, float y, float maxWidth, float size) {
        String road = currentRoadText();
        if (road.isEmpty()) {
            return;
        }
        setText(pReg, size, 0xFFFFFFFF, Paint.Align.RIGHT);
        c.drawText(ellipsize(pReg, road, maxWidth), x, y, pReg);
    }

    private void drawNavigation(Canvas c) {
        if (state.navLinked && state.incident != null && !state.incident.isEmpty()) {
            drawIncident(c);
        }
        drawArrow(c);

        if (!state.navLinked) {
            boolean car = "car".equals(state.source);
            boolean link = "link".equals(state.source);
            boolean bt = "bt".equals(state.source);
            boolean wifi = "wifi".equals(state.source);
            boolean auto = "auto".equals(state.source);
            String waitTitle;
            String waitHint;
            if (auto) {
                waitTitle = state.wifiConnected ? "WiFi 已连接，等待数据…"
                        : "等待 WiFi / 蓝牙…";
                waitHint = "手机开热点，车机连 19800";
            } else if (car) {
                waitTitle = "等待车机版广播…";
                waitHint = "打开高德车机版开始导航";
            } else if (link) {
                waitTitle = "等待高德 LinkSDK…";
                waitHint = "打开高德开始导航，HUD 自动绑定";
            } else if (bt) {
                waitTitle = "等待车机蓝牙…";
                waitHint = "打开车机桥，并在设置里选择车机蓝牙";
            } else if (wifi) {
                waitTitle = state.wifiConnected ? "WiFi 已连接，等待数据…"
                        : "等待车机 WiFi…";
                waitHint = state.wifiConnected ? "车机桥已连，打开高德开始导航"
                        : "打开车机桥，在设置里填车机 IP";
            } else {
                waitTitle = "导航未接入";
                waitHint = "接入高德 / 百度导航后自动显示";
            }
            setText(pReg, 64f, WHITE, Paint.Align.RIGHT);
            c.drawText(waitTitle, 2352f, 436f, pReg);
            setText(pReg, 34f, 0xFF7C92A4, Paint.Align.RIGHT);
            c.drawText(waitHint, 2352f, 599f, pReg);
            setText(pReg, 30f, 0xFF586C80, Paint.Align.RIGHT);
            c.drawText("长按屏幕打开设置", 2352f, 681f, pReg);
        } else {
            drawDistance(c);
            drawInstruction(c);
            if (state.next != null && !state.next.isEmpty()) {
                setText(pReg, 46f, 0xFFFFFFFF, Paint.Align.RIGHT);
                c.drawText(state.next, 2352f, 681f, pReg);
            }
        }

    }

    private void drawIncident(Canvas c) {
        rect.set(1102f, 140f, 2352f, 234f);
        pFill.setColor(0x14FFBA28);
        c.drawRoundRect(rect, 14f, 14f, pFill);
        pStroke.setColor(0x70FFBA28);
        pStroke.setStrokeWidth(2f);
        c.drawRoundRect(rect, 14f, 14f, pStroke);

        path.reset();
        path.moveTo(1158f, 166f);
        path.lineTo(1181f, 205f);
        path.lineTo(1135f, 205f);
        path.close();
        pStroke.setColor(0xEBFFBA28);
        pStroke.setStrokeWidth(4f);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path, pStroke);
        c.drawLine(1158f, 179f, 1158f, 192f, pStroke);
        pFill.setColor(0xEBFFBA28);
        c.drawCircle(1158f, 198f, 2.4f, pFill);

        setText(pReg, 34f, 0xFFFFC658, Paint.Align.LEFT);
        c.drawText(state.incident, 1208f, 199f, pReg);
        setText(pReg, 27f, 0xFFB89048, Paint.Align.RIGHT);
        c.drawText("建议减速", 2314f, 198f, pReg);
    }

    private void drawArrow(Canvas c) {
        int stroke = state.navLinked ? CYAN : 0x553AE2FF;
        c.save();
        c.scale(1.55f, 1.55f, 1360f, 470f);
        if (state.navLinked) {
            pFill.setShader(new RadialGradient(1360f, 470f, 260f,
                    0x3A3AE2FF, 0x003AE2FF, Shader.TileMode.CLAMP));
            c.drawCircle(1360f, 470f, 260f, pFill);
            pFill.setShader(null);
        }

        String m = displayedManeuver();
        path.reset();
        if ("straight".equals(m)) {
            path.moveTo(1320f, 657f);
            path.lineTo(1320f, 420f);
        } else if ("left".equals(m)) {
            path.moveTo(1404f, 657f);
            path.lineTo(1404f, 420f);
            path.lineTo(1300f, 420f);
        } else if ("uturn".equals(m)) {
            // 掉头：上去、向左、再向下，箭头朝下
            path.moveTo(1400f, 657f);
            path.lineTo(1400f, 470f);
            path.lineTo(1240f, 470f);
            path.lineTo(1240f, 555f);
        } else if ("right".equals(m)) {
            path.moveTo(1236f, 657f);
            path.lineTo(1236f, 420f);
            path.lineTo(1340f, 420f);
        } else if ("keep_left".equals(m) || "exit_left".equals(m)) {
            path.moveTo(1320f, 657f);
            path.lineTo(1320f, 480f);
            path.lineTo(1240f, 400f);
        } else { // keep_right / exit_right
            path.moveTo(1320f, 657f);
            path.lineTo(1320f, 480f);
            path.lineTo(1400f, 400f);
        }
        pStroke.setColor(stroke);
        pStroke.setStrokeWidth(40f);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path, pStroke);

        if ("straight".equals(m)) {
            path.reset();
            path.moveTo(1320f, 300f);
            path.lineTo(1235f, 420f);
            path.lineTo(1405f, 420f);
            path.close();
            pFill.setColor(stroke);
            c.drawPath(path, pFill);
        } else if ("left".equals(m)) {
            path.reset();
            path.moveTo(1188f, 420f);
            path.lineTo(1300f, 350f);
            path.lineTo(1300f, 490f);
            path.close();
            pFill.setColor(stroke);
            c.drawPath(path, pFill);
        } else if ("uturn".equals(m)) {
            path.reset();
            path.moveTo(1240f, 650f);
            path.lineTo(1180f, 540f);
            path.lineTo(1300f, 540f);
            path.close();
            pFill.setColor(stroke);
            c.drawPath(path, pFill);
        } else if ("right".equals(m)) {
            path.reset();
            path.moveTo(1452f, 420f);
            path.lineTo(1340f, 350f);
            path.lineTo(1340f, 490f);
            path.close();
            pFill.setColor(stroke);
            c.drawPath(path, pFill);
        } else if ("keep_left".equals(m) || "exit_left".equals(m)) {
            arrowHead(c, 1200f, 360f, -0.707f, -0.707f, stroke);
        } else {
            arrowHead(c, 1440f, 360f, 0.707f, -0.707f, stroke);
        }
        c.restore();
    }

    /**
     * 远距离只显示直行：车机/Link 在几公里外就发下一个转弯图标，
     * 直接画出来会让驾驶员误以为马上要转。距离 > 1.5 km 时统一显示直行。
     */
    private String displayedManeuver() {
        String m = state.maneuver == null ? "straight" : state.maneuver;
        if ("straight".equals(m)) {
            turnHintActive = false;
            return m;
        }
        if (state.distanceM <= TURN_HINT_DISTANCE_M) {
            turnHintActive = true;
        } else if (state.distanceM > TURN_HINT_DISTANCE_M + 100f) {
            // 100 米回差，避免距离在 1.5 km 附近抖动时箭头来回切
            turnHintActive = false;
        }
        return turnHintActive ? m : "straight";
    }

    private void arrowHead(Canvas c, float tipX, float tipY, float dx, float dy, int color) {
        float len = 92f;
        float half = 56f;
        float bx = tipX - dx * len;
        float by = tipY - dy * len;
        float px = -dy * half;
        float py = dx * half;
        path.reset();
        path.moveTo(tipX, tipY);
        path.lineTo(bx + px, by + py);
        path.lineTo(bx - px, by - py);
        path.close();
        pFill.setColor(color);
        c.drawPath(path, pFill);
    }

    private void drawDistance(Canvas c) {
        String num;
        String unit;
        if (state.distanceM >= 1000f) {
            num = String.format(Locale.US, "%.1f", state.distanceM / 1000f);
            unit = "km";
        } else {
            num = String.valueOf(Math.round(state.distanceM));
            unit = "m";
        }

        setText(pReg, 42f, 0xFFFFFFFF, Paint.Align.LEFT);
        float wf = pReg.measureText("前方");
        setText(pDigit, num.length() >= 4 ? 180f : 220f, WHITE, Paint.Align.LEFT);
        float wn = pDigit.measureText(num);
        setText(pReg, 84f, 0xFFFFFFFF, Paint.Align.LEFT);
        float wu = pReg.measureText(unit);
        float total = wf + 22f + wn + 18f + wu;
        float x = 2352f - total;

        setText(pReg, 42f, 0xFFFFFFFF, Paint.Align.LEFT);
        c.drawText("前方", x, 430f, pReg);

        setText(pDigit, num.length() >= 4 ? 180f : 220f, WHITE, Paint.Align.LEFT);
        pDigit.setShadowLayer(30f, 0f, 0f, 0x2E78E6FF);
        c.drawText(num, x + wf + 22f, 436f, pDigit);
        pDigit.clearShadowLayer();

        setText(pReg, 84f, 0xFFFFFFFF, Paint.Align.LEFT);
        c.drawText(unit, x + wf + 22f + wn + 18f, 432f, pReg);
    }

    private void drawInstruction(Canvas c) {
        String m = displayedManeuver();
        String label;
        if ("left".equals(m)) {
            label = "左转";
        } else if ("right".equals(m)) {
            label = "右转";
        } else if ("keep_left".equals(m)) {
            label = "靠左";
        } else if ("keep_right".equals(m)) {
            label = "靠右";
        } else if ("exit_left".equals(m) || "exit_right".equals(m)) {
            label = "出口";
        } else if ("ramp_in".equals(m)) {
            label = "进入匝道";
        } else if ("uturn".equals(m)) {
            label = "掉头";
        } else {
            label = "直行";
        }
        String road = state.road == null ? "" : state.road;

        setText(pDigit, 98f, WHITE, Paint.Align.LEFT);
        float labelW = pDigit.measureText(label);
        float gap = 24f;
        float right = 2352f;
        float leftLimit = 1620f;
        float roadMax = right - leftLimit - labelW - gap;
        float roadW = pDigit.measureText(road);

        if (road.isEmpty() || roadW <= roadMax) {
            float x = right - (labelW + gap + roadW);
            setText(pDigit, 98f, WHITE, Paint.Align.LEFT);
            c.drawText(label, x, 599f, pDigit);
            setText(pDigit, 98f, CYAN, Paint.Align.LEFT);
            c.drawText(road, x + labelW + gap, 599f, pDigit);
            return;
        }

        // 太长：换成两排，第一排“左转 + 部分路名”，第二排剩余路名
        setText(pDigit, 84f, WHITE, Paint.Align.LEFT);
        labelW = pDigit.measureText(label);
        roadMax = right - leftLimit - labelW - gap;
        if (roadMax < 120f) {
            roadMax = 120f;
        }
        int n = pDigit.breakText(road, true, roadMax, null);
        String line1 = road.substring(0, Math.max(0, n));
        String line2 = road.substring(Math.max(0, n));
        line2 = ellipsize(pDigit, line2, roadMax);

        float w1 = pDigit.measureText(line1);
        float x1 = right - (labelW + gap + w1);
        if (x1 < leftLimit) {
            x1 = leftLimit;
        }
        setText(pDigit, 84f, WHITE, Paint.Align.LEFT);
        c.drawText(label, x1, 566f, pDigit);
        setText(pDigit, 84f, CYAN, Paint.Align.LEFT);
        c.drawText(line1, x1 + labelW + gap, 566f, pDigit);
        if (!line2.isEmpty()) {
            setText(pDigit, 84f, CYAN, Paint.Align.RIGHT);
            c.drawText(line2, right, 676f, pDigit);
        }
    }

    private String ellipsize(Paint paint, String text, float maxWidth) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (paint.measureText(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        float ellipsisWidth = paint.measureText(ellipsis);
        int n = paint.breakText(text, true, Math.max(0f, maxWidth - ellipsisWidth), null);
        return text.substring(0, Math.max(0, n)) + ellipsis;
    }

    private boolean hasLanes() {
        // 高德车道条本身没有超时：只在 drive_way_enabled=false / 车道清空时退出。
        // 堵车时即使长时间停在路口，也保持车道引导。
        // 只有 1 条车道时继续用原来的单箭头导航布局，不切车道条。
        return state.navLinked
                && state.lanes.size() >= 2
                && state.lastLaneMs != 0L;
    }

    private void updateLaneSnapshot(boolean target) {
        if (!target) {
            return;
        }
        if (laneSnapshot.isEmpty() || laneSnapshot.size() != state.lanes.size()
                || laneSnapshotMs != state.lastLaneMs) {
            laneSnapshot = new ArrayList<>(state.lanes);
            laneSnapshotMs = state.lastLaneMs;
        }
    }

    private void updateLaneMix(boolean target) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (laneMixMs == 0L) {
            laneMixMs = now;
        }
        float dt = Math.min(50L, now - laneMixMs) / 260f;
        laneMixMs = now;
        float wanted = target ? 1f : 0f;
        if (laneMix < wanted) {
            laneMix = Math.min(wanted, laneMix + dt);
        } else if (laneMix > wanted) {
            laneMix = Math.max(wanted, laneMix - dt);
        }
        if (laneMix != wanted) {
            postInvalidateOnAnimation();
        } else if (!target && laneMix <= 0.001f) {
            laneSnapshot.clear();
        }
    }

    private void drawLaneGuidance(Canvas c, List<HudState.Lane> lanes) {
        if (lanes == null || lanes.isEmpty()) {
            return;
        }
        int n = lanes.size();
        float x0 = 1102f;
        float x1 = 2352f;
        float spacing = (x1 - x0) / n;
        float arrowLength = n <= 3 ? 560f : (n <= 5 ? 540f : (n == 6 ? 480f : 420f));
        float arrowWidth = Math.max(42f, Math.min(96f, spacing * 0.38f));
        float center = (x0 + x1) / 2f;
        boolean anyAdvised = false;
        for (HudState.Lane lane : lanes) {
            if (lane.advised) {
                anyAdvised = true;
                break;
            }
        }
        for (int i = 0; i < n; i++) {
            HudState.Lane lane = lanes.get(i);
            float cx = center + (i - (n - 1) / 2f) * spacing;
            int laneColor;
            if (!lane.enabled) {
                laneColor = 0x803AE2FF;
            } else if (anyAdvised && !lane.advised) {
                laneColor = 0xCC3AE2FF;
            } else {
                laneColor = 0xFF3AE2FF;
            }
            android.graphics.Bitmap amapIcon = laneBitmap(lane.icon);
            if (amapIcon != null) {
                drawLaneBitmap(c, amapIcon, cx, 452f, spacing, arrowLength, laneColor);
                continue;
            }
            if (isSpecialLane(lane.icon)) {
                drawSpecialLane(c, cx, 452f, arrowLength, arrowWidth, lane.icon);
                continue;
            }
            int[] directions = laneDirections(lane.icon);
            boolean[] active = laneActive(lane.icon, directions.length);
            int count = directions.length;
            float laneWidth = arrowWidth * 0.95f;
            if (count == 1) {
                boolean enabled = lane.enabled && active[0];
                int color;
                if (!enabled) {
                    color = 0x303AE2FF;
                } else if (anyAdvised && !lane.advised) {
                    color = 0x993AE2FF;
                } else {
                    color = 0xFF3AE2FF;
                }
                boolean glow = enabled && lane.advised;
                if (glow) {
                    pStroke.setShadowLayer(24f, 0f, 0f, 0xAA3AE2FF);
                    pFill.setShadowLayer(24f, 0f, 0f, 0xAA3AE2FF);
                } else {
                    pStroke.clearShadowLayer();
                    pFill.clearShadowLayer();
                }
                drawLaneArrow(c, cx, 452f, directions[0], color, laneWidth, arrowLength);
            } else {
                int color;
                if (!lane.enabled) {
                    color = 0x303AE2FF;
                } else if (anyAdvised && !lane.advised) {
                    color = 0x993AE2FF;
                } else {
                    color = 0xFF3AE2FF;
                }
                boolean glow = lane.enabled && lane.advised;
                if (glow) {
                    pStroke.setShadowLayer(24f, 0f, 0f, 0xAA3AE2FF);
                    pFill.setShadowLayer(24f, 0f, 0f, 0xAA3AE2FF);
                } else {
                    pStroke.clearShadowLayer();
                    pFill.clearShadowLayer();
                }
                drawCombinedLaneArrow(c, cx, 452f, directions, active,
                        color, laneWidth, arrowLength);
            }
        }
        pStroke.clearShadowLayer();
        pFill.clearShadowLayer();
        if (lightsVisible()) {
            // 有红绿灯：保持原布局
            drawCurrentRoadLine(c, 2352f, 820f, 1220f, 46f);
            drawCompactInstruction(c);
            drawTrafficBarAt(c, 1650f, 2352f, 900f, 940f, 884f);
        } else {
            // 没有红绿灯：整块向左、向下移动，放大，底部与“用时”对齐
            drawCurrentRoadLine(c, 2352f, 900f, 1220f, 54f);
            drawCompactInstruction(c, 1102f, 840f, 60f, 1200f);
            drawTrafficBarAt(c, 1102f, 2352f, 960f, 1010f, 940f);
        }
        drawLights(c);
    }

    private int maneuverLaneKind() {
        String m = displayedManeuver();
        if ("left".equals(m) || "keep_left".equals(m) || "exit_left".equals(m)) {
            return 1;
        }
        if ("right".equals(m) || "keep_right".equals(m) || "exit_right".equals(m)) {
            return 2;
        }
        if ("uturn".equals(m)) {
            return 3;
        }
        return 0;
    }

    private boolean laneMatches(int kind, int target) {
        if (target == 0) {
            return kind == 0 || kind == 5 || kind == 6;
        }
        if (target == 1) {
            return kind == 1 || kind == 5;
        }
        if (target == 2) {
            return kind == 2 || kind == 6;
        }
        if (target == 3) {
            return kind == 3 || kind == 4;
        }
        return false;
    }

    private int[] laneDirections(int icon) {
        switch (icon) {
            case 1: case 16: return new int[]{1};
            case 2: case 17: return new int[]{0, 1};
            case 3: case 18: return new int[]{2};
            case 4: case 19: return new int[]{0, 2};
            case 5: case 20: return new int[]{3};
            case 6: case 21: return new int[]{1, 2};
            case 7: case 22: return new int[]{1, 0, 2};
            case 8: case 23: return new int[]{4};
            case 9: case 24: return new int[]{3, 0};
            case 10: case 25: return new int[]{0, 4};
            case 11: case 26: return new int[]{3, 1};
            case 12: case 27: return new int[]{2, 4};
            case 30: case 31: return new int[]{0, 1};
            case 32: case 33: return new int[]{0, 2};
            case 34: case 35: return new int[]{1, 2};
            case 36: case 37: case 38: return new int[]{1, 0, 2};
            case 39: case 40: return new int[]{3, 0};
            case 41: case 42: return new int[]{0, 4};
            case 43: case 44: case 48: return new int[]{1, 3};
            case 45: case 46: return new int[]{2, 4};
            case 47: return new int[]{1, 4};
            case 56: return new int[]{0, 1, 3};
            default: return new int[]{0};
        }
    }

    private boolean[] laneActive(int icon, int count) {
        boolean[] all = new boolean[count];
        java.util.Arrays.fill(all, true);
        switch (icon) {
            case 30: return new boolean[]{true, false};
            case 31: return new boolean[]{false, true};
            case 32: return new boolean[]{true, false};
            case 33: return new boolean[]{false, true};
            case 34: return new boolean[]{true, false};
            case 35: return new boolean[]{false, true};
            case 36: return new boolean[]{false, true, false};
            case 37: return new boolean[]{true, false, false};
            case 38: return new boolean[]{false, false, true};
            case 39: return new boolean[]{false, true};
            case 40: return new boolean[]{true, false};
            case 41: return new boolean[]{true, false};
            case 42: return new boolean[]{false, true};
            case 43: return new boolean[]{true, false};
            case 44: return new boolean[]{false, true};
            case 45: return new boolean[]{true, false};
            case 46: return new boolean[]{false, true};
            case 47: return new boolean[]{false, false, true};
            case 48: return new boolean[]{false, true};
            default: return all;
        }
    }

    private int laneKind(int icon) {
        switch (icon) {
            case 0: case 15: case 30: case 32: case 36: case 39: case 41: case 71:
                return 0;
            case 1: case 16: case 31: case 34: case 37: case 43:
                return 1;
            case 3: case 18: case 33: case 35: case 38: case 45:
                return 2;
            case 2: case 17: case 21: case 22: case 24:
                return 5;
            case 4: case 19: case 25: case 26: case 27: case 28: case 29:
                return 6;
            case 5: case 8: case 10: case 20: case 40: case 44: case 46: case 48:
                return 3;
            case 6: case 9: case 11: case 12: case 13: case 14: case 23: case 42: case 56:
                return 4;
            default:
                return 0;
        }
    }

    private void drawLaneArrow(Canvas c, float cx, float cy, int kind, int color,
                               float width, float length) {
        float half = length / 2f;
        float headLen = length * 0.44f;
        float headHalf = headLen * TAN_25;
        float stroke = Math.max(20f, width * 0.60f);
        pStroke.setColor(color);
        pStroke.setStrokeWidth(stroke);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(color);

        if (kind == 1 || kind == 2) {
            float side = kind == 1 ? -1f : 1f;
            float shaftX = cx - side * width * 0.55f;
            float topY = cy - length * 0.24f;
            float armX = cx + side * width * 1.15f;
            headLen = width * 2.20f;
            headHalf = headLen * TAN_25;
            path.reset();
            path.moveTo(shaftX, cy + half);
            path.lineTo(shaftX, topY);
            path.lineTo(armX, topY);
            c.drawPath(path, pStroke);
            path.reset();
            path.moveTo(armX + side * headLen, topY);
            path.lineTo(armX, topY - headHalf);
            path.lineTo(armX, topY + headHalf);
            path.close();
            c.drawPath(path, pFill);
        } else if (kind == 3 || kind == 4) {
            float side = kind == 3 ? -1f : 1f;
            float rightX = cx - side * width * 0.85f;
            float leftX = cx + side * width * 0.85f;
            float topY = cy - half * 0.82f;
            float bottomY = cy + half * 0.72f;
            path.reset();
            path.moveTo(rightX, bottomY);
            path.lineTo(rightX, cy - half * 0.34f);
            path.quadTo(rightX, topY, cx, topY);
            path.quadTo(leftX, topY, leftX, cy - half * 0.34f);
            path.lineTo(leftX, cy + half * 0.12f);
            c.drawPath(path, pStroke);
            path.reset();
            path.moveTo(leftX, cy + half * 0.12f + headLen);
            path.lineTo(leftX - headHalf, cy + half * 0.12f);
            path.lineTo(leftX + headHalf, cy + half * 0.12f);
            path.close();
            c.drawPath(path, pFill);
        } else {
            c.drawLine(cx, cy + half, cx, cy - half + headLen, pStroke);
            path.reset();
            path.moveTo(cx, cy - half);
            path.lineTo(cx - headHalf, cy - half + headLen);
            path.lineTo(cx + headHalf, cy - half + headLen);
            path.close();
            c.drawPath(path, pFill);
        }
    }

    private android.graphics.Bitmap laneBitmap(int icon) {
        android.graphics.Bitmap cached = laneBitmaps.get(icon);
        if (cached != null) {
            return cached;
        }
        try {
            int id = getResources().getIdentifier("lane_vec_" + icon,
                    "drawable", getContext().getPackageName());
            if (id == 0) {
                laneBitmaps.put(icon, null);
                return null;
            }
            android.graphics.Bitmap bmp =
                    android.graphics.BitmapFactory.decodeResource(getResources(), id);
            laneBitmaps.put(icon, bmp);
            return bmp;
        } catch (Throwable t) {
            laneBitmaps.put(icon, null);
            return null;
        }
    }

    private void drawLaneBitmap(Canvas c, android.graphics.Bitmap bmp, float cx, float cy,
                                float spacing, float maxHeight, int color) {
        if (bmp == null || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) {
            return;
        }
        float maxWidth = spacing * 0.92f;
        float scale = Math.min(maxWidth / bmp.getWidth(), maxHeight / bmp.getHeight());
        float w = bmp.getWidth() * scale;
        float h = bmp.getHeight() * scale;
        rect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        int alpha = (color >>> 24) & 0xFF;
        int rgb = color | 0xFF000000;
        lanePaint.setColorFilter(new android.graphics.PorterDuffColorFilter(
                rgb, android.graphics.PorterDuff.Mode.SRC_IN));
        lanePaint.setAlpha(alpha);
        c.drawBitmap(bmp, null, rect, lanePaint);
        lanePaint.setColorFilter(null);
        lanePaint.setAlpha(255);
    }

    private boolean isSpecialLane(int icon) {
        return icon == 62 || icon == 71 || icon == 85 || icon == 88 || icon == 89;
    }

    private String specialLaneLabel(int icon) {
        if (icon == 62) return "可变";
        if (icon == 71) return "ETC";
        if (icon == 85) return "潮汐";
        if (icon == 88) return "专用";
        return "未划线";
    }

    private void drawSpecialLane(Canvas c, float cx, float cy, float length, float width,
                                 int icon) {
        float half = length / 2f;
        pStroke.setColor(0x663AE2FF);
        pStroke.setStrokeWidth(6f);
        pStroke.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{28f, 18f}, 0f));
        float side = width * 0.58f;
        c.drawLine(cx - side, cy - half, cx - side, cy + half, pStroke);
        c.drawLine(cx + side, cy - half, cx + side, cy + half, pStroke);
        pStroke.setPathEffect(null);

        String label = specialLaneLabel(icon);
        float size = Math.min(38f, width * 0.55f);
        setText(pReg, size, 0xCC3AE2FF, Paint.Align.CENTER);
        float step = size * 1.16f;
        float startY = cy - (label.length() - 1) * step / 2f + size * 0.35f;
        for (int i = 0; i < label.length(); i++) {
            c.drawText(String.valueOf(label.charAt(i)), cx, startY + i * step, pReg);
        }
    }

    private void drawCombinedLaneArrow(Canvas c, float cx, float cy, int[] dirs,
                                        boolean[] active, int color, float width,
                                        float length) {
        boolean hasStraight = false;
        boolean hasLeft = false;
        boolean hasRight = false;
        boolean hasUturnLeft = false;
        boolean hasUturnRight = false;
        for (int dir : dirs) {
            if (dir == 0) hasStraight = true;
            if (dir == 1) hasLeft = true;
            if (dir == 2) hasRight = true;
            if (dir == 3) hasUturnLeft = true;
            if (dir == 4) hasUturnRight = true;
        }
        int dim = 0x303AE2FF;
        float half = length / 2f;
        float stroke = Math.max(20f, width * 0.60f);
        float headLen = width * 2.20f;
        float headHalf = headLen * TAN_25;
        float branchY = cy - length * 0.10f;
        float arm = width * 1.15f;
        pStroke.setStrokeWidth(stroke);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(color);

        int straightColor = color;
        if (hasStraight) {
            for (int i = 0; i < dirs.length; i++) {
                if (dirs[i] == 0 && !active[i]) {
                    straightColor = dim;
                }
            }
            pStroke.setColor(straightColor);
            c.drawLine(cx, cy + half, cx, cy - half + headLen, pStroke);
            pFill.setColor(straightColor);
            path.reset();
            path.moveTo(cx, cy - half);
            path.lineTo(cx - headHalf, cy - half + headLen);
            path.lineTo(cx + headHalf, cy - half + headLen);
            path.close();
            c.drawPath(path, pFill);
        } else {
            pStroke.setColor(color);
            c.drawLine(cx, cy + half, cx, branchY, pStroke);
        }

        if (hasLeft) {
            int branchColor = color;
            for (int i = 0; i < dirs.length; i++) {
                if (dirs[i] == 1 && !active[i]) branchColor = dim;
            }
            pStroke.setColor(branchColor);
            c.drawLine(cx, branchY, cx - arm, branchY, pStroke);
            pFill.setColor(branchColor);
            path.reset();
            path.moveTo(cx - arm - headLen, branchY);
            path.lineTo(cx - arm, branchY - headHalf);
            path.lineTo(cx - arm, branchY + headHalf);
            path.close();
            c.drawPath(path, pFill);
        }
        if (hasRight) {
            int branchColor = color;
            for (int i = 0; i < dirs.length; i++) {
                if (dirs[i] == 2 && !active[i]) branchColor = dim;
            }
            pStroke.setColor(branchColor);
            c.drawLine(cx, branchY, cx + arm, branchY, pStroke);
            pFill.setColor(branchColor);
            path.reset();
            path.moveTo(cx + arm + headLen, branchY);
            path.lineTo(cx + arm, branchY - headHalf);
            path.lineTo(cx + arm, branchY + headHalf);
            path.close();
            c.drawPath(path, pFill);
        }
        if (hasUturnLeft || hasUturnRight) {
            float side = hasUturnLeft ? -1f : 1f;
            float uY = branchY + (hasLeft || hasRight ? length * 0.30f : 0f);
            int branchColor = color;
            for (int i = 0; i < dirs.length; i++) {
                if ((dirs[i] == 3 || dirs[i] == 4) && !active[i]) branchColor = dim;
            }
            pStroke.setColor(branchColor);
            float hookX = cx + side * arm;
            path.reset();
            path.moveTo(cx, branchY);
            path.lineTo(hookX, branchY);
            path.lineTo(hookX, branchY + length * 0.20f);
            c.drawPath(path, pStroke);
            pFill.setColor(branchColor);
            path.reset();
            path.moveTo(hookX, branchY + length * 0.20f + headLen);
            path.lineTo(hookX - headHalf, branchY + length * 0.20f);
            path.lineTo(hookX + headHalf, branchY + length * 0.20f);
            path.close();
            c.drawPath(path, pFill);
        }
    }

    private void drawCompactInstruction(Canvas c) {
        drawCompactInstruction(c, 1650f, 770f, 44f, 680f);
    }

    private void drawCompactInstruction(Canvas c, float x, float y, float size, float maxWidth) {
        String dist;
        String unit;
        if (state.distanceM >= 1000f) {
            dist = String.format(Locale.US, "%.1f", state.distanceM / 1000f);
            unit = "km";
        } else {
            dist = String.valueOf(Math.round(state.distanceM));
            unit = "m";
        }
        String label = maneuverLabel();
        // 道路名由 drawCurrentRoadLine 单独一行显示，这里只保留距离和动作
        String road = "";
        String next = "";

        setText(pDigit, size, WHITE, Paint.Align.LEFT);
        float total = pDigit.measureText("前方 " + dist + " " + unit + "  "
                + label + " " + road + "  " + next);
        while (total > maxWidth && size > 30f) {
            size -= 2f;
            setText(pDigit, size, WHITE, Paint.Align.LEFT);
            total = pDigit.measureText("前方 " + dist + " " + unit + "  "
                    + label + " " + road + "  " + next);
        }

        c.drawText("前方 ", x, y, pDigit);
        x += pDigit.measureText("前方 ");
        c.drawText(dist + " " + unit + "  ", x, y, pDigit);
        x += pDigit.measureText(dist + " " + unit + "  ");
        c.drawText(label + " ", x, y, pDigit);
        x += pDigit.measureText(label + " ");
        setText(pDigit, size, CYAN, Paint.Align.LEFT);
        c.drawText(road, x, y, pDigit);
        x += pDigit.measureText(road);
        if (!next.isEmpty()) {
            setText(pDigit, size, 0xFFFFFFFF, Paint.Align.LEFT);
            c.drawText("  " + next, x, y, pDigit);
        }
    }

    private String maneuverLabel() {
        String m = displayedManeuver();
        if ("left".equals(m)) return "左转";
        if ("right".equals(m)) return "右转";
        if ("exit_left".equals(m)) return "出口";
        if ("exit_right".equals(m)) return "出口";
        if ("keep_left".equals(m)) return "靠左";
        if ("keep_right".equals(m)) return "靠右";
        if ("uturn".equals(m)) return "掉头";
        if ("ramp_in".equals(m)) return "进入匝道";
        return "直行";
    }

    private void drawTrafficBarAt(Canvas c, float x0, float x1, float y0, float y1,
                                  float labelY) {
        float[] traffic = state.trafficKm;
        if (traffic == null || traffic.length < 3) {
            return;
        }
        float total = traffic[0] + traffic[1] + traffic[2];
        if (total <= 0f) {
            return;
        }
        if (!state.demo) {
            if (state.lastTmcMs == 0L
                    || android.os.SystemClock.elapsedRealtime() - state.lastTmcMs > 15000L) {
                return;
            }
        }
        setText(pReg, 40f, (255 << 24) | 0xFFFFFF, Paint.Align.LEFT);
        c.drawText("前方路况", x0, labelY, pReg);
        rect.set(x0, y0, x1, y1);
        pFill.setColor(0xFF0F151D);
        c.drawRoundRect(rect, 8f, 8f, pFill);

        List<HudState.TmcSegment> segments = new java.util.ArrayList<>(state.tmcSegments);
        if (!segments.isEmpty()) {
            float totalKm = 0f;
            for (HudState.TmcSegment segment : segments) {
                totalKm += segment.km;
            }
            if (totalKm <= 0f) {
                return;
            }
            float x = x0;
            for (int i = 0; i < segments.size(); i++) {
                HudState.TmcSegment segment = segments.get(i);
                float right = (i == segments.size() - 1)
                        ? x1 : x + (x1 - x0) * segment.km / totalKm;
                pFill.setColor(segment.status == 1 ? GREEN
                        : (segment.status == 2 ? AMBER : RED));
                rect.set(x, y0, right, y1);
                c.drawRoundRect(rect, 4f, 4f, pFill);
                x = right;
            }
            return;
        }

        int[] colors = new int[]{GREEN, AMBER, RED};
        float gap = 4f;
        float usable = (x1 - x0) - gap * 2f;
        float x = x0;
        for (int i = 0; i < 3; i++) {
            float width = usable * traffic[i] / total;
            if (width > 1f) {
                pFill.setColor(colors[i]);
                rect.set(x, y0, x + width, y1);
                c.drawRoundRect(rect, 6f, 6f, pFill);
                x += width + gap;
            }
        }
    }

    private void drawTraffic(Canvas c) {
        drawTrafficBar(c);
        drawLights(c);
        drawInfoRows(c);
    }

    private void drawTrafficBar(Canvas c) {
        float[] traffic = state.trafficKm;
        if (traffic == null || traffic.length < 3) {
            return;
        }
        float total = traffic[0] + traffic[1] + traffic[2];
        if (total <= 0f) {
            return;
        }
        if (!state.demo) {
            if (state.lastTmcMs == 0L
                    || android.os.SystemClock.elapsedRealtime() - state.lastTmcMs > 15000L) {
                return;
            }
        }

        setText(pReg, 20f, (255 << 24) | 0xFFFFFF, Paint.Align.LEFT);
        c.drawText("前方路况", 1700f, 744f, pReg);

        float x0 = 1700f;
        float x1 = 2352f;
        float y0 = 758f;
        float y1 = 798f;
        rect.set(x0, y0, x1, y1);
        pFill.setColor(0xFF0F151D);
        c.drawRoundRect(rect, 8f, 8f, pFill);

        List<HudState.TmcSegment> segments = new java.util.ArrayList<>(state.tmcSegments);
        if (segments != null && !segments.isEmpty()) {
            float totalKm = 0f;
            for (HudState.TmcSegment segment : segments) {
                totalKm += segment.km;
            }
            if (totalKm <= 0f) {
                return;
            }
            float x = x0;
            for (int i = 0; i < segments.size(); i++) {
                HudState.TmcSegment segment = segments.get(i);
                float right = (i == segments.size() - 1)
                        ? x1 : x + (x1 - x0) * segment.km / totalKm;
                pFill.setColor(segment.status == 1 ? GREEN
                        : (segment.status == 2 ? AMBER : RED));
                rect.set(x, y0, right, y1);
                c.drawRoundRect(rect, 4f, 4f, pFill);
                x = right;
            }
            return;
        }

        int[] colors = new int[]{GREEN, AMBER, RED};
        float gap = 4f;
        float usable = (x1 - x0) - gap * 2f;
        float x = x0;
        for (int i = 0; i < 3; i++) {
            float width = usable * traffic[i] / total;
            if (width > 1f) {
                pFill.setColor(colors[i]);
                rect.set(x, y0, x + width, y1);
                c.drawRoundRect(rect, 6f, 6f, pFill);
                x += width + gap;
            }
        }
    }

    private void drawLights(Canvas c) {
        java.util.List<HudState.LightPhase> lights = new java.util.ArrayList<>(state.lights);
        if (lights.isEmpty()
                || android.os.SystemClock.elapsedRealtime() - state.lastLightMs > 30000L) {
            return;
        }
        int n = Math.min(5, lights.size());
        float w = n <= 3 ? 164f : (n == 4 ? 150f : 132f);
        float h = 190f;
        float gap = n <= 3 ? 10f : 8f;
        float y = 845f;
        float total = n * w + (n - 1) * gap;
        float x0 = 1299f - total / 2f;

        for (int i = 0; i < n; i++) {
            HudState.LightPhase light = lights.get(i);
            long lightAge = android.os.SystemClock.elapsedRealtime() - state.lastLightMs;
            int shownSeconds = Math.max(0, light.seconds + state.lightOffsetSec);
            if (shownSeconds > 0) {
                shownSeconds = Math.max(0, shownSeconds - (int) (lightAge / 1000L));
            }
            // 倒计时归零后本地显示黄灯“注意”，等高德下一帧，不直接消失
            int displayState = light.state;
            if (light.state == 2 && shownSeconds <= 0) {
                // 红灯结束后直接转绿，不显示黄灯
                displayState = 3;
            } else if (light.state == 3 && shownSeconds <= 0) {
                displayState = 4;
            }
            float x = x0 + i * (w + gap);
            int left;
            int right;
            switch (displayState) {
                case 2:
                    left = 0xFF6B1214;
                    right = 0xFFFF5A4E;
                    break;
                case 3:
                    left = 0xFF06452A;
                    right = 0xFF00D67A;
                    break;
                case 4:
                    left = 0xFF5C3A06;
                    right = 0xFFFFBA28;
                    break;
                default:
                    left = 0xFF1A222C;
                    right = 0xFF3A4654;
                    break;
            }
            // 绿灯最后 5 秒闪、黄灯一直闪、红灯最后 5 秒闪
            boolean shouldBlink = displayState == 4
                    || (shownSeconds > 0 && shownSeconds <= 5);
            long period = 300L;
            boolean dim = shouldBlink
                    && ((android.os.SystemClock.elapsedRealtime() / period) & 1L) == 1L;
            if (dim) {
                left = scaleColor(left, 0.62f);
                right = scaleColor(right, 0.62f);
            }
            pFill.setShader(new LinearGradient(x, y, x + w, y, left, right,
                    Shader.TileMode.CLAMP));
            rect.set(x, y, x + w, y + h);
            c.drawRoundRect(rect, 22f, 22f, pFill);
            pFill.setShader(null);
            pStroke.setColor(0x40FFFFFF);
            pStroke.setStrokeWidth(2f);
            c.drawRoundRect(rect, 22f, 22f, pStroke);

            float cx = x + w / 2f;
            drawCardArrow(c, cx, y + 56f, light.kind);
            boolean caution = displayState == 4;
            String text = caution && shownSeconds <= 0
                    ? "注意" : String.valueOf(shownSeconds);
            float textSize = text.length() > 2 ? (caution ? 52f : 62f) : 76f;
            setText(pDigit, textSize, caution ? 0xFFFFD36A : WHITE, Paint.Align.CENTER);
            c.drawText(text, cx, y + 150f, pDigit);
            if (caution && shownSeconds > 0) {
                setText(pReg, 20f, 0xCCFFD36A, Paint.Align.CENTER);
                c.drawText("注意", cx, y + 178f, pReg);
            }
        }
    }

    private static int scaleColor(int color, float factor) {
        int r = Math.min(255, Math.round(((color >> 16) & 0xFF) * factor));
        int g = Math.min(255, Math.round(((color >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round((color & 0xFF) * factor));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void drawCardArrow(Canvas c, float cx, float cy, int kind) {
        pStroke.setColor(0xFFFFFFFF);
        pStroke.setStrokeWidth(11f);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(0xFFFFFFFF);
        if (kind == 0) {
            path.reset();
            path.moveTo(cx + 18f, cy + 24f);
            path.lineTo(cx + 18f, cy - 6f);
            path.lineTo(cx - 18f, cy - 6f);
            c.drawPath(path, pStroke);
            path.reset();
            path.moveTo(cx - 44f, cy - 6f);
            path.lineTo(cx - 18f, cy - 24f);
            path.lineTo(cx - 18f, cy + 12f);
            path.close();
            c.drawPath(path, pFill);
        } else if (kind == 2) {
            path.reset();
            path.moveTo(cx - 18f, cy + 24f);
            path.lineTo(cx - 18f, cy - 6f);
            path.lineTo(cx + 18f, cy - 6f);
            c.drawPath(path, pStroke);
            path.reset();
            path.moveTo(cx + 44f, cy - 6f);
            path.lineTo(cx + 18f, cy - 24f);
            path.lineTo(cx + 18f, cy + 12f);
            path.close();
            c.drawPath(path, pFill);
        } else if (kind == 3) {
            path.reset();
            path.moveTo(cx + 16f, cy + 24f);
            path.lineTo(cx + 16f, cy - 6f);
            path.quadTo(cx + 16f, cy - 32f, cx - 8f, cy - 32f);
            path.quadTo(cx - 30f, cy - 32f, cx - 30f, cy - 6f);
            path.lineTo(cx - 30f, cy + 4f);
            c.drawPath(path, pStroke);
            path.reset();
            path.moveTo(cx - 30f, cy + 4f);
            path.lineTo(cx - 46f, cy - 14f);
            path.lineTo(cx - 14f, cy - 14f);
            path.close();
            c.drawPath(path, pFill);
        } else {
            c.drawLine(cx, cy + 24f, cx, cy - 18f, pStroke);
            path.reset();
            path.moveTo(cx, cy - 48f);
            path.lineTo(cx - 18f, cy - 18f);
            path.lineTo(cx + 18f, cy - 18f);
            path.close();
            c.drawPath(path, pFill);
        }
    }

    private void drawInfoRows(Canvas c) {
        if (!state.navLinked) {
            return;
        }
        drawInfoRow(c, 1700f, 940f, "剩余里程",
                String.format(Locale.US, "%.1f km", state.remainKm));
        drawInfoRow(c, 1700f, 1016f, "预计用时", state.etaMin + " 分钟");
    }

    private void drawInfoRow(Canvas c, float x, float y, String label, String value) {
        setText(pReg, 64f, WHITE, Paint.Align.LEFT);
        float lw = pReg.measureText(label);
        c.drawText(label, x, y, pReg);
        setText(pDigit, 64f, WHITE, Paint.Align.LEFT);
        c.drawText(value, x + lw + 24f, y, pDigit);
    }

    private void drawRemaining(Canvas c, float y, float labelSize, float etaSize, float unitSize) {
        if (!state.navLinked) {
            return;
        }
        String s1 = "剩余 " + String.format(Locale.US, "%.1f", state.remainKm) + " km · ";
        setText(pReg, labelSize, 0xFF8496A8, Paint.Align.LEFT);
        float w1 = pReg.measureText(s1);
        String eta = String.valueOf(state.etaMin);
        setText(pDigit, etaSize, WHITE, Paint.Align.LEFT);
        float w2 = pDigit.measureText(eta);
        setText(pReg, unitSize, 0xFF96AABC, Paint.Align.LEFT);
        float w3 = pReg.measureText("分钟") + 8f;
        float x = 2352f - (w1 + w2 + w3);

        setText(pReg, labelSize, 0xFF8496A8, Paint.Align.LEFT);
        c.drawText(s1, x, y, pReg);
        setText(pDigit, etaSize, WHITE, Paint.Align.LEFT);
        c.drawText(eta, x + w1, y, pDigit);
        setText(pReg, unitSize, 0xFF96AABC, Paint.Align.LEFT);
        c.drawText("分钟", x + w1 + w2 + 8f, y, pReg);
    }

    private void drawTrafficSegments(Canvas c) {
        float[] traffic = state.trafficKm;
        if (traffic == null || traffic.length < 3) {
            return;
        }
        float total = traffic[0] + traffic[1] + traffic[2];
        if (total <= 0f) {
            return;
        }
        int[] colors = new int[]{GREEN, AMBER, RED};
        String[] names = new String[]{"畅通", "缓行", "拥堵"};
        float x = 1102f;
        float usable = 1250f - 12f;
        float[] widths = new float[3];
        for (int i = 0; i < 3; i++) {
            widths[i] = usable * traffic[i] / total;
        }

        for (int i = 0; i < 3; i++) {
            pFill.setColor(colors[i]);
            pFill.setAlpha(0xE8);
            rect.set(x, 836f, x + widths[i], 932f);
            c.drawRoundRect(rect, 10f, 10f, pFill);
            x += widths[i] + 6f;
        }
        pFill.setAlpha(255);

        // 路面刻度纹理，裁剪在色条内
        int save = c.save();
        path.reset();
        rect.set(1102f, 836f, 2352f, 932f);
        path.addRoundRect(rect, 12f, 12f, Path.Direction.CW);
        c.clipPath(path);
        pStroke.setColor(0x0E000000);
        pStroke.setStrokeWidth(1f);
        for (float xx = 1102f + 26f; xx < 2352f; xx += 26f) {
            c.drawLine(xx, 846f, xx, 922f, pStroke);
        }
        c.restoreToCount(save);

        x = 1102f;
        for (int i = 0; i < 3; i++) {
            String label = widths[i] > 300f
                    ? names[i] + " · " + String.format(Locale.US, "%.1f km", traffic[i])
                    : names[i];
            setText(pText, 28f, 0xFF081018, Paint.Align.CENTER);
            c.drawText(label, x + widths[i] / 2f, 894f, pText);
            x += widths[i] + 6f;
        }
    }

    private void drawBrackets(Canvas c) {
        pStroke.setColor(0x523AE2FF);
        pStroke.setStrokeWidth(3f);
        pStroke.setStrokeCap(Paint.Cap.BUTT);
        c.drawLine(46f, 124f, 46f, 46f, pStroke);
        c.drawLine(46f, 46f, 124f, 46f, pStroke);
        c.drawLine(2276f, 46f, 2354f, 46f, pStroke);
        c.drawLine(2354f, 46f, 2354f, 124f, pStroke);
        c.drawLine(46f, 956f, 46f, 1034f, pStroke);
        c.drawLine(46f, 1034f, 124f, 1034f, pStroke);
        c.drawLine(2276f, 1034f, 2354f, 1034f, pStroke);
        c.drawLine(2354f, 1034f, 2354f, 956f, pStroke);
    }

    private void drawVignette(Canvas c) {
        pFill.setShader(new RadialGradient(1200f, 540f, 1550f,
                new int[]{0x00000000, 0x00000000, 0x7A000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, 2400f, 1080f, pFill);
        pFill.setShader(null);
    }

    // ---------------------------------------------------------------- text

    private void setText(Paint p, float size, int color, Paint.Align align) {
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setLetterSpacing(0f);
    }

    private float spaced(Canvas c, String s, float x, float baseline, Paint p, float tracking) {
        float start = x;
        for (int i = 0; i < s.length(); i++) {
            String ch = s.substring(i, i + 1);
            c.drawText(ch, x, baseline, p);
            x += p.measureText(ch) + tracking;
        }
        return x - start - tracking;
    }
}
