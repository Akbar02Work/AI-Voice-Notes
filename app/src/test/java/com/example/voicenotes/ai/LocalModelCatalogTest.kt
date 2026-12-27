package com.example.voicenotes.ai

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelCatalogTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `deleting profile uses reference counting for the shared LLM`() {
        val ruFast = LocalModelCatalog.findProfile("ru_fast")!!
        val enFast = LocalModelCatalog.findProfile("en_fast")!!

        val bothInstalled = setOf(ruFast.asrArtifactId, enFast.asrArtifactId, ruFast.llmArtifactId)
        val deleteFirst = LocalModelManager.artifactsToDeleteForProfile(ruFast, bothInstalled)
        assertEquals(listOf(ruFast.asrArtifactId), deleteFirst.map(LocalModelArtifact::id))

        val onlyEnFastInstalled = setOf(enFast.asrArtifactId, enFast.llmArtifactId)
        val deleteLast = LocalModelManager.artifactsToDeleteForProfile(enFast, onlyEnFastInstalled)
        assertEquals(listOf(enFast.asrArtifactId, enFast.llmArtifactId), deleteLast.map(LocalModelArtifact::id))
    }

    @Test
    fun `profile state tracks installed artifacts and rejects stale revision markers`() {
        val enFast = LocalModelCatalog.findProfile("en_fast")!!
        val llmOnly = LocalModelManager.aggregateProfileState(
            profile = enFast,
            asrState = ArtifactRuntimeState(enFast.asrArtifact, LocalModelInstallStatus.NOT_INSTALLED, 0L),
            llmState = ArtifactRuntimeState(enFast.llmArtifact, LocalModelInstallStatus.INSTALLED, enFast.llmArtifact.downloadSizeBytes),
            isCompatible = true
        )
        assertFalse(llmOnly.isInstalled)
        assertEquals(LocalModelInstallStatus.NOT_INSTALLED, llmOnly.status)
        assertTrue(llmOnly.isSharedLlmAlreadyInstalled)
        assertEquals(enFast.asrArtifact.downloadSizeBytes, llmOnly.remainingDownloadBytes)

        val bothDone = LocalModelManager.aggregateProfileState(
            profile = enFast,
            asrState = ArtifactRuntimeState(enFast.asrArtifact, LocalModelInstallStatus.INSTALLED, enFast.asrArtifact.downloadSizeBytes),
            llmState = ArtifactRuntimeState(enFast.llmArtifact, LocalModelInstallStatus.INSTALLED, enFast.llmArtifact.downloadSizeBytes),
            isCompatible = true
        )
        assertTrue(bothDone.isInstalled)
        assertEquals(100, bothDone.progressPercent)
        assertEquals(0L, bothDone.remainingDownloadBytes)

        // Stale installed.marker revision must not be treated as installed
        // Zero-size expectations make the file checks pass, so only the revision decides.
        val artifact = LocalModelCatalog.artifacts.first().let { a -> a.copy(files = a.files.map { it.copy(sizeBytes = 0L) }) }
        val dir = temp.newFolder()
        artifact.files.forEach { f -> File(dir, f.name).writeBytes(ByteArray(0)) }
        File(dir, "installed.marker").writeText(artifact.revision)
        assertTrue("Current revision must be installed", LocalModelManager.isInstalled(artifact, dir))
        File(dir, "installed.marker").writeText("stale-revision")
        assertFalse("Stale revision must not be considered installed", LocalModelManager.isInstalled(artifact, dir))
    }

    @Test
    fun `fast profile can be used after speech download and offers summary separately`() {
        val fast = LocalModelCatalog.findProfile("en_fast")!!
        val asr = fast.asrArtifact
        val llm = fast.llmArtifact
        assertEquals(listOf(asr), LocalModelManager.artifactsToDownloadForProfile(fast, emptySet()))
        assertEquals(listOf(llm), LocalModelManager.artifactsToDownloadForProfile(fast, setOf(asr.id)))
        val speechOnly = LocalModelManager.aggregateProfileState(
            fast, ArtifactRuntimeState(asr, LocalModelInstallStatus.INSTALLED, asr.downloadSizeBytes),
            ArtifactRuntimeState(llm, LocalModelInstallStatus.NOT_INSTALLED), true
        )
        assertTrue(speechOnly.isInstalled)
        assertFalse(speechOnly.hasSummaryModel)
        assertEquals(LocalModelInstallStatus.INSTALLED, speechOnly.status)
        assertEquals(llm.downloadSizeBytes, speechOnly.remainingDownloadBytes)
        val addingSummary = LocalModelManager.aggregateProfileState(
            fast, ArtifactRuntimeState(asr, LocalModelInstallStatus.INSTALLED, asr.downloadSizeBytes),
            ArtifactRuntimeState(llm, LocalModelInstallStatus.DOWNLOADING, llm.downloadSizeBytes / 2), true
        )
        assertTrue(addingSummary.isInstalled)
        assertEquals(LocalModelInstallStatus.DOWNLOADING, addingSummary.status)
        assertEquals(llm.downloadSizeBytes, addingSummary.downloadTotalBytes)
        assertEquals(llm.downloadSizeBytes / 2, addingSummary.downloadedBytes)
        val recommended = LocalModelCatalog.profiles.first { it.tier == OfflineTier.RECOMMENDED }
        assertEquals(listOf(recommended.asrArtifact, recommended.llmArtifact), LocalModelManager.artifactsToDownloadForProfile(recommended, emptySet()))
        val recommendedSpeechOnly = LocalModelManager.aggregateProfileState(
            recommended, ArtifactRuntimeState(recommended.asrArtifact, LocalModelInstallStatus.INSTALLED),
            ArtifactRuntimeState(recommended.llmArtifact, LocalModelInstallStatus.NOT_INSTALLED), true
        )
        assertFalse(recommendedSpeechOnly.isInstalled)
    }

    @Test
    fun `local summaries never use raw JSON when the model omits the summary`() {
        val transcript = "Project meeting starts on Friday."
        for (output in listOf(
            """{"title":"Project meeting"}""",
            """{"title":"Project meeting","summary":null}""",
            """{"title":"Project meeting","summary":"  "}""",
            """{"title":"Project meeting","summary":["Friday"]}"""
        )) {
            assertNull(output, parseLocalLlmSummary(output, transcript))
        }

        val valid = parseLocalLlmSummary("""{"summary":"Project meeting."}""", transcript)
        assertEquals(AiSummary("Project meeting", "Project meeting."), valid)
    }

    @Test
    fun `short local summaries still need support from the transcript`() {
        val transcript = "Завтра нужно проверить документы перед встречей."
        assertNull(parseLocalLlmSummary("Саммари: Купить молоко.", transcript))
        assertNull(parseLocalLlmSummary("Summary: Buy tea.", "Call the dentist tomorrow."))
        assertEquals("Проверить документы.", parseLocalLlmSummary("Саммари: Проверить документы.", transcript)?.summary)
        assertEquals("Buy tea.", parseLocalLlmSummary("Summary: Buy tea.", "Buy tea after work.")?.summary)
    }

    @Test
    fun `local llm prompt matches language, caps titles, and rejects hallucinations`() {
        assertEquals(SummaryLanguage.RU, detectSummaryLanguage("Нужно завтра в 9 позвонить Алексею по релизу"))
        assertEquals(SummaryLanguage.EN, detectSummaryLanguage("We need to review the quarterly architecture plan"))
        assertFalse(hasEnoughContentForLlm("(static)"))
        assertFalse(hasEnoughContentForLlm("Привет"))
        assertTrue(hasEnoughContentForLlm("Нужно купить билеты завтра"))

        val ruPrompt = buildLocalSummaryUserPrompt("Позвонить Алексею завтра", SummaryLanguage.RU)
        assertTrue("Заголовок:" in ruPrompt && "Саммари:" in ruPrompt)
        val enPrompt = buildLocalSummaryUserPrompt("Call Alex tomorrow", SummaryLanguage.EN)
        assertTrue("Title:" in enPrompt && "Summary:" in enPrompt)

        val parsedRu = parseLocalLlmSummary(
            "**Заголовок:** «Встреча с Алексеем.»\n**Саммари:** Завтра в 9:00 встреча по проекту. Нужно принести синюю папку и позвонить Алексею.",
            "Завтра в 9:00 встреча по проекту. Нужно принести синюю папку и позвонить Алексею до обеда."
        )
        assertEquals("Встреча с Алексеем", parsedRu?.title)
        assertEquals(
            "Завтра в 9:00 встреча по проекту. Нужно принести синюю папку и позвонить Алексею.",
            parsedRu?.summary
        )

        val parsedEn = parseLocalLlmSummary(
            "Title: \"Project meeting reminder\"\nSummary: Project meeting is on Tuesday at 9. Bring the blue folder and call Alex.",
            "The project meeting is on Tuesday at 9. Please bring the blue folder and call Alex."
        )
        assertEquals("Project meeting reminder", parsedEn?.title)
        assertEquals(
            "Project meeting is on Tuesday at 9. Bring the blue folder and call Alex.",
            parsedEn?.summary
        )

        assertEquals(
            "Тест записи проверка наличия теста",
            sanitizeTitle("Тест записи проверка наличия теста и насколько он корректно")
        )

        // Reject hallucinated off-topic essay, prompt-leakage, and leaked CJK characters
        assertNull(
            parseLocalLlmSummary(
                "Title: Summer's Destructive Impact\nSummary: Summer is a season of growth. However, summer can lead to heatwaves, droughts, and wildfires.",
                "Recording test, I'm a test record and how summer can summer destruct"
            )
        )
        assertNull(
            parseLocalLlmSummary(
                "Title: Summary Test\nSummary: The voice note discusses creating a summary, emphasizing removing filler words and repetition while retaining main points and decisions.",
                "Summary test test recording and summary how summary can summar this text."
            )
        )
        assertNull(
            parseLocalLlmSummary(
                "Заголовок: Тест\nСаммари: Проверка 语音 заметки.",
                "Проверка голосовой заметки"
            )
        )
    }

    @Test
    fun `local model falls back on long text and negation and rejects invented numeric facts`() {
        val middle = "Нужно проверить 12345 задач перед релизом."
        val longText = ("Обычная вводная фраза о планировании работы. ".repeat(45) + middle +
            " Обычная заключительная фраза о планировании работы.".repeat(45))
        assertFalse(canUseLocalLlm(prepareLocalLlmInput(longText)))
        assertTrue(LocalTextProcessor().summarize(longText).summary.contains(middle))
        assertFalse(canUseLocalLlm("Не отправлять документы до проверки."))
        assertFalse(canUseLocalLlm("Don't send the documents before review."))
        assertNull(parseLocalLlmSummary(
            "Title: Project meeting\nSummary: Project meeting starts at 12 and needs review.",
            "Project meeting starts at 9 and needs review."
        ))
        val result = parseLocalLlmSummary(
            "Title: Project meeting 12\nSummary: Project meeting starts at 9 and needs review.",
            "Project meeting starts at 9 and needs review."
        )
        assertTrue(result != null && !result.title.contains("12"))
    }

    @Test
    fun `parseAiResponse strips fences extracts embedded JSON and falls back on invalid output`() {
        val cases = listOf(
            """{"title":"Plan","summary":"Do work"}""" to ("Plan" to "Do work"),
            "```JSON\n{\"title\":\"Upper\",\"summary\":\"Fence\"}\n```" to ("Upper" to "Fence"),
            "Sure! Here is JSON:\n{\"title\":\"Pre\",\"summary\":\"Body\"}\nThanks" to ("Pre" to "Body"),
            """{"title":null,"summary":null}""" to ("Voice note" to """{"title":null,"summary":null}"""),
            """{"title":"   ","summary":""}""" to ("Voice note" to """{"title":"   ","summary":""}""")
        )
        for ((input, expected) in cases) {
            val parsed = parseAiResponse(input)
            assertEquals("input=$input", expected.first, parsed.title)
            assertEquals("input=$input", expected.second, parsed.summary)
        }
        val plain = "a".repeat(260)
        val fallback = parseAiResponse(plain)
        assertEquals("Voice note", fallback.title)
        assertEquals(plain.take(200), fallback.summary)
    }

    @Test
    fun `byte sizes use the locale's decimal separator and localized units`() {
        val ru = java.util.Locale.forLanguageTag("ru")
        assertEquals("479 MB", LocalModelCatalog.formatByteSize(479L * 1024 * 1024))
        assertEquals("1.05 GB", LocalModelCatalog.formatByteSize(1_127_428_915L))
        assertEquals(
            "1,05 ГБ",
            LocalModelCatalog.formatByteSize(1_127_428_915L, ru, megabytes = { "$it МБ" }, gigabytes = { "$it ГБ" })
        )
        assertEquals("1 MB", LocalModelCatalog.formatByteSize(0L))
    }
}
