package com.example.voicenotes.ai

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.example.voicenotes.R
import java.util.Locale

enum class OfflineLanguage { RU, EN }

enum class OfflineTier { FAST, RECOMMENDED }

enum class AsrArchitecture { ZIPFORMER_TRANSDUCER, NEMO_TRANSDUCER }

enum class LocalArtifactKind { ASR, LLM }

@Immutable
data class LocalModelFile(
    val name: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrl: String? = null
)

@Immutable
data class LocalModelArchive(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val rootDirectory: String
)

@Immutable
data class AsrRuntimeConfig(
    val architecture: AsrArchitecture,
    val featureDim: Int,
    val sampleRate: Int = 16_000,
    val modelType: String = "",
    val encoderFile: String? = null,
    val decoderFile: String? = null,
    val joinerFile: String? = null,
    val tokensFile: String = "tokens.txt"
)

sealed interface ArtifactDownloadSource {
    @Immutable
    data class TarBz2Archive(val archive: LocalModelArchive) : ArtifactDownloadSource

    @Immutable
    data class DirectFiles(val files: List<LocalModelFile>) : ArtifactDownloadSource
}

@Immutable
data class LocalModelArtifact(
    val id: String,
    val kind: LocalArtifactKind,
    val version: String,
    val revision: String,
    @StringRes val nameRes: Int,
    val source: ArtifactDownloadSource,
    val files: List<LocalModelFile>,
    val sourcePageUrl: String,
    val license: String,
    val storageSubdir: String,
    val asrConfig: AsrRuntimeConfig? = null,
    val legacyRevisions: Set<String> = emptySet()
) {
    val downloadSizeBytes: Long = when (source) {
        is ArtifactDownloadSource.TarBz2Archive -> source.archive.sizeBytes
        is ArtifactDownloadSource.DirectFiles -> source.files.sumOf(LocalModelFile::sizeBytes)
    }
    val installedSizeBytes: Long = files.sumOf(LocalModelFile::sizeBytes)
}

@Immutable
data class OfflineProfile(
    val id: String,
    val language: OfflineLanguage,
    val tier: OfflineTier,
    val asrArtifactId: String,
    val llmArtifactId: String,
    @StringRes val nameRes: Int,
    @StringRes val descriptionRes: Int,
    val minAndroidApi: Int = 24,
    val minRamMb: Int
) {
    val asrArtifact: LocalModelArtifact get() = LocalModelCatalog.requireArtifact(asrArtifactId)
    val llmArtifact: LocalModelArtifact get() = LocalModelCatalog.requireArtifact(llmArtifactId)
    val totalDownloadSizeBytes: Long get() = asrArtifact.downloadSizeBytes + llmArtifact.downloadSizeBytes
    val totalInstalledSizeBytes: Long get() = asrArtifact.installedSizeBytes + llmArtifact.installedSizeBytes
}

object LocalModelCatalog {
    private const val HF_BASE = "https://huggingface.co/"

    // Artifact IDs
    const val ASR_RU_ZIPFORMER_SMALL_ID = "zipformer-ru-lite-int8"
    const val ASR_RU_GIGAAM_V3_RNNT_ID = "asr-ru-gigaam-v3-rnnt"
    const val ASR_EN_ZIPFORMER_GIGASPEECH_ID = "asr-en-zipformer-gigaspeech"
    const val ASR_EN_PARAKEET_TDT_110M_ID = "asr-en-parakeet-tdt-110m"

    const val LLM_QWEN25_0_5B_ID = "llm-qwen2.5-0.5b-q4"
    const val LLM_QWEN25_1_5B_ID = "llm-qwen2.5-1.5b-q4"

    // Profile IDs
    const val PROFILE_RU_FAST = "ru_fast"
    const val PROFILE_RU_RECOMMENDED = "ru_recommended"
    const val PROFILE_EN_FAST = "en_fast"
    const val PROFILE_EN_RECOMMENDED = "en_recommended"

