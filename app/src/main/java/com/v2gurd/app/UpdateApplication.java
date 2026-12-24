package com.v2gurd.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UpdateApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private static final String RELEASE_API = "https://api.github.com/repos/v2gurd/-V2GURD-Android/releases/latest";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Activity foreground;
    private boolean checking = false;
    private boolean dialogShowing = false;
    private String pendingVersion;
    private String pendingUrl;

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (activity instanceof UpdateActivity) return;
        foreground = activity;
        long last = getSharedPreferences("updater", MODE_PRIVATE).getLong("last_check", 0L);
        if (System.currentTimeMillis() - last > 6L * 60L * 60L * 1000L) checkForUpdate();
        else showPendingIfPossible();
    }

    private void checkForUpdate() {
        if (checking) return;
        checking = true;
        getSharedPreferences("updater", MODE_PRIVATE).edit().putLong("last_check", System.currentTimeMillis()).apply();
        executor.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(RELEASE_API).openConnection();
                c.setConnectTimeout(12000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "V2GURD-Android-Updater");
                int code = c.getResponseCode();
                if (code != 200) throw new IllegalStateException("GitHub HTTP " + code);
                StringBuilder body = new StringBuilder();
                try (InputStream in = c.getInputStream(); BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                }
                JSONObject release = new JSONObject(body.toString());
                if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) return;
                String tag = release.optString("tag_name", "").replaceFirst("^[vV]", "");
                String url = findApk(release.optJSONArray("assets"));
                String current = getCurrentVersion();
                if (!tag.isEmpty() && !url.isEmpty() && compareVersions(tag, current) > 0) {
                    pendingVersion = tag;
                    pendingUrl = url;
                    main.post(this::showPendingIfPossible);
                }
            } catch (Exception ignored) {
                // Update checks are non-blocking; VPN use must continue if GitHub is unavailable.
            } finally {
                if (c != null) c.disconnect();
                checking = false;
            }
        });
    }

    private String findApk(JSONArray assets) {
        if (assets == null) return "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && "V2GURD.apk".equalsIgnoreCase(asset.optString("name")))
                return asset.optString("browser_download_url", "");
        }
        return "";
    }

    private String getCurrentVersion() {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            return p.versionName == null ? "0" : p.versionName;
        } catch (Exception e) { return "0"; }
    }

    private int compareVersions(String a, String b) {
        String[] x = a.split("[.-]");
        String[] y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? number(x[i]) : 0;
            int yi = i < y.length ? number(y[i]) : 0;
            if (xi != yi) return Integer.compare(xi, yi);
        }
        return 0;
    }

    private int number(String value) {
        try { return Integer.parseInt(value.replaceAll("[^0-9].*$", "")); }
        catch (Exception e) { return 0; }
    }

    private void showPendingIfPossible() {
        if (foreground == null || foreground.isFinishing() || dialogShowing || pendingUrl == null) return;
        dialogShowing = true;
        new AlertDialog.Builder(foreground)
            .setTitle("نسخه جدید V2GURD آماده است")
            .setMessage("نسخه " + pendingVersion + " منتشر شده است. می‌خواهی همین حالا داخل برنامه دانلود و نصبش کنی؟")
            .setCancelable(true)
            .setNegativeButton("بعداً", (d, w) -> { dialogShowing = false; })
            .setPositiveButton("دانلود و به‌روزرسانی", (d, w) -> {
                dialogShowing = false;
                Intent i = new Intent(foreground, UpdateActivity.class);
                i.putExtra(UpdateActivity.EXTRA_URL, pendingUrl);
                i.putExtra(UpdateActivity.EXTRA_VERSION, pendingVersion);
                foreground.startActivity(i);
            })
            .setOnCancelListener(d -> dialogShowing = false)
            .show();
    }

    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) { if (foreground == a) foreground = null; }
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) { if (foreground == a) foreground = null; }
}
