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

package com.mardous.booming.util

import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigation.NavigationBarView.LabelVisibility
import com.mardous.booming.R
import com.mardous.booming.core.model.CategoryInfo
import com.mardous.booming.core.model.Cutoff
import com.mardous.booming.core.model.action.FolderAction
import com.mardous.booming.core.model.action.NowPlayingAction
import com.mardous.booming.core.model.action.QueueClearingBehavior
import com.mardous.booming.core.model.action.SongClickBehavior
import com.mardous.booming.core.model.player.MetadataField
import com.mardous.booming.core.model.player.PlayerColorSchemeMode
import com.mardous.booming.core.model.player.PlayerTransition
import com.mardous.booming.core.model.player.ProgressBarStyle
import com.mardous.booming.core.model.shuffle.GroupShuffleMode
import com.mardous.booming.core.model.theme.AppTheme
import com.mardous.booming.core.model.theme.NowPlayingScreen
import com.mardous.booming.extensions.files.getCanonicalPathSafe
import com.mardous.booming.extensions.hasQ
import com.mardous.booming.extensions.hasS
import com.mardous.booming.extensions.intRes
import com.mardous.booming.extensions.utilities.calendarSingleton
import com.mardous.booming.extensions.utilities.deserialize
import com.mardous.booming.extensions.utilities.getCutoffTimeMillis
import com.mardous.booming.extensions.utilities.serialize
import com.mardous.booming.extensions.utilities.toEnum
import com.mardous.booming.ui.component.views.TopAppBarLayout
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

/**
 * @author Christians M. A. (mardous)
 */
object Preferences : KoinComponent {

    private val preferences: SharedPreferences by inject()

    fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    // Wrong-typed stored values (hand-edited backup, downgrade /
    // upgrade key reuse) must never crash-loop a getter: drop the
    // bad value and fall back to the default, like the progress
    // bar style preference already did.
    private fun safeBoolean(key: String, defaultValue: Boolean): Boolean =
        try {
            preferences.getBoolean(key, defaultValue)
        } catch (e: ClassCastException) {
            preferences.edit { remove(key) }
            defaultValue
        }

    private fun safeInt(key: String, defaultValue: Int): Int {
        val raw = preferences.all[key] ?: return defaultValue
        val value = (raw as? Number)?.toInt()
        if (value == null) {
            preferences.edit { remove(key) }
            return defaultValue
        }
        return value
    }

    private fun safeLong(key: String, defaultValue: Long): Long {
        val raw = preferences.all[key] ?: return defaultValue
        val value = (raw as? Number)?.toLong()
        if (value == null) {
            preferences.edit { remove(key) }
            return defaultValue
        }
        return value
    }

    var requestedPermissions: Set<String>
        get() = try {
            preferences.getStringSet("requested_permissions", emptySet()).orEmpty()
        } catch (e: ClassCastException) {
            preferences.edit { remove("requested_permissions") }
            emptySet()
        }
        set(value) = preferences.edit { putStringSet("requested_permissions", value) }

    fun getGeneralTheme(isBlackMode: Boolean): String {
        return if (isBlackMode) {
            GeneralTheme.BLACK
        } else {
            preferences.requireString(GENERAL_THEME, GeneralTheme.AUTO)
        }
    }

    var generalTheme: String
        get() = getGeneralTheme(blackTheme)
        set(value) = preferences.edit { putString(GENERAL_THEME, value) }

    fun getThemeMode(themeName: String) = when (themeName) {
        GeneralTheme.LIGHT -> AppTheme.Mode.Light
        GeneralTheme.DARK -> AppTheme.Mode.Dark
        GeneralTheme.BLACK -> AppTheme.Mode.Black
        else -> AppTheme.Mode.FollowSystem
    }

    fun getDayNightMode(themeName: String = generalTheme) = when (themeName) {
        GeneralTheme.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        GeneralTheme.DARK,
        GeneralTheme.BLACK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> if (hasQ()) {
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        } else {
            AppCompatDelegate.MODE_NIGHT_AUTO_BATTERY
        }
    }

    val blackTheme: Boolean
        get() = safeBoolean(BLACK_THEME, false)

    val isMaterialYouTheme: Boolean
        get() = safeBoolean(MATERIAL_YOU, hasS())

    val isCustomFont: Boolean
        get() = safeBoolean(USE_CUSTOM_FONT, true)

