package com.mardous.booming.data.local.lyrics.lrc

import android.util.Log
import com.mardous.booming.data.local.lyrics.LyricsInfo
import com.mardous.booming.data.local.lyrics.LyricsParser
import com.mardous.booming.data.model.lyrics.LyricsActor
import com.mardous.booming.data.model.lyrics.SyncedLyrics
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Reader
import java.util.Base64
import java.util.Locale
import kotlin.math.abs

/**
 * Parser for LRC format.
 *
 * This parser supports:
 * - Standard LRC format: `[mm:ss.xx] line content`
 * - Enhanced LRC format (Word-sync): `[mm:ss.xx] <mm:ss.xx> word <mm:ss.xx> word...`
 * - Metadata attributes: `[ar:Artist]`, `[ti:Title]`, `[offset:milliseconds]`, etc.
 * - Multiple timestamps for the same line: `[mm:ss.xx][mm:ss.yy] line content`
 * - Background vocals: `[bg:Background content]` or inline `[00:12.34] Line [bg:Background]`
 * - Translations: Identified by matching timestamps across different lines.
 * - External translations/romanizations (Mornye `.mlrc`):
 *   `[x-translated:ms:text]`, `[x-romanized:ms:text]` and their `-words` variants.
 * - Legacy Base64 supplements: `[x-translation:ms:base64]`, `[x-romaji:ms:base64]`, etc.
 */
class LrcLyricsParser : LyricsParser {

    override fun getInfo(lyrics: String): LyricsInfo {
        var hasContentLines = false
        var hasTimestampedContent = false

        for (line in lyrics.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (SUPPLEMENT_PATTERN.matchEntire(trimmed) != null) continue

            val attrResult = ATTRIBUTE_PATTERN.find(trimmed)
            if (attrResult != null) {
                val name = attrResult.groupValues[1].lowercase().trim()
                val value = attrResult.groupValues[2].lowercase().trim()

                if ((name == "instrumental" && value == "true") ||
                    (name == "type" && value == "instrumental")) {
                    return LyricsInfo.Instrumental
                }
                continue
            }

            val match = LINE_PATTERN.matchEntire(trimmed)
            if (match != null) {
                val hasContent = match.groupValues.getOrNull(2)?.isNotBlank() == true
                if (hasContent) {
                    hasContentLines = true
                    if (LINE_TIME_PATTERN.containsMatchIn(trimmed)) {
                        hasTimestampedContent = true
                        break
                    }
                }
            }
        }
        return if (hasContentLines) {
            LyricsInfo.Valid(actuallySynced = hasTimestampedContent)
        } else {
            LyricsInfo.Invalid
        }
    }

    override fun parseAsPlain(input: String): String? {
        val builder = StringBuilder()
        for (line in input.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (SUPPLEMENT_PATTERN.matchEntire(trimmed) != null) continue
            if (ATTRIBUTE_PATTERN.containsMatchIn(trimmed)) continue

            val lineMatch = LINE_PATTERN.matchEntire(trimmed)
            val text = if (lineMatch != null) {
                lineMatch.groupValues.getOrNull(2)?.trim().orEmpty()
            } else {
                trimmed
            }
            val plainText = stripWordTags(stripActorPrefix(text))
            if (plainText.isNotEmpty()) {
                builder.appendLine(plainText)
            }
        }
        val result = builder.toString().trim()
        return result.ifEmpty { null }
    }

    override fun parseAsPlain(reader: Reader): String? = null

