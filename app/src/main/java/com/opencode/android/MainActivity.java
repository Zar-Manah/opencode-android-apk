package com.opencode.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebViewDatabase;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** OpenCode: Native Android host for OpenCode (Rune) + local engine & personal assistant bridge. */
public class MainActivity extends Activity {

    private static final String TAG = "OpenCodeMain";
    static final String SERVER_URL = "http://127.0.0.1:4097/";
    private static final int REQ_FILE = 1001;
    private static final int REQ_VOICE = 1002;
    private static final String PREF_TTS_REPLIES = "pref_tts_replies";
    private static final String PREF_LAST_SESSION_ID = "last_session_id";

    private WebView web;
    private View splash;
    private ProgressBar progressBar;
    private TextView progressLabel;
    private ImageButton ttsStopBtn;
    private volatile boolean loaded;
    private volatile boolean splashDismissed;
    private volatile boolean ttsRepliesEnabled;
    private volatile long suppressImeUntilMs = 0L;
    private ValueCallback<Uri[]> fileCallback;
    private final AtomicBoolean waitingForServer = new AtomicBoolean(false);
    private volatile String lastChatUrl = null;
    private volatile String cachedMobileScript = null;
    private volatile String cachedWorkspacePath = null;
    private volatile String pendingSharedPrompt = null;
    private volatile String pendingShortcutAction = null;

    private static String stripQuery(String url) {
        if (url == null) return "";
        int q = url.indexOf('?');
        return q >= 0 ? url.substring(0, q) : url;
    }

    private static String buildSessionUrl(String sessionId) {
        try {
            String server = "http://127.0.0.1:" + OpenCodeService.PORT;
            String pass = OpenCodeService.getServerPassword();
            String lang = Locale.getDefault().getLanguage();
            String uiLang = "es".equalsIgnoreCase(lang) ? "es" : "en";
            StringBuilder sb = new StringBuilder();
            sb.append("http://127.0.0.1:").append(OpenCodeService.RUNE_PORT).append("/?server=")
                .append(URLEncoder.encode(server, "UTF-8"))
                .append("&password=").append(URLEncoder.encode(pass, "UTF-8"))
                .append("&language=").append(uiLang);
            if (sessionId != null && !sessionId.isEmpty()) {
                sb.append("&session=").append(URLEncoder.encode(sessionId, "UTF-8"));
            }
            return sb.toString();
        } catch (Exception e) {
            return "http://127.0.0.1:" + OpenCodeService.RUNE_PORT + "/?server=http://127.0.0.1:"
                + OpenCodeService.PORT;
        }
    }

    private static boolean isArm64Supported() {
        for (String abi : Build.SUPPORTED_64_BIT_ABIS) {
            if ("arm64-v8a".equals(abi)) return true;
        }
        return false;
    }

    private File workspaceDir() {
        File ext = new File(Environment.getExternalStorageDirectory(), "OpenCode");
        if (ext.exists() || ext.mkdirs()) {
            if (ext.canWrite()) return ext;
        }
        File priv = new File(getFilesDir(), "server-home/OpenCode");
        if (!priv.exists()) priv.mkdirs();
        return priv;
    }

