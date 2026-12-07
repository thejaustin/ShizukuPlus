package af.shizuku.manager.settings

import af.shizuku.manager.R
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton

/**
 * Applies the saved layout overlay ([SettingsLayoutStore]) to an inflated settings screen, and
 * drives the in-place editing mode: long-press to drag a row, tap a row to rename it, change its
 * icon or move it to another category on the same page.
 */
object SettingsLayoutEditor {
    /** Stable id for a group: its key, or its position when the XML category has no key. */
    private fun groupId(group: PreferenceGroup): String {
        group.key?.let { return it }
        val parent = group.parent ?: return "__root__"
        for (i in 0 until parent.preferenceCount) if (parent.getPreference(i) === group) return "cat#$i"
        return "__root__"
    }

    private fun editable(pref: Preference?): Boolean =
        pref != null && pref !is PreferenceGroup && !SettingsLayoutStore.isLocked(pref.key)

    private fun walk(
        group: PreferenceGroup,
        visit: (Preference) -> Unit,
    ) {
        for (i in 0 until group.preferenceCount) {
            val p = group.getPreference(i)
            visit(p)
            if (p is PreferenceGroup) walk(p, visit)
        }
    }

    /** Applies saved edits. Returns each edited row's original title, for the editor's hint text. */
    fun apply(
        context: Context,
        screen: PreferenceGroup,
    ): Map<String, CharSequence?> {
        val originals = HashMap<String, CharSequence?>()
        walk(screen) { p -> if (editable(p)) originals[p.key] = p.title }
        val layout = SettingsLayoutStore.load()
        if (layout.isEmpty) return originals

        val rows = HashMap<String, Preference>()
        val groups = HashMap<String, PreferenceGroup>()
        groups["__root__"] = screen
        walk(screen) { p ->
            if (p is PreferenceGroup) groups[groupId(p)] = p else if (p.key != null) rows[p.key] = p
        }

        layout.titles.forEach { (k, t) -> rows[k]?.takeIf { editable(it) }?.title = t }
        layout.iconNames.forEach { (k, n) ->
            val res = SettingsLayoutStore.icons[n] ?: return@forEach
            rows[k]?.takeIf { editable(it) }?.icon = context.getDrawable(res)
        }
        layout.moves.forEach { (k, g) ->
            val pref = rows[k]?.takeIf { editable(it) } ?: return@forEach
            val target = groups[g] as? PreferenceCategory ?: return@forEach
            if (pref.parent !== target) {
                pref.parent?.removePreference(pref)
                target.addPreference(pref)
            }
        }
        layout.order.forEach { (g, keys) -> groups[g]?.let { reorder(it, keys) } }
        return originals
    }

    /** Listed rows first, in the saved order; rows the user never placed keep their relative order after. */
    private fun reorder(
        group: PreferenceGroup,
        keys: List<String>,
    ) {
        val children = (0 until group.preferenceCount).map { group.getPreference(it) }
        val sorted =
            children.sortedBy { c ->
                val i = keys.indexOf(c.key)
                if (i >= 0) i else keys.size + children.indexOf(c)
            }
        group.isOrderingAsAdded = false
        sorted.forEachIndexed { i, p -> p.order = i }
    }

    /** Expands every collapsible category so all rows can be reached while editing. */
    fun expandAll(screen: PreferenceGroup) =
        walk(screen) { if (it is CollapsiblePreferenceCategory) it.expand() }

    private fun persistOrder(group: PreferenceGroup) {
        val layout = SettingsLayoutStore.load()
        layout.order[groupId(group)] = (0 until group.preferenceCount).mapNotNull { group.getPreference(it).key }
        SettingsLayoutStore.save(layout)
    }

    /**
     * Long-press drag within a category, and tap-to-edit. Taps are swallowed while editing so rows
     * can't toggle by accident; scrolling and dragging still work.
     */
    fun attach(
        rv: RecyclerView,
        isEditing: () -> Boolean,
        onEdit: (Preference) -> Unit,
    ) {
        val touchHelper =
            ItemTouchHelper(
                object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
                    private fun prefAt(
                        rv: RecyclerView,
                        pos: Int,
                    ): Preference? = (rv.adapter as? PreferenceGroupAdapter)?.takeIf { pos >= 0 }?.getItem(pos)

                    override fun getMovementFlags(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ): Int {
                        if (!isEditing() || !editable(prefAt(recyclerView, viewHolder.bindingAdapterPosition))) return 0
                        return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
                    }

                    override fun onMove(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                        target: RecyclerView.ViewHolder,
                    ): Boolean {
                        val from = prefAt(recyclerView, viewHolder.bindingAdapterPosition) ?: return false
                        val to = prefAt(recyclerView, target.bindingAdapterPosition) ?: return false
                        val group = from.parent ?: return false
                        if (to.parent !== group || to is PreferenceGroup) return false
                        val list = (0 until group.preferenceCount).map { group.getPreference(it) }.toMutableList()
                        list.remove(from)
                        list.add(list.indexOf(to).let { if (list.indexOf(to) >= 0) it else list.size }, from)
                        group.isOrderingAsAdded = false
                        list.forEachIndexed { i, p -> p.order = i }
                        return true
                    }

                    override fun onSwiped(
                        viewHolder: RecyclerView.ViewHolder,
                        direction: Int,
                    ) = Unit

                    override fun clearView(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ) {
                        super.clearView(recyclerView, viewHolder)
                        prefAt(recyclerView, viewHolder.bindingAdapterPosition)?.parent?.let { persistOrder(it) }
                    }
                },
            )
        touchHelper.attachToRecyclerView(rv)

