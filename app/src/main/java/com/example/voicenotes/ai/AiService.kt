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
    return runCatching {
        val obj = lenientJson.parseToJsonElement(candidate) as? JsonObject
            ?: return AiSummary("Voice note", trimmed.take(200))
        val title = obj.stringField("title")?.takeIf(String::isNotBlank) ?: "Voice note"
        val summary = obj.stringField("summary")?.takeIf(String::isNotBlank)
            ?: candidate.take(200).ifBlank { trimmed.take(200) }
        AiSummary(title, summary)
    }.getOrElse { AiSummary("Voice note", trimmed.take(200)) }
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()

private fun extractJsonObject(text: String): String? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    return if (start >= 0 && end > start) text.substring(start, end + 1) else null
}
