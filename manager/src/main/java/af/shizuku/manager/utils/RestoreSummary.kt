package af.shizuku.manager.utils

import af.shizuku.manager.R
import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * After any settings restore: says plainly what a backup never brings back, so nobody wonders
 * why an app asks for access again or an API key is empty. [onDismissed] runs next (the held-back
 * privileged settings prompt), so the two dialogs never stack.
 */
fun showRestoreSummary(
    context: Context,
    onDismissed: () -> Unit,
) {
    MaterialAlertDialogBuilder(context)
        .setTitle(R.string.restore_summary_title)
        .setMessage(
            run {
                val base = context.getString(R.string.restore_summary_message)
                val n = SettingsBackupManager.consumeRestoreNotes()
                // The icon image is a file, not a setting, so a backup can't carry it to another install.
                val iconImageMissing =
                    runCatching {
                        af.shizuku.manager.settings.IconStudioRenderer
                            .load(
                                af.shizuku.manager.ShizukuSettings
                                    .getPreferences(),
                            ).source ==
                            af.shizuku.manager.settings.IconStudioRenderer.Source.IMAGE &&
                            !af.shizuku.manager.settings.IconStudioRenderer
                                .sourceImageFile(context)
                                .exists()
                    }.getOrDefault(false)
                if (n.isEmpty && !iconImageMissing) {
                    base
                } else {
                    val lines = mutableListOf<String>()
                    if (n.newerBackup) lines += context.getString(R.string.restore_note_newer_backup)
                    if (n.layout.newerSchema) lines += context.getString(R.string.restore_note_layout_newer)
                    if (n.layout.droppedEntries > 0) lines += context.getString(R.string.restore_note_layout_dropped, n.layout.droppedEntries)
                    if (n.layout.unreadable > 0) lines += context.getString(R.string.restore_note_layout_unreadable, n.layout.unreadable)
                    if (iconImageMissing) lines += context.getString(R.string.restore_note_icon_image)
                    if (n.skippedValues > 0) lines += context.getString(R.string.restore_note_skipped_values, n.skippedValues)
                    base + "\n\n" + context.getString(R.string.restore_notes_header) + "\n" + lines.joinToString("\n") { "\u2022 $it" }
                }
            },
        ).setPositiveButton(android.R.string.ok) { _, _ -> onDismissed() }
        .setCancelable(false)
        .show()
}
