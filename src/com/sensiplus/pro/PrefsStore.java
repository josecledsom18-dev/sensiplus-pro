package com.sensiplus.pro;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONException;
import org.json.JSONObject;

public class PrefsStore {
    private static final String PREF_NAME = "sensiplus_prefs_v3";
    private static final String KEY_JSON = "state_json";

    public static JSONObject defaults() {
        JSONObject o = new JSONObject();
        try {
            o.put("isPro", false);
            o.put("autoCacheClean", true);
            o.put("magicMapper", true);
            o.put("showTaps", true);
            o.put("showCoords", false);
            o.put("gameLab", true);
            o.put("sensiGeneral", 165);
            o.put("sensiRedDot", 148);
            o.put("sensi2x", 132);
            o.put("sensi4x", 118);
            o.put("touchAccel", true);
            o.put("touchLevel", 2);
            o.put("resEnabled", true);
            o.put("resolution", "1080x2400");
            o.put("resScale", 100);
            o.put("dpi", 600);
            o.put("stretchedScreen", false);
            o.put("lowDelay", true);
            o.put("touchHz", 240);
            o.put("debounceMs", 2);
            o.put("pointerSpeed", 6);
            o.put("instantTap", true);
            o.put("pullStab", true);
            o.put("stabStrength", 65);
            o.put("axisLockX", 45);
            o.put("pullCurve", "fast");
            o.put("ballEnabled", true);
            o.put("ballStealth", true);
            o.put("ballSnap", true);
            o.put("ballOpacity", 32);
            o.put("ballSize", 50);
            o.put("ballCorner", "top-right");
            o.put("sessionMonitor", true);
            o.put("fpsBadge", true);
            o.put("crosshair", false);
            o.put("crosshairStyle", "dot");
            o.put("saturation", 115);
            o.put("brightness", 90);
            o.put("targetFps", 120);
            o.put("dndMode", true);
        } catch (JSONException ignored) {}
        return o;
    }

    public static JSONObject load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        JSONObject base = defaults();
        String raw = sp.getString(KEY_JSON, null);
        if (raw == null || raw.isEmpty()) return base;
        try {
            JSONObject saved = new JSONObject(raw);
            java.util.Iterator<String> keys = saved.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                base.put(k, saved.get(k));
            }
        } catch (JSONException ignored) {}
        return base;
    }

    public static void save(Context ctx, JSONObject obj) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, obj.toString())
                .apply();
    }

    public static void put(Context ctx, String key, Object value) {
        JSONObject o = load(ctx);
        try {
            o.put(key, value);
            save(ctx, o);
        } catch (JSONException ignored) {}
    }

    public static double estimatedLatencyMs(JSONObject o) {
        if (!o.optBoolean("lowDelay", true)) return 16.6;
        double base = 1000.0 / Math.max(60, o.optInt("touchHz", 240));
        double deb = o.optInt("debounceMs", 2) * 0.45;
        double accel = o.optBoolean("touchAccel", true) ? o.optInt("touchLevel", 2) * 0.35 : 0.0;
        double inst = o.optBoolean("instantTap", true) ? 0.6 : 0.0;
        return Math.max(1.4, base + deb - accel - inst);
    }
}
