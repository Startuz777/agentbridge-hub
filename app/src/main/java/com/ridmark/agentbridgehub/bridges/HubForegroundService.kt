package com.ridmark.agentbridgehub.bridges

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ridmark.agentbridgehub.AgentBridgeHubApplication
import com.ridmark.agentbridgehub.R
import com.ridmark.agentbridgehub.core.HubLog
import com.ridmark.agentbridgehub.core.HUB_DEFAULT_PORT
import com.ridmark.agentbridgehub.core.HubServerRuntime
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.external.ExternalAgentServer
import com.ridmark.agentbridgehub.external.LanIpDetector
import com.ridmark.agentbridgehub.ui.composers.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Owns the embedded Ktor hub server for the whole app lifetime.
 *
 * Declared in AndroidManifest.xml as `.bridges.HubForegroundService`; its absence in the
 * release APK was one of the two missing classes.
 *
 * The service is the single owner of [ExternalAgentServer]: the Application no longer starts
 * the server, so `assembleRelease` produces a foreground service that keeps port 8080 alive
 * when the app leaves the foreground.
 */
class HubForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var server: ExternalAgentServer? = null

    /** Business layer used for heartbeats; kept so the decay loop and shutdown share one. */
    @Volatile
    private var bridge: OrchestratorBridge? = null

    /** The single heartbeat-decay coroutine, so repeated starts do not stack loops. */
    @Volatile
    private var decayJob: Job? = null
    private var plannerJob: Job? = null

    /** The single LAN-address refresh coroutine (see [startLanRefreshLoop]). */
    @Volatile
    private var lanJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.d(TAG, "HubForegroundService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The notification carries «СТОП ВСЁ»: it must work with the app in the background, so the
        // action is handled here, on the service that already owns the orchestrator.
        if (intent?.action == ACTION_STOP_ALL) {
            val orchestrator = bridge ?: (application as? AgentBridgeHubApplication)
                ?.let { OrchestratorBridge(it.database()) }
                ?.also { bridge = it }
            orchestrator?.stopAllAgents()
            HubLog.warn("hub", "СТОП ВСЁ нажато в уведомлении: агенты остановлены во всех комнатах")
            val portNow = intent.getIntExtra(EXTRA_PORT, HUB_DEFAULT_PORT)
            notifyStatus("Агенты остановлены (СТОП ВСЁ) · порт $portNow")
            // The server itself must stay alive: only the agents were stopped.
            ensureServerRunning(portNow)
            return START_STICKY
        }
        val port = intent?.getIntExtra(EXTRA_PORT, HUB_DEFAULT_PORT) ?: HUB_DEFAULT_PORT

        // Must be called within a few seconds of the service start, otherwise the system
        // kills the process with ForegroundServiceDidNotStartInTimeException.
        val promoted = try {
            startForeground(NOTIFICATION_ID, buildNotification("Hub на порту $port"))
            true
        } catch (t: Throwable) {
            HubServerRuntime.markFailed(t.message ?: "start_foreground_failed")
            Log.e(TAG, "startForeground failed", t)
            false
        }
        if (!promoted) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureServerRunning(port)
        return START_STICKY
    }

    override fun onDestroy() {
        Log.d(TAG, "HubForegroundService destroyed")
        val runningServer = server
        server = null
        val app = application as? AgentBridgeHubApplication
        val orchestrator = bridge ?: app?.let { OrchestratorBridge(it.database()) }
        bridge = null
        decayJob = null
        lanJob = null
        serviceScope.cancel()
        // Stop off the main thread: Netty needs a few hundred ms to release port 8080, and
        // every connected agent has to be flagged offline before the process can go away.
        HubLog.info("hub", "Сервер останавливается")
        Thread({
            if (orchestrator != null) {
                runCatching { runBlocking { orchestrator.markAllOffline() } }
            }
            if (runningServer != null) {
                runningServer.stop()
            } else {
                HubServerRuntime.markStopped()
            }
        }, "hub-server-stop").start()
        super.onDestroy()
    }

    private fun ensureServerRunning(port: Int) {
        val current = server
        if (current != null && current.isRunning) {
            bridge?.let { startOfflineDecayLoop(it) }
            startLanRefreshLoop()
            startPlannerLoop()
            notifyStatus("Hub на порту $port")
            return
        }

        val app = application as? AgentBridgeHubApplication
        if (app == null) {
            HubServerRuntime.markFailed("application_unavailable")
            notifyStatus("Ошибка: приложение недоступно")
            return
        }

        HubLog.install(filesDir)
        HubLog.info("hub", "Сервер запускается на порту $port")

        val srv = ExternalAgentServer.getInstance()
        val orchestrator = bridge ?: OrchestratorBridge(app.database())
        bridge = orchestrator
        srv.attachBridge(orchestrator)
        server = srv

        startOfflineDecayLoop(orchestrator)
        startLanRefreshLoop()
        // Расписания обслуживает тот же тик службы. Без этого вызова цикл оставался жить только
        // в ветке «сервер уже работает», то есть расписание не срабатывало никогда после
        // холодного старта службы — проверено на устройстве: nextRunAt не сдвигался.
        startPlannerLoop()

        serviceScope.launch {
            val started = srv.startAsync(port)
            if (started) HubLog.info("hub", "Сервер слушает порт $port")
            else HubLog.error("hub", "Сервер не стартовал: ${HubServerRuntime.status.value.lastError ?: "unknown"}")
            notifyStatus(
                if (started) "Hub на порту $port — запущен"
                else "Hub: ошибка запуска (${HubServerRuntime.status.value.lastError ?: "unknown"})"
            )
        }
    }

    /**
     * Runs the heartbeat decay while the hub is up: every
     * [OrchestratorBridge.OFFLINE_DECAY_INTERVAL_MS] any agent whose last contact is older than
     * [OrchestratorBridge.OFFLINE_THRESHOLD_MS] is flipped back to offline, so a crashed or
     * disconnected agent does not stay green forever. Started once — [ensureServerRunning] may
     * be re-entered from repeated `onStartCommand` calls.
     */
    private fun startOfflineDecayLoop(orchestrator: OrchestratorBridge) {
        if (decayJob?.isActive == true) return
        decayJob = serviceScope.launch {
            while (isActive) {
                delay(OrchestratorBridge.OFFLINE_DECAY_INTERVAL_MS)
                runCatching { orchestrator.decayOffline() }
                    // Surface liveness on the dashboard: «Авто-ОФФЛАЙН: отключено N».
                    .onSuccess { flipped -> HubServerRuntime.addAutoOffline(flipped) }
                    .onFailure { Log.w(TAG, "Offline decay failed", it) }
            }
        }
    }

    /**
     * Внутренний планировщик (Ф3): раз в [PLANNER_INTERVAL_MS] превращает наступившие расписания
     * агентов в задачи на доске. Работает только пока служба хаба жива — это ожидаемое поведение:
     * расписание агента без работающего хаба всё равно некому исполнять.
     */
    private fun startPlannerLoop() {
        if (plannerJob?.isActive == true) return
        plannerJob = serviceScope.launch {
            while (isActive) {
                runCatching {
                    val db = (application as AgentBridgeHubApplication).database()
                    com.ridmark.agentbridgehub.core.Planner.tick(db)
                }.onFailure { Log.w(TAG, "Planner tick failed", it) }
                delay(PLANNER_INTERVAL_MS)
            }
        }
    }

    /**
     * Keeps [HubServerRuntime]'s LAN verdict honest.
     *
     * `HubServerRuntime.markStarted` captures the LAN address exactly once, when the server
     * starts. If Wi-Fi is switched on (or off) afterwards, the Хаб/Настройки screens and the
     * agent cards would keep showing a stale verdict — «LAN недоступен (нет Wi-Fi)» while
     * `/card` already serves the real LAN URL. This loop republishes the freshly detected
     * address every [LAN_REFRESH_INTERVAL_MS]; `refreshLan` is a no-op when nothing changed,
     * so it costs nothing while the address is stable.
     *
     * Started once — [ensureServerRunning] may be re-entered from repeated `onStartCommand`.
     */
    private fun startLanRefreshLoop() {
        if (lanJob?.isActive == true) return
        lanJob = serviceScope.launch {
            while (isActive) {
                HubServerRuntime.refreshLan(LanIpDetector.getLanIp())
                delay(LAN_REFRESH_INTERVAL_MS)
            }
        }
    }

    private fun notifyStatus(text: String) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to update hub notification", t)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Канал переименован в v2: важность канала нельзя понизить задним числом, а жалоба
        // была именно на баннеры поверх чата. MIN + silent — уведомление живёт в шторке и
        // показывает статус сервиса, но не всплывает и не издаёт звук.
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.deleteNotificationChannel(QUIET_CHANNEL_ID_OLD)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Статус хаба (тихо)",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Сервер хаба работает на порту $HUB_DEFAULT_PORT"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, HubForegroundService::class.java).apply {
            action = ACTION_STOP_ALL
            putExtra(EXTRA_PORT, HUB_DEFAULT_PORT)
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_hub)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            // The emergency switch of the brief (§8): stops every agent without opening the app.
            .addAction(0, "СТОП ВСЁ", stopPending)
            .build()
    }

    companion object {
        private const val TAG = "HubForegroundService"
        private const val PLANNER_INTERVAL_MS = 30_000L

        const val CHANNEL_ID = "agentbridge_hub_channel_v2"
        private const val QUIET_CHANNEL_ID_OLD = "agentbridge_hub_channel"
        const val NOTIFICATION_ID = 1
        const val EXTRA_PORT = "extra_port"

        /** Action of the «СТОП ВСЁ» button in the hub notification. */
        const val ACTION_STOP_ALL = "com.ridmark.agentbridgehub.STOP_ALL_AGENTS"

        /** How often the running hub re-reads the LAN address (see [startLanRefreshLoop]). */
        const val LAN_REFRESH_INTERVAL_MS = 5_000L

        /** Starts (or re-promotes) the hub foreground service on [port]. */
        fun start(context: Context, port: Int = HUB_DEFAULT_PORT) {
            val intent = Intent(context, HubForegroundService::class.java)
                .putExtra(EXTRA_PORT, port)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Stops the service; the embedded server is shut down in [onDestroy]. */
        fun stop(context: Context) {
            context.stopService(Intent(context, HubForegroundService::class.java))
        }
    }
}