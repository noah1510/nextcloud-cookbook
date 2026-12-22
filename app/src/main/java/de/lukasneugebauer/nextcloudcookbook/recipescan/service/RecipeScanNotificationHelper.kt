package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.presentation.MainActivity
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmInferenceProgress
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecipeScanNotificationHelper
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        fun ensureChannels() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

            val progressChannel =
                NotificationChannel(
                    CHANNEL_ID_PROGRESS,
                    context.getString(R.string.recipe_scan_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.recipe_scan_notification_channel_description)
                    setShowBadge(false)
                }

            val resultChannel =
                NotificationChannel(
                    CHANNEL_ID_RESULT,
                    context.getString(R.string.recipe_scan_result_notification_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.recipe_scan_result_notification_channel_description)
                }

            notificationManager.createNotificationChannel(progressChannel)
            notificationManager.createNotificationChannel(resultChannel)
        }

        fun buildProgressNotification(
            progress: VlmInferenceProgress?,
            modelDisplayName: String?,
        ): Notification {
            ensureChannels()

            val builder =
                NotificationCompat
                    .Builder(context, CHANNEL_ID_PROGRESS)
                    .setSmallIcon(R.drawable.ic_notification_cookbook)
                    .setContentTitle(context.getString(R.string.recipe_scan_notification_title))
                    .setContentText(formatProgressText(progress))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setSilent(true)
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                    .setContentIntent(createOpenAppPendingIntent())
                    .addAction(
                        0,
                        context.getString(R.string.recipe_scan_cancel),
                        createCancelPendingIntent(),
                    )

            if (!modelDisplayName.isNullOrBlank()) {
                builder.setSubText(modelDisplayName)
            }

            when (progress) {
                is VlmInferenceProgress.LoadingModel ->
                    builder.setProgress(100, (progress.progress * 100f).toInt().coerceIn(0, 100), false)

                else ->
                    builder.setProgress(0, 0, true)
            }

            return builder.build()
        }

        @SuppressLint("MissingPermission")
        fun notifyProgress(
            progress: VlmInferenceProgress,
            modelDisplayName: String?,
        ) {
            if (!canPostNotifications()) return
            val notification = buildProgressNotification(progress, modelDisplayName)
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_PROGRESS, notification)
        }

        @SuppressLint("MissingPermission")
        fun showResultNotification(
            succeeded: Boolean,
            recipeTitle: String?,
            errorMessage: String?,
        ) {
            if (!canPostNotifications()) return
            ensureChannels()

            val title =
                if (succeeded) {
                    context.getString(R.string.recipe_scan_notification_complete_title)
                } else {
                    context.getString(R.string.recipe_scan_notification_failed_title)
                }
            val body =
                when {
                    succeeded && !recipeTitle.isNullOrBlank() ->
                        context.getString(R.string.recipe_scan_notification_complete_body_named, recipeTitle)

                    succeeded ->
                        context.getString(R.string.recipe_scan_notification_complete_body)

                    !errorMessage.isNullOrBlank() ->
                        errorMessage

                    else ->
                        context.getString(R.string.recipe_scan_notification_failed_body)
                }

            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID_RESULT)
                    .setSmallIcon(R.drawable.ic_notification_cookbook)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setCategory(
                        if (succeeded) {
                            NotificationCompat.CATEGORY_STATUS
                        } else {
                            NotificationCompat.CATEGORY_ERROR
                        },
                    ).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setContentIntent(createOpenAppPendingIntent())
                    .build()

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_RESULT, notification)
        }

        fun cancelResultNotification() {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_RESULT)
        }

        fun canPostNotifications(): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED

        private fun formatProgressText(progress: VlmInferenceProgress?): String =
            when (progress) {
                null,
                is VlmInferenceProgress.PreparingImage,
                -> context.getString(R.string.recipe_scan_stage_preparing)

                is VlmInferenceProgress.LoadingModel ->
                    context.getString(
                        R.string.recipe_scan_stage_loading_model,
                        (progress.progress * 100f).toInt().coerceIn(0, 100),
                    )

                is VlmInferenceProgress.EncodingImage ->
                    context.getString(R.string.recipe_scan_stage_encoding_image)

                is VlmInferenceProgress.RequestingRemote ->
                    context.getString(R.string.recipe_scan_stage_requesting_remote)

                is VlmInferenceProgress.Thinking ->
                    context.getString(R.string.recipe_scan_stage_thinking, progress.tokensGenerated)

                is VlmInferenceProgress.Generating ->
                    context.getString(R.string.recipe_scan_stage_generating, progress.tokensGenerated)

                is VlmInferenceProgress.ParsingResult ->
                    context.getString(R.string.recipe_scan_stage_parsing)
            }

        private fun createOpenAppPendingIntent(): PendingIntent {
            val intent =
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(EXTRA_OPEN_RECIPE_SCAN, true)
                }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun createCancelPendingIntent(): PendingIntent {
            val intent =
                Intent(context, RecipeScanCancelReceiver::class.java).apply {
                    action = RecipeScanCancelReceiver.ACTION_CANCEL_EXTRACTION
                }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_CANCEL,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        companion object {
            const val CHANNEL_ID_PROGRESS = "recipe_scan_analysis"
            const val CHANNEL_ID_RESULT = "recipe_scan_result"
            const val NOTIFICATION_ID_PROGRESS = 1001
            const val NOTIFICATION_ID_RESULT = 1002
            const val EXTRA_OPEN_RECIPE_SCAN =
                "de.lukasneugebauer.nextcloudcookbook.recipescan.EXTRA_OPEN_RECIPE_SCAN"

            private const val REQUEST_CODE_OPEN_APP = 1001
            private const val REQUEST_CODE_CANCEL = 1002
        }
    }
