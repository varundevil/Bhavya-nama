package com.bhavyanamam.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

data class ChantStats(
    val todayCount: Long = 0L,
    val allTimeCount: Long = 0L,
    val isListening: Boolean = false,
    val statusText: String = "Paused • Tap below to start"
)

object ChantRepository {
    private const val PREFS_NAME = "bhavya_namam_prefs"
    private const val KEY_TODAY = "today_count"
    private const val KEY_ALL_TIME = "all_time_count"
    private const val KEY_LAST_DATE = "last_date"

    private val _stats = MutableStateFlow(ChantStats())
    val stats: StateFlow<ChantStats> = _stats

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val todayStr = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_LAST_DATE, todayStr)

        val today = if (savedDate == todayStr) prefs.getLong(KEY_TODAY, 0L) else 0L
        val allTime = prefs.getLong(KEY_ALL_TIME, 0L)

        if (savedDate != todayStr) {
            prefs.edit().putLong(KEY_TODAY, 0L).putString(KEY_LAST_DATE, todayStr).apply()
        }

        _stats.value = _stats.value.copy(todayCount = today, allTimeCount = allTime)
    }

    fun increment(context: Context): ChantStats {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val todayStr = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_LAST_DATE, todayStr)

        val currentToday = if (savedDate == todayStr) prefs.getLong(KEY_TODAY, 0L) else 0L
        val newToday = currentToday + 1L
        val newAllTime = prefs.getLong(KEY_ALL_TIME, 0L) + 1L

        prefs.edit()
            .putLong(KEY_TODAY, newToday)
            .putLong(KEY_ALL_TIME, newAllTime)
            .putString(KEY_LAST_DATE, todayStr)
            .apply()

        val updated = _stats.value.copy(todayCount = newToday, allTimeCount = newAllTime)
        _stats.value = updated
        return updated
    }

    fun updateStatus(active: Boolean, message: String) {
        _stats.value = _stats.value.copy(isListening = active, statusText = message)
    }
}
