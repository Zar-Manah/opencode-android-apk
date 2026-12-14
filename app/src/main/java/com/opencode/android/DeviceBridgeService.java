package com.opencode.android;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.system.Os;
import android.util.Log;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** OpenCode: Authenticated local device & Personal Assistant bridge at 127.0.0.1:4399 for `pc` CLI and Rune UI. */
public class DeviceBridgeService {

    private static final String TAG = "DeviceBridge";
    private static final int PORT = 4399;
    private static final int MAX_HEADER_BYTES = 16384;

    private static volatile ServerSocket server;
    private static final ExecutorService pool = Executors.newCachedThreadPool();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Object REM_LOCK = new Object();
    private static final Object TTS_LOCK = new Object();
    private static volatile Context appContext;
    private static volatile String bridgeToken;
    private static volatile TextToSpeech ttsEngine;
    private static volatile boolean ttsReady;

    static synchronized String getToken(Context c) {
        if (bridgeToken == null) {
            byte[] rnd = new byte[32];
            new SecureRandom().nextBytes(rnd);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : rnd) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            bridgeToken = hex.toString();
        }
        if (c != null) {
            try {
                File home = new File(c.getFilesDir(), "server-home");
                if (!home.exists()) home.mkdirs();
                File tokFile = new File(home, ".bridge-token");
                try (FileOutputStream out = new FileOutputStream(tokFile)) {
                    out.write(bridgeToken.getBytes(StandardCharsets.UTF_8));
                }
                Os.chmod(tokFile.getAbsolutePath(), 0600);
            } catch (Exception ignored) {}
        }
        return bridgeToken;
    }

    static boolean isOn() {
        return server != null && !server.isClosed();
    }

    public static synchronized void startBridge(Context c) {
        if (c != null && appContext == null) {
            appContext = c.getApplicationContext();
        }
        getToken(appContext != null ? appContext : c);
        if (appContext != null) {
            pool.execute(() -> reschedulePendingReminders(appContext));
        }
        if (server != null && !server.isClosed()) return;
        Thread t = new Thread(DeviceBridgeService::serve, "OpenCode-Bridge");
        t.setDaemon(true);
        t.start();
    }

    public static synchronized void stopBridge() {
        stopSpeaking();
        synchronized (TTS_LOCK) {
            if (ttsEngine != null) {
                try { ttsEngine.shutdown(); } catch (Exception ignored) {}
                ttsEngine = null;
                ttsReady = false;
            }
        }
        if (server != null) {
            try {
                server.close();
            } catch (Exception ignored) {}
            server = null;
        }
    }

    private static Context getCtx() {
        if (appContext == null) throw new RuntimeException("Bridge context not ready");
        return appContext;
    }

    private static void serve() {
        try {
            if (server != null && !server.isClosed()) return;
            server = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
            Log.i(TAG, "Bridge server started on 127.0.0.1:" + PORT);
            while (server != null && !server.isClosed()) {
                final Socket s = server.accept();
                pool.execute(() -> handle(s));
            }
        } catch (Exception e) {
            if (server != null) {
                Log.e(TAG, "Bridge server stopped", e);
            }
        }
    }

    private static boolean isAuthorized(String supplied) {
        if (supplied == null || bridgeToken == null) return false;
        return MessageDigest.isEqual(
            supplied.trim().getBytes(StandardCharsets.UTF_8),
            bridgeToken.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(5000);
            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();

            ByteArrayOutputStream hdrBuf = new ByteArrayOutputStream();
            byte[] win = new byte[4];
            int total = 0;
            int b;
            while (total < MAX_HEADER_BYTES && (b = in.read()) != -1) {
                hdrBuf.write(b);
                total++;
                win[0] = win[1];
                win[1] = win[2];
                win[2] = win[3];
                win[3] = (byte) b;
                if (total >= 4 && win[0] == '\r' && win[1] == '\n' && win[2] == '\r' && win[3] == '\n') {
                    break;
                }
            }
            if (total == 0) return;

            String req = new String(hdrBuf.toByteArray(), StandardCharsets.UTF_8);
            String[] lines = req.split("\r\n");
            if (lines.length == 0) return;
            String[] parts = lines[0].split(" ");
            if (parts.length < 2) return;

            String tokenHdr = null;
            for (int i = 1; i < lines.length; i++) {
                int col = lines[i].indexOf(':');
                if (col > 0) {
                    String name = lines[i].substring(0, col).trim();
                    if ("X-Bridge-Token".equalsIgnoreCase(name)) {
                        tokenHdr = lines[i].substring(col + 1).trim();
                        break;
                    }
                }
            }

            if (!isAuthorized(tokenHdr)) {
                byte[] denied = err("unauthorized: missing or invalid X-Bridge-Token");
                writeResponse(out, 403, "application/json", denied);
                return;
            }

            String path = parts[1];
            String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            Map<String, String> q = query(path);
            byte[] body;
            String type = "application/json";
            int code = 200;

            try {
                switch (route) {
                    case "/ping": {
                        body = new JSONObject()
                            .put("ok", true)
                            .put("status", "ready")
                            .put("version", BuildConfig.VERSION_NAME)
                            .put("engine", "2.5.1")
                            .put("screenCapture", true)
                            .put("assistant", true)
                            .toString().getBytes(StandardCharsets.UTF_8);
                        break;
                    }
                    case "/open":
                        open(str(q, "p"));
                        body = ok("open");
                        break;
                    case "/notify":
                        notify(str(q, "m"), str(q, "t"));
                        body = ok("notify");
                        break;
                    case "/install":
                        install(str(q, "p"));
                        body = installResult().getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/shell":
                        body = shell(str(q, "c")).getBytes(StandardCharsets.UTF_8);
                        type = "text/plain";
                        break;
                    case "/list":
                        body = apps(str(q, "f")).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/shot":
                        body = shot();
                        if (body.length == 0) {
                            code = 501;
                            body = err("screen capture cancelled or unavailable");
                        } else {
                            type = "image/png";
                        }
                        break;
                    case "/remind":
                        body = handleRemind(q).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/alarm":
                        body = handleAlarm(q).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/timer":
                        body = handleTimer(q).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/calendar":
                        body = handleCalendar(q).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/dial":
                        dialPhone(str(q, "n"));
                        body = ok("dial");
                        break;
                    case "/sms":
                        composeSms(str(q, "n"), str(q, "m"));
                        body = ok("sms");
                        break;
                    case "/mail":
                        composeMail(str(q, "to"), str(q, "s"), str(q, "b"));
                        body = ok("mail");
                        break;
                    case "/map":
                        openMap(str(q, "q"));
                        body = ok("map");
                        break;
                    case "/share":
                        shareText(str(q, "t"), str(q, "s"));
                        body = ok("share");
                        break;
                    case "/search":
                        webSearch(str(q, "q"));
                        body = ok("search");
                        break;
                    case "/speak":
                        body = handleSpeak(str(q, "m"), str(q, "lang")).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/media":
                        body = handleMedia(str(q, "a")).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/clip":
                        body = handleClipboard(q).getBytes(StandardCharsets.UTF_8);
                        break;
                    case "/status":
                        body = getStatusJson(getCtx()).getBytes(StandardCharsets.UTF_8);
                        break;
                    default:
                        code = 404;
                        body = err("unknown route");
                        break;
                }
            } catch (Exception e) {
                code = 500;
                body = err(e.getMessage());
            }
            writeResponse(out, code, type, body);
        } catch (Exception ignored) {}
    }

    private static void writeResponse(OutputStream out, int code, String type, byte[] body) throws Exception {
        String status;
        switch (code) {
            case 200: status = "OK"; break;
            case 400: status = "Bad Request"; break;
            case 403: status = "Forbidden"; break;
            case 404: status = "Not Found"; break;
            case 500: status = "Internal Server Error"; break;
            case 501: status = "Not Implemented"; break;
            default: status = "Error"; break;
        }
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static byte[] ok(String s) {
        try {
            return new JSONObject().put("ok", true).put("r", s).toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static byte[] err(String s) {
        try {
            return new JSONObject().put("ok", false).put("error", s != null ? s : "unknown error")
                .toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"error\"}".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> query(String path) {
        Map<String, String> m = new HashMap<>();
        int i = path.indexOf('?');
        if (i < 0) return m;
        for (String kv : path.substring(i + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0) {
                try {
                    m.put(kv.substring(0, e), URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
                } catch (Exception ignored) {}
            }
        }
        return m;
    }

    private static int num(Map<String, String> q, String k) { return num(q, k, 0); }

    private static int num(Map<String, String> q, String k, int d) {
        try { return Integer.parseInt(q.get(k)); } catch (Exception e) { return d; }
    }

    private static String str(Map<String, String> q, String k) {
        String v = q.get(k);
        return v == null ? "" : v;
    }

    private static void open(String p) {
        if (p == null || p.isEmpty()) throw new RuntimeException("missing package or URL");
        Context ctx = getCtx();
        Intent i;
        if (p.startsWith("http://") || p.startsWith("https://") || p.contains("://")) {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(p));
        } else {
            i = ctx.getPackageManager().getLaunchIntentForPackage(p);
            if (i == null) throw new RuntimeException("no launchable app " + p);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    private static String shell(String cmd) {
        if (cmd == null || cmd.isEmpty()) return "(empty)";
        try {
            Process p = new ProcessBuilder("/system/bin/sh", "-c", cmd)
                .redirectErrorStream(true).start();
            InputStream in = p.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) != -1 && total < 200000) {
                o.write(buf, 0, n);
                total += n;
            }
            boolean done = CompatUtils.waitForProcess(p, 120000L);
            if (!done) {
                CompatUtils.destroyForciblyCompat(p);
                return "(timeout)\n" + o.toString("UTF-8");
            }
            return "exit=" + p.exitValue() + "\n" + o.toString("UTF-8");
        } catch (Exception e) {
            return "(error: " + e.getMessage() + ")";
        }
    }

    private static void install(String apkPath) {
        Context ctx = getCtx();
        File apk = new File(apkPath);
        if (!apk.exists()) throw new RuntimeException("no apk found at " + apkPath);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!ctx.getPackageManager().canRequestPackageInstalls()) {
                Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + ctx.getPackageName()));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                throw new RuntimeException("REQUEST_INSTALL_PACKAGES permission not granted. Opened Settings.");
            }
        }

        File res = new File(ctx.getFilesDir(), "server-home/last-install.txt");
        try {
            if (res.exists()) res.delete();
        } catch (Exception ignored) {}

        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            } catch (Throwable ignored) {}
        }

        PackageInstaller.Session s = null;
        try {
            int id = pi.createSession(params);
            s = pi.openSession(id);
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = s.openWrite("apk", 0, apk.length())) {
                byte[] buf = new byte[262144];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                s.fsync(out);
            }

            Intent intent = new Intent(ctx, InstallResultReceiver.class);
            intent.setAction("com.opencode.android.ACTION_INSTALL_COMMIT");
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= android.app.PendingIntent.FLAG_MUTABLE;
            }
            android.app.PendingIntent pi2 = android.app.PendingIntent.getBroadcast(ctx, id, intent, flags);
            s.commit(pi2.getIntentSender());
            s.close();
            s = null;
            Log.i(TAG, "Install session " + id + " committed for " + apkPath);
        } catch (Exception e) {
            if (s != null) {
                try { s.abandon(); } catch (Exception ignored) {}
            }
            Log.e(TAG, "PackageInstaller session error: " + e.getMessage(), e);
            throw new RuntimeException("install: " + e.getMessage());
        }
    }

    private static String installResult() {
        Context ctx = getCtx();
        try {
            File res = new File(ctx.getFilesDir(), "server-home/last-install.txt");
            long t = System.currentTimeMillis();
            while (!res.exists() && System.currentTimeMillis() - t < 120000) {
                Thread.sleep(500);
            }
            if (!res.exists()) {
                return "{\"ok\":false,\"error\":\"install-timeout\"}";
            }
            byte[] rawBytes = CompatUtils.readFileBytes(res);
            String raw = new String(rawBytes, StandardCharsets.UTF_8).trim();

            int status = -999;
            String pkg = null;
            String msg = null;
            for (String part : raw.split(" ")) {
                if (part.startsWith("status=")) {
                    try { status = Integer.parseInt(part.substring(7)); } catch (Exception ignored) {}
                } else if (part.startsWith("pkg=")) {
                    pkg = part.substring(4);
                } else if (part.startsWith("msg=")) {
                    msg = part.substring(4);
                }
            }
            boolean ok = (status == 0);
            JSONObject json = new JSONObject();
            json.put("ok", ok);
            json.put("status", status);
            if (pkg != null && !pkg.isEmpty()) json.put("pkg", pkg);
            if (msg != null && !msg.isEmpty()) json.put("msg", msg);
            return json.toString();
        } catch (Exception e) {
            return new String(err(e.getMessage()), StandardCharsets.UTF_8);
        }
    }

    private static void notify(String msg, String title) {
        Context ctx = getCtx();
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String ch = "pc";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(ch, "OpenCode Alerts",
                NotificationManager.IMPORTANCE_DEFAULT));
        }
        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? new Notification.Builder(ctx, ch) : new Notification.Builder(ctx);
        b.setContentText(msg).setSmallIcon(android.R.drawable.ic_dialog_info);
        if (title != null && !title.isEmpty()) b.setContentTitle(title);
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
    }

    private static String apps(String filter) {
        Context ctx = getCtx();
        PackageManager pm = ctx.getPackageManager();
        JSONArray arr = new JSONArray();
        List<ApplicationInfo> list = pm.getInstalledApplications(PackageManager.GET_META_DATA);
        for (ApplicationInfo a : list) {
            String label = String.valueOf(pm.getApplicationLabel(a));
            if (filter != null && !filter.isEmpty()
                && !a.packageName.contains(filter) && !label.contains(filter)) continue;
            try {
                arr.put(new JSONObject().put("pkg", a.packageName).put("label", label));
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    private static byte[] shot() {
        Context ctx = getCtx();
        try {
            byte[] png = ScreenCaptureService.capturePng(ctx);
            return png != null ? png : new byte[0];
        } catch (Exception ignored) {
            return new byte[0];
        }
    }

    // ==================== Personal Assistant (Play-Protect-Clean Native Intents & Local Reminders) ====================

    private static File remindersFile(Context ctx) {
        File cfg = new File(ctx.getFilesDir(), "server-home/.config/opencode");
        if (!cfg.exists()) cfg.mkdirs();
        return new File(cfg, "reminders.json");
    }

    private static JSONArray loadRemindersLocked(Context ctx) {
        try {
            File f = remindersFile(ctx);
            if (!f.exists()) return new JSONArray();
            String raw = new String(CompatUtils.readFileBytes(f), StandardCharsets.UTF_8).trim();
            if (raw.startsWith("[")) return new JSONArray(raw);
        } catch (Exception ignored) {}
        return new JSONArray();
    }

    private static void saveRemindersLocked(Context ctx, JSONArray arr) throws Exception {
        File f = remindersFile(ctx);
        File tmp = new File(f.getParentFile(), "reminders.json.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((arr.toString(2) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        tmp.renameTo(f);
    }

    private static int reminderNotifId(String id) {
        return 10000 + (Math.abs(id.hashCode()) % 50000);
    }

    private static PendingIntent reminderPendingIntent(Context ctx, String id, String title, String note, int flags) {
        Intent i = new Intent(ctx, ReminderReceiver.class)
            .setAction(ReminderReceiver.ACTION_FIRE)
            .putExtra(ReminderReceiver.EXTRA_ID, id)
            .putExtra(ReminderReceiver.EXTRA_TITLE, title)
            .putExtra(ReminderReceiver.EXTRA_NOTE, note)
            .putExtra(ReminderReceiver.EXTRA_NOTIF_ID, reminderNotifId(id));
        return PendingIntent.getBroadcast(ctx, Math.abs(id.hashCode()) & 0x7FFFFFFF, i, flags);
    }

    private static void scheduleReminderAlarm(Context ctx, String id, String title, String note, long triggerAtMs) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = reminderPendingIntent(
                ctx, id, title, note, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            // setAndAllowWhileIdle requires zero SCHEDULE_EXACT_ALARM special permission while surviving Doze cleanly
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAtMs, pi);
            }
        } catch (Exception e) {
            Log.w(TAG, "scheduleReminderAlarm failed", e);
        }
    }

    private static void cancelReminderAlarm(Context ctx, String id) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = reminderPendingIntent(
                ctx, id, "", "", PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        } catch (Exception ignored) {}
    }

    static void reschedulePendingReminders(Context ctx) {
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        synchronized (REM_LOCK) {
            JSONArray arr = loadRemindersLocked(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r == null || r.optBoolean("done", false) || r.optBoolean("delivered", false)) continue;
                long at = r.optLong("triggerAtMs", 0);
                if (at > now - 60000L) {
                    scheduleReminderAlarm(
                        ctx,
                        r.optString("id"),
                        r.optString("title"),
                        r.optString("note"),
                        Math.max(now + 1500L, at)
                    );
                }
            }
        }
    }

    static JSONObject addReminder(Context ctx, String title, String note, long triggerAtMs) throws Exception {
        if (title == null || title.trim().isEmpty()) throw new IllegalArgumentException("missing reminder title");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.getNotificationChannel("reminders") == null) {
                    NotificationChannel chan = new NotificationChannel(
                        "reminders", ctx.getString(R.string.rem_channel_name), NotificationManager.IMPORTANCE_HIGH);
                    chan.enableVibration(true);
                    nm.createNotificationChannel(chan);
                }
            } catch (Exception ignored) {}
        }
        long now = System.currentTimeMillis();
        if (triggerAtMs <= now) triggerAtMs = now + 5000L;
        String id = "rem_" + now + "_" + (Math.abs(new SecureRandom().nextInt()) % 10000);
        JSONObject item = new JSONObject()
            .put("id", id)
            .put("title", title.trim())
            .put("note", note != null ? note.trim() : "")
            .put("createdAtMs", now)
            .put("triggerAtMs", triggerAtMs)
            .put("done", false)
            .put("delivered", false);
        synchronized (REM_LOCK) {
            JSONArray arr = loadRemindersLocked(ctx);
            arr.put(item);
            saveRemindersLocked(ctx, arr);
        }
        scheduleReminderAlarm(ctx, id, item.getString("title"), item.getString("note"), triggerAtMs);
        return item;
    }

    private static long parseDurationSeconds(String raw, long defaultSec) {
        if (raw == null) return defaultSec;
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.isEmpty()) return defaultSec;
        try {
            double mult = 1.0;
            if (s.endsWith("ms")) {
                double val = Double.parseDouble(s.substring(0, s.length() - 2).trim());
                return Math.max(1L, Math.round(val / 1000.0));
            }
            if (s.endsWith("sec") || s.endsWith("seg")) {
                s = s.substring(0, s.length() - 3).trim();
            } else if (s.endsWith("min")) {
                mult = 60.0;
                s = s.substring(0, s.length() - 3).trim();
            } else if (s.endsWith("hr")) {
                mult = 3600.0;
                s = s.substring(0, s.length() - 2).trim();
            } else if (s.endsWith("s")) {
                s = s.substring(0, s.length() - 1).trim();
            } else if (s.endsWith("m")) {
                mult = 60.0;
                s = s.substring(0, s.length() - 1).trim();
            } else if (s.endsWith("h")) {
                mult = 3600.0;
                s = s.substring(0, s.length() - 1).trim();
            } else if (s.endsWith("d")) {
                mult = 86400.0;
                s = s.substring(0, s.length() - 1).trim();
            }
            double v = Double.parseDouble(s);
            if (!Double.isFinite(v) || v <= 0) return defaultSec;
            return Math.max(1L, Math.round(v * mult));
        } catch (Exception ignored) {
            return defaultSec;
        }
    }

    static void markReminderDone(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return;
        cancelReminderAlarm(ctx, id);
        synchronized (REM_LOCK) {
            try {
                JSONArray arr = loadRemindersLocked(ctx);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null && id.equals(r.optString("id"))) {
                        r.put("done", true);
                        r.put("doneAtMs", System.currentTimeMillis());
                        saveRemindersLocked(ctx, arr);
                        return;
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    static void markReminderDelivered(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return;
        synchronized (REM_LOCK) {
            try {
                JSONArray arr = loadRemindersLocked(ctx);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null && id.equals(r.optString("id"))) {
                        r.put("delivered", true);
                        saveRemindersLocked(ctx, arr);
                        return;
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    static void snoozeReminder(Context ctx, String id, long delaySec) {
        if (ctx == null || id == null || id.isEmpty()) return;
        long nextAt = System.currentTimeMillis() + Math.max(60L, delaySec) * 1000L;
        synchronized (REM_LOCK) {
            try {
                JSONArray arr = loadRemindersLocked(ctx);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null && id.equals(r.optString("id"))) {
                        r.put("triggerAtMs", nextAt);
                        r.put("done", false);
                        r.put("delivered", false);
                        saveRemindersLocked(ctx, arr);
                        scheduleReminderAlarm(ctx, id, r.optString("title"), r.optString("note"), nextAt);
                        return;
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    static boolean deleteReminder(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return false;
        cancelReminderAlarm(ctx, id);
        synchronized (REM_LOCK) {
            try {
                JSONArray arr = loadRemindersLocked(ctx);
                JSONArray next = new JSONArray();
                boolean removed = false;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null && id.equals(r.optString("id"))) {
                        removed = true;
                        continue;
                    }
                    if (r != null) next.put(r);
                }
                if (removed) saveRemindersLocked(ctx, next);
                return removed;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    static JSONArray listReminders(Context ctx, boolean includeDone) {
        JSONArray out = new JSONArray();
        synchronized (REM_LOCK) {
            JSONArray arr = loadRemindersLocked(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r == null) continue;
                if (!includeDone && r.optBoolean("done", false)) continue;
                out.put(r);
            }
        }
        return out;
    }

    private static String handleRemind(Map<String, String> q) throws Exception {
        Context ctx = getCtx();
        String a = str(q, "a").toLowerCase(Locale.US);
        if (a.isEmpty()) a = "list";
        switch (a) {
            case "add": {
                String title = str(q, "t");
                String note = str(q, "n");
                long triggerAt = 0;
                String atStr = str(q, "at");
                if (!atStr.isEmpty()) {
                    try { triggerAt = Long.parseLong(atStr); } catch (Exception ignored) {}
                }
                if (triggerAt <= 0) {
                    long delaySec = 0;
                    String inStr = str(q, "in");
                    String minStr = str(q, "min");
                    if (!inStr.isEmpty()) delaySec = parseDurationSeconds(inStr, 60L);
                    else if (!minStr.isEmpty()) delaySec = parseDurationSeconds(minStr, 1L) * 60L;
                    if (delaySec <= 0) delaySec = 60L;
                    triggerAt = System.currentTimeMillis() + delaySec * 1000L;
                }
                JSONObject item = addReminder(ctx, title, note, triggerAt);
                return new JSONObject().put("ok", true).put("reminder", item).toString();
            }
            case "list":
            case "all": {
                JSONArray items = listReminders(ctx, "all".equals(a));
                return new JSONObject().put("ok", true).put("reminders", items).toString();
            }
            case "done": {
                markReminderDone(ctx, str(q, "id"));
                return new JSONObject().put("ok", true).put("done", str(q, "id")).toString();
            }
            case "snooze": {
                long sec = parseDurationSeconds(str(q, "in"), 600L);
                snoozeReminder(ctx, str(q, "id"), sec);
                return new JSONObject().put("ok", true).put("snoozed", str(q, "id")).toString();
            }
            case "del":
            case "delete": {
                boolean removed = deleteReminder(ctx, str(q, "id"));
                return new JSONObject().put("ok", removed).put("deleted", str(q, "id")).toString();
            }
            default:
                throw new IllegalArgumentException("unknown remind action: " + a);
        }
    }

    private static String handleAlarm(Map<String, String> q) throws Exception {
        Context ctx = getCtx();
        String hStr = str(q, "h");
        if (hStr.isEmpty()) {
            Intent show = new Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivitySafe(ctx, show, "Clock app not available");
            return new JSONObject().put("ok", true).put("action", "show_alarms").toString();
        }
        int hour = Integer.parseInt(hStr);
        int minute = num(q, "m", 0);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            throw new IllegalArgumentException("invalid hour/minute");
        }
        String msg = str(q, "msg");
        boolean skipUi = !"0".equals(str(q, "skip"));
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!msg.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, msg);
        startActivitySafe(ctx, i, "No Clock app supports setting alarms");
        return new JSONObject().put("ok", true).put("hour", hour).put("minute", minute).toString();
    }

    private static String handleTimer(Map<String, String> q) throws Exception {
        Context ctx = getCtx();
        String sRaw = str(q, "s");
        int sec = sRaw.isEmpty() ? 0 : (int) Math.min(Integer.MAX_VALUE, parseDurationSeconds(sRaw, 0L));
        if (sec <= 0) {
            Intent show = new Intent(AlarmClock.ACTION_SHOW_TIMERS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivitySafe(ctx, show, "Clock app not available");
            return new JSONObject().put("ok", true).put("action", "show_timers").toString();
        }
        String msg = str(q, "msg");
        boolean skipUi = !"0".equals(str(q, "skip"));
        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, sec)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!msg.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, msg);
        startActivitySafe(ctx, i, "No Clock app supports setting timers");
        return new JSONObject().put("ok", true).put("seconds", sec).toString();
    }

    private static String handleCalendar(Map<String, String> q) throws Exception {
        Context ctx = getCtx();
        String title = str(q, "t");
        if (title.isEmpty()) throw new IllegalArgumentException("missing calendar title");
        long now = System.currentTimeMillis();
        long startMs = now + 3600_000L;
        String sStr = str(q, "start");
        if (!sStr.isEmpty()) startMs = Long.parseLong(sStr);
        long endMs = startMs + 3600_000L;
        String eStr = str(q, "end");
        if (!eStr.isEmpty()) endMs = Long.parseLong(eStr);
        Intent i = new Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String desc = str(q, "desc");
        String loc = str(q, "loc");
        if (!desc.isEmpty()) i.putExtra(CalendarContract.Events.DESCRIPTION, desc);
        if (!loc.isEmpty()) i.putExtra(CalendarContract.Events.EVENT_LOCATION, loc);
        if ("1".equals(str(q, "allday"))) i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true);
        startActivitySafe(ctx, i, "No Calendar app available");
        return new JSONObject().put("ok", true).put("title", title).toString();
    }

    private static void dialPhone(String number) {
        if (number == null || number.trim().isEmpty()) throw new IllegalArgumentException("missing phone number");
        Context ctx = getCtx();
        Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number.trim())))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySafe(ctx, i, "No dialer app available");
    }

    private static void composeSms(String number, String body) {
        if (number == null || number.trim().isEmpty()) throw new IllegalArgumentException("missing phone number");
        Context ctx = getCtx();
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number.trim())))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (body != null && !body.isEmpty()) i.putExtra("sms_body", body);
        startActivitySafe(ctx, i, "No SMS app available");
    }

    private static void composeMail(String to, String subject, String body) {
        Context ctx = getCtx();
        String uri = "mailto:" + (to != null ? Uri.encode(to.trim()) : "");
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse(uri))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (to != null && !to.trim().isEmpty()) i.putExtra(Intent.EXTRA_EMAIL, new String[]{to.trim()});
        if (subject != null && !subject.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, subject);
        if (body != null && !body.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, body);
        startActivitySafe(ctx, i, "No email app available");
    }

    private static void openMap(String queryText) throws Exception {
        if (queryText == null || queryText.trim().isEmpty()) throw new IllegalArgumentException("missing map query");
        Context ctx = getCtx();
        String q = URLEncoder.encode(queryText.trim(), "UTF-8");
        Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + q))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (geo.resolveActivity(ctx.getPackageManager()) != null) {
            ctx.startActivity(geo);
            return;
        }
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=" + q))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySafe(ctx, web, "No maps or browser app available");
    }

    private static void shareText(String text, String subject) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("missing text to share");
        Context ctx = getCtx();
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text);
        if (subject != null && !subject.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject);
        Intent chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySafe(ctx, chooser, "No share handler available");
    }

    private static void webSearch(String queryText) throws Exception {
        if (queryText == null || queryText.trim().isEmpty()) throw new IllegalArgumentException("missing search query");
        Context ctx = getCtx();
        Intent search = new Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra("query", queryText.trim())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (search.resolveActivity(ctx.getPackageManager()) != null) {
            ctx.startActivity(search);
            return;
        }
        Intent web = new Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=" + URLEncoder.encode(queryText.trim(), "UTF-8")))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivitySafe(ctx, web, "No browser app available");
    }

    private static void startActivitySafe(Context ctx, Intent i, String fallbackMsg) {
        try {
            ctx.startActivity(i);
        } catch (ActivityNotFoundException e) {
            throw new RuntimeException(fallbackMsg);
        }
    }

    static String handleSpeak(String text, String lang) throws Exception {
        Context ctx = getCtx();
        if ("__stop__".equals(text)) {
            stopSpeaking();
            return new JSONObject().put("ok", true).put("stopped", true).toString();
        }
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("missing text to speak");
        ensureTtsInitialized(ctx);
        if (!ttsReady || ttsEngine == null) {
            return new JSONObject().put("ok", false).put("error", "TTS engine unavailable").toString();
        }
        synchronized (TTS_LOCK) {
            if (lang != null && !lang.trim().isEmpty()) {
                try {
                    ttsEngine.setLanguage(Locale.forLanguageTag(lang.trim()));
                } catch (Exception ignored) {}
            } else {
                try {
                    ttsEngine.setLanguage(Locale.getDefault());
                } catch (Exception ignored) {}
            }
            ttsEngine.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, null, "oc_" + System.currentTimeMillis());
        }
        return new JSONObject().put("ok", true).put("speaking", true).toString();
    }

    static void stopSpeaking() {
        synchronized (TTS_LOCK) {
            if (ttsEngine != null) {
                try { ttsEngine.stop(); } catch (Exception ignored) {}
            }
        }
    }

    private static void ensureTtsInitialized(Context ctx) {
        if (ttsReady && ttsEngine != null) return;
        synchronized (TTS_LOCK) {
            if (ttsReady && ttsEngine != null) return;
            CountDownLatch latch = new CountDownLatch(1);
            TextToSpeech[] holder = new TextToSpeech[1];
            mainHandler.post(() -> {
                try {
                    holder[0] = new TextToSpeech(ctx.getApplicationContext(), status -> {
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true;
                        }
                        latch.countDown();
                    });
                    ttsEngine = holder[0];
                } catch (Exception e) {
                    latch.countDown();
                }
            });
            try { latch.await(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        }
    }

    private static String handleMedia(String action) throws Exception {
        Context ctx = getCtx();
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) throw new RuntimeException("AudioManager unavailable");
        String a = action != null ? action.trim().toLowerCase(Locale.US) : "toggle";
        int keyCode = -1;
        switch (a) {
            case "play": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "toggle":
            case "playpause": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case "next": keyCode = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "prev":
            case "previous": keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "stop": keyCode = KeyEvent.KEYCODE_MEDIA_STOP; break;
            case "volup":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return new JSONObject().put("ok", true).put("action", "volup").toString();
            case "voldown":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return new JSONObject().put("ok", true).put("action", "voldown").toString();
            case "mute":
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                return new JSONObject().put("ok", true).put("action", "mute").toString();
            default:
                throw new IllegalArgumentException("unknown media action: " + a);
        }
        long now = System.currentTimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        return new JSONObject().put("ok", true).put("action", a).toString();
    }

    private static String handleClipboard(Map<String, String> q) throws Exception {
        Context ctx = getCtx();
        String setVal = q.containsKey("m") ? str(q, "m") : null;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> resRef = new AtomicReference<>("");
        mainHandler.post(() -> {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    if (setVal != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("OpenCode", setVal));
                        resRef.set(setVal);
                    } else if (cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(ctx);
                        resRef.set(cs != null ? cs.toString() : "");
                    }
                }
            } catch (Exception ignored) {
            } finally {
                latch.countDown();
            }
        });
        latch.await(2, TimeUnit.SECONDS);
        return new JSONObject()
            .put("ok", true)
            .put("mode", setVal != null ? "set" : "get")
            .put("text", resRef.get())
            .toString();
    }

    static String getStatusJson(Context ctx) throws Exception {
        int batteryPct = -1;
        boolean charging = false;
        try {
            Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) batteryPct = (level * 100) / scale;
                int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) {}

        boolean powerSave = false;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) powerSave = pm.isPowerSaveMode();
        } catch (Exception ignored) {}

        String netType = "offline";
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Network net = cm.getActiveNetwork();
                    NetworkCapabilities nc = net != null ? cm.getNetworkCapabilities(net) : null;
                    if (nc != null) {
                        if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) netType = "wifi";
                        else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) netType = "cellular";
                        else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) netType = "ethernet";
                        else netType = "connected";
                    }
                } else {
                    @SuppressWarnings("deprecation")
                    NetworkInfo ni = cm.getActiveNetworkInfo();
                    if (ni != null && ni.isConnected()) netType = ni.getTypeName();
                }
            }
        } catch (Exception ignored) {}

        long freeMb = -1;
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            freeMb = (sf.getAvailableBlocksLong() * sf.getBlockSizeLong()) / (1024L * 1024L);
        } catch (Exception ignored) {}

        long totalRamMb = -1;
        long availRamMb = -1;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                totalRamMb = mi.totalMem / (1024L * 1024L);
                availRamMb = mi.availMem / (1024L * 1024L);
            }
        } catch (Exception ignored) {}

        int pendingRem = listReminders(ctx, false).length();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        iso.setTimeZone(TimeZone.getDefault());

        return new JSONObject()
            .put("ok", true)
            .put("version", BuildConfig.VERSION_NAME)
            .put("engineVersion", "v2.5.1")
            .put("batteryPct", batteryPct)
            .put("charging", charging)
            .put("powerSave", powerSave)
            .put("network", netType)
            .put("freeStorageMb", freeMb)
            .put("totalRamMb", totalRamMb)
            .put("availRamMb", availRamMb)
            .put("locale", Locale.getDefault().toLanguageTag())
            .put("timezone", TimeZone.getDefault().getID())
            .put("timeIso", iso.format(new Date()))
            .put("pendingReminders", pendingRem)
            .toString();
    }
}
