package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

interface RecipeScanServiceController {
    fun startForegroundService()

    fun stopForegroundService()

    fun onExtractionFinished(
        succeeded: Boolean,
        recipeTitle: String?,
        errorMessage: String?,
    )

    fun cancelResultNotification()
}

@Singleton
class AndroidRecipeScanServiceController
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val notificationHelper: RecipeScanNotificationHelper,
        private val appForegroundTracker: AppForegroundTracker,
    ) : RecipeScanServiceController {
        override fun startForegroundService() {
            notificationHelper.cancelResultNotification()
            val intent = RecipeScanForegroundService.createStartIntent(context)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                Timber.w(e, "Unable to start RecipeScanForegroundService")
            } catch (e: SecurityException) {
                Timber.w(e, "Missing permission to start RecipeScanForegroundService")
            }
        }

        override fun stopForegroundService() {
            context.stopService(Intent(context, RecipeScanForegroundService::class.java))
        }

        override fun onExtractionFinished(
            succeeded: Boolean,
            recipeTitle: String?,
            errorMessage: String?,
        ) {
            stopForegroundService()
            if (!appForegroundTracker.isAppInForeground) {
                notificationHelper.showResultNotification(
                    succeeded = succeeded,
                    recipeTitle = recipeTitle,
                    errorMessage = errorMessage,
                )
            }
        }

        override fun cancelResultNotification() {
            notificationHelper.cancelResultNotification()
        }
    }