    val appBarMode: TopAppBarLayout.AppBarMode
        get() = when (preferences.requireString(APPBAR_MODE, AppBarMode.COMPACT)) {
            AppBarMode.COMPACT -> TopAppBarLayout.AppBarMode.SIMPLE
            AppBarMode.EXPANDED -> TopAppBarLayout.AppBarMode.COLLAPSING
            else -> TopAppBarLayout.AppBarMode.SIMPLE
        }

    var libraryCategories: List<CategoryInfo>
        get() = preferences.nullString(LIBRARY_CATEGORIES).deserialize(
            getDefaultLibraryCategoryInfos()
        )
        set(categories) = preferences.edit { putString(LIBRARY_CATEGORIES, categories.serialize()) }

    fun getDefaultLibraryCategoryInfos() =
        CategoryInfo.Category.entries.mapIndexed { index, category ->
            CategoryInfo(category, index < CategoryInfo.MAX_VISIBLE_CATEGORIES)
        }

    val isRememberLastPage: Boolean
        get() = safeBoolean(REMEMBER_LAST_PAGE, true)

    var lastPage: Int
        get() = safeInt(LAST_PAGE, 0)
        set(value) = preferences.edit { putInt(LAST_PAGE, value) }

    @LabelVisibility
    val bottomTitlesMode: Int
        get() = when (preferences.nullString(TAB_TITLES_MODE)) {
            BottomTitlesMode.SELECTED -> NavigationBarView.LABEL_VISIBILITY_SELECTED
            BottomTitlesMode.LABELED -> NavigationBarView.LABEL_VISIBILITY_LABELED
            BottomTitlesMode.UNLABELED -> NavigationBarView.LABEL_VISIBILITY_UNLABELED
            else -> NavigationBarView.LABEL_VISIBILITY_SELECTED
        }

    val holdTabToSearch: Boolean
        get() = safeBoolean(HOLD_TAB_TO_SEARCH, true)

    val ignoreArticlesWhenSorting: Boolean
        get() = safeBoolean(IGNORE_ARTICLES_WHEN_SORTING, false)

    var lockedPlaylists: Boolean
        get() = safeBoolean(LOCKED_PLAYLISTS, false)
        set(value) = preferences.edit { putBoolean(LOCKED_PLAYLISTS, value) }

    val largerHeaderImage: Boolean
        get() = safeBoolean(LARGER_HEADER_IMAGE, false)

    var horizontalArtistAlbums: Boolean
        get() = safeBoolean(HORIZONTAL_ARTIST_ALBUMS, true)
        set(value) = preferences.edit { putBoolean(HORIZONTAL_ARTIST_ALBUMS, value) }

    var compactAlbumSongView: Boolean
        get() = safeBoolean(COMPACT_ALBUM_SONG_VIEW, false)
        set(value) = preferences.edit { putBoolean(COMPACT_ALBUM_SONG_VIEW, value) }

    var compactArtistSongView: Boolean
        get() = safeBoolean(COMPACT_ARTIST_SONG_VIEW, false)
        set(value) = preferences.edit { putBoolean(COMPACT_ARTIST_SONG_VIEW, value) }

    var nowPlayingScreen: NowPlayingScreen
        get() = preferences.enumValue(NOW_PLAYING_SCREEN, NowPlayingScreen.Default)
        set(value) = preferences.edit { putString(NOW_PLAYING_SCREEN, value.name) }

    val extraControls: Boolean
        get() = safeBoolean(ADD_EXTRA_CONTROLS, false)

    val adaptiveControls: Boolean
        get() = safeBoolean(ADAPTIVE_CONTROLS, false)

    // Legacy squiggly on/off switch, kept in sync with
    // progressBarStyle (see below) so downgrading to a build that
    // only knows this switch keeps the wavy bar, and toggling it
    // there is honoured again after re-upgrading. Read defensively:
    // a hand-edited backup with the wrong type must not crash-loop
    // every launch.
    val squigglySeekBar: Boolean
        get() = try {
            safeBoolean(SQUIGGLY_SEEK_BAR, false)
        } catch (e: ClassCastException) {
            preferences.edit { remove(SQUIGGLY_SEEK_BAR) }
            false
        }

