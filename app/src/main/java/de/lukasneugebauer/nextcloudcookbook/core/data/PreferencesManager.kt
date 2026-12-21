package de.lukasneugebauer.nextcloudcookbook.core.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import de.lukasneugebauer.nextcloudcookbook.core.domain.model.NcAccount
import de.lukasneugebauer.nextcloudcookbook.core.domain.model.RecipeOfTheDay
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.ALLOW_SELF_SIGNED_CERTIFICATES_DEFAULT
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.DEFAULT_LOCAL_VLM_MAX_OUTPUT_TOKENS
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.DEFAULT_LOCAL_VLM_MAX_THINKING_TOKENS
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.DEFAULT_RECIPE_IMAGE_UPLOAD_FOLDER
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.DEFAULT_RECIPE_OF_THE_DAY_ID
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.DEFAULT_VLM_MODEL_ID
import de.lukasneugebauer.nextcloudcookbook.core.util.Constants.IS_SHOW_INGREDIENT_SYNTAX_INDICATOR_DEFAULT
import de.lukasneugebauer.nextcloudcookbook.settings.util.SettingsConstants.STAY_AWAKE_DEFAULT
import de.lukasneugebauer.nextcloudcookbook.settings.util.SettingsConstants.STAY_AWAKE_KEY
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

@Deprecated(
    message = "Old datastore",
    replaceWith = ReplaceWith("context.dataStore54"),
)
val Context.dataStore by preferencesDataStore(name = "app")
val Context.dataStore54 by preferencesDataStore(
    name = "app_54",
    produceMigrations = { context ->
        listOf(
            object : DataMigration<Preferences> {
                override suspend fun cleanUp() {
                    context.dataStore.edit { it.clear() }
                }

                override suspend fun migrate(currentData: Preferences): Preferences {
                    val oldData =
                        context.dataStore.data
                            .first()
                            .asMap()
                    val currentMutablePrefs = currentData.toMutablePreferences()

                    oldData.forEach { (key, value) ->
                        when (value) {
                            is String -> currentMutablePrefs[stringPreferencesKey(key.name)] = value
                            is Int -> {
                                if (key.name == "recipe_of_the_day_id") {
                                    currentMutablePrefs[stringPreferencesKey(key.name)] = value.toString()
                                } else {
                                    currentMutablePrefs[intPreferencesKey(key.name)] = value
                                }
                            }
                            is Long -> currentMutablePrefs[longPreferencesKey(key.name)] = value
                        }
                    }

                    return currentMutablePrefs.toPreferences()
                }

                override suspend fun shouldMigrate(currentData: Preferences) = true
            },
        )
    },
)

