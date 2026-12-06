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

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.LruCache
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

enum class StoragePurpose {
    /** Read folder images such as cover.jpg next to the audio files. */
    COVERS,

    /** Read/write audio files, for tag editing and file deletion. */
    TAGS,

    /** Read/write access to the folder where backups are stored. */
    BACKUP
}

data class TreeGrant(
    val uri: Uri,
    val documentId: String,
    val purposes: Set<StoragePurpose>
) {
    val volumeId: String get() = documentId.substringBefore(':')
    val relativePath: String get() = documentId.substringAfter(':').trim('/')
}

data class TreeDocument(
    val grant: TreeGrant,
    val documentId: String,
    val displayName: String? = null,
    val mimeType: String? = null,
    val lastModified: Long = 0L
) {
    val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(grant.uri, documentId)
}

sealed interface GrantResult {
    data class Added(val grant: TreeGrant) : GrantResult
    data class AlreadyGranted(val grant: TreeGrant) : GrantResult
    data object UnsupportedProvider : GrantResult
    data object PermissionDenied : GrantResult
    data object InvalidUri : GrantResult
}

val GrantResult?.isGranted: Boolean
    get() = this is GrantResult.Added || this is GrantResult.AlreadyGranted

/**
 * The single owner of persisted storage-access grants.
 *
 * Purposes are kept apart so that a folder granted for covers does not silently
 * become a backup destination, and so removing one purpose does not revoke a
 * permission another purpose still needs.
 */