    var progressBarStyle: ProgressBarStyle
        get() {
            // Raw stored value, type-checked: a wrong-typed value
            // from a hand-edited backup is dropped instead of
            // crashing the getter (and Settings) on every launch.
            val rawStored = preferences.all[PROGRESS_BAR_STYLE]
            val stored = ProgressBarStyle.fromStored(rawStored as? String)
            // Legacy values are read raw and type-checked, not via
            // squigglySeekBar/safeBoolean: those collapse a malformed
            // (non-Boolean) backup value to false, which then looked
            // like the switch being toggled off outside this build
            // and overwrote a stored Squiggly/Flat style with
            // Default. A malformed or absent value reads as null
            // here, so it can never trigger the legacy-changed path
            // below; the write-back replaces it with the value
            // matching the preserved stored style.
            val legacy = preferences.all[SQUIGGLY_SEEK_BAR] as? Boolean
            val legacySynced =
                preferences.all[PROGRESS_BAR_STYLE_LEGACY_SYNCED] as? Boolean
            // The legacy switch was changed outside this build
            // (downgrade toggle, or a backup restoring only the old
            // key) when a successfully read Boolean no longer
            // matches the value we last synced; honour it over the
            // stored style.
            val legacyChangedOutside =
                legacy != null && legacySynced != null && legacy != legacySynced
            val style = when {
                legacyChangedOutside ->
                    if (legacy == true) {
                        ProgressBarStyle.Squiggly
                    } else {
                        ProgressBarStyle.Default
                    }
                stored != null -> stored
                // First run / migration: no (valid) style stored yet,
                // derive it from the legacy switch. An explicit
                // stored choice always wins over the switch.
                legacy == true -> ProgressBarStyle.Squiggly
                else -> ProgressBarStyle.Default
            }
            // Persist the canonical key, keep the legacy switch in
            // sync, and remember the synced legacy value. Writes
            // happen only when something actually differs, so the
            // common read path has no side effects (and does not
            // fire preference listeners during view inflation).
            val canonical = style.key
            val legacyForStyle = style == ProgressBarStyle.Squiggly
            if (rawStored != canonical || legacy != legacyForStyle ||
                legacySynced != legacyForStyle
            ) {
                preferences.edit {
                    putString(PROGRESS_BAR_STYLE, canonical)
                    putBoolean(SQUIGGLY_SEEK_BAR, legacyForStyle)
                    putBoolean(PROGRESS_BAR_STYLE_LEGACY_SYNCED, legacyForStyle)
                }
            }
            return style
        }
        set(value) {
            preferences.edit {
                putString(PROGRESS_BAR_STYLE, value.key)
                putBoolean(SQUIGGLY_SEEK_BAR, value == ProgressBarStyle.Squiggly)
                putBoolean(
                    PROGRESS_BAR_STYLE_LEGACY_SYNCED,
                    value == ProgressBarStyle.Squiggly
                )
            }
        }

    val swipeDownToDismiss: Boolean
        get() = safeBoolean(SWIPE_DOWN_TO_DISMISS, false)

    var showLyricsOnCover: Boolean
        get() = safeBoolean(LYRICS_ON_COVER, false)
        set(value) = preferences.edit { putBoolean(LYRICS_ON_COVER, value) }

    val swipeOnCover: Boolean
        get() = safeBoolean(SWIPE_ON_COVER, true)

    val miniPlayerSwipeToSkip: Boolean
        get() = safeBoolean(MINI_PLAYER_SWIPE_TO_SKIP, true)

    fun getNowPlayingColorSchemeKey(nps: NowPlayingScreen) =
        "player_${nps.name.lowercase()}_color_scheme"

    fun getNowPlayingColorSchemeMode(nps: NowPlayingScreen): PlayerColorSchemeMode {
        val defaultScheme = nps.defaultColorScheme
        val schemeName = preferences.nullString(getNowPlayingColorSchemeKey(nps))
            ?: return defaultScheme
        // Case-insensitive parse (hand-edited backups), and an
        // unsupported stored mode (e.g. an Enhanced value left
        // over for Peek/Gradient/FullCover) falls back to the
        // style default. Reading never writes, so merely opening
        // the color-mode dialog changes nothing.
        return nps.supportedColorSchemes.firstOrNull {
            it.name.equals(schemeName, ignoreCase = true)
        } ?: defaultScheme
    }

    fun setNowPlayingColorSchemeMode(nps: NowPlayingScreen, schemeMode: PlayerColorSchemeMode) {
        if (nps.supportedColorSchemes.contains(schemeMode)) {
            preferences.edit {
                putString(getNowPlayingColorSchemeKey(nps), schemeMode.name)
            }
        } else {
            // Clean up a stale unsupported value instead of
            // leaving it to fall back on every read.
            preferences.edit {
                remove(getNowPlayingColorSchemeKey(nps))
            }
        }
    }

