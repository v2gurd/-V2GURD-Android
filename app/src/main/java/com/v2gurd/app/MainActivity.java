package com.v2gurd.app;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final int VPN_REQUEST = 701;
    private WebView webView;
    private String pendingConfig = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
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
        pendingConfig = config;
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) startActivityForResult(prepare, VPN_REQUEST);
        else launchVpnService();
    }

    private void launchVpnService() {
        Intent i = new Intent(this, XrayVpnService.class);
        i.setAction(XrayVpnService.ACTION_START);
        i.putExtra(XrayVpnService.EXTRA_CONFIG, pendingConfig);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        notifyJs("در حال اتصال", "Xray Core");
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK) launchVpnService();
            else notifyJs("مجوز VPN داده نشد", "اتصال متوقف شد");
        }
    }

    private void notifyJs(String state, String detail) {
        if (webView != null) {
            String js = "nativeVpnStatus(" + org.json.JSONObject.quote(state) + "," +
                    org.json.JSONObject.quote(detail) + ")";
            webView.post(() -> webView.evaluateJavascript(js, null));
        }
    }

    private class Bridge {
        @JavascriptInterface public void connect(String config) {
            runOnUiThread(() -> startVpn(config));
        }
        @JavascriptInterface public void disconnect() {
            runOnUiThread(() -> {
                stopService(new Intent(MainActivity.this, XrayVpnService.class));
                notifyJs("قطع شد", "Xray متوقف شد");
            });
        }
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
