package com.example.voicenotes.util

import io.mockk.mockk
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DateFormatterTest {

    @Test
    fun `formatTimestamp separates local minutes under non-60s LMT offsets and invalidates cache on locale or calendar change`() {
        val formatter = DateFormatter(mockk(relaxed = true))
        val today = LocalDate.of(2026, 2, 1)
        val fmtToday: (String) -> String = { "Today, $it" }
        val fmtYest: (String) -> String = { "Yesterday, $it" }

        // Pre-1893 Europe/Berlin (+00:53:28) and pre-1911 Pacific/Apia (-11:26:56):
        // Two timestamps inside the SAME UTC minute straddle a local minute boundary and must not collide in cache.
        val lmtPairs = listOf(
            Triple("Europe/Berlin", Instant.parse("1890-06-15T12:00:10Z").toEpochMilli(), Instant.parse("1890-06-15T12:00:40Z").toEpochMilli()),
            Triple("Pacific/Apia", Instant.parse("1900-06-15T12:00:50Z").toEpochMilli(), Instant.parse("1900-06-15T12:00:58Z").toEpochMilli())
        )
        for ((zoneId, tsA, tsB) in lmtPairs) {
            val zone = ZoneId.of(zoneId)
            val a = formatter.formatTimestamp(tsA, Locale.US, zone, today, fmtToday, fmtYest, useCache = true)
            val b = formatter.formatTimestamp(tsB, Locale.US, zone, today, fmtToday, fmtYest, useCache = true)
            assertNotEquals("Same UTC minute across local minute boundary collided for $zoneId", a, b)
        }

        // Calendar boundaries & cache invalidation across locale / today / year changes
        val utc = ZoneId.of("UTC")
        val noonToday = today.atTime(12, 0).atZone(utc).toInstant().toEpochMilli()
        val noonYesterday = today.minusDays(1).atTime(12, 0).atZone(utc).toInstant().toEpochMilli()
        val sameYear = today.minusDays(10).atTime(12, 0).atZone(utc).toInstant().toEpochMilli()
        val priorYear = today.minusYears(1).atTime(12, 0).atZone(utc).toInstant().toEpochMilli()

        assertTrue(formatter.formatTimestamp(noonToday, Locale.US, utc, today, fmtToday, fmtYest, useCache = true).startsWith("Today, "))
        assertTrue(formatter.formatTimestamp(noonYesterday, Locale.US, utc, today, fmtToday, fmtYest, useCache = true).startsWith("Yesterday, "))
        assertTrue(formatter.formatTimestamp(sameYear, Locale.US, utc, today, fmtToday, fmtYest, useCache = true).startsWith("22 Jan, "))
        assertTrue(formatter.formatTimestamp(priorYear, Locale.US, utc, today, fmtToday, fmtYest, useCache = true).startsWith("1 Feb 2025, "))

        // Switching locale invalidates FormatterCache
        val ruSameYear = formatter.formatTimestamp(sameYear, Locale.forLanguageTag("ru"), utc, today, fmtToday, fmtYest, useCache = true)
        assertNotEquals(
            formatter.formatTimestamp(sameYear, Locale.US, utc, today, fmtToday, fmtYest, useCache = true),
            ruSameYear
        )
        // Next day invalidates FormatterCache so previous today becomes yesterday
        val nextDay = formatter.formatTimestamp(noonToday, Locale.US, utc, today.plusDays(1), fmtToday, fmtYest, useCache = true)
        assertTrue("Expected Yesterday after day rollover, got $nextDay", nextDay.startsWith("Yesterday, "))
        assertEquals(
            formatter.formatTimestamp(noonToday, Locale.US, utc, today.plusDays(1), fmtToday, fmtYest, useCache = false),
            nextDay
        )
    }
}
