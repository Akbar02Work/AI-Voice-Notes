package com.example.voicenotes.ai

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelArchiveExtractorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `only manifest files with expected size and sha256 digest are installed`() = runTest {
        val extractor = LocalModelArchiveExtractor()
        val encoder = ByteArray(16) { (it * 7 + 3).toByte() }
        val expected = ByteArray(512) { (it * 13 + 5).toByte() }
        val corrupted = expected.copyOf().apply { this[100] = (this[100].toInt() xor 1).toByte() }

        for ((variant, content) in mapOf(
            "valid" to expected,
            "missing" to null,
            "wrong size" to (expected + 0.toByte()),
            "wrong digest" to corrupted
        )) {
            val directory = temporaryFolder.newFolder()
            val archive = File(directory, "model.tar.bz2")
            val name = "tokens.txt"
            val encoderName = "encoder.int8.onnx"
            val unrelated = "unused-fp32.onnx"
            val entries = mutableMapOf(
                "model/$encoderName" to encoder,
                "model/$unrelated" to byteArrayOf(1),
                "other/$name" to expected
            )
            if (content != null) entries["model/$name"] = content
            writeArchive(archive, entries)

            val failure = runCatching {
                extractor.extract(
                    archiveFile = archive,
                    outputDirectory = directory,
                    rootDirectory = "model",
                    expectedFiles = listOf(
                        LocalModelFile(encoderName, encoder.size.toLong(), sha256(encoder)),
                        LocalModelFile(name, expected.size.toLong(), sha256(expected))
                    )
                )
            }.exceptionOrNull()

            val installed = File(directory, name)
            if (variant == "valid") {
                assertNull(failure)
                assertArrayEquals(expected, installed.readBytes())
            } else {
                assertTrue("$variant returned $failure", failure is IOException)
                assertFalse(variant, installed.exists())
            }
            assertArrayEquals(encoder, File(directory, encoderName).readBytes())
            assertFalse(File(directory, unrelated).exists())
            assertFalse(File(directory, "$name.extracting").exists())
        }
    }

    @Test
    fun `path traversal archive entries are rejected without writing outside output directory`() = runTest {
        val extractor = LocalModelArchiveExtractor()
        val dir = temporaryFolder.newFolder()
        val archive = File(dir, "evil.tar.bz2")
        val data = byteArrayOf(1, 2, 3, 4)
        writeArchive(archive, mapOf("root/../escape.bin" to data))

        val err = runCatching {
            extractor.extract(
                archiveFile = archive,
                outputDirectory = dir,
                rootDirectory = "root",
                expectedFiles = listOf(LocalModelFile("../escape.bin", data.size.toLong(), sha256(data)))
            )
        }.exceptionOrNull()

        assertTrue("Path traversal must be rejected", err is IOException)
        assertFalse("Escaped file must not exist", File(dir.parentFile, "escape.bin").exists())
    }

    private fun writeArchive(archive: File, entries: Map<String, ByteArray>) {
        TarArchiveOutputStream(BZip2CompressorOutputStream(FileOutputStream(archive), BZip2CompressorOutputStream.MIN_BLOCKSIZE)).use { tar ->
            entries.forEach { (name, content) ->
                val entry = TarArchiveEntry(name).apply { size = content.size.toLong() }
                tar.putArchiveEntry(entry)
                tar.write(content)
                tar.closeArchiveEntry()
            }
            tar.finish()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))
}
