package com.v2gurd.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UpdateApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Activity foreground;
    private AlertDialog dialog;
    private long dismissed;

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
        Updates.subscribe();
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { refresh(); }
        });
    }

    @Override public void onActivityResumed(Activity activity) {
        if (activity instanceof UpdateActivity) return;
        foreground = activity;
        show();
        refresh();
    }

    private void refresh() {
        executor.execute(() -> { Updates.check(this); main.post(this::show); });
    }

    private void show() {
        if (foreground == null || foreground.isFinishing() || (dialog != null && dialog.isShowing())) return;
        JSONObject j = Updates.pending(this);
        if (j == null) return;
        boolean force = Updates.forced(this, j);
        long code = j.optLong("versionCode");
        if (!force && code == dismissed) return;
        Activity a = foreground;
        AlertDialog.Builder d = new AlertDialog.Builder(a)
            .setTitle("نسخه جدید V2GURD آماده است")
            .setMessage(j.optString("message") + "\n\nنسخه " + j.optString("versionName") + "\n" + j.optString("notes"))
            .setCancelable(false)
            .setPositiveButton("دانلود و به‌روزرسانی", (x, w) -> a.startActivity(Updates.intent(a, j)));
        if (!force) d.setNegativeButton("بعداً", (x, w) -> dismissed = code);
        dialog = d.show();
    }

    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) { if (foreground == a) foreground = null; }
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) { if (foreground == a) foreground = null; }
}
