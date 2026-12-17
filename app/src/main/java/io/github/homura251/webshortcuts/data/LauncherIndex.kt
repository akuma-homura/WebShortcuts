package io.github.homura251.webshortcuts.data

import android.icu.text.AlphabeticIndex
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** [start] is relative to the visible bookmarks, not the lazy grid's variable headers. */
internal data class LauncherSection(val label: String, val preview: String, val start: Int)

internal object LauncherIndex {
    const val DIGITS = "0–9"
    const val SYMBOLS = "#"

    // Use Android's own Han dictionary, even when the device's language is English.
    // The whole title matters for contextual initials such as 重庆. The index is immutable.
    private val pinyin by lazy {
        AlphabeticIndex<Any>(Locale.SIMPLIFIED_CHINESE).addLabels(Locale.ENGLISH).buildImmutableIndex()
    }

    fun initial(title: String): String {
        val text = title.trimStart()
        if (text.isEmpty()) return SYMBOLS
        val codePoint = text.codePointAt(0)
        if (Character.isDigit(codePoint)) return DIGITS
        if (text[0] in 'a'..'z' || text[0] in 'A'..'Z') return text[0].uppercaseChar().toString()
        if (!Character.isLetter(codePoint)) return SYMBOLS
        return pinyin.getBucket(pinyin.getBucketIndex(text))?.label
            ?.takeIf { it.length == 1 && it[0] in 'A'..'Z' } ?: SYMBOLS
    }

    private fun sectionOrder(label: String) = when (label) {
        DIGITS -> 0
        SYMBOLS -> 27
        else -> label[0] - 'A' + 1
    }

    /** The first/last painted labels sit at the centers of the end cells. Interpolate
     * between them, not across the outer margins, so an abbreviated rail stays accurate. */
    fun sectionAt(fraction: Float, sections: Int, painted: Int): Int {
        val position = if (painted <= 1) fraction else (fraction * painted - 0.5f) / (painted - 1)
        return (position.coerceIn(0f, 1f) * (sections - 1)).roundToInt()
    }

    fun nameComparator(rows: List<BookmarkRow>, locale: Locale): Comparator<BookmarkRow> {
        val titles = rows.mapTo(mutableSetOf()) { it.bookmark.title }
        // Choose a single collator for the entire comparison; switching per pair breaks transitivity.
        val han = titles.any { title -> title.any { Character.isIdeographic(it.code) } }
        val collator = Collator.getInstance(if (han) Locale.SIMPLIFIED_CHINESE else locale).apply {
            strength = Collator.SECONDARY
            if (this is RuleBasedCollator) setNumericCollation(true)
        }
        val keys = titles.associateWith { title ->
            sectionOrder(initial(title)) to collator.getCollationKey(title.trim())
        }
        return Comparator { a, b ->
            val left = keys.getValue(a.bookmark.title)
            val right = keys.getValue(b.bookmark.title)
            val section = left.first.compareTo(right.first)
            if (section != 0) section else left.second.compareTo(right.second)
        }
    }

    /** Build from exactly the rows being shown, after filters, in either sort direction. */
    fun sections(
        rows: List<BookmarkRow>,
        field: BookmarkSortField,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<LauncherSection> {
        if (rows.isEmpty() || field == BookmarkSortField.MANUAL) return emptyList()
        if (field == BookmarkSortField.TITLE) {
            val starts = linkedMapOf<String, Int>()
            val seen = mutableSetOf<String>()
            rows.forEachIndexed { index, row ->
                val title = row.bookmark.title
                if (seen.add(title)) starts.putIfAbsent(initial(title), index)
            }
            return starts.map { (label, start) -> LauncherSection(label, label, start) }
        }
        val timestamp = field.metric?.takeIf { field.calendar } ?: return emptyList()
        fun date(row: BookmarkRow): LocalDate = Instant.ofEpochMilli(timestamp(row)).atZone(zone).toLocalDate()
        val first = date(rows.first())
        val last = date(rows.last())
        if (first == last) return emptyList()
        // Show the most precise calendar unit that still makes sense for the whole range.
        val byYear = first.year != last.year
        val byMonth = !byYear && first.month != last.month
        return buildList {
            var previous: String? = null
            rows.forEachIndexed { index, row ->
                val date = date(row)
                val label = when {
                    byYear -> date.year.toString()
                    byMonth -> date.monthValue.toString()
                    else -> date.dayOfMonth.toString()
                }
                if (label != previous) {
                    val preview = when {
                        byYear -> label
                        byMonth -> "${date.year}–${label.padStart(2, '0')}"
                        else -> date.toString()
                    }
                    add(LauncherSection(label, preview, index))
                    previous = label
                }
            }
        }
    }
}
