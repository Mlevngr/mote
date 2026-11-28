package com.mlevngr.inknote.ui

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mlevngr.inknote.R
import com.mlevngr.inknote.sync.SyncMassDeletionException

object MassDeletionDialog {
    fun show(context: Context, error: SyncMassDeletionException, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.sync_mass_deletion_title)
            .setMessage(
                context.getString(
                    R.string.sync_mass_deletion_message,
                    error.localDeletions,
                    error.remoteDeletions,
                    error.trackedFiles
                )
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sync_mass_deletion_confirm) { _, _ -> onConfirm() }
            .show()
    }
}
