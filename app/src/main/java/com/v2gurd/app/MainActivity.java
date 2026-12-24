package com.v2gurd.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {
    private static final int VPN_REQUEST = 701;
    private WebView webView;
    private String pendingConfig = "";
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String state = intent.getStringExtra("state");
            String detail = intent.getStringExtra("detail");
            notifyJs(state == null ? "نامشخص" : state, detail == null ? "" : detail);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        IntentFilter filter = new IntentFilter(XrayVpnService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, filter);
        }

        webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new Bridge(), "V2GURD");
        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
    }

    private void startVpn(String config) {
        pendingConfig = config == null ? "" : config.trim();
        if (pendingConfig.isEmpty()) {
            notifyJs("خطا", "کانفیگ خالی است");
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, VPN_REQUEST);
        else launchVpnService();
    }

    private void launchVpnService() {
        Intent i = new Intent(this, XrayVpnService.class);
        i.setAction(XrayVpnService.ACTION_START);
        i.putExtra(XrayVpnService.EXTRA_CONFIG, pendingConfig);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        notifyJs("در حال راه‌اندازی", "در انتظار پاسخ موتور Xray");
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK) launchVpnService();
            else notifyJs("مجوز رد شد", "اجازه ایجاد VPN داده نشد");
        }
    }

    private void notifyJs(String state, String detail) {
        if (webView != null) {
            String js = "window.nativeVpnStatus && window.nativeVpnStatus(" +
                    JSONObject.quote(state) + "," + JSONObject.quote(detail) + ")";
            webView.post(() -> webView.evaluateJavascript(js, null));
        }
    }

    private void fetchSubscription(String address) {
        io.execute(() -> {
            HttpURLConnection connection = null;
            try {
                java.net.URI parsed = new java.net.URI(address.trim());
                if (!"https".equalsIgnoreCase(parsed.getScheme()) || parsed.getUserInfo() != null) {
                    throw new IllegalArgumentException("فقط لینک HTTPS معتبر پذیرفته می‌شود");
                }
                URL url = parsed.toURL();
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("Accept", "text/plain, application/octet-stream, */*");
                connection.setRequestProperty("Accept-Encoding", "gzip");
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) throw new IllegalStateException("پاسخ سرور اشتراک: HTTP " + code);

                InputStream stream = connection.getInputStream();
                if ("gzip".equalsIgnoreCase(connection.getContentEncoding())) stream = new GZIPInputStream(stream);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read, total = 0;
                while ((read = stream.read(chunk)) != -1) {
                    total += read;
                    if (total > 2 * 1024 * 1024) throw new IllegalStateException("حجم پاسخ اشتراک بیش از ۲ مگابایت است");
                    buffer.write(chunk, 0, read);
                }
                stream.close();
                JSONArray servers = parseSubscription(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
                if (servers.length() == 0) throw new IllegalStateException("هیچ کانفیگ پشتیبانی‌شده‌ای در پاسخ پیدا نشد");
                final JSONArray result = servers;
                runOnUiThread(() -> {
                    if (webView != null) webView.evaluateJavascript("window.subscriptionLoaded(" + result.toString() + ")", null);
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "دریافت اشتراک ناموفق بود" : e.getMessage();
                runOnUiThread(() -> {
                    if (webView != null) webView.evaluateJavascript("window.subscriptionFailed(" + JSONObject.quote(message) + ")", null);
                });
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private JSONArray parseSubscription(String input) throws Exception {
        String body = input == null ? "" : input.trim().replace("\uFEFF", "");
        String decoded = body;
        if (!body.contains("://")) {
            String compact = body.replaceAll("\\s+", "");
            try {
                byte[] bytes;
                try { bytes = android.util.Base64.decode(compact, android.util.Base64.DEFAULT); }
                catch (Exception first) { bytes = android.util.Base64.decode(compact, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP); }
                String candidate = new String(bytes, StandardCharsets.UTF_8).trim();
                if (candidate.contains("://")) decoded = candidate;
            } catch (Exception ignored) { }
        }

        JSONArray out = new JSONArray();
        String[] lines = decoded.split("[\\r\\n]+");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            int comment = line.indexOf('#');
            String remark = comment >= 0 ? safeDecode(line.substring(comment + 1)) : "";
            String uri = comment >= 0 ? line.substring(0, comment) : line;
            uri = uri.trim();
            String protocol = "";
            if (uri.startsWith("vless://")) protocol = "VLESS";
            else if (uri.startsWith("vmess://")) protocol = "VMess";
            else if (uri.startsWith("trojan://")) protocol = "Trojan";
            else if (uri.startsWith("ss://")) protocol = "Shadowsocks";
            if (protocol.isEmpty()) continue;
            if (remark.isEmpty()) remark = protocol + " · " + (out.length() + 1);
            JSONObject item = new JSONObject();
            item.put("name", remark);
            item.put("protocol", protocol);
            item.put("uri", uri);
            out.put(item);
        }
        return out;
    }

    private String safeDecode(String value) {
        try { return java.net.URLDecoder.decode(value, "UTF-8"); }
        catch (Exception e) { return value; }
    }

    private class Bridge {
        @JavascriptInterface public void connect(String config) {
            runOnUiThread(() -> startVpn(config));
        }
        @JavascriptInterface public void disconnect() {
            Intent i = new Intent(MainActivity.this, XrayVpnService.class);
            i.setAction(XrayVpnService.ACTION_STOP);
            startService(i);
        }
        @JavascriptInterface public void loadSubscription(String url) {
            fetchSubscription(url);
        }
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(statusReceiver); } catch (Exception ignored) { }
        io.shutdownNow();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
