package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** Export and import of layout files through the system file picker. Imports are validated and saved, never applied directly. */
object SettingsLayoutFiles {
    fun export(
        context: Context,
        uri: Uri,
    ) {
        val ok =
            try {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(SettingsLayoutCodec.encode(SettingsLayoutStore.load()).toByteArray()) } != null
            } catch (_: Exception) {
                false
            }
        Toast.makeText(context, if (ok) R.string.settings_layout_export_done else R.string.settings_layout_export_failed, Toast.LENGTH_SHORT).show()
    }

    fun import(
        context: Context,
        uri: Uri,
        onChanged: () -> Unit,
    ) {
        // The picker can hand back a slow (cloud) file, so read and decode off the main thread.
        Thread {
            val raw =
                try {
                    // Read one byte past the cap so an oversized file is rejected without loading all of it.
                    context.contentResolver
                        .openInputStream(uri)
                        ?.use { it.readCapped(SettingsLayoutRules.MAX_IMPORT_BYTES + 1) }
                        ?.toString(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
            val result = raw?.let { SettingsLayoutCodec.decode(it, SettingsLayoutStore.icons.keys) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                when (result) {
                    null -> fail(context, context.getString(R.string.settings_layout_export_failed))
                    is LayoutDecode.Rejected ->
                        fail(
                            context,
                            context.getString(
                                if (result.reason == LayoutDecode.RejectReason.TOO_LARGE) {
                                    R.string.settings_layout_reject_too_large
                                } else {
                                    R.string.settings_layout_reject_not_layout
                                },
                            ),
                        )
                    is LayoutDecode.Ok -> preview(context, uri, result, onChanged)
                }
            }
        }.start()
    }

    private fun displayName(
        context: Context,
        uri: Uri,
    ): String =
        try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        } ?: context.getString(R.string.settings_layout_imported_name)

    private fun fail(
        context: Context,
        reason: String,
    ) = Toast.makeText(context, context.getString(R.string.settings_layout_import_failed, reason), Toast.LENGTH_LONG).show()

    private fun preview(
        context: Context,
        uri: Uri,
        result: LayoutDecode.Ok,
        onChanged: () -> Unit,
    ) {
        val l = result.layout
        if (l.isEmpty) {
            fail(context, context.getString(R.string.settings_layout_reject_empty))
            return
        }
        val name =
            displayName(context, uri)
                .substringAfterLast('/')
                .removeSuffix(".json")
                .take(SettingsLayoutRules.MAX_PROFILE_NAME)
                .ifBlank { context.getString(R.string.settings_layout_imported_name) }
        val changes = l.titles.size + l.summaries.size + l.iconNames.size + l.moves.size + l.order.size + l.sections.size + l.sectionTitles.size + l.collapsed.size
        var msg = context.getString(R.string.settings_layout_import_message, changes, l.titles.size + l.sectionTitles.size, l.moves.size, l.sections.values.sumOf { it.size }, name)
        val names = (l.titles.values + l.sectionTitles.values + l.sections.values.flatMap { it.values }).distinct()
        if (names.isNotEmpty()) {
            val shown = names.take(6).joinToString(", ") { "\u201c$it\u201d" }
            msg += "\n\n" + context.getString(R.string.settings_layout_import_names, if (names.size > 6) "$shown\u2026" else shown)
        }
        if (result.newerSchema) msg += "\n\n" + context.getString(R.string.settings_layout_import_newer)
        if (result.dropped > 0) msg += "\n\n" + context.getString(R.string.settings_layout_import_dropped, result.dropped)
        AlertDialog
            .Builder(context)
            .setTitle(R.string.settings_layout_import_title)
            .setMessage(msg)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.settings_layout_import_action) { _, _ ->
                val saved = SettingsLayoutStore.saveImported(name, l)
                if (saved == null) {
                    Toast.makeText(context, R.string.settings_layout_limit, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, context.getString(R.string.settings_layout_imported, saved.name), Toast.LENGTH_SHORT).show()
                    onChanged()
                }
            }.show()
            .dismissWithOwner()
    }
}

private fun java.io.InputStream.readCapped(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
