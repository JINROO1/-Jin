package com.example.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity

/**
 * Servicio en primer plano compatible con Android 14/15 (specialUse) para mantener
 * activas sesiones PTY, descargas/extracciones de rootfs y ejecuciones largas del agente Pi
 * cuando la aplicación pasa a segundo plano.
 */
class PiBackgroundService : Service() {

    companion object {
        const val CHANNEL_ID = "pi_terminal_session_channel"
        const val NOTIF_ID = 1042
        const val ACTION_START_OR_UPDATE = "com.example.action.PI_BG_UPDATE"
        const val ACTION_STOP = "com.example.action.PI_BG_STOP"
        const val EXTRA_STATUS = "extra_status"

        private var onStopRequestedListener: (() -> Unit)? = null

        @Volatile
        private var startDispatched: Boolean = false

        @Volatile
        private var isForegroundRunning: Boolean = false

        @Volatile
        private var stopPending: Boolean = false

        fun setStopListener(listener: (() -> Unit)?) {
            onStopRequestedListener = listener
        }

        fun updateStatus(context: Context, statusText: String) {
            runCatching {
                stopPending = false
                val intent = Intent(context, PiBackgroundService::class.java).apply {
                    action = ACTION_START_OR_UPDATE
                    putExtra(EXTRA_STATUS, statusText)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startDispatched = true
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                startDispatched = false
            }
        }

        fun stop(context: Context) {
            runCatching {
                stopPending = true
                if (isForegroundRunning || !startDispatched) {
                    startDispatched = false
                    isForegroundRunning = false
                    context.stopService(Intent(context, PiBackgroundService::class.java))
                }
                // Si startForegroundService acaba de dispararse y onStartCommand aún no corre,
                // NO llamamos stopService todavía: onStartCommand llamará startForeground() primero
                // y luego stopSelf(), evitando ForegroundServiceDidNotStartInTimeException.
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startDispatched = false
        if (intent?.action == ACTION_STOP) {
            onStopRequestedListener?.invoke()
            isForegroundRunning = false
            stopPending = false
            releaseWakeLock()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }

        val status = intent?.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
            ?: "Sesión activa en segundo plano"
        val notification = buildNotification(status)
        val fgStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            true
        }.getOrElse {
            runCatching {
                startForeground(NOTIF_ID, notification)
                true
            }.getOrDefault(false)
        }

        if (!fgStarted || stopPending) {
            isForegroundRunning = false
            stopPending = false
            releaseWakeLock()
            if (fgStarted) runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }

        isForegroundRunning = true
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isForegroundRunning = false
        startDispatched = false
        stopPending = false
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PiTerminal::SessionLock").apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L) // máximo 1h de seguridad
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Sesiones activas de Pi Terminal",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Mantiene vivas las sesiones PTY, descargas Linux y turnos largos del agente."
                    setShowBadge(false)
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PiBackgroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Pi Terminal")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stopIntent)
            .build()
    }
}
