package com.v2gurd.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Base64
import android.util.Log
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class XrayVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var controller: CoreController? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val monitor = Executors.newSingleThreadScheduledExecutor()
    private var healthTask: ScheduledFuture<*>? = null
    private val generation = AtomicInteger()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdownTunnel("قطع شد", "تونل متوقف شد", startId)
            ACTION_START -> {
                val link = intent.getStringExtra(EXTRA_CONFIG).orEmpty()
                getSharedPreferences("v2", MODE_PRIVATE).edit().putString("last", link).apply()
                val run = generation.incrementAndGet()
                startForeground(NOTIFICATION_ID, notification("در حال راه‌اندازی موتور Xray"))
                publish("در حال راه‌اندازی", "در انتظار موتور Xray", false)
                worker.execute {
                    if (run != generation.get()) return@execute
                    try {
                        release()
                        startTunnel(link, run)
                    } catch (t: Throwable) {
                        Log.e("V2GURD-Xray", "VPN startup failed", t)
                        release()
                        if (run == generation.get()) {
                            publish("اتصال ناموفق", (t.message ?: t.javaClass.simpleName).take(400), false)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelfResult(startId)
                        }
                    }
                }
            }
            else -> stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun startTunnel(link: String, run: Int) {
        val config = XrayConfigBuilder.build(link, getSharedPreferences("v2", MODE_PRIVATE).getBoolean("iran", false))
        val assetDir = File(filesDir, "xray-assets").apply { mkdirs() }
        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(
            assetDir.absolutePath,
            xudpBaseKey()
        )

        val builder = Builder()
            .setSession("V2GURD")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .addRoute("0.0.0.0", 0)
            // Send IPv6 into the tunnel too, so it cannot bypass the VPN and expose the real IP.
            .addAddress("fd00:10:10::2", 128)
            .addRoute("::", 0)
        // Keeps Xray's own sockets outside the VPN to prevent a routing loop.
        builder.addDisallowedApplication(packageName)
        for (p in getSharedPreferences("v2", MODE_PRIVATE).getStringSet("bypass", emptySet()).orEmpty()) {
            if (p.isNotBlank() && p != packageName) try { builder.addDisallowedApplication(p) } catch (e: Exception) { Log.w("V2GURD-Xray", "bypass $p", e) }
        }
        val pfd = builder.establish() ?: error("اندروید رابط VPN را ایجاد نکرد")
        tun = pfd

        val callback = object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(code: Long, message: String?): Long {
                if (!message.isNullOrBlank()) Log.i("V2GURD-Xray", message)
                return 0
            }
        }
        val core = Libv2ray.newCoreController(callback)
        controller = core
        core.startLoop(config, pfd.fd)
        if (!core.isRunning) error("موتور Xray پس از StartLoop فعال نماند")

        publish("در حال بررسی اتصال", "موتور روشن است؛ آزمایش سرور", false)
        healthTask = monitor.scheduleWithFixedDelay({ checkHealth(core, run) }, 0, 10, TimeUnit.SECONDS)
    }

    // Xray requires xudp.basekey to be exactly 32 bytes, encoded as unpadded URL-safe Base64.
    private fun xudpBaseKey(): String {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "v2gurd-android"
        val key = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    // "Connected" means a real HTTPS request succeeded through the proxy outbound.
    private fun checkHealth(core: CoreController, run: Int) {
        if (run != generation.get()) return
        if (!core.isRunning) {
            shutdownTunnel("اتصال ناموفق", "هسته Xray متوقف شد", null)
            return
        }
        var delay = -1L
        var failure = ""
        for (url in TEST_URLS) {
            try {
                delay = core.measureDelay(url)
                if (delay >= 0) break
            } catch (e: Exception) {
                failure = e.message.orEmpty()
            }
        }
        if (run != generation.get()) return
        if (delay >= 0) publish("متصل", "تأخیر واقعی: $delay ms", true)
        else publish("سرور پاسخ نمی‌دهد", failure.take(200), false)
    }

    private fun publish(state: String, detail: String, connected: Boolean) {
        lastState = state
        lastDetail = detail
        lastConnected = connected
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName)
            .putExtra("state", state).putExtra("detail", detail).putExtra("connected", connected))
        if (connected) (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, notification("متصل"))
    }

    private fun notification(message: String): Notification {
        val channelId = "v2gurd_vpn"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(channelId, "V2GURD VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
        else Notification.Builder(this)
        return builder.setContentTitle("V2GURD")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .build()
    }

    @Synchronized
    private fun release() {
        healthTask?.cancel(false)
        healthTask = null
        try { controller?.stopLoop() } catch (e: Exception) { Log.w("V2GURD-Xray", "stopLoop", e) }
        controller = null
        try { tun?.close() } catch (e: Exception) { Log.w("V2GURD-Xray", "close tun", e) }
        tun = null
    }

    private fun shutdownTunnel(state: String, detail: String, startId: Int?) {
        val run = generation.incrementAndGet()
        worker.execute {
            release()
            if (run != generation.get()) return@execute
            publish(state, detail, false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (startId != null) stopSelfResult(startId) else stopSelf()
        }
    }

    override fun onRevoke() {
        shutdownTunnel("مجوز VPN لغو شد", "اندروید دسترسی VPN را لغو کرد", null)
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        release()
        worker.shutdown()
        monitor.shutdownNow()
        if (lastConnected) publish("قطع شد", "سرویس VPN بسته شد", false)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.v2gurd.app.START"
        const val ACTION_STOP = "com.v2gurd.app.STOP"
        const val ACTION_STATUS = "com.v2gurd.app.STATUS"
        const val EXTRA_CONFIG = "config"
        const val NOTIFICATION_ID = 2077
        private val TEST_URLS = arrayOf(
            "https://www.gstatic.com/generate_204", "https://cp.cloudflare.com/generate_204")
        @JvmField @Volatile var lastState = "آماده اتصال"
        @JvmField @Volatile var lastDetail = "Xray در انتظار"
        @JvmField @Volatile var lastConnected = false
    }
}
