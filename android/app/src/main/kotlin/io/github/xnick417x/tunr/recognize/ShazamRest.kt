// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.recognize

import java.time.DateTimeException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

// How long Shazam is left alone once it turns a request away: as long as it asks for, or else 12 seconds, then 24, 48, 96 and at most two minutes, and never under a minute when it says there were too many.
internal class ShazamRest {
    private var refusals = 0
    private var until = 0L

    // How long to wait still, at now; 0 when it may be asked.
    @Synchronized
    fun left(now: Long): Long = if (refusals == 0) 0 else (until - now).coerceAtLeast(0)

    // It gave no answer at now: with "too many requests" (tooMany), and asking for asked ms of rest if it said.
    @Synchronized
    fun refused(now: Long, tooMany: Boolean, asked: Long?) {
        refusals++
        val own = (FIRST_MS shl (refusals - 1).coerceAtMost(4)).coerceAtMost(LONGEST_MS)
        until = now + (asked ?: if (tooMany) maxOf(own, TOO_MANY_MS) else own)
    }

    @Synchronized
    fun answered() {
        refusals = 0
    }

    companion object {
        private const val FIRST_MS = 12_000L
        private const val LONGEST_MS = 120_000L
        private const val TOO_MANY_MS = 60_000L

        // The most of a Retry-After that is believed.
        private const val MOST_ASKED_MS = 3_600_000L

        // What a Retry-After header asks for, in ms: a number of seconds, or a date (wallMs is now).
        fun asked(header: String?, wallMs: Long): Long? {
            val value = header?.trim()?.ifEmpty { null } ?: return null
            val ms = value.toLongOrNull()?.let { if (it < 0) return null else it.coerceAtMost(MOST_ASKED_MS / 1000) * 1000 }
                ?: try {
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - wallMs
                } catch (_: DateTimeException) {
                    return null
                }
            return ms.coerceIn(0, MOST_ASKED_MS)
        }
    }
}
