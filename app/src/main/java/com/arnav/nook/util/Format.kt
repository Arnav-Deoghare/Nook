package com.arnav.nook.util

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.icu.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Format {
    private val time = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayInYear = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    private val dayFull = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

    private val full = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault())

    fun time(millis: Long): String = time.format(Date(millis))

    /** "5 Dec 2026, 23:41:07", for message info. */
    fun full(millis: Long): String = full.format(Date(millis))

    /** "Today", "Yesterday", "Sat, 28 Nov" or "28 Nov 2025". */
    fun day(millis: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
        val dayDiff = now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR)
        return when {
            sameYear && dayDiff == 0 -> "Today"
            sameYear && dayDiff == 1 -> "Yesterday"
            sameYear -> dayInYear.format(Date(millis))
            else -> dayFull.format(Date(millis))
        }
    }

    fun dayKey(millis: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    /** "22:00" from minutes after midnight. */
    fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60 % 24, minutes % 60)

    /**
     * How many emoji a message is, if it's nothing but 1 to 3 emoji (spaces allowed); otherwise 0.
     * Such messages are shown large, without a bubble. Flags, skin tones and joined emoji such as
     * family groups count as one each.
     */
    fun emojiOnly(text: String): Int {
        val t = text.trim()
        if (t.isEmpty() || t.length > 48) return 0
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(t)
        var count = 0
        var start = bi.first()
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            val cluster = t.substring(start, end)
            if (cluster.isNotBlank()) {
                if (!isEmoji(cluster)) return 0
                count++
                if (count > 3) return 0
            }
            start = end
            end = bi.next()
        }
        return count
    }

    private fun isEmoji(cluster: String): Boolean {
        val first = cluster.codePointAt(0)
        if (UCharacter.hasBinaryProperty(first, UProperty.EMOJI_PRESENTATION)) return true
        if (first in 0x1F1E6..0x1F1FF) return true // flag letters
        // Text-style symbols (♥, ☺, digits for keycaps) only count when written as emoji.
        return UCharacter.hasBinaryProperty(first, UProperty.EMOJI) &&
            (cluster.contains('\uFE0F') || cluster.contains('\u20E3') || cluster.contains('\u200D'))
    }
}