    // Legacy IDs for backwards compatibility
    private const val LEGACY_RU_LITE_ID = "zipformer-ru-lite-int8"
    private const val LEGACY_RU_STANDARD_ID = "zipformer-ru-standard-int8"

    private fun hfResolve(repo: String, commitSha: String, path: String): String =
        "$HF_BASE$repo/resolve/$commitSha/$path"

    val asrArtifacts: List<LocalModelArtifact> = listOf(
        run {
            val repo = "alphacep/vosk-model-small-ru"
            val commit = "4d68c4017bcfa44e2a79581f7933339e916a35da"
            val files = listOf(
                LocalModelFile(
                    "encoder.int8.onnx", 25_090_964L, "75653125bf3621d86a2b140ffd84a1c3b7610fc8cd49f2b6d70cf5786be0d085",
                    hfResolve(repo, commit, "am/encoder.int8.onnx")
                ),
                LocalModelFile(
                    "decoder.onnx", 2_093_080L, "8537bd782f59c94b509ea501976942563e61d437373917a7736252b869e3bb2d",
                    hfResolve(repo, commit, "am/decoder.onnx")
                ),
                LocalModelFile(
                    "joiner.int8.onnx", 259_572L, "a93e0afc2c82e94d366157b4a8b5f4cba6973ddea8f36ac94010b430be7823f1",
                    hfResolve(repo, commit, "am/joiner.int8.onnx")
                ),
                LocalModelFile(
                    "tokens.txt", 6_388L, "93bbbc0bae6b78c0bbb743d4aa9fded3bb5ff3aac5f0200e3a769a5a05e0fdf6",
                    hfResolve(repo, commit, "lang/tokens.txt")
                )
            )
            LocalModelArtifact(
                id = ASR_RU_ZIPFORMER_SMALL_ID,
                kind = LocalArtifactKind.ASR,
                version = "2024-09-18",
                revision = commit,
                nameRes = R.string.local_asr_ru_zipformer_name,
                source = ArtifactDownloadSource.DirectFiles(files),
                files = files,
                sourcePageUrl = "$HF_BASE$repo",
                license = "Apache-2.0",
                storageSubdir = "sherpa-onnx",
                asrConfig = AsrRuntimeConfig(
                    architecture = AsrArchitecture.ZIPFORMER_TRANSDUCER,
                    featureDim = 80,
                    encoderFile = "encoder.int8.onnx",
                    decoderFile = "decoder.onnx",
                    joinerFile = "joiner.int8.onnx"
                ),
                legacyRevisions = setOf("f766cea7df7e7204a5eac9edfba2d05e7546523a88e803f4a110b1865358d51a")
            )
        },

        // 2. ru_recommended: GigaAM-v3 E2E RNN-T INT8
        run {
            val repo = "csukuangfj/sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16"
            val commit = "a6039be7cee829a9044a69ac0ebaf1c191217c97"
            val files = listOf(
                LocalModelFile(
                    name = "encoder.int8.onnx",
                    sizeBytes = 224_570_820L,
                    sha256 = "369f35a71bf288d3b8e0391fabd8dba5f2314088d440bca474056b7b4b6e66bf",
                    downloadUrl = hfResolve(repo, commit, "encoder.int8.onnx")
                ),
                LocalModelFile(
                    name = "decoder.onnx",
                    sizeBytes = 4_600_132L,
                    sha256 = "38fc7475443ea2a26f63211ca350f73ac50fff824ab7a3876ee2bd610c53bbc4",
                    downloadUrl = hfResolve(repo, commit, "decoder.onnx")
                ),
                LocalModelFile(
                    name = "joiner.onnx",
                    sizeBytes = 2_712_896L,
                    sha256 = "602ff7017a93311aad34df1437c8d7f49911353c13d6eae7a6ee7b041339465c",
                    downloadUrl = hfResolve(repo, commit, "joiner.onnx")
                ),
                LocalModelFile(
                    name = "tokens.txt",
                    sizeBytes = 13_354L,
                    sha256 = "39abae20e692998290c574e606f11a9edef2902a1995463fcff63d1490cf22b7",
                    downloadUrl = hfResolve(repo, commit, "tokens.txt")
                )
            )
            LocalModelArtifact(
                id = ASR_RU_GIGAAM_V3_RNNT_ID,
                kind = LocalArtifactKind.ASR,
                version = "2025-12-16",
                revision = commit,
                nameRes = R.string.local_asr_ru_gigaam_v3_name,
                source = ArtifactDownloadSource.DirectFiles(files),
                files = files,
                sourcePageUrl = "$HF_BASE$repo",
                license = "MIT",
                storageSubdir = "sherpa-onnx",
                asrConfig = AsrRuntimeConfig(
                    architecture = AsrArchitecture.NEMO_TRANSDUCER,
                    featureDim = 64,
                    modelType = "nemo_transducer",
                    encoderFile = "encoder.int8.onnx",
                    decoderFile = "decoder.onnx",
                    joinerFile = "joiner.onnx",
                    tokensFile = "tokens.txt"
                )
            )
        },

        // 3. en_fast: Zipformer GigaSpeech INT8
        run {
            val repo = "k2-fsa/sherpa-onnx-zipformer-gigaspeech-2023-12-12"
            val commit = "28b79abb65a1abcd81e24d13709777355f52381e"
            val files = listOf(
                LocalModelFile(
                    name = "encoder-epoch-30-avg-1.int8.onnx",
                    sizeBytes = 72_850_738L,
                    sha256 = "62be226a7b28a38e82cc522184ee01c46751df06bdd070dc9e1572a836ebbe78",
                    downloadUrl = hfResolve(repo, commit, "encoder-epoch-30-avg-1.int8.onnx")
                ),
                LocalModelFile(
                    name = "decoder-epoch-30-avg-1.int8.onnx",
                    sizeBytes = 540_688L,
                    sha256 = "2b0580feb757696fa929922670b7126aaee609630349a1809fd5a2aee926d56e",
                    downloadUrl = hfResolve(repo, commit, "decoder-epoch-30-avg-1.int8.onnx")
                ),
                LocalModelFile(
                    name = "joiner-epoch-30-avg-1.int8.onnx",
                    sizeBytes = 259_417L,
                    sha256 = "80160e45cca71dd52f6b0a6d3d12be18126f5308b2d4ba03f001300fea377c64",
                    downloadUrl = hfResolve(repo, commit, "joiner-epoch-30-avg-1.int8.onnx")
                ),
                LocalModelFile(
                    name = "tokens.txt",
                    sizeBytes = 5_020L,
                    sha256 = "0ef7d736bf4de3ef947292e4b119ef13f6808cd5f3aec225a843a7135ac1c2ce",
                    downloadUrl = hfResolve(repo, commit, "tokens.txt")
                )
            )
            LocalModelArtifact(
                id = ASR_EN_ZIPFORMER_GIGASPEECH_ID,
                kind = LocalArtifactKind.ASR,
                version = "2023-12-12",
                revision = commit,
                nameRes = R.string.local_asr_en_zipformer_name,
                source = ArtifactDownloadSource.DirectFiles(files),
                files = files,
                sourcePageUrl = "$HF_BASE$repo",
                license = "Apache-2.0",
                storageSubdir = "sherpa-onnx",
                asrConfig = AsrRuntimeConfig(
                    architecture = AsrArchitecture.ZIPFORMER_TRANSDUCER,
                    featureDim = 80,
                    encoderFile = "encoder-epoch-30-avg-1.int8.onnx",
                    decoderFile = "decoder-epoch-30-avg-1.int8.onnx",
                    joinerFile = "joiner-epoch-30-avg-1.int8.onnx",
                    tokensFile = "tokens.txt"
                )
            )
        },

        // 4. en_recommended: NVIDIA Parakeet TDT-CTC 110M INT8 (transducer head)
        run {
            val repo = "krut42/voice-parakeet-tdt-110m-en-int8"
            val commit = "d5b332d3956a2cae93c092425e7c7d3418be5361"
            val files = listOf(
                LocalModelFile(
                    name = "encoder.int8.onnx",
                    sizeBytes = 131_113_202L,
                    sha256 = "0f35509ddeb9b39002fb077d979a9fe74f06eb0bc4dd5c34f512f82e5111d657",
                    downloadUrl = hfResolve(repo, commit, "encoder.int8.onnx")
                ),
                LocalModelFile(
                    name = "decoder.int8.onnx",
                    sizeBytes = 3_955_863L,
                    sha256 = "f7c331c5504c2e593c76ed22b728e3f554af6c4a383dde862e719ced08b1da19",
                    downloadUrl = hfResolve(repo, commit, "decoder.int8.onnx")
                ),
                LocalModelFile(
                    name = "joiner.int8.onnx",
                    sizeBytes = 1_411_403L,
                    sha256 = "bf7dff69e9f2cdbe9943d70da358f38b361c115ba0105bae7e908e0d6ec782f6",
                    downloadUrl = hfResolve(repo, commit, "joiner.int8.onnx")
                ),
                LocalModelFile(
                    name = "tokens.txt",
                    sizeBytes = 9_953L,
                    sha256 = "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10",
                    downloadUrl = hfResolve(repo, commit, "tokens.txt")
                )
            )
            LocalModelArtifact(
                id = ASR_EN_PARAKEET_TDT_110M_ID,
                kind = LocalArtifactKind.ASR,
                version = "110m-en-int8",
                revision = commit,
                nameRes = R.string.local_asr_en_parakeet_name,
                source = ArtifactDownloadSource.DirectFiles(files),
                files = files,
                sourcePageUrl = "$HF_BASE$repo",
                license = "CC-BY-4.0",
                storageSubdir = "sherpa-onnx",
                asrConfig = AsrRuntimeConfig(
                    architecture = AsrArchitecture.NEMO_TRANSDUCER,
                    featureDim = 80,
                    modelType = "nemo_transducer",
                    encoderFile = "encoder.int8.onnx",
                    decoderFile = "decoder.int8.onnx",
                    joinerFile = "joiner.int8.onnx",
                    tokensFile = "tokens.txt"
                )
            )
        }
    )

