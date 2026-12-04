package app.view3d.stl;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String HOST = "app.local";
    private static final String START = "https://" + HOST + "/index.html";
    private static final int PICK = 1;

    private WebView web;
    private volatile Uri incoming;
    private volatile String incomingName;
    private ValueCallback<Uri[]> chooser;
    private Updater updater;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(true);

        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                return serve(u.getPath());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Uri u = Uri.parse(url);
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException e) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, getString(R.string.choose_model)), PICK);
                } catch (ActivityNotFoundException e) {
                    chooser = null;
                    return false;
                }
                return true;
            }
        });

        updater = new Updater(this);
        if (Updater.ACTION_STATUS.equals(getIntent().getAction())) updater.onStatus(getIntent());
        else takeIntent(getIntent());
        if (state != null) web.restoreState(state);
        else web.loadUrl(START);
        updater.check(false);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Updater.ACTION_STATUS.equals(intent.getAction())) { updater.onStatus(intent); return; }
        setIntent(intent);
        if (takeIntent(intent)) web.evaluateJavascript("window.openIncoming && openIncoming()", null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && chooser != null) {
            Uri[] r = null;
            if (res == RESULT_OK && data != null && data.getData() != null) r = new Uri[]{data.getData()};
            chooser.onReceiveValue(r);
            chooser = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private boolean takeIntent(Intent i) {
        if (i == null) return false;
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) u = i.getData();
        else if (Intent.ACTION_SEND.equals(i.getAction())) u = (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return false;
        incoming = u;
        incomingName = nameOf(u);
        return true;
    }

    private String nameOf(Uri u) {
        String n = null;
        if ("content".equals(u.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) n = c.getString(0);
            } catch (Exception e) {
            } finally {
                if (c != null) c.close();
            }
        }
        if (n == null) n = u.getLastPathSegment();
        if (n == null) n = "model";
        int slash = n.lastIndexOf('/');
        return slash >= 0 ? n.substring(slash + 1) : n;
    }

    private WebResourceResponse serve(String path) {
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        h.put("Access-Control-Allow-Origin", "*");
        try {
            if ("/incoming".equals(path)) {
                Uri u = incoming;
                if (u == null) return new WebResourceResponse("text/plain", null, 404, "Not Found", h, null);
                InputStream in = getContentResolver().openInputStream(u);
                return new WebResourceResponse("application/octet-stream", null, 200, "OK", h, in);
            }
            if (path == null || path.equals("/")) path = "/index.html";
            InputStream in = getAssets().open("www" + path);
            return new WebResourceResponse(mime(path), mime(path).startsWith("text") ? "utf-8" : null, 200, "OK", h, in);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", null, 404, "Not Found", h, null);
        }
    }

    private static String mime(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".wasm")) return "application/wasm";
        if (p.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    private class Bridge {
        @JavascriptInterface
        public boolean hasIncoming() { return incoming != null; }

        @JavascriptInterface
        public String incomingName() { return incomingName; }

        @JavascriptInterface
        public void saveSettings(String json) {
            getSharedPreferences("settings", MODE_PRIVATE).edit().putString("json", json).commit();
        }

        @JavascriptInterface
        public String loadSettings() {
            return getSharedPreferences("settings", MODE_PRIVATE).getString("json", null);
        }

        @JavascriptInterface
        public String version() { return updater.current(); }

        @JavascriptInterface
        public void checkUpdates() {
            runOnUiThread(new Runnable() { public void run() { updater.check(true); } });
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); }
            });
        }
    }
}
