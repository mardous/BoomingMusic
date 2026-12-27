/*
 * Copyright (c) 2025 Christians Martínez Alvarado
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

package com.mardous.booming.core.model.player

import android.content.Context
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.core.graphics.ColorUtils
import androidx.preference.PreferenceManager
import com.kyant.m3color.hct.Hct
import com.kyant.m3color.scheme.SchemeContent
import com.mardous.booming.R
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.extensions.isNightMode
import com.mardous.booming.extensions.resolveColor
import com.mardous.booming.extensions.resources.adjustSaturationIfTooHigh
import com.mardous.booming.extensions.resources.desaturateIfTooDarkComparedTo
import com.mardous.booming.extensions.resources.ensureContrastAgainst
import com.mardous.booming.extensions.resources.onSurfaceColor
import com.mardous.booming.extensions.resources.primaryColor
import com.mardous.booming.extensions.resources.surfaceColor
import com.mardous.booming.extensions.resources.withAlpha
import com.mardous.booming.extensions.systemContrast
import com.mardous.booming.ui.component.compose.color.onThis
import com.mardous.booming.util.PLAYER_BLUR_RADIUS
import com.mardous.booming.util.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.google.android.material.R as M3R

typealias PlayerColorSchemeMode = PlayerColorScheme.Mode

typealias PlayerColorSchemeList = List<PlayerColorSchemeMode>

/**
 * Represents a cohesive set of UI colors tailored for the audio player interface.
 *
 * The color scheme is responsible for harmonizing media-derived colors (e.g. from album art)
 * with the app's current theme to achieve a visually pleasing and accessible appearance.
 * It ensures legibility, proper contrast, and consistency with Material Design principles.
 *
 * @property surfaceColor The background color used for player surfaces.
 * @property primaryColor A visually prominent color used for highlights and accents.
 * @property onSurfaceColor Main color used for foreground content.
 * @property onSurfaceVariantColor Subtle color for less prominent foreground content.
 *
 * @author Christians Martínez Alvarado (mardous)
 */
