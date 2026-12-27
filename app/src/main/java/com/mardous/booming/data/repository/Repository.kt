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

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.LiveData
import androidx.media3.common.MediaItem
import com.mardous.booming.R
import com.mardous.booming.core.model.filesystem.FileSystemQuery
import com.mardous.booming.data.SearchFilter
import com.mardous.booming.data.local.room.PlayCountEntity
import com.mardous.booming.data.local.room.PlaylistEntity
import com.mardous.booming.data.local.room.PlaylistWithSongs
import com.mardous.booming.data.local.room.SongEntity
import com.mardous.booming.data.model.Album
import com.mardous.booming.data.model.Artist
import com.mardous.booming.data.model.ContentType
import com.mardous.booming.data.model.Folder
import com.mardous.booming.data.model.Genre
import com.mardous.booming.data.model.Playlist
import com.mardous.booming.data.model.ReleaseYear
import com.mardous.booming.data.model.Song
import com.mardous.booming.data.model.Suggestion
import com.mardous.booming.data.model.network.LoginParams
import com.mardous.booming.data.model.network.LoginState
import com.mardous.booming.data.model.network.ScrobblingResult
import com.mardous.booming.data.model.network.ScrobblingService
import com.mardous.booming.data.model.search.SearchQuery
import com.mardous.booming.data.remote.deezer.model.DeezerAlbum
import com.mardous.booming.data.remote.deezer.model.DeezerArtist
import com.mardous.booming.data.remote.deezer.model.DeezerTrack
import com.mardous.booming.data.remote.lastfm.model.LastFmAlbum
import com.mardous.booming.data.remote.lastfm.model.LastFmArtist
import com.mardous.booming.data.remote.musicbrainz.model.MusicBrainzRecording
import com.mardous.booming.data.remote.musicbrainz.model.MusicBrainzSearchResponse
import kotlinx.coroutines.flow.Flow
import java.io.File

const val MAX_ITEMS_PER_CHUNK = 900

interface Repository {

