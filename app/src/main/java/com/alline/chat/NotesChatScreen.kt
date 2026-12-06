package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alline.liquidglass.GlassBackdrop
import com.kyant.shapes.Capsule
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

/**
 * Built-in private Notes app. Lives entirely client-side (see [NotesStore]).
 *
 * Two view modes:
 *  1. List — saved notes (or an empty state with a "Create New Note" pill).
 *  2. Editor — a single note's title + body. Tapping the title opens a small
 *     rename dialog.
 */
@Composable
fun NotesChatScreen(
    user: UserInfo,
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var notes by remember(user.id) { mutableStateOf(NotesStore.list(context, user.id)) }
    // null = list mode, non-null = editor on this draft.
    var editing by remember(user.id) { mutableStateOf<NotesStore.Note?>(null) }

    val refreshFromStore: () -> Unit = {
        notes = NotesStore.list(context, user.id).sortedByDescending { it.updatedAt }
    }
    LaunchedEffect(user.id) { refreshFromStore() }

    // ─── Hardware back button ────────────────────────────────────────────
    // In editor → return to the notes list (discard edits, same as the
    // chevron). In list → bubble up to HomeScreen.
    androidx.activity.compose.BackHandler(enabled = editing != null) {
        editing = null
    }
    androidx.activity.compose.BackHandler(enabled = editing == null) {
        onBack()
    }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        AnimatedVisibility(
            visible = editing == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140))
        ) {
            NotesListView(
                notes = notes,
                masterBackdrop = masterBackdrop,
                onBack = onBack,
                onCreate = { editing = NotesStore.newDraft() },
                onOpen = { editing = it }
            )
        }
        AnimatedVisibility(
            visible = editing != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 6 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 6 }
        ) {
            val draft = editing
            if (draft != null) {
                NoteEditorView(
                    initial = draft,
                    masterBackdrop = masterBackdrop,
                    onCancel = { editing = null },
                    onSave = { saved ->
                        NotesStore.save(context, user.id, saved)
                        refreshFromStore()
                        editing = null
                    }
                )
            }
        }
    }
}

@Composable
private fun NotesListView(
    notes: List<NotesStore.Note>,
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (NotesStore.Note) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // === HEADER ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = masterBackdrop
                )
                Spacer(Modifier.width(12.dp))
                NotesAvatar(modifier = Modifier.size(40.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.notes_title),
                    color = AppTheme.textPrimary,
                    fontSize = 18.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f),
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }

            if (notes.isEmpty()) {
                // === EMPTY STATE ===
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        NotesAvatar(modifier = Modifier.size(96.dp))
                        Spacer(Modifier.height(18.dp))
                        Text(
                            stringResource(R.string.notes_no_new),
                            color = AppTheme.textPrimary.copy(alpha = 0.6f),
                            fontSize = 17.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(20.dp))
                        // Blue liquid-glass pill — primary call to action.
                        GlassButton(
                            onClick = onCreate,
                            backdrop = masterBackdrop,
                            modifier = Modifier.height(48.dp),
                            style = GlassStyles.tinted(AppTheme.accent),
                            contentPadding = PaddingValues(horizontal = 28.dp)
                        ) {
                            Text(
                                stringResource(R.string.notes_create),
                                color = LocalGlassContentColor.current,
                                fontSize = 15.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                            )
                        }
                    }
                }
            } else {
                // === NOTES LIST ===
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(notes, key = { it.id }) { note ->
                        // Each saved note is a rounded card with the title
                        // above the body excerpt.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(AppTheme.card)
                                .clickable { onOpen(note) }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                note.title.ifBlank { stringResource(R.string.notes_untitled) },
                                color = AppTheme.textPrimary,
                                fontSize = 16.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                            )
                            if (note.body.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    note.body,
                                    color = AppTheme.textPrimary.copy(alpha = 0.55f),
                                    fontSize = 14.sp,
                                    fontFamily = SFFontFamily,
                                    maxLines = 3
                                )
                            }
                        }
                    }
                }
            }
        }

        // === + FAB ===
        // Bottom-right liquid-glass disc — visible in both the empty state
        // (alongside the "Create New Note" pill) and the populated list.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 20.dp)
        ) {
            GlassIconButton(
                onClick = onCreate,
                backdrop = masterBackdrop,
                icon = AppIcons.Add,
                contentDescription = null,
                style = GlassStyles.tinted(AppTheme.accent),
                size = 58.dp,
                iconSize = 28.dp
            )
        }
    }
}

