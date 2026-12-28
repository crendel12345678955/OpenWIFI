package com.openwifi.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.openwifi.app.AppPrefs
import com.openwifi.app.MainActivity
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

class OpenWifiVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.openwifi.app.START"
        const val ACTION_STOP = "com.openwifi.app.STOP"
        const val BROADCAST_STATUS = "com.openwifi.app.STATUS"
        const val EXTRA_RUNNING = "running"
        const val EXTRA_LOG = "log"

        private const val CHANNEL_ID = "openwifi_vpn_channel"
        private const val NOTIFICATION_ID = 101
        private const val SOCKS_HOST = "127.0.0.1"
        private const val SOCKS_PORT = 1080

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastLog: String = "Готов к работе."
            private set
    }

    private var tunInterface: ParcelFileDescriptor? = null
    private var ciadpiProcess: Process? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (!isRunning) {
                    startVpn()
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startVpn() {
        createNotificationChannel()
        val notification = buildNotification("Подключение OpenWIFI...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        Thread {
            try {
                emitStatus(false, "Запуск движка ByeDPI...")

                val ciadpiBin = File(applicationInfo.nativeLibraryDir, "libciadpi.so")
                if (!ciadpiBin.exists()) {
                    throw IllegalStateException("Файл движка libciadpi.so не найден")
                }

                val extraArgs = splitArgs(AppPrefs.getCmdArgs(this))
                val command = mutableListOf(
                    ciadpiBin.absolutePath,
                    "-i", SOCKS_HOST,
                    "-p", SOCKS_PORT.toString()
                )
                command.addAll(extraArgs)

                val pb = ProcessBuilder(command)
                pb.redirectErrorStream(true)
                ciadpiProcess = pb.start()

                // Wait until local SOCKS5 proxy is listening
                var ready = false
                for (attempt in 1..25) {
                    if (ciadpiProcess?.isAlive != true) {
                        val err = ciadpiProcess?.inputStream?.bufferedReader()?.readText().orEmpty()
                        throw IllegalStateException("ByeDPI завершился с ошибкой: $err")
                    }
                    try {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(SOCKS_HOST, SOCKS_PORT), 200)
                        }
                        ready = true
                        break
                    } catch (_: Exception) {
                        Thread.sleep(150)
                    }
                }

                if (!ready) {
                    throw IllegalStateException("Локальный прокси не отвечает на порту $SOCKS_PORT")
                }

                val dns1 = AppPrefs.getDns1(this)
                val dns2 = AppPrefs.getDns2(this)
                val ipv6 = AppPrefs.isIpv6Enabled(this)

                val builder = Builder()
                    .setSession("OpenWIFI")
                    .setMtu(8500)
                    .addAddress("10.10.14.1", 32)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer(dns1)

                if (dns2.isNotEmpty()) {
                    try {
                        builder.addDnsServer(dns2)
                    } catch (_: Exception) {
                        // Ignore invalid secondary DNS
                    }
                }

                if (ipv6) {
                    builder.addAddress("fc00::1", 128)
                    builder.addRoute("::", 0)
                }

                // Exclude OpenWIFI itself so ciadpi does not loop into the VPN
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: Exception) {
                }

                tunInterface = builder.establish()
                    ?: throw IllegalStateException("Не удалось создать VPN-интерфейс")

                val tproxyConfig = File(cacheDir, "tproxy.yml")
                val yamlContent = buildString {
                    appendLine("tunnel:")
                    appendLine("  mtu: 8500")
                    appendLine("socks5:")
                    appendLine("  port: $SOCKS_PORT")
                    appendLine("  address: '$SOCKS_HOST'")
                    appendLine("  udp: 'udp'")
                    appendLine("misc:")
                    appendLine("  task-stack-size: 81920")
                    appendLine("  connect-timeout: 5000")
                    appendLine("  read-write-timeout: 60000")
                    appendLine("  log-level: warn")
                }
                tproxyConfig.writeText(yamlContent)

                TProxyService.TProxyStartService(tproxyConfig.absolutePath, tunInterface!!.fd)

                isRunning = true
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildNotification("OpenWIFI активен • DNS: $dns1"))
                emitStatus(true, "Подключено! DNS: $dns1 | Порт: $SOCKS_PORT")
            } catch (e: Exception) {
                emitStatus(false, "Ошибка: ${e.message ?: "неизвестный сбой"}")
                stopVpn()
            }
        }.start()
    }

    private fun stopVpn() {
        isRunning = false
        try {
            TProxyService.TProxyStopService()
        } catch (_: Throwable) {
        }
        try {
            tunInterface?.close()
        } catch (_: Exception) {
        }
        tunInterface = null

        try {
            ciadpiProcess?.destroy()
        } catch (_: Exception) {
        }
        ciadpiProcess = null

        emitStatus(false, "Отключено.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    private fun emitStatus(running: Boolean, log: String) {
        lastLog = log
        val intent = Intent(BROADCAST_STATUS).apply {
            setPackage(packageName)
            putExtra(EXTRA_RUNNING, running)
            putExtra(EXTRA_LOG, log)
        }
        sendBroadcast(intent)
    }

    private fun splitArgs(raw: String): List<String> {
        return raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "OpenWIFI VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OpenWifiVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OpenWIFI")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отключить", stopIntent)
            .build()
    }
}
