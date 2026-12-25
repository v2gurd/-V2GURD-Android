package com.v2gurd.app

import android.app.*
import android.content.*
import android.os.Build
import com.google.firebase.messaging.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Updates {
    private const val URL_JSON = "https://github.com/v2gurd/-V2GURD-Android/releases/latest/download/version.json"
    private fun prefs(c: Context) = c.getSharedPreferences("updater", 0)

    @JvmStatic fun subscribe() {
        try { FirebaseMessaging.getInstance().subscribeToTopic("updates") } catch (e: Exception) {}
    }

    /** Newer version info (fresh or cached), or null. Works offline from cache. */
    @JvmStatic fun pending(c: Context): JSONObject? = try {
        JSONObject(prefs(c).getString("json", "")!!).takeIf { it.getLong("versionCode") > current(c) }
    } catch (e: Exception) { null }

    @JvmStatic fun forced(c: Context, j: JSONObject) = current(c) < j.optLong("minVersionCode", 0)

    @Suppress("DEPRECATION")
    private fun current(c: Context): Long {
        val p = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
    }

    @JvmStatic fun intent(c: Context, j: JSONObject) = Intent(c, UpdateActivity::class.java)
        .putExtra(UpdateActivity.EXTRA_URL, j.getString("url"))
        .putExtra(UpdateActivity.EXTRA_VERSION, j.getString("versionName"))

    /** Blocking: call off the main thread. */
    @JvmStatic fun check(c: Context) {
        try {
            val con = URL(URL_JSON).openConnection() as HttpURLConnection
            con.connectTimeout = 10000
            con.readTimeout = 10000
            con.useCaches = false
            val text = con.inputStream.bufferedReader().use { it.readText() }
            if (!JSONObject(text).getString("url").startsWith("https://")) return
            prefs(c).edit().putString("json", text).apply()
            notifyOnce(c)
        } catch (e: Exception) {}
    }

    @Synchronized private fun notifyOnce(c: Context) {
        val j = pending(c) ?: return
        val code = j.getLong("versionCode")
        val nm = c.getSystemService(NotificationManager::class.java)
        if (code <= prefs(c).getLong("notified", 0) || !nm.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("updates", "به‌روزرسانی", NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(c, 1, intent(c, j), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, "updates") else Notification.Builder(c)
        val body = j.optString("message") + "\nنسخه " + j.getString("versionName") + "\n" + j.optString("notes")
        nm.notify(3002, b.setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("V2GURD | آپدیت جدید منتشر شد").setContentText(j.optString("message"))
            .setStyle(Notification.BigTextStyle().bigText(body)).setContentIntent(tap).setAutoCancel(true).build())
        prefs(c).edit().putLong("notified", code).apply()
    }
}

class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(m: RemoteMessage) = Updates.check(applicationContext)
    override fun onNewToken(token: String) = Updates.subscribe()
}
