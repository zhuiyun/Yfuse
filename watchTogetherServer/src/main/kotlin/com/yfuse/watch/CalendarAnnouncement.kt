package com.yfuse.watch

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal data class CalendarPageEvidence(
    val episodes: Map<Int, String> = emptyMap(),
    val timesByDate: Map<String, Set<String>> = emptyMap(),
)

/** Only an explicit first-day quantity identifies a range. A cadence or early-access lead does not. */
internal object CalendarAnnouncement {
    private val date = Regex("""(?<!\d)(?:(20\d{2})年)?(1[0-2]|0?[1-9])月(3[01]|[12]\d|0?[1-9])日""")
    private val shortDate = Regex("""(?<![\d/])(1[0-2]|0?[1-9])/(3[01]|[12]\d|0?[1-9])(?![\d/])""")
    private val wholeHour = Regex("""(?<!\d)([01]?\d|2[0-3])\s*[点时](?=\s*(?:起|开播|上线|更新|首更|首播))""")
    private val quantity = Regex("""(?:更新|更|上线|播出)\s*(\d{1,3})\s*集""")
    private val firstDay = Regex("""(?:首日\s*(?:更新|上线|播出|可看|播|更)?|首更|首播)\s*(\d{1,3})\s*集""")
    private val relative = Regex("""(?:抢先(?:看|观看)?|提前(?:看|观看)?|多看|加更|共|全)\s*\d{1,3}\s*集""")
    private val tier = Regex("""SVIP(?:会员)?|非会员|免费|VIP(?:会员)?|会员|CCTV-?\d*|[\p{IsHan}]{2}卫视""", RegexOption.IGNORE_CASE)
    private val clock =
        Regex(
            """(?:^|会员|VIP|北京时间|起|于|开播|首播)[，,\s]*(晚上|下午|晚)?\s*([01]?\d|2[0-3]):([0-5]\d)\s*""" +
                """(?=起|开播|首播|首更|首日|更新|上线|独播|会员|VIP|第|\d+[-至集])""",
            RegexOption.IGNORE_CASE,
        )
    private val followingDays = Regex("次日|翌日|每日|每天|每晚|每周|此后|随后|连更")
    private val meta = Regex("""(?i)<meta\b[^>]{1,4096}>""")
    private val description = Regex("""(?i)(?:name|property)\s*=\s*["'](?:og:)?description["']""")
    private val content = Regex("""(?is)\bcontent\s*=\s*(["'])(.*?)\1""")

