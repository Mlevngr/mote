package com.mlevngr.inknote.plugins

/** Line-level comparison used to show what a plugin is about to change. */
object LineDiff {
    enum class Kind { Same, Removed, Added }

    data class Line(val kind: Kind, val text: String)

    /** One row of the preview: a changed line, or a run of unchanged lines that was folded. */
    sealed interface PreviewItem {
        data class Change(val line: Line) : PreviewItem
        data class Folded(val count: Int) : PreviewItem
    }

    private const val MAX_TABLE_CELLS = 4_000_000L

    fun diff(original: String, proposed: String): List<Line> {
        val before = original.split('\n')
        val after = proposed.split('\n')
        var prefix = 0
        while (prefix < before.size && prefix < after.size && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (
            suffix < before.size - prefix && suffix < after.size - prefix &&
            before[before.size - 1 - suffix] == after[after.size - 1 - suffix]
        ) suffix++
        val oldMiddle = before.subList(prefix, before.size - suffix)
        val newMiddle = after.subList(prefix, after.size - suffix)
        return buildList {
            before.subList(0, prefix).forEach { add(Line(Kind.Same, it)) }
            addAll(middle(oldMiddle, newMiddle))
            before.subList(before.size - suffix, before.size).forEach { add(Line(Kind.Same, it)) }
        }
    }

    /** Longest-common-subsequence diff; very large rewrites fall back to remove-all/add-all. */
    private fun middle(old: List<String>, new: List<String>): List<Line> {
        if (old.isEmpty() || new.isEmpty() || old.size.toLong() * new.size > MAX_TABLE_CELLS) {
            return old.map { Line(Kind.Removed, it) } + new.map { Line(Kind.Added, it) }
        }
        val columns = new.size + 1
        val table = IntArray((old.size + 1) * columns)
        for (i in old.size - 1 downTo 0) {
            for (j in new.size - 1 downTo 0) {
                table[i * columns + j] = if (old[i] == new[j]) {
                    table[(i + 1) * columns + j + 1] + 1
                } else {
                    maxOf(table[(i + 1) * columns + j], table[i * columns + j + 1])
                }
            }
        }
        val result = mutableListOf<Line>()
        var i = 0
        var j = 0
        while (i < old.size && j < new.size) {
            when {
                old[i] == new[j] -> { result += Line(Kind.Same, old[i]); i++; j++ }
                table[(i + 1) * columns + j] >= table[i * columns + j + 1] -> {
                    result += Line(Kind.Removed, old[i]); i++
                }
                else -> { result += Line(Kind.Added, new[j]); j++ }
            }
        }
        while (i < old.size) result += Line(Kind.Removed, old[i++])
        while (j < new.size) result += Line(Kind.Added, new[j++])
        return result
    }

    /** Keeps [context] unchanged lines around each change and folds the rest. */
    fun preview(lines: List<Line>, context: Int = 2): List<PreviewItem> {
        val changed = lines.indices.filter { lines[it].kind != Kind.Same }
        if (changed.isEmpty()) return emptyList()
        val keep = BooleanArray(lines.size)
        changed.forEach { index ->
            for (k in (index - context).coerceAtLeast(0)..(index + context).coerceAtMost(lines.lastIndex)) {
                keep[k] = true
            }
        }
        return buildList {
            var folded = 0
            lines.forEachIndexed { index, line ->
                if (keep[index]) {
                    if (folded > 0) add(PreviewItem.Folded(folded))
                    folded = 0
                    add(PreviewItem.Change(line))
                } else folded++
            }
            if (folded > 0) add(PreviewItem.Folded(folded))
        }
    }
}
