package com.ultrasolo.qaradarpro;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String TAG = "QARadarPro";
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String APP_BASE_URL = "https://" + APP_HOST + "/";
    private static final int REQ_FILE_PICK = 1001;
    private static final int REQ_CAMERA_CAPTURE = 1002;
    private static final int REQ_PERM_AUDIO = 2001;
    private static final int REQ_PERM_CAMERA = 2002;

    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private Uri pendingCameraUri;
    private PermissionRequest pendingWebPerm;
    private long lastBackTs = 0L;
    private int insetTopPx = 0;
    private int insetBottomPx = 0;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#090B10"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#090B10"));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (u != null && APP_HOST.equals(u.getHost())) {
                    String path = u.getPath();
                    if (path == null || path.equals("/") || path.isEmpty()) path = "/index.html";
                    String assetPath = "www" + path;
                    try {
                        InputStream is = getAssets().open(assetPath);
                        String mime = guessMime(assetPath);
                        Map<String, String> headers = new HashMap<>();
                        headers.put("Cache-Control", "no-store");
                        headers.put("Access-Control-Allow-Origin", "*");
                        Log.i(TAG, "Served asset: " + assetPath + " (" + mime + ")");
                        return new WebResourceResponse(mime, "UTF-8", 200, "OK", headers, is);
                    } catch (Exception e) {
                        Log.e(TAG, "Asset missing: " + assetPath, e);
                        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null, null);
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                Log.e(TAG, "WebError " + request.getUrl() + ": " + error.getErrorCode() + " " + error.getDescription());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (u != null && APP_HOST.equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                Log.i(TAG, "Page finished: " + url);
                pushInsetsToWeb();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.i(TAG, "JS[" + cm.messageLevel() + "] " + cm.message() + " @" + cm.lineNumber());
                return true;
            }
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                }
                fileCallback = cb;

                if (params != null && params.isCaptureEnabled()) {
                    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM_CAMERA);
                    } else {
                        launchCameraIntent();
                    }
                    return true;
                }

                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accepts = params != null ? params.getAcceptTypes() : null;
                String primary = (accepts != null && accepts.length > 0 && accepts[0] != null && !accepts[0].isEmpty())
                        ? accepts[0] : "*/*";
                if (primary.contains("json")) {
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "*/*"});
                } else if (primary.startsWith("image")) {
                    intent.setType("image/*");
                } else {
                    intent.setType("*/*");
                }
                if (params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(intent, REQ_FILE_PICK);
                    return true;
                } catch (Exception e) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    for (String res : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                            } else {
                                pendingWebPerm = request;
                                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_AUDIO);
                            }
                            return;
                        }
                    }
                    request.deny();
                });
            }
        });

        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            } else {
                v.setPadding(
                        insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom()
                );
            }
            return WindowInsets.CONSUMED;
        });

        setContentView(root);
        try {
            Window win = getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                win.setDecorFitsSystemWindows(false);
            }
        } catch (Throwable ignored) {}
        root.post(() -> {
            applySystemBars("dark");
            root.requestApplyInsets();
        });
        webView.loadUrl(APP_BASE_URL + "index.html");
    }

    private void pushInsetsToWeb() {
        if (webView == null) return;
        String js = "if(document.documentElement){document.documentElement.style.setProperty('--android-inset-top','" + insetTopPx + "px');"
                + "document.documentElement.style.setProperty('--android-inset-bottom','" + insetBottomPx + "px');}";
        webView.post(() -> webView.evaluateJavascript(js, null));
    }

    private void launchCameraIntent() {
        try {
            File dir = new File(getCacheDir(), "cam");
            if (!dir.exists()) dir.mkdirs();
            String fname = "cam_" + System.currentTimeMillis() + ".jpg";
            pendingCameraUri = AppFileProvider.uriFor("cam", fname);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, pendingCameraUri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_CAMERA_CAPTURE);
        } catch (Exception e) {
            if (fileCallback != null) {
                fileCallback.onReceiveValue(null);
                fileCallback = null;
            }
            Toast.makeText(this, "No se pudo abrir la cámara", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (fileCallback == null) return;
        ValueCallback<Uri[]> cb = fileCallback;
        fileCallback = null;

        if (requestCode == REQ_CAMERA_CAPTURE) {
            if (resultCode == RESULT_OK && pendingCameraUri != null) {
                cb.onReceiveValue(new Uri[]{pendingCameraUri});
            } else {
                cb.onReceiveValue(null);
            }
            pendingCameraUri = null;
            return;
        }

        if (requestCode == REQ_FILE_PICK) {
            if (resultCode == RESULT_OK && data != null) {
                List<Uri> uris = new ArrayList<>();
                ClipData clip = data.getClipData();
                if (clip != null) {
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        Uri u = clip.getItemAt(i).getUri();
                        if (u != null) uris.add(u);
                    }
                } else if (data.getData() != null) {
                    uris.add(data.getData());
                }
                cb.onReceiveValue(uris.isEmpty() ? null : uris.toArray(new Uri[0]));
            } else {
                cb.onReceiveValue(null);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_PERM_AUDIO && pendingWebPerm != null) {
            PermissionRequest pr = pendingWebPerm;
            pendingWebPerm = null;
            if (granted) pr.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            else pr.deny();
        } else if (requestCode == REQ_PERM_CAMERA) {
            if (granted) launchCameraIntent();
            else if (fileCallback != null) {
                fileCallback.onReceiveValue(null);
                fileCallback = null;
                Toast.makeText(this, "Permiso de cámara denegado", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView == null) {
            super.onBackPressed();
            return;
        }
        webView.evaluateJavascript("window.__qaHandleBack ? window.__qaHandleBack() : false", value -> {
            if ("true".equals(value)) return;
            long now = System.currentTimeMillis();
            if (now - lastBackTs < 2000) {
                finish();
            } else {
                lastBackTs = now;
                Toast.makeText(MainActivity.this, "Pulsa atrás otra vez para salir", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void applySystemBars(String theme) {
        try {
            boolean isLight = "light".equals(theme);
            Window win = getWindow();
            if (win == null) return;
            View decor = win.peekDecorView();
            if (decor == null) return;
            int bg = isLight ? Color.parseColor("#F3F5FA") : Color.parseColor("#090B10");
            win.setStatusBarColor(bg);
            win.setNavigationBarColor(bg);
            if (webView != null && webView.getParent() instanceof View) {
                ((View) webView.getParent()).setBackgroundColor(bg);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = decor.getWindowInsetsController();
                if (ctrl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(isLight ? mask : 0, mask);
                }
            } else {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                if (isLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    private static String guessMime(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".webmanifest") || p.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    private class AndroidBridge {
        @JavascriptInterface
        public String httpRequest(String urlStr, String method, String headersJson, String bodyStr, int timeoutMs) {
            JSONObject res = new JSONObject();
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod(method != null && !method.isEmpty() ? method : "GET");
                int to = timeoutMs > 500 ? timeoutMs : 6000;
                conn.setConnectTimeout(to);
                conn.setReadTimeout(to);
                conn.setUseCaches(false);
                if (headersJson != null && !headersJson.isEmpty()) {
                    JSONObject hj = new JSONObject(headersJson);
                    Iterator<String> keys = hj.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        conn.setRequestProperty(k, hj.optString(k, ""));
                    }
                }
                if (bodyStr != null && !bodyStr.isEmpty() && !"GET".equalsIgnoreCase(conn.getRequestMethod())) {
                    conn.setDoOutput(true);
                    byte[] out = bodyStr.getBytes(StandardCharsets.UTF_8);
                    conn.setFixedLengthStreamingMode(out.length);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(out);
                    }
                }
                int code = conn.getResponseCode();
                InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String respBody = "";
                if (is != null) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
                    is.close();
                    respBody = baos.toString("UTF-8");
                }
                res.put("status", code);
                res.put("body", respBody);
                res.put("error", "");
            } catch (Exception e) {
                try {
                    res.put("status", 0);
                    res.put("body", "");
                    res.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
                } catch (Exception ignored) {}
            } finally {
                if (conn != null) conn.disconnect();
            }
            return res.toString();
        }

        @JavascriptInterface
        public void openExternalUrl(String url) {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public void setTheme(String theme) {
            runOnUiThread(() -> applySystemBars(theme));
        }

        @JavascriptInterface
        public boolean saveFile(String filename, String mime, String base64Data) {
            try {
                String safeName = (filename == null || filename.isEmpty())
                        ? ("qa-radar-" + System.currentTimeMillis())
                        : filename.replaceAll("[^a-zA-Z0-9._-]", "_");
                byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime != null ? mime : "application/octet-stream");
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/QA Radar Pro");
                    ContentResolver cr = getContentResolver();
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) return false;
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os == null) return false;
                        os.write(bytes);
                    }
                    return true;
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir != null && !dir.exists()) dir.mkdirs();
                    File out = new File(dir, safeName);
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(bytes);
                    }
                    return true;
                }
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void shareContent(String title, String text, String imageBase64) {
            runOnUiThread(() -> {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    if (imageBase64 != null && !imageBase64.isEmpty()) {
                        File dir = new File(getCacheDir(), "share");
                        if (!dir.exists()) dir.mkdirs();
                        String fname = "qa_share_" + System.currentTimeMillis() + ".png";
                        File out = new File(dir, fname);
                        try (FileOutputStream fos = new FileOutputStream(out)) {
                            fos.write(Base64.decode(imageBase64, Base64.DEFAULT));
                        }
                        Uri uri = AppFileProvider.uriFor("share", fname);
                        send.setType("image/png");
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.setClipData(ClipData.newRawUri("Captura", uri));
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        if (text != null && !text.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, text);
                    } else {
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_TEXT, text != null ? text : "");
                    }
                    if (title != null && !title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
                    startActivity(Intent.createChooser(send, "Compartir con..."));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "No se pudo abrir compartir", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
}
