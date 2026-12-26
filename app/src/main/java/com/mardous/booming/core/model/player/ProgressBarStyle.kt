package com.mardous.booming.core.model.player

/**
 * Style of the seek/progress bar shown on the player screen.
 *
 * [key] is the value persisted in preferences (and listed in
 * `pref_progress_bar_style_values`); it is deliberately separate
 * from the enum entry name so renaming an entry cannot silently
 * reset every user's stored choice to the default.
 */
enum class ProgressBarStyle(val key: String) {
    /** Original slider, sized by the player layout (thick on expressive style). */
    Default("default"),

    /**
     * Material 3 Expressive flat linear progress style, still
     * seekable, at exactly the same thickness as [Default].
     */
    Flat("flat"),

    /** Wavy squiggly seek bar. */
    Squiggly("squiggly");

    companion object {
        /**
         * Parse a stored preference value, accepting the stable [key]
         * and (for values written by older builds) the entry name,
         * case-insensitively. Returns null for anything else.
         */
        fun fromStored(value: String?): ProgressBarStyle? {
            if (value == null) return null
            return entries.firstOrNull {
                it.key.equals(value, ignoreCase = true) ||
                    it.name.equals(value, ignoreCase = true)
            }
        }
    }
}
