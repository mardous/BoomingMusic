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

package com.mardous.booming.ui.dialogs

import android.app.Dialog
import android.content.DialogInterface
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mardous.booming.R
import com.mardous.booming.core.storage.GrantResult
import com.mardous.booming.core.storage.StorageAccessManager
import com.mardous.booming.core.storage.StoragePurpose
import com.mardous.booming.core.storage.isGranted
import com.mardous.booming.extensions.create
import com.mardous.booming.extensions.showToast
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class StorageAccessDialog : DialogFragment(), KoinComponent {

    private val storageAccessManager: StorageAccessManager by inject()

    private lateinit var treePickerLauncher: ActivityResultLauncher<Uri?>

    interface Listener {
        fun onStorageAccessResult(result: GrantResult?)
    }

    private val purpose: StoragePurpose
        get() = arguments?.getString(ARG_PURPOSE)
            ?.let { runCatching { StoragePurpose.valueOf(it) }.getOrNull() }
            ?: StoragePurpose.TAGS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        treePickerLauncher =
            registerForActivityResult(storageAccessManager.pickerContract()) { uri ->
                val result = uri?.let { storageAccessManager.addGrant(it, purpose) }
                if (result != null && !result.isGranted) {
                    context?.showToast(R.string.storage_access_invalid_folder)
                }
                listener?.onStorageAccessResult(result)
            }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return MaterialAlertDialogBuilder(requireActivity())
            .setTitle(R.string.saf_access_required_title)
            .setMessage(R.string.saf_access_required_message)
            .setPositiveButton(R.string.saf_show_files_button, null)
            .create { dialog ->
                dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
                    treePickerLauncher.launch(null)
                }
            }
    }

    private val listener: Listener?
        get() = (parentFragment as? Listener) ?: (activity as? Listener)

    companion object {
        const val TAG = "StorageAccessDialog"
        private const val ARG_PURPOSE = "purpose"

        fun show(activity: AppCompatActivity, purpose: StoragePurpose) {
            newInstance(purpose).show(activity.supportFragmentManager, TAG)
        }

        fun show(fragment: Fragment, purpose: StoragePurpose) {
            newInstance(purpose).show(fragment.childFragmentManager, TAG)
        }

        private fun newInstance(purpose: StoragePurpose) = StorageAccessDialog().apply {
            arguments = Bundle().apply { putString(ARG_PURPOSE, purpose.name) }
        }
    }
}
