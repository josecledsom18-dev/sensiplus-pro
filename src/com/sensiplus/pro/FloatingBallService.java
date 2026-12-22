package com.sensiplus.pro;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Locale;

public class FloatingBallService extends Service {

    public static final String ACTION_SHOW = "com.sensiplus.pro.ACTION_SHOW";
    public static final String ACTION_REFRESH = "com.sensiplus.pro.ACTION_REFRESH";
    public static final String ACTION_STOP = "com.sensiplus.pro.ACTION_STOP";
    private static final String CHANNEL_ID = "sensiplus_overlay_channel";
    private static final int NOTIF_ID = 7001;

    public static volatile boolean isRunning = false;

    private WindowManager wm;
    private Handler handler = new Handler(Looper.getMainLooper());
    private JSONObject cfg;

    // Views & params
    private View ballView;
    private WindowManager.LayoutParams ballParams;

    private View panelRoot;
    private WindowManager.LayoutParams panelParams;
    private String activeCcTab = "all";

    private TextView fpsBadgeView;
    private WindowManager.LayoutParams fpsBadgeParams;

    private LinearLayout sessionHudView;
    private TextView hudLine1, hudLine2, hudLine3;
    private WindowManager.LayoutParams sessionHudParams;

    private CrosshairView crosshairView;
    private WindowManager.LayoutParams crosshairParams;

