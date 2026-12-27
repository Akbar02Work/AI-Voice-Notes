package com.example.voicenotes.ai

import android.util.Log
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * On-device LLM summarization backed by downloaded GGUF model files.
 *
 * Returns `null` when LLM inference is unavailable, fails, or produces ungrounded output so
 * callers can fall back cleanly to [LocalTextProcessor] without ever losing the saved transcript.
 */
interface LocalLlmSummarizer {
    suspend fun summarize(transcript: String, llmModelFile: File?): AiSummary?
}

internal enum class SummaryLanguage { RU, EN }

@Singleton
class GgufLocalLlmSummarizer @Inject constructor(
    private val textProcessor: LocalTextProcessor
) : LocalLlmSummarizer {
    override suspend fun summarize(transcript: String, llmModelFile: File?): AiSummary? {
        if (llmModelFile?.isFile != true || transcript.isBlank()) return null
        val boundedInput = prepareLocalLlmInput(transcript)
        // Do not generate from a partial transcript: use the extractive fallback over all of it.
        if (!canUseLocalLlm(boundedInput)) return null
        val language = detectSummaryLanguage(boundedInput)

        var model: LlamaModel? = null
        try {
            // Hold the returned native handle even if cancellation arrives during the load.
            withContext(NonCancellable) {
                model = Llama.loadModel(
                    llmModelFile.absolutePath,
                    LlamaConfig(
                        contextSize = CONTEXT_SIZE,
                        threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                        gpuLayers = 0,
                        temperature = 0f
                    )
                )
            }
            val result = Llama.complete(
                model = requireNotNull(model),
                prompt = buildLocalSummaryUserPrompt(boundedInput, language),
                systemPrompt = buildLocalSummarySystemPrompt(language),
                maxTokens = MAX_OUTPUT_TOKENS
            )
            runCatching {
                Log.d(
                    TAG,
                    "LLM ${llmModelFile.name} lang=$language tokens=${result.tokensGenerated} " +
                        "tps=${"%.1f".format(result.tokensPerSecond)} genMs=${result.generateTimeMs}"
                )
            }
            val parsed = parseLocalLlmSummary(result.text, boundedInput, textProcessor)
            if (parsed == null) {
                runCatching { Log.w(TAG, "Rejected ungrounded or unparseable local LLM output") }
            }
            return parsed
        } finally {
            model?.let(Llama::releaseModel)
        }
    }

    private companion object {
        const val TAG = "LocalLlmSummarizer"
        const val CONTEXT_SIZE = 2048
        const val MAX_OUTPUT_TOKENS = 110
    }
}

internal fun canUseLocalLlm(text: String): Boolean =
    text.length <= MAX_INPUT_CHARS && hasEnoughContentForLlm(text) && !containsNegation(text)

internal fun hasEnoughContentForLlm(text: String): Boolean {
    var words = 0
    var letters = 0
    var inWord = false
    for (ch in text) {
        if (ch.isLetterOrDigit()) {
            letters++
            if (!inWord) {
                words++
                inWord = true
            }
        } else if (ch != '\'' && ch != '’' && ch != '-') {
            inWord = false
        }
    }
    return words >= 3 && letters >= 12
}

internal fun detectSummaryLanguage(text: String): SummaryLanguage {
    var cyrillic = 0
    var latin = 0
    for (ch in text) {
        when {
            ch in '\u0400'..'\u04FF' -> cyrillic++
            ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
        }
    }
    return if (cyrillic > 0 && cyrillic * 100 >= (cyrillic + latin) * 35) {
        SummaryLanguage.RU
    } else {
        SummaryLanguage.EN
    }
}

internal fun prepareLocalLlmInput(transcript: String): String =
    transcript.trim().replace(WHITESPACE_REGEX, " ")

internal fun buildLocalSummarySystemPrompt(language: SummaryLanguage): String = when (language) {
    SummaryLanguage.RU ->
        "Сделай короткий заголовок и краткое саммари текста. " +
            "Используй только то, что есть в тексте. Ничего не придумывай и не объясняй."
    SummaryLanguage.EN ->
        "Write a short title and a brief summary of the text. " +
            "Use only facts stated in the text. Do not invent details, add outside knowledge, or explain anything."
}

internal fun buildLocalSummaryUserPrompt(transcript: String, language: SummaryLanguage): String = when (language) {
    SummaryLanguage.RU -> buildString {
        appendLine("Текст:")
        appendLine(transcript)
        appendLine()
        appendLine("Ответь строго в 2 строки:")
        appendLine("Заголовок: <2–4 слова>")
        append("Саммари: <1–2 коротких предложения по тексту>")
    }
    SummaryLanguage.EN -> buildString {
        appendLine("Text:")
        appendLine(transcript)
        appendLine()
        appendLine("Reply in strictly 2 lines:")
        appendLine("Title: <2-4 words>")
        append("Summary: <1-2 short sentences from the text>")
    }
}

