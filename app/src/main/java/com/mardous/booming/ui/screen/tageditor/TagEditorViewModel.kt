package com.mardous.booming.ui.screen.tageditor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import com.kyant.taglib.Picture
import com.mardous.booming.coil.CustomArtistImageManager
import com.mardous.booming.core.MediaEventBus
import com.mardous.booming.core.model.MediaEvent
import com.mardous.booming.data.local.EditTarget
import com.mardous.booming.data.local.MetadataReader
import com.mardous.booming.data.local.MetadataWriter
import com.mardous.booming.data.model.Artist
import com.mardous.booming.data.model.Song
import com.mardous.booming.data.remote.musicbrainz.artworkUrl
import com.mardous.booming.data.remote.musicbrainz.model.MusicBrainzRecording
import com.mardous.booming.data.repository.Repository
import com.mardous.booming.extensions.utilities.capitalize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @author Christians M. A. (mardous)
 */
class TagEditorViewModel(
    private val repository: Repository,
    private val mediaEventBus: MediaEventBus,
    private val customArtistImageManager: CustomArtistImageManager,
    private val target: EditTarget
) : ViewModel() {

    private val ioHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Failed to read file tags", throwable)
    }

    private var artist: Artist? = null
    private val metadataWriter = MetadataWriter()

    // The user picked a new cover (or removed it) in this editor
    // session, so a successful save must drop the cached art:
    // the queue/list song objects still carry the old
    // dateModified, so their cover cache keys are unchanged and
    // Coil would keep serving the old cover everywhere.
    private var pictureChanged = false
    private var pictureDeleted = false

    private val _tagResult = MutableLiveData<TagEditorResult>()
    val tagResult: LiveData<TagEditorResult> = _tagResult

    private val _artworkResult = MutableLiveData<Picture?>()
    val artworkResult: LiveData<Picture?> = _artworkResult

    val uris get() = target.contents.map { it.uri }

    fun setPictureBitmap(pictureBitmap: Bitmap?) {
        if (pictureBitmap != null) {
            pictureChanged = true
            pictureDeleted = false
        }
        metadataWriter.picture(pictureBitmap)
    }

    fun setPictureDeleted(pictureDeleted: Boolean) {
        if (pictureDeleted) {
            pictureChanged = true
        }
        this.pictureDeleted = pictureDeleted
        metadataWriter.pictureDeleted(pictureDeleted)
    }

    fun write(context: Context, propertyMap: Map<String, String?>) = liveData(Dispatchers.IO) {
        emit(SaveTagsResult(isLoading = true, isSuccess = false))
        // Capture the pre-edit songs (old dateModified) before
        // writing, so their exact disk cache keys can be evicted
        // afterwards. Only the edited song/album entries are
        // dropped; every other cover stays cached.
        // A picked picture only writes when the target has
        // artwork (MetadataWriter.createPicture); a deletion
        // writes either way. Skip snapshot/eviction/event for
        // a pick that cannot write anything.
        val pictureWillWrite = pictureChanged &&
            (target.artworkId > -1L || pictureDeleted)
        val oldCoverSongs = if (pictureWillWrite) {
            captureCoverCacheSongs()
        } else {
            emptyList()
        }
        val result = runCatching {
            metadataWriter.propertyMap(propertyMap)
            metadataWriter.write(context, target)
        }
        if (result.isSuccess) {
            val writeResult = result.getOrThrow()
            // Key cover eviction/event off the songs whose cover
            // actually changed, not the fully-successful ids: a
            // property-write or media-scan failure for the same
            // file does not undo the embedded cover change, and
            // gating on successIds left the old art cached and
            // on screen for exactly those files.
            val coverChangedIds = writeResult.coverChangedIds.toSet()
            if (pictureWillWrite && coverChangedIds.isNotEmpty()) {
                // Evict before posting the event, so every
                // screen that reloads on it (player cover,
                // mini player, lists) reads the new art from
                // the file instead of the stale cache entry
                // keyed by the old dateModified. Only the
                // edited song/album entries are removed, so
                // unrelated covers do not reload or flash.
                // Title-only saves skip this entirely.
                // Eviction must never block the events or
                // the save result below: on failure the event
                // still goes out with the cover-changed ids
                // and the target album as a fallback.
                val (affectedSongIds, editedAlbumIds) = runCatching {
                    evictEditedCoverCache(
                        context = context,
                        oldSongs = oldCoverSongs,
                        coverChangedIds = coverChangedIds
                    )
                }.onFailure {
                    Log.e(TAG, "Failed to evict cover cache", it)
                }.getOrElse {
                    coverChangedIds to
                        setOfNotNull(target.artworkId.takeIf { it > -1L })
                }
                pictureChanged = false
                pictureDeleted = false
                mediaEventBus.postCoverArtChanged(
                    songIds = affectedSongIds,
                    albumIds = editedAlbumIds
                )
            }
            if (writeResult.successIds.isNotEmpty() ||
                coverChangedIds.isNotEmpty()
            ) {
                mediaEventBus.postEvent(MediaEvent.MediaContentChanged)
            }
            if (writeResult.successIds.isNotEmpty()) {
                repository.updatePlaylistsContainingIds(writeResult.successIds)
            }
            emit(
                SaveTagsResult(
                    isLoading = false,
                    isSuccess = writeResult.isSuccess
                )
            )
        } else {
            emit(SaveTagsResult(isLoading = false, isSuccess = false))
        }

    }

    /**
     * Pre-edit snapshot for [evictEditedCoverCache]: the edited
     * songs with their old dateModified, plus every song of
     * the affected album(s). Album-mates matter because a
     * song/album edit rewrites the MediaStore album art they
     * may display, and because the album cover cache key is
     * built from the album's first song, which may not itself
     * be an edited song (artist target). The target artwork
     * album is captured directly, so an edited-song snapshot
     * failure does not lose its disk keys. Both queries ignore
     * the library filters: the edited songs are already held,
     * and a minimum-duration / whitelist / blacklist filter
     * must not drop them (or their album-mates) from the
     * snapshot and leave their stale covers cached.
     */
    private suspend fun captureCoverCacheSongs(): List<Song> {
        val editedSongs = target.contents.mapNotNull { content ->
            try {
                repository.songIgnoringLibraryFilters(content.id)
                    .takeIf { it.id == content.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to snapshot song ${content.id}", e)
                null
            }
        }
        val albumIds = buildSet {
            addAll(editedSongs.map { it.albumId }.filter { it > -1L })
            if (target.artworkId > -1L) add(target.artworkId)
        }
        val albumSongs = albumIds.flatMap { albumId ->
            try {
                repository.albumSongsIgnoringLibraryFilters(albumId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to snapshot album $albumId", e)
                emptyList()
            }
        }
        return (editedSongs + albumSongs).distinctBy { it.id }
    }

    /**
     * Drops only the edited song/album cover entries from the
     * memory and disk caches. Memory keys are matched by
     * pattern (any size/transformation variant, any stale
     * dateModified); disk keys have no enumeration API, so the
     * exact keys [com.mardous.booming.coil.store.AudioCoverKeyer]
     * and the player produce are rebuilt from the pre-edit
     * snapshot, for both folder-art preference values.
     *
     * Returns the affected song ids (cover-changed songs plus,
     * when the album art was rewritten, their album-mates) and
     * the edited album ids, for the cover-changed event.
     */
    private fun evictEditedCoverCache(
        context: Context,
        oldSongs: List<Song>,
        coverChangedIds: Set<Long>
    ): Pair<Set<Long>, Set<Long>> {
        if (coverChangedIds.isEmpty()) return emptySet<Long>() to emptySet()
        val editedSongs = oldSongs.filter { it.id in coverChangedIds }
        val editedAlbumIds = buildSet {
            addAll(editedSongs.map { it.albumId }.filter { it > -1L })
            if (target.artworkId > -1L) add(target.artworkId)
        }
        // Album-mates' own song covers are only affected by a
        // song/album edit (rewritten MediaStore album art);
        // for other targets only the edited songs are. Album
        // cover disk candidates below still use every
        // album-mate, since that key is built from the
        // album's first song.
        val albumArtRewritten =
            target.type == EditTarget.Type.Song ||
                target.type == EditTarget.Type.Album
        val affectedSongs = oldSongs.filter {
            it.id in coverChangedIds ||
                (albumArtRewritten && it.albumId in editedAlbumIds)
        }
        // Include cover-changed ids the snapshot missed, so the
        // event still names them even without their disk keys.
        val affectedSongIds = coverChangedIds +
            affectedSongs.map { it.id }.toSet()
        val imageLoader = SingletonImageLoader.get(context)
        imageLoader.memoryCache?.let { memoryCache ->
            memoryCache.keys
                .filter { key ->
                    isEditedCoverKey(
                        key = key.key,
                        affectedSongIds = affectedSongIds,
                        editedAlbumIds = editedAlbumIds,
                        affectedSongs = affectedSongs
                    )
                }
                .forEach { memoryCache.remove(it) }
        }
        val diskKeys = mutableSetOf<String>()
        for (song in affectedSongs) {
            for (folderArt in listOf(false, true)) {
                diskKeys += audioCoverKey(
                    isAlbum = false,
                    albumId = song.albumId,
                    song = song,
                    folderArt = folderArt
                )
            }
        }
        // The album cover key is built from the album's first
        // song, which may not be an edited/affected song;
        // candidates from every album-mate cover it, and
        // removing keys that were never cached is harmless.
        val albumCandidateSongs = oldSongs.filter {
            it.albumId in editedAlbumIds
        }
        for (song in albumCandidateSongs) {
            for (folderArt in listOf(false, true)) {
                diskKeys += audioCoverKey(
                    isAlbum = true,
                    albumId = song.albumId,
                    song = song,
                    folderArt = folderArt
                )
                if (target.artworkId > -1L &&
                    target.artworkId != song.albumId
                ) {
                    diskKeys += audioCoverKey(
                        isAlbum = true,
                        albumId = target.artworkId,
                        song = song,
                        folderArt = folderArt
                    )
                }
            }
        }
        for (albumId in editedAlbumIds) {
            // Composite covers load the album art by Uri; that
            // Uri is their disk key.
            diskKeys +=
                "content://media/external/audio/albumart/$albumId"
        }
        for (song in affectedSongs) {
            // Player cover and blur layer share this key.
            // Album-mates included: their player cover can be
            // showing the rewritten album art too.
            diskKeys += "nowplaying:song:${song.id}:${song.rawDateModified}"
        }
        for (songId in affectedSongIds) {
            diskKeys += "nowplaying:song:$songId"
        }
        diskKeys.forEach { imageLoader.diskCache?.remove(it) }
        return affectedSongIds to editedAlbumIds
    }

    private fun isEditedCoverKey(
        key: String,
        affectedSongIds: Set<Long>,
        editedAlbumIds: Set<Long>,
        affectedSongs: List<Song>
    ): Boolean {
        return when {
            key.startsWith("nowplaying:song:") ->
                key.removePrefix("nowplaying:song:")
                    .substringBefore(':')
                    .toLongOrNull()
                    ?.let { it in affectedSongIds } == true
            key.startsWith("album::") ->
                key.substringAfter("albumId=", "")
                    .substringBefore('|')
                    .toLongOrNull()
                    ?.let { it in editedAlbumIds } == true
            // Inner composite source for playlist/genre/year
            // covers, keyed by album id.
            key.startsWith("playlist-preview::id=") ->
                key.removePrefix("playlist-preview::id=")
                    .substringBefore('|')
                    .toLongOrNull()
                    ?.let { it in editedAlbumIds } == true
            // Artist tile falling back to this album's art.
            key.startsWith("artist::") -> editedAlbumIds.any {
                key.contains(
                    "|coverUri=content://media/external/audio/" +
                        "albumart/$it|"
                )
            }
            key.startsWith("song::") ->
                affectedSongs.any { song ->
                    key.contains("|uri=${song.uri}|path=${song.data}|")
                } || target.contents.any { content ->
                    // Fallback if the pre-edit snapshot failed
                    // for this song: uri/path are still known.
                    content.id in affectedSongIds && key.contains(
                        "|uri=${content.uri}|path=${content.path}|"
                    )
                }
            else -> false
        }
    }

    private fun audioCoverKey(
        isAlbum: Boolean,
        albumId: Long,
        song: Song,
        folderArt: Boolean
    ): String {
        return buildString {
            append(if (isAlbum) "album::" else "song::")
            append("albumId=").append(albumId)
            append("|uri=").append(song.uri.toString())
            append("|path=").append(song.data)
            append("|folderArt=").append(folderArt)
            append("|lastModified=").append(song.rawDateModified)
        }
    }

    fun loadContent() = viewModelScope.launch(Dispatchers.IO + ioHandler) {
        if (target.hasContent) {
            val metadataReader = MetadataReader(target.first.uri, target.hasArtwork)
            if (metadataReader.hasMetadata) {
                val newValue = TagEditorResult(
                    title = metadataReader.first(MetadataReader.TITLE),
                    album = metadataReader.first(MetadataReader.ALBUM),
                    artist = metadataReader.merge(MetadataReader.ARTIST),
                    albumArtist = metadataReader.first(MetadataReader.ALBUM_ARTIST),
                    composer = metadataReader.merge(MetadataReader.COMPOSER),
                    conductor = metadataReader.merge(MetadataReader.PRODUCER),
                    publisher = metadataReader.merge(MetadataReader.COPYRIGHT),
                    genre = metadataReader.merge(MetadataReader.GENRE),
                    year = metadataReader.first(MetadataReader.YEAR),
                    trackNumber = metadataReader.value(MetadataReader.TRACK_NUMBER),
                    trackTotal = metadataReader.value(MetadataReader.TRACK_TOTAL),
                    discNumber = metadataReader.value(MetadataReader.DISC_NUMBER),
                    discTotal = metadataReader.value(MetadataReader.DISC_TOTAL),
                    lyrics = metadataReader.value(MetadataReader.LYRICS),
                    lyricist = metadataReader.merge(MetadataReader.LYRICIST),
                    arranger = metadataReader.merge(MetadataReader.ARRANGER),
                    comment = metadataReader.value(MetadataReader.COMMENT)
                )
                _tagResult.postValue(newValue)
            }
            _artworkResult.postValue(metadataReader.frontCover())
        }
    }

    fun loadArtwork() = viewModelScope.launch(Dispatchers.IO + ioHandler) {
        if (target.hasArtwork) {
            val metadataReader = MetadataReader(target.first.uri, readPictures = true)
            val picture = metadataReader.frontCover()
            if (picture != null) {
                _artworkResult.postValue(picture)
            }
        }
    }

    fun setArtistImage(uri: Uri) = liveData(Dispatchers.IO) {
        val artist = fetchArtist()
        if (artist != Artist.empty) {
            emit(customArtistImageManager.setCustomImage(artist, uri))
        } else {
            emit(false)
        }
    }

    fun resetArtistImage() = liveData(Dispatchers.IO) {
        val artist = fetchArtist()
        if (artist != Artist.empty) {
            emit(customArtistImageManager.removeCustomImage(artist))
        } else {
            emit(false)
        }
    }

    fun getAlbumInfo(artistName: String, albumName: String) = liveData(Dispatchers.IO) {
        emit(repository.deezerAlbum(artistName, albumName))
    }

    fun getTrackInfo(artistName: String, title: String) = liveData(Dispatchers.IO) {
        emit(repository.deezerTrack(artistName, title))
    }

    fun fetchMusicBrainzTags(title: String, artist: String) = liveData(Dispatchers.IO) {
        emit(repository.musicBrainzRecording(title, artist))
    }

    fun fetchMusicBrainzRecordingDetails(recording: MusicBrainzRecording) = liveData(Dispatchers.IO) {
        val details = repository.musicBrainzRecordingDetails(recording.id)
        emit(mapRecordingToTags(details ?: recording))
    }

    private suspend fun mapRecordingToTags(recording: MusicBrainzRecording) = withContext(Dispatchers.Default) {
        val title = recording.title
        val artist = recording.artistCredit.joinToString("; ") { it.name }

        val firstRelease = recording.releases.firstOrNull()
        val genres = recording.genres.ifEmpty { firstRelease?.genres.orEmpty() }
            .map { it.name.capitalize() }
            .distinct()
            .take(5)
            .joinToString("; ")

        val composers = mutableListOf<String>()
        val lyricists = mutableListOf<String>()

        recording.relations.forEach { rel ->
            if (rel.targetType == "artist") {
                when (rel.type) {
                    "composer" -> rel.artist?.name?.let { composers.add(it) }
                    "lyricist" -> rel.artist?.name?.let { lyricists.add(it) }
                }
            } else if (rel.targetType == "work") {
                rel.work?.relations?.forEach { workRel ->
                    if (workRel.targetType == "artist") {
                        when (workRel.type) {
                            "composer" -> workRel.artist?.name?.let { composers.add(it) }
                            "lyricist" -> workRel.artist?.name?.let { lyricists.add(it) }
                        }
                    }
                }
            }
        }

        var album: String? = null
        var albumArtist: String? = null
        var year: String? = null
        var trackTotal: String? = null
        var discNumber: String? = null
        var discTotal: String? = null
        var trackNumber: String? = null

        if (firstRelease != null) {
            album = firstRelease.title
            albumArtist = firstRelease.artistCredit.joinToString("; ") { it.name }

            val date = firstRelease.date ?: recording.firstReleaseDate
            if (!date.isNullOrBlank()) {
                year = date.split("-").firstOrNull()
            }

            val firstMedia = firstRelease.media.firstOrNull()
            if (firstMedia != null) {
                discNumber = firstMedia.position?.toString()
                discTotal = firstRelease.media.size.toString()
                trackNumber = firstMedia.tracks.firstOrNull()?.number
                trackTotal = firstMedia.trackCount?.toString()
            }
        }

        firstRelease?.artworkUrl to TagEditorResult(
            title = title,
            album = album,
            artist = artist,
            albumArtist = if (!albumArtist.isNullOrBlank()) albumArtist else null,
            composer = if (composers.isNotEmpty()) composers.distinct().joinToString("; ") else null,
            genre = genres.ifBlank { null },
            year = year,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            discNumber = discNumber,
            discTotal = discTotal,
            lyricist = if (lyricists.isNotEmpty()) lyricists.distinct().joinToString("; ") else null,
            comment = if (!recording.disambiguation.isNullOrBlank()) recording.disambiguation else null
        )
    }

    fun requestArtist(): LiveData<Artist> = liveData(Dispatchers.IO) {
        val artist = fetchArtist()
        if (artist != Artist.empty) {
            emit(artist)
        }
    }

    private fun fetchArtist(): Artist {
        if (artist == null) {
            artist = if (target.type == EditTarget.Type.AlbumArtist) {
                repository.albumArtistByName(target.name)
            } else {
                repository.artistById(target.id)
            }
        }
        return artist!!
    }

    companion object {
        val TAG: String = TagEditorViewModel::class.java.simpleName
    }
}