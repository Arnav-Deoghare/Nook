package com.arnav.nook.util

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
}
