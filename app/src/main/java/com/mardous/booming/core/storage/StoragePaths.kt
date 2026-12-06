/*
 * Copyright (c) 2026 Christians Martínez Alvarado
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

package com.mardous.booming.core.storage

/**
 * Pure path helpers used to translate between absolute file paths and SAF document ids.
 * Kept free of Android APIs so they can be unit tested on the JVM.
 */
internal data class VolumePath(val volumeId: String, val relativePath: String)

internal object StoragePaths {

    private val STORAGE_PATH = Regex("^/storage/([^/]+)(?:/(.*))?$")

    /**
     * Splits an absolute shared-storage path into the volume id used by the
     * ExternalStorageProvider and the path relative to that volume.
     *
     * `/storage/emulated/0/Music/Album/song.mp3` -> `primary` + `Music/Album/song.mp3`
     * `/storage/1234-ABCD/Music/song.mp3`       -> `1234-ABCD` + `Music/song.mp3`
     */
    fun splitVolume(path: String, primaryRoot: String?): VolumePath? {
        val normalized = path.replace('\\', '/').trimEnd('/')
        if (normalized.isEmpty()) return null

        if (!primaryRoot.isNullOrEmpty()) {
            val root = primaryRoot.replace('\\', '/').trimEnd('/')
            if (normalized == root || normalized.startsWith("$root/")) {
                return VolumePath(
                    volumeId = "primary",
                    relativePath = normalized.removePrefix(root).trimStart('/')
                )
            }
        }

        val match = STORAGE_PATH.matchEntire(normalized) ?: return null
        val volume = match.groupValues[1]
        if (volume == "emulated" || volume == "self") return null
        return VolumePath(volumeId = volume, relativePath = match.groupValues[2])
    }

    /**
     * True when [path] is equal to [prefix] or lives inside it. Comparison is
     * case-insensitive and segment-aware, so `Music/Rock` does not match `Music/Rock2`.
     */
    fun startsWithPath(path: String, prefix: String): Boolean {
        if (prefix.isEmpty()) return true
        if (path.length < prefix.length) return false
        if (!path.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) return false
        return path.length == prefix.length || path[prefix.length] == '/'
    }

    fun isAncestorPath(parent: String, child: String): Boolean = startsWithPath(child, parent)

    /**
     * Appends a relative path to a SAF tree document id. A tree id for a volume root
     * ends with a colon (`primary:`), so the separator must not be duplicated.
     */
    fun buildDocumentId(treeDocumentId: String, suffix: String): String {
        val cleanSuffix = suffix.trim('/')
        if (cleanSuffix.isEmpty()) return treeDocumentId
        return if (treeDocumentId.endsWith(':')) {
            treeDocumentId + cleanSuffix
        } else {
            "$treeDocumentId/$cleanSuffix"
        }
    }
}
