package com.v2gurd.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class XrayVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var controller: CoreController? = null
    private val stopping = AtomicBoolean(false)
    @Volatile private var wanted = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                wanted = false
                stopTunnel()
                publish("قطع شد", "تونل متوقف شد")
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val link = intent.getStringExtra(EXTRA_CONFIG)
                if (link.isNullOrBlank()) {
                    publish("خطا", "کانفیگ خالی است")
                    stopSelf()
                    return START_NOT_STICKY
                }
                wanted = true
                startForeground(NOTIFICATION_ID, notification("در حال راه‌اندازی موتور Xray"))
                Thread({
                    try {
                        stopExistingTunnel()
                        startTunnel(link)
                    } catch (t: Throwable) {
                        Log.e("V2GURD-Xray", "VPN startup failed", t)
                        stopExistingTunnel()
                        val detail = (t.message ?: t.javaClass.simpleName).take(220)
                        publish("اتصال ناموفق", detail)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }, "V2GURD-Xray-Start").start()
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private fun startTunnel(link: String) {
        val config = XrayConfigBuilder.build(link)
        val assetDir = File(filesDir, "xray-assets").apply { mkdirs() }
        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(
            assetDir.absolutePath,
            Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "v2gurd-android"
        )

        val builder = Builder()
            .setSession("V2GURD")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .addRoute("0.0.0.0", 0)

        // Critical: keep Xray's own sockets outside this VPN to prevent a routing loop.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (e: Exception) {
            throw IllegalStateException("امکان مستثنا کردن خود برنامه از تونل وجود ندارد: ${e.message}")
        }

        val pfd = builder.establish() ?: error("اندروید رابط VPN را ایجاد نکرد")
        tun = pfd

        val callback = object : CoreCallbackHandler {
            override fun startup(): Long {
                publish("موتور روشن شد", "Xray Core شروع به کار کرد")
                return 0
            }
            override fun shutdown(): Long {
                if (wanted) publish("موتور متوقف شد", "هسته Xray خاموش شد")
                return 0
            }
            override fun onEmitStatus(code: Long, message: String?): Long {
                if (code != 0L && !message.isNullOrBlank()) publish("گزارش موتور", message)
                return 0
            }
        }

        val core = Libv2ray.newCoreController(callback)
        controller = core
        core.startLoop(config, pfd.fd)
        if (!core.isRunning) error("موتور Xray پس از StartLoop فعال نماند")

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification("موتور روشن است؛ در حال بررسی مسیر اتصال"))
        publish("موتور روشن است", "تونل ساخته شد؛ برای تأیید اینترنت، اتصال را آزمایش کن")
    }

    private fun publish(state: String, detail: String) {
        val intent = Intent(ACTION_STATUS).setPackage(packageName)
            .putExtra("state", state).putExtra("detail", detail)
        sendBroadcast(intent)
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

    private fun stopExistingTunnel() {
        try { controller?.stopLoop() } catch (e: Exception) { Log.w("V2GURD-Xray", "stopLoop", e) }
        controller = null
        try { tun?.close() } catch (e: Exception) { Log.w("V2GURD-Xray", "close tun", e) }
        tun = null
    }

    private fun stopTunnel() {
        if (!stopping.compareAndSet(false, true)) return
        try {
            stopExistingTunnel()
            stopForeground(STOP_FOREGROUND_REMOVE)
        } finally {
            stopping.set(false)
            stopSelf()
        }
    }

    override fun onRevoke() {
        wanted = false
        stopTunnel()
        publish("مجوز VPN لغو شد", "اندروید دسترسی VPN را لغو کرد")
        super.onRevoke()
    }

    override fun onDestroy() {
        wanted = false
        stopExistingTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.v2gurd.app.START"
        const val ACTION_STOP = "com.v2gurd.app.STOP"
        const val ACTION_STATUS = "com.v2gurd.app.STATUS"
        const val EXTRA_CONFIG = "config"
        const val NOTIFICATION_ID = 2077
    }
}