    public class AndroidBridge {
        @JavascriptInterface
        public String listProjects() {
            try {
                File dir = workspaceDir();
                File[] files = dir.listFiles();
                JSONArray arr = new JSONArray();
                if (files != null) {
                    Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                    for (File f : files) {
                        if (isUsableProjectDir(f, dir)) {
                            JSONObject o = new JSONObject();
                            o.put("name", f.getName());
                            o.put("path", f.getAbsolutePath());
                            arr.put(o);
                        }
                    }
                }
                return arr.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public String createProject(final String name) {
            try {
                if (name == null || name.trim().isEmpty()) {
                    return "{\"error\":\"empty project name\"}";
                }
                String trimmed = name.trim();
                if (".".equals(trimmed) || "..".equals(trimmed)) {
                    return "{\"error\":\"invalid project name\"}";
                }
                String clean = trimmed
                    .replaceAll("[^a-zA-Z0-9._-]+", "-")
                    .replaceAll("^\\.+", "")
                    .replaceAll("^-+|-+$", "");
                if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) {
                    return "{\"error\":\"invalid project name\"}";
                }
                final String finalName = clean;
                final File pDir = new File(workspaceDir(), finalName);
                final boolean existed = pDir.exists();
                new Thread(() -> {
                    try {
                        if (!pDir.exists() && !pDir.mkdirs() && !pDir.isDirectory()) {
                            throw new IOException("Could not create project directory: " + pDir.getAbsolutePath());
                        }
                        File readme = new File(pDir, "README.md");
                        if (!readme.exists()) {
                            try (FileOutputStream fos = new FileOutputStream(readme)) {
                                fos.write(("# " + finalName + "\n\nCreated with OpenCode on Android.\n")
                                    .getBytes(StandardCharsets.UTF_8));
                            }
                        }
                        openDirSessionAsync(pDir, finalName, existed);
                    } catch (Exception e) {
                        notifyProjectError(e.getMessage());
                    }
                }, "OpenCode-CreateProj").start();
                return new JSONObject()
                    .put("started", true)
                    .put("name", finalName)
                    .put("path", pDir.getAbsolutePath())
                    .put("existed", existed)
                    .toString();
            } catch (Exception e) {
                return "{\"error\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        @JavascriptInterface
        public String openProject(final String name) {
            try {
                if (name == null || name.trim().isEmpty()) {
                    return "{\"error\":\"empty project name\"}";
                }
                final File pDir = new File(workspaceDir(), name.trim());
                new Thread(() -> {
                    try {
                        if (!pDir.exists()) pDir.mkdirs();
                        openDirSessionAsync(pDir, name.trim(), true);
                    } catch (Exception e) {
                        notifyProjectError(e.getMessage());
                    }
                }, "OpenCode-OpenProj").start();
                return new JSONObject().put("started", true).put("name", name.trim()).toString();
            } catch (Exception e) {
                return "{\"error\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        @JavascriptInterface
        public String getRuntimeStatus() {
            try {
                return new JSONObject()
                    .put("factoryReady", OpenCodeService.factoryReady)
                    .put("progress", OpenCodeService.bootProgress)
                    .put("stage", OpenCodeService.bootStage)
                    .put("engineVersion", "v2.5.1")
                    .toString();
            } catch (Exception e) {
                return "{\"factoryReady\":true}";
            }
        }

        @JavascriptInterface
        public void notifyUiReady() {
            OpenCodeService.uiFirstPaintReady = true;
            runOnUiThread(MainActivity.this::dismissSplashOnce);
        }

        @JavascriptInterface
        public void saveLastSession(final String sessionId) {
            saveLastSessionId(sessionId);
        }

        @JavascriptInterface
        public boolean isTtsEnabled() {
            return ttsRepliesEnabled;
        }

        @JavascriptInterface
        public void speakReply(final String text) {
            if (!ttsRepliesEnabled || text == null || text.trim().isEmpty()) return;
            new Thread(() -> {
                try {
                    DeviceBridgeService.handleSpeak(text, Locale.getDefault().toLanguageTag());
                    runOnUiThread(() -> {
                        if (ttsStopBtn != null) ttsStopBtn.setVisibility(View.VISIBLE);
                    });
                } catch (Exception ignored) {}
            }, "OpenCode-TTS").start();
        }

        @JavascriptInterface
        public void startVoice() {
            runOnUiThread(MainActivity.this::launchVoiceInput);
        }

        @JavascriptInterface
        public void suppressKeyboard(final int ms) {
            suppressImeUntilMs = SystemClock.uptimeMillis() + Math.max(0, ms);
            runOnUiThread(() -> {
                if (web != null) {
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
                    } catch (Exception ignored) {}
                }
            });
        }

        @JavascriptInterface
        public void tapCanvasCss(final float cssX, final float cssY) {
            runOnUiThread(() -> {
                if (web == null || isFinishing() || isDestroyed()) return;
                float scale = getResources().getDisplayMetrics().density;
                if (scale <= 0f) scale = 1f;
                float vx = cssX * scale;
                float vy = cssY * scale;
                long downTime = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, vx, vy, 0);
                MotionEvent up = MotionEvent.obtain(downTime, downTime + 25, MotionEvent.ACTION_UP, vx, vy, 0);
                web.dispatchTouchEvent(down);
                web.dispatchTouchEvent(up);
                down.recycle();
                up.recycle();
            });
        }

        private void notifyProjectError(final String msg) {
            Log.e(TAG, "Project error: " + msg);
            runOnUiThread(() -> {
                if (web != null) {
                    web.evaluateJavascript(
                        "window._ocOnProjectError && window._ocOnProjectError("
                            + JSONObject.quote(msg != null ? msg : getString(R.string.err_open_project)) + ");",
                        null);
                }
            });
        }

        private void openDirSessionAsync(File pDir, String clean, boolean preferExisting) throws Exception {
            String dirPath = pDir.getAbsolutePath();
            String id = null;
            if (preferExisting) {
                try {
                    String listRes = http("http://127.0.0.1:4096/api/session", null);
                    JSONObject wrap = new JSONObject(listRes);
                    JSONArray arr = wrap.optJSONArray("data");
                    if (arr != null) {
                        long bestTime = -1;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject s = arr.getJSONObject(i);
                            JSONObject loc = s.optJSONObject("location");
                            String sDir = loc != null ? loc.optString("directory", "") : "";
                            if (!dirPath.equals(sDir)) continue;
                            long t = s.optJSONObject("time") != null
                                ? s.optJSONObject("time").optLong("updated", 0) : 0;
                            if (t >= bestTime) {
                                bestTime = t;
                                id = s.optString("id", null);
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }

            if (id == null || id.isEmpty()) {
                JSONObject payload = new JSONObject()
                    .put("title", clean != null && !clean.isEmpty() ? clean : "Chat")
                    .put("location", new JSONObject().put("directory", dirPath));
                Exception lastErr = null;
                for (int attempt = 0; attempt < 15; attempt++) {
                    try {
                        String sessRes = http("http://127.0.0.1:4096/api/session", payload.toString());
                        JSONObject obj = new JSONObject(sessRes);
                        JSONObject data = obj.optJSONObject("data");
                        id = data != null ? data.optString("id", null) : obj.optString("id", null);
                        if (id != null && !id.isEmpty()) break;
                    } catch (Exception e) {
                        lastErr = e;
                        try { Thread.sleep(350); } catch (InterruptedException ie) { break; }
                    }
                }
                if (id == null || id.isEmpty()) {
                    throw lastErr != null ? lastErr : new RuntimeException("Could not open session");
                }
            }

            saveLastSessionId(id);
            lastChatUrl = buildSessionUrl(id);
            final String targetUrl = lastChatUrl;
            runOnUiThread(() -> {
                if (web != null) {
                    web.evaluateJavascript(
                        "window._ocOnProjectReady && window._ocOnProjectReady();"
                            + "window.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', code:'Escape', keyCode:27, which:27, bubbles:true}));",
                        null);
                    web.postDelayed(() -> {
                        if (web != null) web.loadUrl(targetUrl);
                    }, 60);
                }
            });
        }
    }

    private String getMobileScript() {
        String workPath = workspaceDir().getAbsolutePath();
        if (cachedMobileScript != null && workPath.equals(cachedWorkspacePath)) {
            return cachedMobileScript;
        }
        try (InputStream in = getAssets().open("mobile-enhancer.js");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            String workJson = JSONObject.quote(workPath);
            cachedWorkspacePath = workPath;
            cachedMobileScript = "window._ocWorkspace=" + workJson + ";\n"
                + new String(out.toByteArray(), StandardCharsets.UTF_8);
            return cachedMobileScript;
        } catch (Exception e) {
            return "";
        }
    }

    private void injectMobileEnhancements() {
        if (web == null) return;
        String js = getMobileScript();
        if (!js.isEmpty()) web.evaluateJavascript(js, null);
        deliverPendingPromptOrAction();
    }

    private void deliverPendingPromptOrAction() {
        if (web == null) return;
        final String shared = pendingSharedPrompt;
        if (shared != null && !shared.isEmpty()) {
            web.evaluateJavascript(
                "(function(){ return !!(window._ocInsertPrompt && window._ocInsertPrompt("
                    + JSONObject.quote(shared) + ", false)); })()",
                res -> {
                    if ("true".equals(res)) pendingSharedPrompt = null;
                });
        }
        final String act = pendingShortcutAction;
        if (act != null && !act.isEmpty()) {
            pendingShortcutAction = null;
            if ("voice".equals(act)) {
                launchVoiceInput();
            } else if ("new_session".equals(act)) {
                web.evaluateJavascript("window._ocOpenNewSession && window._ocOpenNewSession();", null);
            }
        }
    }

    private static boolean isLocalOpenCodeUri(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        if (!"127.0.0.1".equals(host) && !"localhost".equals(host)) return false;
        int p = uri.getPort();
        return p == OpenCodeService.PORT || p == OpenCodeService.RUNE_PORT;
    }

    private static void deleteDirRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteDirRecursive(c);
        }
        f.delete();
    }

    private void disableAndCleanServiceWorkers() {
        try {
            ServiceWorkerController swc = ServiceWorkerController.getInstance();
            swc.getServiceWorkerWebSettings().setAllowContentAccess(false);
            swc.setServiceWorkerClient(new ServiceWorkerClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    Uri u = request != null ? request.getUrl() : null;
                    if (u != null && isLocalOpenCodeUri(u)) {
                        String p = u.getPath();
                        if ("/sw.js".equals(p) || "/registerSW.js".equals(p)) {
                            byte[] empty = "/* sw disabled */\n".getBytes(StandardCharsets.UTF_8);
                            return new WebResourceResponse("application/javascript", "UTF-8", 200, "OK",
                                corsHeaders(), new ByteArrayInputStream(empty));
                        }
                    }
                    return null;
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "ServiceWorkerController setup: " + e.getMessage());
        }
    }

    private WebResourceResponse handleIntercept(WebResourceRequest request, Uri uri) {
        if (uri == null || uri.getPath() == null || !isLocalOpenCodeUri(uri)) return null;
        String path = uri.getPath();
        String method = request != null && request.getMethod() != null
            ? request.getMethod().toUpperCase(Locale.US) : "GET";

        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            return null;
        }

        // Disable ServiceWorker in Android WebView so requests always hit loopback directly
        if ("GET".equals(method) && ("/sw.js".equals(path) || "/registerSW.js".equals(path))) {
            byte[] js = "/* sw disabled in WebView */\n".getBytes(StandardCharsets.UTF_8);
            return new WebResourceResponse("application/javascript", "UTF-8", 200, "OK",
                corsHeaders(), new ByteArrayInputStream(js));
        }

        if ("GET".equals(method) && "/_oc_app_logo.png".equals(path)) {
            byte[] png = readDrawableBytes(R.drawable.ic_foreground);
            if (png != null) {
                Map<String, String> h = new HashMap<>();
                h.put("Cache-Control", "max-age=86400");
                return new WebResourceResponse("image/png", null, 200, "OK",
                    h, new ByteArrayInputStream(png));
            }
        }

        return null;
    }

    private static Map<String, String> corsHeaders() {
        Map<String, String> m = new HashMap<>();
        m.put("Cache-Control", "no-store");
        return m;
    }

    private void showUnsupportedAbiScreen() {
        LinearLayout errLayout = new LinearLayout(this);
        errLayout.setOrientation(LinearLayout.VERTICAL);
        errLayout.setBackgroundColor(Color.BLACK);
        errLayout.setGravity(Gravity.CENTER);
        int pad = (int) (28 * getResources().getDisplayMetrics().density);
        errLayout.setPadding(pad, pad, pad, pad);

        TextView t = new TextView(this);
        t.setText(R.string.unsupported_abi_title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        errLayout.addView(t);

        TextView msg = new TextView(this);
        msg.setText(getString(R.string.unsupported_abi_msg, Arrays.toString(Build.SUPPORTED_ABIS)));
        msg.setTextColor(0xFF9CA3AF);
        msg.setPadding(0, 16, 0, 0);
        errLayout.addView(msg);
        setContentView(errLayout);
    }

    private GradientDrawable roundedBox(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) d.setStroke(strokePx, stroke);
        return d;
    }

    private byte[] readDrawableBytes(int resId) {
        try (InputStream in = getResources().openRawResource(resId);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Exception ignored) {
            return null;
        }
    }

    private ImageButton mkHudIconBtn(int iconRes, String desc, int bgColor, int strokeColor, float d) {
        ImageButton b = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        b.setImageResource(iconRes);
        b.setContentDescription(desc);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(roundedBox(bgColor, strokeColor, (int) Math.max(1, d), 18 * d));
        return b;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        extractIntentExtras(intent);
        deliverPendingPromptOrAction();
    }

    private void extractIntentExtras(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action) && "text/plain".equals(intent.getType())) {
            String txt = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null && !txt.trim().isEmpty()) {
                pendingSharedPrompt = txt.trim();
            }
        }
        String sc = intent.getStringExtra("opencode_action");
        if (sc != null && !sc.isEmpty()) {
            pendingShortcutAction = sc;
        }
    }