    val llmArtifacts: List<LocalModelArtifact> = listOf(
        ggufArtifact(
            id = LLM_QWEN25_0_5B_ID,
            repo = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            commit = "9217f5db79a29953eb74d5343926648285ec7e67",
            name = "qwen2.5-0.5b-instruct-q4_0.gguf",
            nameRes = R.string.local_llm_qwen25_0_5b_name,
            size = 428_730_208L,
            sha256 = "7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed"
        ),
        ggufArtifact(
            id = LLM_QWEN25_1_5B_ID,
            repo = "bartowski/Qwen2.5-1.5B-Instruct-GGUF",
            commit = "9eadc66189c7641e1ddd226b8267a9119b2ce2d4",
            name = "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            nameRes = R.string.local_llm_qwen25_1_5b_name,
            size = 986_048_768L,
            sha256 = "1adf0b11065d8ad2e8123ea110d1ec956dab4ab038eab665614adba04b6c3370"
        )
    )

    val artifacts: List<LocalModelArtifact> = asrArtifacts + llmArtifacts
    val models: List<LocalModelArtifact> get() = asrArtifacts
    private val artifactsById = artifacts.associateBy(LocalModelArtifact::id)

    private fun ggufArtifact(
        id: String,
        repo: String,
        commit: String,
        name: String,
        @StringRes nameRes: Int,
        size: Long,
        sha256: String
    ): LocalModelArtifact {
        val files = listOf(LocalModelFile(name, size, sha256, hfResolve(repo, commit, name)))
        return LocalModelArtifact(
            id, LocalArtifactKind.LLM, commit, commit, nameRes,
            ArtifactDownloadSource.DirectFiles(files), files, "$HF_BASE$repo", "Apache-2.0", "llama"
        )
    }

