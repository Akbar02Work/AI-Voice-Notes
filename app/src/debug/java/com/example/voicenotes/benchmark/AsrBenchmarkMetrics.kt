package com.example.voicenotes.benchmark

import java.util.Locale

private val wordPattern = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*")

internal fun transcriptWords(text: String): List<String> = wordPattern.findAll(text.lowercase(Locale.ROOT))
    .map { it.value.replace('’', '\'') }
    .toList()

internal fun wordErrorRate(reference: List<String>, transcript: List<String>): Double? {
    if (reference.isEmpty()) return null
    var previous = IntArray(transcript.size + 1) { it }
    var current = IntArray(transcript.size + 1)
    reference.forEachIndexed { index, expected ->
        current[0] = index + 1
        transcript.forEachIndexed { column, actual ->
            val substitution = previous[column] + if (expected == actual) 0 else 1
            current[column + 1] = minOf(previous[column + 1] + 1, current[column] + 1, substitution)
        }
        val swap = previous
        previous = current
        current = swap
    }
    return previous.last().toDouble() / reference.size
}