class StorageAccessManager(
    context: Context,
    private val preferences: SharedPreferences
) {

    private val context = context.applicationContext
    private val lock = Any()

    private val _grants = MutableStateFlow<List<TreeGrant>>(emptyList())
    val grants: StateFlow<List<TreeGrant>> = _grants.asStateFlow()

    private val documentCache = LruCache<String, TreeDocument>(128)
    private val childrenCache = LruCache<String, List<TreeDocument>>(32)
    private val displayNameCache = ConcurrentHashMap<Uri, String>()

    init {
        migrateLegacyBackupDirectory()
        _grants.value = buildGrants()
    }

    fun pickerContract(): ActivityResultContract<Uri?, Uri?> = TreePickerContract()

    fun grants(purpose: StoragePurpose): List<TreeGrant> =
        _grants.value.filter { purpose in it.purposes }

    fun hasGrant(purpose: StoragePurpose): Boolean = grants(purpose).isNotEmpty()

    fun grantFor(purpose: StoragePurpose): TreeGrant? = grants(purpose).firstOrNull()

    fun backupGrant(): TreeGrant? = grantFor(StoragePurpose.BACKUP)

    fun addGrant(uri: Uri, purpose: StoragePurpose): GrantResult = synchronized(lock) {
        if (!DocumentsContract.isTreeUri(uri)) return GrantResult.InvalidUri
        if (purpose != StoragePurpose.BACKUP && uri.authority != EXTERNAL_STORAGE_AUTHORITY) {
            return GrantResult.UnsupportedProvider
        }

        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return GrantResult.InvalidUri

        val current = getUriSet(purpose)
        val newGrant = TreeGrant(uri, documentId, setOf(purpose))
        val existing = current.mapNotNull { existingUriString ->
            val existingUri = existingUriString.toUriOrNull() ?: return@mapNotNull null
            val existingDocumentId = runCatching {
                DocumentsContract.getTreeDocumentId(existingUri)
            }.getOrNull() ?: return@mapNotNull null
            TreeGrant(existingUri, existingDocumentId, setOf(purpose))
        }

        existing.firstOrNull { StoragePaths.isAncestorPath(it.relativePath, newGrant.relativePath) }
            ?.let { return GrantResult.AlreadyGranted(it) }

        if (!takePersistablePermission(uri, requireWrite = purpose != StoragePurpose.COVERS)) {
            return GrantResult.PermissionDenied
        }

        val covered = existing.filter {
            StoragePaths.isAncestorPath(newGrant.relativePath, it.relativePath)
        }
        putUriSet(purpose, current - covered.map { it.uri.toString() }.toSet() + uri.toString())
        covered.forEach { releaseIfUnused(it.uri) }

        reloadGrants()
        grants.value.firstOrNull { it.uri == uri }?.let { GrantResult.Added(it) }
            ?: GrantResult.PermissionDenied
    }

    fun removeGrant(uri: Uri, purpose: StoragePurpose) {
        synchronized(lock) {
            val current = getUriSet(purpose)
            if (uri.toString() in current) {
                putUriSet(purpose, current - uri.toString())
                releaseIfUnused(uri)
                reloadGrants()
            }
        }
    }

    /**
     * Backup uses a single destination folder, so this replaces any previous grant.
     */
    fun setBackupGrant(uri: Uri): GrantResult = synchronized(lock) {
        if (!DocumentsContract.isTreeUri(uri)) return GrantResult.InvalidUri

        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return GrantResult.InvalidUri

        val current = getUriSet(StoragePurpose.BACKUP)
        if (uri.toString() in current) {
            return GrantResult.AlreadyGranted(
                TreeGrant(uri, documentId, setOf(StoragePurpose.BACKUP))
            )
        }

        if (!takePersistablePermission(uri, requireWrite = true)) {
            return GrantResult.PermissionDenied
        }

        putUriSet(StoragePurpose.BACKUP, setOf(uri.toString()))
        current.filter { it != uri.toString() }.forEach { releaseIfUnused(it.toUri()) }

        reloadGrants()
        grants.value.firstOrNull { it.uri == uri }?.let { GrantResult.Added(it) }
            ?: GrantResult.PermissionDenied
    }

    fun clearBackupGrant() {
        synchronized(lock) {
            val current = getUriSet(StoragePurpose.BACKUP)
            if (current.isNotEmpty()) {
                putUriSet(StoragePurpose.BACKUP, emptySet())
                current.forEach { releaseIfUnused(it.toUri()) }
                reloadGrants()
            }
        }
    }

    /**
     * Resolves an absolute file or directory path to a document inside one of the
     * grants for [purpose]. Only ExternalStorageProvider grants are path-resolvable.
     */
    @WorkerThread
    fun documentFor(path: String, purpose: StoragePurpose): TreeDocument? {
        if (purpose == StoragePurpose.BACKUP) return null

        val normalized = path.replace('\\', '/').trimEnd('/')
        if (normalized.isEmpty()) return null

        val cacheKey = "${purpose.name}|$normalized"
        documentCache.get(cacheKey)?.let { return it }

        val volumePath = StoragePaths.splitVolume(
            normalized,
            Environment.getExternalStorageDirectory()?.absolutePath
        ) ?: return null

        val grant = grants(purpose)
            .asSequence()
            .filter { it.volumeId.equals(volumePath.volumeId, ignoreCase = true) }
            .filter { StoragePaths.startsWithPath(volumePath.relativePath, it.relativePath) }
            .maxByOrNull { it.relativePath.length }
            ?: return null

        val suffix = if (grant.relativePath.isEmpty()) {
            volumePath.relativePath
        } else {
            volumePath.relativePath.substring(grant.relativePath.length).trimStart('/')
        }

        return TreeDocument(
            grant = grant,
            documentId = StoragePaths.buildDocumentId(grant.documentId, suffix)
        ).also { documentCache.put(cacheKey, it) }
    }

    @WorkerThread
    fun list(directory: TreeDocument): List<TreeDocument> {
        val cacheKey = "${directory.grant.uri}|${directory.documentId}"
        childrenCache.get(cacheKey)?.let { return it }

        val result = runCatching {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                directory.grant.uri,
                directory.documentId
            )
            context.contentResolver.query(children, CHILD_PROJECTION, null, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            TreeDocument(
                                grant = directory.grant,
                                documentId = cursor.getString(0),
                                displayName = cursor.getString(1),
                                mimeType = cursor.getString(2),
                                lastModified = cursor.getLong(3)
                            )
                        )
                    }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())

        // Don't cache an empty listing: the user may add a folder image later and
        // the app should pick it up without a restart.
        if (result.isNotEmpty()) {
            childrenCache.put(cacheKey, result)
        }
        return result
    }

    /**
     * Finds the first child whose display name matches one of [names], preserving
     * the order of [names] as priority.
     */
    @WorkerThread
    fun findChild(directory: TreeDocument, names: Collection<String>): TreeDocument? {
        if (names.isEmpty()) return null
        val childrenByName = list(directory)
            .mapNotNull { child -> child.displayName?.lowercase()?.let { it to child } }
            .toMap()
        return names.firstNotNullOfOrNull { childrenByName[it.lowercase()] }
    }

    @WorkerThread
    fun displayName(grant: TreeGrant): String {
        displayNameCache[grant.uri]?.let { return it }

        val name = runCatching {
            val root = DocumentsContract.buildDocumentUriUsingTree(grant.uri, grant.documentId)
            context.contentResolver.query(
                root,
                arrayOf(Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty().ifEmpty {
            grant.relativePath.substringAfterLast('/').ifEmpty { grant.volumeId }
        }

        displayNameCache[grant.uri] = name
        return name
    }

    @WorkerThread
    fun openInputStream(document: TreeDocument): InputStream? =
        runCatching { context.contentResolver.openInputStream(document.uri) }.getOrNull()

    @WorkerThread
    fun openInputStream(path: String, purpose: StoragePurpose): InputStream? =
        documentFor(path, purpose)?.let(::openInputStream)

    @WorkerThread
    fun openFileDescriptor(
        path: String,
        purpose: StoragePurpose,
        mode: String = "r"
    ): ParcelFileDescriptor? {
        val document = documentFor(path, purpose) ?: return null
        return runCatching { context.contentResolver.openFileDescriptor(document.uri, mode) }
            .getOrNull()
    }

    @WorkerThread
    fun delete(path: String, purpose: StoragePurpose): Boolean {
        val file = File(path)
        if (file.canWrite() && runCatching { file.delete() }.getOrDefault(false)) {
            return true
        }

        val document = documentFor(path, purpose) ?: return false
        return runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, document.uri)
        }.getOrDefault(false)
    }

    fun requiresSaf(path: String): Boolean = !File(path).canWrite()

    private fun reloadGrants() {
        _grants.value = buildGrants()
        documentCache.evictAll()
        childrenCache.evictAll()
        displayNameCache.clear()
    }

    private fun buildGrants(): List<TreeGrant> {
        val purposesByUri = LinkedHashMap<String, MutableSet<StoragePurpose>>()

        for (purpose in StoragePurpose.entries) {
            for (uriString in getUriSet(purpose)) {
                val uri = uriString.toUriOrNull() ?: continue
                if (!isValid(uri, purpose)) continue
                purposesByUri.getOrPut(uriString) { mutableSetOf() }.add(purpose)
            }
        }

        return purposesByUri.mapNotNull { (uriString, purposes) ->
            val uri = uriString.toUriOrNull() ?: return@mapNotNull null
            val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
                ?: return@mapNotNull null
            TreeGrant(uri, documentId, purposes)
        }
    }

    private fun isValid(uri: Uri, purpose: StoragePurpose): Boolean {
        if (!DocumentsContract.isTreeUri(uri)) return false
        if (purpose != StoragePurpose.BACKUP && uri.authority != EXTERNAL_STORAGE_AUTHORITY) {
            return false
        }

        val permission = persistedPermissions().firstOrNull { it.uri == uri } ?: return false
        return when (purpose) {
            StoragePurpose.COVERS -> permission.isReadPermission
            StoragePurpose.TAGS, StoragePurpose.BACKUP -> permission.isWritePermission
        }
    }

    private fun migrateLegacyBackupDirectory() {
        val legacy = preferences.getString(LEGACY_BACKUP_KEY, null) ?: return
        preferences.edit { remove(LEGACY_BACKUP_KEY) }

        val uri = legacy.toUriOrNull() ?: return
        if (!DocumentsContract.isTreeUri(uri)) return

        val permission = persistedPermissions().firstOrNull { it.uri == uri } ?: return
        if (!permission.isWritePermission) return

        putUriSet(StoragePurpose.BACKUP, setOf(uri.toString()))
    }

    private fun takePersistablePermission(uri: Uri, requireWrite: Boolean): Boolean {
        fun take(flags: Int): Boolean = runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            true
        }.getOrDefault(false)

        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return if (requireWrite) {
            take(readWrite)
        } else {
            take(readWrite) || take(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun releaseIfUnused(uri: Uri) {
        val uriString = uri.toString()
        if (StoragePurpose.entries.any { uriString in getUriSet(it) }) return

        val permission = persistedPermissions().firstOrNull { it.uri == uri } ?: return
        var flags = 0
        if (permission.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (permission.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (flags == 0) return

        runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    private fun persistedPermissions() = context.contentResolver.persistedUriPermissions

    private fun getUriSet(purpose: StoragePurpose): Set<String> =
        preferences.getStringSet(preferenceKey(purpose), emptySet()).orEmpty().toSet()

    private fun putUriSet(purpose: StoragePurpose, uris: Set<String>) {
        preferences.edit { putStringSet(preferenceKey(purpose), uris) }
    }

    private fun String.toUriOrNull(): Uri? = runCatching { toUri() }.getOrNull()

    private fun preferenceKey(purpose: StoragePurpose): String = when (purpose) {
        StoragePurpose.COVERS -> PREF_COVERS
        StoragePurpose.TAGS -> PREF_TAGS
        StoragePurpose.BACKUP -> PREF_BACKUP
    }

    companion object {
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        private const val PREF_COVERS = "saf_trees_covers"
        private const val PREF_TAGS = "saf_trees_tags"
        private const val PREF_BACKUP = "saf_trees_backup"
        private const val LEGACY_BACKUP_KEY = "backup_directory"

        private val CHILD_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED
        )
    }
}

/**
 * Same tree picker as [ActivityResultContracts.OpenDocumentTree], but starting at a
 * useful location and exposing the result as a plain [Uri].
 */
class TreePickerContract : ActivityResultContract<Uri?, Uri?>() {

    override fun createIntent(context: Context, input: Uri?): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            if (input != null) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
            }
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}
