package com.example.kazumispatial.p66caffa2.content

import java.security.MessageDigest
import kotlin.math.abs

internal enum class SkipPoint { IntroEnd, CreditsStart }

internal data class PlaybackSkipPoints(
    val durationMs: Long = 0,
    val introEndMs: Long = 0,
    val creditsStartMs: Long = 0,
) {
    fun forDuration(duration: Long): PlaybackSkipPoints =
        if (duration > 0 && durationMs > 0 && abs(duration - durationMs) <= 1_000L) {
            copy(
                durationMs = duration,
                introEndMs = introEndMs.takeIf { it in 1 until duration } ?: 0,
                creditsStartMs = creditsStartMs.takeIf { it in 1 until duration } ?: 0,
            )
        } else {
            PlaybackSkipPoints(duration.coerceAtLeast(0))
        }

    fun withPoint(point: SkipPoint, position: Long, duration: Long): PlaybackSkipPoints? {
        if (position !in 1 until duration) return null
        val current = forDuration(duration)
        return when (point) {
            SkipPoint.IntroEnd -> if (current.creditsStartMs == 0L || position < current.creditsStartMs) {
                current.copy(introEndMs = position)
            } else null
            SkipPoint.CreditsStart -> if (position > current.introEndMs) {
                current.copy(creditsStartMs = position)
            } else null
        }
    }

    fun target(point: SkipPoint, position: Long, duration: Long): Long? {
        val current = forDuration(duration)
        return when (point) {
            SkipPoint.IntroEnd -> current.introEndMs.takeIf { it > position && position >= 0L }
            SkipPoint.CreditsStart -> duration.takeIf {
                current.creditsStartMs > 0L && position in current.creditsStartMs until duration
            }
        }
    }
}

/** Bind a marker to its resolved media URI without writing the URI or its tokens to disk. */
internal fun playbackSkipKey(uri: String): String =
    MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8)).joinToString("") {
        (it.toInt() and 0xff).toString(16).padStart(2, '0')
    }
