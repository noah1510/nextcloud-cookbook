package de.lukasneugebauer.nextcloudcookbook.recipescan.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class RecipeScanCancelReceiver : BroadcastReceiver() {
    @Inject
    lateinit var extractionManager: RecipeExtractionManager

    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action == ACTION_CANCEL_EXTRACTION) {
            extractionManager.cancelExtraction()
        }
    }

    companion object {
        const val ACTION_CANCEL_EXTRACTION =
            "de.lukasneugebauer.nextcloudcookbook.recipescan.ACTION_CANCEL_EXTRACTION"
    }
}