    /**
     * Main entry point for parsing LRC content.
     * First pass: Extracts all raw lines, attributes and supplements, handling multiple
     * timestamps per line.
     * Second pass: Sorts and converts raw nodes into [SyncedLyrics], resolving overlaps,
     * durations and supplement alignment.
     */
    override fun parse(
        reader: Reader,
        trackLength: Long,
        userOffset: Long,
        ignoreBlankLines: Boolean
    ): SyncedLyrics? {
        val attributes = hashMapOf<String, String>()
        val supplements = mutableListOf<LrcSupplement>()
        val rawLines = mutableListOf<LrcNode>()
        try {
            reader.buffered().use { br ->
                while (true) {
                    val line = br.readLine() ?: break
                    if (line.isBlank()) continue

                    // Translation/romanization rows are standalone metadata:
                    // [x-translated:ms:text], [x-romanized:ms:text], ...
                    // They never become lyric lines, even when their payload is damaged.
                    val trimmedLine = line.trim()
                    if (SUPPLEMENT_PATTERN.matchEntire(trimmedLine) != null) {
                        parseSupplement(trimmedLine)?.let { supplements.add(it) }
                        continue
                    }

                    // Check for metadata attributes like [ti:Title]
                    val attrResult = ATTRIBUTE_PATTERN.find(line)
                    // Special case: Karaoke word-sync line or Background-only line
                    val karaokeMatcher = KARAOKE_LINE_PATTERN.find(line)
                    if (attrResult != null) {
                        val attr = attrResult.groupValues[1].lowercase(Locale.getDefault()).trim()
                        val value = attrResult.groupValues[2].lowercase(Locale.getDefault())
                            .trim()
                            .takeUnless { it.isEmpty() } ?: continue

                        attributes[attr] = value
                    } else if (karaokeMatcher != null && rawLines.isNotEmpty()) {
                        val lastNode = rawLines.last()
                        val matches = KARAOKE_WORD_PATTERN.findAll(karaokeMatcher.groupValues[1]).toList()
                        matches.forEachIndexed { index, match ->
                            var wordText = match.groupValues[1]
                            if (index < matches.lastIndex && !wordText.endsWith(" ")) {
                                wordText += " "
                            }
                            val startMs = (match.groupValues[2].toFloat() * 1000).toLong()
                            val endMs = (match.groupValues[3].toFloat() * 1000).toLong()

                            lastNode.addChild(
                                startMs, endMs, wordText,
                                lastNode.actor, lastNode.background
                            )
                        }
                    } else {
                        // Check for lyric lines with timestamps
                        val lineResult = LINE_PATTERN.find(line)
                        if (lineResult != null) {
                            val base = lineResult.groupValues[1].trim()
                                .takeUnless { it.isEmpty() } ?: continue
                            val text = lineResult.groupValues[2].trim()
                            val bgText = lineResult.groupValues[3]
                                .takeIf { it.isNotEmpty() }

                            var foundAny = false
                            // Extract all timestamps from the line (LRC allows multiple timestamps for one line)
                            LINE_TIME_PATTERN.findAll(base).forEach { match ->
                                val timeMs = parseTime(match)
                                if (timeMs > LrcNode.INVALID_DURATION) {
                                    rawLines.add(LrcNode(timeMs, text, bgText, line))
                                    foundAny = true
                                }
                            }

                            // Special case: Background-only line
                            if (!foundAny) {
                                val backgroundMatcher = BACKGROUND_ONLY_PATTERN.find(line)
                                if (backgroundMatcher != null && rawLines.isNotEmpty()) {
                                    val bgText = backgroundMatcher.groupValues.getOrNull(1)?.trim()
                                    if (!bgText.isNullOrEmpty()) {
                                        val lastNode = rawLines.last()
                                        if (lastNode.bgText.isNullOrEmpty()) {
                                            lastNode.rawLine = "${lastNode.rawLine}[bg:$bgText]"
                                            lastNode.bgText = bgText
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        // LRC nodes can appear out of order in the file, especially with multi-timestamp lines
        rawLines.sortBy { it.start }
        return parse(attributes, rawLines, supplements, trackLength, userOffset, ignoreBlankLines)
    }

    /**
     * Converts a list of raw [LrcNode]s into the final [SyncedLyrics] structure.
     * This method calculates durations by looking at the next line's timestamp,
     * handles translation merging for lines sharing the same start time and aligns
     * external supplements with their lines.
     */
    private fun parse(
        attributes: Map<String, String>,
        rawLines: List<LrcNode>,
        supplements: List<LrcSupplement>,
        trackLength: Long,
        userOffset: Long,
        ignoreBlankLines: Boolean
    ): SyncedLyrics? {
        val lines = mutableMapOf<Long, SyncedLyrics.Line?>()
        val length = attributes["length"]
            ?.let { parseTime(it) }
            ?.takeIf { it > LrcNode.INVALID_DURATION }
            ?: trackLength

        try {
            for ((i, entry) in rawLines.withIndex()) {
                if (entry.start > length) {
                    // This is likely due to a metadata error or a corrupted audio file,
                    // resulting in a total duration shorter than the actual duration of the lyrics.
                    // In either case, this leads to a failure. However, if it's the latter, it's
                    // still fine to continue with the current lines; this way, the user will still
                    // be able to see the lyrics for the incomplete song.
                    break
                }

                // Calculate the end time based on the next line's start time.
                // If there are multiple entries at the same start time, find the next one with a different start.
                var nextStep = 1
                var nextEntry = rawLines.getOrNull(i + nextStep)
                while (nextEntry != null && entry.start == nextEntry.start) {
                    nextEntry = rawLines.getOrNull(i + (nextStep++))
                }

                val end = nextEntry?.let { nextEntryNonNull ->
                    if (nextEntryNonNull.start >= entry.start) {
                        nextEntryNonNull.start
                    } else {
                        // Safety check for malformed files where timestamps might go backwards
                        val firstLine = lines.values.firstOrNull()
                        if (firstLine != null && firstLine.start == nextEntryNonNull.start) {
                            length
                        } else {
                            error("Malformed LRC file")
                        }
                    }
                }

                entry.end = end ?: length

                if (entry.text.isNullOrBlank()) {
                    if (!ignoreBlankLines && !lines.containsKey(entry.start)) {
                        lines[entry.start] = entry.toLine()
                    }
                } else {
                    // If a line already exists at the same timestamp, this entry could be a translation.
                    // We must check that the new entry is not exactly the same as the previous one
                    // and that the previous line does not already contain a translation; for now,
                    // we only handle one translation per line.
                    val existing = lines[entry.start]
                    if (existing != null && !existing.content.isEmpty &&
                        existing.content.rawContent != entry.rawLine && existing.translation == null
                    ) {
                        // If the new entry is word-synced, we process it.
                        addChildren(entry, existing.actor)

                        // Once words have been processed, we can check if the content is
                        // exactly the same; if so, we discard the new entry since it does not
                        // add any real value as a translation.
                        val translationContent = entry.getTextContent()
                        if (translationContent.content != existing.content.content) {
                            var newDuration = existing.duration
                            val newEnd = if (existing.end == 0L) entry.end else existing.end
                            if (newEnd != existing.end) {
                                newDuration = (newEnd - existing.start)
                            }

                            // Heuristic: if the new entry has word-sync tags and the existing one doesn't,
                            // swap them so the word-synced one is the main content.
                            if (translationContent.isWordSynced && !existing.isWordSynced) {
                                lines[entry.start] = existing.copy(
                                    end = newEnd,
                                    duration = newDuration,
                                    content = translationContent,
                                    translation = existing.content,
                                    actor = entry.actor ?: existing.actor
                                )
                            } else {
                                lines[entry.start] = existing.copy(
                                    end = newEnd,
                                    duration = newDuration,
                                    translation = translationContent
                                )
                            }
                        }
                    } else {
                        // It's a brand new line at this timestamp.
                        addChildren(entry, null)
                        lines[entry.start] = entry.toLine()
                    }
                }
            }

            val linesWithOffset = lines.values
                .filterNotNull()
                .distinctBy { it.id }
                .sortedBy { it.start }
                .toMutableList()

            applySupplements(linesWithOffset, supplements)

            if (linesWithOffset.isNotEmpty()) {
                val firstLine = linesWithOffset.first()
                if (firstLine.start > SyncedLyrics.MIN_OFFSET_TIME) {
                    linesWithOffset.add(0,
                        SyncedLyrics.Line(
                            start = 0,
                            end = firstLine.start,
                            content = SyncedLyrics.EmptyContent,
                            transliteration = null,
                            translation = null,
                            actor = firstLine.actor
                        )
                    )
                }
            }

            val lyricsOffset = attributes["offset"]?.toLongOrNull() ?: 0
            return SyncedLyrics(
                lines = linesWithOffset,
                offset = (lyricsOffset + userOffset)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    /**
     * Applies translation and romanization supplements to the closest line.
     *
     * Supplements use the line start in milliseconds as key. Some providers write
     * centisecond line times while supplements keep milliseconds, so a small
     * tolerance is allowed when looking for the target line.
     */
    private fun applySupplements(
        lines: MutableList<SyncedLyrics.Line>,
        supplements: List<LrcSupplement>
    ) {
        if (lines.isEmpty() || supplements.isEmpty()) return

        for (supplement in supplements) {
            val index = findNearestLineIndex(lines, supplement.key) ?: continue
            val line = lines[index]
            lines[index] = if (supplement.transliteration) {
                line.copy(
                    transliteration = mergeTextContent(line.transliteration, supplement)
                )
            } else {
                line.copy(
                    translation = mergeTextContent(line.translation, supplement)
                )
            }
        }
    }

    private fun findNearestLineIndex(lines: List<SyncedLyrics.Line>, key: Long): Int? {
        var low = 0
        var high = lines.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lines[mid].start < key) {
                low = mid + 1
            } else {
                high = mid
            }
        }

        var bestIndex: Int? = null
        var bestDistance = SUPPLEMENT_TIME_TOLERANCE_MS + 1
        for (candidate in intArrayOf(low - 1, low)) {
            if (candidate !in lines.indices) continue
            val distance = abs(lines[candidate].start - key)
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = candidate
            }
        }
        return bestIndex
    }

    /**
     * Merges a text supplement with a word-timed one of the same kind. Word timing
     * is kept only when it spells exactly the final text, mirroring Mornye.
     */
    private fun mergeTextContent(
        existing: SyncedLyrics.TextContent?,
        supplement: LrcSupplement
    ): SyncedLyrics.TextContent {
        val words = supplement.words.ifEmpty { existing?.syllables.orEmpty() }
        val wordsText = words.joinToString(separator = "") { it.content }
        val text = supplement.text ?: existing?.content ?: wordsText.trim()
        val syllables = if (words.isNotEmpty() && wordsText.trim() == text.trim()) {
            words
        } else {
            emptyList()
        }
        return SyncedLyrics.TextContent(
            content = text,
            backgroundContent = null,
            rawContent = null,
            syllables = syllables
        )
    }

    /**
     * Parses word-sync tags and actor prefixes within a line.
     * Example: `V1: <00:12.00>Hello <00:12.50>world`
     * Also handles background tags: `[bg:<00:13.00>ooh]`
     *
     * A timestamp between two words also closes the previous word, so explicit
     * end tags and gaps are preserved.
     */
    private fun addChildren(entry: LrcNode, actor: LyricsActor?) {
        val rawText = entry.text
        check(!rawText.isNullOrBlank())

        // Extract actor prefix if present (e.g., "M:", "F:", "V1:"), allowing
        // leading word timestamps as Mornye/Apple write them: "<t>v1:word".
        val matchResult = LINE_ACTOR_PATTERN.find(rawText)
        if (matchResult != null) {
            val leadingTags = matchResult.groupValues[1].filterNot { it.isWhitespace() }
            entry.text = leadingTags + matchResult.groupValues[3]
        }
        entry.actor = actor ?: LyricsActor.getActorFromValue(matchResult?.groupValues?.get(2))

        val text = entry.text.orEmpty()
        addWordChildren(entry, text, entry.actor)

        // Handle word-sync within background text
        entry.bgText?.let {
            addWordChildren(entry, it, entry.actor?.asBackground(true), background = true)
        }
    }

    private fun addWordChildren(
        entry: LrcNode,
        content: String,
        actor: LyricsActor?,
        background: Boolean = false
    ) {
        val matches = WORD_TIME_TAG_PATTERN.findAll(content).toList()
        if (matches.isEmpty()) return

        for ((index, match) in matches.withIndex()) {
            val start = parseTime(match)
            val textStart = match.range.last + 1
            val textEnd = matches.getOrNull(index + 1)?.range?.first ?: content.length
            val wordText = content.substring(textStart, textEnd)
            if (wordText.isBlank()) {
                // A timestamp with no text after it closes the previous word.
                entry.endLastChild(start, wordText)
            } else {
                entry.addChild(start, LrcNode.INVALID_DURATION, wordText, actor, background)
            }
        }
    }

    private fun stripActorPrefix(text: String): String {
        val match = LINE_ACTOR_PATTERN.find(text) ?: return text
        return match.groupValues[1] + match.groupValues[3]
    }

    private fun stripWordTags(text: String): String =
        WORD_TIME_TAG_PATTERN.replace(text, "").trim()

    private fun parseSupplement(line: String): LrcSupplement? {
        val match = SUPPLEMENT_PATTERN.matchEntire(line.trim()) ?: return null
        val writtenTag = match.groupValues[1].lowercase(Locale.ROOT)
        val key = match.groupValues[2].toLongOrNull() ?: return null
        val value = match.groupValues[3]

        val isTransliteration = writtenTag.contains("romaji") || writtenTag.contains("romanized")
        val isWords = writtenTag.endsWith("-words")
        val isLegacy = writtenTag in LEGACY_SUPPLEMENT_TAGS

        if (isWords) {
            val words = if (isLegacy) {
                decodeLegacySupplementWords(value)
            } else {
                decodeSupplementWords(value)
            }
            if (words.isEmpty()) return null
            return LrcSupplement(key, isTransliteration, words = words)
        }

        val text = if (isLegacy) {
            decodeBase64Text(value)
        } else {
            unescapeSupplementText(value).trim()
        }
        if (text.isNullOrBlank()) return null
        return LrcSupplement(key, isTransliteration, text = text)
    }

    private fun decodeBase64Text(encoded: String): String? {
        return try {
            val bytes = Base64.getDecoder().decode(encoded.trim())
            String(bytes, Charsets.UTF_8).trim().takeUnless { it.isBlank() }
        } catch (e: IllegalArgumentException) {
            Log.d("LrcLyricsParser", "Invalid base64 lyric supplement: $encoded", e)
            null
        }
    }

    /**
     * Legacy `[x-*-words:ms:base64]` payload: a Base64 JSON array of
     * `{text, startTimeMs, endTimeMs}` objects.
     */
    private fun decodeLegacySupplementWords(encoded: String): List<SyncedLyrics.Word> {
        return try {
            val json = String(Base64.getDecoder().decode(encoded.trim()), Charsets.UTF_8)
            val items = LEGACY_WORDS_JSON.decodeFromString<List<LegacyWordDto>>(json)
            val words = mutableListOf<TimedWord>()
            var previousStart = -1L
            for (item in items) {
                if (item.text.isBlank() ||
                    item.startTimeMs < 0 ||
                    item.endTimeMs < item.startTimeMs ||
                    item.startTimeMs < previousStart
                ) {
                    return emptyList()
                }
                previousStart = item.startTimeMs
                words.add(TimedWord(item.startTimeMs, item.endTimeMs, item.text))
            }
            toSyncedWords(words)
        } catch (e: Exception) {
            Log.d("LrcLyricsParser", "Invalid legacy word timing supplement: $encoded", e)
            emptyList()
        }
    }

    /**
     * Current `-words` payload: enhanced LRC in absolute milliseconds. A tag with
     * no word after it closes the previous word, which allows explicit ends and gaps.
     */
    private fun decodeSupplementWords(value: String): List<SyncedLyrics.Word> {
        val segments = mutableListOf<Pair<Long, StringBuilder>>()
        val leading = StringBuilder()
        var index = 0
        while (index < value.length) {
            val buffer = if (segments.isEmpty()) leading else segments.last().second
            val char = value[index]
            if (char == '\\' && index + 1 < value.length) {
                buffer.append(unescapedSupplementChar(value[index + 1]))
                index += 2
                continue
            }
            val timeMatch = if (char == '<') WORD_TIME_TAG_PATTERN.matchAt(value, index) else null
            if (timeMatch != null) {
                segments.add(parseTime(timeMatch) to StringBuilder())
                index = timeMatch.range.last + 1
                continue
            }
            buffer.append(char)
            index++
        }
        if (leading.isNotEmpty()) return emptyList()

        val words = mutableListOf<TimedWord>()
        for ((time, buffer) in segments) {
            val text = buffer.toString()
            if (text.isEmpty()) {
                val previous = words.lastOrNull() ?: return emptyList()
                if (previous.end != null || time < previous.start) return emptyList()
                previous.end = time
                continue
            }
            if (text.isBlank()) return emptyList()
            val previous = words.lastOrNull()
            if (previous != null) {
                if (previous.start > time) return emptyList()
                if (previous.end == null) previous.end = time
            }
            words.add(TimedWord(time, null, text))
        }
        return toSyncedWords(words)
    }

    private fun toSyncedWords(words: List<TimedWord>): List<SyncedLyrics.Word> {
        if (words.isEmpty()) return emptyList()

        words.first().text = words.first().text.trimStart()
        words.last().text = words.last().text.trimEnd()
        if (words.any { it.text.isEmpty() }) return emptyList()

        var nextIndex = 0
        return words.map { word ->
            val end = word.end ?: word.start
            val startIndex = nextIndex
            val endIndex = startIndex + (word.text.length - 1)
            nextIndex += word.text.length
            SyncedLyrics.Word(
                content = word.text,
                start = word.start,
                startIndex = startIndex,
                end = end,
                endIndex = endIndex,
                duration = end - word.start,
                actor = null
            )
        }
    }

    private fun unescapeSupplementText(value: String): String {
        val output = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '\\' && index + 1 < value.length) {
                output.append(unescapedSupplementChar(value[index + 1]))
                index += 2
            } else {
                output.append(char)
                index++
            }
        }
        return output.toString()
    }

    private fun unescapedSupplementChar(char: Char): String = when (char) {
        'n' -> "\n"
        '\\', '<' -> char.toString()
        else -> "\\$char"
    }

    private fun parseTime(str: String): Long {
        val result = TIME_PATTERN.find(str)
        if (result != null) {
            return parseTime(result)
        }
        return LrcNode.INVALID_DURATION
    }

    private fun parseTime(result: MatchResult): Long {
        return try {
            val minutes = result.groupValues.getOrNull(1)?.toIntOrNull()
            val seconds = result.groupValues.getOrNull(2)?.toIntOrNull()
            if (minutes != null && seconds != null) {
                val fraction = result.groupValues.getOrNull(3).orEmpty()
                val millis = when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
                minutes * 60_000L + seconds * 1_000L + millis
            } else {
                LrcNode.INVALID_DURATION
            }
        } catch (e: Exception) {
            Log.d("LrcLyricsParser", "LRC timestamp format is incorrect: ${result.value}", e)
            LrcNode.INVALID_DURATION
        }
    }

    private class TimedWord(
        val start: Long,
        var end: Long?,
        var text: String
    )

    private data class LrcSupplement(
        val key: Long,
        val transliteration: Boolean,
        val text: String? = null,
        val words: List<SyncedLyrics.Word> = emptyList()
    )

    companion object {
        private const val SUPPLEMENT_TIME_TOLERANCE_MS = 10L

        private val TIME_PATTERN = Regex("(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?")
        private val LINE_PATTERN = Regex("((?:\\[.*?])+)(.*?)(?:\\[bg:(.*?)])?$")
        private val LINE_TIME_PATTERN = Regex("\\[${TIME_PATTERN.pattern}]")
        private val WORD_TIME_TAG_PATTERN = Regex("<${TIME_PATTERN.pattern}>")
        private val LINE_ACTOR_PATTERN = Regex("^((?:<[^>]*>\\s*)*)([vV]\\d+|[dDmMfF])\\s*:\\s*(.*)")
        private val BACKGROUND_ONLY_PATTERN = Regex("^\\[bg:(.*?)]\\s*$")
        private val ATTRIBUTE_PATTERN = Regex("\\[(ti|ar|al|by|offset|length|re|ve|tool|au|la|encoder|instrumental):(.+)]", RegexOption.IGNORE_CASE)
        private val SUPPLEMENT_PATTERN = Regex(
            "^\\[x-(romanized-words|romanized|translated-words|translated|romaji-words|romaji|translation-words|translation):(\\d+):(.*)]$",
            RegexOption.IGNORE_CASE
        )
        private val KARAOKE_LINE_PATTERN = Regex("^<(.*)>$")
        private val KARAOKE_WORD_PATTERN = Regex("([^:|]+):(\\d+(?:\\.\\d+)?):(\\d+(?:\\.\\d+)?)")

        private val LEGACY_SUPPLEMENT_TAGS = setOf(
            "romaji",
            "romaji-words",
            "translation",
            "translation-words"
        )

        private val LEGACY_WORDS_JSON = Json {
            ignoreUnknownKeys = true
        }

        @Serializable
        private data class LegacyWordDto(
            val text: String,
            val startTimeMs: Long,
            val endTimeMs: Long
        )
    }
}
