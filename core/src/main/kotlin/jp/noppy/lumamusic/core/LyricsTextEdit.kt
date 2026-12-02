package jp.noppy.lumamusic.core

data class LyricsTextEdit(val draft: LyricsDraft, val kept: Int, val unset: Int, val lost: Int)

fun LyricsDraft.editPlainText(text: String): LyricsTextEdit {
    val replacement = if (text.isEmpty()) emptyList() else text.lines()
    if (text == plainText()) return LyricsTextEdit(this, timedCount, 0, 0)
    val original = lines.map { it.text }
    val oldPositions = original.indices.groupBy { original[it] }
    val newPositions = replacement.indices.groupBy { replacement[it] }
    val anchors = replacement.indices.mapNotNull { newIndex ->
        val value = replacement[newIndex]
        val oldIndex = oldPositions[value]?.singleOrNull()
        if (oldIndex != null && newPositions[value]?.size == 1 && value.isNotBlank()) oldIndex to newIndex else null
    }
    val mapping = mutableMapOf<Int, Int>()
    // A move can invalidate the position of every line between the moved anchors.
    if (anchors.zipWithNext().all { (first, second) -> first.first < second.first }) {
        val boundaries = listOf(-1 to -1) + anchors + (original.size to replacement.size)
        for ((oldIndex, newIndex) in anchors) mapping[newIndex] = oldIndex
        for ((start, end) in boundaries.zipWithNext()) {
            val oldRange = (start.first + 1) until end.first
            val newRange = (start.second + 1) until end.second
            if (oldRange.count() != newRange.count()) continue
            val pairs = oldRange.zip(newRange)
            // Positional matching inside an unchanged span preserves repeated lyrics.
            // A changed line must be a one-character correction with no competing match.
            if (pairs.all { (old, new) -> original[old] == replacement[new] } ||
                pairs.all { (old, new) ->
                    original[old] == replacement[new] ||
                    (oldPositions[original[old]]?.size == 1 && newPositions[replacement[new]]?.size == 1 &&
                        oldPositions[replacement[new]] == null && newPositions[original[old]] == null &&
                        isOneCharacterEdit(original[old], replacement[new]))
                }) {
                for ((old, new) in pairs) mapping[new] = old
            }
        }
    }
    val updated = replacement.mapIndexed { index, value ->
        LyricLine(mapping[index]?.let { lines[it].timeMs }, value)
    }
    val kept = updated.count { it.timeMs != null }
    val selection = mapping.entries.firstOrNull { it.value == selected }?.key
        ?: selected.coerceAtMost(updated.lastIndex.coerceAtLeast(0))
    return LyricsTextEdit(copy(lines = updated, selected = selection, requiresSync = requiresSync || timedCount > 0),
        kept, updated.count { it.timeMs == null && it.text.isNotBlank() }, timedCount - kept)
}

private fun isOneCharacterEdit(old: String, new: String): Boolean {
    if (old.isEmpty() || new.isEmpty() || kotlin.math.abs(old.length - new.length) > 1) return false
    val prefix = old.commonPrefixWith(new).length
    val suffix = old.substring(prefix).commonSuffixWith(new.substring(prefix)).length
    return maxOf(old.length, new.length) - prefix - suffix <= 1
}