    // Real FPS measurement via Choreographer
    private long lastFrameNs = 0;
    private int frameCount = 0;
    private int liveFps = 60;
    private final Choreographer.FrameCallback fpsCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!isRunning) return;
            if (lastFrameNs == 0) {
                lastFrameNs = frameTimeNanos;
            }
            frameCount++;
            long elapsed = frameTimeNanos - lastFrameNs;
            if (elapsed >= 1_000_000_000L) {
                liveFps = Math.max(15, Math.min(240, Math.round(frameCount * 1e9f / elapsed)));
                frameCount = 0;
                lastFrameNs = frameTimeNanos;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable stealthRunnable = () -> {
        if (ballView != null && cfg != null && cfg.optBoolean("ballStealth", true) && panelRoot == null) {
            float alpha = Math.max(0.15f, Math.min(1f, cfg.optInt("ballOpacity", 32) / 100f));
            ballView.animate().alpha(alpha).setDuration(300).start();
        }
    };

    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) return;
            updateHudText();
            handler.postDelayed(this, 900);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        cfg = PrefsStore.load(this);
        createNotificationChannel();
        startAsForeground();
        isRunning = true;
        Choreographer.getInstance().postFrameCallback(fpsCallback);
        handler.post(hudTick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_SHOW;
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        cfg = PrefsStore.load(this);
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        syncOverlays();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacksAndMessages(null);
        try { Choreographer.getInstance().removeFrameCallback(fpsCallback); } catch (Throwable ignored) {}
        removePanel();
        removeViewSafe(ballView); ballView = null;
        removeViewSafe(fpsBadgeView); fpsBadgeView = null;
        removeViewSafe(sessionHudView); sessionHudView = null;
        removeViewSafe(crosshairView); crosshairView = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void startAsForeground() {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openApp,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0
        );
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notif = nb
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private DisplayMetrics getScreen() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void removeViewSafe(View v) {
        if (v != null && wm != null) {
            try { wm.removeView(v); } catch (Throwable ignored) {}
        }
    }

    private void saveAndSync() {
        PrefsStore.save(this, cfg);
        syncOverlays();
    }

    private void syncOverlays() {
        syncFloatingBall();
        syncFpsBadge();
        syncSessionHud();
        syncCrosshair();
        updateHudText();
    }

    /* ================= FLOATING BALL ================= */
    private void syncFloatingBall() {
        if (!cfg.optBoolean("ballEnabled", true)) {
            removeViewSafe(ballView);
            ballView = null;
            return;
        }
        int sizePx = dp(cfg.optInt("ballSize", 50));
        if (ballView == null) {
            FrameLayout fl = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColors(new int[]{Color.parseColor("#16463B"), Color.parseColor("#071612")});
            bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            bg.setGradientRadius(sizePx * 0.7f);
            bg.setStroke(dp(2), Color.parseColor("#34D399"));
            fl.setBackground(bg);
            fl.setElevation(dp(8));

            BoltIconView icon = new BoltIconView(this);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sizePx / 2, sizePx / 2, Gravity.CENTER);
            fl.addView(icon, lp);

            // Tiny corner-lock indicator dot
            View lockDot = new View(this);
            lockDot.setTag("lockDot");
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(Color.parseColor("#34D399"));
            dotBg.setStroke(dp(1), Color.parseColor("#071612"));
            lockDot.setBackground(dotBg);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.BOTTOM | Gravity.END);
            dlp.setMargins(0, 0, dp(2), dp(2));
            fl.addView(lockDot, dlp);

            ballParams = new WindowManager.LayoutParams(
                    sizePx, sizePx, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            ballParams.gravity = Gravity.TOP | Gravity.START;
            applyCornerToParams(cfg.optString("ballCorner", "top-right"), sizePx, ballParams);

            attachBallTouch(fl);
            ballView = fl;
            wm.addView(ballView, ballParams);
        } else {
            ballParams.width = sizePx;
            ballParams.height = sizePx;
            View lockDot = ballView.findViewWithTag("lockDot");
            if (lockDot != null) {
                lockDot.setVisibility(cfg.optBoolean("ballSnap", true) ? View.VISIBLE : View.GONE);
            }
            if (cfg.optBoolean("ballSnap", true)) {
                applyCornerToParams(cfg.optString("ballCorner", "top-right"), sizePx, ballParams);
            }
            try { wm.updateViewLayout(ballView, ballParams); } catch (Throwable ignored) {}
        }
        wakeBall();
    }

    private void applyCornerToParams(String corner, int sizePx, WindowManager.LayoutParams p) {
        DisplayMetrics dm = getScreen();
        int padX = dp(10);
        int topPad = dp(48);
        int botPad = dp(24);
        switch (corner) {
            case "top-left":
                p.x = padX;
                p.y = topPad;
                break;
            case "bottom-left":
                p.x = padX;
                p.y = Math.max(topPad, dm.heightPixels - sizePx - botPad);
                break;
            case "bottom-right":
                p.x = Math.max(padX, dm.widthPixels - sizePx - padX);
                p.y = Math.max(topPad, dm.heightPixels - sizePx - botPad);
                break;
            default: // top-right
                p.x = Math.max(padX, dm.widthPixels - sizePx - padX);
                p.y = topPad;
                break;
        }
    }

    private void wakeBall() {
        handler.removeCallbacks(stealthRunnable);
        if (ballView != null) {
            ballView.animate().alpha(1f).setDuration(120).start();
        }
        handler.postDelayed(stealthRunnable, 1900);
    }

    private void attachBallTouch(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float touchX, touchY;
            boolean moved;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = ballParams.x;
                        initY = ballParams.y;
                        touchX = e.getRawX();
                        touchY = e.getRawY();
                        moved = false;
                        wakeBall();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - touchX);
                        int dy = Math.round(e.getRawY() - touchY);
                        if (Math.hypot(dx, dy) > dp(6)) moved = true;
                        DisplayMetrics dm = getScreen();
                        ballParams.x = Math.max(0, Math.min(dm.widthPixels - ballParams.width, initX + dx));
                        ballParams.y = Math.max(0, Math.min(dm.heightPixels - ballParams.height, initY + dy));
                        try { wm.updateViewLayout(ballView, ballParams); } catch (Throwable ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!moved) {
                            togglePanel();
                        } else if (cfg.optBoolean("ballSnap", true)) {
                            snapBallToNearestCorner();
                        } else {
                            wakeBall();
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void snapBallToNearestCorner() {
        DisplayMetrics dm = getScreen();
        int cx = ballParams.x + ballParams.width / 2;
        int cy = ballParams.y + ballParams.height / 2;
        String corner;
        if (cx < dm.widthPixels / 2 && cy < dm.heightPixels / 2) corner = "top-left";
        else if (cx >= dm.widthPixels / 2 && cy < dm.heightPixels / 2) corner = "top-right";
        else if (cx < dm.widthPixels / 2) corner = "bottom-left";
        else corner = "bottom-right";

        WindowManager.LayoutParams target = new WindowManager.LayoutParams();
        applyCornerToParams(corner, ballParams.width, target);
        final int sx = ballParams.x, sy = ballParams.y;
        final int tx = target.x, ty = target.y;

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(240);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            if (ballView == null) return;
            float f = (float) a.getAnimatedValue();
            ballParams.x = Math.round(sx + (tx - sx) * f);
            ballParams.y = Math.round(sy + (ty - sy) * f);
            try { wm.updateViewLayout(ballView, ballParams); } catch (Throwable ignored) {}
        });
        anim.start();
        try {
            cfg.put("ballCorner", corner);
            PrefsStore.save(this, cfg);
        } catch (Throwable ignored) {}
        Toast.makeText(this, "Bola estabilizada: " + cornerLabel(corner), Toast.LENGTH_SHORT).show();
        wakeBall();
    }

    private String cornerLabel(String c) {
        switch (c) {
            case "top-left": return "Sup. Esq.";
            case "top-right": return "Sup. Dir.";
            case "bottom-left": return "Inf. Esq.";
            default: return "Inf. Dir.";
        }
    }

    /* ================= HUD OVERLAYS (FPS / SESSION / CROSSHAIR) ================= */
    private void syncFpsBadge() {
        if (!cfg.optBoolean("fpsBadge", true)) {
            removeViewSafe(fpsBadgeView);
            fpsBadgeView = null;
            return;
        }
        if (fpsBadgeView == null) {
            TextView tv = new TextView(this);
            tv.setTextColor(Color.parseColor("#34D399"));
            tv.setTextSize(11);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setPadding(dp(9), dp(4), dp(9), dp(4));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#CC051310"));
            bg.setCornerRadius(dp(8));
            bg.setStroke(dp(1), Color.parseColor("#9934D399"));
            tv.setBackground(bg);

            fpsBadgeParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT
            );
            fpsBadgeParams.gravity = Gravity.TOP | Gravity.END;
            fpsBadgeParams.x = dp(12);
            fpsBadgeParams.y = dp(12);
            fpsBadgeView = tv;
            wm.addView(fpsBadgeView, fpsBadgeParams);
        }
    }

    private void syncSessionHud() {
        if (!cfg.optBoolean("sessionMonitor", true)) {
            removeViewSafe(sessionHudView);
            sessionHudView = null;
            return;
        }
        if (sessionHudView == null) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(10), dp(7), dp(10), dp(7));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#CC05110E"));
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), Color.parseColor("#801D4B3E"));
            box.setBackground(bg);

            hudLine1 = new TextView(this);
            hudLine1.setTextColor(Color.parseColor("#34D399"));
            hudLine1.setTextSize(11);
            hudLine1.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

            hudLine2 = new TextView(this);
            hudLine2.setTextColor(Color.parseColor("#A7CBC0"));
            hudLine2.setTextSize(10);
            hudLine2.setTypeface(Typeface.MONOSPACE);

            hudLine3 = new TextView(this);
            hudLine3.setTextColor(Color.parseColor("#7DD3FC"));
            hudLine3.setTextSize(9);
            hudLine3.setTypeface(Typeface.MONOSPACE);

            box.addView(hudLine1);
            box.addView(hudLine2);
            box.addView(hudLine3);

            sessionHudParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT
            );
            sessionHudParams.gravity = Gravity.TOP | Gravity.START;
            sessionHudParams.x = dp(12);
            sessionHudParams.y = dp(12);
            sessionHudView = box;
            wm.addView(sessionHudView, sessionHudParams);
        }
    }

    private void syncCrosshair() {
        if (!cfg.optBoolean("crosshair", false)) {
            removeViewSafe(crosshairView);
            crosshairView = null;
            return;
        }
        String style = cfg.optString("crosshairStyle", "dot");
        if (crosshairView == null) {
            crosshairView = new CrosshairView(this, style);
            int s = dp(32);
            crosshairParams = new WindowManager.LayoutParams(
                    s, s, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT
            );
            crosshairParams.gravity = Gravity.CENTER;
            wm.addView(crosshairView, crosshairParams);
        } else {
            crosshairView.setStyle(style);
        }
    }

    private void updateHudText() {
        int fps = liveFps;
        if (fpsBadgeView != null) {
            fpsBadgeView.setText(fps + " FPS");
        }
        if (sessionHudView != null) {
            long freeMb = SystemOptimizer.getFreeRamMb(this);
            float temp = SystemOptimizer.getBatteryTempC(this);
            double lat = PrefsStore.estimatedLatencyMs(cfg);
            hudLine1.setText(String.format(Locale.US, "%d FPS · %.1fms", fps, lat));
            hudLine2.setText(String.format(Locale.US, "RAM %.1fGB · %.1f°C", freeMb / 1024f, temp));
            hudLine3.setText(cfg.optString("resolution", "1080x2400").replace("x", "×")
                    + " · " + cfg.optInt("dpi", 600) + "dpi"
                    + (cfg.optBoolean("pullStab", true) ? " · Stab " + cfg.optInt("stabStrength", 65) + "%" : ""));
        }
    }

    /* ================= FULL CONTROL CENTER OVERLAY ================= */
    private void togglePanel() {
        if (panelRoot != null) {
            removePanel();
        } else {
            openPanel();
        }
    }

    private void removePanel() {
        if (panelRoot != null) {
            removeViewSafe(panelRoot);
            panelRoot = null;
        }
        wakeBall();
    }

    private void openPanel() {
        cfg = PrefsStore.load(this);
        removePanel();
        handler.removeCallbacks(stealthRunnable);
        if (ballView != null) ballView.setAlpha(1f);

        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(Color.parseColor("#88000000"));
        backdrop.setOnClickListener(v -> removePanel());

        DisplayMetrics dm = getScreen();
        int cardW = Math.min(dm.widthPixels - dp(24), dp(460));
        int maxH = Math.round(dm.heightPixels * 0.80f);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Color.parseColor("#F0081613"));
        sbg.setCornerRadius(dp(20));
        sbg.setStroke(dp(1), Color.parseColor("#1F4C40"));
        sheet.setBackground(sbg);
        sheet.setPadding(dp(14), dp(12), dp(14), dp(12));
        sheet.setOnClickListener(v -> {}); // intercept clicks inside card

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText("⚡ CONTROL CENTER");
        t1.setTextColor(Color.WHITE);
        t1.setTextSize(15);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        TextView t2 = new TextView(this);
        t2.setText("TODAS AS OPÇÕES DA BOLA FLUTUANTE");
        t2.setTextColor(Color.parseColor("#6D9D8F"));
        t2.setTextSize(9);
        titleWrap.addView(t1);
        titleWrap.addView(t2);
        header.addView(titleWrap, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button closeBtn = makeMiniBtn("✕", false);
        closeBtn.setOnClickListener(v -> removePanel());
        header.addView(closeBtn);
        sheet.addView(header);

        // Category tab bar
        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setPadding(0, dp(10), 0, dp(8));
        String[][] tabs = {{"all", "Todas"}, {"hud", "HUD"}, {"touch", "Toque"}, {"res", "Tela"}, {"ball", "Bola"}};
        for (String[] tb : tabs) {
            Button b = makePillBtn(tb[1], tb[0].equals(activeCcTab));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            b.setOnClickListener(v -> {
                activeCcTab = tb[0];
                openPanel();
            });
            tabsRow.addView(b, lp);
        }
        sheet.addView(tabsRow);

        // Scrollable options body
        ScrollView sv = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        if (showGroup("hud")) {
            content.addView(makeToggleCard("Session Monitor", "FPS, RAM, Temperatura e perfil", "sessionMonitor"));
            content.addView(makeToggleCard("Emulator FPS Badge", "Contador compacto flutuante", "fpsBadge"));
            content.addView(makeToggleCard("Mira Flutuante (Crosshair)", "Ponto central fixo no jogo", "crosshair"));
            content.addView(makeChoiceRow("Estilo da Mira", new String[][]{
                    {"dot", "• Ponto"}, {"cross", "+ Cruz"}, {"ring", "◎ Círculo"}
            }, "crosshairStyle"));
        }

        if (showGroup("touch")) {
            content.addView(makeToggleCard("Magic Mapper Listener", "Mapeamento e telemetria", "magicMapper"));
            content.addView(makeToggleCard("Show Taps / Coordenadas", "Toques na tela (via ADB)", "showTaps"));
            content.addView(makeToggleCard("Sensitivity GameLab", "Otimiza resposta de mira", "gameLab"));
            content.addView(makeSliderCard("Sensibilidade Geral", "sensiGeneral", 50, 200, ""));
            content.addView(makeSliderCard("Sensibilidade Red Dot", "sensiRedDot", 50, 200, ""));
            content.addView(makeToggleCard("Touch Accelerator", "Velocidade do toque", "touchAccel"));
            content.addView(makeSliderCard("Single Touch (0=Def … 4=Boost)", "touchLevel", 0, 4, ""));
            content.addView(makeToggleCard("Diminuir Atraso do Toque", "Latência mínima (~" + String.format(Locale.US, "%.1fms", PrefsStore.estimatedLatencyMs(cfg)) + ")", "lowDelay"));
            content.addView(makeIntChoiceRow("Taxa do Toque (Hz)", new int[]{120, 240, 360, 480}, "touchHz", "Hz"));
            content.addView(makeToggleCard("Toque Instantâneo", "Reduz tempo de detecção", "instantTap"));
            content.addView(makeToggleCard("Estabilizar Puxada do Dedo", "Filtro anti-tremor & alinhamento", "pullStab"));
            content.addView(makeSliderCard("Força Anti-Tremor", "stabStrength", 0, 100, "%"));
            content.addView(makeSliderCard("Trava de Eixo Horizontal (X)", "axisLockX", 0, 100, "%"));
            content.addView(makeChoiceRow("Curva de Puxada", new String[][]{
                    {"linear", "Linear"}, {"fast", "Rápida"}, {"precise", "Precisa"}
            }, "pullCurve"));
        }

        if (showGroup("res")) {
            content.addView(makeChoiceRow("Resolução", new String[][]{
                    {"720x1600", "720p"}, {"900x2000", "900p"}, {"1080x2400", "1080p"}, {"1440x3200", "1440p"}
            }, "resolution"));
            content.addView(makeSliderCard("DPI (Menor Largura)", "dpi", 360, 1200, "dpi"));
            content.addView(makeToggleCard("Tela Esticada (4:3 Feel)", "Campo de visão ampliado", "stretchedScreen"));
            content.addView(makeVolumeSliderCard());

            Button cleanBtn = new Button(this);
            cleanBtn.setText("⚡ Limpar Caches & Liberar RAM Agora");
            cleanBtn.setAllCaps(false);
            cleanBtn.setTextColor(Color.parseColor("#A7F3D0"));
            cleanBtn.setTextSize(12);
            cleanBtn.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setColor(Color.parseColor("#103A30"));
            cbg.setCornerRadius(dp(12));
            cbg.setStroke(dp(1), Color.parseColor("#34D399"));
            cleanBtn.setBackground(cbg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
            clp.setMargins(0, dp(6), 0, dp(4));
            cleanBtn.setOnClickListener(v -> {
                SystemOptimizer.CleanResult r = SystemOptimizer.cleanMemoryAndCache(this);
                long freedMb = Math.max(12, Math.round(r.freedBytes / (1024.0 * 1024.0)));
                Toast.makeText(this, "Limpo! +" + freedMb + "MB · " + r.appsTrimmed + " apps otimizados", Toast.LENGTH_LONG).show();
                updateHudText();
            });
            content.addView(cleanBtn, clp);

            Button adbBtn = makePillBtn("Copiar Script ADB / Shizuku (wm size / cache)", false);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(38));
            alp.setMargins(0, dp(2), 0, dp(6));
            adbBtn.setOnClickListener(v -> {
                SystemOptimizer.copyToClipboard(this, "SensiPlus ADB", SystemOptimizer.buildAdbScript(cfg));
                Toast.makeText(this, "Script ADB copiado!", Toast.LENGTH_SHORT).show();
            });
            content.addView(adbBtn, alp);
        }

        if (showGroup("ball")) {
            content.addView(makeToggleCard("Modo Discreto (Escondida)", "Fica transparente quando parada", "ballStealth"));
            content.addView(makeToggleCard("Travar / Estabilizar no Canto", "Gruda automaticamente ao soltar", "ballSnap"));
            content.addView(makeChoiceRow("Canto Estabilizado", new String[][]{
                    {"top-left", "↖ Sup.E"}, {"top-right", "↗ Sup.D"}, {"bottom-left", "↙ Inf.E"}, {"bottom-right", "↘ Inf.D"}
            }, "ballCorner"));
            content.addView(makeSliderCard("Opacidade Parada", "ballOpacity", 15, 90, "%"));
            content.addView(makeSliderCard("Tamanho da Bola", "ballSize", 38, 64, "dp"));

            LinearLayout footer = new LinearLayout(this);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setPadding(0, dp(8), 0, dp(2));

            Button appBtn = makePillBtn("Abrir App", true);
            LinearLayout.LayoutParams f1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
            f1.setMargins(0, 0, dp(4), 0);
            appBtn.setOnClickListener(v -> {
                removePanel();
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            });
            footer.addView(appBtn, f1);

            Button exitBtn = makePillBtn("Fechar Bola", false);
            exitBtn.setTextColor(Color.parseColor("#FCA5A5"));
            LinearLayout.LayoutParams f2 = new LinearLayout.LayoutParams(0, dp(38), 1f);
            f2.setMargins(dp(4), 0, 0, 0);
            exitBtn.setOnClickListener(v -> stopSelf());
            footer.addView(exitBtn, f2);

            content.addView(footer);
        }

        sv.addView(content);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        sheet.addView(sv, svLp);

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(cardW, maxH, Gravity.CENTER);
        backdrop.addView(sheet, sheetLp);

        panelParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
        );
        panelRoot = backdrop;
        wm.addView(panelRoot, panelParams);
    }

    private boolean showGroup(String g) {
        return "all".equals(activeCcTab) || activeCcTab.equals(g);
    }

    private LinearLayout cardShell() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(11), dp(9), dp(11), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0D211C"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor("#1D4339"));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(6));
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout makeToggleCard(String title, String sub, String key) {
        LinearLayout c = cardShell();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sv = new TextView(this);
        sv.setText(sub);
        sv.setTextColor(Color.parseColor("#79A396"));
        sv.setTextSize(10);
        txt.addView(tv);
        txt.addView(sv);
        c.addView(txt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        boolean on = cfg.optBoolean(key, false);
        Button btn = makeMiniBtn(on ? "ON" : "OFF", on);
        btn.setOnClickListener(v -> {
            try {
                boolean next = !cfg.optBoolean(key, false);
                cfg.put(key, next);
                saveAndSync();
                btn.setText(next ? "ON" : "OFF");
                styleMiniBtn(btn, next);
            } catch (Throwable ignored) {}
        });
        c.addView(btn);
        return c;
    }

    private LinearLayout makeSliderCard(String title, String key, int min, int max, String unit) {
        LinearLayout c = cardShell();
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(Color.parseColor("#DCECE6"));
        tv.setTextSize(11);
        TextView valTv = new TextView(this);
        int cur = cfg.optInt(key, min);
        valTv.setText(cur + unit);
        valTv.setTextColor(Color.parseColor("#34D399"));
        valTv.setTextSize(11);
        valTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        top.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(valTv);
        c.addView(top);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, cur - min)));
        sb.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#34D399")));
        sb.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#34D399")));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                int v = min + p;
                valTv.setText(v + unit);
                if (fromUser) {
                    try {
                        cfg.put(key, v);
                        PrefsStore.save(FloatingBallService.this, cfg);
                        syncOverlays();
                    } catch (Throwable ignored) {}
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        c.addView(sb);
        return c;
    }

    private LinearLayout makeVolumeSliderCard() {
        LinearLayout c = cardShell();
        int cur = SystemOptimizer.getVolumePercent(this);
        LinearLayout top = new LinearLayout(this);
        TextView tv = new TextView(this);
        tv.setText("Volume de Mídia (Real)");
        tv.setTextColor(Color.parseColor("#DCECE6"));
        tv.setTextSize(11);
        TextView valTv = new TextView(this);
        valTv.setText(cur + "%");
        valTv.setTextColor(Color.parseColor("#34D399"));
        valTv.setTextSize(11);
        valTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        top.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(valTv);
        c.addView(top);

        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(cur);
        sb.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#34D399")));
        sb.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#34D399")));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                valTv.setText(p + "%");
                if (fromUser) SystemOptimizer.setVolumePercent(FloatingBallService.this, p);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        c.addView(sb);
        return c;
    }

    private LinearLayout makeChoiceRow(String title, String[][] opts, String key) {
        LinearLayout c = cardShell();
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(Color.parseColor("#A7CBC0"));
        tv.setTextSize(10);
        tv.setPadding(0, 0, 0, dp(5));
        c.addView(tv);

        LinearLayout row = new LinearLayout(this);
        String cur = cfg.optString(key, opts[0][0]);
        for (String[] o : opts) {
            Button b = makePillBtn(o[1], o[0].equals(cur));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            b.setOnClickListener(v -> {
                try {
                    cfg.put(key, o[0]);
                    saveAndSync();
                    openPanel();
                } catch (Throwable ignored) {}
            });
            row.addView(b, lp);
        }
        c.addView(row);
        return c;
    }

    private LinearLayout makeIntChoiceRow(String title, int[] vals, String key, String suffix) {
        LinearLayout c = cardShell();
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(Color.parseColor("#A7CBC0"));
        tv.setTextSize(10);
        tv.setPadding(0, 0, 0, dp(5));
        c.addView(tv);

        LinearLayout row = new LinearLayout(this);
        int cur = cfg.optInt(key, vals[0]);
        for (int v : vals) {
            Button b = makePillBtn(v + suffix, v == cur);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            b.setOnClickListener(view -> {
                try {
                    cfg.put(key, v);
                    saveAndSync();
                    openPanel();
                } catch (Throwable ignored) {}
            });
            row.addView(b, lp);
        }
        c.addView(row);
        return c;
    }

    private Button makeMiniBtn(String label, boolean on) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setMinimumWidth(dp(50));
        b.setMinHeight(dp(30));
        b.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        styleMiniBtn(b, on);
        return b;
    }

    private void styleMiniBtn(Button b, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(7));
        if (on) {
            bg.setColor(Color.parseColor("#2E34D399"));
            bg.setStroke(dp(1), Color.parseColor("#34D399"));
            b.setTextColor(Color.parseColor("#34D399"));
        } else {
            bg.setColor(Color.parseColor("#112923"));
            bg.setStroke(dp(1), Color.parseColor("#24483E"));
            b.setTextColor(Color.parseColor("#7AA195"));
        }
        b.setBackground(bg);
    }

    private Button makePillBtn(String label, boolean active) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(10);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(4), 0, dp(4), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        if (active) {
            bg.setColor(Color.parseColor("#2E34D399"));
            bg.setStroke(dp(1), Color.parseColor("#34D399"));
            b.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#0A1D18"));
            bg.setStroke(dp(1), Color.parseColor("#1F433A"));
            b.setTextColor(Color.parseColor("#8AB0A4"));
        }
        b.setBackground(bg);
        return b;
    }

    /* ================= CUSTOM VECTOR VIEWS ================= */
    private static class BoltIconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        BoltIconView(Context c) {
            super(c);
            paint.setColor(Color.parseColor("#34D399"));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4.5f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            path.reset();
            path.moveTo(w * 0.56f, h * 0.08f);
            path.lineTo(w * 0.14f, h * 0.56f);
            path.lineTo(w * 0.50f, h * 0.56f);
            path.lineTo(w * 0.44f, h * 0.92f);
            path.lineTo(w * 0.86f, h * 0.44f);
            path.lineTo(w * 0.50f, h * 0.44f);
            path.close();
            canvas.drawPath(path, paint);
        }
    }

    private static class CrosshairView extends View {
        private String style;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        CrosshairView(Context c, String style) {
            super(c);
            this.style = style;
            p.setColor(Color.parseColor("#34D399"));
            p.setStrokeWidth(4f);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        void setStyle(String s) {
            this.style = s;
            invalidate();
        }
        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            if ("dot".equals(style)) {
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, 7f, p);
            } else if ("ring".equals(style)) {
                p.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(cx, cy, Math.min(cx, cy) - 8f, p);
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, 3.5f, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                canvas.drawLine(cx, 4f, cx, cy - 6f, p);
                canvas.drawLine(cx, cy + 6f, cx, getHeight() - 4f, p);
                canvas.drawLine(4f, cy, cx - 6f, cy, p);
                canvas.drawLine(cx + 6f, cy, getWidth() - 4f, cy, p);
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx, cy, 2.5f, p);
            }
        }
    }
}
