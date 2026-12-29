# ShizukuPlus nav / submenu / edit-mode research (2026-12-18)

Code read: worktree plugin-blockers, branch feat/sentry-plugin-system (read-only).
Paths below are under manager/src/main/java/af/shizuku/manager/ unless noted.
Offline sources: ~/m3-corpus/md/components__{navigation-bar,toolbars,button-groups,split-button,segmented-buttons,tabs,bottom-sheets,snackbar}.md.
Platform-pattern claims (iOS, One UI, Chrome, Firefox, Pixel QS) come from my own knowledge, NOT verified on the web this pass. Verify on device or by search before citing in public.

## 1. Current state

### 1.1 Key finding
The app already has most of the pieces. The pain is that they are scattered over 3 entry points, one of them (in-bar drag) is only live on Home in edit mode, and the sheet is missing label mode, undo, reset and a swap action. A redesign is mostly CONSOLIDATION, not new machinery.

### 1.2 Where nav is edited today
| Entry | Path | Taps to open the editor |
|---|---|---|
| E1 | Settings -> Personalization -> "Floating nav" category -> "Tabs" row (settings/PersonalizationSettingsFragment.kt:581, xml settings_personalization.xml:319) | 4 (open Settings tab, Personalization, scroll, Tabs row); needs `floating_nav_enabled` on |
| E2 | Long-press any nav tab -> PopupMenu (shortcuts + "Customize") -> NavCustomizerSheet (widget/FloatingNavBar.kt:374-410) | 2 (long-press, Customize) |
| E3 | Home edit mode (long-press a card or Edit) -> bar tabs become draggable sideways; tap a tab in edit mode opens the sheet (FloatingNavBar.kt:1083-1160, TabDrag at 1289) | 1 hold + drag. Home only; edit mode off elsewhere |

Screens in the path for the full "settings" route: Home/any -> SettingsActivity -> PersonalizationSettingsFragment -> NavCustomizerSheet (bottom sheet). Label mode is NOT in the sheet; it is a ListPreference (floating_nav_label_modes: Selected only / Always / Icons only) in the Personalization page. Style is in both (sheet chips + list pref dialog). Autohide only in the page.

### 1.3 Step counts (from the sheet, NavCustomizerSheet.kt)
- Reorder one tab: E2 = long-press, tap Customize, drag row (or up/down buttons) = 3 actions. E3 = 1 drag, but only on Home in edit mode. Each drag/move persists immediately (persist()), no undo.
- Swap tab X for tab Y when bar has 5 (max 5, min 2; addTab refuses at 5): long-press, Customize, remove X (min 2 enforced), scroll to "Available", add Y, then move Y to X's slot (add appends at end) = 5-6 actions. No "replace" action.
- Change label mode or autohide: leave sheet, go to Settings -> Personalization (E1 path, 4+ taps). Not reachable from long-press.
- Presets (5 chips) exist and live preview (LiveBarPreview, line 349) exists. Both good. Missing: undo, reset-to-default, label mode, preview of label mode.
- Sheet is one scroll column: header, presets row (scrolls horizontally), style chips (scrolls), preview, active list, available list. On a phone the preview scrolls out of view while you drag rows near the bottom. That is part of "convoluted".
- Plugins tab is hidden unless Experimental modules/plugins is on (FloatingNavBar.kt:171, sheet line ~148).

### 1.4 What the nav can hold (ALL_TABS, FloatingNavBar.kt:100-127)
home, apps, hub, doctor, terminal, plugins (experimental), settings. 7 total, 2-5 shown.
Each TabSpec already carries `shortcuts` (long-press popup): home -> Doctor, Terminal; apps -> Permission manager, App profiles, Backup; hub -> Device control, Scripting; doctor -> Root compat; terminal -> Scripting; settings -> Root compat, Doctor; plugins -> none.

Destinations that exist but are NOT nav-able (only reachable via home cards, shortcuts or settings): Permission manager, App profiles, App backup, Device control, Scripting, Root compatibility, Activity log, Knowledgebase, About, and every Settings sub-page (Personalization, Behavior, Advanced, Developer, Experimental, Modules, Root, About: ids in settings/SettingsLayoutModel.kt SettingsPages). 31 *Activity classes in total.

