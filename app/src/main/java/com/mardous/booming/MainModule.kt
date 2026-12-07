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

package com.mardous.booming

import androidx.preference.PreferenceManager
import androidx.room.Room
import com.mardous.booming.coil.CustomArtistImageManager
import com.mardous.booming.coil.CustomPlaylistImageManager
import com.mardous.booming.core.BoomingDatabase
import com.mardous.booming.core.MediaEventBus
import com.mardous.booming.core.audio.AudioOutputObserver
import com.mardous.booming.core.storage.StorageAccessManager
import com.mardous.booming.data.local.EditTarget
import com.mardous.booming.data.local.MediaStoreWriter
import com.mardous.booming.data.local.backup.BackupManager
import com.mardous.booming.data.model.Genre
import com.mardous.booming.data.remote.deezer.DeezerService
import com.mardous.booming.data.remote.github.GitHubService
import com.mardous.booming.data.remote.jsonHttpClient
import com.mardous.booming.data.remote.lastfm.LastFmService
import com.mardous.booming.data.remote.listenbrainz.ListenBrainzService
import com.mardous.booming.data.remote.lyrics.LyricsDownloadService
import com.mardous.booming.data.remote.musicbrainz.MusicBrainzService
import com.mardous.booming.data.remote.provideOkHttp
import com.mardous.booming.data.repository.AlbumRepository
import com.mardous.booming.data.repository.ArtistRepository
import com.mardous.booming.data.repository.AutoEqRepository
import com.mardous.booming.data.repository.GenreRepository
import com.mardous.booming.data.repository.LyricsRepository
import com.mardous.booming.data.repository.NetworkRepository
import com.mardous.booming.data.repository.NetworkRepositoryImpl
import com.mardous.booming.data.repository.PlaylistRepository
import com.mardous.booming.data.repository.RealAlbumRepository
import com.mardous.booming.data.repository.RealArtistRepository
import com.mardous.booming.data.repository.RealAutoEqRepository
import com.mardous.booming.data.repository.RealGenreRepository
import com.mardous.booming.data.repository.RealLyricsRepository
import com.mardous.booming.data.repository.RealPlaylistRepository
import com.mardous.booming.data.repository.RealRepository
import com.mardous.booming.data.repository.RealSearchRepository
import com.mardous.booming.data.repository.RealSmartRepository
import com.mardous.booming.data.repository.RealSongRepository
import com.mardous.booming.data.repository.RealSpecialRepository
import com.mardous.booming.data.repository.Repository
import com.mardous.booming.data.repository.SearchRepository
import com.mardous.booming.data.repository.SmartRepository
import com.mardous.booming.data.repository.SongRepository
import com.mardous.booming.data.repository.SpecialRepository
import com.mardous.booming.playback.QueueStateHolder
import com.mardous.booming.playback.SleepTimer
import com.mardous.booming.playback.equalizer.EqualizerManager
import com.mardous.booming.playback.processor.BalanceAudioProcessor
import com.mardous.booming.playback.processor.ReplayGainAudioProcessor
import com.mardous.booming.ui.screen.backup.BackupViewModel
import com.mardous.booming.ui.screen.equalizer.EqualizerViewModel
import com.mardous.booming.ui.screen.info.InfoViewModel
import com.mardous.booming.ui.screen.library.LibraryViewModel
import com.mardous.booming.ui.screen.library.albums.AlbumDetailViewModel
import com.mardous.booming.ui.screen.library.artists.ArtistDetailViewModel
import com.mardous.booming.ui.screen.library.folders.FolderDetailViewModel
import com.mardous.booming.ui.screen.library.genres.GenreDetailViewModel
import com.mardous.booming.ui.screen.library.home.HomeViewModel
import com.mardous.booming.ui.screen.library.playlists.PlaylistDetailViewModel
import com.mardous.booming.ui.screen.library.search.SearchViewModel
import com.mardous.booming.ui.screen.library.years.YearDetailViewModel
import com.mardous.booming.ui.screen.lyrics.LyricsViewModel
import com.mardous.booming.ui.screen.onboard.OnboardViewModel
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.ui.screen.sleeptimer.SleepTimerViewModel
import com.mardous.booming.ui.screen.tageditor.TagEditorViewModel
import com.mardous.booming.ui.screen.update.UpdateViewModel
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.bind
import org.koin.dsl.module

val networkModule = module {
    factory { jsonHttpClient(okHttpClient = get()) }
    factory { provideOkHttp(context = get()) }
    single { GitHubService(context = androidContext(), client = get()) }
    single { DeezerService(client = get()) }
    single { LastFmService(client = get()) }
    single { ListenBrainzService(client = get()) }
    single { MusicBrainzService(client = get()) }
    single { LyricsDownloadService(client = get()) }
    single { QueueStateHolder() }
}

private val mainModule = module {
    single {
        androidContext().contentResolver
    }
    single {
        PreferenceManager.getDefaultSharedPreferences(androidContext())
    }
    single {
        SleepTimer()
    }
    single {
        BalanceAudioProcessor()
    }
    single {
        ReplayGainAudioProcessor()
    }
    single {
        EqualizerManager(
            context = androidContext(),
            balanceProcessor = get(),
            replayGainProcessor = get(),
            eqRepository = get(),
            audioOutputObserver = get()
        )
    }
    single {
        MediaStoreWriter(contentResolver = get())
    }
    single {
        StorageAccessManager(
            context = androidContext(),
            preferences = get()
        )
    }
    single {
        CustomArtistImageManager(context = androidContext())
    }
    single {
        CustomPlaylistImageManager(context = androidContext())
    }
    single {
        AudioOutputObserver(context = androidContext())
    }
    single {
        MediaEventBus()
    }
    factory {
        BackupManager(
            context = androidContext(),
            repository = get(),
            playCountDao = get(),
            lyricsDao = get(),
            customArtistImageManager = get()
        )
    }
}

