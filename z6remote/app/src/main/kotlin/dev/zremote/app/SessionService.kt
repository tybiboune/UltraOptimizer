package dev.zremote.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.zremote.camera.ControllerState
import dev.zremote.camera.SequenceStatus
import dev.zremote.camera.TransferState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Service de premier plan : garde la session vivante écran éteint, affiche l'état (timelapse,
 * transferts) et tient un verrou de veille et un verrou Wi-Fi pendant les tâches longues.
 */
class SessionService : Service() {
    private val session get() = (application as ZRemoteApp).session
    private var job: Job? = null
    private var stopper: Job? = null
    /** Dernière notification affichée, réutilisée à chaque startForeground(). */
    private var current: android.app.Notification? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: android.content.Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        goForeground()
        job = session.scope.launch {
            combine(session.controller.state, session.runner.status, session.transfers.items) { st, rs, items -> Triple(st, rs, items) }
                .collect { (st, rs, items) ->
                    val title = when (st) {
                        is ControllerState.Connected -> getString(R.string.notif_linked, st.info.model)
                        is ControllerState.Reconnecting ->
                            if (st.standby) getString(R.string.status_standby) else getString(R.string.status_reconnecting, st.attempt, st.maxAttempts)
                        is ControllerState.Connecting -> getString(R.string.status_connecting)
                        else -> getString(R.string.notif_disconnected)
                    }
                    val active = items.filter { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
                    val running = rs as? SequenceStatus.Running
                    val text = running?.let { "${it.title} · ${it.detail}" }
                        ?: active.takeIf { it.isNotEmpty() }?.let { resources.getQuantityString(R.plurals.notif_transfers, it.size, it.size) }
                    current = build(title, text, running, running != null)
                    nm.notify(NOTIFICATION_ID, current)
                    holdLocks(running != null || active.isNotEmpty())
                }
        }
        // Arrêt par le service lui-même, une fois déclaré au premier plan (voir CameraSession)
        stopper = session.scope.launch {
            session.serviceNeeded.collect { needed ->
                if (!needed) {
                    ServiceCompat.stopForeground(this@SessionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Chaque startForegroundService() doit être suivi de startForeground() : on le répète à chaque démarrage
        goForeground()
        if (intent?.action == ACTION_STOP_SEQUENCE) session.runner.cancel()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val n = current ?: build(getString(R.string.status_connecting), null, null, false).also { current = it }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    private fun build(title: String, text: String?, seq: SequenceStatus.Running?, stoppable: Boolean) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .apply {
                if (seq != null) setProgress(seq.total ?: 0, seq.done, seq.total == null)
                if (stoppable) addAction(0, getString(R.string.stop), PendingIntent.getService(this@SessionService, 1,
                    Intent(this@SessionService, SessionService::class.java).setAction(ACTION_STOP_SEQUENCE), PendingIntent.FLAG_IMMUTABLE))
            }
            .build()

    /** Verrous pris uniquement pendant les tâches longues, pour ménager la batterie du téléphone. */
    private fun holdLocks(hold: Boolean) {
        if (hold && wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zremote:sequence").apply { acquire(12 * 3_600_000L) }
            wifiLock = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "zremote:wifi").apply { acquire() }
        } else if (!hold) {
            wakeLock?.takeIf { it.isHeld }?.release(); wakeLock = null
            wifiLock?.takeIf { it.isHeld }?.release(); wifiLock = null
        }
    }

    override fun onDestroy() {
        job?.cancel()
        stopper?.cancel()
        holdLocks(false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "session"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP_SEQUENCE = "dev.zremote.app.STOP_SEQUENCE"
    }
}
