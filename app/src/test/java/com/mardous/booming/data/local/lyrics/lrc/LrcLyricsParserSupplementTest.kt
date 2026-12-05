package com.mardous.booming.data.local.lyrics.lrc

import com.mardous.booming.data.model.lyrics.LyricsActor
import com.mardous.booming.data.model.lyrics.SyncedLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LrcLyricsParserSupplementTest {

    private val parser = LrcLyricsParser()

    private fun parse(lrc: String, trackLength: Long = 120_000L): SyncedLyrics =
        requireNotNull(parser.parse(lrc, trackLength, 0L, false)) { "Parser returned null" }

    private fun encode(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun contentLine(lyrics: SyncedLyrics): SyncedLyrics.Line =
        lyrics.lines.last() // The first line may be the synthetic intro at 0.

    @Test
    fun `translated tag is readable text and unescapes its value`() {
        val lrc = """
            [x-translated:1000:Line ]one\nline \\two <3]
            [00:01.000]Línea
        """.trimIndent()

        val line = contentLine(parse(lrc))

        assertEquals("Línea", line.content.content)
        assertEquals("Line ]one\nline \\two <3", line.translation?.content)
        assertEquals(emptyList<SyncedLyrics.Word>(), line.translation?.syllables)
    }

    @Test
    fun `romanized tag fills the transliteration instead of the translation`() {
        val lrc = """
            [x-romanized:1000:bokura wa]
            [00:01.000]僕らは
        """.trimIndent()

        val line = contentLine(parse(lrc))

        assertEquals("bokura wa", line.transliteration?.content)
        assertNull(line.translation)
    }

    @Test
    fun `translated words preserve starts, explicit ends and gaps`() {
        val lrc = """
            [x-translated-words:1000:<00:01.00>Hel<00:01.30>lo \<you><00:01.60><00:01.80>there<00:02.009>]
            [00:01.000]Hola
        """.trimIndent()

        val translation = contentLine(parse(lrc)).translation

        assertEquals("Hello <you>there", translation?.content)
        val words = translation?.syllables.orEmpty()
        assertEquals(listOf("Hel", "lo <you>", "there"), words.map { it.content })
        assertEquals(listOf(1000L, 1300L, 1800L), words.map { it.start })
        assertEquals(listOf(1300L, 1600L, 2009L), words.map { it.end })
    }

    @Test
    fun `text and word supplements are merged for the same line`() {
        val lrc = """
            [x-translated:1000:Hello there]
            [x-translated-words:1000:<00:01.00>Hello <00:01.50>there<00:02.00>]
            [00:01.000]Hola
        """.trimIndent()

        val translation = contentLine(parse(lrc)).translation

        assertEquals("Hello there", translation?.content)
        assertEquals(2, translation?.syllables?.size)
        assertEquals("Hello there", translation?.syllables?.joinToString("") { it.content })
    }

    @Test
    fun `word supplements that do not spell the text are dropped`() {
        val lrc = """
            [x-translated:1000:Different text]
            [x-translated-words:1000:<00:01.00>Hello<00:02.00>]
            [00:01.000]Hola
        """.trimIndent()

        val translation = contentLine(parse(lrc)).translation

        assertEquals("Different text", translation?.content)
        assertTrue(translation?.syllables.isNullOrEmpty())
    }

    @Test
    fun `romanized words fill word-level transliteration`() {
        val lrc = """
            [x-romanized-words:1000:<00:01.00>bo<00:01.50>kura<00:02.00>]
            [00:01.000]僕ら
        """.trimIndent()

        val line = contentLine(parse(lrc))

        assertEquals("bokura", line.transliteration?.content)
        assertEquals(listOf("bo", "kura"), line.transliteration?.syllables?.map { it.content })
    }

    @Test
    fun `mornye mlrc example with every supplement kind is parsed`() {
        val lrc = """
            [00:12.34]僕らは
            [x-romanized:12340:bokura wa]
            [x-translated-words:12340:<00:12.34>We <00:12.60>are<00:13.00>]
            [x-translated:12340:We are]
        """.trimIndent()

        val line = contentLine(parse(lrc))

        assertEquals("僕らは", line.content.content)
        assertEquals("bokura wa", line.transliteration?.content)
        assertEquals("We are", line.translation?.content)
        assertEquals(listOf("We ", "are"), line.translation?.syllables?.map { it.content })
        assertEquals(listOf(12340L, 12600L), line.translation?.syllables?.map { it.start })
        assertEquals(listOf(12600L, 13000L), line.translation?.syllables?.map { it.end })
    }

    @Test
    fun `legacy base64 romaji and translation words are still read`() {
        val json = """[{"text":"Hi","startTimeMs":1000,"endTimeMs":1400}]"""
        val lrc = """
            [x-romaji:1000:${encode(" Reading ")}]
            [x-translation-words:1000:${encode(json)}]
            [00:01.000]Hola
        """.trimIndent()

        val line = contentLine(parse(lrc))

        assertEquals("Reading", line.transliteration?.content)
        assertEquals("Hi", line.translation?.content)
        assertEquals(listOf(1000L), line.translation?.syllables?.map { it.start })
        assertEquals(listOf(1400L), line.translation?.syllables?.map { it.end })
    }

    @Test
    fun `supplements match a line within ten milliseconds`() {
        val lrc = """
            [x-translated:5538:Hi]
            [00:05.53]Hola
        """.trimIndent()

        assertEquals("Hi", contentLine(parse(lrc)).translation?.content)
    }

    @Test
    fun `supplements too far from any line are ignored`() {
        val lrc = """
            [x-translated:5560:Hi]
            [00:05.53]Hola
        """.trimIndent()

        assertNull(contentLine(parse(lrc)).translation)
    }

    @Test
    fun `actor prefix is read after leading word timestamps`() {
        val lrc = "[00:01.000]<00:01.000>v2:Hello"

        val line = contentLine(parse(lrc))

        assertEquals(LyricsActor.Voice2, line.actor)
        assertEquals("Hello", line.content.content)
        assertEquals(listOf(1000L), line.content.syllables.map { it.start })
    }

    @Test
    fun `line word timestamps support explicit ends and gaps`() {
        val lrc = """
            [00:01.000]<00:01.00>Hello <00:01.50><00:02.00>world<00:02.50>
            [00:03.000]Next
        """.trimIndent()

        val words = parse(lrc).lines.first().content.syllables

        assertEquals(listOf("Hello ", "world"), words.map { it.content })
        assertEquals(listOf(1000L, 2000L), words.map { it.start })
        assertEquals(listOf(1500L, 2500L), words.map { it.end })
    }

    @Test
    fun `timestamps accept short seconds and colon fractions`() {
        val lrc = """
            [0:5.500]Short
            [00:12:34]Colon fraction
        """.trimIndent()

        val lines = parse(lrc).lines.filter { it.content.content.isNotEmpty() }

        assertEquals(listOf(5500L, 12340L), lines.map { it.start })
    }
}
