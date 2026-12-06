package com.mardous.booming.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePathsTest {

    private val primaryRoot = "/storage/emulated/0"

    @Test
    fun `primary storage path is split into volume and relative path`() {
        val result = StoragePaths.splitVolume(
            "$primaryRoot/Music/Album/song.flac",
            primaryRoot
        )

        assertEquals(VolumePath("primary", "Music/Album/song.flac"), result)
    }

    @Test
    fun `primary volume root resolves to an empty relative path`() {
        assertEquals(
            VolumePath("primary", ""),
            StoragePaths.splitVolume(primaryRoot, primaryRoot)
        )
    }

    @Test
    fun `removable storage path keeps its uuid as volume id`() {
        assertEquals(
            VolumePath("1234-ABCD", "Music/song.mp3"),
            StoragePaths.splitVolume("/storage/1234-ABCD/Music/song.mp3", primaryRoot)
        )
    }

    @Test
    fun `trailing separators are ignored`() {
        assertEquals(
            VolumePath("primary", "Music"),
            StoragePaths.splitVolume("$primaryRoot/Music/", primaryRoot)
        )
    }

    @Test
    fun `app private paths are not resolvable through saf`() {
        assertNull(StoragePaths.splitVolume("/data/user/0/app/files/song.mp3", primaryRoot))
    }

    @Test
    fun `prefix matching respects path segments`() {
        assertTrue(StoragePaths.startsWithPath("Music/Rock/song.mp3", "Music"))
        assertTrue(StoragePaths.startsWithPath("Music", "Music"))
        assertTrue(StoragePaths.startsWithPath("Music/Rock", "music"))
        assertFalse(StoragePaths.startsWithPath("Music2/Rock", "Music"))
        assertFalse(StoragePaths.startsWithPath("Music", "Music/Rock"))
        assertTrue(StoragePaths.startsWithPath("Anything", ""))
    }

    @Test
    fun `ancestor check includes the same path`() {
        assertTrue(StoragePaths.isAncestorPath("Music", "Music"))
        assertTrue(StoragePaths.isAncestorPath("Music", "Music/Rock"))
        assertFalse(StoragePaths.isAncestorPath("Music/Rock", "Music"))
    }

    @Test
    fun `document id is built for volume roots and regular trees`() {
        assertEquals("primary:Music/song.mp3", StoragePaths.buildDocumentId("primary:Music", "song.mp3"))
        assertEquals("primary:Music", StoragePaths.buildDocumentId("primary:Music", ""))
        assertEquals("primary:Music", StoragePaths.buildDocumentId("primary:", "/Music"))
        assertEquals("primary:", StoragePaths.buildDocumentId("primary:", ""))
        assertEquals("1234-ABCD:Music/song.mp3", StoragePaths.buildDocumentId("1234-ABCD:Music", "/song.mp3"))
    }
}