@Singleton
class PreferencesManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val sharedPreferences: SharedPreferences,
    ) {
        private object PreferencesKeys {
            val NC_NAME = stringPreferencesKey("nc_name")
            val NC_USERNAME = stringPreferencesKey("nc_username")
            val NC_TOKEN = stringPreferencesKey("nc_token")
            val NC_URL = stringPreferencesKey("nc_url")
            val RECIPE_IMAGE_UPLOAD_FOLDER = stringPreferencesKey("recipe_image_upload_folder")
            val RECIPE_OF_THE_DAY_ID = stringPreferencesKey("recipe_of_the_day_id")
            val RECIPE_OF_THE_DAY_UPDATED_AT = longPreferencesKey("recipe_of_the_day_updated_at")
            val ALLOW_SELF_SIGNED_CERTIFICATES = booleanPreferencesKey("allow_self_signed_certificates")
            val IS_SHOW_INGREDIENT_SYNTAX_INDICATOR = booleanPreferencesKey("is_show_ingredient_syntax_indicator")
            val SELECTED_VLM_MODEL_ID = stringPreferencesKey("selected_vlm_model_id")
            val LOCAL_VLM_THINKING_ENABLED = booleanPreferencesKey("local_vlm_thinking_enabled")
            val LOCAL_VLM_THINKING_EFFORT = stringPreferencesKey("local_vlm_thinking_effort")
            val LOCAL_VLM_MAX_OUTPUT_TOKENS = intPreferencesKey("local_vlm_max_output_tokens")
            val LOCAL_VLM_MAX_THINKING_TOKENS = intPreferencesKey("local_vlm_max_thinking_tokens")
            val CUSTOM_VLM_MODELS_JSON = stringPreferencesKey("custom_vlm_models_json")
            val OPENAI_BASE_URL = stringPreferencesKey("openai_base_url")
            val OPENAI_API_KEY = stringPreferencesKey("openai_api_key")
            val OPENAI_MODEL_ID = stringPreferencesKey("openai_model_id")
            val OPENAI_THINKING_ENABLED = booleanPreferencesKey("openai_thinking_enabled")
            val OPENAI_THINKING_EFFORT = stringPreferencesKey("openai_thinking_effort")
            val USE_OPENAI_COMPATIBLE = booleanPreferencesKey("use_openai_compatible")
        }

        val preferencesFlow =
            context.dataStore54.data
                .catch { exception ->
                    if (exception is IOException) {
                        Timber.e(exception)
                        emit(emptyPreferences())
                    } else {
                        throw exception
                    }
                }.map { preferences ->
                    val isShowIngredientSyntaxIndicator =
                        preferences[PreferencesKeys.IS_SHOW_INGREDIENT_SYNTAX_INDICATOR]
                            ?: IS_SHOW_INGREDIENT_SYNTAX_INDICATOR_DEFAULT
                    val ncName = preferences[PreferencesKeys.NC_NAME] ?: ""
                    val ncUsername = preferences[PreferencesKeys.NC_USERNAME] ?: ""
                    val ncToken = preferences[PreferencesKeys.NC_TOKEN] ?: ""
                    val ncUrl = preferences[PreferencesKeys.NC_URL] ?: ""
                    val recipeOfTheDayId = preferences[PreferencesKeys.RECIPE_OF_THE_DAY_ID] ?: DEFAULT_RECIPE_OF_THE_DAY_ID
                    val recipeOfTheDayUpdatedAt =
                        preferences[PreferencesKeys.RECIPE_OF_THE_DAY_UPDATED_AT] ?: 0
                    val recipeImageUploadFolder =
                        preferences[PreferencesKeys.RECIPE_IMAGE_UPLOAD_FOLDER]
                            ?: DEFAULT_RECIPE_IMAGE_UPLOAD_FOLDER
                    val allowSelfSignedCertificates =
                        preferences[PreferencesKeys.ALLOW_SELF_SIGNED_CERTIFICATES] ?: ALLOW_SELF_SIGNED_CERTIFICATES_DEFAULT
                    val selectedVlmModelId =
                        preferences[PreferencesKeys.SELECTED_VLM_MODEL_ID] ?: DEFAULT_VLM_MODEL_ID
                    val localVlmThinkingEnabled = preferences[PreferencesKeys.LOCAL_VLM_THINKING_ENABLED] ?: false
                    val localVlmThinkingEffort = preferences[PreferencesKeys.LOCAL_VLM_THINKING_EFFORT] ?: "medium"
                    val localVlmMaxOutputTokens =
                        preferences[PreferencesKeys.LOCAL_VLM_MAX_OUTPUT_TOKENS]
                            ?: DEFAULT_LOCAL_VLM_MAX_OUTPUT_TOKENS
                    val localVlmMaxThinkingTokens =
                        preferences[PreferencesKeys.LOCAL_VLM_MAX_THINKING_TOKENS]
                            ?: DEFAULT_LOCAL_VLM_MAX_THINKING_TOKENS
                    val customVlmModelsJson = preferences[PreferencesKeys.CUSTOM_VLM_MODELS_JSON] ?: ""
                    val openAiBaseUrl = preferences[PreferencesKeys.OPENAI_BASE_URL] ?: ""
                    val openAiApiKey = preferences[PreferencesKeys.OPENAI_API_KEY] ?: ""
                    val openAiModelId = preferences[PreferencesKeys.OPENAI_MODEL_ID] ?: ""
                    val openAiThinkingEnabled = preferences[PreferencesKeys.OPENAI_THINKING_ENABLED] ?: false
                    val openAiThinkingEffort = preferences[PreferencesKeys.OPENAI_THINKING_EFFORT] ?: "medium"
                    val useOpenAiCompatible = preferences[PreferencesKeys.USE_OPENAI_COMPATIBLE] ?: false

                    de.lukasneugebauer.nextcloudcookbook.core.domain.model.Preferences(
                        isShowIngredientSyntaxIndicator = isShowIngredientSyntaxIndicator,
                        ncAccount =
                            NcAccount(
                                name = ncName,
                                username = ncUsername,
                                token = ncToken,
                                url = ncUrl,
                            ),
                        recipeOfTheDay =
                            RecipeOfTheDay(
                                id = recipeOfTheDayId,
                                updatedAt =
                                    LocalDateTime.ofInstant(
                                        Instant.ofEpochSecond(
                                            recipeOfTheDayUpdatedAt,
                                        ),
                                        ZoneOffset.UTC,
                                    ),
                            ),
                        allowSelfSignedCertificates = allowSelfSignedCertificates,
                        recipeImageUploadFolder = recipeImageUploadFolder,
                        selectedVlmModelId = selectedVlmModelId,
                        localVlmThinkingEnabled = localVlmThinkingEnabled,
                        localVlmThinkingEffort = localVlmThinkingEffort,
                        localVlmMaxOutputTokens = localVlmMaxOutputTokens,
                        localVlmMaxThinkingTokens = localVlmMaxThinkingTokens,
                        customVlmModelsJson = customVlmModelsJson,
                        openAiBaseUrl = openAiBaseUrl,
                        openAiApiKey = openAiApiKey,
                        openAiModelId = openAiModelId,
                        openAiThinkingEnabled = openAiThinkingEnabled,
                        openAiThinkingEffort = openAiThinkingEffort,
                        useOpenAiCompatible = useOpenAiCompatible,
                    )
                }

        fun getStayAwake(): Boolean = sharedPreferences.getBoolean(STAY_AWAKE_KEY, STAY_AWAKE_DEFAULT)

        fun setStayAwake(isStayAwake: Boolean) {
            sharedPreferences.edit { putBoolean(STAY_AWAKE_KEY, isStayAwake) }
        }

        suspend fun updateShowIngredientSyntaxIndicator(isShowRecipeSyntaxIndicator: Boolean) {
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.IS_SHOW_INGREDIENT_SYNTAX_INDICATOR] = isShowRecipeSyntaxIndicator
            }
        }

        suspend fun updateNextcloudAccount(ncAccount: NcAccount) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.NC_NAME] = ncAccount.name
                preferences[PreferencesKeys.NC_USERNAME] = ncAccount.username
                preferences[PreferencesKeys.NC_TOKEN] = ncAccount.token
                preferences[PreferencesKeys.NC_URL] = ncAccount.url
            }

        suspend fun updateRecipeOfTheDay(recipeOfTheDay: RecipeOfTheDay) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.RECIPE_OF_THE_DAY_ID] = recipeOfTheDay.id
                preferences[PreferencesKeys.RECIPE_OF_THE_DAY_UPDATED_AT] =
                    recipeOfTheDay.updatedAt.toEpochSecond(ZoneOffset.UTC)
            }

        suspend fun updateAllowSelfSignedCertificates(allowSelfSignedCertificates: Boolean) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.ALLOW_SELF_SIGNED_CERTIFICATES] = allowSelfSignedCertificates
            }

        suspend fun updateRecipeImageUploadFolder(recipeImageUploadFolder: String) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.RECIPE_IMAGE_UPLOAD_FOLDER] = recipeImageUploadFolder
            }

        suspend fun updateSelectedVlmModelId(modelId: String) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.SELECTED_VLM_MODEL_ID] = modelId
            }

        suspend fun updateLocalVlmThinkingEnabled(enabled: Boolean) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.LOCAL_VLM_THINKING_ENABLED] = enabled
            }

        suspend fun updateLocalVlmThinkingEffort(effort: String) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.LOCAL_VLM_THINKING_EFFORT] = effort
            }

        suspend fun updateLocalVlmMaxOutputTokens(maxTokens: Int) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.LOCAL_VLM_MAX_OUTPUT_TOKENS] = maxTokens
            }

        suspend fun updateLocalVlmMaxThinkingTokens(maxTokens: Int) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.LOCAL_VLM_MAX_THINKING_TOKENS] = maxTokens
            }

        suspend fun updateCustomVlmModelsJson(json: String) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.CUSTOM_VLM_MODELS_JSON] = json
            }

        suspend fun updateOpenAiCompatibleSettings(
            baseUrl: String,
            apiKey: String,
            modelId: String,
            thinkingEnabled: Boolean,
            thinkingEffort: String,
        ) = context.dataStore54.edit { preferences ->
            preferences[PreferencesKeys.OPENAI_BASE_URL] = baseUrl
            preferences[PreferencesKeys.OPENAI_API_KEY] = apiKey
            preferences[PreferencesKeys.OPENAI_MODEL_ID] = modelId
            preferences[PreferencesKeys.OPENAI_THINKING_ENABLED] = thinkingEnabled
            preferences[PreferencesKeys.OPENAI_THINKING_EFFORT] = thinkingEffort
        }

        suspend fun updateUseOpenAiCompatible(useOpenAiCompatible: Boolean) =
            context.dataStore54.edit { preferences ->
                preferences[PreferencesKeys.USE_OPENAI_COMPATIBLE] = useOpenAiCompatible
            }

        suspend fun clearPreferences() {
            context.dataStore54.edit { it.clear() }
            sharedPreferences.edit { clear() }
        }
    }
