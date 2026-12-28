package com.arnav.nook.util

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.icu.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Format {
    /** The phone's own 24-hour clock setting, read when Nook starts and each time it comes to the screen. */
    @Volatile var use24Hour = true

    private val time24 = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val time12 = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dayInYear = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    private val dayFull = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

    private val full24 = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault())
    private val full12 = SimpleDateFormat("d MMM yyyy, h:mm:ss a", Locale.getDefault())

    fun time(millis: Long): String = (if (use24Hour) time24 else time12).format(Date(millis))

    /** "5 Dec 2026, 23:41:07" (or "11:41:07 PM"), for message info. */
    fun full(millis: Long): String = (if (use24Hour) full24 else full12).format(Date(millis))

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

    /** "22:00" or "10:00 PM" from minutes after midnight. */
    fun clock(minutes: Int): String {
        val h = minutes / 60 % 24
        val m = minutes % 60
        if (use24Hour) return "%02d:%02d".format(h, m)
        return "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "AM" else "PM")
    }

    /**
     * Cuts a long text into parts that each satisfy [fits] (told whether it's the first part), at a
     * paragraph, line, sentence or word where there is one in the second half of the part.
     */
    fun split(text: String, fits: (String, Boolean) -> Boolean): List<String> {
        val parts = ArrayList<String>()
        var rest = text.trim()
        while (rest.isNotEmpty()) {
            val first = parts.isEmpty()
            if (fits(rest, first)) {
                parts.add(rest)
                break
            }
            // The longest start that fits.
            var lo = 1
            var hi = rest.length - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (fits(rest.substring(0, mid), first)) lo = mid else hi = mid - 1
            }
            var cut = lo
            val half = lo / 2
            for (stop in listOf("\n\n", "\n", ". ", " ")) {
                val at = rest.lastIndexOf(stop, lo - 1)
                // Keep a full stop with its sentence. Line breaks and spaces are trimmed away.
                val end = if (stop == ". ") at + 1 else at
                if (at >= half && end in 1..lo) {
                    cut = end
                    break
                }
            }
            // Never cut an emoji in two.
            if (cut > 1 && rest[cut - 1].isHighSurrogate()) cut--
            parts.add(rest.substring(0, cut).trimEnd())
            rest = rest.substring(cut).trimStart()
        }
        return parts
    }

    /** The first emoji in [text], or null if there is none. */
    fun firstEmoji(text: String): String? {
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(text)
        var start = bi.first()
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            val cluster = text.substring(start, end)
            if (cluster.isNotBlank() && isEmoji(cluster)) return cluster
            start = end
            end = bi.next()
        }
        return null
    }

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