internal fun parseLocalLlmSummary(
    rawOutput: String,
    transcript: String,
    textProcessor: LocalTextProcessor = LocalTextProcessor()
): AiSummary? {
    val trimmed = rawOutput.trim()
    if (trimmed.isEmpty()) return null
    if (!containsCjk(transcript) && containsCjk(trimmed)) return null

    val unfenced = trimmed
        .replace(CODE_FENCE_START, "")
        .replace(CODE_FENCE_END, "")
        .trim()

    // Support JSON responses if a model emits JSON despite the two-line template.
    val fromJson = extractJsonObject(unfenced)?.let(::parseAiJson)
    if (fromJson != null) {
        return finalizeLocalSummary(fromJson.title, fromJson.summary, transcript, textProcessor)
    }

    var title: String? = null
    val summaryLines = mutableListOf<String>()
    var inSummary = false

    for (rawLine in unfenced.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val titleMatch = TITLE_PREFIX.find(line)
        val summaryMatch = SUMMARY_PREFIX.find(line)
        when {
            titleMatch != null -> {
                title = line.substring(titleMatch.range.last + 1).trim()
                inSummary = false
            }
            summaryMatch != null -> {
                val content = line.substring(summaryMatch.range.last + 1).trim()
                if (content.isNotEmpty()) summaryLines.add(content)
                inSummary = true
            }
            inSummary -> summaryLines.add(line)
        }
    }

    val summary = summaryLines.joinToString(" ").trim()
    if (summary.isBlank()) return null
    return finalizeLocalSummary(title, summary, transcript, textProcessor)
}

private fun finalizeLocalSummary(
    rawTitle: String?,
    rawSummary: String,
    transcript: String,
    textProcessor: LocalTextProcessor
): AiSummary? {
    val cleanSummary = sanitizeSummary(rawSummary) ?: return null
    if (!isSummaryGrounded(cleanSummary, transcript)) return null
    val cleanTitle = rawTitle?.let(::sanitizeTitle)?.takeIf { title ->
        hasSupportedNumbers(title, transcript) && hasGroundedTitle(title, transcript)
    } ?: textProcessor.createTitle(cleanSummary, cleanSummary, maxWords = MAX_TITLE_WORDS)
    return AiSummary(title = cleanTitle, summary = cleanSummary)
}

/**
 * Rejects hallucinated expansions or off-topic essays from small on-device models.
 */
internal fun isSummaryGrounded(summary: String, transcript: String): Boolean {
    if (!hasSupportedNumbers(summary, transcript)) return false
    if (containsNegation(summary) || containsNegation(transcript)) return false
    val maxAllowedLen = maxOf(transcript.length + 45, (transcript.length * 130) / 100)
    if (summary.length > maxAllowedLen) return false

    val sourceStems = extractContentStems(transcript)
    val summaryStems = extractContentStems(summary)
    if (summaryStems.isEmpty()) {
        return transcript.contains(summary.trimEnd('.', '!', '?', '…'), ignoreCase = true)
    }

    val matched = summaryStems.count { it in sourceStems }
    return matched * 100 >= summaryStems.size * MIN_GROUNDING_PERCENT
}

private fun containsNegation(text: String): Boolean =
    NEGATION.containsMatchIn(text) || CONTRACTION_NEGATION.containsMatchIn(text)

private fun hasSupportedNumbers(candidate: String, transcript: String): Boolean {
    val sourceNumbers = NUMBER_TOKEN.findAll(transcript).map { it.value }.toSet()
    return NUMBER_TOKEN.findAll(candidate).all { it.value in sourceNumbers }
}

private fun hasGroundedTitle(title: String, transcript: String): Boolean {
    val titleStems = extractContentStems(title)
    if (titleStems.isEmpty()) return title.lowercase() in transcript.lowercase()
    val sourceStems = extractContentStems(transcript)
    return titleStems.count { it in sourceStems } * 100 >= titleStems.size * MIN_GROUNDING_PERCENT
}

private fun extractContentStems(text: String): Set<String> {
    val stems = HashSet<String>()
    var start = -1
    for (i in 0..text.length) {
        val isWordChar = i < text.length && text[i].isLetterOrDigit()
        if (isWordChar) {
            if (start < 0) start = i
        } else if (start >= 0) {
            val word = text.substring(start, i).lowercase()
            if (word.length >= 4 && word !in GROUNDING_STOP_WORDS) {
                stems.add(word.take(4))
            }
            start = -1
        }
    }
    return stems
}