        val taps =
            android.view.GestureDetector(
                rv.context,
                object : android.view.GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapUp(e: MotionEvent): Boolean {
                        val child = rv.findChildViewUnder(e.x, e.y) ?: return false
                        val pos = rv.getChildAdapterPosition(child)
                        val pref = (rv.adapter as? PreferenceGroupAdapter)?.takeIf { pos >= 0 }?.getItem(pos)
                        if (editable(pref)) onEdit(pref!!)
                        return true
                    }
                },
            )
        // Added after the drag helper so a long-press drag keeps receiving its events; this only
        // takes the finger-up of a tap, which cancels the row's own click.
        rv.addOnItemTouchListener(
            object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(
                    rv: RecyclerView,
                    e: MotionEvent,
                ): Boolean {
                    if (!isEditing()) return false
                    taps.onTouchEvent(e)
                    return e.actionMasked == MotionEvent.ACTION_UP
                }
            },
        )
    }

    /** Categories on this page a row can be moved into. */
    private fun categories(screen: PreferenceGroup): List<PreferenceCategory> {
        val out = mutableListOf<PreferenceCategory>()
        walk(screen) { if (it is PreferenceCategory) out += it }
        return out
    }

    fun showEditSheet(
        context: Context,
        screen: PreferenceGroup,
        pref: Preference,
        originalTitle: CharSequence?,
        onChanged: () -> Unit,
    ) {
        val key = pref.key ?: return
        val dp = context.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val layout = SettingsLayoutStore.load()
        val dialog = BottomSheetDialog(context)

        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
            }
        fun label(text: Int) =
            TextView(context).apply {
                setText(text)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                setPadding(0, pad / 2, 0, pad / 4)
            }

        root.addView(label(R.string.settings_layout_name))
        val nameField =
            EditText(context).apply {
                setText(pref.title)
                hint = originalTitle
                setSingleLine()
            }
        root.addView(nameField)

        root.addView(label(R.string.settings_layout_icon))
        var chosenIcon = layout.iconNames[key]
        val grid = GridLayout(context).apply { columnCount = 7 }
        val cells = HashMap<String, ImageView>()
        fun mark() = cells.forEach { (n, v) -> v.alpha = if (chosenIcon == null || chosenIcon == n) 1f else 0.35f }
        SettingsLayoutStore.icons.forEach { (name, res) ->
            val cell =
                ImageView(context).apply {
                    setImageResource(res)
                    contentDescription = name
                    setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                    layoutParams = GridLayout.LayoutParams().apply { width = (44 * dp).toInt(); height = (44 * dp).toInt() }
                    setOnClickListener {
                        chosenIcon = name
                        mark()
                    }
                }
            cells[name] = cell
            grid.addView(cell)
        }
        mark()
        root.addView(grid)

        val cats = categories(screen)
        var newCategory: PreferenceCategory? = null
        val moveButton =
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.settings_layout_move, pref.parent?.title ?: "")
                isEnabled = cats.size > 1
                setOnClickListener {
                    val names = cats.map { it.title?.toString() ?: it.key ?: "?" }.toTypedArray()
                    AlertDialog
                        .Builder(context)
                        .setTitle(R.string.settings_layout_move_title)
                        .setItems(names) { _, i ->
                            newCategory = cats[i]
                            text = context.getString(R.string.settings_layout_move, names[i])
                        }.show()
                }
            }
        root.addView(moveButton)

        val buttons =
            LinearLayout(context).apply {
                gravity = Gravity.END
                setPadding(0, pad / 2, 0, 0)
            }
        buttons.addView(
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.settings_layout_reset_item)
                setOnClickListener {
                    SettingsLayoutStore.resetItem(key)
                    dialog.dismiss()
                    onChanged()
                }
            },
        )
        buttons.addView(
            MaterialButton(context).apply {
                setText(R.string.settings_layout_save)
                setOnClickListener {
                    val l = SettingsLayoutStore.load()
                    val typed = nameField.text.toString().trim()
                    if (typed.isEmpty() || typed == originalTitle?.toString()) l.titles.remove(key) else l.titles[key] = typed
                    chosenIcon?.let { l.iconNames[key] = it } ?: l.iconNames.remove(key)
                    newCategory?.takeIf { it !== pref.parent }?.let { target ->
                        l.moves[key] = groupId(target)
                        // Placed last in its new category until the user drags it.
                        l.order[groupId(target)] =
                            (0 until target.preferenceCount).mapNotNull { target.getPreference(it).key } + key
                    }
                    SettingsLayoutStore.save(l)
                    dialog.dismiss()
                    onChanged()
                }
            },
        )
        root.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setContentView(root)
        dialog.show()
    }
}
