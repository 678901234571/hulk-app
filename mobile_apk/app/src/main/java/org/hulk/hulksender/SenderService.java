package org.hulk.hulksender;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Typeface;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class SenderService extends Service {

    public static final String ACTION_START = "org.hulk.hulksender.ACTION_START";
    public static final String ACTION_STOP = "org.hulk.hulksender.ACTION_STOP";

    public static final String EXTRA_TOKENS = "tokens";
    public static final String EXTRA_CHANNELS = "channels";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_COOLDOWN_MIN = "cooldown_min";
    public static final String EXTRA_COOLDOWN_MAX = "cooldown_max";
    public static final String EXTRA_COUNT = "count";

    private static final String DISCORD_API_BASE = "https://discord.com/api/v10";
    private static final String CHANNEL_ID = "hulk_sender_bg";
    private static final int NOTIF_ID = 1001;

    public static final int C_GREEN = 0xFF4ADE80;
    public static final int C_LIME = 0xFFA3E635;
    public static final int C_CYAN = 0xFF22D3EE;
    public static final int C_BLUE = 0xFF38BDF8;
    public static final int C_GOLD = 0xFFFACC15;
    public static final int C_PINK = 0xFFF472B6;
    public static final int C_ORANGE = 0xFFFB923C;
    public static final int C_RED = 0xFFEF4444;
    public static final int C_MUTED = 0xFF94A3B8;
    public static final int C_WHITE = 0xFFF8FAFC;

    public interface StatusListener {
        void onLogUpdated();
        void onRunningChanged(boolean running);
    }

    private static final Object LOG_LOCK = new Object();
    private static final SpannableStringBuilder SHARED_LOG = new SpannableStringBuilder();
    private static volatile StatusListener listener;
    private static volatile boolean running = false;
    private static volatile SenderService activeInstance;

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final Object stopLock = new Object();
    private final AtomicInteger totalSent = new AtomicInteger(0);
    private PowerManager.WakeLock wakeLock;
    private Thread masterThread;

    public static boolean isRunning() {
        return running;
    }

    public static void setListener(StatusListener l) {
        listener = l;
    }

    public static CharSequence getLogSnapshot() {
        synchronized (LOG_LOCK) {
            return new SpannableStringBuilder(SHARED_LOG);
        }
    }

    public static void clearLogs() {
        synchronized (LOG_LOCK) {
            SHARED_LOG.clear();
        }
        StatusListener l = listener;
        if (l != null) {
            l.onLogUpdated();
        }
    }

    public static void appendLog(String text, int color, boolean bold) {
        synchronized (LOG_LOCK) {
            int start = SHARED_LOG.length();
            SHARED_LOG.append(text);
            SHARED_LOG.setSpan(new ForegroundColorSpan(color), start, SHARED_LOG.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (bold) {
                SHARED_LOG.setSpan(new StyleSpan(Typeface.BOLD), start, SHARED_LOG.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (SHARED_LOG.length() > 16000) {
                SHARED_LOG.delete(0, SHARED_LOG.length() - 12000);
            }
        }
        StatusListener l = listener;
        if (l != null) {
            l.onLogUpdated();
        }
    }

    public static void requestStop(Context ctx) {
        SenderService inst = activeInstance;
        if (inst != null) {
            inst.triggerStop();
        } else if (running) {
            Intent stopIntent = new Intent(ctx, SenderService.class);
            stopIntent.setAction(ACTION_STOP);
            ctx.startService(stopIntent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            triggerStop();
            return START_NOT_STICKY;
        }

        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (running && masterThread != null && masterThread.isAlive()) {
            return START_NOT_STICKY;
        }

        ArrayList<String> tokens = intent.getStringArrayListExtra(EXTRA_TOKENS);
        ArrayList<String> channelIds = intent.getStringArrayListExtra(EXTRA_CHANNELS);
        String msgText = intent.getStringExtra(EXTRA_MESSAGE);
        double cMin = intent.getDoubleExtra(EXTRA_COOLDOWN_MIN, 5.0);
        double cMax = intent.getDoubleExtra(EXTRA_COOLDOWN_MAX, 5.0);
        int msgCount = intent.getIntExtra(EXTRA_COUNT, 0);

        if (tokens == null || tokens.isEmpty() || channelIds == null || channelIds.isEmpty() || msgText == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notif = buildNotification("Starting " + tokens.size() + " account(s)...");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        acquireWakeLock();
        stopRequested.set(false);
        totalSent.set(0);
        setRunning(true);

        masterThread = new Thread(() -> runAllTokens(tokens, channelIds, msgText, cMin, cMax, msgCount));
        masterThread.start();

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        triggerStop();
        releaseWakeLock();
        if (activeInstance == this) {
            activeInstance = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void triggerStop() {
        if (!stopRequested.getAndSet(true)) {
            appendLog("[Stop] ", C_ORANGE, true);
            appendLog("Stopping background workers...\n", C_WHITE, false);
            updateNotification("Stopping...");
        }
        synchronized (stopLock) {
            stopLock.notifyAll();
        }
    }

    private void setRunning(boolean state) {
        running = state;
        StatusListener l = listener;
        if (l != null) {
            l.onRunningChanged(state);
        }
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HulkSender::BgWakeLock");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "HULK Background Sender",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Keeps message sending active in the background");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String statusText) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = (Build.VERSION.SDK_INT >= 23)
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent stopIntent = new Intent(this, SenderService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags);

        Notification.Builder builder = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        builder.setContentTitle("HULK Sender (Running)")
                .setContentText(statusText)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentPi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "STOP", stopPi).build());

        return builder.build();
    }

    private void updateNotification(String statusText) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(statusText));
            }
        } catch (Exception ignored) {
        }
    }

    private boolean waitWithStop(long millis) {
        if (millis <= 0) {
            return stopRequested.get();
        }
        long deadline = System.currentTimeMillis() + millis;
        synchronized (stopLock) {
            while (!stopRequested.get()) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                try {
                    stopLock.wait(remaining);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
        return stopRequested.get();
    }

    private void runAllTokens(List<String> tokens, List<String> channelIds, String msgText,
                              double cMin, double cMax, int msgCount) {
        Random rng = new Random();
        List<Thread> workers = new ArrayList<>();
        try {
            for (int i = 0; i < tokens.size(); i++) {
                if (stopRequested.get()) {
                    break;
                }
                if (i > 0) {
                    long staggerMs = 2000L + (long) (rng.nextDouble() * 3000L);
                    if (waitWithStop(staggerMs)) {
                        break;
                    }
                }
                final int idx = i;
                final String tok = tokens.get(i);
                Thread t = new Thread(() -> runSingleToken(
                        tok, idx, tokens.size(), channelIds, msgText, cMin, cMax, msgCount));
                workers.add(t);
                t.start();
            }

            for (Thread t : workers) {
                try {
                    t.join();
                } catch (InterruptedException ignored) {
                }
            }
        } catch (Throwable t) {
            appendLog("[Crash Guard] " + t.getMessage() + "\n", C_RED, true);
        } finally {
            appendLog("\n==========================\n", C_CYAN, true);
            appendLog("   ★  ", C_GOLD, true);
            appendLog("DEV ", C_BLUE, true);
            appendLog("BY ", C_PINK, true);
            appendLog("HULK", C_GREEN, true);
            appendLog("  ★\n", C_GOLD, true);
            appendLog("==========================\n", C_CYAN, true);

            setRunning(false);
            releaseWakeLock();
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            stopSelf();
        }
    }

    private void runSingleToken(String token, int index, int totalBots, List<String> channelIds,
                                String msgText, double cMin, double cMax, int msgCount) {
        Random rng = new Random();
        HttpResult me;
        try {
            me = httpJson("GET", DISCORD_API_BASE + "/users/@me", token, null);
        } catch (Exception e) {
            appendLog("[Login Error] ", C_RED, true);
            appendLog("Token Index " + index + " network error: " + e.getMessage() + "\n", C_WHITE, false);
            return;
        }

        if (me.status == 401) {
            appendLog("[Login Error] ", C_RED, true);
            appendLog("Token Index " + index + " is invalid.\n", C_WHITE, false);
            return;
        }
        if (me.status != 200) {
            appendLog("[Login Error] ", C_RED, true);
            appendLog("Token Index " + index + " failed (HTTP " + me.status + ").\n", C_WHITE, false);
            return;
        }

        String username = "Bot-" + index;
        try {
            if (me.body != null && me.body.has("username")) {
                username = me.body.getString("username");
            }
        } catch (Exception ignored) {
        }

        appendLog("[" + username + "] ", C_GREEN, true);
        appendLog("Logged in successfully. (Index: " + index + ")\n", C_LIME, false);

        int sent = 0;
        int channelIdx = 0;
        int consecutiveFailures = 0;
        String limitLabel = (msgCount == 0) ? "unlimited" : String.valueOf(msgCount);
        String preview = msgText.length() > 28 ? msgText.substring(0, 28) : msgText;

        while (!stopRequested.get() && (msgCount == 0 || sent < msgCount)) {
            String cid = channelIds.get(channelIdx % channelIds.size());
            channelIdx++;

            try {
                JSONObject payload = new JSONObject();
                payload.put("content", msgText);
                HttpResult res = httpJson(
                        "POST", DISCORD_API_BASE + "/channels/" + cid + "/messages", token, payload.toString());

                if (res.status == 200 || res.status == 201) {
                    sent++;
                    consecutiveFailures = 0;
                    int allTotal = totalSent.incrementAndGet();
                    updateNotification("Sent " + allTotal + " message(s) • " + totalBots + " bot(s) active");

                    appendLog("[" + username + "] ", C_CYAN, false);
                    appendLog("Sent (" + sent + "/" + limitLabel + ") ", C_GREEN, false);
                    appendLog("to ", C_MUTED, false);
                    appendLog(cid, C_GOLD, false);
                    appendLog(": " + preview + "\n", C_WHITE, false);
                } else if (res.status == 429) {
                    consecutiveFailures++;
                    double retryAfter = 5.0;
                    if (res.body != null && res.body.has("retry_after")) {
                        retryAfter = res.body.optDouble("retry_after", 5.0);
                    }
                    appendLog("[" + username + "] ", C_GOLD, false);
                    appendLog(String.format("Rate limited in %s. Waiting %.1fs...\n", cid, retryAfter), C_WHITE, false);
                    if (waitWithStop((long) (retryAfter * 1000.0))) {
                        break;
                    }
                    continue;
                } else {
                    consecutiveFailures++;
                    appendLog("[" + username + "] ", C_RED, false);
                    appendLog("Send error in " + cid + ": HTTP " + res.status + "\n", C_WHITE, false);
                }
            } catch (Exception e) {
                consecutiveFailures++;
                appendLog("[" + username + "] ", C_RED, false);
                appendLog("Network error in " + cid + ": " + e.getMessage() + "\n", C_WHITE, false);
            }

            if (msgCount > 0 && sent >= msgCount) {
                break;
            }

            if (consecutiveFailures >= channelIds.size()) {
                appendLog("[" + username + "] ", C_GOLD, false);
                appendLog("All target channels failed; pausing 30s...\n", C_WHITE, false);
                consecutiveFailures = 0;
                if (waitWithStop(30000L)) {
                    break;
                }
                continue;
            }

            double delaySec = (cMin == cMax) ? cMin : cMin + rng.nextDouble() * (cMax - cMin);
            if (delaySec > 0 && waitWithStop((long) (delaySec * 1000.0))) {
                break;
            }
        }

        appendLog("[" + username + "] Finished sending " + sent + " message(s).\n", C_GREEN, true);
    }

    private static class HttpResult {
        final int status;
        final JSONObject body;

        HttpResult(int status, JSONObject body) {
            this.status = status;
            this.body = body;
        }
    }

    private HttpResult httpJson(String method, String urlStr, String token, String jsonBody) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", token);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36");

            if (jsonBody != null) {
                conn.setDoOutput(true);
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            JSONObject obj = null;
            String raw = sb.toString().trim();
            if (raw.startsWith("{")) {
                try {
                    obj = new JSONObject(raw);
                } catch (Exception ignored) {
                }
            }
            return new HttpResult(code, obj);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
