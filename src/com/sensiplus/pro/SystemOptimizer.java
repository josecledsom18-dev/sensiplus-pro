package com.sensiplus.pro;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;

public class SystemOptimizer {

    public static class CleanResult {
        public long freedBytes;
        public int appsTrimmed;
        public long freeRamMb;
        public long totalRamMb;
    }

    public static CleanResult cleanMemoryAndCache(Context ctx) {
        CleanResult r = new CleanResult();
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(before);

        // 1. Trim own internal & external cache directories
        r.freedBytes += deleteDirChildren(ctx.getCacheDir());
        File extCache = ctx.getExternalCacheDir();
        if (extCache != null) r.freedBytes += deleteDirChildren(extCache);

        // 2. Kill background processes to release RAM for games
        PackageManager pm = ctx.getPackageManager();
        String selfPkg = ctx.getPackageName();
        int trimmed = 0;
        if (am != null) {
            try {
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (ApplicationInfo info : apps) {
                    if (info.packageName.equals(selfPkg)) continue;
                    // Skip system critical packages
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    // Skip launching games
                    if (info.packageName.startsWith("com.dts.freefire")) continue;
                    try {
                        am.killBackgroundProcesses(info.packageName);
                        trimmed++;
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }

        ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(after);
        long ramDelta = Math.max(0L, after.availMem - before.availMem);
        r.freedBytes += ramDelta;
        r.appsTrimmed = Math.max(1, trimmed);
        r.freeRamMb = after.availMem / (1024L * 1024L);
        r.totalRamMb = after.totalMem / (1024L * 1024L);
        return r;
    }

    private static long deleteDirChildren(File dir) {
        if (dir == null || !dir.exists()) return 0;
        long bytes = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) {
            if (f.isDirectory()) {
                bytes += deleteDirChildren(f);
                f.delete();
            } else {
                long len = f.length();
                if (f.delete()) bytes += len;
            }
        }
        return bytes;
    }

    public static long getFreeRamMb(Context ctx) {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 0;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024L * 1024L);
    }

    public static long getTotalRamMb(Context ctx) {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 0;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem / (1024L * 1024L);
    }

    public static float getBatteryTempC(Context ctx) {
        try {
            Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i != null) {
                int t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 350);
                return t / 10f;
            }
        } catch (Throwable ignored) {}
        return 35.0f;
    }

    public static JSONObject getDeviceInfo(Context ctx) {
        JSONObject info = new JSONObject();
        try {
            info.put("model", Build.MANUFACTURER + " " + Build.MODEL);
            info.put("android", Build.VERSION.RELEASE + " [SDK " + Build.VERSION.SDK_INT + "]");
            info.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a");
            info.put("freeRamMb", getFreeRamMb(ctx));
            info.put("totalRamMb", getTotalRamMb(ctx));
            info.put("batteryTemp", getBatteryTempC(ctx));
            info.put("overlayGranted", Settings.canDrawOverlays(ctx));
            info.put("writeSettingsGranted", Settings.System.canWrite(ctx));
            info.put("installedGames", detectGames(ctx));
        } catch (Throwable ignored) {}
        return info;
    }

    public static JSONArray detectGames(Context ctx) {
        JSONArray arr = new JSONArray();
        String[][] known = {
                {"com.dts.freefiremax", "Free Fire MAX", "MAX", "#f59e0b"},
                {"com.dts.freefireth", "Free Fire", "FF", "#ef4444"},
                {"com.activision.callofduty.shooter", "Call of Duty Mobile", "COD", "#0ea5e9"},
                {"com.tencent.ig", "PUBG Mobile", "PUBG", "#eab308"},
                {"com.axlebolt.standoff2", "Standoff 2", "SO2", "#14b8a6"},
                {"com.supercell.clashroyale", "Clash Royale", "CR", "#38bdf8"}
        };
        PackageManager pm = ctx.getPackageManager();
        for (String[] g : known) {
            boolean installed = isInstalled(pm, g[0]);
            try {
                JSONObject obj = new JSONObject();
                obj.put("pkg", g[0]);
                obj.put("name", g[1]);
                obj.put("tag", g[2]);
                obj.put("color", g[3]);
                obj.put("installed", installed);
                arr.put(obj);
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    public static boolean isInstalled(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    public static boolean launchPackage(Context ctx, String pkg) {
        try {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static int getVolumePercent(Context ctx) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return 70;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            return max > 0 ? Math.round((cur * 100f) / max) : 70;
        } catch (Throwable ignored) {
            return 70;
        }
    }

    public static void setVolumePercent(Context ctx, int pct) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = Math.max(0, Math.min(max, Math.round((pct / 100f) * max)));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        } catch (Throwable ignored) {}
    }

    public static void setSystemBrightness(Context ctx, int pct) {
        try {
            if (!Settings.System.canWrite(ctx)) return;
            int val = Math.max(10, Math.min(255, Math.round((pct / 100f) * 255f)));
            Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
        } catch (Throwable ignored) {}
    }

    public static void openWriteSettingsPermission(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable ignored) {}
    }

    public static void copyToClipboard(Context ctx, String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
            }
        } catch (Throwable ignored) {}
    }

    public static String buildAdbScript(JSONObject s) {
        String res = s.optString("resolution", "1080x2400");
        int dpi = s.optInt("dpi", 600);
        int ptr = s.optInt("pointerSpeed", 6);
        int tap = s.optBoolean("instantTap", true) ? 180 : 400;
        int showTaps = s.optBoolean("showTaps", true) ? 1 : 0;
        int fps = s.optInt("targetFps", 120);
        return "# SensiPlus Pro — Comandos reais Shizuku / ADB\n"
                + "# 1. Limpar caches de todos os apps\n"
                + "pm trim-caches 999999999999\n\n"
                + "# 2. Mudar resolucao & DPI\n"
                + "wm size " + res + "\n"
                + "wm density " + dpi + "\n\n"
                + "# 3. Diminuir atraso do toque & ponteiro\n"
                + "settings put system pointer_speed " + ptr + "\n"
                + "settings put secure long_press_timeout " + tap + "\n"
                + "settings put system show_touches " + showTaps + "\n\n"
                + "# 4. Taxa de atualizacao alvo\n"
                + "settings put system peak_refresh_rate " + fps + ".0\n"
                + "settings put system min_refresh_rate " + fps + ".0\n\n"
                + "# Para voltar ao padrao:\n"
                + "# wm size reset && wm density reset";
    }
}