internal fun sanitizeTitle(raw: String): String? {
    var cleaned = raw
        .replace(MARKDOWN_DECORATION, "")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    cleaned = stripWrapping(cleaned)
    cleaned = cleaned.trimEnd('.', ':', ';', ',', '—', '-').trim()
    if (cleaned.isBlank() || cleaned.lowercase() in PLACEHOLDER_OUTPUTS) return null
    if (!cleaned.any(Char::isLetterOrDigit)) return null

    // Keep titles concise even if a small 0.5B model copies a full sentence into Title.
    val words = cleaned.split(' ').filter(String::isNotBlank)
    if (words.size > MAX_TITLE_WORDS) {
        val capped = words.take(MAX_TITLE_WORDS).toMutableList()
        while (capped.size > 2 && capped.last().lowercase().trimEnd('.', ',', ':', ';') in TRAILING_CONNECTORS) {
            capped.removeAt(capped.lastIndex)
        }
        cleaned = capped.joinToString(" ").trimEnd('.', ':', ';', ',', '—', '-').trim()
    }

    cleaned = cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    if (cleaned.length > MAX_TITLE_CHARS) {
        cleaned = cleaned.take(MAX_TITLE_CHARS + 1)
            .substringBeforeLast(' ', cleaned.take(MAX_TITLE_CHARS))
            .trimEnd('.', ':', ';', ',', ' ')
    }
    return cleaned.takeIf { it.isNotBlank() && it.any(Char::isLetterOrDigit) }
}

internal fun sanitizeSummary(raw: String): String? {
    var cleaned = raw
        .replace(BULLET_PREFIX, "")
        .replace(MARKDOWN_DECORATION, "")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    cleaned = stripWrapping(cleaned)
    if (cleaned.isBlank() || cleaned.lowercase() in PLACEHOLDER_OUTPUTS) return null
    if (!cleaned.any(Char::isLetterOrDigit)) return null
    // If generation stopped mid-sentence near maxTokens, trim cleanly to the last full sentence.
    if (cleaned.last() !in ".!?…" && cleaned.length > 80) {
        val lastEnd = cleaned.lastIndexOfAny(charArrayOf('.', '!', '?', '…'))
        if (lastEnd >= (cleaned.length * 45) / 100) {
            cleaned = cleaned.substring(0, lastEnd + 1).trim()
        }
    }
    cleaned = cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    return cleaned.takeIf { it.isNotBlank() && it.any(Char::isLetterOrDigit) }
}

private fun stripWrapping(text: String): String {
    var current = text.trim()
    while (current.length >= 2) {
        val first = current.first()
        val last = current.last()
        val wrapped = (first == '"' && last == '"') ||
            (first == '\'' && last == '\'') ||
            (first == '«' && last == '»') ||
            (first == '<' && last == '>')
        if (!wrapped) break
        current = current.substring(1, current.length - 1).trim()
    }
    return current
}

private fun containsCjk(text: String): Boolean = text.any { ch ->
    val code = ch.code
    (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF) || (code in 0x3040..0x30FF)
}

private const val MAX_INPUT_CHARS = 3_000
private const val MAX_TITLE_WORDS = 5
private const val MAX_TITLE_CHARS = 56
private const val MIN_GROUNDING_PERCENT = 30
private val NUMBER_TOKEN = Regex("""\d+(?:[.,:]\d+)*""")
private val NEGATION = Regex("""(?iu)(?<![\p{L}\p{N}])(?:не|нет|ни|без|not|no|never|without|n't)(?![\p{L}\p{N}])""")
private val CONTRACTION_NEGATION = Regex("""(?iu)\p{L}+n['’]t(?![\p{L}\p{N}])""")
private val WHITESPACE_REGEX = Regex("""\s+""")
private val CODE_FENCE_START = Regex("""^```[a-zA-Z0-9_-]*\s*""")
private val CODE_FENCE_END = Regex("""\s*```$""")
private val MARKDOWN_DECORATION = Regex("""[*_`#]+""")
private val BULLET_PREFIX = Regex("""(?m)^\s*[-•*]\s+""")
private val TITLE_PREFIX = Regex(
    """^(?:\d+[.)]\s*|[-•*]\s*)?(?:\*\*|__)?(?:заголовок|название|тема|title)(?:\*\*|__)?\s*[:：\-–—]\s*""",
    RegexOption.IGNORE_CASE
)
private val SUMMARY_PREFIX = Regex(
    """^(?:\d+[.)]\s*|[-•*]\s*)?(?:\*\*|__)?(?:саммари|резюме|выжимка|кратко|краткое содержание|итог|summary)(?:\*\*|__)?\s*[:：\-–—]\s*""",
    RegexOption.IGNORE_CASE
)
private val PLACEHOLDER_OUTPUTS = setOf(
    "...", "заголовок", "саммари", "<заголовок>", "<саммари>", "title", "summary", "<title>", "<summary>"
)
private val TRAILING_CONNECTORS = setOf(
    "и", "в", "во", "на", "с", "со", "по", "к", "о", "об", "у", "из", "от", "до", "без", "для", "про", "при", "а", "но", "или", "что", "как",
    "and", "or", "to", "of", "in", "on", "for", "the", "a", "an", "with", "about", "how", "is", "are"
)
private val GROUNDING_STOP_WORDS = setOf(
    "this", "that", "with", "from", "have", "been", "will", "would", "into", "about", "they", "their", "also", "there",
    "these", "those", "which", "where", "when", "what", "were", "just", "very", "more", "some", "only",
    "этот", "этого", "этой", "было", "были", "есть", "будет", "только", "очень", "также", "если", "чтобы", "когда",
    "здесь", "потом", "после", "перед", "нужно", "надо", "можно", "тебя", "меня", "него", "себя"
)
