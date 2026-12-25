package com.v2gurd.app

import android.app.*
import android.app.job.*
import android.content.*
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object News {
    // Fill in from Supabase: Project Settings > API
    private const val BASE = "https://psvesfkxtmlnjyhphsfs.supabase.co"
    private const val KEY = "sb_publishable_QClWgLVOmPGwPK_kTsL5UA_L0cNqJ4H"

    @JvmStatic fun start(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(9) == null) jobs.schedule(
            JobInfo.Builder(9, ComponentName(c, NewsJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15 * 60 * 1000L).setPersisted(true).build())
        thread { check(c.applicationContext) }
    }

    @JvmStatic fun cached(c: Context): String = c.getSharedPreferences("news", 0).getString("list", "[]")!!

    // Called when the app returns to the foreground, so admin changes show up without waiting for the job
    @JvmStatic fun refresh(c: Context) { val app = c.applicationContext; thread { check(app) } }

    fun check(c: Context) {
        try {
            val con = URL("$BASE/rest/v1/v2g_news?select=id,title,body,link&order=id.desc&limit=5").openConnection() as HttpURLConnection
            con.connectTimeout = 10000
            con.readTimeout = 10000
            con.setRequestProperty("apikey", KEY)
            val text = con.inputStream.bufferedReader().use { it.readText() }
            val top = JSONArray(text).optJSONObject(0)
            val prefs = c.getSharedPreferences("news", 0)
            prefs.edit().putString("list", text).apply()
            val nm = c.getSystemService(NotificationManager::class.java)
            // Remove the tray notification if its message was deleted or deactivated
            val list = JSONArray(text)
            if ((0 until list.length()).none { list.getJSONObject(it).getLong("id") == prefs.getLong("seen", 0) }) nm.cancel(3001)
            if (top == null || top.getLong("id") <= prefs.getLong("seen", 0)) return
            if (!nm.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("news", "پیام‌ها", NotificationManager.IMPORTANCE_DEFAULT))
            val link = top.optString("link").takeIf { it.startsWith("https://") } ?: "https://v2gurd.ir"
            val tap = PendingIntent.getActivity(c, 0, Intent(Intent.ACTION_VIEW, Uri.parse(link)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, "news") else Notification.Builder(c)
            nm.notify(3001, b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(top.getString("title"))
                .setContentText(if (top.isNull("body")) "" else top.optString("body")).setContentIntent(tap).setAutoCancel(true).build())
            prefs.edit().putLong("seen", top.getLong("id")).apply()
        } catch (e: Exception) {
            android.util.Log.w("V2GURD-News", "check failed", e)
        }
    }
}

class NewsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread { News.check(applicationContext); Updates.check(applicationContext); jobFinished(params, false) }
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}