    val isSmallImage: Boolean
        get() = safeBoolean(NOW_PLAYING_SMALL_IMAGE, false)

    fun getNowPlayingImageCornerRadius(context: Context): Int =
        safeInt(NOW_PLAYING_IMAGE_CORNER_RADIUS, context.intRes(R.integer.now_playing_corner_radius))

    val isCarouselEffect: Boolean
        get() = safeBoolean(CAROUSEL_EFFECT, false)

    fun getNowPlayingTransitionKey(nps: NowPlayingScreen) =
        "player_${nps.name.lowercase()}_transition"

    fun getNowPlayingTransition(nps: NowPlayingScreen): PlayerTransition {
        val defaultTransition = nps.defaultTransition
        val transitionName = preferences.nullString(getNowPlayingTransitionKey(nps))
            ?: return defaultTransition
        return nps.supportedTransitions.firstOrNull {
            it.name.equals(transitionName, ignoreCase = true)
        } ?: defaultTransition
    }

    fun setNowPlayingTransition(nps: NowPlayingScreen, transition: PlayerTransition) {
        if (nps.supportedTransitions.contains(transition)) {
            preferences.edit {
                putString(getNowPlayingTransitionKey(nps), transition.name)
            }
        }
    }

    val coverSingleTapAction: NowPlayingAction
        get() = preferences.enumValue(COVER_SINGLE_TAP_ACTION, NowPlayingAction.TogglePlayState)

    val coverDoubleTapAction: NowPlayingAction
        get() = preferences.enumValue(COVER_DOUBLE_TAP_ACTION, NowPlayingAction.WebSearch)

    val coverLeftDoubleTapAction: NowPlayingAction
        get() = preferences.enumValue(COVER_LEFT_DOUBLE_TAP_ACTION, NowPlayingAction.SeekBackward)

    val coverRightDoubleTapAction: NowPlayingAction
        get() = preferences.enumValue(COVER_RIGHT_DOUBLE_TAP_ACTION, NowPlayingAction.SeekForward)

    val coverLongPressAction: NowPlayingAction
        get() = preferences.enumValue(COVER_LONG_PRESS_ACTION, NowPlayingAction.SleepTimer)

    val animateControls: Boolean
        get() = safeBoolean(ANIMATE_PLAYER_CONTROL, true)

    val circularPlayButton: Boolean
        get() = safeBoolean(CIRCLE_PLAY_BUTTON, false)

    val enableScrollingText: Boolean
        get() = safeBoolean(ENABLE_SCROLLING_TEXT, false)

    val displayAlbumTitle
        get() = safeBoolean(DISPLAY_ALBUM_TITLE, true)

    val displayExtraInfo: Boolean
        get() = safeBoolean(DISPLAY_EXTRA_INFO, false)

    fun getExtraInfoContent(key: String, defaultContent: List<MetadataField>) =
        preferences.nullString(key).deserialize(defaultContent)

    fun setExtraInfoContent(key: String, newContent: List<MetadataField>) {
        preferences.edit { putString(key, newContent.serialize()) }
    }

    fun getDefaultNowPlayingInfo(): List<MetadataField> =
        MetadataField.Content.entries.map { content ->
            MetadataField(
                content,
                content == MetadataField.Content.Format ||
                        content == MetadataField.Content.Bitrate ||
                        content == MetadataField.Content.SampleRate
            )
        }

    var preferRemainingTime: Boolean
        get() = safeBoolean(PREFER_REMAINING_TIME, false)
        set(value) = preferences.edit { putBoolean(PREFER_REMAINING_TIME, value) }

    var preferAlbumArtistName: Boolean
        get() = safeBoolean(PREFER_ALBUM_ARTIST_NAME, false)
        set(value) = preferences.edit { putBoolean(PREFER_ALBUM_ARTIST_NAME, value) }

    var clearQueueAction: QueueClearingBehavior
        get() = preferences.enumValueByOrdinal(ON_CLEAR_QUEUE_ACTION, QueueClearingBehavior.RemoveAllSongs)
        set(value) = preferences.edit { putInt(ON_CLEAR_QUEUE_ACTION, value.ordinal) }

    var songClickAction: SongClickBehavior
        get() = preferences.enumValueByOrdinal(ON_SONG_CLICK_ACTION, SongClickBehavior.PlayWholeList)
        set(value) = preferences.edit { putInt(ON_SONG_CLICK_ACTION, value.ordinal) }

