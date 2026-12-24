package com.v2gurd.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class XrayVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var controller: CoreController? = null
    private val stopping = AtomicBoolean(false)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopTunnel(); return START_NOT_STICKY }
        if (intent?.action != ACTION_START) return START_NOT_STICKY
        val configLink = intent.getStringExtra(EXTRA_CONFIG) ?: return START_NOT_STICKY
        startForeground(NOTIFICATION_ID, notification("در حال راه‌اندازی موتور Xray"))
        Thread {
            try {
                startTunnel(configLink)
            } catch (e: Exception) {
                stopTunnel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun startTunnel(link: String) {
        val config = XrayConfigBuilder.build(link)
        val assetDir = File(filesDir, "xray-assets").apply { mkdirs() }
        copyAssetIfPresent("geoip.dat", File(assetDir, "geoip.dat"))
        copyAssetIfPresent("geosite.dat", File(assetDir, "geosite.dat"))
        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(assetDir.absolutePath, Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "v2gurd-android")

        val pfd = Builder()
            .setSession("V2GURD")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .addRoute("0.0.0.0", 0)
            .establish() ?: error("Android did not establish the VPN interface")
        tun = pfd
        val callback = object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(code: Long, message: String?): Long = 0
        }
        val core = Libv2ray.newCoreController(callback)
        controller = core
        core.startLoop(config, pfd.fd)
        if (!core.isRunning) error("Xray core did not enter running state")
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification("V2GURD متصل است"))
    }

    private fun copyAssetIfPresent(name: String, target: File) {
        if (target.exists()) return
        try {
            assets.open(name).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        } catch (_: Exception) { /* assets are fetched by the CI workflow */ }
    }

    private fun notification(message: String): Notification {
        val channelId = "v2gurd_vpn"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(channelId, "V2GURD VPN", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else Notification.Builder(this)
        return builder.setContentTitle("V2GURD").setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done).setOngoing(true).build()
    }

    private fun stopTunnel() {
        if (!stopping.compareAndSet(false, true)) return
        try { controller?.stopLoop() } catch (_: Exception) {}
        controller = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        stopping.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() { stopTunnel(); super.onRevoke() }
    override fun onDestroy() { stopTunnel(); super.onDestroy() }

    companion object {
        const val ACTION_START = "com.v2gurd.app.START"
        const val ACTION_STOP = "com.v2gurd.app.STOP"
        const val EXTRA_CONFIG = "config"
        const val NOTIFICATION_ID = 2077
    }
}
