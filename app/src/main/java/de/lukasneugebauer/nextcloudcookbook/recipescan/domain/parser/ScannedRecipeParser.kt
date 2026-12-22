package de.lukasneugebauer.nextcloudcookbook.recipescan.domain.parser

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import de.lukasneugebauer.nextcloudcookbook.recipescan.domain.model.ScannedRecipeDraft
import java.time.Duration
import java.util.Locale

class ScannedRecipeParseException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Parses and sanitizes raw VLM text/JSON output into a [ScannedRecipeDraft].
 * Resilient against thinking tags, Markdown code fences, and alternate field representations
 * (e.g. ISO-8601 or localized duration strings, serving ranges, or numbered list prefixes).
 */
class ScannedRecipeParser {
    internal sealed interface JsonExtractionResult {
        data class Found(
            val json: String,
        ) : JsonExtractionResult

        data object Truncated : JsonExtractionResult

        data object NotFound : JsonExtractionResult
    }

    fun parse(rawOutput: String): Result<ScannedRecipeDraft> =
        runCatching {
            val jsonString =
                when (val extracted = extractJsonObjectWithStatus(rawOutput)) {
                    is JsonExtractionResult.Found -> extracted.json
                    JsonExtractionResult.Truncated ->
                        throw ScannedRecipeParseException(
                            "Model output was cut off before completing the JSON object. Try increasing the token limit in AI model settings.",
                        )
                    JsonExtractionResult.NotFound ->
                        throw ScannedRecipeParseException("Model output did not contain a JSON object.")
                }

            val element =
                try {
                    JsonParser.parseString(jsonString)
                } catch (e: Exception) {
                    throw ScannedRecipeParseException("Model output contained malformed JSON.", e)
                }

            if (!element.isJsonObject) {
                throw ScannedRecipeParseException("Expected a JSON object for extracted recipe.")
            }

            val obj = element.asJsonObject
            val prepMinutes = parseDurationMinutes(obj.firstPresent("prepTimeMinutes", "prepTime", "prep_time"))
            val cookMinutes = parseDurationMinutes(obj.firstPresent("cookTimeMinutes", "cookTime", "cook_time"))
            val explicitTotalMinutes = parseDurationMinutes(obj.firstPresent("totalTimeMinutes", "totalTime", "total_time"))
            val totalMinutes =
                explicitTotalMinutes
                    ?: if (prepMinutes != null && cookMinutes != null) {
                        prepMinutes + cookMinutes
                    } else {
                        null
                    }

            val instructions =
                parseStringList(
                    obj.firstPresent("instructions", "recipeInstructions", "steps"),
                    stripListPrefix = true,
                    deduplicate = false,
                )
            val rawDescription = parseString(obj.firstPresent("description", "summary"))
            val description =
                if (isDuplicateOfInstructions(rawDescription, instructions)) {
                    ""
                } else {
                    rawDescription
                }

            val draft =
                ScannedRecipeDraft(
                    name = parseString(obj.firstPresent("name", "title")),
                    description = description,
                    servings = parseServings(obj.firstPresent("servings", "recipeYield", "yield", "portions")),
                    prepTimeMinutes = prepMinutes,
                    cookTimeMinutes = cookMinutes,
                    totalTimeMinutes = totalMinutes,
                    category = parseString(obj.firstPresent("category", "recipeCategory")),
                    keywords =
                        parseStringList(
                            obj.firstPresent("keywords", "tags"),
                            stripListPrefix = false,
                            deduplicate = true,
                        ),
                    tools =
                        parseStringList(
                            obj.firstPresent("tools", "tool", "equipment"),
                            stripListPrefix = true,
                            deduplicate = true,
                        ),
                    ingredients =
                        normalizeIngredients(
                            parseStringList(
                                obj.firstPresent("ingredients", "recipeIngredient"),
                                stripListPrefix = true,
                                deduplicate = false,
                            ),
                        ),
                    instructions = instructions,
                )

            if (draft.isEmpty) {
                throw ScannedRecipeParseException("No recipe content could be extracted from the image.")
            }

            draft
        }

