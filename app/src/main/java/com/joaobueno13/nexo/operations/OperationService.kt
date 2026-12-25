package com.joaobueno13.nexo.operations

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import com.joaobueno13.nexo.MainActivity
import com.joaobueno13.nexo.NexoApp
import com.joaobueno13.nexo.R
import com.joaobueno13.nexo.ui.title
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Mantém o processo ativo enquanto houver operações na fila. Tudo aqui roda na main thread. */
class OperationService : Service() {
    // Sem cancelar em onDestroy: a operação precisa terminar de se desfazer e informar o resultado.
    private val scope = MainScope()
    private val app get() = application as NexoApp
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var worker: Job? = null
    private var updates: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.operations), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == ACTION_CANCEL) {
            app.queue.stopCurrent()
            if (worker == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(
                PROGRESS_ID,
                progressNotification(app.queue.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: IllegalStateException) {
            // Android 15+: as 6 horas diárias acabaram.
            stopNow()
            return START_NOT_STICKY
        }
        if (worker == null) worker = scope.launch { work() }
        return START_NOT_STICKY
    }

    private suspend fun work() {
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nexo:operacoes")
        updates = scope.launch {
            app.queue.state.collect {
                if (it.running != null) notifications.notify(PROGRESS_ID, progressNotification(it))
            }
        }
        try {
            wakeLock.acquire(TIME_LIMIT_MILLIS)
            do { val ran = app.queue.runNext() } while (ran)
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
            updates?.cancel()
            worker = null
            if (!app.isOnScreen && app.queue.state.value.outcomes.isNotEmpty()) {
                notifications.notify(RESULT_ID, resultNotification())
            }
            // Não encerra se um novo pedido já estiver a caminho.
            stopSelf(lastStart)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopNow()

    /** O Android dá poucos segundos para encerrar; a operação atual para no próximo bloco. */
    private fun stopNow() {
        app.queue.stopAll()
        stopSelf()
    }

    override fun onDestroy() {
        updates?.cancel()
    }

    private fun progressNotification(state: QueueState): Notification {
        val operation = state.running ?: state.pending.firstOrNull()
        val percent = state.percent
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_folder)
            .setContentTitle(operation?.title(resources) ?: getString(R.string.operations))
            .setContentText(state.progress?.name)
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_close),
                    getString(R.string.cancel),
                    PendingIntent.getService(
                        this,
                        0,
                        Intent(this, OperationService::class.java).setAction(ACTION_CANCEL),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
            )
            .build()
    }

    private fun resultNotification(): Notification {
        val failed = app.queue.state.value.outcomes.any { it.result.failures.isNotEmpty() }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_folder)
            .setContentTitle(getString(if (failed) R.string.finished_with_failures else R.string.finished))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
    }

    private fun openApp() = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val RESULT_ID = 2
        private const val PROGRESS_ID = 1
        private const val CHANNEL = "operacoes"
        private const val ACTION_CANCEL = "com.joaobueno13.nexo.CANCELAR"
        private const val TIME_LIMIT_MILLIS = 6L * 60 * 60 * 1000
    }
}
