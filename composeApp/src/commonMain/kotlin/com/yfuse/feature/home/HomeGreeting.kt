package com.yfuse.feature.home

/** The prototype's literal 下午好 read wrong at breakfast; the greeting follows the clock. */
internal fun homeGreeting(hourOfDay: Int): String =
    when (hourOfDay.coerceIn(0, 23)) {
        in 5..10 -> "早上好"
        in 11..13 -> "中午好"
        in 14..17 -> "下午好"
        in 18..22 -> "晚上好"
        else -> "夜深了"
    }

internal fun homeUserInitial(userName: String?): String =
    userName
        ?.trim()
        ?.firstOrNull(Char::isLetterOrDigit)
        ?.uppercaseChar()
        ?.toString()
        ?: "访"
