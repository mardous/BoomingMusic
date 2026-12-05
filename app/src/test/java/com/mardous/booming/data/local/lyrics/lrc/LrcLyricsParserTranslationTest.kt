package com.mardous.booming.data.local.lyrics.lrc

import com.mardous.booming.data.local.lyrics.LyricsInfo
import com.mardous.booming.data.model.lyrics.LyricsActor
import com.mardous.booming.data.model.lyrics.SyncedLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LrcLyricsParserTranslationTest {

    private val parser = LrcLyricsParser()

    private fun parse(lrc: String, trackLength: Long = 120_000L): SyncedLyrics =
        requireNotNull(parser.parse(lrc, trackLength, 0L, false)) { "Parser returned null" }

    private fun encode(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    @Test
    fun `x-translation is attached to the line with the same timestamp`() {
        val lrc = """
            [x-translation:5538:SXQncyB0aGUgd2Vla2VuZA==]
            [00:05.538]Llegó el weekend
        """.trimIndent()

        // First line starts after MIN_OFFSET_TIME, so an empty intro line is added at 0.
        val line = parse(lrc).lines.last()

        assertEquals(5538L, line.start)
        assertEquals("Llegó el weekend", line.content.content)
        assertEquals("It's the weekend", line.translation?.content)
        assertNull(line.translation?.backgroundContent)
        assertTrue(line.translation?.syllables?.isEmpty() == true)
    }

    @Test
    fun `x-translation does not create an extra lyric line`() {
        val lines = parse(
            """
            [x-translation:1000:${encode("One")}]
            [00:01.000]Hola
            """.trimIndent()
        ).lines

        assertEquals(1, lines.size)
        assertEquals("Hola", lines.single().content.content)
    }

    @Test
    fun `multiple x-translations are attached to their matching lines`() {
        val lrc = """
            [x-translation:1000:${encode("One")}]
            [x-translation:2000:${encode("Two")}]
            [00:01.000]Uno
            [00:02.000]Dos
            [00:03.000]Tres
        """.trimIndent()

        val translations = parse(lrc).lines.map { it.translation?.content }

        assertEquals(listOf("One", "Two", null), translations)
    }

    @Test
    fun `x-translation decodes utf-8 content`() {
        val expected = "Canción 🎵 con ñ y tildes"
        val lrc = """
            [x-translation:1000:${encode(expected)}]
            [00:01.000]Song
        """.trimIndent()

        assertEquals(expected, parse(lrc).lines.single().translation?.content)
    }

    @Test
    fun `x-translation uses rounded timestamps`() {
        // 64.742 seconds must become 64742 ms, not 64741 ms due to float truncation.
        val lrc = """
            [x-translation:64742:${encode("I woke up wanting to see you")}]
            [01:04.742]Amanecí con ganas de verte
        """.trimIndent()

        // First line starts after MIN_OFFSET_TIME, so an empty intro line is added at 0.
        val line = parse(lrc).lines.last()

        assertEquals(64742L, line.start)
        assertEquals("I woke up wanting to see you", line.translation?.content)
    }

    @Test
    fun `x-translation without a matching line is ignored`() {
        val lrc = """
            [x-translation:5000:${encode("Orphan")}]
            [00:01.000]Hola
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertNull(line.translation)
        assertEquals("Hola", line.content.content)
    }

    @Test
    fun `invalid base64 in x-translation is ignored`() {
        val lrc = """
            [x-translation:1000:%%%not-base64%%%]
            [00:01.000]Hola
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertNull(line.translation)
        assertEquals("Hola", line.content.content)
    }

    @Test
    fun `malformed x-translation header is ignored`() {
        val lrc = """
            [x-translation:not-a-number:${encode("Hidden")}]
            [00:01.000]Hola
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertNull(line.translation)
        assertEquals("Hola", line.content.content)
    }

    @Test
    fun `x-translation tag is case insensitive`() {
        val lrc = """
            [X-Translation:1000:${encode("One")}]
            [00:01.000]Uno
        """.trimIndent()

        assertEquals("One", parse(lrc).lines.single().translation?.content)
    }

    @Test
    fun `external supplements take precedence over inline translations`() {
        val lrc = """
            [x-translation:1000:${encode("External")}]
            [00:01.000]Hello
            [00:01.000]Hola
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertEquals("Hello", line.content.content)
        assertEquals("External", line.translation?.content)
    }

    @Test
    fun `inline and external translations coexist in the same file`() {
        val lrc = """
            [00:01.000]Hello
            [00:01.000]Hola
            [x-translation:2000:${encode("Bonjour")}]
            [00:02.000]Good morning
            [x-translated:3000:External]
            [00:03.000]Bye
            [00:03.000]Adiós
            [x-romanized:4000:konnichiwa]
            [00:04.000]こんにちは
            [00:04.000]Hello
        """.trimIndent()

        val lines = parse(lrc).lines

        assertEquals(4, lines.size)
        assertEquals(
            listOf("Hello", "Good morning", "Bye", "こんにちは"),
            lines.map { it.content.content }
        )
        // Inline only, external only, external overriding inline, inline + external romanization.
        assertEquals(
            listOf("Hola", "Bonjour", "External", "Hello"),
            lines.map { it.translation?.content }
        )
        assertEquals("konnichiwa", lines[3].transliteration?.content)
    }

    @Test
    fun `x-translation is attached to word synced lines and keeps the actor`() {
        val lrc = """
            [x-translation:1000:${encode("Hello")}]
            [00:01.000]v1:<00:01.000>Hola
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertEquals(LyricsActor.Voice1, line.actor)
        assertEquals("Hola", line.content.content)
        assertEquals("Hello", line.translation?.content)
    }

    @Test
    fun `plain lyrics ignore x-translation headers`() {
        val plain = parser.parseAsPlain(
            """
            [x-translation:1000:${encode("Hidden")}]
            [00:01.000]Hola
            """.trimIndent()
        )

        assertEquals("Hola", plain)
    }

    @Test
    fun `x-translation headers do not affect lyrics info`() {
        val info = parser.getInfo(
            """
            [x-translation:1000:${encode("Hidden")}]
            [00:01.000]Hola
            """.trimIndent()
        )

        assertEquals(LyricsInfo.Valid(actuallySynced = true), info)
    }
}
