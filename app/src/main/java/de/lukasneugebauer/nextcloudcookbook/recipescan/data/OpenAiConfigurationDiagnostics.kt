package de.lukasneugebauer.nextcloudcookbook.recipescan.data

import android.util.Base64
import de.lukasneugebauer.nextcloudcookbook.R
import de.lukasneugebauer.nextcloudcookbook.core.util.UiText
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.OpenAiCompatibleConfig
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckId
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckResult
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmCheckStatus
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.VlmConfigurationCheckCatalog
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.RecipeResponseValidator
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser.ScannedRecipeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import timber.log.Timber
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

/**
 * Runs the four OpenAI-compatible endpoint checks required by the settings screen:
 * 1. endpoint URL is valid, reachable, and serves an OpenAI-compatible model list
 * 2. the selected model exists on the endpoint
 * 3. the API key is accepted by the model
 * 4. the model accepts image input and answers with the required recipe JSON schema
 */
@Singleton
class OpenAiConfigurationDiagnostics
    @Inject
    constructor(
        private val client: OpenAiCompatibleVlmClient,
        private val imagePreprocessor: VlmImagePreprocessor,
        private val parser: ScannedRecipeParser,
    ) {
        suspend fun test(
            config: OpenAiCompatibleConfig,
            onUpdate: (List<VlmCheckResult>) -> Unit,
        ): List<VlmCheckResult> {
            var results = VlmConfigurationCheckCatalog.pending(VlmConfigurationCheckCatalog.openAiChecks)

            fun publish() {
                onUpdate(results.toList())
            }

            fun update(
                id: VlmCheckId,
                status: VlmCheckStatus,
                detail: UiText? = null,
                remediation: UiText? = null,
            ) {
                results =
                    results.map { result ->
                        if (result.id == id) {
                            VlmCheckResult(
                                id = id,
                                status = status,
                                detail = detail,
                                remediation = remediation,
                            )
                        } else {
                            result
                        }
                    }
                publish()
            }

            fun skip(ids: List<VlmCheckId>) {
                val skippedDetail = UiText.StringResource(R.string.vlm_test_skipped_dependency)
                results =
                    results.map { result ->
                        if (result.id in ids) {
                            result.copy(
                                status = VlmCheckStatus.Skipped,
                                detail = skippedDetail,
                                remediation = null,
                            )
                        } else {
                            result
                        }
                    }
                publish()
            }

            update(VlmCheckId.OpenAiUrl, VlmCheckStatus.Running)
            val modelId = config.modelId.trim()
            if (!config.isValidBaseUrl) {
                update(
                    id = VlmCheckId.OpenAiUrl,
                    status = VlmCheckStatus.Failed,
                    detail =
                        UiText.StringResource(
                            R.string.vlm_test_openai_url_invalid_detail,
                            config.baseUrl.trim().ifEmpty { "(empty)" },
                        ),
                    remediation = UiText.StringResource(R.string.vlm_test_openai_fix_url),
                )
                skip(
                    listOf(
                        VlmCheckId.OpenAiEndpoint,
                        VlmCheckId.OpenAiModel,
                        VlmCheckId.OpenAiApiKey,
                        VlmCheckId.OpenAiVision,
                    ),
                )
                return results
            }
            update(
                id = VlmCheckId.OpenAiUrl,
                status = VlmCheckStatus.Passed,
                detail = UiText.StringResource(R.string.vlm_test_openai_url_valid, config.normalizedBaseUrl),
            )

            coroutineContext.ensureActive()
            update(VlmCheckId.OpenAiEndpoint, VlmCheckStatus.Running)
            val modelsResult = client.listModels(config)
            coroutineContext.ensureActive()
            val models = modelsResult.getOrNull()
            if (models == null) {
                val error = modelsResult.exceptionOrNull()
                if (error is OpenAiCompatibleApiException && isAuthCode(error.httpCode)) {
                    update(
                        id = VlmCheckId.OpenAiEndpoint,
                        status = VlmCheckStatus.Warning,
                        detail =
                            UiText.StringResource(
                                R.string.vlm_test_openai_endpoint_auth_warning,
                                describeError(error),
                            ),
                    )
                    update(
                        id = VlmCheckId.OpenAiModel,
                        status = VlmCheckStatus.Skipped,
                        detail = UiText.StringResource(R.string.vlm_test_openai_model_skipped_auth),
                    )
                    update(
                        id = VlmCheckId.OpenAiApiKey,
                        status = VlmCheckStatus.Failed,
                        detail = UiText.DynamicString(describeError(error)),
                        remediation = UiText.StringResource(R.string.vlm_test_openai_fix_key_auth),
                    )
                    update(
                        id = VlmCheckId.OpenAiVision,
                        status = VlmCheckStatus.Skipped,
                        detail = UiText.StringResource(R.string.vlm_test_skipped_dependency),
                    )
                    return results
                }
                update(
                    id = VlmCheckId.OpenAiEndpoint,
                    status = VlmCheckStatus.Failed,
                    detail = UiText.DynamicString(describeError(error)),
                    remediation = endpointRemediation(error),
                )
                skip(listOf(VlmCheckId.OpenAiModel, VlmCheckId.OpenAiApiKey, VlmCheckId.OpenAiVision))
                return results
            }
            update(
                id = VlmCheckId.OpenAiEndpoint,
                status = VlmCheckStatus.Passed,
                detail = UiText.StringResource(R.string.vlm_test_openai_endpoint_ok, models.size),
            )

            update(VlmCheckId.OpenAiModel, VlmCheckStatus.Running)
            if (modelId.isEmpty()) {
                update(
                    id = VlmCheckId.OpenAiModel,
                    status = VlmCheckStatus.Failed,
                    detail = UiText.StringResource(R.string.vlm_test_openai_model_blank_detail),
                    remediation = UiText.StringResource(R.string.vlm_test_openai_fix_model),
                )
                skip(listOf(VlmCheckId.OpenAiApiKey, VlmCheckId.OpenAiVision))
                return results
            }
            if (modelId !in models) {
                val detail =
                    if (models.isEmpty()) {
                        UiText.StringResource(R.string.vlm_test_openai_model_missing_no_models, modelId)
                    } else {
                        UiText.StringResource(
                            R.string.vlm_test_openai_model_missing_detail,
                            modelId,
                            models.take(MAX_LISTED_MODELS_IN_ERROR).joinToString(", "),
                        )
                    }
                update(
                    id = VlmCheckId.OpenAiModel,
                    status = VlmCheckStatus.Failed,
                    detail = detail,
                    remediation = UiText.StringResource(R.string.vlm_test_openai_fix_model),
                )
                skip(listOf(VlmCheckId.OpenAiApiKey, VlmCheckId.OpenAiVision))
                return results
            }
            update(
                id = VlmCheckId.OpenAiModel,
                status = VlmCheckStatus.Passed,
                detail = UiText.StringResource(R.string.vlm_test_openai_model_ok, modelId),
            )

            coroutineContext.ensureActive()
            update(VlmCheckId.OpenAiApiKey, VlmCheckStatus.Running)
            val textResult = client.testTextCompletion(config)
            coroutineContext.ensureActive()
            val textError = textResult.exceptionOrNull()
            if (textError != null) {
                Timber.w("OpenAI diagnostic check %s failed: %s", VlmCheckId.OpenAiApiKey, describeError(textError))
                update(
                    id = VlmCheckId.OpenAiApiKey,
                    status = VlmCheckStatus.Failed,
                    detail = UiText.DynamicString(describeError(textError)),
                    remediation = chatFailureRemediation(textError),
                )
                update(
                    id = VlmCheckId.OpenAiVision,
                    status = VlmCheckStatus.Skipped,
                    detail = UiText.StringResource(R.string.vlm_test_skipped_dependency),
                )
                return results
            }
            update(
                id = VlmCheckId.OpenAiApiKey,
                status = VlmCheckStatus.Passed,
                detail = UiText.StringResource(R.string.vlm_test_openai_api_key_ok, modelId),
            )

            update(VlmCheckId.OpenAiVision, VlmCheckStatus.Running)
            val diagnosticImage =
                try {
                    imagePreprocessor.createDiagnosticImageForUpload()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    update(
                        id = VlmCheckId.OpenAiVision,
                        status = VlmCheckStatus.Failed,
                        detail = UiText.DynamicString(describeError(e)),
                        remediation = UiText.StringResource(R.string.vlm_test_openai_fix_vision_generic),
                    )
                    return results
                }
            coroutineContext.ensureActive()
            val imageBase64 = Base64.encodeToString(diagnosticImage.jpegBytes, Base64.NO_WRAP)
            val visionResult = client.testVisionRecipeExtraction(config, imageBase64)
            coroutineContext.ensureActive()
            val visionError = visionResult.exceptionOrNull()
            if (visionError != null) {
                Timber.w("OpenAI diagnostic check %s failed: %s", VlmCheckId.OpenAiVision, describeError(visionError))
                update(
                    id = VlmCheckId.OpenAiVision,
                    status = VlmCheckStatus.Failed,
                    detail = UiText.DynamicString(describeError(visionError)),
                    remediation = visionFailureRemediation(visionError),
                )
                return results
            }

            val rawOutput = visionResult.getOrDefault("")
            val validation = RecipeResponseValidator.validate(rawOutput, parser)
            if (!validation.isValid) {
                update(
                    id = VlmCheckId.OpenAiVision,
                    status = VlmCheckStatus.Failed,
                    detail =
                        UiText.StringResource(
                            R.string.vlm_test_openai_vision_invalid_detail,
                            validation.errors.joinToString("; "),
                        ),
                    remediation =
                        UiText.StringResource(
                            if (validation.schemaValid) {
                                R.string.vlm_test_openai_fix_vision_empty
                            } else {
                                R.string.vlm_test_openai_fix_vision_format
                            },
                        ),
                )
                return results
            }
            update(
                id = VlmCheckId.OpenAiVision,
                status = VlmCheckStatus.Passed,
                detail = UiText.StringResource(R.string.vlm_test_openai_vision_ok),
            )
            return results
        }

        private fun endpointRemediation(error: Throwable?): UiText =
            when {
                error is OpenAiCompatibleApiException &&
                    error.httpCode == 404 -> UiText.StringResource(R.string.vlm_test_openai_fix_endpoint_404)
                error is OpenAiCompatibleApiException && error.isProtocolError ->
                    UiText.StringResource(R.string.vlm_test_openai_fix_not_openai)
                error is OpenAiCompatibleApiException && (error.httpCode == 400 || error.httpCode == 405) ->
                    UiText.StringResource(R.string.vlm_test_openai_fix_not_openai)
                error is OpenAiCompatibleApiException && error.httpCode != null ->
                    UiText.StringResource(R.string.vlm_test_openai_fix_endpoint_http)
                error is UnknownHostException -> UiText.StringResource(R.string.vlm_test_openai_fix_dns)
                error is SSLException -> UiText.StringResource(R.string.vlm_test_openai_fix_ssl)
                error is SocketTimeoutException -> UiText.StringResource(R.string.vlm_test_openai_fix_timeout)
                error is ConnectException -> UiText.StringResource(R.string.vlm_test_openai_fix_connect)
                error is IOException -> UiText.StringResource(R.string.vlm_test_openai_fix_unreachable)
                else -> UiText.StringResource(R.string.vlm_test_openai_fix_endpoint_http)
            }

        internal fun chatFailureRemediation(error: Throwable?): UiText {
            if (error is OpenAiCompatibleApiException) {
                val lowerMessage = error.message.orEmpty().lowercase()
                return when {
                    isAuthCode(error.httpCode) -> UiText.StringResource(R.string.vlm_test_openai_fix_key_auth)
                    error.httpCode == 429 -> UiText.StringResource(R.string.vlm_test_openai_fix_key_quota)
                    isTransientServerCode(error.httpCode) ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_server_unavailable)
                    error.isEmptyContent -> UiText.StringResource(R.string.vlm_test_openai_fix_key_empty_content)
                    error.httpCode == 404 && lowerMessage.contains("model") ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_key_model_access)
                    error.httpCode == 404 -> UiText.StringResource(R.string.vlm_test_openai_fix_chat_request)
                    error.isProtocolError -> UiText.StringResource(R.string.vlm_test_openai_fix_protocol)
                    isModelAccessError(lowerMessage) ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_key_model_access)
                    error.httpCode != null -> UiText.StringResource(R.string.vlm_test_openai_fix_chat_request)
                    else -> UiText.StringResource(R.string.vlm_test_openai_fix_protocol)
                }
            }
            return endpointRemediation(error)
        }

        internal fun visionFailureRemediation(error: Throwable?): UiText {
            if (error is OpenAiCompatibleApiException) {
                val lowerMessage = error.message.orEmpty().lowercase()
                return when {
                    isAuthCode(error.httpCode) -> UiText.StringResource(R.string.vlm_test_openai_fix_key_auth)
                    error.httpCode == 429 -> UiText.StringResource(R.string.vlm_test_openai_fix_key_quota)
                    isTransientServerCode(error.httpCode) ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_server_unavailable)
                    error.isEmptyContent -> UiText.StringResource(R.string.vlm_test_openai_fix_vision_empty)
                    lowerMessage.contains("refus") ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_vision_refused)
                    isVisionUnsupported(lowerMessage) ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_vision_not_supported)
                    isModelAccessError(lowerMessage) ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_key_model_access)
                    error.isProtocolError -> UiText.StringResource(R.string.vlm_test_openai_fix_protocol)
                    error.httpCode != null ->
                        UiText.StringResource(R.string.vlm_test_openai_fix_vision_rejected)
                    else -> UiText.StringResource(R.string.vlm_test_openai_fix_vision_generic)
                }
            }
            return endpointRemediation(error)
        }

        private fun describeError(error: Throwable?): String {
            if (error == null) return "Unknown error"
            val message = error.message?.trim().orEmpty()
            return message.ifEmpty { error.javaClass.simpleName }
        }

        private fun isAuthCode(httpCode: Int?): Boolean = httpCode == 401 || httpCode == 403

        private fun isTransientServerCode(httpCode: Int?): Boolean = httpCode == 502 || httpCode == 503 || httpCode == 504

        private fun isModelAccessError(lowerMessage: String): Boolean {
            if (!lowerMessage.contains("model")) return false
            return lowerMessage.contains("not found") ||
                lowerMessage.contains("does not exist") ||
                lowerMessage.contains("unknown") ||
                lowerMessage.contains("not have access") ||
                lowerMessage.contains("not allowed") ||
                lowerMessage.contains("permission") ||
                lowerMessage.contains("invalid model") ||
                lowerMessage.contains("not supported")
        }

        private fun isVisionUnsupported(lowerMessage: String): Boolean {
            val mentionsImage =
                lowerMessage.contains("image") ||
                    lowerMessage.contains("vision") ||
                    lowerMessage.contains("multimodal") ||
                    lowerMessage.contains("multi-modal") ||
                    lowerMessage.contains("image_url") ||
                    lowerMessage.contains("input_image")
            val mentionsUnsupported =
                lowerMessage.contains("not support") ||
                    lowerMessage.contains("unsupported") ||
                    lowerMessage.contains("cannot") ||
                    lowerMessage.contains("only text") ||
                    lowerMessage.contains("only supported") ||
                    lowerMessage.contains("invalid content type")
            return mentionsImage && mentionsUnsupported
        }

        companion object {
            private const val MAX_LISTED_MODELS_IN_ERROR = 8
        }
    }
