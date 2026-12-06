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
package com.mardous.booming.coil.util

import android.os.Build
import com.mardous.booming.core.storage.StorageAccessManager
import com.mardous.booming.core.storage.StoragePurpose
import java.io.File
import java.io.InputStream

object AudioCoverUtils {

    // TODO: find a cleaner way to do this
    private val FALLBACKS = arrayOf(
        "cover.jpg",
        "album.jpg",
        "folder.jpg",
        "cover.png",
        "album.png",
        "folder.png",
        "cover.jpeg",
        "album.jpeg",
        "folder.jpeg"
    )

    fun fallback(
        storageAccessManager: StorageAccessManager,
        path: String,
        useFolderImage: Boolean
    ): InputStream? {
        if (!useFolderImage) return null

        val parent = File(path).parent ?: return null

        // Direct file access is still the fastest path before Android 13 and for
        // app-private directories.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) for (fallback in FALLBACKS) {
            val cover = File(parent, fallback)
            if (cover.isFile) {
                runCatching { cover.inputStream() }.getOrNull()?.let { return it }
            }
        }

        // Android 13+: read the folder image through the granted tree.
        val directory = storageAccessManager.documentFor(parent, StoragePurpose.COVERS)
            ?: return null
        val cover = storageAccessManager.findChild(directory, FALLBACKS.asList())
            ?: return null
        return storageAccessManager.openInputStream(cover)
    }
}
