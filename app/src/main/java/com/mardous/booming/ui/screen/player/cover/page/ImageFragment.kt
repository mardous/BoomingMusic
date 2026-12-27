package com.mardous.booming.ui.screen.player.cover.page

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.os.BundleCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMarginsRelative
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import coil3.dispose
import coil3.request.Disposable
import coil3.request.crossfade
import coil3.toBitmap
import com.google.android.material.card.MaterialCardView
import com.google.android.material.imageview.ShapeableImageView
import com.mardous.booming.R
import com.mardous.booming.coil.songImage
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.model.theme.NowPlayingScreen
import com.mardous.booming.core.palette.PaletteProcessor
import com.mardous.booming.data.model.Song
import com.mardous.booming.extensions.EXTRA_SONG
import com.mardous.booming.extensions.requestView
import com.mardous.booming.extensions.resources.setCornerRadius
import com.mardous.booming.extensions.withArgs
import com.mardous.booming.util.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ImageFragment : Fragment() {

    private var isColorReady = false
    private lateinit var color: PaletteColor
    private lateinit var song: Song
    private var colorReceiver: ColorReceiver? = null
    private var request = 0

    // Cover load generation: a palette computed for a superseded
    // load (cover edited in place, song refreshed) must not
    // overwrite the new cover's palette.
    private var coverLoadGeneration = 0

    private var disposable: Disposable? = null
    private var albumCover: ImageView? = null

    private val nowPlayingScreen: NowPlayingScreen
        get() = Preferences.nowPlayingScreen

    private fun getLayoutWithPlayerTheme(): Int {
        if (nowPlayingScreen.supportsCarouselEffect) {
            if (Preferences.isCarouselEffect) {
                return R.layout.fragment_album_cover_carousel
            }
        }
        return nowPlayingScreen.albumCoverLayoutRes
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        song = BundleCompat.getParcelable(requireArguments(), EXTRA_SONG, Song::class.java)!!
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(getLayoutWithPlayerTheme(), container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        albumCover = view.findViewById(R.id.player_image)
        setupImageStyle()
        loadAlbumCover()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        albumCover?.dispose()
        colorReceiver = null
    }

    private fun setupImageStyle() {
        if (!nowPlayingScreen.supportsCustomCornerRadius)
            return

        val cornerRadius = Preferences.getNowPlayingImageCornerRadius(requireContext())
        when (val image = albumCover) {
            is ShapeableImageView -> image.setCornerRadius(cornerRadius.toFloat())
            else -> {
                val card = requestView { it.findViewById<View>(R.id.player_image_card) }
                if (card is MaterialCardView) {
                    card.setCornerRadius(cornerRadius.toFloat())
                }
            }
        }

        if (nowPlayingScreen.supportsSmallImage && Preferences.isSmallImage) {
            val carouselCard = requestView { it.findViewById<View>(R.id.player_image_card) }
            if (carouselCard == null) {
                albumCover?.let { image ->
                    image.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                        updateMarginsRelative(start = marginStart * 2, end = marginEnd * 2)
                    }
                }
            }
        }
    }

    private fun loadAlbumCover() {
        disposable?.dispose()
        val generation = ++coverLoadGeneration
        disposable = albumCover?.songImage(song) {
            crossfade(false)
            // Date in the key: a cover edited in place (same
            // song id) must not hit the old art in memory.
            // Data/volume in the key too: the same id and date
            // on another volume/path is a different file, and
            // id+date alone served the previous file's art.
            // Empty data/volume falls back to id+date.
            memoryCacheKey(
                "nowplaying:song:${song.id}:" +
                    "${song.volumeName.orEmpty()}:${song.data}:" +
                    "${song.rawDateModified}"
            )
            listener(
                onError = { request, result ->
                    if (generation == coverLoadGeneration) {
                        context?.let {
                            setPalette(PaletteColor.errorColor(it))
                        }
                    }
                },
                onSuccess = { request, result ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        val color = withContext(Dispatchers.Default) {
                            context?.let { fragmentCtx ->
                                PaletteProcessor.getPaletteColor(fragmentCtx, result.image.toBitmap())
                            }
                        }
                        if (isActive && color != null &&
                            generation == coverLoadGeneration
                        ) {
                            setPalette(color)
                        }
                    }
                }
            )
        }
    }

    private fun setPalette(color: PaletteColor) {
        this.color = color
        isColorReady = true
        if (colorReceiver != null) {
            colorReceiver!!.onColorReady(color, request)
            colorReceiver = null
        }
    }

    /**
     * Metadata for this page's song changed in place: reload the
     * cover and palette instead of keeping the old art until the
     * page is recreated. Identity is id + data + volume (this
     * page's own check, like the pager's): a same-id entry from
     * another volume/path is a different file. An empty
     * data/volume on one side cannot rule the entry out, unless
     * both became known at once — then the art was loaded by
     * bare id on the default volume and may be another file's.
     */
    fun refreshSong(newSong: Song) {
        if (!::song.isInitialized) return
        val oldVolume = song.volumeName.orEmpty()
        val newVolume = newSong.volumeName.orEmpty()
        val identityChanged = song.id != newSong.id ||
            (song.data.isNotEmpty() && newSong.data.isNotEmpty() &&
                song.data != newSong.data) ||
            (oldVolume.isNotEmpty() && newVolume.isNotEmpty() &&
                oldVolume != newVolume) ||
            (song.data.isEmpty() && newSong.data.isNotEmpty() &&
                oldVolume.isEmpty() && newVolume.isNotEmpty())
        if (!identityChanged &&
            song.albumId == newSong.albumId &&
            song.rawDateModified == newSong.rawDateModified &&
            song.title == newSong.title
        ) {
            // Same file, possibly with data/volume now known:
            // adopt it so later identity checks and cache keys
            // use the fuller identity, without reloading art
            // that was already loaded for this file.
            song = newSong
            return
        }
        song = newSong
        isColorReady = false
        if (albumCover != null) {
            loadAlbumCover()
        }
    }

    /**
     * Cover art changed in place (tag editor) while this page's
     * song object is unchanged: reload cover and palette from
     * the file. The caller clears the image caches first, so
     * this does not just re-read the stale cached art. A page
     * without a view yet loads fresh in onViewCreated.
     */
    fun forceRefreshCover() {
        if (!::song.isInitialized) return
        isColorReady = false
        if (albumCover != null) {
            loadAlbumCover()
        }
    }

    fun receivePalette(paletteReceiver: ColorReceiver, request: Int) {
        if (isColorReady) {
            paletteReceiver.onColorReady(color, request)
        } else {
            this.colorReceiver = paletteReceiver
            this.request = request
        }
    }

    interface ColorReceiver {
        fun onColorReady(color: PaletteColor, request: Int)
    }

    companion object {
        fun newInstance(song: Song) = ImageFragment().withArgs {
            putParcelable(EXTRA_SONG, song)
        }
    }
}