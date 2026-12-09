package com.example.voicenotes.util

import android.content.Context
import com.example.voicenotes.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DateFormatter @Inject constructor(@ApplicationContext private val context: Context) {
    @Volatile private var cache: FormatterCache? = null

    fun formatTimestamp(timestamp: Long): String {
        val locale = currentLocale()
        val zone = ZoneId.systemDefault()
        return formatTimestamp(
            timestamp, locale, zone, LocalDate.now(zone),
            { context.getString(R.string.date_today_format, it) },
            { context.getString(R.string.date_yesterday_format, it) },
            useCache = true
        )
    }

    fun formatTime(timestamp: Long): String {
        val locale = currentLocale()
        val zone = ZoneId.systemDefault()
        return formatTime(timestamp, locale, zone)
    }

    fun formatDayHeader(timestamp: Long): String {
        val locale = currentLocale()
        val zone = ZoneId.systemDefault()
        return formatDayHeader(
            timestamp = timestamp,
            locale = locale,
            zone = zone,
            today = LocalDate.now(zone),
            todayLabel = context.getString(R.string.date_today_label),
            yesterdayLabel = context.getString(R.string.date_yesterday_label)
        )
    }

    fun dayEpoch(timestamp: Long): Long {
        val zone = ZoneId.systemDefault()
        return dayEpoch(timestamp, zone)
    }

    internal fun dayEpoch(timestamp: Long, zone: ZoneId): Long {
        val instant = Instant.ofEpochMilli(timestamp)
        val offsetSeconds = zone.rules.getOffset(instant).totalSeconds
        val dt = LocalDateTime.ofEpochSecond(instant.epochSecond, instant.nano, ZoneOffset.ofTotalSeconds(offsetSeconds))
        return dt.toLocalDate().toEpochDay()
    }

    internal fun formatTime(timestamp: Long, locale: Locale, zone: ZoneId): String {
        val today = LocalDate.now(zone)
        val active = activeCache(locale, zone, today)
        val instant = Instant.ofEpochMilli(timestamp)
        val offsetSeconds = zone.rules.getOffset(instant).totalSeconds
        val dt = LocalDateTime.ofEpochSecond(instant.epochSecond, instant.nano, ZoneOffset.ofTotalSeconds(offsetSeconds))
        return dt.format(active.time)
    }

    internal fun formatDayHeader(
        timestamp: Long,
        locale: Locale,
        zone: ZoneId,
        today: LocalDate,
        todayLabel: String,
        yesterdayLabel: String
    ): String {
        val active = activeCache(locale, zone, today)
        val instant = Instant.ofEpochMilli(timestamp)
        val offsetSeconds = zone.rules.getOffset(instant).totalSeconds
        val dt = LocalDateTime.ofEpochSecond(instant.epochSecond, instant.nano, ZoneOffset.ofTotalSeconds(offsetSeconds))
        val date = dt.toLocalDate()
        return when (date) {
            today -> todayLabel
            active.yesterday -> yesterdayLabel
            else -> dt.format(if (date.year == today.year) active.dayMonth else active.full)
        }
    }

    internal fun formatTimestamp(
        timestamp: Long,
        locale: Locale,
        zone: ZoneId,
        today: LocalDate,
        todayFormat: (String) -> String,
        yesterdayFormat: (String) -> String,
        useCache: Boolean = false
    ): String {
        val active = activeCache(locale, zone, today)
        val instant = Instant.ofEpochMilli(timestamp)
        val offsetSeconds = zone.rules.getOffset(instant).totalSeconds
        val bucket = Math.floorDiv(instant.epochSecond + offsetSeconds, 60L)
        if (useCache) active.get(bucket)?.let { return it }

        val dt = LocalDateTime.ofEpochSecond(instant.epochSecond, instant.nano, ZoneOffset.ofTotalSeconds(offsetSeconds))
        val date = dt.toLocalDate()
        val time = dt.format(active.time)
        val formatted = when (date) {
            today -> todayFormat(time)
            active.yesterday -> yesterdayFormat(time)
            else -> "${dt.format(if (date.year == today.year) active.dayMonth else active.full)}, $time"
        }
        return if (useCache) formatted.also { active.put(bucket, it) } else formatted
    }

    private fun currentLocale(): Locale =
        context.resources.configuration.locales.let { if (it.isEmpty) Locale.getDefault() else it[0] }

    private fun activeCache(locale: Locale, zone: ZoneId, today: LocalDate): FormatterCache {
        val todayEpochDay = today.toEpochDay()
        return cache?.takeIf { it.locale == locale && it.zone == zone && it.todayEpochDay == todayEpochDay }
            ?: FormatterCache(locale, zone, today, todayEpochDay).also { cache = it }
    }

    private class FormatterCache(val locale: Locale, val zone: ZoneId, today: LocalDate, val todayEpochDay: Long) {
        val yesterday: LocalDate = today.minusDays(1)
        val time: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", locale)
        val full: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        private val entries = object : LinkedHashMap<Long, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > 2048
        }
        @Synchronized fun get(bucket: Long): String? = entries[bucket]
        @Synchronized fun put(bucket: Long, value: String) { entries[bucket] = value }
    }
}
