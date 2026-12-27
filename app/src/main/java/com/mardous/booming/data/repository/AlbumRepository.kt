/*
 * Copyright (c) 2024 Christians Martínez Alvarado
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.mardous.booming.data.repository

import android.provider.MediaStore
import android.provider.MediaStore.Audio.AudioColumns
import com.mardous.booming.core.sort.AlbumSortMode
import com.mardous.booming.core.sort.SongSortMode
import com.mardous.booming.data.model.Album
import com.mardous.booming.data.model.Artist
import com.mardous.booming.data.model.Song
import com.mardous.booming.util.Preferences

interface AlbumRepository {
    fun album(albumId: Long): Album
    // Album songs without the library filters (minimum duration,
    // whitelist/blacklist): for callers that already hold the
    // album (e.g. the tag editor's pre-edit cover snapshot),
    // filtered-out album-mates must not come back missing.
    fun albumSongsIgnoringLibraryFilters(albumId: Long): List<Song>
    fun albums(): List<Album>
    fun albums(query: String): List<Album>
    fun similarAlbums(album: Album): List<Album>
}

class RealAlbumRepository(private val songRepository: RealSongRepository) : AlbumRepository {

    override fun album(albumId: Long): Album {
        return getAlbumFromSongs(albumId, albumSongs(albumId, false))
    }

    override fun albumSongsIgnoringLibraryFilters(albumId: Long): List<Song> {
        return albumSongs(albumId, ignoreLibrarySettings = true)
    }

    private fun albumSongs(
        albumId: Long,
        ignoreLibrarySettings: Boolean
    ): List<Song> {
        val cursor = songRepository.makeSongCursor(
            selection = AudioColumns.ALBUM_ID + "=?",
            selectionValues = arrayOf(albumId.toString()),
            sortOrder = DEFAULT_SORT_ORDER,
            ignoreLibrarySettings = ignoreLibrarySettings
        )
        return with(SongSortMode.AlbumSongs) {
            songRepository.songs(cursor).sorted()
        }
    }

    override fun albums(query: String): List<Album> {
        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                selection = "(${AudioColumns.ALBUM} LIKE ? OR ${AudioColumns.ALBUM_ARTIST} LIKE ?)",
                selectionValues = arrayOf("%$query%", "%$query"),
                sortOrder = DEFAULT_SORT_ORDER
            )
        )
        return splitIntoAlbums(
            with(SongSortMode.AlbumSongs) {
                songs.sorted()
            }
        )
    }

    override fun albums(): List<Album> {
        val songs = songRepository.songs(
            songRepository.makeSongCursor(null, null, DEFAULT_SORT_ORDER)
        )
        val minSongCount = Preferences.minimumSongCountForAlbum
        return splitIntoAlbums(songs).filter {
            it.songCount >= minSongCount
        }
    }

    override fun similarAlbums(album: Album): List<Album> {
        val songCursor = if (!album.albumArtistName.isNullOrEmpty()) {
            songRepository.makeSongCursor(
                "${AudioColumns.ALBUM_ARTIST} = ? AND ${AudioColumns.ALBUM_ID} != ?",
                arrayOf(album.albumArtistName, album.id.toString()),
                DEFAULT_SORT_ORDER
            )
        } else {
            songRepository.makeSongCursor(
                "${AudioColumns.ARTIST_ID} = ? AND ${AudioColumns.ALBUM_ID} != ?",
                arrayOf(album.artistId.toString(), album.id.toString()),
                DEFAULT_SORT_ORDER
            )
        }
        val minSongCount = Preferences.minimumSongCountForAlbum
        val songs = songRepository.songs(songCursor)
        return splitIntoAlbums(songs, sortMode = AlbumSortMode.SimilarAlbums).filter {
            it.songCount >= minSongCount
        }
    }

    fun splitIntoAlbums(
        songs: List<Song>,
        sorted: Boolean = true,
        sortMode: AlbumSortMode = AlbumSortMode.AllAlbums
    ): List<Album> {
        val grouped = songs.groupBy { it.albumId }
            .map { getAlbumFromSongs(it.key, it.value) }
        if (!sorted) return grouped
        return with(sortMode) { grouped.sorted() }
    }

    private fun getAlbumFromSongs(id: Long, songs: List<Song>): Album {
        var artistName: String? = null
        var albumArtistName: String? = null
        var minYear = Int.MAX_VALUE
        var minTrackNumber = Int.MAX_VALUE
        var firstSongIndex = 0

        songs.forEachIndexed { index, song ->
            if (artistName == null) {
                artistName = song.artistName
            }

            if (albumArtistName == null && song.albumArtistName != null) {
                albumArtistName = song.albumArtistName
            }

            if (song.year in 1..<minYear) {
                minYear = song.year
            }

            if (song.trackNumber > -1 && song.trackNumber < minTrackNumber) {
                minTrackNumber = song.trackNumber
                firstSongIndex = index
            }
        }

        return Album(
            id = id,
            artistName = artistName ?: Artist.UNKNOWN,
            albumArtistName = albumArtistName,
            year = if (minYear == Int.MAX_VALUE) 0 else minYear,
            firstSongIndex = firstSongIndex.coerceAtLeast(0),
            songs = songs
        )
    }

    companion object {
        const val DEFAULT_SORT_ORDER = "${MediaStore.Audio.Albums.ALBUM}, ${MediaStore.Audio.Media.DEFAULT_SORT_ORDER}"
    }
}