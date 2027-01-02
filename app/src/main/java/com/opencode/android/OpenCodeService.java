package com.opencode.android;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.system.Os;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/** OpenCode: Foreground service managing local v2.5.1 engine, OpenCode (Rune) Web runtime, and low-resource lifecycle. */
public class OpenCodeService extends Service {

    private static final String TAG = "OpenCodeService";
    static final int PORT = 4096;
    static final int RUNE_PORT = 4097;
    static final String RUNE_WEB_TAG = "2f3114d433a-m11";
    static final String SERVER_USER = "opencode";
    private static volatile String serverPassword = null;

    public static final String ACTION_STOP_SERVICE = "com.opencode.android.ACTION_STOP_SERVICE";
    public static final String ACTION_TOGGLE_24_7 = "com.opencode.android.ACTION_TOGGLE_24_7";
    public static final String ACTION_PREWARM = "com.opencode.android.ACTION_PREWARM";

    // Live boot progress observed by MainActivity splash UI
    static volatile String bootStage = "Starting OpenCode…";
    static volatile int bootProgress = 0;
    static volatile boolean factoryReady = false;
    static volatile boolean engineStarted = false;
    static volatile boolean uiFirstPaintReady = false;
    static volatile String fatalError = null;

    private final Object lifecycleLock = new Object();
    private final Object serverLock = new Object();
    private final Object factoryLock = new Object();
    private final Object runeLock = new Object();
    private Process server;
    private static volatile ServerSocket runeWebServer;
    private static final ExecutorService runeWebPool = Executors.newCachedThreadPool();
    static volatile boolean runeWebReady = false;
    private PowerManager.WakeLock wakeLock;
    private NotificationManager notifyManager;
    private volatile File cachedServerDir = null;
    private volatile boolean assetsWarmed = false;
    private volatile boolean prewarmStarted = false;
    private volatile boolean serverRunning = false;
    private volatile boolean is24_7 = false;
    private volatile boolean initThreadStarted = false;
    private volatile boolean stopping = false;

    private void setStatus(String stage, int pct) {
        bootStage = stage;
        bootProgress = pct;
        updateNotification();
    }

    static synchronized String getServerPassword() {
        if (serverPassword == null) {
            byte[] rnd = new byte[24];
            new SecureRandom().nextBytes(rnd);
            StringBuilder hex = new StringBuilder(48);
            for (byte b : rnd) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            serverPassword = hex.toString();
        }
        return serverPassword;
    }

    static String getBasicAuthHeader() {
        String creds = SERVER_USER + ":" + getServerPassword();
        return "Basic " + android.util.Base64.encodeToString(
            creds.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        stopping = false;
        fatalError = null;
        if (!factoryReady) {
            bootStage = getString(R.string.boot_starting);
            bootProgress = 0;
        }
        DeviceBridgeService.startBridge(this);
        SharedPreferences prefs = getSharedPreferences("opencode_prefs", MODE_PRIVATE);
        is24_7 = prefs.getBoolean("pref_24_7", false);
        if (is24_7) {
            acquireWakeLock();
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, buildNotification());
        }
    }