    private void launchVoiceInput() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt_hint));
        if (i.resolveActivity(getPackageManager()) == null) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(0xFF080808);
        getWindow().setNavigationBarColor(0xFF080808);

        if (!isArm64Supported()) {
            showUnsupportedAbiScreen();
            return;
        }

        SharedPreferences prefs = getSharedPreferences("opencode_prefs", MODE_PRIVATE);
        ttsRepliesEnabled = prefs.getBoolean(PREF_TTS_REPLIES, false);
        int swCleaned = prefs.getInt("sw_cleaned_ver", 0);
        if (swCleaned < BuildConfig.VERSION_CODE) {
            // Remove any stale ServiceWorker storage from v4.0.0 before WebView initializes
            try {
                deleteDirRecursive(new File(getApplicationInfo().dataDir, "app_webview/Default/Service Worker"));
                deleteDirRecursive(new File(getApplicationInfo().dataDir, "app_webview/Service Worker"));
            } catch (Exception ignored) {}
            prefs.edit().putInt("sw_cleaned_ver", BuildConfig.VERSION_CODE).apply();
        }
        disableAndCleanServiceWorkers();
        extractIntentExtras(getIntent());

        final FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(0xFF080808);
        final boolean[] imeHiding = { false };
        final boolean[] hasSentIme = { false };
        final boolean[] lastImeSent = { false };
        outer.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                boolean rawOpen = insets.isVisible(WindowInsets.Type.ime())
                    && insets.getInsets(WindowInsets.Type.ime()).bottom > 0;
                if (!rawOpen) {
                    imeHiding[0] = false;
                }
                final boolean imeOpen = !imeHiding[0] && rawOpen;
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                if (web != null && !isFinishing() && !isDestroyed() && (!hasSentIme[0] || lastImeSent[0] != imeOpen)) {
                    hasSentIme[0] = true;
                    lastImeSent[0] = imeOpen;
                    web.post(() -> {
                        if (web != null && !isFinishing() && !isDestroyed()) {
                            web.evaluateJavascript(
                                "window._ocOnImeVisibility && window._ocOnImeVisibility(" + imeOpen + ");",
                                null);
                        }
                    });
                }
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });
        if (Build.VERSION.SDK_INT >= 30) {
            outer.setWindowInsetsAnimationCallback(
                new android.view.WindowInsetsAnimation.Callback(
                    android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    @Override
                    public android.view.WindowInsetsAnimation.Bounds onStart(
                        android.view.WindowInsetsAnimation animation,
                        android.view.WindowInsetsAnimation.Bounds bounds
                    ) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            WindowInsets root = outer.getRootWindowInsets();
                            boolean targetOpen = root != null && root.isVisible(WindowInsets.Type.ime());
                            imeHiding[0] = !targetOpen;
                            if (web != null && !isFinishing() && !isDestroyed() && lastImeSent[0] != targetOpen) {
                                lastImeSent[0] = targetOpen;
                                final boolean openNow = targetOpen;
                                web.evaluateJavascript(
                                    "window._ocOnImeVisibility && window._ocOnImeVisibility(" + openNow + ");",
                                    null);
                            }
                        }
                        return bounds;
                    }

                    @Override
                    public WindowInsets onProgress(
                        WindowInsets insets,
                        java.util.List<android.view.WindowInsetsAnimation> runningAnimations
                    ) {
                        return insets;
                    }

                    @Override
                    public void onEnd(android.view.WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            imeHiding[0] = false;
                            WindowInsets root = outer.getRootWindowInsets();
                            final boolean openNow = root != null
                                && root.isVisible(WindowInsets.Type.ime())
                                && root.getInsets(WindowInsets.Type.ime()).bottom > 0;
                            if (web != null && !isFinishing() && !isDestroyed()) {
                                lastImeSent[0] = openNow;
                                web.evaluateJavascript(
                                    "window._ocOnImeVisibility && window._ocOnImeVisibility(" + openNow + ");",
                                    null);
                            }
                        }
                    }
                }
            );
        }

        float d = getResources().getDisplayMetrics().density;
        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setBackgroundColor(0xFF080808);

        // Full-screen OpenCode (Rune) WebView host: Rune draws its own native tabs, session switcher, and top bar
        web = new WebView(this) {
            private void triggerImeEnterOnUi() {
                runOnUiThread(() -> {
                    if (web != null && !isFinishing() && !isDestroyed()) {
                        web.evaluateJavascript(
                            "window._ocHandleImeEnter && window._ocHandleImeEnter()", null);
                    }
                });
            }

            @Override
            public boolean onCheckIsTextEditor() {
                if (SystemClock.uptimeMillis() < suppressImeUntilMs) return false;
                return super.onCheckIsTextEditor();
            }

            @Override
            public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
                if (SystemClock.uptimeMillis() < suppressImeUntilMs) return null;
                final InputConnection base = super.onCreateInputConnection(outAttrs);
                if (base == null) return null;
                return new InputConnectionWrapper(base, true) {
                    @Override
                    public boolean performEditorAction(int editorAction) {
                        triggerImeEnterOnUi();
                        return super.performEditorAction(editorAction);
                    }

                    @Override
                    public boolean sendKeyEvent(KeyEvent event) {
                        if (event != null && event.getAction() == KeyEvent.ACTION_UP
                            && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                            triggerImeEnterOnUi();
                        }
                        return super.sendKeyEvent(event);
                    }

                    @Override
                    public boolean commitText(CharSequence text, int newCursorPosition) {
                        if (text != null && text.toString().indexOf('\n') >= 0) {
                            triggerImeEnterOnUi();
                        }
                        return super.commitText(text, newCursorPosition);
                    }
                };
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event != null && event.getAction() == KeyEvent.ACTION_UP
                    && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                    triggerImeEnterOnUi();
                }
                return super.dispatchKeyEvent(event);
            }
        };
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= 33) {
            s.setAlgorithmicDarkeningAllowed(true);
        } else if (Build.VERSION.SDK_INT >= 29) {
            @SuppressWarnings("deprecation")
            int darkOn = WebSettings.FORCE_DARK_ON;
            s.setForceDark(darkOn);
        }
        String cachedRuneTag = getSharedPreferences("opencode_prefs", MODE_PRIVATE)
            .getString("rune_web_cache_tag", "");
        if (swCleaned < BuildConfig.VERSION_CODE || !OpenCodeService.RUNE_WEB_TAG.equals(cachedRuneTag)) {
            web.clearCache(true);
            getSharedPreferences("opencode_prefs", MODE_PRIVATE)
                .edit().putString("rune_web_cache_tag", OpenCodeService.RUNE_WEB_TAG).apply();
        }
        s.setUserAgentString("Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 OpenCode-Rune-Android");

        // Cache HTTP Basic auth for local engine in WebView DB on API 26+ alongside interceptors
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                WebViewDatabase db = WebViewDatabase.getInstance(this);
                if (db != null) {
                    db.setHttpAuthUsernamePassword("127.0.0.1:" + OpenCodeService.PORT,
                        "Secure Area", OpenCodeService.SERVER_USER, OpenCodeService.getServerPassword());
                }
            } catch (Exception ignored) {}
        }

        web.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {}
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String host, String realm) {
                if (host != null && (host.contains("127.0.0.1") || host.contains("localhost"))) {
                    handler.proceed(OpenCodeService.SERVER_USER, OpenCodeService.getServerPassword());
                    return;
                }
                super.onReceivedHttpAuthRequest(view, handler, host, realm);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                return handleExternalLink(uri);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleExternalLink(url != null ? Uri.parse(url) : null);
            }

            private boolean handleExternalLink(Uri uri) {
                if (uri == null) return false;
                String host = uri.getHost();
                if ("127.0.0.1".equals(host) || "localhost".equals(host)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    WebResourceResponse res = handleIntercept(request, request.getUrl());
                    if (res != null) return res;
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                if (url != null) {
                    WebResourceResponse res = handleIntercept(null, Uri.parse(url));
                    if (res != null) return res;
                }
                return super.shouldInterceptRequest(view, url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && error != null) {
                    Log.e(TAG, "WebView error " + error.getErrorCode() + " (" + error.getDescription()
                        + ") url=" + stripQuery(String.valueOf(request.getUrl())));
                }
                super.onReceivedError(view, request, error);
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request != null && errorResponse != null) {
                    Log.w(TAG, "WebView HTTP " + errorResponse.getStatusCode()
                        + " url=" + stripQuery(String.valueOf(request.getUrl())));
                }
                super.onReceivedHttpError(view, request, errorResponse);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.contains("session=")) {
                    lastChatUrl = url;
                    extractAndSaveSessionFromUrl(url);
                }
                // Unregister any leftover ServiceWorkers on origin
                if (web != null) {
                    web.evaluateJavascript(
                        "(function(){try{"
                            + "if('serviceWorker' in navigator){navigator.serviceWorker.getRegistrations().then(function(rs){rs.forEach(function(r){r.unregister();});});}"
                            + "}catch(e){}})();", null);
                }
                injectMobileEnhancements();
                if (web != null) {
                    web.postDelayed(MainActivity.this::injectMobileEnhancements, 450);
                    web.postDelayed(MainActivity.this::injectMobileEnhancements, 1400);
                    if (!splashDismissed) {
                        web.postDelayed(MainActivity.this::dismissSplashOnce, 2800);
                    }
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                if (url != null && url.contains("session=")) {
                    lastChatUrl = url;
                    extractAndSaveSessionFromUrl(url);
                }
                if (web != null) {
                    web.postDelayed(MainActivity.this::injectMobileEnhancements, 120);
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.w(TAG, "WebError L" + cm.lineNumber() + ": " + cm.message());
                }
                return super.onConsoleMessage(cm);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try {
                    startActivityForResult(Intent.createChooser(i, null), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
        mainCol.addView(web, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        outer.addView(mainCol, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating TTS stop pill (only visible while spoken reply audio is playing)
        ttsStopBtn = mkHudIconBtn(
            R.drawable.ic_hud_mute, getString(R.string.hud_stop_tts), 0xFF3F1D2B, 0xFF881337, d);
        ttsStopBtn.setVisibility(View.GONE);
        ttsStopBtn.setOnClickListener(v -> {
            DeviceBridgeService.stopSpeaking();
            ttsStopBtn.setVisibility(View.GONE);
        });
        FrameLayout.LayoutParams lpStop = new FrameLayout.LayoutParams((int) (36 * d), (int) (36 * d));
        lpStop.gravity = Gravity.TOP | Gravity.END;
        lpStop.topMargin = (int) (54 * d);
        lpStop.rightMargin = (int) (12 * d);
        outer.addView(ttsStopBtn, lpStop);

        // Sleek splash screen with live extraction/startup progress bar
        LinearLayout splashWrap = new LinearLayout(this);
        splashWrap.setOrientation(LinearLayout.VERTICAL);
        splashWrap.setBackgroundColor(Color.BLACK);
        splashWrap.setGravity(Gravity.CENTER);
        int sidePad = (int) (40 * d);
        splashWrap.setPadding(sidePad, sidePad, sidePad, sidePad);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        int iconSize = (int) (96 * d);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.bottomMargin = (int) (20 * d);
        splashWrap.addView(icon, iconLp);

        TextView brand = new TextView(this);
        brand.setText(R.string.app_name);
        brand.setTextColor(Color.WHITE);
        brand.setTextSize(22);
        brand.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(-2, -2);
        brandLp.bottomMargin = (int) (20 * d);
        splashWrap.addView(brand, brandLp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        GradientDrawable progBg = new GradientDrawable();
        progBg.setColor(0xFF1F1F24);
        progBg.setCornerRadius(4 * d);
        GradientDrawable progFillDraw = new GradientDrawable();
        progFillDraw.setColor(0xFFFAFAFA);
        progFillDraw.setCornerRadius(4 * d);
        ClipDrawable progFill = new ClipDrawable(progFillDraw, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{progBg, progFill});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        progressBar.setProgressDrawable(layers);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams((int) (220 * d), (int) (4 * d));
        barLp.bottomMargin = (int) (12 * d);
        splashWrap.addView(progressBar, barLp);

        progressLabel = new TextView(this);
        String curStage = OpenCodeService.bootStage;
        progressLabel.setText(curStage != null && !curStage.isEmpty() ? curStage : getString(R.string.boot_starting));
        progressLabel.setTextColor(0xFFA1A1AA);
        progressLabel.setTextSize(13);
        progressLabel.setGravity(Gravity.CENTER);
        splashWrap.addView(progressLabel, new LinearLayout.LayoutParams(-2, -2));

        outer.addView(splashWrap, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        splash = splashWrap;

        setContentView(outer);

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBackAction);
        }

        if (SetupActivity.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            return;
        }
        startOpenCodeService();
        waitForServer();
    }

    private void startOpenCodeService() {
        try {
            Intent svc = new Intent(this, OpenCodeService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to start OpenCodeService", e);
        }
    }

    private void dismissSplashOnce() {
        if (splashDismissed) return;
        splashDismissed = true;
        OpenCodeService.uiFirstPaintReady = true;
        if (splash != null) splash.setVisibility(View.GONE);
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.onPause();
            web.pauseTimers();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.resumeTimers();
            web.onResume();
        }
        if (!isArm64Supported()) return;
        if (SetupActivity.needed(this)) {
            if (progressLabel != null) {
                progressLabel.setText(R.string.tap_complete_setup);
            }
            if (splash != null) {
                splash.setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));
            }
            return;
        }
        if (splash != null) splash.setOnClickListener(null);
        if (!loaded || !OpenCodeService.engineStarted) {
            startOpenCodeService();
        }
        if (!loaded) waitForServer();
        else if (web != null && pendingSharedPrompt != null) {
            web.postDelayed(this::deliverPendingPromptOrAction, 120);
        }
    }

    private void waitForServer() {
        if (loaded) return;
        if (!waitingForServer.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                while (!loaded && !isFinishing()) {
                    final String stage = OpenCodeService.fatalError != null
                        ? OpenCodeService.fatalError
                        : OpenCodeService.bootStage;
                    final int pct = OpenCodeService.bootProgress;
                    runOnUiThread(() -> {
                        if (progressBar != null) progressBar.setProgress(pct);
                        if (progressLabel != null) progressLabel.setText(stage);
                    });

                    if (OpenCodeService.engineStarted && serverUp() && OpenCodeService.runeWebUp()) {
                        loaded = true;
                        final String url = resolveChatUrl();
                        lastChatUrl = url;
                        Log.i(TAG, "Loading Rune URL: " + stripQuery(url));
                        runOnUiThread(() -> {
                            if (web != null) {
                                web.loadUrl(url);
                                web.postDelayed(this::dismissSplashOnce, 4500);
                            }
                        });
                        return;
                    }
                    try { Thread.sleep(120); } catch (InterruptedException ignored) { return; }
                }
            } finally {
                waitingForServer.set(false);
            }
        }, "OpenCode-Wait").start();
    }

    private void saveLastSessionId(String sessionId) {
        if (sessionId == null) return;
        String clean = sessionId.trim();
        if (clean.isEmpty()) return;
        try {
            getSharedPreferences("opencode_prefs", MODE_PRIVATE)
                .edit().putString(PREF_LAST_SESSION_ID, clean).apply();
        } catch (Exception ignored) {}
    }

    private void extractAndSaveSessionFromUrl(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            Uri uri = Uri.parse(url);
            String sid = uri.getQueryParameter("session");
            if (sid != null && !sid.trim().isEmpty()) {
                saveLastSessionId(sid.trim());
            }
        } catch (Exception ignored) {}
    }

    private String findLatestSessionId() {
        try {
            String raw = http("http://127.0.0.1:4096/api/session", null);
            JSONObject obj = new JSONObject(raw);
            JSONArray arr = obj.optJSONArray("data");
            if (arr == null || arr.length() == 0) return null;
            String bestId = null;
            long bestTs = Long.MIN_VALUE;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "");
                if (id.isEmpty()) continue;
                JSONObject t = item.optJSONObject("time");
                long ts = 0L;
                if (t != null) {
                    ts = t.optLong("updated", t.optLong("created", 0L));
                }
                if (bestId == null || ts >= bestTs) {
                    bestTs = ts;
                    bestId = id;
                }
            }
            return bestId;
        } catch (Exception ignored) {
            return null;
        }
    }

    private String resolveChatUrl() {
        try {
            File workDir = workspaceDir();
            if (!workDir.exists()) workDir.mkdirs();

            httpWithRetry("http://127.0.0.1:4096/api/info", 12, 250);

            String savedId = getSharedPreferences("opencode_prefs", MODE_PRIVATE)
                .getString(PREF_LAST_SESSION_ID, null);
            if (savedId != null && !savedId.trim().isEmpty()) {
                try {
                    http("http://127.0.0.1:4096/api/session/"
                        + URLEncoder.encode(savedId.trim(), "UTF-8"), null);
                    return buildSessionUrl(savedId.trim());
                } catch (Exception ignored) {}
            }

            String latestId = findLatestSessionId();
            if (latestId != null && !latestId.isEmpty()) {
                saveLastSessionId(latestId);
                return buildSessionUrl(latestId);
            }

            File projDir = findOrCreateInitialProjectDir(workDir);
            String createdId = ensureSessionForDirectory(projDir.getAbsolutePath());
            if (createdId != null && !createdId.isEmpty()) {
                saveLastSessionId(createdId);
                return buildSessionUrl(createdId);
            }
        } catch (Exception ignored) {}
        return buildSessionUrl(null);
    }

    private String httpWithRetry(String url, int maxAttempts, long delayMs) {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (isFinishing() || isDestroyed()) return null;
            try {
                return http(url, null);
            } catch (Exception ignored) {}
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { return null; }
        }
        return null;
    }

    private static boolean isUsableProjectDir(File dir, File workDir) {
        if (dir == null || !dir.isDirectory()) return false;
        String path = dir.getAbsolutePath();
        if ("/".equals(path) || path.equals(workDir.getAbsolutePath()) || path.contains("server-home")) {
            return false;
        }
        String name = dir.getName();
        return !name.isEmpty()
            && !name.startsWith(".")
            && !"tmp".equals(name)
            && !"tools".equals(name)
            && !"android-sdk".equals(name)
            && !"toolchain".equals(name);
    }

    private File findOrCreateInitialProjectDir(File workDir) {
        String defaultName = getString(R.string.default_project_dir).trim();
        if (defaultName.isEmpty()) defaultName = "initial-project";
        File initialDir = new File(workDir, defaultName);
        if (!initialDir.exists()) initialDir.mkdirs();
        File readme = new File(initialDir, "README.md");
        if (!readme.exists()) {
            try (FileOutputStream out = new FileOutputStream(readme)) {
                String content = "# " + initialDir.getName() + "\n\nCreated with OpenCode on Android.\n";
                out.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        }
        return initialDir;
    }

    private String ensureSessionForDirectory(String projPath) {
        for (int attempt = 0; attempt < 12; attempt++) {
            if (isFinishing() || isDestroyed()) return null;
            try {
                JSONObject body = new JSONObject()
                    .put("title", "Chat")
                    .put("location", new JSONObject().put("directory", projPath));
                String res = http("http://127.0.0.1:4096/api/session", body.toString());
                JSONObject obj = new JSONObject(res);
                JSONObject data = obj.optJSONObject("data");
                String id = data != null ? data.optString("id", null) : obj.optString("id", null);
                if (id != null && !id.isEmpty()) return id;
            } catch (Exception ignored) {}
            try { Thread.sleep(300); } catch (InterruptedException e) { return null; }
        }
        return null;
    }

    private static String http(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Authorization", OpenCodeService.getBasicAuthHeader());
        try {
            if (body != null) {
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream stream = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            if (stream != null) {
                try (InputStream in = stream) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) o.write(buf, 0, n);
                }
            }
            String txt = new String(o.toByteArray(), StandardCharsets.UTF_8);
            if (code >= 400) {
                throw new IOException("HTTP " + code + " from " + url + ": " + txt);
            }
            return txt;
        } finally {
            c.disconnect();
        }
    }

    private static boolean serverUp() {
        return OpenCodeService.serverUp();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] uris = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    uris = new Uri[n];
                    for (int i = 0; i < n; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    uris = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        } else if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                String spoken = matches.get(0);
                if (spoken != null && !spoken.trim().isEmpty()) {
                    pendingSharedPrompt = spoken.trim();
                    deliverPendingPromptOrAction();
                }
            }
        }
    }

    private void handleBackAction() {
        if (web == null) {
            finish();
            return;
        }
        web.evaluateJavascript("(function(){\n"
            + "  var dlg = document.querySelector('[role=\"dialog\"], [role=\"menu\"], [role=\"listbox\"], [data-slot=\"dialog-content\"]');\n"
            + "  if (dlg && dlg.getBoundingClientRect().width > 0) {\n"
            + "    window.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', code:'Escape', keyCode:27, which:27, bubbles:true, cancelable:true}));\n"
            + "    return 'escaped';\n"
            + "  }\n"
            + "  return 'none';\n"
            + "})()", value -> {
            String res = value != null ? value.replace("\"", "").trim() : "";
            if ("escaped".equals(res)) return;
            if (web.canGoBack()) web.goBack();
            else finish();
        });
    }

    @Override
    public void onBackPressed() {
        handleBackAction();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        SharedPreferences prefs = getSharedPreferences("opencode_prefs", MODE_PRIVATE);
        boolean is24_7 = prefs.getBoolean("pref_24_7", false);
        if (isFinishing() && !is24_7) {
            startService(new Intent(this, OpenCodeService.class).setAction(OpenCodeService.ACTION_STOP_SERVICE));
        }
        super.onDestroy();
    }
}