    val playOptionAlwaysVisible: Boolean
        get() = safeBoolean(PLAY_OPTION_ALWAYS_VISIBLE, false)

    val playOptionClickBehavior: SongClickBehavior
        get() = if (safeBoolean(PLAY_OPTION_PLAYS_WHOLE_LIST, false)) {
            SongClickBehavior.PlayWholeList
        } else {
            SongClickBehavior.PlayOnlyThisSong
        }

    val playAllSongsWhenSearching: Boolean
        get() = safeBoolean(PLAY_ALL_SONGS_WHEN_SEARCHING, false)

    val albumShuffleMode: GroupShuffleMode
        get() = getGroupShuffleMode(ALBUM_SHUFFLE_MODE, SelectedShuffleMode.SHUFFLE_ALBUMS)

    val artistShuffleMode: GroupShuffleMode
        get() = getGroupShuffleMode(ARTIST_SHUFFLE_MODE, SelectedShuffleMode.SHUFFLE_ALL)

    private fun getGroupShuffleMode(key: String, default: String) =
        when(preferences.requireString(key, default)) {
            SelectedShuffleMode.SHUFFLE_ARTISTS,
            SelectedShuffleMode.SHUFFLE_ALBUMS -> GroupShuffleMode.ByGroup
            SelectedShuffleMode.SHUFFLE_SONGS -> GroupShuffleMode.BySong
            else -> GroupShuffleMode.FullRandom
        }

    fun isResumeOnConnect(bluetooth: Boolean) = when {
        bluetooth -> safeBoolean(RESUME_ON_BLUETOOTH_CONNECT, false)
        else -> safeBoolean(RESUME_ON_CONNECT, false)
    }

    fun isPauseOnDisconnect(bluetooth: Boolean) = when {
        bluetooth -> safeBoolean(PAUSE_ON_BLUETOOTH_DISCONNECT, false)
        else -> safeBoolean(PAUSE_ON_DISCONNECT, false)
    }

    var onlyAlbumArtists: Boolean
        get() = safeBoolean(ONLY_ALBUM_ARTISTS, true)
        set(value) = preferences.edit { putBoolean(ONLY_ALBUM_ARTISTS, value) }

    val trashMusicFiles: Boolean
        get() = safeBoolean(TRASH_MUSIC_FILES, false)

    val recursiveFolderActions: Set<FolderAction>
        get() {
            val notNullSet = mutableSetOf<FolderAction>()
            try {
                preferences.getStringSet(RECURSIVE_FOLDER_ACTIONS, null)
                    ?.mapNotNullTo(notNullSet) { string ->
                        FolderAction.entries.firstOrNull { it.preferenceValue == string }
                    }
            } catch (e: ClassCastException) {
                preferences.edit { remove(RECURSIVE_FOLDER_ACTIONS) }
            }
            return notNullSet
        }

    fun getLastAddedCutoff(context: Context): Cutoff =
        getCutoff(context, LAST_ADDED_CUTOFF, true)

    fun getHistoryCutoff(context: Context): Cutoff =
        getCutoff(context, HISTORY_CUTOFF)

    private fun getCutoff(
        context: Context,
        preferenceKey: String,
        asSeconds: Boolean = false
    ): Cutoff {
        val cutoff = preferences.requireString(preferenceKey, "")
        val description = when (cutoff) {
            PlaylistCutoff.TODAY -> context.getString(R.string.today)
            PlaylistCutoff.YESTERDAY -> context.getString(R.string.yesterday)
            PlaylistCutoff.THIS_WEEK -> context.getString(R.string.this_week)
            PlaylistCutoff.PAST_THREE_MONTHS -> context.getString(R.string.past_three_months)
            PlaylistCutoff.THIS_YEAR -> context.getString(R.string.this_year)
            PlaylistCutoff.THIS_MONTH -> context.getString(R.string.this_month)
            else -> context.getString(R.string.this_month)
        }
        val interval = calendarSingleton.getCutoffTimeMillis(cutoff).let { cutoffTimeMillis ->
            if (asSeconds) cutoffTimeMillis / 1000 else cutoffTimeMillis
        }
        return Cutoff(description, interval)
    }

    var ignoreSingles: Boolean
        get() = safeBoolean(IGNORE_SINGLES, false)
        set(value) = preferences.edit { putBoolean(IGNORE_SINGLES, value) }

