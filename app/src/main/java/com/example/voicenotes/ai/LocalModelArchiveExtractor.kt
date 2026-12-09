package com.example.voicenotes.ai

import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

class LocalModelArchiveExtractor {

    suspend fun extract(archiveFile: File, outputDirectory: File, rootDirectory: String, expectedFiles: List<LocalModelFile>) {
        val outputCanonical = outputDirectory.canonicalFile
        val expectedByPath = expectedFiles.associateBy {
            requireConfined(outputCanonical, File(outputDirectory, it.name))
            "$rootDirectory/${it.name}"
        }
        val extracted = HashSet<String>(expectedFiles.size)
        val buffer = ByteArray(IO_BUFFER_SIZE)
        val digest = MessageDigest.getInstance("SHA-256")

        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE))).use { tar ->
            while (extracted.size < expectedByPath.size) {
                currentCoroutineContext().ensureActive()
                val entry = tar.nextEntry ?: break
                val expected = expectedByPath[entry.name] ?: continue
                if (!entry.isFile || entry.size != expected.sizeBytes) throw IOException("Unexpected archive entry for ${expected.name}")

                val dest = requireConfined(outputCanonical, File(outputDirectory, expected.name))
                val partial = requireConfined(outputCanonical, File(outputDirectory, "${expected.name}.extracting"))
                digest.reset()
                var written = 0L
                try {
                    FileOutputStream(partial, false).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = tar.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            out.write(buffer, 0, count)
                            written += count
                        }
                        out.fd.sync()
                    }
                    if (written != expected.sizeBytes || bytesToHex(digest.digest()) != expected.sha256) {
                        throw IOException("Checksum verification failed for ${expected.name}")
                    }
                    dest.delete()
                    if (!partial.renameTo(dest)) throw IOException("Unable to install ${expected.name}")
                } catch (e: Throwable) {
                    partial.delete(); throw e
                }
                extracted += expected.name
            }
        }
        val missing = expectedFiles.map(LocalModelFile::name).filterNot(extracted::contains)
        if (missing.isNotEmpty()) throw IOException("Archive is missing: ${missing.joinToString()}")
    }

    private fun requireConfined(rootCanonical: File, target: File): File {
        val rootPath = rootCanonical.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        if (!target.canonicalFile.path.startsWith(rootPath)) throw IOException("Refusing to write outside model directory: ${target.name}")
        return target
    }
}

internal const val IO_BUFFER_SIZE = 64 * 1024
private val HEX_CHARS = "0123456789abcdef".toCharArray()

internal fun bytesToHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = HEX_CHARS[v ushr 4]
        chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(chars)
}

internal fun fileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buffer = ByteArray(IO_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return bytesToHex(digest.digest())
}