    val profiles: List<OfflineProfile> = listOf(
        OfflineProfile(
            id = PROFILE_RU_FAST,
            language = OfflineLanguage.RU,
            tier = OfflineTier.FAST,
            asrArtifactId = ASR_RU_ZIPFORMER_SMALL_ID,
            llmArtifactId = LLM_QWEN25_0_5B_ID,
            nameRes = R.string.offline_tier_fast,
            descriptionRes = R.string.offline_profile_fast_desc,
            minRamMb = 4096
        ),
        OfflineProfile(
            id = PROFILE_RU_RECOMMENDED,
            language = OfflineLanguage.RU,
            tier = OfflineTier.RECOMMENDED,
            asrArtifactId = ASR_RU_GIGAAM_V3_RNNT_ID,
            llmArtifactId = LLM_QWEN25_1_5B_ID,
            nameRes = R.string.offline_tier_recommended,
            descriptionRes = R.string.offline_profile_recommended_desc,
            minRamMb = 6144
        ),
        OfflineProfile(
            id = PROFILE_EN_FAST,
            language = OfflineLanguage.EN,
            tier = OfflineTier.FAST,
            asrArtifactId = ASR_EN_ZIPFORMER_GIGASPEECH_ID,
            llmArtifactId = LLM_QWEN25_0_5B_ID,
            nameRes = R.string.offline_tier_fast,
            descriptionRes = R.string.offline_profile_fast_desc,
            minRamMb = 4096
        ),
        OfflineProfile(
            id = PROFILE_EN_RECOMMENDED,
            language = OfflineLanguage.EN,
            tier = OfflineTier.RECOMMENDED,
            asrArtifactId = ASR_EN_PARAKEET_TDT_110M_ID,
            llmArtifactId = LLM_QWEN25_1_5B_ID,
            nameRes = R.string.offline_tier_recommended,
            descriptionRes = R.string.offline_profile_recommended_desc,
            minRamMb = 6144
        )
    )

