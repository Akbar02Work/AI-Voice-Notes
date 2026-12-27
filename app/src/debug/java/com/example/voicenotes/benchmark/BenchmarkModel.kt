package com.example.voicenotes.benchmark

import com.example.voicenotes.R
import com.example.voicenotes.ai.LocalModelArtifact
import com.example.voicenotes.ai.LocalModelCatalog

internal enum class BenchmarkModel(val nameRes: Int, private val artifactId: String) {
    PARAKEET(R.string.asr_benchmark_parakeet, LocalModelCatalog.ASR_EN_PARAKEET_TDT_110M_ID);

    val artifact: LocalModelArtifact get() = LocalModelCatalog.requireArtifact(artifactId)
}
