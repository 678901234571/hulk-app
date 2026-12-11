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
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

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
    private static final String DISCORD_GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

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
    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build();
    private final String superPropertiesB64 = buildSuperPropertiesBase64();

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

    private static JSONObject buildClientProperties() {
        JSONObject props = new JSONObject();
        try {
            props.put("os", "Windows");
            props.put("browser", "Chrome");
            props.put("device", "");
            props.put("system_locale", "en-US");
            props.put("browser_user_agent", USER_AGENT);
            props.put("browser_version", "126.0.0.0");
            props.put("os_version", "10");
            props.put("referrer", "");
            props.put("referring_domain", "");
            props.put("referrer_current", "");
            props.put("referring_domain_current", "");
            props.put("release_channel", "stable");
            props.put("client_build_number", 304285);
            props.put("client_event_source", JSONObject.NULL);
        } catch (Exception ignored) {
        }
        return props;
    }

    private static String buildSuperPropertiesBase64() {
        byte[] raw = buildClientProperties().toString().getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(raw, Base64.NO_WRAP);
    }

    private static String generateNonce() {
        long discordEpochMs = System.currentTimeMillis() - 1420070400000L;
        long snowflake = (discordEpochMs << 22) | (new Random().nextInt(4096) & 0xFFFL);
        return Long.toUnsignedString(snowflake);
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

        Notification notif = buildNotification("Connecting " + tokens.size() + " account(s)...");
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

    private static class GatewaySession {
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicBoolean authFailed = new AtomicBoolean(false);
        final AtomicReference<String> username = new AtomicReference<>(null);
        final AtomicReference<String> errorMsg = new AtomicReference<>(null);
        final AtomicReference<Object> lastSeq = new AtomicReference<>(JSONObject.NULL);
        final CountDownLatch readyLatch = new CountDownLatch(1);
        volatile WebSocket ws;
        volatile Thread heartbeatThread;

        void close() {
            closed.set(true);
            Thread hb = heartbeatThread;
            if (hb != null) {
                hb.interrupt();
            }
            WebSocket socket = ws;
            if (socket != null) {
                try {
                    socket.close(1000, "done");
                } catch (Exception ignored) {
                }
            }
        }
    }

    private GatewaySession connectGateway(String token, int index) {
        GatewaySession session = new GatewaySession();
        Request wsReq = new Request.Builder()
                .url(DISCORD_GATEWAY_URL)
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://discord.com")
                .build();

        session.ws = httpClient.newWebSocket(wsReq, new WebSocketListener() {
            @Override
            public void onMessage(WebSocket webSocket, String text) {
                try {
                    JSONObject pkt = new JSONObject(text);
                    int op = pkt.optInt("op", -1);
                    if (!pkt.isNull("s")) {
                        session.lastSeq.set(pkt.get("s"));
                    }

                    if (op == 10) {
                        long intervalMs = pkt.getJSONObject("d").optLong("heartbeat_interval", 41250L);
                        startHeartbeat(session, webSocket, intervalMs);
                        sendIdentify(webSocket, token);
                    } else if (op == 1) {
                        sendHeartbeat(webSocket, session.lastSeq.get());
                    } else if (op == 0) {
                        String evt = pkt.optString("t", "");
                        if ("READY".equals(evt)) {
                            JSONObject user = pkt.getJSONObject("d").optJSONObject("user");
                            if (user != null) {
                                session.username.set(user.optString("username", "Bot-" + index));
                            }
                            session.readyLatch.countDown();
                        }
                    } else if (op == 9) {
                        session.errorMsg.set("Gateway invalid session (op 9)");
                        session.readyLatch.countDown();
                    }
                } catch (Exception e) {
                    session.errorMsg.set(e.getMessage());
                    session.readyLatch.countDown();
                }
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                if (code == 4004) {
                    session.authFailed.set(true);
                    session.errorMsg.set("Token is invalid (Gateway 4004)");
                }
                session.readyLatch.countDown();
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                session.errorMsg.set("Gateway error: " + t.getMessage());
                session.readyLatch.countDown();
            }
        });
        return session;
    }

    private void startHeartbeat(GatewaySession session, WebSocket ws, long intervalMs) {
        Thread hb = new Thread(() -> {
            try {
                long initialDelay = Math.max(500L, (long) (intervalMs * (0.2 + Math.random() * 0.5)));
                Thread.sleep(initialDelay);
                while (!session.closed.get() && !stopRequested.get()) {
                    sendHeartbeat(ws, session.lastSeq.get());
                    Thread.sleep(intervalMs);
                }
            } catch (InterruptedException ignored) {
            }
        });
        hb.setDaemon(true);
        session.heartbeatThread = hb;
        hb.start();
    }

    private void sendHeartbeat(WebSocket ws, Object seq) {
        try {
            JSONObject hb = new JSONObject();
            hb.put("op", 1);
            hb.put("d", seq == null ? JSONObject.NULL : seq);
            ws.send(hb.toString());
        } catch (Exception ignored) {
        }
    }

    private void sendIdentify(WebSocket ws, String token) {
        try {
            JSONObject presence = new JSONObject();
            presence.put("status", "online");
            presence.put("since", 0);
            presence.put("activities", new JSONArray());
            presence.put("afk", false);

            JSONObject d = new JSONObject();
            d.put("token", token);
            d.put("capabilities", 16381);
            d.put("properties", buildClientProperties());
            d.put("presence", presence);
            d.put("compress", false);

            JSONObject payload = new JSONObject();
            payload.put("op", 2);
            payload.put("d", d);
            ws.send(payload.toString());
        } catch (Exception ignored) {
        }
    }

    private void runSingleToken(String token, int index, int totalBots, List<String> channelIds,
                                String msgText, double cMin, double cMax, int msgCount) {
        Random rng = new Random();
        GatewaySession gw = connectGateway(token, index);
        try {
            boolean gotReady = false;
            try {
                gotReady = gw.readyLatch.await(15, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }

            if (gw.authFailed.get()) {
                appendLog("[Login Error] ", C_RED, true);
                appendLog("Token Index " + index + " is invalid (Gateway 4004).\n", C_WHITE, false);
                return;
            }
            if (!gotReady || gw.username.get() == null) {
                String err = gw.errorMsg.get();
                appendLog("[Login Error] ", C_RED, true);
                appendLog("Token Index " + index + " failed to connect" + (err != null ? ": " + err : "") + "\n",
                        C_WHITE, false);
                return;
            }

            String username = gw.username.get();
            appendLog("[" + username + "] ", C_GREEN, true);
            appendLog("Gateway connected. (Index: " + index + ")\n", C_LIME, false);

            int sent = 0;
            int channelIdx = 0;
            int consecutiveFailures = 0;
            String limitLabel = (msgCount == 0) ? "unlimited" : String.valueOf(msgCount);
            String preview = msgText.length() > 28 ? msgText.substring(0, 28) : msgText;

            while (!stopRequested.get() && (msgCount == 0 || sent < msgCount)) {
                String cid = channelIds.get(channelIdx % channelIds.size());
                channelIdx++;

                try {
                    SendResult res = sendMessageRest(cid, token, msgText);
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

                        if (msgCount > 0 && sent >= msgCount) {
                            break;
                        }

                        double delaySec = (cMin == cMax) ? cMin : cMin + rng.nextDouble() * (cMax - cMin);
                        double bucketWait = (res.rateLimitWaitSec > 0) ? (res.rateLimitWaitSec + 0.5) : 0.0;
                        double waitNeeded = Math.max(delaySec, bucketWait);
                        if (waitNeeded > 0 && waitWithStop((long) (waitNeeded * 1000.0))) {
                            break;
                        }
                        continue;
                    } else if (res.status == 429) {
                        double waitSec = Math.max(res.retryAfterSec, 1.0) + 0.6;
                        appendLog("[" + username + "] ", C_GOLD, false);
                        appendLog(String.format("Rate limited in %s. Waiting %.1fs...\n", cid, waitSec),
                                C_WHITE, false);
                        if (waitWithStop((long) (waitSec * 1000.0))) {
                            break;
                        }
                        continue;
                    } else if (res.status == 401) {
                        appendLog("[" + username + "] ", C_RED, true);
                        appendLog("Token rejected/locked by Discord (HTTP 401). Stopping this account.\n",
                                C_WHITE, false);
                        break;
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
        } finally {
            gw.close();
        }
    }

    private static class SendResult {
        final int status;
        final double retryAfterSec;
        final double rateLimitWaitSec;

        SendResult(int status, double retryAfterSec, double rateLimitWaitSec) {
            this.status = status;
            this.retryAfterSec = retryAfterSec;
            this.rateLimitWaitSec = rateLimitWaitSec;
        }
    }

    private SendResult sendMessageRest(String channelId, String token, String msgText) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("content", msgText);
        payload.put("nonce", generateNonce());
        payload.put("tts", false);
        payload.put("flags", 0);

        Request req = new Request.Builder()
                .url(DISCORD_API_BASE + "/channels/" + channelId + "/messages")
                .post(RequestBody.create(payload.toString(), JSON_MEDIA))
                .header("Authorization", token)
                .header("User-Agent", USER_AGENT)
                .header("X-Super-Properties", superPropertiesB64)
                .header("X-Discord-Locale", "en-US")
                .header("X-Discord-Timezone", "UTC")
                .header("Origin", "https://discord.com")
                .header("Referer", "https://discord.com/channels/@me")
                .build();

        try (Response resp = httpClient.newCall(req).execute()) {
            int code = resp.code();
            String raw = resp.body() != null ? resp.body().string() : "";

            double retryAfter = 5.0;
            if (code == 429 && raw.trim().startsWith("{")) {
                try {
                    retryAfter = new JSONObject(raw).optDouble("retry_after", 5.0);
                } catch (Exception ignored) {
                }
            }

            double bucketWait = 0.0;
            String remaining = resp.header("X-RateLimit-Remaining");
            String resetAfter = resp.header("X-RateLimit-Reset-After");
            if ("0".equals(remaining) && resetAfter != null) {
                try {
                    bucketWait = Double.parseDouble(resetAfter);
                } catch (NumberFormatException ignored) {
                }
            }
            return new SendResult(code, retryAfter, bucketWait);
        }
    }
}
