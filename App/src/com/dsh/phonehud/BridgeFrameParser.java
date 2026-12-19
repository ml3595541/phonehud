package com.dsh.phonehud;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * CarBridge 的 JSON 行解析：蓝牙和 WiFi 共用。
 * 输入 {"key":10001,"extras":{...}}，返回 true 表示是导航帧。
 */
final class BridgeFrameParser {

    private static final String TAG = "HudBridge";

    private BridgeFrameParser() {
    }

    static boolean handle(String line, HudState state) {
        try {
            JSONObject root = new JSONObject(line);
            int key = root.optInt("key", 0);
            JSONObject ex = root.optJSONObject("extras");
            if (ex == null) {
                return false;
            }
            if (key == 90001) {
                parseObdData(ex, state);
                return false;
            }
            if (key == 65001) {
                if (state.navVendorPref != 1) {
                    parseHookLights(ex, state);
                }
                return false;
            }
            if (key == 60073) {
                if (state.navVendorPref != 2) {
                    parseLights(ex, state);
                }
                return false;
            }
            if (key == 13011) {
                parseTmc(ex.optString("EXTRA_TMC_SEGMENT"), state);
                return false;
            }
            if (key == 13012) {
                parseLanes(ex.optString("EXTRA_DRIVE_WAY"), state);
                return false;
            }
            if (key == 60021) {
                parseCruise(ex, state);
                return false;
            }
            if (key == 12011) {
                parseExit12011(ex, state);
                return false;
            }
            if (key == 12110) {
                parseInterval(ex, state);
                return false;
            }
            if (key == 10019) {
                parseNavState(ex, state);
                return false;
            }
            if (key != 10001) {
                return false;
            }

            state.lastIcon = getInt(ex, "ICON");
            state.lastNewIcon = getInt(ex, "NEW_ICON");
            int icon = state.lastNewIcon;
            if (icon == 0) {
                icon = state.lastIcon;
            }
            String exitName = getString(ex, "EXIT_NAME_INFO");
            String exitDir = getString(ex, "EXIT_DIRECTION_INFO");
            state.lastExitName = exitName;
            state.lastExitDir = exitDir;
            state.navEndPendingMs = 0L;
            long now = android.os.SystemClock.elapsedRealtime();
            state.lastNavFrameMs = now;
            if (icon == 0) {
                state.cruise = true;
                state.lastCruiseFrameMs = now;
                state.cruiseHoldUntilMs = now + 10000L;
            } else if (now > state.cruiseHoldUntilMs) {
                state.cruise = false;
            }
            boolean exit = !exitName.isEmpty() || !exitDir.isEmpty();
            boolean exitLeft = exitDir.contains("左")
                    || exitDir.toLowerCase().contains("left");
            state.maneuver = exit ? (exitLeft ? "exit_left" : "exit_right")
                    : CarBroadcastSource.mapIcon(icon);

            int seg = getInt(ex, "SEG_REMAIN_DIS");
            if (seg > 0) {
                state.distanceM = seg;
            }
            String next = getString(ex, "NEXT_ROAD_NAME");
            String cur = getString(ex, "CUR_ROAD_NAME");
            state.currentRoad = cur;
            state.road = next.isEmpty() ? cur : next;
            if (exit) {
                if (!exitName.isEmpty()) {
                    state.road = exitName;
                }
                state.next = "";
            }
            state.lastRoad = state.road;
            String nextNext = getString(ex, "NEXT_NEXT_ROAD_NAME");
            state.next = nextNext.isEmpty() ? "" : "然后 " + nextNext;
            if (exit) {
                state.next = "";
            }

            int routeDis = getInt(ex, "ROUTE_REMAIN_DIS");
            if (routeDis > 0) {
                state.remainKm = routeDis / 1000f;
            }
            int routeTime = getInt(ex, "ROUTE_REMAIN_TIME");
            if (routeTime > 0) {
                state.etaMin = Math.max(1, Math.round(routeTime / 60f));
            }

            int limit = getInt(ex, "LIMITED_SPEED");
            if (limit > 0) {
                state.limit = limit;
                state.limitKnown = true;
            }

            updateCarSpeed(ex, state);

            boolean cameraPayload = ex.has("CAMERA_DIST") || ex.has("CAMERA_SPEED")
                    || ex.has("CAMERA_TYPE") || ex.has("CAMERA_INDEX");
            if (cameraPayload) {
                state.lastCameraMs = android.os.SystemClock.elapsedRealtime();
                int camera = getInt(ex, "CAMERA_DIST");
                int cameraSpeed = getInt(ex, "CAMERA_SPEED");
                if (camera <= 0 && cameraSpeed <= 0) {
                    state.cameraDistM = 0;
                    state.cameraSpeedKmh = 0;
                    state.cameraType = 0;
                } else {
                    state.cameraDistM = Math.max(0, camera);
                    if (cameraSpeed > 0) {
                        state.cameraSpeedKmh = cameraSpeed;
                        if (!state.limitKnown) {
                            state.limit = cameraSpeed;
                            state.limitKnown = true;
                        }
                    }
                    state.cameraType = getInt(ex, "CAMERA_TYPE");
                }
            }
            state.nextSegRemainM = getInt(ex, "NEXT_SEG_REMAIN_DIS");

            state.demo = false;
            state.navLinked = true;
            state.incident = "";
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "bad frame: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private static void updateCarSpeed(JSONObject ex, HudState state) {
        if (!ex.has("CUR_SPEED")) {
            return;
        }
        int speed = getInt(ex, "CUR_SPEED");
        if (speed < 0 || speed >= 300) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (speed > 0) {
            state.carSpeedKmh = speed;
            state.carSpeedValid = true;
            state.lastCarSpeedMs = now;
            state.lastNonZeroCarSpeedMs = now;
        } else if (now - state.lastNonZeroCarSpeedMs > 5000L) {
            state.carSpeedKmh = 0f;
            state.carSpeedValid = true;
            state.lastCarSpeedMs = now;
        }
    }

    private static void parseCruise(JSONObject ex, HudState state) {
        long now = android.os.SystemClock.elapsedRealtime();
        int navIcon = state.lastNewIcon != 0 ? state.lastNewIcon : state.lastIcon;
        boolean navigationRecently = state.lastNavFrameMs > 0L
                && now - state.lastNavFrameMs < 3000L;
        boolean inCruiseNow = state.cruise
                || (navigationRecently && navIcon == 0);
        // 60021 在等待数据/普通导航时也可能返回。
        // 未真正进入巡航前只更新车机速度，不切换等待页/巡航页。
        if (!inCruiseNow) {
            if (!navigationRecently) {
                updateCarSpeed(ex, state);
            }
            return;
        }
        state.cruise = true;
        state.navLinked = true;
        state.demo = false;
        state.lastCruiseFrameMs = now;
        state.cruiseHoldUntilMs = now + 10000L;
        state.navEndPendingMs = 0L;
        // 10001 是最新导航帧时，60021 里的旧 CUR_SPEED 不要覆盖，避免速度跳变
        if (android.os.SystemClock.elapsedRealtime() - state.lastNavFrameMs > 2500L) {
            updateCarSpeed(ex, state);
        }
        String road = getString(ex, "CUR_ROAD_NAME");
        if (road.isEmpty()) {
            road = getString(ex, "ROAD_NAME");
        }
        state.cruiseRoad = road;
        state.currentRoad = road;
        state.road = road;
        int limit = getInt(ex, "LIMITED_SPEED");
        if (limit > 0) {
            state.limit = limit;
            state.limitKnown = true;
        }
        boolean cameraPayload = ex.has("CAMERA_DIST") || ex.has("CAMERA_SPEED")
                || ex.has("CAMERA_TYPE") || ex.has("CAMERA_INDEX");
        if (cameraPayload) {
            state.lastCameraMs = android.os.SystemClock.elapsedRealtime();
            int camera = getInt(ex, "CAMERA_DIST");
            int cameraSpeed = getInt(ex, "CAMERA_SPEED");
            if (camera <= 0 && cameraSpeed <= 0) {
                state.cameraDistM = 0;
                state.cameraSpeedKmh = 0;
                state.cameraType = 0;
            } else {
                state.cameraDistM = Math.max(0, camera);
                if (cameraSpeed > 0) {
                    state.cameraSpeedKmh = cameraSpeed;
                    if (!state.limitKnown) {
                        state.limit = cameraSpeed;
                        state.limitKnown = true;
                    }
                }
                state.cameraType = getInt(ex, "CAMERA_TYPE");
            }
        }
    }

    private static void parseExit12011(JSONObject ex, HudState state) {
        String direction = getString(ex, "EXIT_INFO_DIRECTION");
        int num = getInt(ex, "EXIT_INFO_EXIT_NAME_NUM");
        String label = direction;
        int comma = label.indexOf(',');
        if (comma > 0) {
            label = label.substring(0, comma);
        }
        if (label.isEmpty() && num > 0) {
            label = String.valueOf(num);
        }
        if (label.isEmpty()) {
            return;
        }
        state.exit12011Label = label;
        state.exit12011Distance = getInt(ex, "EXIT_INFO_DISTANCE");
        if (state.lastExitName.isEmpty()) {
            boolean left = label.contains("左");
            state.maneuver = left ? "exit_left" : "exit_right";
            state.road = "出口 " + label;
            state.next = "";
            if (state.exit12011Distance > 0) {
                state.distanceM = state.exit12011Distance;
            }
            state.navLinked = true;
        }
    }

    private static void parseInterval(JSONObject ex, HudState state) {
        state.intervalActive = true;
        state.lastIntervalMs = android.os.SystemClock.elapsedRealtime();
        state.intervalAvgSpeed = getInt(ex, "AVERAGE_SPEED");
        state.intervalLimit = getInt(ex, "LIMITED_SPEED");
        state.intervalStartText = getString(ex, "START_DISTANCE_TEXT");
        state.intervalEndText = getString(ex, "END_DISTANCE_TEXT");
        int start = getInt(ex, "START_DISTANCE");
        if (start > 0 && state.intervalStartText.isEmpty()) {
            state.intervalStartText = start >= 1000
                    ? String.format(java.util.Locale.US, "%.1fkm", start / 1000f)
                    : start + "m";
        }
    }

    static void parseNavStateFromIntent(android.content.Intent intent, HudState state) {
        try {
            JSONObject ex = new JSONObject();
            ex.put("EXTRA_STATE", intent.getIntExtra("EXTRA_STATE", -1));
            parseNavState(ex, state);
        } catch (Throwable ignored) {
        }
    }

    private static void parseObdData(JSONObject ex, HudState state) {
        state.obdSpeedKmh = getFloat(ex, "OBD_SPEED");
        state.obdRpm = getFloat(ex, "OBD_RPM");
        state.obdCoolantC = getFloat(ex, "OBD_COOLANT");
        state.obdVoltageV = getFloat(ex, "OBD_VOLTAGE");
        state.obdAvgFuelL100 = getFloat(ex, "OBD_AVG_FUEL");
        state.obdFuelRateLph = getFloat(ex, "OBD_FUEL_RATE");
        state.obdFuelLevelPct = getFloat(ex, "OBD_FUEL_LEVEL");
        state.obdMapKpa = getFloat(ex, "OBD_MAP");
        state.obdIatC = getFloat(ex, "OBD_IAT");
        state.obdAmbientC = getFloat(ex, "OBD_AMBIENT");
        state.obdCabinC = getFloat(ex, "OBD_CABIN");
        for (int i = 0; i < 4; i++) {
            state.obdTpmsKpa[i] = getFloat(ex, "OBD_TPMS_P" + (i + 1));
            state.obdTpmsTempC[i] = getFloat(ex, "OBD_TPMS_T" + (i + 1));
        }
        float maxRpm = getFloat(ex, "OBD_RPM_MAX");
        if (maxRpm > 1000f && maxRpm < 20000f) {
            state.obdRpmMax = maxRpm;
        }
        state.obdSpeedValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_SPEED_VALID")));
        state.obdRpmValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_RPM_VALID")));
        state.obdCoolantValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_COOLANT_VALID")));
        state.obdVoltageValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_VOLTAGE_VALID")));
        state.obdAvgValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_AVG_VALID")));
        state.obdFuelRateValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_FUEL_RATE_VALID")));
        state.obdFuelLevelValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_FUEL_LEVEL_VALID")));
        state.obdMapValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_MAP_VALID")));
        state.obdIatValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_IAT_VALID")));
        state.obdAmbientValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_AMBIENT_VALID")));
        state.obdCabinValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_CABIN_VALID")));
        state.obdTpmsValid = "true".equalsIgnoreCase(String.valueOf(ex.opt("OBD_TPMS_VALID")));
        state.lastObdMs = android.os.SystemClock.elapsedRealtime();
    }

    static float getFloat(JSONObject object, String key) {
        try {
            Object value = object.opt(key);
            if (value instanceof Number) return ((Number) value).floatValue();
            if (value != null) return Float.parseFloat(String.valueOf(value).trim());
        } catch (Throwable ignored) {
        }
        return 0f;
    }

    private static void parseNavState(JSONObject ex, HudState state) {
        int st = getInt(ex, "EXTRA_STATE");
        if (st == 37 || st == 38) {
            state.lastDayNightMs = android.os.SystemClock.elapsedRealtime();
            state.nightMode = (st == 38);
            return;
        }
        if (st == 9 || st == 25) {
            // 不立即清空：先挂起 2 秒，期间收到新帧就不闪等待页
            state.navEndPendingMs = android.os.SystemClock.elapsedRealtime();
        } else if (st == 8) {
            state.navEndPendingMs = 0L;
            state.navLinked = true;
            state.cruise = false;
            state.cruiseHoldUntilMs = 0L;
        } else if (st == 24) {
            long now = android.os.SystemClock.elapsedRealtime();
            state.navEndPendingMs = 0L;
            state.navLinked = true;
            state.cruise = true;
            state.lastCruiseFrameMs = now;
            state.cruiseHoldUntilMs = now + 10000L;
        }
    }

    static void parseLanesFromIntent(android.content.Intent intent, HudState state) {
        parseLanes(intent.getStringExtra("EXTRA_DRIVE_WAY"), state);
    }

    /** 13012：车道级引导。 */
    static void parseLanes(String json, HudState state) {
        if (json == null || json.trim().isEmpty()) {
            state.lanes.clear();
            state.lastLaneMs = 0L;
            return;
        }
        try {
            state.laneFrames++;
            if (json.length() > 500) {
                state.lastLaneData = json.substring(0, 500) + "...";
            } else {
                state.lastLaneData = json;
            }
            JSONObject root = new JSONObject(json);
            boolean enabled = root.optBoolean("drive_way_enabled", false);
            JSONArray info = root.optJSONArray("drive_way_info");
            if (!enabled) {
                state.lanes.clear();
                state.lastLaneMs = 0L;
                state.laneAnchorDistance = 0f;
                return;
            }
            if (info == null || info.length() == 0) {
                // 高德有时会先发 enabled=true、info 暂空的一帧；保留上一组车道，避免提前退出。
                return;
            }
            java.util.List<HudState.Lane> lanes = new java.util.ArrayList<>();
            for (int i = 0; i < info.length(); i++) {
                JSONObject item = info.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                int icon = getIntValue(item.opt("drive_way_lane_Back_icon"));
                boolean advised = item.optBoolean("trafficLaneAdvised", false)
                        || "true".equalsIgnoreCase(String.valueOf(item.opt("trafficLaneAdvised")))
                        || "1".equals(String.valueOf(item.opt("trafficLaneAdvised")));
                boolean special = icon == 62 || icon == 71 || icon == 85 || icon == 88 || icon == 89;
                lanes.add(new HudState.Lane(icon, advised, icon >= 15 && !special));
            }
            boolean wasEmpty = state.lanes.isEmpty();
            state.lanes.clear();
            state.lanes.addAll(lanes);
            state.lastLaneMs = state.lanes.isEmpty() ? 0L
                    : android.os.SystemClock.elapsedRealtime();
            if (!state.lanes.isEmpty()
                    && (wasEmpty || state.laneAnchorDistance <= 0f
                    || state.distanceM > state.laneAnchorDistance + 120f)) {
                state.laneAnchorDistance = state.distanceM;
            }
        } catch (Throwable t) {
            Log.w(TAG, "lane parse: " + t.getClass().getSimpleName());
            state.lanes.clear();
            state.lastLaneMs = 0L;
            state.laneAnchorDistance = 0f;
        }
    }

    static void parseTmcFromIntent(android.content.Intent intent, HudState state) {
        parseTmc(intent.getStringExtra("EXTRA_TMC_SEGMENT"), state);
    }

    /** 13011：TMC 分段路况。 */
    static void parseTmc(String json, HudState state) {
        if (json == null || json.trim().isEmpty()) {
            return;
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONArray info = root.optJSONArray("tmc_info");
            if (info == null || info.length() == 0) {
                return;
            }
            state.tmcSegments.clear();
            int total = root.optInt("total_distance", 0);
            float scale = (total > 0 && total < 100) ? 1f : 0.001f;

            boolean sawPassed = false;
            for (int i = 0; i < info.length(); i++) {
                JSONObject item = info.optJSONObject(i);
                if (item != null && item.optInt("tmc_status", 0) == 10) {
                    sawPassed = true;
                    break;
                }
            }
            // 10=已驶过；有 10 就按 10 跳过，否则用 finish_distance 跳过已走路段
            float skip = sawPassed ? 0f : root.optInt("finish_distance", 0);

            float green = 0f;
            float yellow = 0f;
            float red = 0f;
            for (int i = 0; i < info.length(); i++) {
                JSONObject item = info.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                int status = item.optInt("tmc_status", 0);
                float distance = item.optInt("tmc_segment_distance", 0);
                if (status == 10) {
                    continue;
                }
                if (skip > 0f) {
                    if (skip >= distance) {
                        skip -= distance;
                        continue;
                    }
                    distance -= skip;
                    skip = 0f;
                }
                if (status == 1) {
                    green += distance;
                } else if (status == 2) {
                    yellow += distance;
                } else if (status == 3 || status == 4) {
                    red += distance;
                }
                if (distance > 0f && status >= 1 && status <= 4) {
                    state.tmcSegments.add(new HudState.TmcSegment(status, distance * scale));
                }
            }
            state.trafficKm = new float[]{green * scale, yellow * scale, red * scale};
            state.lastTmcMs = android.os.SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            Log.w(TAG, "tmc parse: " + t.getClass().getSimpleName());
        }
    }

    static void parseLightsFromIntent(android.content.Intent intent, HudState state) {
        try {
            JSONObject ex = new JSONObject();
            android.os.Bundle bundle = intent.getExtras();
            if (bundle != null) {
                for (String key : bundle.keySet()) {
                    Object value = bundle.get(key);
                    ex.put(key, value == null ? "" : String.valueOf(value));
                }
            }
            parseLights(ex, state);
        } catch (Throwable t) {
            Log.w(TAG, "lights intent: " + t.getClass().getSimpleName());
        }
    }

    /** 60073：红绿灯读秒。 */
    static void parseHookLine(String line, HudState state) {
        try {
            JSONObject ex = new JSONObject();
            ex.put("HOOK_JSON", line);
            parseHookLights(ex, state);
        } catch (Throwable t) {
            Log.w(TAG, "hook line: " + t.getClass().getSimpleName());
        }
    }

    /** 猴哥魔改高德：traffic_light_schedule 原始 JSON。 */
    static void parseHookLights(JSONObject ex, HudState state) {
        try {
            String raw = ex.optString("HOOK_JSON", "");
            if (raw.isEmpty()) {
                return;
            }
            JSONObject root = new JSONObject(raw);
            String type = root.optString("type", "");
            if ("traffic_light_coords".equals(type)) {
                state.lastLightData = "hook coords " + root.optInt("count", 0);
                return;
            }
            if ("traffic_light_facility".equals(type)) {
                state.lastLightData = "hook facility " + root.optInt("count", 0);
                return;
            }
            if ("interval_camera".equals(type)) {
                state.intervalActive = true;
                state.lastIntervalMs = android.os.SystemClock.elapsedRealtime();
                state.intervalAvgSpeed = root.optInt("averageSpeed", 0);
                state.intervalLimit = root.optInt("limitSpeed", 0);
                state.intervalStartText = root.optString("startDistanceText", "");
                state.intervalEndText = root.optString("endDistanceText", "");
                state.lastLightData = "hook interval " + state.intervalAvgSpeed + "km/h";
                return;
            }
            if ("traffic_incident".equals(type)) {
                JSONArray list = root.optJSONArray("list");
                if (list != null && list.length() > 0) {
                    JSONObject first = list.optJSONObject(0);
                    int dist = first == null ? 0 : first.optInt("dist", 0);
                    state.incident = dist > 0 ? "前方交通事件 " + dist + "m" : "前方交通事件";
                }
                state.lastLightData = "hook incident " + root.optInt("count", 0);
                return;
            }
            if (!"traffic_light_schedule".equals(type)) {
                return;
            }
            JSONArray lights = root.optJSONArray("lights");
            if (lights == null || lights.length() == 0) {
                return;
            }
            state.lightFrames++;
            state.navLinked = true;
            state.demo = false;
            // 红绿灯数据不应强行切换巡航界面；由 10001/10019 决定模式
            state.lastLightData = raw.length() > 500 ? raw.substring(0, 500) : raw;
            state.lights.clear();
            for (int i = 0; i < lights.length(); i++) {
                JSONObject light = lights.optJSONObject(i);
                if (light == null) continue;
                int status = cameraHudStatus(light.optInt("status", -1));
                int countdown = light.optInt("countdown", 0);
                JSONArray phases = light.optJSONArray("phases");
                if (phases == null || phases.length() == 0) {
                    JSONObject item = new JSONObject();
                    item.put("trafficLightStatus", status);
                    item.put("dir", 2);
                    item.put("redLightCountDownSeconds", countdown);
                    addLight(state, item, true);
                    continue;
                }
                for (int j = 0; j < phases.length(); j++) {
                    JSONObject phase = phases.optJSONObject(j);
                    if (phase == null) continue;
                    int dir = cameraHudDir(phase.optInt("type", 4));
                    long remain = phase.optLong("remainMs", 0L);
                    int sec = remain > 0 ? (int) Math.max(0, (remain + 999) / 1000) : countdown;
                    JSONObject item = new JSONObject();
                    item.put("trafficLightStatus", status);
                    item.put("dir", dir);
                    item.put("redLightCountDownSeconds", sec);
                    addLight(state, item, true);
                }
            }
            state.lastLightMs = state.lights.isEmpty()
                    ? 0L : android.os.SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            Log.w(TAG, "hook lights parse: " + t.getClass().getSimpleName());
        }
    }

    static void parseLights(JSONObject ex, HudState state) {
        try {
            state.lightFrames++;
            String raw = ex.toString();
            if (raw.length() > 500) {
                raw = raw.substring(0, 500) + "...";
            }
            state.lastLightData = raw;
            java.util.List<HudState.LightPhase> oldLights =
                    new java.util.ArrayList<>(state.lights);
            boolean clear = "true".equalsIgnoreCase(
                    String.valueOf(ex.opt("clearLights")));
            state.lights.clear();
            JSONArray array = asArray(ex.opt("lightsData"));
            if (array != null && array.length() > 0) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) {
                        normalizeCameraLightItem(item);
                        addLight(state, item, true);
                    }
                }
            } else {
                addLight(state, ex, false);
            }
            if (state.lights.isEmpty()) {
                if (!clear && !oldLights.isEmpty()) {
                    // 变灯瞬间高德会发空帧/status=-1：保留上一灯，等下一帧
                    state.lights.addAll(oldLights);
                } else {
                    state.lastLightMs = 0L;
                }
            } else {
                state.lastLightMs = android.os.SystemClock.elapsedRealtime();
            }
        } catch (Throwable t) {
            Log.w(TAG, "lights parse: " + t.getClass().getSimpleName());
        }
    }

    /**
     * 猴哥 CameraLightInfo 使用高德常量：
     * status 1红 4绿 0/2/3/5/6黄
     * dir 0掉头 1左 2右 3右 4直 5/6左斜 7/8右斜
     * HUD 巡航内部使用：status 0红 1绿 其他黄；dir 1左 2直 3右。
     */
    private static void normalizeCameraLightItem(JSONObject item) {
        if (!item.has("waitNum")) {
            return;
        }
        int rawStatus = item.optInt("trafficLightStatus",
                item.optInt("status", -1));
        int rawDir = item.optInt("dir", 4);
        try {
            item.put("trafficLightStatus", cameraHudStatus(rawStatus));
            item.put("dir", cameraHudDir(rawDir));
        } catch (Throwable ignored) {
        }
    }

    private static int cameraHudStatus(int rawStatus) {
        // CameraLightInfo 实际编码：0=红，1/2/4=绿，3/5/6=黄
        if (rawStatus == 0) {
            return 0;   // 红
        }
        if (rawStatus == 1 || rawStatus == 2 || rawStatus == 4) {
            return 1;   // 绿
        }
        return 2;       // 黄/未知
    }

    private static int cameraHudDir(int rawDir) {
        // CameraLightInfo 实际方向：0掉头 1左 2直 3右 4直 5/6左斜 7/8右斜
        switch (rawDir) {
            case 1:
                return 1;   // 左
            case 2:
            case 4:
                return 2;   // 直行
            case 3:
            case 7:
            case 8:
                return 3;   // 右
            case 0:
                return 4;   // 掉头
            case 5:
            case 6:
                return 1;   // 左斜
            default:
                return 2;
        }
    }

    private static void addLight(HudState state, JSONObject object, boolean cruise) {
        JSONObject source = object.optJSONObject("lightInfo");
        if (source == null) {
            source = object;
        }
        int type = lightType(source);
        boolean mainAction = source.has("mainAction");
        int direction = mainAction ? getIntValue(source.opt("mainAction"))
                : lightDirection(source);
        int seconds = lightSeconds(source);
        String raw = (cruise ? "cruise " : "navi ")
                + "type=" + type + " dir=" + direction + " sec=" + seconds;
        state.lastLightRaw = raw;

        // 没有灯 / 没有倒计时的黄灯不要画成“黄灯 0”
        if (type == 0 && seconds <= 0) {
            return;
        }
        // 黄灯即使没有倒计时也要显示“注意”
        if (seconds <= 0 && type != 1 && type != 2 && type != 4) {
            return;
        }

        // 高德导航：status 1=红 4=绿 其他=黄；dir 1=左 2=右 3=掉头 4=直行
        // 高德巡航 lightsData：status 0=红 1=绿 其他=黄；dir 1=左 2=直 3=右
        int stateCode;
        int kind;
        if (cruise) {
            stateCode = type == 0 ? 2 : (type == 1 ? 3 : 4);
            if (mainAction) {
                if (direction == 1) {
                    kind = 0;
                } else if (direction == 2) {
                    kind = 2;
                } else {
                    kind = 1;
                }
            } else if (direction == 1) {
                kind = 0;
            } else if (direction == 3) {
                kind = 2;
            } else if (direction == 4) {
                kind = 3;
            } else {
                kind = 1;
            }
        } else {
            stateCode = type == 1 ? 2 : (type == 4 ? 3 : 4);
            if (direction == 1) {
                kind = 0;
            } else if (direction == 2) {
                kind = 2;
            } else if (direction == 3) {
                kind = 0;
            } else {
                kind = 1;
            }
        }
        for (int i = state.lights.size() - 1; i >= 0; i--) {
            if (state.lights.get(i).kind == kind) {
                state.lights.remove(i);
            }
        }
        state.lights.add(new HudState.LightPhase(kind, stateCode, Math.max(0, seconds)));
    }

    private static int lightType(JSONObject object) {
        Object value = object.opt("trafficLightStatus");
        if (value == null) {
            value = object.opt("type");
        }
        if (value == null) {
            value = object.opt("status");
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value != null) {
            String text = String.valueOf(value).toLowerCase();
            if (text.contains("红") || text.contains("red")) {
                return 1;
            }
            if (text.contains("绿") || text.contains("green")) {
                return 4;
            }
            if (text.contains("黄") || text.contains("yellow") || text.contains("amber")) {
                return 2;
            }
            if (text.contains("灭") || text.contains("off")) {
                return 0;
            }
            try {
                return Integer.parseInt(text.trim());
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    private static int lightDirection(JSONObject object) {
        Object value = object.opt("dir");
        if (value == null) {
            value = object.opt("direction");
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value != null) {
            String text = String.valueOf(value).toLowerCase();
            if (text.contains("左") || text.contains("left")) {
                return 1;
            }
            if (text.contains("右") || text.contains("right")) {
                return 2;
            }
            if (text.contains("掉") || text.contains("uturn") || text.contains("u_turn")) {
                return 3;
            }
            if (text.contains("直") || text.contains("straight")
                    || text.contains("continue")) {
                return 4;
            }
            try {
                return Integer.parseInt(text.trim());
            } catch (Throwable ignored) {
            }
        }
        return 4;
    }

    private static int lightSeconds(JSONObject object) {
        Object value = object.opt("redLightCountDownSeconds");
        if (value == null) {
            value = object.opt("countdown");
        }
        if (value == null) {
            value = object.opt("redLightCountDown");
        }
        if (value == null) {
            value = object.opt("remainTime");
        }
        return getIntValue(value);
    }

    private static int getIntValue(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (Throwable ignored) {
                try {
                    return Math.round(Float.parseFloat(String.valueOf(value).trim()));
                } catch (Throwable ignored2) {
                }
            }
        }
        return 0;
    }

    private static JSONArray asArray(Object value) {
        return asArray(value, 0);
    }

    private static JSONArray asArray(Object value, int depth) {
        if (depth > 2) {
            return null;
        }
        try {
            if (value instanceof JSONArray) {
                return (JSONArray) value;
            }
            if (value instanceof String) {
                String text = ((String) value).trim();
                if (text.startsWith("%")) {
                    text = java.net.URLDecoder.decode(text, "UTF-8");
                }
                if (text.startsWith("[")) {
                    return new JSONArray(text);
                }
                if (text.startsWith("{")) {
                    JSONObject object = new JSONObject(text);
                    JSONArray nested = object.optJSONArray("lightsData");
                    if (nested == null) {
                        nested = object.optJSONArray("lights");
                    }
                    if (nested == null) {
                        nested = object.optJSONArray("data");
                    }
                    if (nested != null) {
                        return nested;
                    }
                }
                Object parsed = new org.json.JSONTokener(text).nextValue();
                if (parsed instanceof JSONArray) {
                    return (JSONArray) parsed;
                }
                // 只有解析结果仍是带结构的字符串才递归，避免 "foo" 自递归
                if (parsed instanceof String) {
                    String nested = ((String) parsed).trim();
                    if (!nested.equals(text)
                            && (nested.startsWith("[") || nested.startsWith("{"))) {
                        return asArray(nested, depth + 1);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static int getInt(JSONObject object, String key) {
        try {
            Object value = object.opt(key);
            if (value instanceof Number) {
                return ((Number) value).intValue();
            }
            if (value instanceof String) {
                try {
                    return Integer.parseInt((String) value);
                } catch (Throwable ignored) {
                    return Math.round(Float.parseFloat((String) value));
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    static String getString(JSONObject object, String key) {
        try {
            String value = object.optString(key, "");
            return value == null ? "" : value;
        } catch (Throwable ignored) {
            return "";
        }
    }
}
