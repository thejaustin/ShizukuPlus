package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.content.Context
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** The "Layouts" dialogs: save, switch, update and delete layouts, and apply built-in presets. */
object SettingsLayoutProfilesUi {
    fun show(
        context: Context,
        onExport: () -> Unit = {},
        onImport: () -> Unit = {},
        onChanged: () -> Unit,
    ) {
        val saved = SettingsLayoutStore.profiles()
        val presets = SettingsLayoutPresets.all
        val rows =
            listOf(context.getString(R.string.settings_layout_save_current)) +
                saved.map { it.name } +
                presets.map { context.getString(R.string.settings_layout_preset_tag, it.name) } +
                context.getString(R.string.settings_layout_export) +
                context.getString(R.string.settings_layout_import)
        AlertDialog
            .Builder(context)
            .setTitle(R.string.settings_layout_layouts_title)
            .setItems(rows.toTypedArray()) { _, i ->
                when {
                    i == 0 -> askName(context, null) { onChanged() }
                    i <= saved.size -> savedActions(context, saved[i - 1], onChanged)
                    i == rows.size - 2 -> onExport()
                    i == rows.size - 1 -> onImport()
                    else -> presetActions(context, presets[i - 1 - saved.size], onChanged)
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
            .dismissWithOwner()
    }

    private fun askName(
        context: Context,
        overwrite: LayoutProfile?,
        done: () -> Unit,
    ) {
        val input =
            EditText(context).apply {
                setSingleLine()
                setHint(R.string.settings_layout_name_hint)
                setText(
                    overwrite?.name ?: SettingsLayoutStore
                        .activeProfile()
                        ?.takeUnless { it.builtin }
                        ?.name
                        .orEmpty(),
                )
            }
        AlertDialog
            .Builder(context)
            .setTitle(R.string.settings_layout_save_current)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.settings_layout_save) { _, _ ->
                val name = input.text.toString()
                // Re-saving a name that already exists overwrites that layout rather than piling up copies.
                val same = SettingsLayoutStore.profiles().firstOrNull { it.name.equals(name.trim(), true) }
                if (SettingsLayoutStore.saveProfile(name, overwrite?.id ?: same?.id) == null) {
                    Toast.makeText(context, R.string.settings_layout_limit, Toast.LENGTH_SHORT).show()
                } else {
                    done()
                }
            }.show()
            .dismissWithOwner()
    }

    private fun savedActions(
        context: Context,
        profile: LayoutProfile,
        onChanged: () -> Unit,
    ) {
        val labels =
            arrayOf(
                context.getString(R.string.settings_layout_switch),
                context.getString(R.string.settings_layout_update),
                context.getString(R.string.settings_layout_delete),
            )
        AlertDialog
            .Builder(context)
            .setTitle(profile.name)
            .setItems(labels) { _, i ->
                when (i) {
                    0 ->
                        guardUnsaved(context, profile) {
                            SettingsLayoutStore.applyProfile(profile)
                            onChanged()
                        }
                    1 -> askName(context, profile) { onChanged() }
                    else ->
                        AlertDialog
                            .Builder(context)
                            .setTitle(profile.name)
                            .setMessage(R.string.settings_layout_delete_confirm)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.settings_layout_delete) { _, _ ->
                                SettingsLayoutStore.deleteProfile(profile.id)
                                onChanged()
                            }.show()
                            .dismissWithOwner()
                }
            }.show()
            .dismissWithOwner()
    }

    private fun presetActions(
        context: Context,
        preset: LayoutProfile,
        onChanged: () -> Unit,
    ) {
        val labels =
            arrayOf(
                context.getString(R.string.settings_layout_replace),
                context.getString(R.string.settings_layout_use_as_base),
            )
        AlertDialog
            .Builder(context)
            .setTitle(preset.name)
            .setItems(labels) { _, i ->
                val apply = {
                    SettingsLayoutStore.applyPreset(preset, keepMyEdits = i == 1)
                    onChanged()
                }
                // Keeping your edits loses nothing, so only a full replace needs the save-first prompt.
                if (i == 1) apply() else guardUnsaved(context, preset, apply)
            }.show()
            .dismissWithOwner()
    }

    /** Before a layout is replaced, offers to save it if it was never saved or changed since it was. */
    fun guardUnsaved(
        context: Context,
        incoming: LayoutProfile,
        proceed: () -> Unit,
    ) {
        if (!SettingsLayoutStore.hasUnsavedChanges() || SettingsLayoutStore.load() == incoming.layout) {
            proceed()
            return
        }
        val active = SettingsLayoutStore.activeProfile()?.takeUnless { it.builtin }
        val message =
            if (active == null) {
                context.getString(R.string.settings_layout_unsaved_new)
            } else {
                context.getString(R.string.settings_layout_unsaved_changed, active.name)
            }
        AlertDialog
            .Builder(context)
            .setTitle(R.string.settings_layout_unsaved_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.settings_layout_discard) { _, _ -> proceed() }
            .setPositiveButton(R.string.settings_layout_save_first) { _, _ -> askName(context, active) { proceed() } }
            .show()
            .dismissWithOwner()
    }
}