@Immutable
data class PlayerColorScheme(
    val mode: Mode,
    val appThemeToken: AppThemeToken,
    val blurToken: BlurToken,
    @param:ColorInt val surfaceColor: Int,
    @param:ColorInt val surfaceContainerColor: Int,
    @param:ColorInt val primaryColor: Int,
    @param:ColorInt val secondaryContainerColor: Int,
    @param:ColorInt val onSurfaceColor: Int,
    @param:ColorInt val onSurfaceVariantColor: Int,
    /** Id of the song this scheme was generated for, or -1 when unknown.
     * The scheme can arrive before/after the current-song state updates,
     * so the enhanced reveal keys off this instead of the live song. */
    val songId: Long = -1L,
    /** File identity of the song this scheme was generated
     * for: MediaStore ids are only unique per volume, so
     * the same id on another volume/path is a different
     * file and must not accept this scheme's colors. */
    val songDataPath: String = "",
    val songVolumeName: String? = null,
    /** File identity of the song this scheme was generated
     * for: MediaStore ids are only unique per volume, so
     * the same id on another volume/path is a different
     * file and must not accept this scheme's colors. */
    val songDataPath: String = "",
    val songVolumeName: String? = null,
    /** Timeline index this scheme was generated for, or -1 when unknown.
     * The same song can appear twice in the queue; the index tells those
     * entries apart so next/previous between them still reveals. The
     * structural index (not the visual queue position) is used because
     * toggling shuffle changes the visual position of the current song
     * without changing the song, and that must not reveal. */
    val queueIndex: Int = -1,
    /** Bumped when the same song restarts (repeat-one), so the enhanced
     * reveal runs again even though song and index are unchanged. */
    val revealNonce: Long = 0L
) {

    val primary = androidx.compose.ui.graphics.Color(primaryColor)
    val onPrimary = androidx.compose.ui.graphics.Color(primaryColor).onThis()
    val surface = androidx.compose.ui.graphics.Color(surfaceColor)
    val surfaceContainer =
        androidx.compose.ui.graphics.Color(surfaceContainerColor)
    val secondaryContainer =
        androidx.compose.ui.graphics.Color(secondaryContainerColor)
    val onSecondaryContainer =
        androidx.compose.ui.graphics.Color(secondaryContainerColor).onThis()
    val onSurface = androidx.compose.ui.graphics.Color(onSurfaceColor)
    val onSurfaceVariant = androidx.compose.ui.graphics.Color(onSurfaceVariantColor)

    enum class Mode(
        @param:StringRes val titleRes: Int,
        @param:StringRes val descriptionRes: Int,
        val preferredAnimDuration: Long = 500
    ) {
        AppTheme(
            R.string.player_color_mode_app_theme_title,
            R.string.player_color_mode_app_theme_description
        ),
        SimpleColor(
            R.string.player_color_mode_simple_color_title,
            R.string.player_color_mode_simple_color_description
        ),
        VibrantColor(
            R.string.player_color_mode_vibrant_color_title,
            R.string.player_color_mode_vibrant_color_description
        ),
        VibrantColorEnhanced(
            R.string.player_color_mode_vibrant_color_enhanced_title,
            R.string.player_color_mode_vibrant_color_enhanced_description,
            preferredAnimDuration = 1000
        ),
        MaterialYou(
            R.string.player_color_mode_material_you_title,
            R.string.player_color_mode_material_you_description,
            preferredAnimDuration = 1000
        ),
        MaterialYouEnhanced(
            R.string.player_color_mode_material_you_enhanced_title,
            R.string.player_color_mode_material_you_enhanced_description,
            preferredAnimDuration = 1200
        ),
        Blur(
            R.string.player_color_mode_blur_title,
            R.string.player_color_mode_blur_description
        );

        /** Enhanced modes use the same colors as their base mode, plus a
         * circular reveal animation when the song changes. */
        val isEnhanced: Boolean
            get() = this == VibrantColorEnhanced || this == MaterialYouEnhanced

        val isVibrant: Boolean
            get() = this == VibrantColor || this == VibrantColorEnhanced
    }

    // Manual equals/hashCode on both tokens: PlayerColorScheme is a
    // data class held in a StateFlow, and without token equality two
    // otherwise identical schemes never compare equal, so the flow
    // re-emits duplicates and every collector re-applies them.
    class BlurToken(val isBlur: Boolean, val blurRadius: Float) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is BlurToken) return false
            return isBlur == other.isBlur &&
                blurRadius.toBits() == other.blurRadius.toBits()
        }

        override fun hashCode(): Int {
            return 31 * isBlur.hashCode() + blurRadius.toBits()
        }

        companion object {
            val None = BlurToken(isBlur = false, blurRadius = 0f)
        }
    }

    class AppThemeToken(
        private val isDark: Boolean,
        private val isMaterialYou: Boolean,
        // Dark and Black are both night mode, and a wallpaper change
        // re-seeds dynamic colors without toggling anything: night
        // mode + Material You alone left the player surface stale
        // (dark gray in Black theme) until a restart. The general
        // theme name and the resolved theme colors are part of the
        // identity, so any of those changes invalidates the token.
        private val generalTheme: String = "",
        private val surfaceColor: Int = Color.TRANSPARENT,
        private val primaryColor: Int = Color.TRANSPARENT
    ) {
        fun isValid(context: Context): Boolean {
            return context.isNightMode == isDark &&
                Preferences.isMaterialYouTheme == isMaterialYou &&
                Preferences.generalTheme == generalTheme &&
                context.surfaceColor() == surfaceColor &&
                context.primaryColor() == primaryColor
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AppThemeToken) return false
            return isDark == other.isDark &&
                isMaterialYou == other.isMaterialYou &&
                generalTheme == other.generalTheme &&
                surfaceColor == other.surfaceColor &&
                primaryColor == other.primaryColor
        }

        override fun hashCode(): Int {
            var result = isDark.hashCode()
            result = 31 * result + isMaterialYou.hashCode()
            result = 31 * result + generalTheme.hashCode()
            result = 31 * result + surfaceColor
            result = 31 * result + primaryColor
            return result
        }

        companion object {
            val None = AppThemeToken(isDark = false, isMaterialYou = false)
        }
    }

    companion object {

        private const val GENERATION_TIMEOUT_MS = 5000L

        val Unspecified = PlayerColorScheme(
            mode = Mode.SimpleColor,
            appThemeToken = AppThemeToken.None,
            blurToken = BlurToken.None,
            surfaceColor = Color.TRANSPARENT,
            surfaceContainerColor = Color.TRANSPARENT,
            primaryColor = Color.TRANSPARENT,
            secondaryContainerColor = Color.TRANSPARENT,
            onSurfaceColor = Color.TRANSPARENT,
            onSurfaceVariantColor = Color.TRANSPARENT
        )

        /**
         * Returns a default color scheme based on the current app theme.
         *
         * It retrieves standard theme attributes such as primary color, text color, etc.
         *
         * @param context Context used to resolve theme attributes.
         * @return A [PlayerColorScheme] derived from theme defaults.
         */
        fun themeColorScheme(context: Context): PlayerColorScheme {
            val onSurfaceColor = context.onSurfaceColor()
            val onSurfaceVariantColor = onSurfaceColor.withAlpha(0.6f)
            return PlayerColorScheme(
                mode = Mode.AppTheme,
                appThemeToken = AppThemeToken(
                    isDark = context.isNightMode,
                    isMaterialYou = Preferences.isMaterialYouTheme,
                    generalTheme = Preferences.generalTheme,
                    surfaceColor = context.surfaceColor(),
                    primaryColor = context.primaryColor()
                ),
                blurToken = BlurToken.None,
                surfaceColor = context.surfaceColor(),
                surfaceContainerColor = context.resolveColor(M3R.attr.colorSurfaceContainerHigh),
                primaryColor = context.primaryColor(),
                secondaryContainerColor = context.resolveColor(M3R.attr.colorSecondaryContainer),
                onSurfaceColor = onSurfaceColor,
                onSurfaceVariantColor = onSurfaceVariantColor
            )
        }

        /**
         * Creates a color scheme using the raw colors extracted from media (album art, etc).
         *
         * @param color A [PaletteColor] with extracted media colors.
         * @return A raw [PlayerColorScheme] using unmodified colors.
         */
        private fun simpleColorScheme(context: Context, color: PaletteColor): PlayerColorScheme {
            val themeColorScheme = themeColorScheme(context)
            val backgroundColor = themeColorScheme.surfaceColor
            val emphasisColor = color.primaryTextColor
                .ensureContrastAgainst(backgroundColor, 4.8)
                .adjustSaturationIfTooHigh(backgroundColor, context.isNightMode)
                .desaturateIfTooDarkComparedTo(backgroundColor)
            return themeColorScheme.copy(mode = Mode.SimpleColor, primaryColor = emphasisColor)
        }

        /**
         * Creates a color scheme using the raw colors extracted from media (album art, etc).
         *
         * @param color A [PaletteColor] with extracted media colors.
         * @return A raw [PlayerColorScheme] using unmodified colors.
         */
        private fun vibrantColorScheme(color: PaletteColor): PlayerColorScheme {
            return PlayerColorScheme(
                mode = Mode.VibrantColor,
                appThemeToken = AppThemeToken.None,
                blurToken = BlurToken.None,
                surfaceColor = color.backgroundColor,
                surfaceContainerColor = ColorUtils.blendARGB(color.backgroundColor, color.primaryTextColor, 0.7f),
                primaryColor = color.backgroundColor,
                secondaryContainerColor = ColorUtils.blendARGB(color.backgroundColor, color.secondaryTextColor, 0.4f),
                onSurfaceColor = color.primaryTextColor,
                onSurfaceVariantColor = color.secondaryTextColor.withAlpha(0.6f)
            )
        }

        /**
         * Generates a [PlayerColorScheme] using the m3color library (Monet). This allows us
         * to generate Material You-based colors for all devices, without directly relying
         * on Android 12 APIs.
         *
         * This method applies dynamic theming based on a `seedColor`.
         *
         * @param baseContext The context for theme resolution.
         * @param seedColor The base color used to derive a dynamic palette.
         * @return A [PlayerColorScheme] based on the system's dynamic color generation.
         */
        private suspend fun dynamicColorScheme(
            baseContext: Context,
            seedColor: Int
        // Hct/SchemeContent generation is CPU work, not IO: keep it on
        // Default so it neither blocks IO threads nor queues behind
        // unrelated disk work.
        ) = withContext(Dispatchers.Default) {
            val sourceHct = Hct.fromInt(seedColor)
            val colorScheme = SchemeContent(
                sourceHct,
                baseContext.isNightMode,
                baseContext.systemContrast.toDouble()
            )
            PlayerColorScheme(
                mode = Mode.MaterialYou,
                appThemeToken = AppThemeToken.None,
                blurToken = BlurToken.None,
                surfaceColor = colorScheme.surface,
                surfaceContainerColor = colorScheme.surfaceContainerHigh,
                primaryColor = colorScheme.primary,
                secondaryContainerColor = colorScheme.secondaryContainer,
                onSurfaceColor = colorScheme.onSurface,
                onSurfaceVariantColor = colorScheme.onSurfaceVariant.withAlpha(0.7f)
            )
        }

        private suspend fun blurColorScheme(
            context: Context,
            color: PaletteColor
        ) : PlayerColorScheme {
            // Type-checked read: a wrong-typed stored value (hand-
            // edited backup) must not crash scheme generation on
            // every song, and an out-of-range radius is clamped to
            // the slider's range instead of reaching the blur.
            val maxBlur = context.resources.getInteger(R.integer.max_player_blur)
            val storedBlur = PreferenceManager
                .getDefaultSharedPreferences(context)
                .all[PLAYER_BLUR_RADIUS]
            val blurRadius = (storedBlur as? Number)?.toInt()
                ?.coerceIn(0, maxBlur)
                ?.toFloat()
                ?: maxBlur.toFloat()
            return dynamicColorScheme(context, color.backgroundColor).copy(
                mode = PlayerColorSchemeMode.Blur,
                blurToken = BlurToken(
                    isBlur = true,
                    blurRadius = blurRadius
                )
            )
        }

        suspend fun autoColorScheme(
            context: Context,
            color: PaletteColor,
            mode: PlayerColorSchemeMode
        ): PlayerColorScheme {
            // Bounded generation: a hung palette/Monet computation
            // must surface as a failure the caller can retry/report
            // instead of leaving the previous song's colors up
            // forever with the request still pending. The CPU work
            // itself may run to completion on its thread; the
            // caller is released either way.
            val colorScheme = withTimeoutOrNull(GENERATION_TIMEOUT_MS) {
                generateColorScheme(context, color, mode)
            } ?: throw IllegalStateException(
                "Player color scheme generation timed out"
            )
            check(mode == colorScheme.mode)
            return colorScheme
        }

        private suspend fun generateColorScheme(
            context: Context,
            color: PaletteColor,
            mode: PlayerColorSchemeMode
        ): PlayerColorScheme {
            val colorScheme = when (mode) {
                Mode.AppTheme -> themeColorScheme(context)
                Mode.SimpleColor -> simpleColorScheme(context, color)
                Mode.VibrantColor -> vibrantColorScheme(color)
                Mode.VibrantColorEnhanced -> vibrantColorScheme(color)
                    .copy(mode = Mode.VibrantColorEnhanced)
                Mode.MaterialYou -> dynamicColorScheme(context, color.primaryColor)
                Mode.MaterialYouEnhanced -> dynamicColorScheme(context, color.primaryColor)
                    .copy(mode = Mode.MaterialYouEnhanced)
                Mode.Blur -> blurColorScheme(context, color)
            }
            check(mode == colorScheme.mode)
            return colorScheme
        }
    }
}