private val roomModule = module {
    single {
        Room.databaseBuilder(androidContext(), BoomingDatabase::class.java, "music_database.db")
            .addMigrations(
                BoomingDatabase.MIGRATION_1_2,
                BoomingDatabase.MIGRATION_2_3,
                BoomingDatabase.MIGRATION_3_4,
                BoomingDatabase.MIGRATION_4_5,
                BoomingDatabase.MIGRATION_5_6,
                BoomingDatabase.MIGRATION_6_7,
                BoomingDatabase.MIGRATION_7_8
            )
            .build()
    }

    factory {
        get<BoomingDatabase>().playlistDao()
    }

    factory {
        get<BoomingDatabase>().playCountDao()
    }

    factory {
        get<BoomingDatabase>().historyDao()
    }

    factory {
        get<BoomingDatabase>().queueDao()
    }

    factory {
        get<BoomingDatabase>().inclExclDao()
    }

    factory {
        get<BoomingDatabase>().lyricsDao()
    }

    factory {
        get<BoomingDatabase>().autoEqDao()
    }
}

private val dataModule = module {
    single {
        RealRepository(
            context = androidContext(),
            songRepository = get(),
            albumRepository = get(),
            artistRepository = get(),
            genreRepository = get(),
            smartRepository = get(),
            specialRepository = get(),
            playlistRepository = get(),
            searchRepository = get(),
            networkRepository = get()
        )
    } bind Repository::class

    single {
        RealSongRepository(context = get(), inclExclDao = get())
    } bind SongRepository::class

    single {
        RealAlbumRepository(songRepository = get())
    } bind AlbumRepository::class

    single {
        RealArtistRepository(songRepository = get(), albumRepository = get())
    } bind ArtistRepository::class

    single {
        RealPlaylistRepository(
            context = androidContext(),
            songRepository = get(),
            playlistDao = get()
        )
    } bind PlaylistRepository::class

    single {
        RealGenreRepository(contentResolver = get(), songRepository = get())
    } bind GenreRepository::class

    single {
        RealSearchRepository(
            albumRepository = get(),
            songRepository = get(),
            artistRepository = get(),
            playlistRepository = get(),
            genreRepository = get(),
            specialRepository = get()
        )
    } bind SearchRepository::class

    single {
        RealSmartRepository(
            context = androidContext(),
            songRepository = get(),
            albumRepository = get(),
            artistRepository = get(),
            historyDao = get(),
            playCountDao = get()
        )
    } bind SmartRepository::class

    single {
        RealSpecialRepository(songRepository = get())
    } bind SpecialRepository::class

    single {
        RealLyricsRepository(
            context = androidContext(),
            preferences = get(),
            lyricsDownloadService = get(),
            lyricsDao = get()
        )
    } bind LyricsRepository::class

    single {
        NetworkRepositoryImpl(
            context = androidContext(),
            preferences = get(),
            lastFmService = get(),
            listenBrainzService = get(),
            deezerService = get(),
            musicBrainzService = get()
        )
    } bind NetworkRepository::class

    single {
        RealAutoEqRepository(gitHubService = get(), autoEqDao = get())
    } bind AutoEqRepository::class
}

private val viewModule = module {
    viewModel {
        LibraryViewModel(repository = get(), inclExclDao = get(), customPlaylistImageManager = get())
    }

    viewModel {
        HomeViewModel(repository = get(), eventBus = get())
    }

    viewModel {
        PlayerViewModel(preferences = get(), queueStateHolder = get(), repository = get())
    }

    viewModel {
        EqualizerViewModel(
            equalizerManager = get(),
            audioOutputObserver = get(),
            mediaStoreWriter = get()
        )
    }

    viewModel {
        SleepTimerViewModel(
            application = androidApplication(),
            sleepTimer = get()
        )
    }

    viewModel { (albumId: Long) ->
        AlbumDetailViewModel(
            application = androidApplication(),
            repository = get(),
            albumId = albumId
        )
    }

    viewModel { (artistId: Long, artistName: String?) ->
        ArtistDetailViewModel(
            application = androidApplication(),
            repository = get(),
            artistId = artistId,
            artistName = artistName
        )
    }

    viewModel { (playlistId: Long) ->
        PlaylistDetailViewModel(playlistRepository = get(), playlistId = playlistId)
    }

    viewModel { (genre: Genre) ->
        GenreDetailViewModel(repository = get(), genre = genre)
    }

    viewModel { (year: Int) ->
        YearDetailViewModel(repository = get(), year = year)
    }

    viewModel { (path: String) ->
        FolderDetailViewModel(repository = get(), folderPath = path)
    }

    viewModel {
        SearchViewModel(repository = get())
    }

    viewModel { (target: EditTarget) ->
        TagEditorViewModel(
            repository = get(),
            mediaEventBus = get(),
            customArtistImageManager = get(),
            target = target
        )
    }

    viewModel {
        LyricsViewModel(application = androidApplication(), preferences = get(), repository = get())
    }

    viewModel {
        InfoViewModel(repository = get())
    }

    viewModel {
        UpdateViewModel(updateService = get())
    }

    viewModel {
        BackupViewModel(backupManager = get(), storageAccessManager = get())
    }

    viewModel {
        OnboardViewModel(backupManager = get(), storageAccessManager = get())
    }
}

val appModules = listOf(networkModule, mainModule, roomModule, dataModule, viewModule)