package vn.kimocheese.posprinter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Dịch vụ chạy nền trên máy POS: cứ 2 giây hỏi Supabase có đơn chờ in không,
 * in từng tem, báo kết quả; 15 giây gửi "nhịp tim" để web biết máy in còn sống.
 */
class PrintService : Service() {

    companion object {
        @Volatile var running = false
        @Volatile var lastStatus = "Chưa chạy"

        fun start(c: Context) {
            val i = Intent(c, PrintService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, PrintService::class.java))
        }
    }

    @Volatile private var stopRequested = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, buildNotification("Đang chờ đơn…"))
        if (worker?.isAlive != true) {
            stopRequested = false
            acquireLocks()
            worker = Thread({ loop() }, "print-loop").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        worker?.interrupt()
        running = false
        lastStatus = "Đã dừng"
        try { wakeLock?.release() } catch (ignored: Exception) {}
        try { wifiLock?.release() } catch (ignored: Exception) {}
        Logger.log("⏹ Dịch vụ in đã dừng")
        super.onDestroy()
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kimocheese:print").apply { acquire() }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kimocheese:wifi").apply { acquire() }
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("print", "Dịch vụ in tem", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "print")
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        return b.setContentTitle("Kimocheese In Tem")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun setStatus(s: String) {
        lastStatus = s
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, buildNotification(s))
        } catch (ignored: Exception) {}
    }

    private fun version(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    private fun loop() {
        running = true
        val usb = getSystemService(Context.USB_SERVICE) as UsbManager
        val api = Api(Config.email(this), Config.password(this))
        val ver = version()
        var lastBeat = 0L
        var lastErr: String? = null
        var backoff = Config.POLL_MS
        Logger.log("▶ Dịch vụ in bắt đầu (v$ver)")

        while (!stopRequested) {
            try {
                val port = LabelPrinter.findPrinter(usb)
                val printerErr = when {
                    port == null -> "Không thấy máy in USB"
                    !usb.hasPermission(port.device) -> "Chưa cấp quyền USB"
                    else -> null
                }

                val now = System.currentTimeMillis()
                if (now - lastBeat > Config.HEARTBEAT_MS) {
                    api.heartbeat(printerErr == null, printerErr ?: lastErr, ver)
                    lastBeat = now
                }

                if (printerErr != null) {
                    setStatus("⚠️ $printerErr")
                } else {
                    val jobs = api.pendingJobs()
                    if (jobs.isEmpty()) setStatus("Đang chờ đơn…")
                    for (j in jobs) {
                        if (stopRequested) break
                        val data = LabelPrinter.buildTspl(
                            Config.labelW(this), Config.labelH(this),
                            LabelPrinter.linesForJob(j), Config.invert(this)
                        )
                        val err = LabelPrinter.send(usb, port!!, data)
                        api.markPrinted(j.id, err == null, err)
                        if (err == null) {
                            Logger.log("🖨 In #${j.orderNo}: ${j.title} – ${LabelPrinter.money(j.total)}")
                            setStatus("Đã in #${j.orderNo}")
                            lastErr = null
                        } else {
                            Logger.log("❌ #${j.orderNo} in lỗi: $err")
                            lastErr = err
                        }
                        Thread.sleep(300)
                    }
                }
                backoff = Config.POLL_MS
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                val msg = "${e.javaClass.simpleName}: ${e.message}"
                if (msg != lastErr) Logger.log("⚠️ $msg")
                lastErr = msg
                setStatus("⚠️ Mất kết nối, thử lại…")
                backoff = minOf(backoff * 2, 30_000L)
            }
            try { Thread.sleep(backoff) } catch (e: InterruptedException) { break }
        }
        running = false
    }
}
