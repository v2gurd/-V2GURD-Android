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
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {
    private static final android.os.Handler sleeper = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final int VPN_REQUEST = 701;
    private WebView webView;
    private String pendingConfig = "";
    private final ExecutorService io = Executors.newFixedThreadPool(4);

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String state = intent.getStringExtra("state");
            String detail = intent.getStringExtra("detail");
            notifyJs(state == null ? "نامشخص" : state, detail == null ? "" : detail,
                    intent.getBooleanExtra("connected", false));
        }
    };

    private android.webkit.ValueCallback<android.net.Uri[]> filePick;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        IntentFilter filter = new IntentFilter(XrayVpnService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusReceiver, filter);
        webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, android.webkit.ValueCallback<android.net.Uri[]> cb, FileChooserParams p) {
                if (filePick != null) filePick.onReceiveValue(null);
                filePick = cb;
                try { startActivityForResult(p.createIntent(), 77); } catch (Exception e) { filePick = null; return false; }
                return true;
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                notifyJs(XrayVpnService.lastState, XrayVpnService.lastDetail, XrayVpnService.lastConnected);
            }
        });
        webView.addJavascriptInterface(new Bridge(), "V2GURD");
        setContentView(webView);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);
        webView.loadUrl("file:///android_asset/index.html");
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 55);
        News.start(this);
    }

    private void startVpn(String config) {
        pendingConfig = config == null ? "" : config.trim();
        if (pendingConfig.isEmpty()) { notifyJs("خطا", "کانفیگ خالی است", false); return; }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, VPN_REQUEST);
        else launchVpnService();
    }

    private void launchVpnService() {
        Intent i = new Intent(this, XrayVpnService.class);
        i.setAction(XrayVpnService.ACTION_START);
        i.putExtra(XrayVpnService.EXTRA_CONFIG, pendingConfig);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 77) {
            if (filePick != null) filePick.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            filePick = null;
            return;
        }
        com.google.zxing.integration.android.IntentResult qr = com.google.zxing.integration.android.IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (qr != null) {
            if (qr.getContents() != null) webView.evaluateJavascript("qrResult(" + JSONObject.quote(qr.getContents()) + ")", null);
            return;
        }
        if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK) launchVpnService();
            else notifyJs("مجوز رد شد", "اجازه ایجاد VPN داده نشد", false);
        }
    }

    private void notifyJs(String state, String detail, boolean connected) {
        if (webView != null) {
            String js = "window.nativeVpnStatus && window.nativeVpnStatus(" +
                    JSONObject.quote(state) + "," + JSONObject.quote(detail) + "," + connected + ")";
            webView.post(() -> webView.evaluateJavascript(js, null));
        }
    }

    private void fetchSubscription(String address, boolean vip) {
        io.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URI parsed = new URI(address.trim());
                if (!"https".equalsIgnoreCase(parsed.getScheme()) || parsed.getUserInfo() != null)
                    throw new IllegalArgumentException("فقط لینک HTTPS معتبر پذیرفته می‌شود");
                connection = (HttpURLConnection) parsed.toURL().openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("Accept", "text/plain, application/octet-stream, */*");
                connection.setRequestProperty("Accept-Encoding", "gzip");
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) throw new IllegalStateException("پاسخ سرور اشتراک: HTTP " + code);
                final String info = connection.getHeaderField("subscription-userinfo");
                if (!vip) webView.post(() -> webView.evaluateJavascript("window.subInfo&&subInfo(" + JSONObject.quote(info == null ? "" : info) + ")", null));
                InputStream stream = connection.getInputStream();
                if ("gzip".equalsIgnoreCase(connection.getContentEncoding())) stream = new GZIPInputStream(stream);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192]; int read, total = 0;
                while ((read = stream.read(chunk)) != -1) {
                    total += read;
                    if (total > 2 * 1024 * 1024) throw new IllegalStateException("حجم پاسخ اشتراک بیش از ۲ مگابایت است");
                    buffer.write(chunk, 0, read);
                }
                stream.close();
                JSONArray servers = parseSubscription(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
                if (servers.length() == 0) throw new IllegalStateException("هیچ کانفیگ پشتیبانی‌شده‌ای در پاسخ پیدا نشد");
                final JSONArray result = servers;
                runOnUiThread(() -> { if (webView != null) webView.evaluateJavascript(vip ? "window.vipLoaded(" + JSONObject.quote(info == null ? "" : info) + "," + result + ")" : "window.subscriptionLoaded(" + result + ")", null); });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "دریافت اشتراک ناموفق بود" : e.getMessage();
                runOnUiThread(() -> { if (webView != null) webView.evaluateJavascript(vip ? "window.vipLoaded('',null)" : "window.subscriptionFailed(" + JSONObject.quote(message) + ")", null); });
            } finally { if (connection != null) connection.disconnect(); }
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
        for (String rawLine : decoded.split("[\\r\\n]+")) {
            String line = rawLine.trim();
            int comment = line.indexOf('#');
            String remark = comment >= 0 ? safeDecode(line.substring(comment + 1)) : "";
            String uri = (comment >= 0 ? line.substring(0, comment) : line).trim();
            String protocol = "";
            if (uri.startsWith("vless://")) protocol = "VLESS";
            else if (uri.startsWith("vmess://")) protocol = "VMess";
            else if (uri.startsWith("trojan://")) protocol = "Trojan";
            else if (uri.startsWith("ss://")) protocol = "Shadowsocks";
            if (protocol.isEmpty()) continue;
            if (remark.isEmpty() && protocol.equals("VMess")) {
                try {
                    String b64 = uri.substring(8).replace('-', '+').replace('_', '/');
                    remark = new JSONObject(new String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), StandardCharsets.UTF_8)).optString("ps");
                } catch (Exception ignored) { }
            }
            if (remark.isEmpty()) remark = protocol + " · " + (out.length() + 1);
            JSONObject item = new JSONObject().put("name", remark).put("protocol", protocol).put("uri", uri);
            out.put(item);
        }
        return out;
    }

    private String safeDecode(String value) {
        try { return java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8"); }
        catch (Exception e) { return value; }
    }

    // TCP connect latency: a practical reachability/latency estimate, not ICMP ping.
    private void pingServer(String link, int index) {
        io.execute(() -> {
            long started = System.nanoTime();
            try {
                HostPort endpoint = endpointFor(link);
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(endpoint.host, endpoint.port), 4500);
                }
                long ms = (System.nanoTime() - started) / 1_000_000L;
                sendPingResult(index, ms, false);
            } catch (Exception e) {
                sendPingResult(index, -1, true);
            }
        });
    }

    private static class HostPort {
        final String host; final int port;
        HostPort(String h, int p) { host = h; port = p; }
    }

    private HostPort endpointFor(String link) throws Exception {
        String raw = link.trim();
        if (raw.startsWith("vmess://")) {
            String encoded = raw.substring(8).split("#", 2)[0];
            StringBuilder padBuilder = new StringBuilder(encoded);
            while (padBuilder.length() % 4 != 0) padBuilder.append("=");
            String padded = padBuilder.toString();
            byte[] data;
            try { data = android.util.Base64.decode(padded, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP); }
            catch (Exception e) { data = android.util.Base64.decode(padded, android.util.Base64.DEFAULT); }
            JSONObject vmess = new JSONObject(new String(data, StandardCharsets.UTF_8));
            String host = vmess.optString("add");
            int port = vmess.optInt("port", 443);
            if (host.isEmpty() || port < 1 || port > 65535) throw new IllegalArgumentException("VMess endpoint invalid");
            return new HostPort(host, port);
        }
        if (raw.startsWith("ss://")) {
            String rest = raw.substring(5).split("#", 2)[0];
            URI u;
            try {
                u = new URI("ss://" + rest);
                if (u.getHost() != null && u.getPort() > 0) return new HostPort(u.getHost(), u.getPort());
            } catch (Exception ignored) { }
            String decoded = new String(android.util.Base64.decode(rest, android.util.Base64.DEFAULT), StandardCharsets.UTF_8);
            u = new URI("ss://" + decoded);
            if (u.getHost() == null || u.getPort() < 1) throw new IllegalArgumentException("Shadowsocks endpoint invalid");
            return new HostPort(u.getHost(), u.getPort());
        }
        URI u = new URI(raw);
        if (u.getHost() == null || u.getPort() < 1 || u.getPort() > 65535)
            throw new IllegalArgumentException("Server address/port missing");
        return new HostPort(u.getHost(), u.getPort());
    }

    private void sendPingResult(int index, long ms, boolean failed) {
        if (webView == null) return;
        String js = "window.serverPingResult && window.serverPingResult(" + index + "," + ms + "," + failed + ")";
        webView.post(() -> { if (webView != null) webView.evaluateJavascript(js, null); });
    }

    private class Bridge {
        @JavascriptInterface public void connect(String config) { runOnUiThread(() -> startVpn(config)); }
        @JavascriptInterface public void scanQr() {
            runOnUiThread(() -> new com.google.zxing.integration.android.IntentIntegrator(MainActivity.this).setOrientationLocked(false).setPrompt("QR لینک اشتراک را اسکن کنید").initiateScan());
        }
        @JavascriptInterface public String stats() {
            int uid = android.os.Process.myUid();
            return android.net.TrafficStats.getUidRxBytes(uid) + "," + android.net.TrafficStats.getUidTxBytes(uid) + "," + (XrayVpnService.lastConnected ? 1 : 0);
        }
        @JavascriptInterface public String apps() {
            org.json.JSONArray out = new org.json.JSONArray();
            java.util.Set<String> off = getSharedPreferences("v2", MODE_PRIVATE).getStringSet("bypass", new java.util.HashSet<>());
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(main, 0)) {
                String p = r.activityInfo.packageName;
                if (p.equals(getPackageName())) continue;
                try { out.put(new JSONObject().put("p", p).put("n", r.loadLabel(getPackageManager()).toString()).put("off", off.contains(p))); }
                catch (org.json.JSONException ignored) { }
            }
            return out.toString();
        }
        @JavascriptInterface public void setBypass(String csv) {
            getSharedPreferences("v2", MODE_PRIVATE).edit().putStringSet("bypass", new java.util.HashSet<>(java.util.Arrays.asList(csv.split(",")))).apply();
        }
        @JavascriptInterface public void setIran(boolean on) { getSharedPreferences("v2", MODE_PRIVATE).edit().putBoolean("iran", on).apply(); }
        @JavascriptInterface public void copy(String text) {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("V2GURD", text));
        }
        @JavascriptInterface public String qr(String text) {
            try {
                android.graphics.Bitmap b = new com.journeyapps.barcodescanner.BarcodeEncoder().encodeBitmap(text, com.google.zxing.BarcodeFormat.QR_CODE, 600, 600);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                return "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
            } catch (Exception e) { return ""; }
        }
        @JavascriptInterface public void speedTest() {
            new Thread(() -> {
                double mbps = -1;
                String host = "speed.cloudflare.com";
                try (java.net.Socket raw = new java.net.Socket("127.0.0.1", 10871)) {
                    raw.setSoTimeout(15000);
                    String auth = android.util.Base64.encodeToString(("v2:" + XrayConfigBuilder.INSTANCE.getTestPass()).getBytes(), android.util.Base64.NO_WRAP);
                    raw.getOutputStream().write(("CONNECT " + host + ":443 HTTP/1.1\r\nHost: " + host + ":443\r\nProxy-Authorization: Basic " + auth + "\r\n\r\n").getBytes());
                    StringBuilder head = new StringBuilder();
                    int c;
                    while (head.indexOf("\r\n\r\n") < 0 && (c = raw.getInputStream().read()) >= 0) head.append((char) c);
                    if (!head.toString().contains(" 200")) throw new java.io.IOException("proxy");
                    javax.net.ssl.SSLSocket tls = (javax.net.ssl.SSLSocket) ((javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault()).createSocket(raw, host, 443, true);
                    javax.net.ssl.SSLParameters params = tls.getSSLParameters();
                    params.setEndpointIdentificationAlgorithm("HTTPS");
                    tls.setSSLParameters(params);
                    tls.getOutputStream().write(("GET /__down?bytes=5000000 HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n").getBytes());
                    long start = System.nanoTime(), total = 0;
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = tls.getInputStream().read(buf)) > 0 && System.nanoTime() - start < 10_000_000_000L) total += n;
                    if (total > 100000) mbps = total * 8 / 1e6 / ((System.nanoTime() - start) / 1e9);
                } catch (Exception ignored) { }
                final double result = mbps;
                webView.post(() -> webView.evaluateJavascript("speedResult(" + result + ")", null));
            }).start();
        }
        @JavascriptInterface public void sleepTimer(int minutes) {
            runOnUiThread(() -> {
                sleeper.removeCallbacksAndMessages(null);
                if (minutes > 0) sleeper.postDelayed(() -> getApplicationContext().startService(
                        new Intent(getApplicationContext(), XrayVpnService.class).setAction(XrayVpnService.ACTION_STOP)), minutes * 60000L);
            });
        }
        @JavascriptInterface public String news() { return News.cached(MainActivity.this); }
        @JavascriptInterface public void openLink(String url) {
            if (url.startsWith("https://")) runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))));
        }
        @JavascriptInterface public void openSite() {
            runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://v2gurd.ir"))));
        }
        @JavascriptInterface public void disconnect() {
            Intent i = new Intent(MainActivity.this, XrayVpnService.class);
            i.setAction(XrayVpnService.ACTION_STOP);
            startService(i);
        }
        @JavascriptInterface public String appVersion() { return BuildConfig.VERSION_NAME + " (" + BuildConfig.GIT_SHA + ")"; }
        @JavascriptInterface public void loadSubscription(String url) { fetchSubscription(url, false); }
        @JavascriptInterface public void vipSub(String url) { fetchSubscription(url, true); }
        @JavascriptInterface public void pingServer(String uri, int index) { MainActivity.this.pingServer(uri, index); }
    }

    @Override protected void onResume() {
        super.onResume();
        News.refresh(this);
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(statusReceiver); } catch (Exception ignored) { }
        io.shutdownNow();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
