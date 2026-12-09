package dev.reader.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/**
 * Служба переднего плана: пока она работает, телефон слушает вопросы из приложения Chat на часах,
 * спрашивает нейросеть и отправляет ответ обратно. Экран телефона при этом может быть выключен.
 */
class BridgeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Чат с часами", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Reader для часов")
            .setContentText("Чат с часами работает")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(1, notification)
        }
        running = true
        if (job == null) job = scope.launch { loop() }
        return START_NOT_STICKY
    }

    private suspend fun loop() {
        val bridge = ChatBridge { AiStore.load(applicationContext) }
        var lastPing = 0L
        while (coroutineContext.isActive) {
            val l = Connection.link
            if (l == null || !l.connected) {
                status = "Нет связи с часами: подключись в приложении"
                delay(2000)
                continue
            }
            // PING обновляет, какое приложение открыто на часах: события принимаются только от него
            val now = SystemClock.elapsedRealtime()
            if (now - lastPing > 2000) {
                runCatching { l.ping() }
                lastPing = now
            }
            val msg = withTimeoutOrNull(1000) { l.events.receive() } ?: continue
            val q = ChatProtocol.parseQuestion(msg) ?: continue
            status = "Вопрос: ${q.text}"
            val answer = bridge.answer(q)
            var failed: Int? = null
            for (m in ChatProtocol.answerMessages(answer)) {
                val st = l.send(m)
                if (st != WatchLink.STATUS_OK) {
                    failed = st
                    break
                }
            }
            status = if (failed == null) "Ответ отправлен" else "Не удалось отправить ответ на часы (код $failed)"
        }
    }

    override fun onDestroy() {
        scope.cancel()
        running = false
        if (!Connection.activityAlive) {
            Connection.link?.close()
            Connection.link = null
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "bridge"

        @Volatile
        var running = false

        @Volatile
        var status = ""
    }
}