### 1.5 Home cards
- Edit mode: HomeEditMode (home/HomeEditMode.kt). Entered by long-press/drag on a card (HomeActivity.kt:880-900, `enteredByHold`) or the Edit action; "Done" button exits (HomeActivity.kt:396). Lock option (`isHomeLayoutLocked`) blocks entering.
- In edit mode each card gets a drag handle + remove/"+" toggle (R.id.drag_handle, R.id.remove_btn). Hidden cards stay visible in edit mode dimmed with "+" to restore. That is in-place and good.
- Undo snackbar after a card move (HomeActivity.kt:951 `home_card_moved_undo`). No undo for hide/unhide. "Restore default" is a confirm DIALOG (HomeActivity.kt:396-405), the opposite of the undo-snackbar direction.
- Special-case cards: Backup (opt-in flag), Plugins (flag), others via hidden set (HomeAdapter.kt:119-135).
- Compact/title-only card variants exist (HomeCompact.kt, HomeTitleOnly.kt, experimental).
- No per-card mini-settings and no quick-action buttons beyond each card's own content.
- Settings pages have their own layout editor (SettingsLayoutEditor/Store/Profiles, SettingsActivity.toggleLayoutEditing line 106, experimental). So there are three "edit" idioms: Home edit mode, nav sheet, settings layout editing. Different entry, different exit, different undo.

