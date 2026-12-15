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
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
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

    /** setSummary() throws on rows with a summary provider, and switches/lists drive their own text. */
    private fun summaryEditable(pref: Preference): Boolean =
        pref.summaryProvider == null &&
            pref !is androidx.preference.TwoStatePreference &&
            pref !is androidx.preference.ListPreference &&
            pref !is androidx.preference.MultiSelectListPreference

    /** Marks our delegate so it isn't wrapped twice; the row's own delegate (RecyclerView's) is kept underneath. */
    private open class MoveDelegate : AccessibilityDelegateCompat()

    /** Section headers can be renamed (not moved or re-iconed). */
    private fun renamable(pref: Preference?): Boolean = pref is PreferenceCategory && !SettingsLayoutStore.isLocked(pref.key)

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

    /**
     * Applies saved edits to a page. [showAll] keeps rows that were moved to another page, so a
     * shortcut can still reach the original. Returns each row's original title, for the editor.
     */
    fun apply(
        context: Context,
        fragmentClass: String,
        screen: PreferenceGroup,
        showAll: Boolean,
        editing: Boolean = false,
        openOriginal: (SettingsSearchEngine.SettingItem) -> Unit,
    ): Map<String, CharSequence?> {
        val pageId = SettingsPages.idOf(fragmentClass) ?: return emptyMap()
        val originals = HashMap<String, CharSequence?>()
        walk(screen) { p -> if (editable(p) || renamable(p)) originals[p.key] = p.title }
        val layout = SettingsLayoutStore.load()
        if (layout.isEmpty) return originals

        layout.sections[pageId]?.forEach { (id, title) ->
            screen.addPreference(
                PreferenceCategory(context).apply {
                    key = SettingsLayoutStore.SECTION_PREFIX + id
                    this.title = title
                },
            )
        }

        val rows = HashMap<String, Preference>()
        val groups = HashMap<String, PreferenceGroup>()
        groups["__root__"] = screen
        walk(screen) { p ->
            if (p is PreferenceGroup) {
                groups[groupId(p)] = p
            } else if (p.key != null) {
                rows[p.key] = p
            }
        }

        layout.titles.forEach { (k, t) -> rows[k]?.takeIf { editable(it) }?.title = t }
        layout.summaries.forEach { (k, t) -> rows[k]?.takeIf { editable(it) && summaryEditable(it) }?.summary = t }
        layout.sectionTitles.forEach { (k, t) -> (groups[k] as? PreferenceCategory)?.title = t }
        layout.collapsed.forEach { (k, c) -> (groups[k] as? CollapsiblePreferenceCategory)?.applyDefaultExpanded(!c) }
        layout.iconNames.forEach { (k, n) ->
            val res = SettingsLayoutStore.icons[n] ?: return@forEach
            rows[k]?.takeIf { editable(it) }?.icon = context.getDrawable(res)
        }
        layout.moves.forEach { (k, dest) ->
            val pref = rows[k]?.takeIf { editable(it) } ?: return@forEach
            val destPage = if ('#' in dest) dest.substringBefore('#') else pageId
            if (destPage != pageId) {
                // Lives on another page now; it shows here only as a shortcut over there.
                if (!showAll) removeAndPruneParent(pref)
                return@forEach
            }
            val target = groups[dest.substringAfter('#')] as? PreferenceCategory ?: return@forEach
            if (pref.parent !== target) {
                // Rows the page hid because they don't apply here must stay hidden after the move.
                val oldParent = pref.parent
                val unavailable =
                    if (oldParent is CollapsiblePreferenceCategory) {
                        pref.key?.let { oldParent.isChildUnavailable(it) } == true
                    } else {
                        !pref.isVisible
                    }
                oldParent?.removePreference(pref)
                target.addPreference(pref)
                if (unavailable) {
                    pref.setAvailable(false)
                } else if (target !is CollapsiblePreferenceCategory) {
                    // A collapsed section hides its rows; a plain one never un-hides them.
                    pref.isVisible = true
                }
            }
        }
        layout.moves.forEach { (k, dest) ->
            if ('#' !in dest || dest.substringBefore('#') != pageId) return@forEach
            val item = SettingsSearchEngine.findItemByKey(context, k) ?: return@forEach
            if (item.fragmentClass == fragmentClass) return@forEach
            val target = groups[dest.substringAfter('#')] as? PreferenceCategory ?: return@forEach
            val shortcut = shortcutRow(context, item, layout, openOriginal)
            originals[shortcut.key] = item.title
            target.addPreference(shortcut)
        }
        layout.order.forEach { (g, keys) -> groups[g]?.let { reorder(it, keys) } }
        if (layout.hidden.isNotEmpty()) {
            val hiddenBadge = context.getString(R.string.settings_layout_hidden_badge)
            layout.hidden.forEach { k ->
                val pref = rows[k]?.takeIf { editable(it) } ?: return@forEach
                if (!showAll && !editing) {
                    removeAndPruneParent(pref)
                } else if (editing) {
                    if (summaryEditable(pref)) {
                        pref.summary = hiddenBadge
                    } else {
                        pref.title = "${pref.title} · $hiddenBadge"
                    }
                }
            }
        }
        return originals
    }

    private fun shortcutRow(
        context: Context,
        item: SettingsSearchEngine.SettingItem,
        layout: SettingsLayout,
        openOriginal: (SettingsSearchEngine.SettingItem) -> Unit,
    ): Preference {
        val k = item.key!!
        return Preference(context).apply {
            key = SettingsLayoutStore.SHORTCUT_PREFIX + k
            title = layout.titles[k] ?: item.title
            summary = item.summary
            val res = layout.iconNames[k]?.let { SettingsLayoutStore.icons[it] } ?: item.iconResId
            if (res != 0) icon = context.getDrawable(res)
            isPersistent = false
            setOnPreferenceClickListener {
                openOriginal(item)
                true
            }
        }
    }

    /** Takes a row out of its section, and hides the section too if that left it empty. */
    private fun removeAndPruneParent(pref: Preference) {
        val parent = pref.parent ?: return
        parent.removePreference(pref)
        if (parent is PreferenceCategory && parent.preferenceCount == 0) parent.isVisible = false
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
        walk(screen) { if (it is CollapsiblePreferenceCategory) it.expandForEditing() }

    /** Children in display order; getPreference(i) can lag a just-changed order until the adapter resyncs. */
    private fun children(group: PreferenceGroup): List<Preference> =
        (0 until group.preferenceCount).map { group.getPreference(it) }.sortedBy { it.order }

    /** Puts [pref] at [index] among its siblings. */
    private fun moveTo(
        group: PreferenceGroup,
        pref: Preference,
        index: Int,
    ): Boolean {
        val list = children(group).toMutableList()
        if (!list.remove(pref)) return false
        list.add(index.coerceIn(0, list.size), pref)
        group.isOrderingAsAdded = false
        list.forEachIndexed { i, p -> p.order = i }
        return true
    }

    /** Moves a row one place for TalkBack and switch access, where dragging isn't possible. */
    private fun moveBy(
        pref: Preference,
        delta: Int,
    ): Boolean {
        val group = pref.parent ?: return false
        val list = children(group)
        val target = list.getOrNull(list.indexOf(pref) + delta) ?: return false
        if (target is PreferenceGroup || !editable(target)) return false
        if (!moveTo(group, pref, list.indexOf(target))) return false
        persistOrder(group)
        return true
    }

    private fun persistOrder(group: PreferenceGroup) {
        val id = groupId(group)
        val keys = children(group).mapNotNull { it.key }
        SettingsLayoutStore.update { it.copy(order = it.order + (id to keys)) }
    }

    /**
     * Long-press drag within a category, and tap-to-edit. Taps are swallowed while editing so rows
     * can't toggle by accident; scrolling and dragging still work.
     */
    fun attach(
        rv: RecyclerView,
        isEditing: () -> Boolean,
        prefAtPosition: (Int) -> Preference?,
        onMoved: () -> Unit,
        onEdit: (Preference) -> Unit,
    ) {
        val touchHelper =
            ItemTouchHelper(
                object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
                    private fun prefAt(
                        rv: RecyclerView,
                        pos: Int,
                    ): Preference? = if (pos >= 0) prefAtPosition(pos) else null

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
                        val list = children(group)
                        val toIdx = list.indexOf(to)
                        if (toIdx < 0 || from === to) return false
                        return moveTo(group, from, toIdx)
                    }

                    override fun onSwiped(
                        viewHolder: RecyclerView.ViewHolder,
                        direction: Int,
                    ) = Unit

                    private var dragGroup: PreferenceGroup? = null

                    override fun onSelectedChanged(
                        viewHolder: RecyclerView.ViewHolder?,
                        actionState: Int,
                    ) {
                        super.onSelectedChanged(viewHolder, actionState)
                        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                            dragGroup = prefAt(rv, viewHolder.bindingAdapterPosition)?.parent
                        }
                    }

                    override fun clearView(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ) {
                        super.clearView(recyclerView, viewHolder)
                        dragGroup?.let { persistOrder(it) }
                        dragGroup = null
                    }
                },
            )
        touchHelper.attachToRecyclerView(rv)

        val upId = R.id.action_move_card_up
        val downId = R.id.action_move_card_down
        rv.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    val existing = ViewCompat.getAccessibilityDelegate(view)
                    if (existing is MoveDelegate) return
                    ViewCompat.setAccessibilityDelegate(
                        view,
                        object : MoveDelegate() {
                            private fun pref() = rv.getChildAdapterPosition(view).takeIf { it >= 0 }?.let(prefAtPosition)

                            override fun onInitializeAccessibilityNodeInfo(
                                host: View,
                                info: AccessibilityNodeInfoCompat,
                            ) {
                                (existing ?: AccessibilityDelegateCompat()).onInitializeAccessibilityNodeInfo(host, info)
                                if (!isEditing() || !editable(pref())) return
                                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(upId, host.context.getString(R.string.settings_layout_move_up)))
                                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(downId, host.context.getString(R.string.settings_layout_move_down)))
                            }

                            override fun performAccessibilityAction(
                                host: View,
                                action: Int,
                                args: android.os.Bundle?,
                            ): Boolean {
                                val p = pref()
                                if (isEditing() && editable(p) && (action == upId || action == downId)) {
                                    if (moveBy(p!!, if (action == upId) -1 else 1)) onMoved()
                                    return true
                                }
                                return (existing ?: AccessibilityDelegateCompat()).performAccessibilityAction(host, action, args)
                            }
                        },
                    )
                }

                override fun onChildViewDetachedFromWindow(view: View) = Unit
            },
        )

        val taps =
            android.view.GestureDetector(
                rv.context,
                object : android.view.GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapUp(e: MotionEvent): Boolean {
                        val child = rv.findChildViewUnder(e.x, e.y) ?: return false
                        val pos = rv.getChildAdapterPosition(child)
                        val pref = if (pos >= 0) prefAtPosition(pos) else null
                        if (editable(pref) || renamable(pref)) onEdit(pref!!)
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
                    return e.actionMasked == MotionEvent.ACTION_UP && rv.scrollState != RecyclerView.SCROLL_STATE_DRAGGING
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

    private class Target(
        val pageId: String,
        val groupId: String,
        val label: String,
    )

    private fun renameSection(
        context: Context,
        key: String,
        pref: Preference,
        originalTitle: CharSequence?,
        onChanged: () -> Unit,
    ) {
        val input =
            EditText(context).apply {
                setText(pref.title)
                hint = originalTitle
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(SettingsLayoutRules.MAX_TITLE))
            }
        AlertDialog
            .Builder(context)
            .setTitle(R.string.settings_layout_rename_section)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.settings_layout_reset_item) { _, _ ->
                SettingsLayoutStore.update { it.copy(sectionTitles = it.sectionTitles - key) }
                onChanged()
            }.setPositiveButton(R.string.settings_layout_save) { _, _ ->
                val typed = input.text.toString().trim()
                SettingsLayoutStore.update {
                    it.copy(
                        sectionTitles =
                            if (typed.isEmpty() || typed == originalTitle?.toString()) it.sectionTitles - key else it.sectionTitles + (key to typed),
                    )
                }
                onChanged()
            }.show()
            .dismissWithOwner()
    }

    private val drafts = mutableMapOf<String, Pair<String, String>>()

    fun showEditSheet(
        context: Context,
        fragmentClass: String,
        screen: PreferenceGroup,
        pref: Preference,
        originalTitle: CharSequence?,
        onChanged: () -> Unit,
    ) {
        val key = pref.key?.removePrefix(SettingsLayoutStore.SHORTCUT_PREFIX) ?: return
        val pageId = SettingsPages.idOf(fragmentClass) ?: return
        if (pref is PreferenceCategory) {
            renameSection(context, key, pref, originalTitle, onChanged)
            return
        }
        val dp = context.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val layout = SettingsLayoutStore.load()
        val dialog = BottomSheetDialog(context)
        // One UI rounds sheets and buttons more than stock M3, so match it when that theme is on.
        val oneUi =
            af.shizuku.manager.ShizukuSettings
                .isOneUiThemeEnabled()
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return@setOnShowListener
            val r = (if (oneUi) 30 else 28) * dp
            sheet.background =
                android.graphics.drawable.GradientDrawable().apply {
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setColor(
                        com.google.android.material.color.MaterialColors
                            .getColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow, 0),
                    )
                }
        }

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

        root.addView(
            TextView(context).apply {
                text = originalTitle ?: pref.title
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            },
        )
        root.addView(label(R.string.settings_layout_name))
        val nameField =
            EditText(context).apply {
                setText(pref.title)
                hint = originalTitle
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(SettingsLayoutRules.MAX_TITLE))
            }
        root.addView(nameField)

        val canDescribe = summaryEditable(pref)
        if (canDescribe) root.addView(label(R.string.settings_layout_description))
        val originalSummary = if (layout.summaries[key] == null) pref.summary?.toString() else null
        val summaryField =
            EditText(context).apply {
                setText(layout.summaries[key] ?: pref.summary)
                hint = originalSummary
                minLines = 1
                maxLines = 4
                filters = arrayOf(android.text.InputFilter.LengthFilter(SettingsLayoutRules.MAX_SUMMARY))
            }
        if (canDescribe) root.addView(summaryField)
        // A rotation dismisses the sheet; keep what was typed so reopening the row picks it up.
        val draftKey = "$pageId/$key"
        drafts.remove(draftKey)?.let { (n, d) ->
            nameField.setText(n)
            summaryField.setText(d)
        }
        dialog.setOnDismissListener {
            if ((context as? android.app.Activity)?.isChangingConfigurations == true) {
                drafts[draftKey] = nameField.text.toString() to summaryField.text.toString()
            }
        }

        root.addView(label(R.string.settings_layout_icon))
        var chosenIcon = layout.iconNames[key]
        val grid = GridLayout(context).apply { columnCount = 7 }
        val cells = HashMap<String, ImageView>()
        val selectedBg =
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(
                    com.google.android.material.color.MaterialColors
                        .getColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0),
                )
            }

        fun mark() = cells.forEach { (n, v) -> v.background = if (chosenIcon == n) selectedBg.constantState?.newDrawable() else null }
        SettingsLayoutStore.icons.forEach { (name, res) ->
            val cell =
                ImageView(context).apply {
                    setImageResource(res)
                    contentDescription = name
                    setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                    layoutParams =
                        GridLayout.LayoutParams().apply {
                            width = (44 * dp).toInt()
                            height = (44 * dp).toInt()
                        }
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

        // Every section a row can go to: this page's (including unkeyed ones), other pages' keyed
        // sections and the user's own, plus "new section".
        val targets = mutableListOf<Target>()
        categories(screen).forEach { c -> targets += Target(pageId, groupId(c), c.title?.toString() ?: c.key ?: "?") }
        val here = targets.map { it.groupId }.toSet()
        SettingsSearchEngine.categories(context).filter { it.fragmentClass != fragmentClass }.forEach {
            val page = SettingsPages.idOf(it.fragmentClass) ?: return@forEach
            targets += Target(page, it.key, "${SettingsSearchEngine.pageName(it.fragmentClass)} › ${it.title}")
        }
        layout.sections.filterKeys { it != pageId }.forEach { (frag, secs) ->
            secs.forEach { (id, title) ->
                targets += Target(frag, SettingsLayoutStore.SECTION_PREFIX + id, "${SettingsSearchEngine.pageName(SettingsPages.classOf(frag) ?: frag)} › $title")
            }
        }
        var newTarget: Target? = null
        var newSectionName: String? = null
        val moveButton =
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.settings_layout_move, pref.parent?.title ?: "")
                setOnClickListener {
                    val names = (targets.map { it.label } + context.getString(R.string.settings_layout_new_section)).toTypedArray()
                    AlertDialog
                        .Builder(context)
                        .setTitle(R.string.settings_layout_move_title)
                        .setItems(names) { _, i ->
                            if (i < targets.size) {
                                newTarget = targets[i]
                                newSectionName = null
                                text = context.getString(R.string.settings_layout_move, names[i])
                            } else {
                                val input =
                                    EditText(context).apply {
                                        setSingleLine()
                                        filters = arrayOf(android.text.InputFilter.LengthFilter(SettingsLayoutRules.MAX_TITLE))
                                    }
                                AlertDialog
                                    .Builder(context)
                                    .setTitle(R.string.settings_layout_new_section)
                                    .setView(input)
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton(android.R.string.ok) { _, _ ->
                                        val n = input.text.toString().trim()
                                        if (n.isNotEmpty()) {
                                            newSectionName = n
                                            newTarget = null
                                            text = context.getString(R.string.settings_layout_move, n)
                                        }
                                    }.show()
                                    .dismissWithOwner()
                            }
                        }.show()
                        .dismissWithOwner()
                }
            }
        root.addView(moveButton)

        val isHidden = key in layout.hidden
        val hideButton =
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                cornerRadius = (if (oneUi) 40 else 20) * dp.toInt()
                setText(if (isHidden) R.string.settings_layout_unhide_item else R.string.settings_layout_hide_item)
                setOnClickListener {
                    SettingsLayoutStore.update { cur ->
                        cur.copy(hidden = if (isHidden) cur.hidden - key else cur.hidden + key)
                    }
                    dialog.dismiss()
                    onChanged()
                }
            }
        root.addView(hideButton)

        val buttons =
            LinearLayout(context).apply {
                gravity = Gravity.END
                setPadding(0, pad / 2, 0, 0)
            }
        buttons.addView(
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                cornerRadius = (if (oneUi) 40 else 20) * dp.toInt()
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
                cornerRadius = (if (oneUi) 40 else 20) * dp.toInt()
                setText(R.string.settings_layout_save)
                setOnClickListener {
                    val typed = nameField.text.toString().trim()
                    val typedSummary = summaryField.text.toString().trim()
                    SettingsLayoutStore.update { cur ->
                        var l = cur
                        l = l.copy(titles = if (typed.isEmpty() || typed == originalTitle?.toString()) l.titles - key else l.titles + (key to typed))
                        val summaryUnchanged = typedSummary == (layout.summaries[key] ?: pref.summary?.toString().orEmpty())
                        if (canDescribe && !summaryUnchanged) {
                            l = l.copy(summaries = if (typedSummary.isEmpty()) l.summaries - key else l.summaries + (key to typedSummary))
                        }
                        l = l.copy(iconNames = chosenIcon?.let { l.iconNames + (key to it) } ?: (l.iconNames - key))
                        newSectionName?.let { name ->
                            val id = System.currentTimeMillis().toString(36)
                            l = l.copy(sections = l.sections + (pageId to ((l.sections[pageId] ?: emptyMap()) + (id to name))))
                            newTarget = Target(pageId, SettingsLayoutStore.SECTION_PREFIX + id, name)
                        }
                        newTarget?.let { t ->
                            // Same-page moves keep the plain group id; other pages (and shortcut rows, whose home page differs) use "<pageId>#<group>".
                            val isShortcut = pref.key?.startsWith(SettingsLayoutStore.SHORTCUT_PREFIX) == true
                            l = l.copy(moves = l.moves + (key to if (t.pageId == pageId && !isShortcut) t.groupId else "${t.pageId}#${t.groupId}"))
                            // Placed last in its new section until the user drags it.
                            if (t.pageId == pageId && t.groupId in here) {
                                walk(screen) { g ->
                                    if (g is PreferenceGroup && groupId(g) == t.groupId) {
                                        l = l.copy(order = l.order + (t.groupId to (children(g).mapNotNull { it.key } - pref.key!! + pref.key!!)))
                                    }
                                }
                            }
                        }
                        l
                    }
                    dialog.dismiss()
                    onChanged()
                }
            },
        )
        root.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setContentView(root)
        dialog.show()
        dialog.dismissWithOwner()
    }
}