    private synchronized void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opencode:24_7");
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire();
            Log.i(TAG, "WakeLock acquired (24/7 mode enabled)");
        }
    }

    private synchronized void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            Log.i(TAG, "WakeLock released (24/7 mode disabled)");
        }
    }

    private void stopServer() {
        Process p;
        synchronized (lifecycleLock) {
            p = server;
            server = null;
            serverRunning = false;
        }
        if (p != null) {
            try {
                p.destroy();
                if (!CompatUtils.waitForProcess(p, 1500L)) {
                    CompatUtils.destroyForciblyCompat(p);
                }
            } catch (Exception ignored) {
                CompatUtils.destroyForciblyCompat(p);
            }
        }
        updateNotification();
    }

    private void shutdownCleanly() {
        stopping = true;
        stopServer();
        stopRuneWebServer();
        DeviceBridgeService.stopBridge();
        ScreenCaptureService.stopCapture(this);
        releaseWakeLock();
        factoryReady = false;
        engineStarted = false;
        uiFirstPaintReady = false;
        assetsWarmed = false;
        prewarmStarted = false;
        initThreadStarted = false;
        cachedServerDir = null;
        stopForeground(true);
        stopSelf();
    }

    private void updateNotification() {
        try {
            if (stopping) return;
            if (notifyManager == null) {
                notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            }
            if (notifyManager != null) {
                notifyManager.notify(1, buildNotification());
            }
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String act = intent.getAction();
            if (ACTION_STOP_SERVICE.equals(act)) {
                Log.i(TAG, "ACTION_STOP_SERVICE received");
                new Thread(this::shutdownCleanly, "OpenCode-Shutdown").start();
                return START_NOT_STICKY;
            } else if (ACTION_PREWARM.equals(act)) {
                if (!prewarmStarted && !initThreadStarted) {
                    synchronized (lifecycleLock) {
                        if (!prewarmStarted && !initThreadStarted) {
                            prewarmStarted = true;
                            new Thread(this::prewarmAssets, "OpenCode-Prewarm").start();
                        }
                    }
                }
                return START_STICKY;
            } else if (ACTION_TOGGLE_24_7.equals(act)) {
                is24_7 = !is24_7;
                getSharedPreferences("opencode_prefs", MODE_PRIVATE)
                    .edit().putBoolean("pref_24_7", is24_7).apply();
                if (is24_7) acquireWakeLock();
                else releaseWakeLock();
                updateNotification();
                return START_STICKY;
            }
        }

        if (!initThreadStarted) {
            synchronized (lifecycleLock) {
                if (!initThreadStarted) {
                    initThreadStarted = true;
                    new Thread(this::initializeAndBoot, "OpenCode-Init").start();
                }
            }
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!is24_7) {
            Log.i(TAG, "App swiped from Recents with 24/7 off: shutting down cleanly");
            shutdownCleanly();
        }
        super.onTaskRemoved(rootIntent);
    }

    private long totalDeviceRamMb() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                if (mi.totalMem > 0) return mi.totalMem / (1024L * 1024L);
            }
        } catch (Exception ignored) {}
        return 4096L;
    }

    private String optimalGradleXmx() {
        long mb = totalDeviceRamMb();
        if (mb >= 10000) return "-Xmx3072m";
        if (mb >= 7000) return "-Xmx2048m";
        if (mb >= 5000) return "-Xmx1536m";
        return "-Xmx1024m";
    }

    private String optimalD8Xmx() {
        long mb = totalDeviceRamMb();
        if (mb >= 10000) return "-Xmx2048m";
        if (mb >= 7000) return "-Xmx1536m";
        if (mb >= 5000) return "-Xmx1024m";
        return "-Xmx768m";
    }

    private void prewarmAssets() {
        try {
            File home = new File(getFilesDir(), "server-home");
            if (!home.exists()) home.mkdirs();
            DeviceBridgeService.startBridge(this);
            Thread runeBoot = new Thread(this::ensureAndStartRuneWeb, "OpenCode-RuneWeb");
            runeBoot.start();
            synchronized (serverLock) {
                if (!assetsWarmed) {
                    setStatus(getString(R.string.boot_preparing_engine), 20);
                    cachedServerDir = installServer();
                    setStatus(getString(R.string.boot_configuring_wrappers), 55);
                    installPc();
                    assetsWarmed = true;
                }
            }
            if (!stopping && !serverRunning) {
                setStatus(getString(R.string.boot_engine_ready_setup), 85);
            }
        } catch (Exception e) {
            Log.e(TAG, "Prewarm failed", e);
        }
    }

    private void initializeAndBoot() {
        try {
            fatalError = null;
            File home = new File(getFilesDir(), "server-home");
            if (!home.exists()) home.mkdirs();
            DeviceBridgeService.startBridge(this);
            Thread runeBoot = new Thread(this::ensureAndStartRuneWeb, "OpenCode-RuneWeb");
            runeBoot.start();

            synchronized (serverLock) {
                if (!assetsWarmed || cachedServerDir == null) {
                    setStatus(getString(R.string.boot_preparing_engine), 20);
                    cachedServerDir = installServer();
                    setStatus(getString(R.string.boot_configuring_wrappers), 55);
                    installPc();
                    assetsWarmed = true;
                } else {
                    refreshWorkspaceConfig(home);
                }
            }

            // Boot :4096 IMMEDIATELY with zero heavy tar contention
            setStatus(getString(R.string.boot_starting_server), 80);
            bootServer(cachedServerDir);

            // Wait for :4096 and :4097 Rune static server
            long t0 = System.currentTimeMillis();
            while (!stopping && (!serverPortOpen() || !runeWebUp()) && System.currentTimeMillis() - t0 < 15000L) {
                try { Thread.sleep(60); } catch (InterruptedException ignored) { break; }
            }
            Log.i(TAG, "boot wait done: server4096=" + serverPortOpen()
                + " rune4097=" + runeWebUp() + " fatal=" + fatalError);

            if (!stopping) {
                setStatus(getString(is24_7 ? R.string.boot_active_24_7 : R.string.boot_active), 100);
            }

            // Wait for WebView first paint (up to 3s fallback) BEFORE unpacking SDK/Gradle tars
            Thread factoryThread = new Thread(() -> {
                long waitStart = System.currentTimeMillis();
                while (!stopping && !uiFirstPaintReady && System.currentTimeMillis() - waitStart < 3000L) {
                    try { Thread.sleep(100); } catch (InterruptedException ignored) { return; }
                }
                try { Thread.sleep(250); } catch (InterruptedException ignored) { return; }
                synchronized (factoryLock) {
                    ensureFactory();
                }
                if (!stopping) {
                    setStatus(getString(is24_7 ? R.string.boot_active_24_7 : R.string.boot_active), 100);
                }
            }, "OpenCode-FactoryBG");
            factoryThread.setPriority(Thread.NORM_PRIORITY - 1);
            factoryThread.start();
        } catch (Exception e) {
            Log.e(TAG, "Initialization failed", e);
            fatalError = e.getMessage();
            setStatus(getString(R.string.boot_startup_error, String.valueOf(e.getMessage())), 0);
        }
    }

    private File nativeDir() {
        return new File(getApplicationInfo().nativeLibraryDir);
    }

    private void ensureSymlink(File target, File link) {
        try {
            File p = link.getParentFile();
            if (p != null && !p.exists()) p.mkdirs();
            if (link.exists() || CompatUtils.isSymbolicLink(link)) {
                link.delete();
            }
            Os.symlink(target.getAbsolutePath(), link.getAbsolutePath());
        } catch (Exception e) {
            Log.w(TAG, "symlink failed " + link + ": " + e.getMessage());
        }
    }

    private void ensureToolSymlinks(File home) {
        File wrapBin = new File(nativeDir(), "liboc_wrap.so");
        if (!wrapBin.exists()) return;
        File homeBin = new File(home, "bin");
        if (!homeBin.exists()) homeBin.mkdirs();
        File tcBin = new File(home, "toolchain/bin");
        if (!tcBin.exists()) tcBin.mkdirs();

        for (String name : new String[]{
            "pc", "rg", "open-factory-setup", "gradle-oc", "iconos",
            "java", "javac", "keytool", "git", "aapt2", "d8", "apksigner", "adb", "opencode"
        }) {
            ensureSymlink(wrapBin, new File(homeBin, name));
        }
        for (String name : new String[]{
            "gradle-oc", "iconos", "opencode-maintenance",
            "java", "javac", "keytool", "git", "aapt2", "d8", "apksigner", "adb"
        }) {
            ensureSymlink(wrapBin, new File(tcBin, name));
        }
    }

    private void linkToolchainNative(File tc, File home) {
        File nDir = nativeDir();
        File wrapBin = new File(nDir, "liboc_wrap.so");
        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(getAssets().open("toolchain/elf-symlinks.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t", -1);
                if (parts.length < 3) continue;
                String origRel = parts[0];
                String jniName = parts[1];
                String kind = parts[2];
                File link = new File(tc, origRel);
                File target = "L".equals(kind) ? new File(nDir, jniName) : wrapBin;
                ensureSymlink(target, link);
            }
        } catch (Exception e) {
            Log.e(TAG, "linkToolchainNative elf-symlinks failed", e);
        }

        File tcScripts = new File(home, ".oc-scripts/tc");
        if (!tcScripts.exists()) tcScripts.mkdirs();
        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(getAssets().open("toolchain/script-wraps.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t", -1);
                if (parts.length < 2) continue;
                String tarRel = parts[0];
                String base = parts[1];
                File orig = new File(tc, tarRel);
                if (!"apksigner".equals(base) && orig.exists() && !CompatUtils.isSymbolicLink(orig)) {
                    byte[] data = fileBytes(orig);
                    if (data != null) {
                        File dstScript = new File(tcScripts, base);
                        try (FileOutputStream fos = new FileOutputStream(dstScript)) {
                            fos.write(data);
                        }
                        chmod(dstScript, 0644);
                    }
                    orig.delete();
                }
                ensureSymlink(wrapBin, orig);
            }
        } catch (Exception e) {
            Log.e(TAG, "linkToolchainNative script-wraps failed", e);
        }
    }

    private void writeDispatchTable(File home) {
        StringBuilder sb = new StringBuilder();
        Set<String> seenBase = new HashSet<>();
        for (String s : new String[]{
            "pc", "gradle-oc", "iconos", "open-factory-setup", "d8", "apksigner", "opencode-maintenance"
        }) {
            sb.append(s).append("\tS\t.oc-scripts/").append(s).append("\tsh\n");
            seenBase.add(s);
        }
        sb.append("rg\tE\tliboc_rg.so\tplain\n");
        seenBase.add("rg");
        sb.append("opencode\tM\tliboc_opencode.so\tmusl\n");
        seenBase.add("opencode");

        String gitJni = null;
        String tsetJni = null;
        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(getAssets().open("toolchain/elf-symlinks.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t", -1);
                if (parts.length < 3) continue;
                String origRel = parts[0];
                String jniName = parts[1];
                String kind = parts[2];
                String extra = parts.length > 3 ? parts[3] : "";
                if ("L".equals(kind)) continue;
                String base = new File(origRel).getName();
                if ("git".equals(base) && "usr/bin/git".equals(origRel)) gitJni = jniName;
                if ("tset".equals(base) && "usr/bin/tset".equals(origRel)) tsetJni = jniName;

                sb.append("toolchain/").append(origRel).append('\t')
                    .append(kind).append('\t').append(jniName).append('\t').append(extra).append('\n');
                if (seenBase.add(base)) {
                    sb.append(base).append('\t')
                        .append(kind).append('\t').append(jniName).append('\t').append(extra).append('\n');
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "writeDispatchTable elf read failed", e);
        }

        if (gitJni != null) {
            for (String alias : new String[]{"git-receive-pack", "git-upload-pack", "git-upload-archive"}) {
                sb.append("toolchain/usr/bin/").append(alias).append("\tE\t").append(gitJni).append("\tgit\n");
                if (seenBase.add(alias)) {
                    sb.append(alias).append("\tE\t").append(gitJni).append("\tgit\n");
                }
            }
        }
        if (tsetJni != null) {
            sb.append("toolchain/usr/bin/reset\tE\t").append(tsetJni).append("\tuclib\n");
            if (seenBase.add("reset")) {
                sb.append("reset\tE\t").append(tsetJni).append("\tuclib\n");
            }
        }

        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(getAssets().open("toolchain/script-wraps.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t", -1);
                if (parts.length < 2) continue;
                String tarRel = parts[0];
                String base = parts[1];
                if ("apksigner".equals(base)) {
                    sb.append("toolchain/").append(tarRel).append("\tS\t.oc-scripts/apksigner\tsh\n");
                } else {
                    sb.append("toolchain/").append(tarRel).append("\tS\t.oc-scripts/tc/").append(base).append("\tsh\n");
                    if (seenBase.add(base)) {
                        sb.append(base).append("\tS\t.oc-scripts/tc/").append(base).append("\tsh\n");
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "writeDispatchTable script read failed", e);
        }

        writeTextIfChanged(new File(home, ".oc-dispatch.tab"), sb.toString());
    }

    private void ensureFactory() {
        try {
            File home = new File(getFilesDir(), "server-home");
            File tc = new File(home, "toolchain");
            File sdk = new File(home, "android-sdk");
            File gradleModules = new File(home, ".gradle/caches/modules-2");
            File wrapBin = new File(nativeDir(), "liboc_wrap.so");

            File factoryVerFile = new File(home, ".factory-version");
            String wantVer = String.valueOf(BuildConfig.VERSION_CODE);
            File tcJava = new File(tc, "usr/lib/jvm/java-21-openjdk/bin/java");
            File plat = new File(sdk, "platforms/android-35/android.jar");
            File d8Jar = new File(sdk, "build-tools/35.0.0/lib/d8.jar");
            File gFiles = new File(gradleModules, "files-2.1");

            boolean sameVer = wantVer.equals(readMarker(factoryVerFile));
            if (sameVer && CompatUtils.isSymbolicLink(tcJava) && tcJava.exists()
                && plat.exists() && d8Jar.exists() && gFiles.exists()) {
                factoryReady = true;
                return;
            }

            setStatus(getString(R.string.boot_install_tc), 45);
            File tcMarker = new File(home, ".toolchain-version");
            if (!wantVer.equals(readMarker(tcMarker)) || !CompatUtils.isSymbolicLink(tcJava) || !tcJava.exists()) {
                extractTarAsset("toolchain/toolchain-native.tar", "toolchain/toolchain-native.tar.gz", tc, 45, 70);
                linkToolchainNative(tc, home);
                ensureToolSymlinks(home);
                writeDispatchTable(home);
                writeMarker(tcMarker, wantVer);
            }

            setStatus(getString(R.string.boot_install_sdk), 72);
            File sdkMarker = new File(home, ".sdk-version");
            if (!wantVer.equals(readMarker(sdkMarker)) || !plat.exists() || !d8Jar.exists()) {
                extractTarAsset("sdk/sdk-native.tar", "sdk/sdk-native.tar.gz", sdk, 72, 82);
                for (String ver : new String[]{"35.0.0", "34.0.0"}) {
                    File bdir = new File(sdk, "build-tools/" + ver);
                    for (String tool : new String[]{"d8", "apksigner", "aapt2"}) {
                        ensureSymlink(wrapBin, new File(bdir, tool));
                    }
                }
                ensureSymlink(wrapBin, new File(sdk, "platform-tools/adb"));
                writeMarker(sdkMarker, wantVer);
            }

            setStatus(getString(R.string.boot_install_gradle), 84);
            File gcMarker = new File(home, ".gradle-cache-version");
            if (!wantVer.equals(readMarker(gcMarker)) || !gFiles.exists()) {
                extractTarAsset("gradle-cache/gradle-cache.tar", "gradle-cache/gradle-cache.tar.gz", gradleModules, 84, 96);
                writeMarker(gcMarker, wantVer);
            }

            // Finalize factory verification via open-factory-setup (data script invoked with sh)
            File script = new File(home, ".oc-scripts/open-factory-setup");
            if (script.exists()) {
                setStatus(getString(R.string.boot_verify_tc), 97);
                File log = new File(home, "factory-setup.log");
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", script.getAbsolutePath());
                Map<String, String> env = pb.environment();
                env.put("HOME", home.getAbsolutePath());
                env.put("OPENCODE_GRADLE_XMX", optimalGradleXmx());
                env.put("OPENCODE_D8_XMX", optimalD8Xmx());
                pb.directory(home);
                pb.redirectErrorStream(true);
                Process setupProc = pb.start();
                try (InputStream in = setupProc.getInputStream();
                     FileOutputStream logOut = new FileOutputStream(log, true)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        logOut.write(buf, 0, n);
                    }
                }
                int exit = setupProc.waitFor();
                Log.i(TAG, "factory setup exit=" + exit);
            }

            if (CompatUtils.isSymbolicLink(tcJava) && tcJava.exists() && plat.exists() && d8Jar.exists()) {
                writeMarker(factoryVerFile, wantVer);
                writeMarker(new File(home, ".factory-ready"), "ok");
                factoryReady = true;
            }
        } catch (Exception e) {
            Log.e(TAG, "factory failed", e);
            fatalError = getString(R.string.boot_toolchain_error, String.valueOf(e.getMessage()));
        }
    }

    private void extractTarAsset(String primaryTar, String fallbackGz, File dest, int pctStart, int pctEnd) throws Exception {
        if (!dest.exists()) dest.mkdirs();
        boolean gz;
        InputStream in;
        try {
            in = getAssets().open(primaryTar);
            gz = primaryTar != null && primaryTar.endsWith(".gz");
        } catch (Exception e1) {
            in = getAssets().open(fallbackGz);
            gz = fallbackGz == null || fallbackGz.endsWith(".gz");
        }
        try (InputStream raw = in) {
            extractTar(raw, gz, dest);
        }
        if (pctEnd >= 0) {
            bootProgress = pctEnd;
            updateNotification();
        }
    }

    private void bootServer(File dir) {
        Log.i(TAG, "boot: start");
        try {
            if (serverUp()) {
                Log.i(TAG, "server already running");
                engineStarted = true;
                return;
            }
            File home = new File(getFilesDir(), "server-home");
            if (!home.exists()) home.mkdirs();
            DeviceBridgeService.startBridge(this);
            File work = new File(Environment.getExternalStorageDirectory(), "OpenCode");
            try {
                if (!work.exists()) work.mkdirs();
            } catch (Exception ignored) {}
            if (!work.exists() || !work.canWrite()) {
                work = new File(home, "OpenCode");
                if (!work.exists()) work.mkdirs();
            } else {
                ensureSymlink(work, new File(home, "OpenCode"));
            }

            File nDir = nativeDir();
            String srvPass = getServerPassword();
            List<String> cmd = new ArrayList<>();
            cmd.add(new File(nDir, "liboc_musl.so").getAbsolutePath());
            cmd.add("--library-path");
            cmd.add(dir.getAbsolutePath());
            cmd.add(new File(nDir, "liboc_opencode.so").getAbsolutePath());
            cmd.add("serve");
            cmd.add("--port");
            cmd.add(String.valueOf(PORT));
            cmd.add("--hostname");
            cmd.add("127.0.0.1");
            cmd.add("--cors");
            cmd.add("http://127.0.0.1:" + RUNE_PORT);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(work);
            Map<String, String> env = pb.environment();
            env.put("HOME", home.getAbsolutePath());
            env.remove("LD_LIBRARY_PATH");
            env.remove("LD_PRELOAD");
            env.remove("OC_PROC_EXE");
            env.remove("OC_JAVA_HOME");
            env.put("OPENCODE_SERVER_USERNAME", SERVER_USER);
            env.put("OPENCODE_SERVER_PASSWORD", srvPass);
            env.put("OPENCODE_DISABLE_AUTOUPDATE", "1");
            env.put("OPENCODE_DISABLE_CLAUDE_CODE", "1");
            env.put("OPENCODE_DISABLE_CLAUDE_CODE_PROMPT", "1");
            env.put("OPENCODE_DISABLE_FILEWATCHER", "1");
            env.put("OPENCODE_DISABLE_LSP_DOWNLOAD", "1");
            env.put("OPENCODE_FLAGS", "home_memory,sqlite_fts");
            env.put("OPENCODE_BRIDGE_TOKEN", DeviceBridgeService.getToken(this));
            env.put("OPENCODE_GRADLE_XMX", optimalGradleXmx());
            env.put("OPENCODE_D8_XMX", optimalD8Xmx());
            env.put("SSL_CERT_FILE", new File(dir, "ca-certificates.crt").getAbsolutePath());
            env.put("SSL_CERT_DIR", "");
            env.put("ANDROID_HOME", new File(home, "android-sdk").getAbsolutePath());
            env.put("ANDROID_SDK_ROOT", new File(home, "android-sdk").getAbsolutePath());
            env.put("JAVA_HOME", new File(home, "toolchain/usr/lib/jvm/java-21-openjdk").getAbsolutePath());
            env.put("ANDROID_USER_HOME", new File(home, ".android").getAbsolutePath());
            env.put("ANDROID_ADB_SERVER_PORT", "15037");
            File tmpDir = new File(home, "tmp");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            env.put("TMPDIR", tmpDir.getAbsolutePath());
            env.put("GRADLE_USER_HOME", new File(home, ".gradle").getAbsolutePath());
            env.put("XDG_CONFIG_HOME", new File(home, ".config").getAbsolutePath());
            env.put("XDG_DATA_HOME", new File(home, ".local/share").getAbsolutePath());
            env.put("XDG_CACHE_HOME", new File(home, ".cache").getAbsolutePath());
            env.put("ENV", new File(home, ".mkshrc").getAbsolutePath());
            String path = home.getAbsolutePath() + "/bin:"
                + home.getAbsolutePath() + "/toolchain/bin:"
                + home.getAbsolutePath() + "/toolchain/usr/bin:"
                + home.getAbsolutePath() + "/android-sdk/platform-tools:"
                + home.getAbsolutePath() + "/android-sdk/build-tools/35.0.0:"
                + home.getAbsolutePath() + "/android-sdk/build-tools/34.0.0:"
                + "/system/bin";
            env.put("PATH", path);
            env.put("SHELL", "/system/bin/sh");
            pb.redirectErrorStream(true);

            File sLog = new File(getFilesDir(), "server.log");
            synchronized (lifecycleLock) {
                server = pb.start();
                serverRunning = true;
                engineStarted = true;
            }
            updateNotification();

            final Process p = server;
            new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                     FileOutputStream out = new FileOutputStream(sLog, true)) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        Log.i(TAG, line);
                        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    }
                    int code = p.waitFor();
                    Log.w(TAG, "server exited code=" + code);
                } catch (Exception ignored) {}
                serverRunning = false;
                updateNotification();
            }, "OpenCode-ServerLog").start();
            Log.i(TAG, "server started");
        } catch (Exception e) {
            Log.e(TAG, "boot failed", e);
            fatalError = getString(R.string.boot_engine_launch_failed, String.valueOf(e.getMessage()));
        }
    }

    private File installServer() throws Exception {
        File dir = new File(getFilesDir(), "server");
        if (!dir.exists()) dir.mkdirs();
        File nDir = nativeDir();
        File muslBin = new File(nDir, "liboc_musl.so");
        File opencodeBin = new File(nDir, "liboc_opencode.so");
        if (!muslBin.exists() || !opencodeBin.exists()) {
            throw new RuntimeException("native engine libraries missing under " + nDir.getAbsolutePath());
        }

        File loaderLink = new File(dir, "ld-musl-aarch64.so.1");
        File engineLink = new File(dir, "opencode");
        File runtimeVerMarker = new File(dir, ".runtime-version");
        File engineVerMarker = new File(dir, ".version");

        String expectedAppVer = String.valueOf(BuildConfig.VERSION_CODE);
        String expectedEngineVer = assetText("server/engine.version");

        if (CompatUtils.isSymbolicLink(engineLink) && engineLink.exists()
            && CompatUtils.isSymbolicLink(loaderLink) && loaderLink.exists()
            && expectedAppVer.equals(readMarker(runtimeVerMarker))
            && expectedEngineVer.equals(readMarker(engineVerMarker))) {
            return dir;
        }

        ensureSymlink(muslBin, loaderLink);
        ensureSymlink(opencodeBin, engineLink);
        ensureSymlink(new File(nDir, "liboc_libc_musl.so"), new File(dir, "libc.musl-aarch64.so.1"));
        ensureSymlink(new File(nDir, "liboc_gcc_s.so"), new File(dir, "libgcc_s.so.1"));
        ensureSymlink(new File(nDir, "liboc_stdcpp.so"), new File(dir, "libstdc++.so.6"));
        copyAssetIfChanged("server/ca-certificates.crt", new File(dir, "ca-certificates.crt"));
        chmod(new File(dir, "ca-certificates.crt"), 0644);

        writeMarker(runtimeVerMarker, expectedAppVer);
        writeMarker(engineVerMarker, expectedEngineVer);
        Log.i(TAG, "native engine linked: " + expectedEngineVer);
        return dir;
    }

    private void refreshWorkspaceConfig(File home) {
        try {
            File work = new File(Environment.getExternalStorageDirectory(), "OpenCode");
            if (!work.exists()) {
                try { work.mkdirs(); } catch (Exception ignored) {}
            }
            if (work.exists() && work.canWrite()) {
                copyAssetIfChanged("config/AGENTS.workspace.stub.md", new File(work, "AGENTS.md"));
                ensureSymlink(work, new File(home, "OpenCode"));
            }
        } catch (Exception ignored) {}
    }

    private void installPc() {
        File home = new File(getFilesDir(), "server-home");
        File assetsMarker = new File(home, ".assets-version");
        File pcBin = new File(home, "bin/pc");
        File wrapBin = new File(nativeDir(), "liboc_wrap.so");
        File cfgReadyLock = new File(home, ".config/opencode/package-lock.json");
        File cfgReadyPlug = new File(home, ".config/opencode/node_modules/@opencode-ai/plugin/dist/index.js");
        File cfgReadyMemPkg = new File(home, ".config/opencode/plugins/memory/package.json");
        if (BuildConfig.VERSION_NAME.equals(readMarker(assetsMarker))
            && CompatUtils.isSymbolicLink(pcBin) && pcBin.exists()
            && new File(home, ".oc-dispatch.tab").exists()
            && cfgReadyLock.exists() && cfgReadyPlug.exists() && cfgReadyMemPkg.exists()) {
            refreshWorkspaceConfig(home);
            return;
        }
        try {
            File homeBin = new File(home, "bin");
            if (!homeBin.exists()) homeBin.mkdirs();
            File scriptsDir = new File(home, ".oc-scripts");
            if (!scriptsDir.exists()) scriptsDir.mkdirs();
            File tcBin = new File(home, "toolchain/bin");
            if (!tcBin.exists()) tcBin.mkdirs();

            for (String b : new String[]{"pc", "gradle-oc", "iconos", "open-factory-setup", "opencode-maintenance"}) {
                File dst = new File(scriptsDir, b);
                copyAssetIfChanged("bin/" + b, dst);
                chmod(dst, 0644);
            }
            for (String w : new String[]{"d8", "apksigner"}) {
                File dst = new File(scriptsDir, w);
                copyAssetIfChanged("bin/wrap/" + w, dst);
                chmod(dst, 0644);
            }
            File maintReadable = new File(homeBin, "opencode-maintenance");
            copyAssetIfChanged("bin/opencode-maintenance", maintReadable);
            chmod(maintReadable, 0644);

            copyAssetIfChanged("bin/iconos.jar", new File(homeBin, "iconos.jar"));
            copyAssetIfChanged("bin/iconos.jar", new File(tcBin, "iconos.jar"));

            ensureToolSymlinks(home);
            writeDispatchTable(home);
            if (!wrapBin.exists()) {
                Log.w(TAG, "liboc_wrap.so missing in nativeLibraryDir");
            }

            File gdir = new File(home, ".gradle");
            if (!gdir.exists()) gdir.mkdirs();
            upsertGradleProperties(new File(gdir, "gradle.properties"), home);

            String rcContent = "export HOME=\"" + home.getAbsolutePath() + "\"\n"
                + "export ANDROID_HOME=\"" + home.getAbsolutePath() + "/android-sdk\"\n"
                + "export ANDROID_SDK_ROOT=\"" + home.getAbsolutePath() + "/android-sdk\"\n"
                + "export JAVA_HOME=\"" + home.getAbsolutePath() + "/toolchain/usr/lib/jvm/java-21-openjdk\"\n"
                + "export ANDROID_USER_HOME=\"" + home.getAbsolutePath() + "/.android\"\n"
                + "export GRADLE_USER_HOME=\"" + home.getAbsolutePath() + "/.gradle\"\n"
                + "export PATH=\"" + home.getAbsolutePath() + "/bin:"
                + home.getAbsolutePath() + "/toolchain/bin:"
                + home.getAbsolutePath() + "/toolchain/usr/bin:"
                + home.getAbsolutePath() + "/android-sdk/platform-tools:"
                + home.getAbsolutePath() + "/android-sdk/build-tools/35.0.0:"
                + home.getAbsolutePath() + "/android-sdk/build-tools/34.0.0:/system/bin:${PATH:-}\"\n"
                + "alias gradle=\"gradle-oc\"\n";
            writeTextIfChanged(new File(home, ".mkshrc"), rcContent);
            writeTextIfChanged(new File(home, ".profile"), rcContent);
            writeTextIfChanged(new File(home, ".bashrc"), rcContent);
        } catch (Exception e) {
            Log.e(TAG, "bin install failed", e);
        }
        try {
            File cfg = new File(home, ".config/opencode");
            if (!cfg.exists()) cfg.mkdirs();
            File skillsRoot = new File(cfg, "skills");
            File plugins = new File(cfg, "plugins");
            File memPluginDir = new File(plugins, "memory");
            if (!memPluginDir.exists()) memPluginDir.mkdirs();

            copyAssetIfChanged("plugins/memory/package.json", new File(memPluginDir, "package.json"));
            copyAssetIfChanged("plugins/memory/index.js", new File(memPluginDir, "index.js"));
            File legacyPlugin = new File(plugins, "memory.js");
            if (legacyPlugin.exists()) legacyPlugin.delete();

            try {
                org.json.JSONObject cfgObj = new org.json.JSONObject(
                    new String(assetBytes("config/opencode.jsonc"), StandardCharsets.UTF_8));
                cfgObj.put("plugins", new org.json.JSONArray().put(memPluginDir.getAbsolutePath()));
                cfgObj.put("skills", new org.json.JSONArray().put(skillsRoot.getAbsolutePath()));
                cfgObj.put("experimental", new org.json.JSONObject()
                    .put("home_memory", true)
                    .put("sqlite_fts", true));
                writeTextIfChanged(new File(cfg, "opencode.jsonc"), cfgObj.toString(2) + "\n");
            } catch (Exception cfgEx) {
                copyAssetIfChanged("config/opencode.jsonc", new File(cfg, "opencode.jsonc"));
            }

            copyAssetIfChanged("config/AGENTS.md", new File(cfg, "AGENTS.md"));
            File dup = new File(home, "AGENTS.md");
            if (dup.exists()) dup.delete();
            ensureMemory(cfg);
            seedHomeMemoryDoc(home);

            File work = new File(Environment.getExternalStorageDirectory(), "OpenCode");
            if (work.exists() && work.canWrite()) {
                copyAssetIfChanged("config/AGENTS.workspace.stub.md", new File(work, "AGENTS.md"));
                ensureSymlink(work, new File(home, "OpenCode"));
            }

            File skills = new File(skillsRoot, "android-app-factory");
            if (!skills.exists()) skills.mkdirs();
            copyAssetIfChanged("skills/android-app-factory/SKILL.md", new File(skills, "SKILL.md"));

            File assistantSkill = new File(skillsRoot, "personal-assistant");
            if (!assistantSkill.exists()) assistantSkill.mkdirs();
            copyAssetIfChanged("skills/personal-assistant/SKILL.md", new File(assistantSkill, "SKILL.md"));

            // Seed pre-bundled OpenCode plugin dependencies so first boot never blocks on npm registry
            File lockFile = new File(cfg, "package-lock.json");
            File plugEntry = new File(cfg, "node_modules/@opencode-ai/plugin/dist/index.js");
            File depsMarker = new File(cfg, ".deps-version");
            String wantDepsVer = String.valueOf(BuildConfig.VERSION_CODE);
            if (!wantDepsVer.equals(readMarker(depsMarker)) || !lockFile.exists() || !plugEntry.exists()) {
                extractTarAsset("config/opencode-deps.tar", "config/opencode-deps.tar.gz", cfg, -1, -1);
                writeMarker(depsMarker, wantDepsVer);
            }

            writeMarker(new File(home, ".assets-version"), BuildConfig.VERSION_NAME);
        } catch (Exception e) {
            Log.e(TAG, "config install failed", e);
        }
    }

    private void upsertGradleProperties(File dest, File home) {
        String desiredXmx = optimalGradleXmx();
        List<String> required = Arrays.asList(
            "org.gradle.jvmargs=" + desiredXmx,
            "android.aapt2FromMavenOverride=" + home.getAbsolutePath() + "/toolchain/bin/aapt2",
            "android.sync.suppressAgpWarnings=UNSUPPORTED_PROJECT_OPTION_USE",
            "android.suppressUnsupportedCompileSdk=35"
        );
        try {
            byte[] existingBytes = dest.exists() ? fileBytes(dest) : null;
            String cur = existingBytes != null ? new String(existingBytes, StandardCharsets.UTF_8) : "";
            List<String> outLines = new ArrayList<>();
            if (!cur.isEmpty()) {
                for (String line : cur.split("\n")) {
                    if (line.startsWith("org.gradle.jvmargs=") || line.startsWith("android.aapt2FromMavenOverride=")) {
                        continue; // replaced with current device/RAM values
                    }
                    outLines.add(line);
                }
            }
            for (String req : required) {
                String key = req.substring(0, req.indexOf('=') + 1);
                boolean has = false;
                for (String line : outLines) {
                    if (line.startsWith(key)) { has = true; break; }
                }
                if (!has) outLines.add(req);
            }
            StringBuilder sb = new StringBuilder();
            for (String l : outLines) {
                if (!l.trim().isEmpty()) sb.append(l).append('\n');
            }
            writeTextIfChanged(dest, sb.toString());
        } catch (Exception e) {
            Log.e(TAG, "gradle.properties upsert failed", e);
        }
    }

    private String assetText(String path) {
        try (InputStream in = getAssets().open(path)) {
            byte[] buf = new byte[128];
            int n = in.read(buf);
            if (n > 0) return new String(buf, 0, n, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {}
        return "unknown";
    }

    private void copyAsset(String asset, File dest) throws Exception {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        if (CompatUtils.isSymbolicLink(dest)) dest.delete();
        try (InputStream in = getAssets().open(asset);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1048576];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    private byte[] assetBytes(String path) throws Exception {
        try (InputStream in = getAssets().open(path);
             ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    private static byte[] fileBytes(File f) {
        try {
            return CompatUtils.readFileBytes(f);
        } catch (Exception e) {
            return null;
        }
    }

    /** Copy only when missing, symlink, or length/bytes differ. */
    private boolean copyAssetIfChanged(String asset, File dest) {
        try {
            byte[] want = assetBytes(asset);
            if (dest.exists() && !CompatUtils.isSymbolicLink(dest) && dest.length() == want.length) {
                byte[] have = fileBytes(dest);
                if (have != null && Arrays.equals(have, want)) return false;
            }
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (CompatUtils.isSymbolicLink(dest)) dest.delete();
            try (OutputStream out = new FileOutputStream(dest)) {
                out.write(want);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "asset update failed " + asset, e);
            return false;
        }
    }

    private boolean writeTextIfChanged(File dest, String text) {
        try {
            byte[] want = text.getBytes(StandardCharsets.UTF_8);
            if (dest.exists() && !CompatUtils.isSymbolicLink(dest) && dest.length() == want.length) {
                byte[] have = fileBytes(dest);
                if (have != null && Arrays.equals(have, want)) return false;
            }
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (CompatUtils.isSymbolicLink(dest)) dest.delete();
            try (FileOutputStream out = new FileOutputStream(dest)) {
                out.write(want);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "write failed " + dest, e);
            return false;
        }
    }

    private static boolean isValidJson(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (!(t.startsWith("{") && t.endsWith("}"))) return false;
        try {
            new org.json.JSONObject(t);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void seedHomeMemoryDoc(File home) {
        try {
            File memDir = new File(home, ".local/share/opencode/files/memory");
            if (!memDir.exists()) memDir.mkdirs();
            File archDoc = new File(memDir, "android-architecture.md");
            String tag = "<!-- opencode-seed:" + BuildConfig.VERSION_NAME + " -->";
            String existing = null;
            if (archDoc.exists()) {
                byte[] b = fileBytes(archDoc);
                if (b != null) existing = new String(b, StandardCharsets.UTF_8);
            }
            if (existing != null && existing.startsWith(tag)) return;
            String body = tag + "\n"
                + "# OpenCode Android Architecture (" + BuildConfig.VERSION_NAME + ")\n\n"
                + "- **Frontend UI (Rune)**: Official compiled OpenCode (Rune) Rust/WASM client (`apps/web`, unpacked under `" + new File(getFilesDir(), "rune-web").getAbsolutePath() + "`) served on `http://127.0.0.1:" + RUNE_PORT + "` inside a fullscreen Android `WebView` with native voice input & TTS (`AndroidBridge` + `mobile-enhancer.js`).\n"
                + "- **Backend Engine**: OpenCode `v2.5.1` ARM64 (`liboc_musl.so` + `liboc_opencode.so`) on `http://127.0.0.1:" + PORT + "` (`--cors http://127.0.0.1:" + RUNE_PORT + "`), HOME = `" + home.getAbsolutePath() + "`\n"
                + "- **Workspace**: `/storage/emulated/0/OpenCode` (`~/OpenCode`)\n"
                + "- **Toolchain**: Non-blocking background extraction into `$HOME/toolchain` (JDK 21), `$HOME/android-sdk` (SDK 35, `35.0.0` / `34.0.0`), `$HOME/.gradle`, and `bin/wrap/*` wrappers.\n"
                + "- **Device Bridge (`127.0.0.1:4399`)**: authenticated via `OPENCODE_BRIDGE_TOKEN` / `~/.bridge-token`; exposed to CLI via `pc` (`pc install` via `PackageInstaller` + `InstallResultReceiver`, `pc shot`, `pc open`, `pc shell`, `pc notify`) and directly via native tools (`remind`, `memory`).\n"
                + "- **Personal Assistant**: Use the `remind` tool (`action=\"add\"`, `title`, `delay` like `15m` or `600`, `note`) or `pc remind add`, plus `pc alarm`, `pc timer`, `pc calendar`, `pc dial`, `pc sms`, `pc mail`, `pc map`, `pc share`, `pc search`, `pc speak`, `pc media`, `pc clip`, `pc status`, `pc notify`, `pc shot`.\n"
                + "- **Memory System**: Structured persistent memory in `~/.config/opencode/memory/memory.json` via the `memory` tool (`.bak` + `journal.jsonl` + snapshots + NREM dream), paired with OpenCode `home_memory` files in `~/.local/share/opencode/files/memory/` and `sqlite_fts` session search.\n";
            writeTextIfChanged(archDoc, body);
        } catch (Exception ignored) {}
    }

    private void ensureMemory(File cfg) {
        try {
            File memDir = new File(cfg, "memory");
            if (!memDir.exists()) memDir.mkdirs();
            File mem = new File(memDir, "memory.json");
            File bak = new File(memDir, "memory.json.bak");
            if (!mem.exists()) {
                copyAsset("config/memory.json", mem);
                copyAsset("config/memory.json", bak);
                return;
            }
            byte[] mb = fileBytes(mem);
            String cur = mb != null ? new String(mb, StandardCharsets.UTF_8) : "";
            if (isValidJson(cur)) {
                try {
                    org.json.JSONObject curObj = new org.json.JSONObject(cur);
                    org.json.JSONObject seedObj = new org.json.JSONObject(
                        new String(assetBytes("config/memory.json"), StandardCharsets.UTF_8));
                    String seedVer = seedObj.optString("version", "");
                    String curVer = curObj.optString("version", "");
                    org.json.JSONObject curArch = curObj.optJSONObject("architecture");
                    boolean hasLegacyDevCtrl = curArch != null && curArch.has("device_control");
                    if (!seedVer.equals(curVer) || hasLegacyDevCtrl) {
                        curObj.put("version", seedVer);
                        curObj.put("identity", seedObj.optString("identity", curObj.optString("identity")));
                        curObj.put("environment", seedObj.optJSONObject("environment"));
                        curObj.put("architecture", seedObj.optJSONObject("architecture"));
                        curObj.put("capabilities", seedObj.optJSONArray("capabilities"));
                        if (!curObj.has("projects")) curObj.put("projects", new org.json.JSONObject());
                        cur = curObj.toString(2) + "\n";
                        writeTextIfChanged(mem, cur);
                    }
                } catch (Exception ignored) {}
                writeTextIfChanged(bak, cur);
                return;
            }
            Log.w(TAG, "memory.json invalid, restoring from backup");
            mem.renameTo(new File(memDir, "memory.json.corrupt-" + System.currentTimeMillis()));
            boolean restored = false;
            if (bak.exists()) {
                byte[] bb = fileBytes(bak);
                String b = bb != null ? new String(bb, StandardCharsets.UTF_8) : "";
                if (isValidJson(b)) {
                    writeTextIfChanged(mem, b);
                    restored = true;
                }
            }
            if (!restored) {
                copyAsset("config/memory.json", mem);
            }
        } catch (Exception e) {
            Log.e(TAG, "memory ensure failed", e);
        }
    }

    private static void chmod(File f, int mode) {
        if (f == null || !f.exists()) return;
        try {
            Os.chmod(f.getAbsolutePath(), mode);
        } catch (Exception e) {
            Log.w(TAG, "chmod failed " + f + ": " + e.getMessage());
        }
    }

    /** Extracts a GNU/USTAR tar (plain or gzip) safely using a single reusable I/O buffer (zero GC storm). */
    private void extractTar(InputStream raw, boolean gz, File dest) throws Exception {
        BufferedInputStream buffered = new BufferedInputStream(raw, 524288);
        if (!gz) {
            buffered.mark(4);
            int b0 = buffered.read();
            int b1 = buffered.read();
            buffered.reset();
            if (b0 == 0x1F && b1 == 0x8B) gz = true;
        }
        InputStream in = gz ? new GZIPInputStream(buffered, 262144) : buffered;
        byte[] h = new byte[512];
        byte[] ioBuf = new byte[262144];
        String pendingName = null;
        String pendingLink = null;
        String destRootCanon = dest.getCanonicalPath();
        String destCanon = destRootCanon + File.separator;
        int entryCount = 0;
        while (true) {
            if (readFully(in, h) < 512) break;
            if (isZeroBlock(h)) break;
            char type = (char) (h[156] & 0xFF);
            long size = octal(h, 124, 12);

            if (type == 'L' || type == 'K') {
                byte[] nb = new byte[(int) size];
                readFully(in, nb);
                String val = new String(nb, StandardCharsets.UTF_8).trim();
                if (type == 'L') pendingName = val;
                else pendingLink = val;
                skipPad(in, size, ioBuf);
                continue;
            }
            if (type == 'x' || type == 'g') {
                skipN(in, size, ioBuf);
                skipPad(in, size, ioBuf);
                continue;
            }

            String name = pendingName != null ? pendingName : cstr(h, 0, 100);
            String prefix = pendingName != null ? "" : cstr(h, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            String linkTarget = pendingLink != null ? pendingLink : cstr(h, 157, 100);
            pendingName = null;
            pendingLink = null;

            int mode = (int) octal(h, 100, 8);
            int slash = name.lastIndexOf('/');
            String base = slash >= 0 ? name.substring(slash + 1) : name;
            boolean skip = base.startsWith("._") || name.isEmpty() || ".".equals(name);
            File f = new File(dest, name);
            String fCanon = f.getCanonicalPath();
            boolean inside = fCanon.startsWith(destCanon) || fCanon.equals(destRootCanon);

            if (!skip && inside) {
                if (type == '5' || name.endsWith("/")) {
                    if (!f.exists()) f.mkdirs();
                } else if (type == '2') {
                    File p = f.getParentFile();
                    if (p != null && !p.exists()) p.mkdirs();
                    if (f.exists() || CompatUtils.isSymbolicLink(f)) f.delete();
                    try { Os.symlink(linkTarget, f.getAbsolutePath()); }
                    catch (Exception e) { Log.e(TAG, "symlink " + f, e); }
                } else if (type == '0' || type == 0 || type == ' ') {
                    File p = f.getParentFile();
                    if (p != null && !p.exists()) p.mkdirs();
                    if (CompatUtils.isSymbolicLink(f)) f.delete();
                    try (OutputStream o = new FileOutputStream(f)) {
                        copyN(in, o, size, ioBuf);
                    }
                    try { Os.chmod(f.getAbsolutePath(), mode & 0777); }
                    catch (Exception ignored) {}
                } else {
                    skipN(in, size, ioBuf);
                }
            } else {
                skipN(in, size, ioBuf);
            }
            skipPad(in, size, ioBuf);
            if ((++entryCount & 63) == 0) Thread.yield();
        }
    }

    private static int readFully(InputStream in, byte[] b) throws Exception {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static boolean isZeroBlock(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static String cstr(byte[] b, int off, int len) {
        int n = 0;
        while (n < len && b[off + n] != 0) n++;
        return new String(b, off, n, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] b, int off, int len) {
        long v = 0;
        for (int i = off; i < off + len; i++) {
            byte c = b[i];
            if (c >= '0' && c <= '7') v = (v << 3) + (c - '0');
            else if (c == 0 || c == ' ') break;
        }
        return v;
    }

    private static void copyN(InputStream in, OutputStream o, long n, byte[] buf) throws Exception {
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r < 0) throw new RuntimeException("tar truncated");
            o.write(buf, 0, r);
            n -= r;
        }
    }

    private static void skipN(InputStream in, long n, byte[] buf) throws Exception {
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r < 0) break;
            n -= r;
        }
    }

    private static void skipPad(InputStream in, long size, byte[] buf) throws Exception {
        long pad = (512 - (size % 512)) % 512;
        if (pad > 0) skipN(in, pad, buf);
    }

    private static String readMarker(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[128];
            int n = in.read(buf);
            if (n > 0) return new String(buf, 0, n, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {}
        return "";
    }

    private static void writeMarker(File f, String v) {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(v.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    static boolean runeWebUp() {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", RUNE_PORT), 150);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void ensureAndStartRuneWeb() {
        synchronized (runeLock) {
            if (stopping) return;
            try {
                File webRoot = new File(getFilesDir(), "rune-web");
                File marker = new File(webRoot, ".rune-web.ver");
                String expected = BuildConfig.VERSION_CODE + "-" + RUNE_WEB_TAG;
                if (!expected.equals(readMarker(marker))
                    || !new File(webRoot, "index.html").exists()
                    || !new File(webRoot, "app_bg.wasm").exists()
                    || !new File(webRoot, "android-boot.js").exists()) {
                    if (webRoot.exists()) deleteDirQuiet(webRoot);
                    extractTarAsset("rune-web.tar", "rune-web.tar.gz", webRoot, -1, -1);
                    writeMarker(marker, expected);
                    Log.i(TAG, "Rune web unpacked to " + webRoot.getAbsolutePath());
                }
                startRuneWebServer(webRoot);
            } catch (Exception e) {
                Log.e(TAG, "Rune Web init failed", e);
                deleteDirQuiet(new File(getFilesDir(), "rune-web"));
                fatalError = getString(R.string.boot_engine_launch_failed, String.valueOf(e.getMessage()));
            }
        }
    }

    private static void deleteDirQuiet(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteDirQuiet(c);
        }
        f.delete();
    }

    private void startRuneWebServer(File webRoot) throws Exception {
        if (runeWebServer != null && !runeWebServer.isClosed() && runeWebUp()) {
            runeWebReady = true;
            return;
        }
        stopRuneWebServer();
        final String rootCanon = webRoot.getCanonicalPath();
        final ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), RUNE_PORT), 128);
        runeWebServer = ss;
        runeWebReady = true;
        Thread acceptThread = new Thread(() -> {
            while (runeWebServer == ss && !ss.isClosed()) {
                try {
                    Socket s = ss.accept();
                    runeWebPool.execute(() -> serveRuneConnection(s, webRoot, rootCanon));
                } catch (Exception ignored) {
                    if (ss.isClosed()) break;
                }
            }
        }, "OpenCode-RuneAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Log.i(TAG, "Rune web static server ready on http://127.0.0.1:" + RUNE_PORT);
    }

    private static void stopRuneWebServer() {
        runeWebReady = false;
        ServerSocket ss = runeWebServer;
        runeWebServer = null;
        if (ss != null) {
            try { ss.close(); } catch (Exception ignored) {}
        }
    }

    private static String mimeForRune(String path) {
        String p = path.toLowerCase(Locale.US);
        if (p.endsWith(".html")) return "text/html; charset=utf-8";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "text/javascript; charset=utf-8";
        if (p.endsWith(".wasm")) return "application/wasm";
        if (p.endsWith(".css")) return "text/css; charset=utf-8";
        if (p.endsWith(".json")) return "application/json; charset=utf-8";
        if (p.endsWith(".webmanifest")) return "application/manifest+json; charset=utf-8";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".otf")) return "font/otf";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".svg") || p.endsWith(".body")) return "image/svg+xml; charset=utf-8";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".wav")) return "audio/wav";
        if (p.endsWith(".mp3")) return "audio/mpeg";
        if (p.endsWith(".ogg")) return "audio/ogg";
        if (p.endsWith(".dic") || p.endsWith(".aff")) return "text/plain; charset=utf-8";
        if (p.endsWith(".md")) return "text/markdown; charset=utf-8";
        return "application/octet-stream";
    }

    private static void serveRuneConnection(Socket s, File webRoot, String rootCanon) {
        try (Socket sock = s) {
            sock.setSoTimeout(15000);
            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();
            byte[] buf = new byte[32768];
            while (true) {
                String reqLine = readAsciiLine(in);
                if (reqLine == null || reqLine.isEmpty()) break;
                boolean keepAlive = true;
                String line;
                while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
                    if (line.regionMatches(true, 0, "Connection:", 0, 11)
                        && line.toLowerCase(Locale.US).contains("close")) {
                        keepAlive = false;
                    }
                }
                String[] parts = reqLine.split(" ");
                if (parts.length < 2) break;
                String method = parts[0].toUpperCase(Locale.US);
                String rawUrl = parts[1];
                int q = rawUrl.indexOf('?');
                String pathPart = q >= 0 ? rawUrl.substring(0, q) : rawUrl;
                try {
                    pathPart = URLDecoder.decode(pathPart, "UTF-8");
                } catch (Exception ignored) {}
                if ("/".equals(pathPart) || pathPart.isEmpty()) pathPart = "/index.html";
                if (pathPart.startsWith("/")) pathPart = pathPart.substring(1);

                File target = new File(webRoot, pathPart);
                String canon = target.getCanonicalPath();
                if (!canon.startsWith(rootCanon + File.separator) || !target.isFile()) {
                    byte[] msg = "Not Found".getBytes(StandardCharsets.UTF_8);
                    String hdr = "HTTP/1.1 404 Not Found\r\nContent-Length: " + msg.length
                        + "\r\nContent-Type: text/plain; charset=utf-8\r\nConnection: "
                        + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
                    out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    if (!"HEAD".equals(method)) out.write(msg);
                    out.flush();
                    if (!keepAlive) break;
                    continue;
                }

                long len = target.length();
                String mime = mimeForRune(pathPart);
                boolean unversionedShell = pathPart.equals("index.html")
                    || pathPart.startsWith("boot")
                    || pathPart.equals("android-boot.js")
                    || pathPart.equals("app.js")
                    || pathPart.startsWith("snippets/")
                    || pathPart.equals("sw.js");
                String cache = unversionedShell
                    ? "no-store"
                    : "public, max-age=86400";
                String hdr = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + mime + "\r\n"
                    + "Content-Length: " + len + "\r\n"
                    + "Cache-Control: " + cache + "\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Connection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                if (!"HEAD".equals(method)) {
                    try (FileInputStream fis = new FileInputStream(target)) {
                        int n;
                        while ((n = fis.read(buf)) != -1) out.write(buf, 0, n);
                    }
                }
                out.flush();
                if (!keepAlive) break;
            }
        } catch (Exception ignored) {}
    }

    private static String readAsciiLine(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') continue;
            if (b == '\n') break;
            baos.write(b);
            if (baos.size() > 8192) break;
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.US_ASCII);
    }

    static boolean serverPortOpen() {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", PORT), 150);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean serverUp() {
        if (!serverPortOpen()) return false;
        try {
            HttpURLConnection c = (HttpURLConnection)
                new URL("http://127.0.0.1:" + PORT + "/api/info").openConnection();
            c.setConnectTimeout(1500);
            c.setReadTimeout(1500);
            c.setRequestProperty("Authorization", getBasicAuthHeader());
            int code = c.getResponseCode();
            c.disconnect();
            return code >= 200 && code < 500;
        } catch (Exception ignored) {
            return false;
        }
    }

    private Notification buildNotification() {
        String ch = "opencode";
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel chan = new NotificationChannel(ch, getString(R.string.app_name),
                NotificationManager.IMPORTANCE_LOW);
            chan.setShowBadge(false);
            nm.createNotificationChannel(chan);
        }

        int pFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        Intent appIntent = new Intent(this, MainActivity.class);
        PendingIntent appPending = PendingIntent.getActivity(this, 0, appIntent, pFlags);

        Intent exitIntent = new Intent(this, OpenCodeService.class).setAction(ACTION_STOP_SERVICE);
        PendingIntent exitPending = PendingIntent.getService(this, 1, exitIntent, pFlags);

        Intent toggle247Intent = new Intent(this, OpenCodeService.class).setAction(ACTION_TOGGLE_24_7);
        PendingIntent toggle247Pending = PendingIntent.getService(this, 2, toggle247Intent, pFlags);

        String sub = bootStage;
        if (factoryReady && serverRunning) {
            sub = getString(is24_7 ? R.string.notif_running_24_7 : R.string.notif_running_local);
        }

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? new Notification.Builder(this, ch) : new Notification.Builder(this);

        b.setContentTitle(getString(R.string.app_name))
            .setContentText(sub)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(appPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false);

        String toggleLabel = getString(is24_7 ? R.string.notif_action_24_7_on : R.string.notif_action_24_7_off);
        String exitLabel = getString(R.string.notif_action_exit);
        b.addAction(new Notification.Action.Builder(null, toggleLabel, toggle247Pending).build());
        b.addAction(new Notification.Action.Builder(null, exitLabel, exitPending).build());

        return b.build();
    }

    @Override
    public void onDestroy() {
        stopServer();
        stopRuneWebServer();
        DeviceBridgeService.stopBridge();
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
