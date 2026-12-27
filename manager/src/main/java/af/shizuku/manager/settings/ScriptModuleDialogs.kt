package af.shizuku.manager.settings

import af.shizuku.manager.R
import af.shizuku.manager.scripting.ModuleRefusedException
import af.shizuku.manager.scripting.PendingModule
import af.shizuku.manager.scripting.ScriptModuleInfo
import af.shizuku.manager.scripting.ScriptModulePackage
import android.content.Context
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/** Text and dialogs shared by the module list, its install review and a module's own page. */
internal object ScriptModuleDialogs {
    private const val MAX_SHOWN = 200_000

    fun refusal(
        ctx: Context,
        e: Exception,
    ): String =
        when ((e as? ModuleRefusedException)?.reason) {
            ModuleRefusedException.Reason.NOT_A_ZIP -> ctx.getString(R.string.script_module_error_not_zip)
            ModuleRefusedException.Reason.NO_MODULE_PROP -> ctx.getString(R.string.script_module_error_not_module)
            ModuleRefusedException.Reason.NESTED -> ctx.getString(R.string.script_module_error_nested)
            ModuleRefusedException.Reason.BAD_PROP -> ctx.getString(R.string.script_module_error_bad_prop)
            ModuleRefusedException.Reason.UNSAFE_PATH -> ctx.getString(R.string.script_module_error_unsafe)
            ModuleRefusedException.Reason.TOO_BIG -> ctx.getString(R.string.script_module_error_too_big)
            null -> ctx.getString(R.string.addon_error_other, e.message ?: e.javaClass.simpleName)
        }

    fun byline(
        ctx: Context,
        info: ScriptModuleInfo,
    ): String =
        when {
            info.author.isEmpty() -> info.version
            info.version.isEmpty() -> info.author
            else -> ctx.getString(R.string.script_module_byline, info.version, info.author)
        }

    /** Parts of the module Shizuku+ doesn't run yet, or null. */
    fun unsupported(
        ctx: Context,
        info: ScriptModuleInfo,
    ): String? {
        val parts =
            listOfNotNull(
                ctx.getString(R.string.script_module_unsupported_service).takeIf { info.hasService },
                ctx.getString(R.string.script_module_unsupported_web).takeIf { info.hasWebUi },
            )
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun reviewMessage(
        ctx: Context,
        pending: PendingModule,
    ): String {
        val info = pending.info
        val old = pending.replaces?.info
        val changed = pending.changes.filterValues { it != PendingModule.Change.SAME }.size
        return listOfNotNull(
            byline(ctx, info).ifEmpty { null },
            info.description.ifEmpty { null },
            when {
                old == null -> null
                changed == 0 -> ctx.getString(R.string.script_module_review_same)
                info.versionCode < old.versionCode -> ctx.getString(R.string.script_module_review_older, old.version)
                else -> ctx.resources.getQuantityString(R.plurals.script_module_review_changed, changed, changed, old.version)
            },
            ctx.getString(R.string.script_module_warning),
            unsupported(ctx, info),
        ).joinToString("\n\n")
    }

    /** Names for the file list; an update lists what changed first. */
    fun fileRows(
        ctx: Context,
        pending: PendingModule,
    ): List<Pair<String, String>> {
        val update = pending.replaces != null
        return pending.changes.entries
            .sortedBy { update && it.value == PendingModule.Change.SAME }
            .map { (path, change) ->
                val label =
                    when {
                        !update || change == PendingModule.Change.SAME -> path
                        change == PendingModule.Change.NEW -> ctx.getString(R.string.script_module_file_new, path)
                        change == PendingModule.Change.CHANGED -> ctx.getString(R.string.script_module_file_changed, path)
                        else -> ctx.getString(R.string.script_module_file_removed, path)
                    }
                path to label
            }
    }

    /** What to show for [path]: the changes when it's an update of a text file, else the whole file. */
    fun fileText(
        ctx: Context,
        pending: PendingModule,
        path: String,
    ): String {
        val new = File(pending.dir, path)
        val old = pending.replaces?.let { File(it.dir, path) }
        return if (pending.changes[path] == PendingModule.Change.CHANGED && old != null && readable(old) && readable(new)) {
            ScriptModulePackage.diff(old.readText(), new.readText())
        } else {
            fileText(ctx, if (new.isFile) new else old ?: new)
        }
    }

    fun fileText(
        ctx: Context,
        file: File,
    ): String =
        when {
            !ScriptModulePackage.isText(file) -> ctx.getString(R.string.script_module_file_binary)
            // Never cut quietly: the part left out could be the part that matters.
            file.length() > MAX_SHOWN -> ctx.getString(R.string.script_module_file_cut) + "\n\n" + file.reader().use { r -> CharArray(MAX_SHOWN).let { String(it, 0, r.read(it).coerceAtLeast(0)) } }
            else -> file.readText()
        }

    private fun readable(file: File) = file.length() <= MAX_SHOWN && ScriptModulePackage.isText(file)

    fun monospace(ctx: Context): TextView =
        TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 3, pad, pad / 3)
        }

    fun textDialog(
        ctx: Context,
        title: String,
        text: String,
    ): MaterialAlertDialogBuilder {
        val view = ScrollView(ctx).apply { addView(monospace(ctx).also { it.text = text }, ViewGroup.LayoutParams(-1, -2)) }
        return MaterialAlertDialogBuilder(ctx).setTitle(title).setView(view)
    }
}