    suspend fun allSongs(): List<Song>
    suspend fun allAlbums(): List<Album>
    suspend fun allArtists(): List<Artist>
    suspend fun allAlbumArtists(): List<Artist>
    suspend fun allGenres(): List<Genre>
    suspend fun allYears(): List<ReleaseYear>
    suspend fun allFolders(): FileSystemQuery
    suspend fun filesInPath(path: String): FileSystemQuery
    suspend fun playlistSongs(playlistId: Long): List<SongEntity>
    suspend fun devicePlaylists(): List<Playlist>
    suspend fun devicePlaylistSongs(playlist: Playlist): List<Song>
    suspend fun devicePlaylist(playlistId: Long): Playlist
    suspend fun playlistsWithSongs(): List<PlaylistWithSongs>
    suspend fun playlistsWithSongs(sorted: Boolean): List<PlaylistWithSongs>
    suspend fun searchPlaylists(searchQuery: String): List<PlaylistWithSongs>
    suspend fun playlistWithSongs(playlistId: Long): PlaylistWithSongs
    fun playlistWithSongsObservable(playlistId: Long): LiveData<PlaylistWithSongs>
    suspend fun isSongFavorite(songId: Long): Boolean
    suspend fun favoriteSongs(): List<Song>
    fun favoriteSongsFlow(): Flow<List<Song>>
    suspend fun favoritePlaylist(): PlaylistEntity
    suspend fun checkFavoritePlaylist(): PlaylistEntity?
    suspend fun toggleFavorite(song: Song): Boolean
    suspend fun findSongsInFavorites(songs: List<Song>): List<SongEntity>
    suspend fun findSongInPlaylist(playlistId: Long, song: Song): SongEntity?
    suspend fun findSongsInPlaylist(playlistId: Long, songs: List<Song>): List<SongEntity>
    fun checkPlaylistExists(playListId: Long): LiveData<Boolean>
    suspend fun checkPlaylistExists(playlistName: String): List<PlaylistEntity>
    suspend fun checkSongExistInPlaylist(playlistEntity: PlaylistEntity, song: Song): Boolean
    suspend fun createPlaylist(playlistEntity: PlaylistEntity): Long
    suspend fun deletePlaylists(playlists: List<PlaylistEntity>)
    suspend fun renamePlaylist(playlistId: Long, name: String)
    suspend fun updatePlaylist(playlist: PlaylistEntity)
    suspend fun insertSongsInPlaylist(songs: List<SongEntity>)
    suspend fun deleteSongsInPlaylist(songs: List<SongEntity>)
    suspend fun deleteSong(songId: Long): Song
    suspend fun deleteSongs(songs: List<Song>)
    fun updatePlaylistsContainingIds(songIds: List<Long>)
    suspend fun deleteMissingContent()
    suspend fun albumById(albumId: Long): Album
    suspend fun albumByIdAsync(albumId: Long): Album
    suspend fun similarAlbums(album: Album): List<Album>
    fun artistById(artistId: Long): Artist
    fun albumArtistByName(name: String): Artist
    suspend fun similarAlbumArtists(artist: Artist): List<Artist>
    suspend fun songById(songId: Long): Song
    suspend fun songIgnoringLibraryFilters(songId: Long): Song
    suspend fun albumSongsIgnoringLibraryFilters(albumId: Long): List<Song>
    suspend fun songsByGenre(genreId: Long): List<Song>
    fun songByGenre(genreId: Long): Song
    suspend fun genreBySong(song: Song): Genre
    suspend fun yearById(year: Int): ReleaseYear
    suspend fun songsByYear(year: Int): List<Song>
    suspend fun folderByPath(path: String): Folder
    suspend fun songsByUri(uri: Uri): List<Song>
    suspend fun songsByMediaItems(mediaItems: List<MediaItem>, ignoreBlacklist: Boolean): Pair<List<Song>, List<MediaItem>>
    suspend fun songByMediaItem(mediaItem: MediaItem?, ignoreBlacklist: Boolean): Song
    suspend fun songsByFolder(folderPath: String, includeSubfolders: Boolean): List<Song>
    suspend fun songByFilePath(path: String, ignoreBlacklist: Boolean): Song
    suspend fun homeSuggestions(): List<Suggestion>
    suspend fun recentSongs(): List<Song>
    suspend fun topArtists(): List<Artist>
    suspend fun recentArtists(): List<Artist>
    suspend fun topAlbums(): List<Album>
    suspend fun recentAlbums(): List<Album>
    suspend fun playCountSongs(): List<Song>
    fun playCountSongsFlow(): Flow<List<Song>>
    suspend fun playCountSongIds(limit: Int): List<Long>
    suspend fun findSongsInPlayCount(songs: List<Song>): List<PlayCountEntity>
    suspend fun findSongInPlayCount(songId: Long): PlayCountEntity?
    suspend fun insertOrIncrementPlayCount(song: Song, timePlayed: Long)
    suspend fun insertOrIncrementSkipCount(song: Song)
    suspend fun resetPlayCount(song: Song): PlayCountEntity
    suspend fun clearPlayCount()
    suspend fun upsertSongInHistory(currentSong: Song)
    suspend fun deleteSongInHistory(songId: Long)
    suspend fun clearSongHistory()
    suspend fun historySongs(): List<Song>
    fun historySongsFlow(): Flow<List<Song>>
    suspend fun historySongIds(limit: Int): List<Long>
    suspend fun notRecentlyPlayedSongs(): List<Song>
    suspend fun initializeBlacklist()
    suspend fun search(query: SearchQuery, filter: SearchFilter?): List<Any>
    suspend fun searchSongs(query: String): List<Song>
    fun getLoginState(service: ScrobblingService): Flow<LoginState>
    suspend fun loginToService(service: ScrobblingService, params: LoginParams)
    suspend fun logoutFromService(service: ScrobblingService)
    suspend fun scrobble(service: ScrobblingService, song: Song, timestamp: Long): ScrobblingResult
    suspend fun updateNowPlaying(service: ScrobblingService, song: Song): ScrobblingResult
    suspend fun deezerTrack(artist: String, title: String): DeezerTrack?
    suspend fun deezerArtist(name: String, limit: Int, index: Int): DeezerArtist?
    suspend fun deezerAlbum(artist: String, name: String): DeezerAlbum?
    suspend fun musicBrainzRecording(title: String, artist: String): MusicBrainzSearchResponse?
    suspend fun musicBrainzRecordingDetails(id: String): MusicBrainzRecording?
    suspend fun artistInfo(name: String, lang: String?, cache: String?): LastFmArtist?
    suspend fun albumInfo(artist: String, album: String, lang: String?): LastFmAlbum?
}

