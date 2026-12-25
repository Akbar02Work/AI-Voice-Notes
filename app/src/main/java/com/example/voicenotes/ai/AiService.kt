package com.example.voicenotes.ai

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class InferenceMode { CLOUD, LOCAL }

data class AudioInput(val file: File)
data class AiSummary(val title: String, val summary: String)

private val lenientJson = Json { isLenient = true; ignoreUnknownKeys = true }
private val FENCE_START = Regex("^```[a-zA-Z0-9_-]*\\s*")
private val FENCE_END = Regex("\\s*```$")

internal fun parseAiResponse(raw: String): AiSummary {
    val trimmed = raw.trim()
    val unfenced = trimmed.replace(FENCE_START, "").replace(FENCE_END, "").trim()
    val candidate = extractJsonObject(unfenced) ?: unfenced
    val parsed = parseAiJson(candidate) ?: return AiSummary("Voice note", trimmed.take(200))
    return AiSummary(
        parsed.title.ifBlank { "Voice note" },
        parsed.summary.ifBlank { candidate.take(200) }
    )
}

internal fun parseAiJson(candidate: String): AiSummary? {
    val obj = runCatching { lenientJson.parseToJsonElement(candidate) as? JsonObject }.getOrNull() ?: return null
    return AiSummary(obj.stringField("title").orEmpty(), obj.stringField("summary").orEmpty())
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()

internal fun extractJsonObject(text: String): String? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    return if (start >= 0 && end > start) text.substring(start, end + 1) else null
}