    fun parse(
        html: String,
        year: Int,
        accessTier: String,
    ): CalendarPageEvidence {
        val visible = shortDate.replace(htmlToText(html), "$1月$2日")
        // Platform pages sometimes put the announcement only in their public description.
        val summaries =
            meta
                .findAll(html)
                .take(80)
                .filter { description.containsMatchIn(it.value) }
                .mapNotNull {
                    content
                        .find(it.value)
                        ?.groupValues
                        ?.get(2)
                        ?.let(::htmlToText)
                }.map { shortDate.replace(it, "$1月$2日") }
                .filter { firstDay.containsMatchIn(it) && date.containsMatchIn(it) && it !in visible }
                .distinct()
        val text = wholeHour.replace((sequenceOf(visible) + summaries).joinToString("\n").replace('：', ':'), "$1:00")
        val starts = mutableMapOf<String, Int>()
        val updates = mutableMapOf<String, Int>()
        val times = mutableMapOf<String, MutableSet<String>>()
        val dates = date.findAll(text).toList()
        dates.forEachIndexed { index, match ->
            val (specified, month, day) = match.destructured
            val airDate =
                runCatching { LocalDate.of(specified.toIntOrNull() ?: year, month.toInt(), day.toInt()).toString() }
                    .getOrNull() ?: return@forEachIndexed
            val start = match.range.last + 1
            val end = minOf(dates.getOrNull(index + 1)?.range?.first ?: text.length, start + 160)
            val block = text.substring(start, end).replace(Regex("""\s+"""), " ")
            val markers = tier.findAll(block).toList()
            val prefix = block.take(markers.firstOrNull()?.range?.first ?: block.length)
            val matching =
                markers.mapIndexedNotNull { offset, marker ->
                    val kind =
                        when (marker.value.uppercase()) {
                            "SVIP", "SVIP会员" -> "SviP"
                            "非会员", "免费" -> "Free"
                            "会员", "VIP", "VIP会员" -> "Member"
                            else -> "Broadcast"
                        }
                    if (kind != accessTier) return@mapIndexedNotNull null
                    block.substring(marker.range.first, markers.getOrNull(offset + 1)?.range?.first ?: block.length)
                }
            val selected = matching.ifEmpty { listOf(prefix) }
            val counts =
                selected
                    .flatMap { part ->
                        firstDay.findAll(part).map { it.groupValues[1].toInt() }
                    }.distinct()
            if (counts.size > 1) return CalendarPageEvidence()
            counts.singleOrNull()?.takeIf { it in 1..MAX_CALENDAR_EPISODES }?.let { number ->
                if (starts.putIfAbsent(airDate, number)?.let { it != number } == true) return CalendarPageEvidence()
            }
            if (counts.isEmpty()) {
                val additions =
                    selected
                        .flatMap { part ->
                            val explicit = part.take(followingDays.find(part)?.range?.first ?: part.length)
                            quantity.findAll(relative.replace(explicit, " ")).map { it.groupValues[1].toInt() }
                        }.distinct()
                if (additions.size > 1) return CalendarPageEvidence()
                additions.singleOrNull()?.takeIf { it in 1..MAX_CALENDAR_EPISODES }?.let { number ->
                    if (updates.putIfAbsent(airDate, number)?.let { it != number } ==
                        true
                    ) {
                        return CalendarPageEvidence()
                    }
                }
            }
            val clocks = selected.flatMap(::clocksIn).ifEmpty { clocksIn(prefix) }
            if (clocks.isNotEmpty()) times.getOrPut(airDate) { mutableSetOf() }.addAll(clocks)
        }
        val opening = starts.entries.singleOrNull()
        if (starts.size > 1) return CalendarPageEvidence()
        // “更新1集” is a quantity. Only “第1集” (or an equivalent coordinate) is an episode ID.
        val coordinates = quantity.replace(relative.replace(firstDay.replace(text, " "), " "), " ")
        val episodes = ChineseScheduleParser.parse(coordinates, year, accessTier).toMutableMap()
        if (opening != null) {
            // Advance only through an uninterrupted chain of explicitly dated quantities.
            // A gap, recurrence rule or early-access lead never supplies a missing date.
            var day = LocalDate.parse(opening.key)
            var count = opening.value
            var number = 0
            while (number + count <= MAX_CALENDAR_EPISODES) {
                val airDate = day.toString()
                if (number == 0) episodes.entries.removeAll { it.value == airDate }
                repeat(count) {
                    val previous = episodes.putIfAbsent(++number, airDate)
                    if (previous != null && previous != airDate) return CalendarPageEvidence()
                }
                day = day.plusDays(1)
                count = updates[day.toString()] ?: break
            }
        }
        if (!episodes.inBroadcastOrder()) return CalendarPageEvidence()
        return CalendarPageEvidence(episodes, times.filterKeys { it in episodes.values })
    }

    private fun clocksIn(block: String): List<String> {
        val opening = block.take(followingDays.find(block)?.range?.first ?: block.length)
        return clock
            .findAll(opening)
            .map { match ->
                val (period, hourText, minute) = match.destructured
                val hour = hourText.toInt()
                val normalized = if (period.isNotEmpty() && hour in 1..11) hour + 12 else hour
                LocalTime.of(normalized, minute.toInt()).toString()
            }.toList()
    }
}

internal fun calendarEpisodeWithClock(
    number: Int,
    date: String,
    time: String?,
    zoneId: String?,
): CalendarEpisode {
    if (time == null || zoneId == null) return CalendarEpisode(number, date)
    val release =
        LocalDate
            .parse(date)
            .atTime(LocalTime.parse(time))
            .atZone(ZoneId.of(zoneId))
            .toInstant()
    return CalendarEpisode(
        number,
        date,
        release.toString(),
        release.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime().toString(),
    )
}