class RealRepository(
    private val context: Context,
    private val songRepository: SongRepository,
    private val albumRepository: AlbumRepository,
    private val artistRepository: ArtistRepository,
    private val genreRepository: GenreRepository,
    private val smartRepository: SmartRepository,
    private val specialRepository: SpecialRepository,
    private val playlistRepository: PlaylistRepository,
    private val searchRepository: SearchRepository,
    private val networkRepository: NetworkRepository
) : Repository {

    override suspend fun allSongs(): List<Song> = songRepository.songs()

    override suspend fun allAlbums(): List<Album> = albumRepository.albums()

    override suspend fun allArtists(): List<Artist> = artistRepository.artists()

    override suspend fun allAlbumArtists(): List<Artist> = artistRepository.albumArtists()

    override suspend fun allGenres(): List<Genre> = genreRepository.genres()

    override suspend fun allYears(): List<ReleaseYear> = specialRepository.releaseYears()

    override suspend fun allFolders(): FileSystemQuery = specialRepository.musicFolders()

    override suspend fun filesInPath(path: String): FileSystemQuery = specialRepository.musicFilesInPath(path)

    override suspend fun playlistSongs(playlistId: Long): List<SongEntity> =
        playlistRepository.playlistSongs(playlistId)

    override suspend fun devicePlaylists(): List<Playlist> =
        playlistRepository.devicePlaylists()

    override suspend fun devicePlaylistSongs(playlist: Playlist): List<Song> =
        playlistRepository.devicePlaylistSongs(playlist.id)

    override suspend fun devicePlaylist(playlistId: Long): Playlist =
        playlistRepository.devicePlaylist(playlistId)

    override suspend fun playlistsWithSongs(): List<PlaylistWithSongs> =
        playlistRepository.playlistsWithSongs()

    override suspend fun playlistsWithSongs(sorted: Boolean): List<PlaylistWithSongs> =
        playlistRepository.playlistsWithSongs(sorted)

    override suspend fun searchPlaylists(searchQuery: String): List<PlaylistWithSongs> =
        playlistRepository.searchPlaylists(searchQuery)

    override suspend fun playlistWithSongs(playlistId: Long): PlaylistWithSongs =
        playlistRepository.playlistWithSongs(playlistId)

    override fun playlistWithSongsObservable(playlistId: Long): LiveData<PlaylistWithSongs> =
        playlistRepository.playlistWithSongsObservable(playlistId)

    override suspend fun isSongFavorite(songId: Long): Boolean =
        playlistRepository.isSongFavorite(songId)

    override suspend fun favoriteSongs(): List<Song> =
        playlistRepository.favoriteSongs()

    override fun favoriteSongsFlow(): Flow<List<Song>> =
        playlistRepository.favoriteSongsFlow()

    override suspend fun favoritePlaylist(): PlaylistEntity =
        playlistRepository.favoritePlaylist()

    override suspend fun checkFavoritePlaylist(): PlaylistEntity? =
        playlistRepository.checkFavoritePlaylist()

    override suspend fun toggleFavorite(song: Song): Boolean =
        playlistRepository.toggleFavorite(song)

    override suspend fun findSongsInFavorites(songs: List<Song>): List<SongEntity> =
        playlistRepository.findSongsInFavorites(songs)

    override suspend fun findSongInPlaylist(playlistId: Long, song: Song): SongEntity? =
        playlistRepository.findSongInPlaylist(playlistId, song)

    override suspend fun findSongsInPlaylist(playlistId: Long, songs: List<Song>): List<SongEntity> =
        playlistRepository.findSongsInPlaylist(playlistId, songs)

    override fun checkPlaylistExists(playListId: Long): LiveData<Boolean> =
        playlistRepository.checkPlaylistExists(playListId)

    override suspend fun checkPlaylistExists(playlistName: String): List<PlaylistEntity> =
        playlistRepository.checkPlaylistExists(playlistName)

    override suspend fun checkSongExistInPlaylist(
        playlistEntity: PlaylistEntity,
        song: Song
    ): Boolean =
        playlistRepository.checkSongExistInPlaylist(playlistEntity, song)

    override suspend fun createPlaylist(playlistEntity: PlaylistEntity): Long =
        playlistRepository.createPlaylist(playlistEntity)

    override suspend fun deletePlaylists(playlists: List<PlaylistEntity>) =
        playlistRepository.deletePlaylists(playlists)

    override suspend fun renamePlaylist(playlistId: Long, name: String) =
        playlistRepository.renamePlaylistEntity(playlistId, name)

    override suspend fun updatePlaylist(playlist: PlaylistEntity) =
        playlistRepository.updatePlaylist(playlist)

    override suspend fun insertSongsInPlaylist(songs: List<SongEntity>) =
        playlistRepository.insertSongs(songs)

    override suspend fun deleteSongsInPlaylist(songs: List<SongEntity>) =
        playlistRepository.deleteSongsFromPlaylist(songs)

    override suspend fun deleteSong(songId: Long): Song {
        val song = songRepository.song(songId)
        if (song != Song.emptySong) {
            playlistRepository.deleteSongFromAllPlaylists(songId)
            smartRepository.deleteSongInHistory(songId)
            smartRepository.deleteSongInPlayCount(songId)
        }
        return song
    }

    override suspend fun deleteSongs(songs: List<Song>) {
        val deletableIds = songs.filterNot { it == Song.emptySong }.map { it.id }
        if (deletableIds.isEmpty()) return

        playlistRepository.deleteSongsFromAllPlaylists(deletableIds)
        smartRepository.deleteSongsInHistory(deletableIds)
        smartRepository.deleteSongsInPlayCount(deletableIds)
    }

    override fun updatePlaylistsContainingIds(songIds: List<Long>) =
        playlistRepository.updatePlaylistsContainingIds(songIds)

    override suspend fun deleteMissingContent() {
        // Clean up playlists
        val playlists = playlistRepository.playlistsWithSongs()
        playlists.forEach { playlistWithSongs ->
            val missingSongs = playlistWithSongs.songs.filterNot {
                File(it.data).exists()
            }
            playlistRepository.deleteSongsFromPlaylist(missingSongs)
        }
    }

    override suspend fun albumById(albumId: Long): Album = albumRepository.album(albumId)

    override suspend fun albumByIdAsync(albumId: Long): Album = albumRepository.album(albumId)

    override suspend fun similarAlbums(album: Album): List<Album> =
        albumRepository.similarAlbums(album)

    override fun artistById(artistId: Long): Artist = artistRepository.artist(artistId)

    override fun albumArtistByName(name: String): Artist = artistRepository.albumArtist(name)

    override suspend fun similarAlbumArtists(artist: Artist): List<Artist> =
        artistRepository.similarAlbumArtists(artist)

    override suspend fun songById(songId: Long): Song = songRepository.song(songId)

    override suspend fun songIgnoringLibraryFilters(songId: Long): Song =
        songRepository.songIgnoringLibraryFilters(songId)

    override suspend fun albumSongsIgnoringLibraryFilters(albumId: Long): List<Song> =
        albumRepository.albumSongsIgnoringLibraryFilters(albumId)

    override suspend fun songsByGenre(genreId: Long): List<Song> = genreRepository.songs(genreId)

    override fun songByGenre(genreId: Long): Song = genreRepository.song(genreId)

    override suspend fun genreBySong(song: Song): Genre = genreRepository.genre(song)

    override suspend fun yearById(year: Int): ReleaseYear = specialRepository.releaseYear(year)

    override suspend fun songsByYear(year: Int): List<Song> = specialRepository.songsByYear(year, null)

    override suspend fun folderByPath(path: String): Folder = specialRepository.folderByPath(path)

    override suspend fun songsByUri(uri: Uri): List<Song> = songRepository.songsByUri(uri)

    override suspend fun songsByMediaItems(
        mediaItems: List<MediaItem>,
        ignoreBlacklist: Boolean
    ): Pair<List<Song>, List<MediaItem>> = songRepository.songsByMediaItems(mediaItems, ignoreBlacklist)

    override suspend fun songByMediaItem(mediaItem: MediaItem?, ignoreBlacklist: Boolean): Song =
        songRepository.songByMediaItem(mediaItem, ignoreBlacklist)

    override suspend fun songsByFolder(folderPath: String, includeSubfolders: Boolean) =
        specialRepository.songsByFolder(folderPath, includeSubfolders)

    override suspend fun songByFilePath(path: String, ignoreBlacklist: Boolean) =
        songRepository.songByFilePath(path, ignoreBlacklist)

    override suspend fun homeSuggestions(): List<Suggestion> {
        val suggestions = mutableListOf<Suggestion?>()

        chooseSuggestionContent(
            content1 = ContentType.Favorites to favoriteSongs(),
            content2 = ContentType.TopTracks to playCountSongs(),
            distinctKey = { it.id },
            limit = Suggestion.FOR_YOU_MAX_ITEMS
        )?.let { (chosenType, items) ->
            if (items.size >= Suggestion.FOR_YOU_MIN_ITEMS) {
                suggestions.add(
                    createSuggestion(
                        type = chosenType,
                        items = items,
                        titleRes = R.string.home_for_you_title,
                        subtitles = listOf(
                            R.string.home_for_you_subtitle,
                            R.string.home_for_you_subtitle_2,
                            R.string.home_for_you_subtitle_3
                        )
                    )
                )
            }
        }

        chooseSuggestionContent(
            content1 = ContentType.TopAlbums to topAlbums(),
            content2 = ContentType.RecentAlbums to recentAlbums(),
            distinctKey = { it.id },
            limit = Suggestion.TOP_CONTENT_MAX_ITEMS
        )?.let { (chosenType, items) ->
            suggestions.add(
                createSuggestion(
                    type = chosenType,
                    items = items,
                    titleRes = R.string.home_albums_title,
                    subtitles = listOf(
                        R.string.home_albums_subtitle,
                        R.string.home_albums_subtitle_2,
                        R.string.home_albums_subtitle_3
                    )
                )
            )
        }

        chooseSuggestionContent(
            content1 = ContentType.TopArtists to topArtists(),
            content2 = ContentType.RecentArtists to recentArtists(),
            distinctKey = { it.id },
            limit = Suggestion.TOP_CONTENT_MAX_ITEMS
        )?.let { (chosenType, items) ->
            suggestions.add(
                createSuggestion(
                    type = chosenType,
                    items = items,
                    titleRes = R.string.home_artists_title,
                    subtitles = listOf(
                        R.string.home_artists_subtitle,
                        R.string.home_artists_subtitle_2,
                        R.string.home_artists_subtitle_3
                    )
                )
            )
        }

        val forgotten = notRecentlyPlayedSongs().take(Suggestion.REDISCOVER_MAX_ITEMS)
        if (forgotten.isNotEmpty()) {
            suggestions.add(
                createSuggestion(
                    type = ContentType.NotRecentlyPlayed,
                    items = forgotten,
                    titleRes = R.string.home_forgotten_tracks_title,
                    subtitles = listOf(
                        R.string.home_forgotten_tracks_subtitle,
                        R.string.home_forgotten_tracks_subtitle_2,
                        R.string.home_forgotten_tracks_subtitle_3
                    )
                )
            )
        }

        return suggestions.filterNotNull()
    }

    private fun <T> chooseSuggestionContent(
        content1: Pair<ContentType, List<T>>,
        content2: Pair<ContentType, List<T>>,
        distinctKey: (T) -> Long,
        limit: Int
    ): Pair<ContentType, List<T>>? {
        val list1 = content1.second
        val list2 = content2.second

        if (list1.isEmpty() && list2.isEmpty()) return null
        if (list1.isEmpty()) return content2.first to list2.take(limit)
        if (list2.isEmpty()) return content1.first to list1.take(limit)

        val chosenType = if (list2.size > list1.size) content2.first else content1.first
        val mergedList = (list1 + list2).distinctBy(distinctKey).take(limit)

        return chosenType to mergedList
    }

    private fun <T : Any> createSuggestion(
        type: ContentType,
        items: List<T>,
        @StringRes titleRes: Int,
        subtitles: List<Int>
    ): Suggestion {
        return Suggestion(
            type = type,
            items = items,
            titleRes = titleRes,
            subtitleRes = subtitles.random()
        )
    }

    override suspend fun recentSongs(): List<Song> = smartRepository.recentSongs()

    override suspend fun topArtists(): List<Artist> = smartRepository.topAlbumArtists()

    override suspend fun recentArtists(): List<Artist> = smartRepository.recentAlbumArtists()

    override suspend fun topAlbums(): List<Album> = smartRepository.topAlbums()

    override suspend fun recentAlbums(): List<Album> = smartRepository.recentAlbums()

    override suspend fun playCountSongs(): List<Song> = smartRepository.playCountSongs()

    override fun playCountSongsFlow(): Flow<List<Song>> = smartRepository.playCountSongsFlow()

    override suspend fun playCountSongIds(limit: Int): List<Long> =
        smartRepository.playCountSongIds(limit)

    override suspend fun findSongsInPlayCount(songs: List<Song>): List<PlayCountEntity> =
        smartRepository.findSongsInPlayCount(songs)

    override suspend fun findSongInPlayCount(songId: Long): PlayCountEntity? =
        smartRepository.findSongInPlayCount(songId)

    override suspend fun insertOrIncrementPlayCount(song: Song, timePlayed: Long) =
        smartRepository.insetOrIncrementPlayCount(song, timePlayed)

    override suspend fun insertOrIncrementSkipCount(song: Song) =
        smartRepository.insetOrIncrementSkipCount(song)

    override suspend fun resetPlayCount(song: Song) = smartRepository.resetPlayCount(song)

    override suspend fun clearPlayCount() = smartRepository.clearPlayCount()

    override suspend fun upsertSongInHistory(currentSong: Song) =
        smartRepository.upsertSongInHistory(currentSong)

    override suspend fun deleteSongInHistory(songId: Long) =
        smartRepository.deleteSongInHistory(songId)

    override suspend fun clearSongHistory() =
        smartRepository.clearSongHistory()

    override suspend fun historySongs(): List<Song> =
        smartRepository.historySongs()

    override fun historySongsFlow(): Flow<List<Song>> =
        smartRepository.historySongsFlow()

    override suspend fun historySongIds(limit: Int): List<Long> =
        smartRepository.historySongIds(limit)

    override suspend fun notRecentlyPlayedSongs(): List<Song> =
        smartRepository.notRecentlyPlayedSongs()

    override suspend fun initializeBlacklist() {
        songRepository.initializeBlacklist()
    }

    override suspend fun search(query: SearchQuery, filter: SearchFilter?): List<Any> =
        searchRepository.searchAll(context, query, filter)

    override suspend fun searchSongs(query: String): List<Song> = songRepository.songs(query)

    override fun getLoginState(service: ScrobblingService): Flow<LoginState> =
        networkRepository.getLoginState(service)

    override suspend fun loginToService(service: ScrobblingService, params: LoginParams) =
        networkRepository.loginToService(service, params)

    override suspend fun logoutFromService(service: ScrobblingService) =
        networkRepository.logoutFromService(service)

    override suspend fun scrobble(service: ScrobblingService, song: Song, timestamp: Long): ScrobblingResult =
        networkRepository.scrobble(service, song, timestamp)

    override suspend fun updateNowPlaying(service: ScrobblingService, song: Song): ScrobblingResult =
        networkRepository.updateNowPlaying(service, song)

    override suspend fun deezerTrack(artist: String, title: String) =
        networkRepository.deezerTrack(artist, title)

    override suspend fun deezerArtist(name: String, limit: Int, index: Int) =
        networkRepository.deezerArtist(name, limit, index)

    override suspend fun deezerAlbum(artist: String, name: String) =
        networkRepository.deezerAlbum(artist, name)

    override suspend fun musicBrainzRecording(title: String, artist: String) =
        networkRepository.musicBrainzRecording(title, artist)

    override suspend fun musicBrainzRecordingDetails(id: String) =
        networkRepository.musicBrainzRecordingDetails(id)

    override suspend fun artistInfo(name: String, lang: String?, cache: String?) =
        networkRepository.artistInfo(name, lang, cache)

    override suspend fun albumInfo(artist: String, album: String, lang: String?) =
        networkRepository.albumInfo(artist, album, lang)
}