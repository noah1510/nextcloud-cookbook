package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory handoff store for passing a [ScannedRecipeDraft] from the photo scan screen to
 * [de.lukasneugebauer.nextcloudcookbook.recipe.presentation.create.RecipeCreateViewModel]
 * without exceeding Android Binder/SavedStateHandle payload limits.
 */
@Singleton
class ScannedRecipeDraftStore
    @Inject
    constructor() {
        private val drafts = ConcurrentHashMap<String, ScannedRecipeDraft>()

        fun put(draft: ScannedRecipeDraft): String {
            val id = UUID.randomUUID().toString()
            drafts[id] = draft
            return id
        }

        fun consume(draftId: String): ScannedRecipeDraft? = drafts.remove(draftId)
    }