    var showAlbumDuration: Boolean
        get() = safeBoolean(SHOW_TOTAL_DURATION, false)
        set(value) = preferences.edit { putBoolean(SHOW_TOTAL_DURATION, value) }

    val whitelistEnabled: Boolean
        get() = safeBoolean(WHITELIST_ENABLED, true)

    var blacklistEnabled: Boolean
        get() = safeBoolean(BLACKLIST_ENABLED, true)
        set(value) = preferences.edit { putBoolean(BLACKLIST_ENABLED, value) }

    val minimumSongCountForArtist: Int
        get() = safeInt(ARTIST_MINIMUM_SONGS, 1)

    val minimumSongCountForAlbum: Int
        get() = safeInt(ALBUM_MINIMUM_SONGS, 1)

    var minimumSongDuration: Int
        get() = safeInt(MINIMUM_SONG_DURATION, 15)
        set(value) = preferences.edit { putInt(MINIMUM_SONG_DURATION, value) }

    val rotationLockEnabled: Boolean
        get() = safeBoolean(ENABLE_ROTATION_LOCK, false)

    val experimentalUpdates: Boolean
        get() = safeBoolean(EXPERIMENTAL_UPDATES, false)

    var lastUpdateSearch: Long
        get() = safeLong(LAST_UPDATE_SEARCH, -1)
        set(value) = preferences.edit { putLong(LAST_UPDATE_SEARCH, value) }

    var lastUpdateId: Long
        get() = safeLong(LAST_UPDATE_ID, -1)
        set(value) = preferences.edit { putLong(LAST_UPDATE_ID, value) }

    var hierarchyFolderView: Boolean
        get() = safeBoolean(HIERARCHY_FOLDER_VIEW, false)
        set(value) = preferences.edit { putBoolean(HIERARCHY_FOLDER_VIEW, value) }

    var startDirectory: File
        get() = File(preferences.requireString(START_DIRECTORY, FileUtil.getDefaultStartDirectory().path))
        set(file) = preferences.edit { putString(START_DIRECTORY, file.getCanonicalPathSafe()) }

    var initializedBlacklist: Boolean
        get() = safeBoolean(INITIALIZED_BLACKLIST, false)
        set(value) = preferences.edit { putBoolean(INITIALIZED_BLACKLIST, value) }

    var isSwipeAnywhere: Boolean
        get() = safeBoolean(SWIPE_ANYWHERE, false)
        set(value) = preferences.edit { putBoolean(SWIPE_ANYWHERE, value) }

    var isSwipeUpQueue: Boolean
        get() = safeBoolean(SWIPE_UP_QUEUE, false)
        set(value) = preferences.edit { putBoolean(SWIPE_UP_QUEUE, value) }

    var isShowNextSong: Boolean
        get() = safeBoolean(DISPLAY_NEXT_SONG, true)
        set(value) = preferences.edit { putBoolean(DISPLAY_NEXT_SONG, value) }

    fun SharedPreferences.nullString(key: String): String? =
        try {
            getString(key, null)
        } catch (e: ClassCastException) {
            // Wrong-typed stored value: drop it instead of
            // crash-looping every reader of this key.
            edit { remove(key) }
            null
        }

    fun SharedPreferences.requireString(key: String, defaultValue: String): String =
        nullString(key) ?: defaultValue

    inline fun <reified T : Enum<T>> SharedPreferences.enumValue(key: String, defaultValue: T): T =
        nullString(key)?.let { stored ->
            enumValues<T>().firstOrNull {
                it.name.equals(stored, ignoreCase = true)
            }
        } ?: defaultValue

    inline fun <reified T : Enum<T>> SharedPreferences.enumValueByOrdinal(key: String, defaultValue: T): T {
        val raw = all[key] ?: return defaultValue
        val ordinal = (raw as? Number)?.toInt()
        if (ordinal == null) {
            edit { remove(key) }
            return defaultValue
        }
        return ordinal.toEnum<T>() ?: defaultValue
    }
}

interface GeneralTheme {
    companion object {
        const val LIGHT = "light"
        const val DARK = "dark"
        const val BLACK = "black"
        const val AUTO = "auto"
    }
}

interface BottomTitlesMode {
    companion object {
        const val SELECTED = "selected"
        const val LABELED = "labeled"
        const val UNLABELED = "unlabeled"
    }
}

interface AppBarMode {
    companion object {
        const val COMPACT = "compact"
        const val EXPANDED = "expanded"
    }
}

