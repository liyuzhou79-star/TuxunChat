package com.tuxunchat.android.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.tuxunchat.android.R
import com.tuxunchat.android.data.ChatLogic

/**
 * Audit W3: [ChatLogic.TimeLabels] has carried localization
 * parameters since it was written, but no call site ever passed
 * them — English users got Chinese "昨天/星期X/M月d日" labels baked
 * into the defaults. This composable assembles the labels from
 * resources (weekday order is Monday-first, matching
 * DayOfWeek.value - 1) and every list/timeline call site passes
 * the result down.
 */
@Composable
fun rememberTimeLabels(): ChatLogic.TimeLabels {
    val yesterday = stringResource(R.string.time_yesterday)
    val weekdays = listOf(
        stringResource(R.string.time_weekday_1),
        stringResource(R.string.time_weekday_2),
        stringResource(R.string.time_weekday_3),
        stringResource(R.string.time_weekday_4),
        stringResource(R.string.time_weekday_5),
        stringResource(R.string.time_weekday_6),
        stringResource(R.string.time_weekday_7)
    )
    val monthDay = stringResource(R.string.time_pattern_month_day)
    val full = stringResource(R.string.time_pattern_full)
    val monthDayShort = stringResource(R.string.time_pattern_month_day_short)
    return remember(yesterday, weekdays, monthDay, full, monthDayShort) {
        ChatLogic.TimeLabels(
            yesterday = yesterday,
            weekdays = weekdays,
            monthDayPattern = monthDay,
            fullPattern = full,
            monthDayShortPattern = monthDayShort
        )
    }
}
