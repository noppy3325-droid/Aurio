package jp.noppy.lumamusic.core

import java.util.Locale

data class LyricsDraft(
    val lines: List<LyricLine> = emptyList(),
    val headers: List<String> = emptyList(),
    val selected: Int = 0,
    val requiresSync: Boolean = false,
) {
    val timedCount get() = lines.count { it.timeMs != null }

    fun setTime(index: Int, timeMs: Long?, advance: Boolean = false): LyricsDraft {
        if (index !in lines.indices) return this
        val updated = lines.toMutableList().apply { this[index] = this[index].copy(timeMs = timeMs) }
        val next = if (advance) (index + 1).coerceAtMost(lines.lastIndex) else index
        return copy(lines = updated, selected = next, requiresSync = requiresSync || timeMs != null || timedCount > 0)
    }

    fun shift(deltaMs: Long) = copy(lines = lines.map { line ->
        line.copy(timeMs = line.timeMs?.let { addTime(it, deltaMs) })
    })

    fun issues(durationMs: Long): Set<LyricsIssue> = buildSet {
        val times = lines.mapNotNull { it.timeMs }
        if (times.any { it < 0 || durationMs > 0 && it > durationMs }) add(LyricsIssue.OUT_OF_RANGE)
        if (times.zipWithNext().any { (first, second) -> first > second }) add(LyricsIssue.OUT_OF_ORDER)
        if ((requiresSync || times.isNotEmpty()) &&
            (times.isEmpty() || lines.any { it.timeMs == null && it.text.isNotBlank() })) add(LyricsIssue.UNTIMED)
    }

    fun plainText() = lines.joinToString("\n") { it.text }

    fun withoutTiming() = copy(lines = lines.map { it.copy(timeMs = null) }, requiresSync = false)

    fun toLrc(title: String, artist: String): String {
        require(issues(0).isEmpty())
        val metadata = listOf("ti" to title, "ar" to artist).filter { (key, _) ->
            headers.none { it.startsWith("[$key:", true) }
        }.map { (key, value) -> "[$key:${value.lineSequence().first()}]" }
        return (metadata + headers + lines.map { line ->
            line.timeMs?.let { "[${formatLyricTime(it)}]${line.text}" } ?: line.text
        }).joinToString("\n")
    }

    companion object {
        private val header = Regex("^\\[(ti|ar|al|by|offset|length|re|ve|au|id):.*]$", RegexOption.IGNORE_CASE)
        private val tag = Regex("\\[(\\d+:[0-5]?\\d(?:[.:]\\d{1,3})?)]")

        fun fromText(text: String, lrc: Boolean): LyricsDraft {
            val source = text.removePrefix("\uFEFF")
            if (source.isEmpty()) return LyricsDraft()
            if (!lrc) return LyricsDraft(source.lines().map { LyricLine(null, it) })
            val headers = mutableListOf<String>()
            val lines = mutableListOf<LyricLine>()
            val offset = source.lineSequence().firstNotNullOfOrNull {
                if (it.startsWith("[offset:", true) && it.endsWith("]")) it.substring(8, it.lastIndex).toLongOrNull()
                else null
            } ?: 0
            for (line in source.lines()) {
                if (header.matches(line) || (tag.matchAt(line, 0) == null && metadata.matches(line))) {
                    if (!line.startsWith("[offset:", true)) headers.add(line)
                    continue
                }
                var cursor = 0
                val times = mutableListOf<Long>()
                while (true) {
                    val match = tag.matchAt(line, cursor) ?: break
                    times += parseLyricTime(match.groupValues[1]) ?: break
                    cursor = match.range.last + 1
                }
                if (times.isEmpty()) lines += LyricLine(null, line)
                else times.forEach { lines += LyricLine(addTime(it, offset), line.substring(cursor)) }
            }
            val sorted = lines.filter { it.timeMs != null }.sortedBy { it.timeMs }.iterator()
            val invalidTimestamp = lines.any { it.timeMs == null && timestampLike.containsMatchIn(it.text) }
            return LyricsDraft(lines.map { if (it.timeMs == null) it else sorted.next() }, headers, requiresSync = invalidTimestamp)
        }

        private val metadata = Regex("^\\[[a-zA-Z][a-zA-Z0-9_-]*:.*]$")
        private val timestampLike = Regex("^\\[-?\\d+:")
    }
}

enum class LyricsIssue { OUT_OF_RANGE, OUT_OF_ORDER, UNTIMED }

private val lyricTime = Regex("(-?)(\\d+):([0-5]?\\d)(?:[.:](\\d{1,3}))?")

fun parseLyricTime(text: String): Long? {
    val match = lyricTime.matchEntire(text.trim()) ?: return null
    val minutes = match.groupValues[2].toLongOrNull() ?: return null
    val remainder = match.groupValues[3].toLong() * 1000 + match.groupValues[4].padEnd(3, '0').toLong()
    if (minutes > (Long.MAX_VALUE - remainder) / 60_000) return null
    val time = minutes * 60_000 + remainder
    return if (match.groupValues[1].isEmpty()) time else -time
}

fun formatLyricTime(timeMs: Long): String {
    val sign = if (timeMs < 0) "-" else ""
    val absolute = if (timeMs < 0) -(timeMs.coerceAtLeast(-Long.MAX_VALUE)) else timeMs
    return String.format(Locale.ROOT, "%s%02d:%02d.%03d", sign, absolute / 60_000, absolute / 1000 % 60, absolute % 1000)
}

private fun addTime(time: Long, delta: Long): Long = try {
    Math.addExact(time, delta)
} catch (_: ArithmeticException) {
    if (delta < 0) Long.MIN_VALUE else Long.MAX_VALUE
}
