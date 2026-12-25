package com.v2gurd.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class UpdateActivity extends Activity {
    public static final String EXTRA_URL = "download_url";
    public static final String EXTRA_VERSION = "version";
    private TextView status;
    private ProgressBar progress;
    private File apkFile;
    private boolean downloaded = false;
    private boolean waitingForInstallPermission = false;
    private boolean installerLaunched = false;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(32, 32, 32, 32);
        status = new TextView(this);
        status.setText("در حال آماده‌سازی به‌روزرسانی...");
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.topMargin = 24;
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(progress, pp);
        setContentView(root);
        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null || !url.startsWith("https://")) { status.setText("آدرس دانلود معتبر نیست"); return; }
        download(url);
    }

    private void download(String address) {
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(address).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) throw new IllegalStateException("دانلود ناموفق بود: HTTP " + code);
                long length = c.getContentLengthLong();
                if (length > 200L * 1024L * 1024L) throw new IllegalStateException("حجم فایل غیرمجاز است");
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) throw new IllegalStateException("فضای ذخیره‌سازی در دسترس نیست");
                if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("ساخت پوشه دانلود ممکن نشد");
                apkFile = new File(dir, "V2GURD-update.apk");
                long total = 0;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > 200L * 1024L * 1024L) throw new IllegalStateException("حجم فایل بیش از حد مجاز است");
                        out.write(buffer, 0, n);
                        if (length > 0) {
                            int pct = (int) Math.min(100, total * 100 / length);
                            runOnUiThread(() -> progress.setProgress(pct));
                        }
                    }
                }
                if (!apkFile.isFile() || apkFile.length() < 1024) throw new IllegalStateException("فایل APK ناقص دریافت شد");
                downloaded = true;
                runOnUiThread(() -> { status.setText("دانلود کامل شد؛ در حال باز کردن نصب‌کننده اندروید..."); installOrRequestPermission(); });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "خطا در دانلود به‌روزرسانی" : e.getMessage();
                runOnUiThread(() -> status.setText(message));
            } finally { if (c != null) c.disconnect(); }
        }, "V2GURD-Updater-Download").start();
    }

    @SuppressWarnings("deprecation")
    private boolean sameSigner(java.io.File file) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            int flag = android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo apk = pm.getPackageArchiveInfo(file.getPath(), flag);
            return apk != null && getPackageName().equals(apk.packageName)
                && java.util.Arrays.equals(apk.signatures, pm.getPackageInfo(getPackageName(), flag).signatures);
        } catch (Exception e) { return false; }
    }

    private void installOrRequestPermission() {
        if (!downloaded || apkFile == null) return;
        if (!sameSigner(apkFile)) {
            apkFile.delete();
            downloaded = false;
            android.widget.Toast.makeText(this, "امضای فایل معتبر نیست؛ نصب لغو شد", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            status.setText("برای نصب آپدیت، اجازه نصب از این برنامه را فعال کن و به برنامه برگرد.");
            waitingForInstallPermission = true;
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(settings);
            return;
        }
        if (installerLaunched) return;
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            installerLaunched = true;
            startActivity(install);
        } catch (Exception e) {
            status.setText("باز کردن نصب‌کننده ممکن نشد: " + e.getMessage());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForInstallPermission && downloaded && apkFile != null && android.os.Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) {
            waitingForInstallPermission = false;
            installOrRequestPermission();
        }
    }
}