    private val profilesById: Map<String, OfflineProfile> = profiles.associateBy(OfflineProfile::id)

    fun findArtifact(id: String?): LocalModelArtifact? = id?.let(artifactsById::get)

    fun requireArtifact(id: String): LocalModelArtifact =
        artifactsById[id] ?: throw IllegalArgumentException("Unknown local artifact: $id")

    fun resolveProfileId(rawId: String?): String? = when (rawId) {
        null -> null
        LEGACY_RU_LITE_ID -> PROFILE_RU_FAST
        LEGACY_RU_STANDARD_ID -> PROFILE_RU_RECOMMENDED
        in profilesById -> rawId
        else -> null
    }

    fun findProfile(idOrLegacy: String?): OfflineProfile? =
        resolveProfileId(idOrLegacy)?.let(profilesById::get)

    fun defaultLanguageForLocale(languageCode: String?): OfflineLanguage =
        when (languageCode?.substringBefore('-')?.lowercase(Locale.ROOT)) {
            "ru" -> OfflineLanguage.RU
            else -> OfflineLanguage.EN
        }

    /** Sizes use binary units; [megabytes]/[gigabytes] add the localized unit to the number. */
    fun formatByteSize(
        bytes: Long,
        locale: Locale = Locale.US,
        megabytes: (String) -> String = { "$it MB" },
        gigabytes: (String) -> String = { "$it GB" }
    ): String {
        val safe = bytes.coerceAtLeast(0L)
        val gib = 1024.0 * 1024.0 * 1024.0
        val mib = 1024.0 * 1024.0
        return if (safe >= 1024L * 1024L * 1024L) {
            gigabytes(String.format(locale, "%.2f", safe / gib))
        } else {
            val mb = ((safe + (mib / 2.0)) / mib).toLong().coerceAtLeast(1L)
            megabytes(mb.toString())
        }
    }

}
