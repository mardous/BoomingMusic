package com.mardous.booming.data.local.lyrics.lrc

import com.mardous.booming.data.model.lyrics.LyricsActor
import com.mardous.booming.data.model.lyrics.SyncedLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcLyricsParserTest {

    private val parser = LrcLyricsParser()

    private fun parse(lrc: String, trackLength: Long = 60_000L): SyncedLyrics =
        requireNotNull(parser.parse(lrc, trackLength, 0L, false)) { "Parser returned null" }

    @Test
    fun `actor prefix is detected with and without space`() {
        val lyrics = parse(
            """
            [00:01.00]v1:Hello, it's me
            [00:02.00]v1: Hello, it's me
            """.trimIndent()
        )

        val glued = lyrics.lines[0]
        assertEquals(LyricsActor.Voice1, glued.actor)
        assertEquals("Hello, it's me", glued.content.content)

        val spaced = lyrics.lines[1]
        assertEquals(LyricsActor.Voice1, spaced.actor)
        assertEquals("Hello, it's me", spaced.content.content)
    }

    @Test
    fun `actor prefix tolerates spaces around the colon`() {
        val lyrics = parse("[00:01.00]v1   :   Hello")

        assertEquals(LyricsActor.Voice1, lyrics.lines.single().actor)
        assertEquals("Hello", lyrics.lines.single().content.content)
    }

    @Test
    fun `actor detection is case insensitive for every known actor`() {
        val expected = listOf(
            "v1" to LyricsActor.Voice1,
            "V1" to LyricsActor.Voice1,
            "v2" to LyricsActor.Voice2,
            "V2" to LyricsActor.Voice2,
            "v3" to LyricsActor.Group,
            "V3" to LyricsActor.Group,
            "D" to LyricsActor.Duet,
            "d" to LyricsActor.Duet,
            "M" to LyricsActor.Male,
            "m" to LyricsActor.Male,
            "F" to LyricsActor.Female,
            "f" to LyricsActor.Female
        )

        val lrc = expected.mapIndexed { index, (prefix, _) ->
            val seconds = (index + 1).toString().padStart(2, '0')
            "[00:$seconds.00]$prefix: line $prefix"
        }.joinToString("\n")

        val lines = parse(lrc, trackLength = 120_000L).lines

        assertEquals(expected.map { it.second }, lines.map { it.actor })
        lines.forEachIndexed { index, line ->
            assertEquals("line ${expected[index].first}", line.content.content)
        }
    }

    @Test
    fun `text without colon is not treated as an actor`() {
        val lyrics = parse("[00:01.00]v1 Hello")

        assertNull(lyrics.lines.single().actor)
        assertEquals("v1 Hello", lyrics.lines.single().content.content)
    }

    @Test
    fun `unknown voice prefix is stripped without resolving an actor`() {
        val lyrics = parse("[00:01.00]v9:Hola")

        assertNull(lyrics.lines.single().actor)
        assertEquals("Hola", lyrics.lines.single().content.content)
    }

    @Test
    fun `word synced line strips the actor prefix and propagates the actor to words`() {
        val raw = "[00:01.00]v2:<00:01.00>Hello <00:01.50>world"
        val line = parse(raw).lines.single()

        assertEquals(LyricsActor.Voice2, line.actor)
        assertEquals("Hello world", line.content.content)
        assertEquals(2, line.content.syllables.size)
        assertTrue(line.content.syllables.all { it.actor == LyricsActor.Voice2 })
        assertEquals(raw, line.content.rawContent)
    }

    @Test
    fun `background words use the background variant of the actor`() {
        val lyrics = parse("[00:01.00]v1:<00:01.00>Hello [bg:<00:01.50>ooh]")
        val line = lyrics.lines.single()

        assertEquals(LyricsActor.Voice1, line.actor)
        assertEquals("Hello", line.content.content)
        assertEquals("ooh", line.content.backgroundContent)

        val backgroundWord = line.content.syllables.single { it.isBackground }
        assertEquals(LyricsActor.Voice1Background, backgroundWord.actor)
    }

    @Test
    fun `background words without a singer prefix stay in the background`() {
        val lrc = "[00:01.000]Hello [bg:<00:01.50>ooh]"

        val line = parse(lrc).lines.single()

        assertEquals("Hello", line.content.content)
        assertEquals("ooh", line.content.backgroundContent)
        assertTrue(line.content.hasBackgroundSyllables)
        assertTrue(line.content.backgroundSyllables.all { it.isBackground })
    }

    @Test
    fun `plain background text is kept without word timing`() {
        val lrc = """
            [00:01.000]Hello
            [bg:ooh]
        """.trimIndent()

        val line = parse(lrc).lines.single()

        assertEquals("Hello", line.content.content)
        assertEquals("ooh", line.content.backgroundContent)
    }

    @Test
    fun `translation inherits the main actor and strips its own prefix`() {
        val lyrics = parse(
            """
            [00:01.00]v1:Hello
            [00:01.00]v2:Hola
            """.trimIndent()
        )
        val line = lyrics.lines.single()

        assertEquals(LyricsActor.Voice1, line.actor)
        assertEquals("Hello", line.content.content)
        assertEquals("Hola", line.translation?.content)
    }

    @Test
    fun `word synced translation becomes the main content and keeps its actor`() {
        val lyrics = parse(
            """
            [00:01.00]Hello
            [00:01.00]v1:<00:01.00>Hola
            """.trimIndent()
        )
        val line = lyrics.lines.single()

        assertEquals(LyricsActor.Voice1, line.actor)
        assertEquals("Hola", line.content.content)
        assertEquals("Hello", line.translation?.content)
    }

    @Test
    fun `multiple timestamps share the actor and stripped content`() {
        val lines = parse("[00:01.00][00:05.00]V2:Hello").lines

        assertEquals(2, lines.size)
        assertTrue(lines.all { it.actor == LyricsActor.Voice2 })
        assertTrue(lines.all { it.content.content == "Hello" })
    }

    @Test
    fun `actor prefixes are not rendered in plain lyrics`() {
        val plain = parser.parseAsPlain(
            """
            [ti:Hello]
            [00:01.00]v1:Hello, it's me
            [00:02.00]V2: World
            d:Direct line
            """.trimIndent()
        )

        assertEquals("Hello, it's me\nWorld\nDirect line", plain)
    }

    @Test
    fun `lines without actor prefixes are left untouched`() {
        val lyrics = parse(
            """
            [00:01.00]Just a normal line
            [00:02.00]Another one
            """.trimIndent()
        )

        assertTrue(lyrics.lines.all { it.actor == null })
        assertEquals(
            listOf("Just a normal line", "Another one"),
            lyrics.lines.map { it.content.content }
        )
        assertFalse(lyrics.lines.any { it.content.content.contains(":") })
    }
}
