package com.example.voicenotes.util

import android.content.Context
import android.media.MediaPlayer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayerTest {
    @Test
    fun pauseDuringPreparationCancelsPendingStartWithoutReload() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val media = mockk<MediaPlayer>(relaxed = true)
        every { media.duration } returns 1000
        val file = Files.createTempFile("audio-player", ".m4a").toFile()
        try {
            val player = AudioPlayer(mockk<Context>(), dispatcher, dispatcher, { media }, { _, _ -> })
            player.prepareFile(file)
            player.playFile(file)
            player.pause()
            runCurrent()
            verify(exactly = 1) { media.prepare() }
            verify(exactly = 0) { media.start() }
            assertFalse(player.playerState.value.isPlaying)
            assertEquals(1000, player.playerState.value.duration)
            player.release()
        } finally { file.delete() }
    }

    @Test
    fun preparingSameFilePreservesSeekPosition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val media = mockk<MediaPlayer>(relaxed = true)
        every { media.duration } returns 1000
        val file = Files.createTempFile("audio-player", ".m4a").toFile()
        try {
            val player = AudioPlayer(mockk<Context>(), dispatcher, dispatcher, { media }, { _, _ -> })
            player.prepareFile(file)
            runCurrent()
            player.seekTo(500)
            player.prepareFile(file)
            assertEquals(500, player.playerState.value.currentPosition)
            verify(exactly = 1) { media.prepare() }
            player.release()
        } finally { file.delete() }
    }

    @Test
    fun leavingDuringPreparationPreventsDelayedStart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val media = mockk<MediaPlayer>(relaxed = true)
        val file = Files.createTempFile("audio-player", ".m4a").toFile()
        try {
            val player = AudioPlayer(mockk<Context>(), dispatcher, dispatcher, { media }, { _, _ -> })
            player.playFile(file)
            player.releaseIfOwnedBy(file.absolutePath)
            runCurrent()
            verify(exactly = 0) { media.start() }
            assertFalse(player.playerState.value.isPlaying)
            assertFalse(player.playerState.value.isPreparing)
        } finally { file.delete() }
    }
}