@Composable
private fun NoteEditorView(
    initial: NotesStore.Note,
    masterBackdrop: GlassBackdrop,
    onCancel: () -> Unit,
    onSave: (NotesStore.Note) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var body by remember(initial.id) { mutableStateOf(initial.body) }
    var renameOpen by remember { mutableStateOf(false) }
    // Emoji stickers floating on top of the note. Each gesture-driven
    // composable updates this list in place via `id`.
    var emojis by remember(initial.id) { mutableStateOf(initial.emojis) }
    var emojiPickerOpen by remember { mutableStateOf(false) }
    // Tapping an emoji selects it — that reveals an X delete badge
    // (fades in/out). Tapping the body, focusing the text field, or
    // tapping the X itself clears the selection.
    var selectedEmojiId by remember(initial.id) { mutableStateOf<String?>(null) }

    // ─── Hardware back button ────────────────────────────────────────────
    // Most-specific overlays first: emoji picker sheet → rename dialog
    // (Dialog handles its own back, but we still register one to keep
    // the layering predictable) → selected emoji → save & exit. The
    // editor's outer save-on-back is intentional: a partially-typed note
    // shouldn't vanish on a stray back press.
    androidx.activity.compose.BackHandler(enabled = emojiPickerOpen) {
        emojiPickerOpen = false
    }
    androidx.activity.compose.BackHandler(enabled = selectedEmojiId != null) {
        selectedEmojiId = null
    }

    // === LOCAL SOFT-INPUT MODE OVERRIDE ===
    // The activity's manifest uses `adjustResize` because the chat screen
    // needs its input bar to slide up with the keyboard. Inside the notes
    // editor, that resize is the reason emojis drift upward when the IME
    // opens — the whole window content area shrinks underneath them. We
    // switch to ADJUST_NOTHING for the duration of the editor: the keyboard
    // overlays the screen instead of resizing it, the BasicTextField below
    // still floats above the IME via `imePadding()`, and the emoji overlay
    // (which doesn't read IME insets) stays exactly where the user placed it.
    // The previous mode is restored when the editor leaves composition.
    val context = LocalContext.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        val window = activity?.window
        val previous = window?.attributes?.softInputMode
        window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        onDispose {
            previous?.let { window?.setSoftInputMode(it) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.screenBg)
            // Consume the IME inset FIRST, before any other inset-aware
            // modifier reads it. That way the whole subtree sees IME = 0 and
            // no descendant can react to keyboard show/hide — not the body
            // Box, not the absorber, not the emoji overlay. The keyboard
            // overlays the bottom of the screen (because softInputMode is
            // ADJUST_NOTHING) and the layout stays absolutely still.
            // BasicTextField's `imePadding()` below becomes a no-op as a
            // result, which is fine: with ADJUST_NOTHING the activity never
            // resized in the first place, so there's nothing to compensate
            // for. Short notes are visible above the keyboard; long notes
            // can be scrolled within the text field as the user types.
            .consumeWindowInsets(WindowInsets.ime)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // === EDITOR HEADER ===
            //   ←  Untitled Note ✎                              ✓
            //   ┌──┐ ┌──────────────┐                          ┌──┐
            //   back   tappable title (rename dialog)          save
            //
            // Back chevron stays on the left edge. The tappable title sits
            // immediately to its right (top-LEFT region of the screen). A
            // weight(1f) spacer pushes the blue checkmark save button to
            // the far top-RIGHT corner.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // Lift the header above the body in z-order so emoji
                    // hit boxes that overflow upward (the hit area is 160dp+
                    // — bigger than the visible glyph and the body's clamp
                    // range) can't steal touches from the chevron, title,
                    // toolbar pill, or save button. Compose hit-tests later
                    // Column children FIRST by default, so without this the
                    // body's emoji layer intercepted button taps in the
                    // overlap zone right under the header.
                    .zIndex(1f)
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onCancel,
                    backdrop = masterBackdrop
                )
                Spacer(Modifier.width(8.dp))
                // Tappable title — weight(1f) so it claims any leftover row
                // width AFTER the toolbar pill + save button reserve theirs.
                // Long titles ellipsize at the right edge with "…".
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(percent = 50))
                        .clickable { renameOpen = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        title.ifBlank { stringResource(R.string.notes_untitled) },
                        color = AppTheme.textPrimary,
                        fontSize = 18.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        AppIcons.Edit,
                        contentDescription = stringResource(R.string.notes_rename),
                        tint = AppTheme.textPrimary.copy(alpha = 0.45f),
                        modifier = Modifier.size(14.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                // === TOOLBAR PILL ===
                // One glass capsule holding three quick-action icons, the same
                // glass as the chevron and save buttons. Sized at 44.dp tall to align with the other
                // header buttons; width is intrinsic to its three icons so
                // the pill stays unstretchable.
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .glass(masterBackdrop, rememberGlassState(masterBackdrop))
                        .clip(Capsule()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Emoji uses its own colored drawable (grey-face smile);
                    // pass tinted = false so the Icon doesn't recolor it black.
                    NoteToolbarIcon(
                        painter = painterResource(R.drawable.ic_smile_face),
                        contentDescription = stringResource(R.string.notes_insert_emoji),
                        tinted = false,
                        onClick = {
                            // Drop keyboard focus before the sheet animates
                            // up — otherwise the IME and the sheet race each
                            // other and the layout jitters.
                            focusManager.clearFocus()
                            emojiPickerOpen = true
                        }
                    )
                    NoteToolbarIcon(
                        icon = AppIcons.AttachFile,
                        contentDescription = stringResource(R.string.notes_attach),
                        onClick = { /* hook: pick attachment */ }
                    )
                    NoteToolbarIcon(
                        icon = AppIcons.Edit,
                        contentDescription = stringResource(R.string.notes_format),
                        onClick = { /* hook: formatting toggle */ }
                    )
                }
                Spacer(Modifier.width(8.dp))
                // Blue checkmark save — narrow tick drawable (ic_check_narrow)
                // instead of Material's filled glyph, so the icon reads as a
                // slim 2dp-stroke check rather than a chunky shape.
                GlassIconButton(
                    onClick = {
                        onSave(initial.copy(title = title, body = body, emojis = emojis))
                    },
                    backdrop = masterBackdrop,
                    icon = ImageVector.vectorResource(R.drawable.ic_check_narrow),
                    contentDescription = null,
                    style = GlassStyles.tinted(AppTheme.accent),
                    size = 44.dp,
                    iconSize = 22.dp
                )
            }

            // === BODY + EMOJI OVERLAY ===
            // BasicTextField sits at the bottom of the stack so taps that
            // miss any emoji sticker fall through to it (cursor placement).
            // The emoji layer is drawn ABOVE the text input so stickers
            // appear on top; each sticker's pointerInput consumes its own
            // touches so dragging one doesn't move the text cursor.
            //
            // We capture this Box's measured size with `onSizeChanged` so
            // each emoji can clamp its translation to within these bounds —
            // the body Box sits below the header, so a sticker constrained
            // to it physically can't drift over the chevron, title, toolbar
            // pill, or save button up top.
            var bodyBoundsPx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            val bodyFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
            val density = LocalDensity.current
            // Lock the body Box's height to its FIRST measured size. The
            // activity uses `windowSoftInputMode=adjustResize`, so when the
            // IME opens Compose's fillMaxSize would shrink — and because the
            // emoji overlay positions itself relative to this Box's center,
            // shrinking the Box pulls the emojis upward.
            //
            // By caching the first measurement and forcing the Box back to
            // that size with `requiredHeight`, the layout becomes
            // IME-immune: the bottom portion of the Box may pass behind the
            // keyboard but the centre stays anchored, and so do the emojis.
            var lockedBodyHeightPx by remember { mutableStateOf(0) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { m ->
                        if (lockedBodyHeightPx > 0)
                            m.requiredHeight(with(density) { lockedBodyHeightPx.toDp() })
                        else
                            m.fillMaxHeight()
                    }
                    .onSizeChanged { sz ->
                        if (sz.height > lockedBodyHeightPx) {
                            lockedBodyHeightPx = sz.height
                            bodyBoundsPx = sz
                        }
                    }
            ) {
                // INNER text-field wrapper — THIS is where `imePadding()`
                // lives, so the cursor and visible text stay above the
                // keyboard while the surrounding emoji layer doesn't move.
                Box(modifier = Modifier.fillMaxSize().imePadding()) {
                    BasicTextField(
                        value = body,
                        onValueChange = { body = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .focusRequester(bodyFocusRequester)
                            // Focusing the body for typing implies the user is
                            // done arranging stickers — drop any selection so
                            // the X badge fades back out.
                            .onFocusChanged { if (it.isFocused) selectedEmojiId = null },
                        textStyle = TextStyle(
                            fontSize = 16.sp,
                            color = AppTheme.textPrimary,
                            fontFamily = SFFontFamily
                        ),
                        // No placeholder inside the decorationBox — when the
                        // body is empty we render it OUTSIDE the field so we
                        // can scope click-to-focus to its bounds specifically.
                        decorationBox = { inner ->
                            Box(modifier = Modifier.fillMaxSize()) { inner() }
                        }
                    )
                }

                // === EMPTY-STATE TAP ABSORBER ===
                // Sits between the text field and the emoji layer when the
                // note is empty. Catches every tap in the body's area so
                // BasicTextField below doesn't auto-focus and pull up the
                // keyboard. Only the placeholder text inside it is wired to
                // request focus — so the user has to tap directly on
                // "Start typing your note…" to start writing.
                if (body.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                // Tap in the empty body area deselects any
                                // currently-selected emoji — same as iOS-style
                                // "tap off to clear" behavior.
                                onClick = { selectedEmojiId = null }
                            )
                    ) {
                        Text(
                            "Start typing your note…",
                            color = AppTheme.textPrimary.copy(alpha = 0.35f),
                            fontSize = 16.sp,
                            fontFamily = SFFontFamily,
                            modifier = Modifier
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { bodyFocusRequester.requestFocus() }
                                )
                        )
                    }
                }

                // Each emoji renders as a free-floating Text with its own
                // gesture handler. Update the master list when the user
                // releases (or every frame; we update every frame so the
                // checkmark save captures whatever state is current).
                // Stays at the TOP of the Box's children so its pointer input
                // outranks the absorber below — taps on stickers go to the
                // sticker, taps off-stickers are absorbed, taps on the
                // placeholder text focus the field.
                emojis.forEach { sticker ->
                    key(sticker.id) {
                        EmojiSticker(
                            initial = sticker,
                            boundsPx = bodyBoundsPx,
                            isSelected = selectedEmojiId == sticker.id,
                            onSelect = {
                                // Guard against a race where the user taps
                                // the X (delete) but the parent's tap detector
                                // also fires on the released gesture — by the
                                // time we get here the sticker may already be
                                // gone from the list.
                                if (emojis.any { it.id == sticker.id }) {
                                    selectedEmojiId = sticker.id
                                }
                            },
                            onDelete = {
                                emojis = emojis.filterNot { it.id == sticker.id }
                                selectedEmojiId = null
                            },
                            onUpdate = { updated ->
                                emojis = emojis.map {
                                    if (it.id == updated.id) updated else it
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // === EMOJI PICKER SHEET ===
    EmojiPickerSheet(
        visible = emojiPickerOpen,
        masterBackdrop = masterBackdrop,
        onDismiss = { emojiPickerOpen = false },
        onPick = { emoji ->
            // Spawn near the centre of the editable area. The sticker's own
            // transform offsets are zero-anchored at the centre of its
            // graphicsLayer pivot, so (0, 0) = where it lands.
            emojis = emojis + NotesStore.EmojiSticker(
                id = "emoji-${System.nanoTime()}",
                emoji = emoji,
                x = 0f,
                y = 0f,
                scale = 1f,
                rotation = 0f
            )
            emojiPickerOpen = false
        }
    )

    // === RENAME DIALOG ===
    if (renameOpen) {
        RenameNoteDialog(
            currentTitle = title,
            onDismiss = { renameOpen = false },
            onConfirm = { newTitle ->
                title = newTitle.ifBlank { "" }
                renameOpen = false
            }
        )
    }
}

@Composable
private fun RenameNoteDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember { mutableStateOf(currentTitle) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(AppTheme.card)
                .padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                stringResource(R.string.notes_name_label),
                color = AppTheme.textPrimary,
                fontSize = 18.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.cardAlt)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = TextStyle(
                        fontSize = 16.sp,
                        color = AppTheme.textPrimary,
                        fontFamily = SFFontFamily,
                        textAlign = TextAlign.Center
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                            if (draft.isEmpty()) {
                                Text(
                                    stringResource(R.string.notes_untitled),
                                    color = AppTheme.textPrimary.copy(alpha = 0.4f),
                                    fontSize = 16.sp,
                                    fontFamily = SFFontFamily
                                )
                            }
                            inner()
                        }
                    }
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.cardAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.common_cancel),
                        color = AppTheme.accent,
                        fontSize = 16.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.accent)
                        .clickable { onConfirm(draft.trim()) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.common_save),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

/**
 * One icon button inside the editor's toolbar pill. Round tap target, no
 * background of its own (the pill provides the glass surface) — the dark
 * glyph stays legible against the translucent surface.
 */
@Composable
private fun NoteToolbarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    contentDescription: String,
    tinted: Boolean = true,
    onClick: () -> Unit
) {
    // Sized to fill the pill's 44dp height so the tap targets line up with
    // the chevron and save buttons on either side. No background — the
    // pill's shared glass surface provides the chrome. `tinted = false`
    // skips Icon's color override so multi-color drawables (e.g. the
    // grey-face smiley) render with their own palette.
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val glyphTint = if (tinted) AppTheme.textPrimary else Color.Unspecified
        if (icon != null) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = glyphTint,
                modifier = Modifier.size(20.dp)
            )
        } else if (painter != null) {
            Icon(
                painter,
                contentDescription = contentDescription,
                tint = glyphTint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * One free-floating emoji sticker on the note. Supports single-finger drag
 * (pan), two-finger pinch (scale) and two-finger rotation through Compose's
 * `detectTransformGestures` — all three gestures arrive in one callback so
 * we get a natural multi-touch feel. Every gesture frame updates the parent
 * via [onUpdate] so the master list (and any subsequent save) sees the
 * latest pose.
 */
@Composable
private fun EmojiSticker(
    initial: NotesStore.EmojiSticker,
    boundsPx: androidx.compose.ui.unit.IntSize,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onUpdate: (NotesStore.EmojiSticker) -> Unit
) {
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var offsetX by remember(initial.id) { mutableStateOf(initial.x) }
    var offsetY by remember(initial.id) { mutableStateOf(initial.y) }
    var scale by remember(initial.id) { mutableStateOf(initial.scale) }
    var rotation by remember(initial.id) { mutableStateOf(initial.rotation) }

    // Hit area follows the visible emoji size — 160dp minimum so the user's
    // two thumbs have real estate to pinch/rotate without colliding even on
    // very small stickers. Grows past that as the sticker is scaled up so a
    // thumb planted on the big visible glyph actually lands in the touch
    // region. Floor never drops below 160dp regardless of scale.
    val hitSize = maxOf(160.dp, 56.dp * scale)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(hitSize)
                // Two pointerInput blocks running side-by-side: the tap
                // detector fires `onSelect` on a bare tap (no movement past
                // slop), and the transform detector fires on drag/pinch.
                // Bare taps that miss both still fall through to the body's
                // BasicTextField/absorber for cursor placement.
                .pointerInput(initial.id) {
                    detectTapGestures(onTap = { onSelect() })
                }
                .pointerInput(initial.id) {
                    detectTransformGestures { _, pan, zoom, rotate ->
                        focusManager.clearFocus()
                        val newScale = (scale * zoom).coerceIn(0.3f, 6f)
                        // Half the visible sticker size, in px, so the
                        // sticker's edges (not centre) clamp at the body
                        // boundary. `boundsPx` is the editable body area —
                        // sits below the header, so anything clamped to it
                        // can't intrude on the chevron/title/toolbar/save.
                        val emojiBasePx = with(density) { 56.dp.toPx() }
                        val halfSize = (emojiBasePx * newScale) / 2f
                        val maxX = ((boundsPx.width / 2f) - halfSize).coerceAtLeast(0f)
                        val maxY = ((boundsPx.height / 2f) - halfSize).coerceAtLeast(0f)
                        offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                        offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                        scale = newScale
                        rotation += rotate
                        onUpdate(
                            initial.copy(
                                x = offsetX,
                                y = offsetY,
                                scale = scale,
                                rotation = rotation
                            )
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial.emoji,
                fontSize = 56.sp,
                modifier = Modifier.graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    rotationZ = rotation
                )
            )
            // === X DELETE BADGE ===
            // Anchored to the top-right corner of the VISIBLE (scaled) glyph
            // — the offset grows with `scale` so the badge tracks the corner
            // as the user resizes. Rotation is intentionally NOT applied so
            // the X stays upright and tappable regardless of how the user
            // rotated the emoji. Fades in/out via AnimatedVisibility.
            androidx.compose.animation.AnimatedVisibility(
                visible = isSelected,
                enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.6f),
                exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.6f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(
                        x = 28.dp * scale,
                        y = -(28.dp * scale)
                    )
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDelete
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Close,
                        contentDescription = stringResource(R.string.notes_delete_emoji),
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Liquid-glass bottom sheet emoji picker. Slides up from the bottom with a
 * dim scrim behind it; tapping the scrim or back-swiping the sheet closes
 * it. Tapping an emoji fires [onPick] with the character.
 *
 * The sheet itself is the same glass as the rest of the chat chrome so it
 * feels like a continuation of the existing glassware.
 */
@Composable
private fun EmojiPickerSheet(
    visible: Boolean,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    // Fixed palette of common emojis. Easy to extend; the LazyVerticalGrid
    // below handles arbitrarily many.
    val emojis = remember {
        listOf(
            "😀","😂","😍","😎","🤔","😴","🥳","😭",
            "😡","🙃","😇","🤩","😅","🤗","🥰","😌",
            "❤️","💔","💖","💯","🔥","✨","⭐","🌟",
            "👍","👎","👏","🙏","💪","🤝","🤞","✌️",
            "🎉","🎂","🎁","🎈","🍕","🍔","☕","🍻",
            "💡","📝","✅","❌","⚡","🚀","🌈","☀️"
        )
    }

    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn(tween(200)),
        exit = androidx.compose.animation.fadeOut(tween(200))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = visible,
                enter = androidx.compose.animation.slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                    )
                ),
                exit = androidx.compose.animation.slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = androidx.compose.animation.core.tween(220)
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // sheet glass, its content kept inside the rounded top
                        .glass(masterBackdrop, rememberGlassState(masterBackdrop, GlassStyles.Thick), GlassShape.rounded(28.dp), GlassStyles.Thick)
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .windowInsetsPadding(WindowInsets.systemBars)
                        // Eat clicks so the dim-scrim's onClick doesn't fire
                        // when the user taps inside the sheet itself.
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    // Drag handle pill.
                    Box(
                        modifier = Modifier
                            .padding(top = 10.dp, bottom = 6.dp)
                            .align(Alignment.CenterHorizontally)
                            .size(width = 42.dp, height = 5.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(Color.Black.copy(alpha = 0.18f))
                    )
                    Text(
                        stringResource(R.string.notes_emoji),
                        color = AppTheme.textPrimary,
                        fontSize = 17.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 8.dp),
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(8),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .padding(horizontal = 12.dp)
                    ) {
                        items(emojis) { e ->
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { onPick(e) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(e, fontSize = 28.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

/**
 * Avatar for the Notes contact — a circular blue tile with a soft white glow
 * from the top, with the pencil-on-notepad glyph centered.
 */
@Composable
fun NotesAvatar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0xFF1F76FF)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.45f),
                            Color.White.copy(alpha = 0.05f),
                            Color.Transparent
                        )
                    )
                )
        )
        Icon(
            painter = painterResource(R.drawable.ic_notes_pencil),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.fillMaxSize().padding(8.dp)
        )
    }
}