### 1.6 In-page sub-navigation today
- Settings: no tabs/chips. Pages are drill-down (Fragment back stack) + search; reselecting the Settings tab pops to root (FloatingNavBar.kt:~410).
- Plugins (ModulesPluginsActivity): is a SettingsActivity with PluginsSettingsFragment root. A preference list, no sub-nav.
- Service Doctor (settings/ServiceDoctorActivity.kt): single scroll page, no tabs/chips (only a single-choice dialog for helper notifications).
- Apps (management/ApplicationManagementActivity.kt:244): ChipGroup filter row (R.id.filter_chip_group).
- System Hub (home/compose/SystemHubScreens.kt:743-857): FilterChips.
- Permission manager / backup / profiles: some Chip/ButtonGroup use (grep hits).
- Existing connected button groups: ConnectedButtonGroupPreference, IntegerConnectedButtonGroupPreference in settings/ (the owner's preferred toggle pattern).
- Gap: Settings and Doctor are long scrolls with no in-page jump nav.

### 1.7 ObtainiumPlus comparison (~/projects/ObtainiumPlus-redo)
- lib/components/nav/plus_floating_nav_bar.dart: stretchy two-edge indicator (leading edge fast, trailing 25% delayed), icon bounce, badges. NO edit mode, NO long-press.
- Customization there is a Settings layout customizer sheet (settings/settings_layout_customizer_sheet.dart, 445 lines) and connected_choice_group.dart (2-4 options connected group, 5+ becomes a button opening a radio sheet; selected segment goes fully round on spatialFast spring). That choice group is the right model for label mode and style (4 styles, 3 label modes).
- So the "nicer" part in Obtainium is the motion; Shizuku+ already has more nav customisation. Reuse the connected-choice rule (<=4 connected, else sheet) as a shared rule.

## 2. Research findings

### 2.1 M3 / M3E rules (corpus)
- Navigation bar: 3-5 destinations of equal importance; destinations constant across screens; compact + medium windows (components__navigation-bar.md lines 4-8). Flexible nav bar (May 2025) is shorter and has horizontal items in medium windows. Our 2-5 range is already looser than the spec's 3-5; do not allow more than 5. A 2-tab bar is questionable, so keep 2 but nudge (hint text "3-5 recommended").
- Toolbars: floating toolbar (horizontal or vertical, standard or vibrant, can hold many elements, can pair with a FAB) and docked toolbar (replaces bottom app bar). Neither is a nav bar replacement; they hold actions (components__toolbars.md 16-31). A floating toolbar is the natural home for edit-mode actions: Undo, Reset, Done. Use it as the in-place edit bar (appears over the nav bar while editing).
- Button groups: connected group replaces segmented button; single/multi/selection-required; shape morph on press and selection; works at XS-XL (components__button-groups.md 4-26). Segmented buttons "no longer recommended" (components__segmented-buttons.md line 4; they allowed 2-5 segments, line 192). So: label mode, style and tab-count are connected button groups.
- Split button: a main action + menu of related actions, menu icon spins/morphs on activate (components__split-button.md 4-9). Fit: "Run check" + menu (Logs, Export) on Doctor; "Start" + menu (method) on Home server card.
- Tabs: group content into categories; primary vs secondary; scrollable so can have many; do not use for sequential content; avoid swipeable list items inside swipe-tab content (components__tabs.md 4-8, 242, 309). Use for peer views of the SAME data (e.g. Apps: All / Granted / Not granted), not for jumping around a long settings list.
- Chips: filters/suggestions. Fine for filters (Apps), not for primary navigation.
- Bottom sheet: modal = scrim, standard = no scrim; optional drag handle with 48 dp hit target; max width 640 dp (components__bottom-sheets.md 6-23). A STANDARD (non-modal) sheet is the right host for a live-edit surface because the real bar stays visible and interactive above it. Our NavCustomizerSheet is a modal BottomSheetDialogFragment, so the real bar is hidden under the scrim; hence they built LiveBarPreview. A standard sheet or in-place edit removes the need for a fake preview.
- Snackbar: optional single action; can be non-dismissive (components__snackbar.md 6-19). Undo belongs here, not in a confirm dialog.
- Corpus has no entry for drag-to-reorder or edit mode: a gap in M3. Use platform precedent below.

### 2.2 Edit-in-place patterns (platform precedent, from memory)
- Android quick settings editor: edit pencil -> tiles show handles, drag within grid, an "available tiles" area below, labelled; tile add by tap or drag; done exits. Reset in overflow. Applies to the 'tray' idea.
- iOS tab bar customise (iPadOS 18 floating tab bar / sidebar edit): "Edit" in the sidebar; destinations drag from a tray into the bar; changes live. Shows the real bar, not a mockup.
- Samsung One UI: Settings -> Home screen / Edge panels: long-press to enter, tray at the bottom with "+" and "-" badges, live behind sheet. One UI widgets/edit: jiggle-free, remove badge top-corner, "Done" at bottom. Good match for their phone; verify visually via vscreen if they want exact feel.
- Chrome Android toolbar shortcut: Settings -> Toolbar shortcut shows a radio list with a live preview of the toolbar icon at top. Preview + single-choice list on one surface.
- Firefox Android: Settings -> Customize -> Toolbar (position chips top/bottom) and "customize homepage" with toggles; shows effect right away.
- Launcher dock editing (Pixel, One UI, Lawnchair): drag icons out of/into the dock directly on the home screen; no separate screen.
Common thread: ONE surface, real UI as the preview, a tray of unused items, drag + tap alternatives, Done button, undo/reset in an overflow.

### 2.3 Live preview, undo, accessibility
- Live preview: best is the real bar. Second best is the existing LiveBarPreview kept pinned (not scrolled away). Obtainium and the owner's "alive expressive" feedback already expect previews that morph colour/shape/motion: label mode toggling should visibly change the preview bar's labels in <200 ms with the spatial spring.
- Undo: snackbar with "Undo" after each destructive/structural step (remove, replace, reset, preset apply); keep a small undo stack (last ~10) and one "Undo" at a time in the snackbar. Existing SnackbarHelper.attachBar(root) already docks snackbars above the bar. Replace the "restore default cards" dialog with reset + undo snackbar.
- A11y: drag needs alternatives. FloatingNavBar already has Move left/right accessibility actions (installTabA11y, R.id.action_move_card_up) and the sheet has up/down buttons. Keep them and add the same custom actions to Home cards and tray items ("Add to bar", "Remove from bar", "Replace with..."). 48 dp touch targets on tray items and handles (bottom-sheet spec: drag handle 48 dp). Respect animator scale / reduce motion: ValueAnimator duration scale = 0 must turn spring jiggle and morphs into instant changes (the repo's MotionUtils is already spring-based; gate on ShizukuSettings.isExpressiveAnimationsEnabled() plus Settings.Global ANIMATOR_DURATION_SCALE).

### 2.4 Submenus: sheet vs nested page vs expanding card
- Long-press on nav item -> popup menu with the item's shortcuts is the Android app-shortcut pattern (launcher long-press). We already do it with PopupMenu. M3 menus fit up to ~5 items; for richer content (pinned sections, a mini status) use a small anchored popup/standard sheet.
- Nested pages: right for deep content (Settings sub-pages). Wrong for 1-tap actions (Run check).
- Expanding cards: right for Home (a card reveals its quick actions in place, no navigation), consistent with "settings stay in place".
- Rule: action = popup/inline; browse = sheet; configure deeply = page.

## 3. Proposal (ranked; S/M/L; stable vs later)

Principle: one "edit language" everywhere: enter by long-press, drag handle left, remove badge on item, tray of addable things, Done button + Undo snackbar, a11y move actions. Home edit mode is the reference implementation already.

### A. One-surface nav editor (rank 1)
Goal: reduce "open editor -> do the thing" from 6 actions to 2-3, with label/style in the same surface.
A1 (S, STABLE): put the missing controls in the existing sheet; no new architecture.
  - Add a "Labels" connected button group (Selected / Always / Icons) beside "Style" (4 options, fits maxConnected=4 like Obtainium's ConnectedChoiceGroup); move both groups ABOVE the presets and replace the horizontally scrolling chip rows (hidden options, scroll inside a scroll).
  - Pin LiveBarPreview at the top of the sheet (outside the scroll column) so it is visible while dragging; make it reflect label mode.
  - "Reset to default" text button in header + Undo snackbar after remove / add / preset / reset (snapshot activeKeys before each mutation).
  - "Replace" affordance: when the bar is full (5), tapping an Available tab opens "Replace which?" with the five slots as chips (or: drag onto a slot). Tap Y -> choose slot -> done = 2 taps instead of 5-6. Also make Add insert at the first free slot when under 5, and for center presets keep center rule.
  - Row content: show a one-line description of each destination (descRes already exists).
  - Settings row E1: replace "Tabs" + Style + Label + Autohide list prefs with a single "Customize navigation bar" row that shows the live mini bar in its summary and opens the sheet; autohide as a switch inside the sheet. Keeps one place to edit.
A2 (M, STABLE-ISH if kept small): standard (non-modal) sheet so the REAL bar is the preview and tray items can be dragged onto the real bar. Medium risk: sheet over a bar that is itself an overlay (FloatingNavBar is a decor-view overlay; z-order, insets, rebuild-on-change flashes). Use the real bar only after A1 ships. Needs device checking of drag across the overlay and the bar rebuild (`nav.menu.clear()` rebuild path at FloatingNavBar.kt:300-312).
A3 (M-L, AFTER STABLE / Experimental): edit mode on the bar anywhere (not only Home): long-press bar background or the "Customize" popup item enters bar edit; a floating toolbar (M3E, "Undo | Reset | Done") rises above the bar; items show a minus badge; a tray of unused destinations expands above the bar (the quick-settings pattern); tap or drag from tray adds/replaces. This generalizes the existing Home-only E3 and removes the sheet. Keep the sheet as the fallback/A11y route.

### B. Per-destination submenus (rank 3)
B1 (S, STABLE): already exists as PopupMenu. Polish only: add each shortcut's icon (done), add "Customize" separated (done); add a header row with the destination name; keep to <=5 items. Ensure TalkBack announces "Shortcuts".
B2 (M, AFTER STABLE): richer long-press popup for Settings (pinned/recent sections: last 3 visited Settings sub-pages, stored in prefs) and Doctor ("Run check" first item, "Logs"). Items open directly into that page/action. Needs a small recents store and deep-link intents into SettingsActivity with EXTRA_INITIAL_FRAGMENT (this mechanism exists: ModulesPluginsActivity sets it).
B3 (M, AFTER STABLE, Experimental): "Pin to bar": any shortcut/sub-page can become a nav item. Implementation: generalize TabSpec to a destination id (key + intent), store as "dest:<id>" in KEY_TAB_ORDER; tray lists shortcut destinations under "More destinations" (Permission manager, App profiles, Backup, Device control, Scripting, Activity log, settings sub-pages). Risks: FloatingNavBar assumes tabs map to Activity classes with R.id ids and selected-state; each pinned destination needs its own selected state and an activity that hosts the bar. Settings sub-pages need the bar shown on sub-pages with a given selected tab. Treat as L due to edge cases, so after stable.

### C. In-page sub-nav (rank 4)
- Apps (S, stable already has chips): convert to a 3-4 option connected group or primary tabs only if content really is peer views (All / Granted / Not granted). Keep chips for filters.
- Service Doctor (M, AFTER STABLE): secondary tabs or a connected group "Checks | Logs | Fixes" if the page grows; today it is one scroll, so first add a split button "Run check v" (main = run, menu = Export report, Open logs). S for the split button.
- Settings (M, AFTER STABLE): do not add tabs (drill-down + search already; tabs would double nav). Instead add a pinned/recent row on top (B2) and a jump-chip row (Appearance, Behavior, Advanced...) only if user asks.
- Plugins: list with an "Installed | Available" connected group when the catalog has both (depends on plugin branch).
- Rule of thumb for the app: <=4 mutually exclusive modes -> connected button group; peer views of different data with own scroll -> secondary tabs; filters -> chips; action + related actions -> split button.

### D. Home card edit consistency (rank 2 for "one language")
D1 (S, STABLE): unify visible language with the nav editor: same Done button, same Undo snackbar for hide/unhide and restore (replace the restore-default dialog with "Restore default" + Undo; HomeActivity.kt:396). Add Reset to the Home edit chrome.
D2 (S, STABLE): in Home edit mode, the bar tabs are draggable (exists). Show a one-time hint that the bar can be rearranged here, and make the tap-on-tab (opens sheet) also mention "Edit bar".
D3 (M, AFTER STABLE): per-card mini settings via long-press popup on the card (not in edit mode): "Hide", "Compact", "Pin to top" etc.; and optional quick-action buttons on cards (Start/Stop, Run check, Open logs) as split buttons. Keep card quick actions optional; the server card already carries main actions.
D4 (L, AFTER STABLE, Experimental): shared EditSurface component: handle + badge + tray + Done/Undo toolbar, used by Home cards, nav bar, and Settings layout editing. Reduces three idioms to one.

### Smallest slice before stable (recommended)
1. A1 core: move label mode + style into the sheet as connected groups on top; pin preview; header "Reset"; Undo snackbar for remove/add/preset/reset. (S, pure Compose in one file NavCustomizerSheet.kt, no nav-bar internals.)
2. A1 replace-when-full: two-tap swap. (S, local to the sheet.)
3. Settings: collapse Style/Tabs/Labels rows into one "Customize navigation bar" row opening the sheet (keep the enable switch + autohide). (S, xml + one fragment.)
4. D1: swap Home "restore default" dialog for Undo snackbar. (S.)
Everything else (A2/A3 real-bar editing, B2/B3 pinning, C tabs, D3/D4) is post-stable or behind Experimental.
Risk notes: the other agent is editing FloatingNavBar.kt for animation and labels: A1 should not touch that file. Persist-on-every-change rebuilds the real bar each time (FloatingNavBar.setActiveTabOrder + pref listener at line 209); with undo, snapshot and re-persist, do not diff.

## 4. Mockups (phone width ~ 40 cols)

### M1. Unified nav editor sheet (A1)
```
+--------------------------------------+
|  ====  (drag handle 32x4)            |
|  Customize navigation bar  [Reset]   |
|                                      |
|   .--------------------------------. |
|   | (O)Home  Apps   Hub   Doctor Set| |   <- live preview, pinned
|   '--------------------------------' |
|   Labels  [Selected|Always|Icons]    |   <- connected group, morphs
|   Style   [Float|Dock|Compact|Capsule]|
|   Auto-hide on scroll        (o--)   |
|                                      |
|   On the bar (5 of 5)                |
|   ::  [o] Home        center      -  |
|   ::  [o] Apps                    -  |
|   ::  [o] Hub                     -  |
|   ::  [o] Doctor                  -  |
|   ::  [o] Settings                -  |
|   More                               |
|   [ Terminal   + ] [ Plugins   + ]   |   <- tray; tap when full -> Replace
|                                      |
|   Presets: Center 5 | Default | ...   |
+--------------------------------------+
   (snackbar after change)  "Hub removed   UNDO"
```

### M2. Replace-when-full (2 taps)
```
 Tap "Terminal +" while bar is full ->
+--------------------------------------+
|  Replace which tab with Terminal?    |
|  [ Home ] [ Apps ] [ Hub ] [Doctor]  |
|  [ Settings ]                        |
+--------------------------------------+
 tap Hub -> Terminal takes Hub's slot, snackbar "Terminal replaced Hub  UNDO"
```

### M3. Long-press submenu on a nav item (B1/B2)
```
                 .-------------------------.
                 |  Service Doctor         |
                 |  [>] Run check          |
                 |  [=] Logs               |
                 |  [#] Root compatibility |
                 |-------------------------|
                 |  [/] Customize bar      |
                 '------------v------------'
   .--------------------------------------.
   | Home   Apps    Hub   [Doctor]  Setngs |
   '--------------------------------------'
 For Settings (B2): header "Recent" -> Personalization, Developer, Plugins
```

## 5. Open questions for the owner
- Min bar size: keep 2, or enforce 3 (M3: 3-5)?
- Should the settings editor and Home edit mode share a visible "Edit" button in the top bar? (D4)
- Is pin-to-bar for sub-pages (B3) wanted enough to justify the L cost after stable?
