package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.reflect.KClass

@AndroidEntryPoint
class RecipeScanForegroundService : Service() {
    @Inject
    lateinit var extractionManager: RecipeExtractionManager

    @Inject
    lateinit var notificationHelper: RecipeScanNotificationHelper

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateObserverJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastNotifiedStage: KClass<out VlmInferenceProgress>? = null
    private var lastNotificationUpdateMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val currentState = extractionManager.state.value
        val runningState = currentState as? RecipeExtractionState.Running

        val initialNotification =
            notificationHelper.buildProgressNotification(
                progress = runningState?.progress,
                modelDisplayName = runningState?.selection?.displayName,
            )
        ServiceCompat.startForeground(
            this,
            RecipeScanNotificationHelper.NOTIFICATION_ID_PROGRESS,
            initialNotification,
            foregroundServiceType(),
        )

        if (runningState == null) {
            stopServiceAndCleanup()
            return START_NOT_STICKY
        }

        lastNotifiedStage = runningState.progress::class
        lastNotificationUpdateMs = SystemClock.elapsedRealtime()
        acquireWakeLock()
        observeExtractionState()

        return START_NOT_STICKY
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        Timber.w("RecipeScanForegroundService timed out (startId=%d, fgsType=%d)", startId, fgsType)
        extractionManager.cancelExtraction()
        stopServiceAndCleanup()
    }

    override fun onDestroy() {
        stateObserverJob?.cancel()
        stateObserverJob = null
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun observeExtractionState() {
        if (stateObserverJob?.isActive == true) return
        stateObserverJob =
            serviceScope.launch {
                extractionManager.state.collect { state ->
                    when (state) {
                        is RecipeExtractionState.Running -> updateNotificationIfNeeded(state)
                        is RecipeExtractionState.Idle,
                        is RecipeExtractionState.Succeeded,
                        is RecipeExtractionState.Failed,
                        is RecipeExtractionState.Cancelled,
                        -> stopServiceAndCleanup()
                    }
                }
            }
    }

    private fun updateNotificationIfNeeded(state: RecipeExtractionState.Running) {
        val stageClass = state.progress::class
        val now = SystemClock.elapsedRealtime()
        val stageChanged = stageClass != lastNotifiedStage
        if (!stageChanged && now - lastNotificationUpdateMs < NOTIFICATION_UPDATE_INTERVAL_MS) {
            return
        }
        lastNotifiedStage = stageClass
        lastNotificationUpdateMs = now
        notificationHelper.notifyProgress(
            progress = state.progress,
            modelDisplayName = state.selection.displayName,
        )
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val lock =
            wakeLock
                ?: powerManager
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:$WAKE_LOCK_TAG")
                    .apply { setReferenceCounted(false) }
                    .also { wakeLock = it }
        try {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (e: SecurityException) {
            Timber.w(e, "Failed to acquire wake lock for recipe analysis")
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release() }
                .onFailure { Timber.w(it, "Failed to release recipe analysis wake lock") }
        }
        wakeLock = null
    }

    private fun stopServiceAndCleanup() {
        stateObserverJob?.cancel()
        stateObserverJob = null
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }

    companion object {
        private const val ACTION_START = "de.lukasneugebauer.nextcloudcookbook.recipescan.ACTION_START"
        private const val WAKE_LOCK_TAG = "RecipeScanWakeLock"
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 500L
        private val WAKE_LOCK_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(15)

        fun createStartIntent(context: Context): Intent =
            Intent(context, RecipeScanForegroundService::class.java).apply {
                action = ACTION_START
            }
    }
}