interface PlayOnStartupMode {
    companion object {
        const val NEVER = "never"
        const val WITH_MINIMIZED_PLAYER = "with_minimized_player"
        const val WITH_EXPANDED_PLAYER = "with_expanded_player"
    }
}

interface SelectedShuffleMode {
    companion object {
        const val SHUFFLE_ARTISTS = "shuffle_artists"
        const val SHUFFLE_ALBUMS = "shuffle_albums"
        const val SHUFFLE_SONGS = "shuffle_songs"
        const val SHUFFLE_ALL = "shuffle_all"
    }
}


interface PlaylistCutoff {
    companion object {
        const val TODAY = "today"
        const val YESTERDAY = "yesterday"
        const val THIS_WEEK = "this_week"
        const val THIS_MONTH = "this_month"
        const val PAST_THREE_MONTHS = "past_three_months"
        const val THIS_YEAR = "this_year"
    }
}

interface ImageSize {
    companion object {
        const val LARGE = "large"
        const val MEDIUM = "medium"
        const val SMALL = "small"
    }
}

interface UpdateSearchMode {
    companion object {
        const val EVERY_DAY = "every_day"
        const val WEEKLY = "weekly"
        const val EVERY_FIFTEEN_DAYS = "every_fifteen_days"
        const val MONTHLY = "monthly"
        const val NEVER = "never"
    }
}