    internal fun extractJsonObject(rawOutput: String): String? =
        (extractJsonObjectWithStatus(rawOutput) as? JsonExtractionResult.Found)?.json

    internal fun extractJsonObjectWithStatus(rawOutput: String): JsonExtractionResult {
        val cleaned =
            rawOutput
                .replace(THINK_BLOCK_REGEX, "")
                .replace(MARKDOWN_FENCE_START_REGEX, "")
                .replace(MARKDOWN_FENCE_END_REGEX, "")
                .trim()

        val startIndex = cleaned.indexOf('{')
        if (startIndex < 0) return JsonExtractionResult.NotFound

        var depth = 0
        var inString = false
        var escaped = false

        for (i in startIndex until cleaned.length) {
            val ch = cleaned[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return JsonExtractionResult.Found(cleaned.substring(startIndex, i + 1))
                        }
                    }
                }
            }
        }
        return JsonExtractionResult.Truncated
    }

    internal fun parseDurationMinutes(element: JsonElement?): Int? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val primitive = element.asJsonPrimitive
            if (primitive.isNumber) {
                val value = primitive.asInt
                return value.takeIf { it in 1..MAX_REASONABLE_DURATION_MINUTES }
            }
            if (primitive.isString) {
                return parseDurationStringToMinutes(primitive.asString)
            }
        }
        return null
    }

    internal fun parseDurationStringToMinutes(raw: String): Int? {
        val text = raw.trim()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return null

        // Plain integer minutes as string, e.g. "35"
        text.toIntOrNull()?.let { minutes ->
            return minutes.takeIf { it in 1..MAX_REASONABLE_DURATION_MINUTES }
        }

        // ISO-8601 duration, e.g. "PT1H30M0S" or "PT45M"
        if (text.uppercase(Locale.ROOT).startsWith("PT")) {
            runCatching { Duration.parse(text.uppercase(Locale.ROOT)) }
                .getOrNull()
                ?.toMinutes()
                ?.toInt()
                ?.let { minutes ->
                    return minutes.takeIf { it in 1..MAX_REASONABLE_DURATION_MINUTES }
                }
        }

        // Human-readable localized durations, e.g. "1 Std. 20 Min.", "1h 30m", "45 min", "2 hours"
        val lower = text.lowercase(Locale.ROOT)
        var totalMinutes = 0
        var matchedAny = false

        HOURS_REGEX.find(lower)?.let { match ->
            val hours = match.groupValues[1].replace(',', '.').toDoubleOrNull()
            if (hours != null) {
                totalMinutes += (hours * 60.0).toInt()
                matchedAny = true
            }
        }
        MINUTES_REGEX.find(lower)?.let { match ->
            val mins = match.groupValues[1].toIntOrNull()
            if (mins != null) {
                totalMinutes += mins
                matchedAny = true
            }
        }

        return if (matchedAny && totalMinutes in 1..MAX_REASONABLE_DURATION_MINUTES) {
            totalMinutes
        } else {
            null
        }
    }

    internal fun parseServings(element: JsonElement?): Int? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val primitive = element.asJsonPrimitive
            if (primitive.isNumber) {
                return primitive.asInt.takeIf { it in 1..MAX_REASONABLE_SERVINGS }
            }
            if (primitive.isString) {
                val match = FIRST_POSITIVE_INT_REGEX.find(primitive.asString)
                return match?.value?.toIntOrNull()?.takeIf { it in 1..MAX_REASONABLE_SERVINGS }
            }
        }
        return null
    }

    internal fun normalizeIngredients(rawIngredients: List<String>): List<String> {
        val result = mutableListOf<String>()

        fun addHeading(rawHeading: String) {
            val heading = rawHeading.trim().trimEnd(':').trim()
            if (heading.isEmpty()) return
            val formatted = "## $heading"
            if (!result.lastOrNull().equals(formatted, ignoreCase = true)) {
                result += formatted
            }
        }

        for (entry in rawIngredients) {
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("##")) {
                addHeading(trimmed.removePrefix("##"))
                continue
            }

            val standaloneMatch = STANDALONE_HEADING_REGEX.matchEntire(trimmed)
            if (standaloneMatch != null) {
                val label = standaloneMatch.groupValues[1].trim()
                if (label.lowercase(Locale.ROOT) !in NON_SECTION_PREFIXES) {
                    addHeading(label)
                    continue
                }
            }

            val inlineSectionMatch = INLINE_SECTION_INGREDIENT_REGEX.matchEntire(trimmed)
            if (inlineSectionMatch != null) {
                val label = inlineSectionMatch.groupValues[1].trim()
                val rest = inlineSectionMatch.groupValues[2].trim()
                val splitRest = splitQuantifiedIngredients(rest)
                if (label.lowercase(Locale.ROOT) !in NON_SECTION_PREFIXES &&
                    (splitRest.size > 1 || startsWithQuantity(rest))
                ) {
                    addHeading(label)
                    result += splitRest
                    continue
                }
            }

            result += splitQuantifiedIngredients(trimmed)
        }

        return result
    }

    internal fun splitQuantifiedIngredients(raw: String): List<String> {
        val trailingQuantities = extractTrailingQuantities(raw.trim())
        if (trailingQuantities != null) {
            val (namesPart, quantities) = trailingQuantities
            val names = splitByConjunction(namesPart)
            if (names.size > 1 && names.size == quantities.size) {
                return names.zip(quantities) { name, quantity ->
                    "${normalizeQuantitySpacing(quantity)} $name"
                }
            }
        }
        return splitByConjunction(raw)
    }

    /**
     * Recognizes lfm3-style output such as "Mehl & Backpulver (300g / 1 Pck.)", where the
     * quantities of several ingredients are collected in one trailing parenthetical group.
     */
    private fun extractTrailingQuantities(raw: String): Pair<String, List<String>>? {
        val match = TRAILING_QUANTITY_GROUP_REGEX.matchEntire(raw) ?: return null
        val namesPart = match.groupValues[1].trim()
        if (namesPart.isEmpty()) return null
        val quantities =
            match.groupValues[2]
                .split('/', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        if (quantities.size < 2 || quantities.any { !startsWithQuantity(it) }) return null
        return namesPart to quantities
    }

    private fun splitByConjunction(raw: String): List<String> {
        val parts = mutableListOf<String>()
        var parenDepth = 0
        var segmentStart = 0
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when (ch) {
                '(', '[' -> parenDepth++
                ')', ']' -> if (parenDepth > 0) parenDepth--
            }
            if (parenDepth == 0) {
                val separatorLength =
                    when {
                        ch == ',' || ch == ';' || ch == '&' -> 1
                        isUndConjunction(raw, i) -> 3
                        else -> 0
                    }
                if (separatorLength > 0) {
                    val hasSpaceAfter = i + separatorLength < raw.length && raw[i + separatorLength].isWhitespace()
                    val hasSpaceBefore = i > 0 && raw[i - 1].isWhitespace()
                    val before = raw.substring(segmentStart, i).trim()
                    val after = raw.substring(i + separatorLength).trimStart()
                    val shouldSplit =
                        when (ch) {
                            ',' -> hasSpaceAfter && before.length >= 2 && startsWithQuantity(after)
                            ';' -> before.length >= 2 && startsWithQuantity(after)
                            '&' -> hasSpaceAfter && hasSpaceBefore && before.length >= 2 && after.isNotEmpty()
                            else -> before.length >= 2 && after.isNotEmpty()
                        }
                    if (shouldSplit) {
                        parts += normalizeQuantitySpacing(before)
                        segmentStart = i + separatorLength
                        if (separatorLength == 3) i += 2
                    }
                }
            }
            i++
        }
        val tail = raw.substring(segmentStart).trim()
        if (tail.isNotEmpty()) {
            parts += normalizeQuantitySpacing(tail)
        }
        return parts
    }

    private fun isUndConjunction(
        raw: String,
        index: Int,
    ): Boolean {
        if (index + 3 > raw.length) return false
        if (!raw.substring(index, index + 3).equals("und", ignoreCase = true)) return false
        val hasSpaceBefore = index > 0 && raw[index - 1].isWhitespace()
        val hasSpaceAfter = index + 3 < raw.length && raw[index + 3].isWhitespace()
        return hasSpaceBefore && hasSpaceAfter
    }

    private fun normalizeQuantitySpacing(quantity: String): String = quantity.replace(LEADING_NUMBER_REGEX, "$1 ")

    private fun startsWithQuantity(text: String): Boolean {
        val first = text.firstOrNull() ?: return false
        return first.isDigit() || Character.getType(first) == Character.OTHER_NUMBER.toInt()
    }

    private fun isDuplicateOfInstructions(
        description: String,
        instructions: List<String>,
    ): Boolean {
        if (description.isEmpty() || instructions.isEmpty()) return false
        val normalizedDescription = description.lowercase(Locale.ROOT)
        if (instructions.any { it.lowercase(Locale.ROOT) == normalizedDescription }) {
            return true
        }
        val joined = instructions.joinToString(separator = " ").lowercase(Locale.ROOT)
        return joined == normalizedDescription
    }

    private fun parseString(element: JsonElement?): String {
        if (element == null || element.isJsonNull || !element.isJsonPrimitive) return ""
        return element.asString.replace(WHITESPACE_REGEX, " ").trim()
    }

    private fun parseStringList(
        element: JsonElement?,
        stripListPrefix: Boolean,
        deduplicate: Boolean,
    ): List<String> {
        if (element == null || element.isJsonNull) return emptyList()
        val rawItems =
            when {
                element.isJsonArray ->
                    element.asJsonArray.mapNotNull { item ->
                        if (item != null && item.isJsonPrimitive) item.asString else null
                    }
                element.isJsonPrimitive && element.asJsonPrimitive.isString ->
                    element.asString.split('\n', ',', ';')
                else -> emptyList()
            }

        val cleaned =
            rawItems
                .map { raw ->
                    val normalized = raw.replace(WHITESPACE_REGEX, " ").trim()
                    if (stripListPrefix) {
                        normalized.replace(LEADING_LIST_MARKER_REGEX, "").trim()
                    } else {
                        normalized
                    }
                }.filter { it.isNotEmpty() }

        return if (deduplicate) cleaned.distinct() else cleaned
    }

    private fun JsonObject.firstPresent(vararg keys: String): JsonElement? {
        for (key in keys) {
            if (has(key) && !get(key).isJsonNull) {
                return get(key)
            }
        }
        return null
    }

    companion object {
        private const val MAX_REASONABLE_DURATION_MINUTES = 7 * 24 * 60
        private const val MAX_REASONABLE_SERVINGS = 200

        private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val MARKDOWN_FENCE_START_REGEX = Regex("^```(?:json)?\\s*", RegexOption.MULTILINE)
        private val MARKDOWN_FENCE_END_REGEX = Regex("\\s*```\\s*$", RegexOption.MULTILINE)
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val LEADING_LIST_MARKER_REGEX = Regex("^(?:[-*•·]|\\d+[.):])\\s+")
        private val FIRST_POSITIVE_INT_REGEX = Regex("\\d+")
        private val HOURS_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:h|hr|hrs|hour|hours|std\\.?|stunde|stunden)\\b")
        private val MINUTES_REGEX = Regex("(\\d+)\\s*(?:m|min\\.?|mins|minute|minutes|minuten)\\b")
        private val TRAILING_QUANTITY_GROUP_REGEX = Regex("^(.+?)\\s*\\(([^()]*)\\)\\s*$")
        private val LEADING_NUMBER_REGEX = Regex("^(\\d+(?:[.,]\\d+)?)(?=[^\\d\\s\\-/.,])")
        private val STANDALONE_HEADING_REGEX = Regex("^([^:\\d]{2,40}):$")
        private val INLINE_SECTION_INGREDIENT_REGEX = Regex("^([^:\\d]{2,40}):\\s+(.+)$")
        private val NON_SECTION_PREFIXES =
            setOf(
                "optional",
                "note",
                "tip",
                "tipp",
                "hinweis",
                "alternativ",
                "alternative",
            )
    }
}