const val BLACK_THEME = "black_theme"
const val MATERIAL_YOU = "material_you"
const val USE_CUSTOM_FONT = "use_custom_font"
const val APPBAR_MODE = "appbar_mode"
const val GENERAL_THEME = "general_theme"
const val LIBRARY_CATEGORIES = "library_categories"
const val REMEMBER_LAST_PAGE = "remember_last_page"
const val TAB_TITLES_MODE = "tab_titles_mode"
const val HOLD_TAB_TO_SEARCH = "hold_tab_to_search"
const val IGNORE_ARTICLES_WHEN_SORTING = "ignore_articles_when_sorting"
const val LAST_PAGE = "last_page"
const val LARGER_HEADER_IMAGE = "larger_header_image"
const val HORIZONTAL_ARTIST_ALBUMS = "horizontal_artist_albums"
const val COMPACT_ALBUM_SONG_VIEW = "compact_album_song_view"
const val COMPACT_ARTIST_SONG_VIEW = "compact_artist_song_view"
const val NOW_PLAYING_SCREEN = "now_playing_screen"
const val OPEN_ON_PLAY = "open_on_play"
const val ADD_EXTRA_CONTROLS = "add_extra_controls"
const val ADAPTIVE_CONTROLS = "adaptive_controls"
const val SQUIGGLY_SEEK_BAR = "squiggly_seek_bar"
const val PROGRESS_BAR_STYLE = "progress_bar_style"
const val PROGRESS_BAR_STYLE_LEGACY_SYNCED = "progress_bar_style_legacy_synced"
const val SWIPE_DOWN_TO_DISMISS = "swipe_down_to_dismiss"
const val LYRICS_ON_COVER = "lyrics_on_cover"
const val SWIPE_ON_COVER = "swipe_on_cover"
const val MINI_PLAYER_SWIPE_TO_SKIP = "mini_player_swipe_to_skip"
const val NOW_PLAYING_SMALL_IMAGE = "now_playing_small_image"
const val NOW_PLAYING_IMAGE_CORNER_RADIUS = "now_playing_corner_radius"
const val PLAYER_BLUR_RADIUS = "player_blur_radius"
const val CAROUSEL_EFFECT = "carousel_effect"
const val COVER_SINGLE_TAP_ACTION = "cover_single_tap_action"
const val COVER_DOUBLE_TAP_ACTION = "cover_double_tap_action"
const val COVER_LEFT_DOUBLE_TAP_ACTION = "cover_left_double_tap_action"
const val COVER_RIGHT_DOUBLE_TAP_ACTION = "cover_right_double_tap_action"
const val COVER_LONG_PRESS_ACTION = "cover_long_press_action"
const val ANIMATE_PLAYER_CONTROL = "animate_player_control"
const val CIRCLE_PLAY_BUTTON = "circle_play_button"
const val ENABLE_SCROLLING_TEXT = "enable_scrolling_text"
const val DISPLAY_ALBUM_TITLE = "display_album_title"
const val DISPLAY_EXTRA_INFO = "display_extra_info"
const val NOW_PLAYING_EXTRA_INFO = "now_playing_extra_info"
const val PREFER_REMAINING_TIME = "prefer_remaining_time"
const val PREFER_ALBUM_ARTIST_NAME = "prefer_album_artist_name_on_np"
const val REWIND_WITH_BACK = "rewind_with_back"
const val SEEK_INTERVAL = "seek_interval"
const val QUEUE_NEXT_MODE = "queue_next_mode"
const val PLAY_ON_STARTUP_MODE = "play_on_startup_mode"
const val ON_SONG_CLICK_ACTION = "on_song_click_action"
const val ON_CLEAR_QUEUE_ACTION = "on_clear_queue_action"
const val PLAY_OPTION_ALWAYS_VISIBLE = "play_option_always_visible"
const val PLAY_OPTION_PLAYS_WHOLE_LIST = "play_option_whole_list"
const val PLAY_ALL_SONGS_WHEN_SEARCHING = "play_all_songs_when_searching"
const val CLEAR_QUEUE_ON_COMPLETION = "clear_queue_on_completion"
const val REMEMBER_SHUFFLE_MODE = "remember_shuffle_mode"
const val ALBUM_SHUFFLE_MODE = "album_shuffle_mode"
const val ARTIST_SHUFFLE_MODE = "artist_shuffle_mode"
const val RESUME_ON_CONNECT = "resume_on_connect"
const val PAUSE_ON_DISCONNECT = "pause_on_disconnect"
const val RESUME_ON_BLUETOOTH_CONNECT = "resume_on_bluetooth_connect"
const val PAUSE_ON_BLUETOOTH_DISCONNECT = "pause_on_bluetooth_disconnect"
const val IGNORE_AUDIO_FOCUS = "ignore_audio_focus"
const val PAUSE_ON_ZERO_VOLUME = "pause_on_zero_volume"
const val MP3_INDEX_SEEKING = "mp3_index_seeking"
const val IGNORE_MEDIA_STORE = "ignore_media_store"
const val USE_FOLDER_ART = "use_folder_art"
const val MUSIC_FOLDERS = "music_folders"
const val FOLDER_ART_PROMPT_SHOWN = "folder_art_prompt_shown"
const val PREFERRED_IMAGE_SIZE = "preferred_image_size"
const val ONLY_ALBUM_ARTISTS = "only_album_artists"
const val TRASH_MUSIC_FILES = "trash_music_files"
const val RECURSIVE_FOLDER_ACTIONS = "recursive_folder_actions"
const val ENABLE_HISTORY = "enable_history_playlist"
const val HISTORY_CUTOFF = "history_interval"
const val LAST_ADDED_CUTOFF = "last_added_interval"
const val IGNORE_SINGLES = "ignore_singles"
const val SHOW_TOTAL_DURATION = "show_total_duration"
const val WHITELIST_ENABLED = "whitelist_enabled"
const val BLACKLIST_ENABLED = "blacklist_enabled"
const val ARTIST_MINIMUM_SONGS = "artist_minimum_songs"
const val ALBUM_MINIMUM_SONGS = "album_minimum_songs"
const val MINIMUM_SONG_DURATION = "minimum_song_duration"
const val ENABLE_ROTATION_LOCK = "enable_rotation_lock"
const val STOP_WHEN_CLOSED_FROM_RECENTS = "stop_when_closed_from_recents"
const val LANGUAGE_NAME = "language_name"
const val AUTO_LANGUAGE = "auto"
const val LAST_UPDATE_SEARCH = "last_update_search"
const val LAST_UPDATE_ID = "last_update_id"
const val EXPERIMENTAL_UPDATES = "experimental_updates"
const val START_DIRECTORY = "start_directory"
const val INITIALIZED_BLACKLIST = "initialized_blacklist"
const val HIERARCHY_FOLDER_VIEW = "hierarchy_folder_view"
const val SWIPE_ANYWHERE = "swipe_anywhere"
const val SWIPE_UP_QUEUE = "swipe_up_queue"
const val DISPLAY_NEXT_SONG = "display_next_song"
const val LOCKED_QUEUE = "locked_queue"
const val LOCKED_PLAYLISTS = "locked_playlists"
const val LASTFM_LOGIN = "lastfm_login"
const val LISTENBRAINZ_LOGIN = "listenbrainz_login"
const val MARK_INSTRUMENTAL_TRACKS_BY_TITLE = "mark_instrumental_tracks_by_title"
const val ONBOARD_SHOWN = "onboard_shown"