package dev.dettmer.simplenotes.ui.editor.components

import androidx.compose.animation.core.Spring // 🆕 v2.5.0
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring // 🆕 v2.5.0
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CopyAll
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind // 🆕 v2.5.0 flash
import androidx.compose.ui.draw.scale // 🆕 v2.5.0
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.editor.ChecklistItemState
import dev.dettmer.simplenotes.ui.theme.LocalNewDesign
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.delay

/**
 * A single row in the checklist editor with drag handle, checkbox, text input, and delete button.
 *
 * v1.5.0: Jetpack Compose NoteEditor Redesign
 * v1.8.0: Long text UX improvements (gradient fade, auto-expand on focus)
 * v1.8.0: IMPL_023 - Enlarged drag handle (48dp touch target) + drag modifier
 *
 * Note: Using 10 parameters for Composable is acceptable for complex UI components.
 * @suppress LongParameterList - Composables naturally have many parameters
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress(
    "LongParameterList",
    "LongMethod",
    "CyclomaticComplexMethod"
) // 🔧 v2.2.0: DropdownMenu adds lines; complex UI component, deliberate design
@Composable
fun ChecklistItemRow(
    item: ChecklistItemState,
    onTextChange: (String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onAddNewItem: () -> Unit,
    onCopyText: () -> Unit, // 🆕 v2.2.0: Aktion 1 — Text kopieren
    onDuplicate: () -> Unit, // 🆕 v2.2.0: Aktion 2 — Eintrag duplizieren
    onCopyToChecklist: () -> Unit, // 🆕 v2.2.0: Aktion 3 — In andere Checkliste kopieren
    onAddToCalendar: () -> Unit,
    modifier: Modifier = Modifier,
    canIndent: Boolean = false, // Unterpunkte: Einrücken möglich (nicht erste Zeile einer Sektion)
    onIndent: () -> Unit = {},
    onOutdent: () -> Unit = {},
    suggestions: List<ChecklistItemState> = emptyList(), // Issue #184: abgehakte Einträge passend zum Getippten
    onSuggestionPick: (checkedId: String) -> Unit = {},
    dragModifier: Modifier = Modifier, // 🆕 v1.8.0: IMPL_023 - Drag modifier for handle
    isCheckAnimating: Boolean = false, // 🆕 v2.5.0: Hoisted check-tap trigger (owned by DraggableChecklistItem)
    onCheckboxTap: () -> Unit = {}, // 🆕 v2.5.0: Notifies parent to set isCheckAnimating = true
    // 🔧 v2.13.0: Optimistischer Checkbox-Zustand, während der Parent den Uncheck aufschiebt
    // und die Row selbst kollabieren lässt. null = Model-Zustand anzeigen.
    checkedOverride: Boolean? = null,
    // 🆕 Issue #156: Lesemodus. Text nicht editierbar, kein Griff/Menü/Löschen,
    // ein Tipp irgendwo auf die Zeile hakt ab.
    readOnly: Boolean = false,
    requestFocus: Boolean = false,
    isDragging: Boolean = false, // 🆕 v1.8.0: IMPL_023 - Drag state
    isAnyItemDragging: Boolean = false, // 🆕 v1.8.0: IMPL_023 - Hide gradient during any drag
    onHeightChanged: (() -> Unit)? = null // 🆕 v1.8.1: IMPL_05 - Auto-scroll callback
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var textFieldValue by remember(item.id) {
        mutableStateOf(TextFieldValue(text = item.text, selection = TextRange(0)))
    }

    // 🆕 v2.5.0: Scale-pop animation — driven by isCheckAnimating parameter (hoisted
    // to DraggableChecklistItem in NoteEditorScreen). Parent owns the trigger because
    // it also controls Modifier.zIndex on the LazyColumn item slot, which is the only
    // scope where zIndex affects sibling draw-order. Hoisting fixes the visual
    // asymmetry where uncheck-moves (item travels upward to a lower index) were
    // drawn behind their neighbors due to LazyColumn composition-order = draw-order.
    // During isCheckAnimating==true the parent raises zIndex to CHECKING_ITEM_Z_INDEX,
    // guaranteeing the row stays on top throughout the placement spring.
    // DnD: dragModifier remains the only DnD entry-point; onCheckboxTap never fires
    // during a drag.
    @Suppress("MagicNumber") // Animation peak/duration constants defined below as named consts
    val checkScale by animateFloatAsState(
        targetValue = if (isCheckAnimating) CHECK_ANIM_SCALE_PEAK else 1f,
        animationSpec = if (isCheckAnimating) {
            tween(durationMillis = CHECK_ANIM_SCALE_UP_MS)
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "checkScale"
        // 🗑️ v2.5.0: finishedListener entfernt — isCheckAnimating wird vom Parent
        // (DraggableChecklistItem) per LaunchedEffect+delay zurückgesetzt. Behebt
        // gleichzeitig die Z-Index-Asymmetrie beim Uncheck-Move (Item wandert
        // aufwärts und wurde vorher hinter Nachbarn gezeichnet).
    )

    // 🆕 v2.5.0: Row-background radial glow — same isCheckAnimating trigger as scale-pop.
    // Fast fade-in (CHECK_ANIM_SCALE_UP_MS) signals the check; slower fade-out
    // (CHECK_GLOW_FADE_OUT_MS) overlaps visually with the LazyColumn animateItem
    // placement spring, creating the impression "item glows briefly while moving".
    // primaryContainer wird HIER (Composable-Scope) gecaptured, weil DrawScope kein
    // CompositionLocal-Zugriff hat — MaterialTheme.colorScheme darf in drawBehind nicht
    // aufgerufen werden.
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val glowAlpha by animateFloatAsState(
        targetValue = if (isCheckAnimating) 1f else 0f,
        animationSpec = if (isCheckAnimating) {
            tween(durationMillis = CHECK_ANIM_SCALE_UP_MS)
        } else {
            tween(durationMillis = CHECK_GLOW_FADE_OUT_MS)
        },
        label = "checkGlowAlpha"
    )

    // 🆕 v1.8.0: Focus-State tracken für Expand/Collapse
    var isFocused by remember { mutableStateOf(false) }
    // Issue #184: Vorschläge nur, während in dieser Zeile getippt wird (nicht schon beim Antippen einer
    // bestehenden Zeile); Wegtippen des Menüs blendet sie bis zum nächsten Tastendruck aus.
    var typing by remember { mutableStateOf(false) }
    var showContextMenu by remember { mutableStateOf(false) } // 🆕 v2.2.0: MoreVert-Menü
    // Unterpunkte: Ebene beim Öffnen merken, sonst wechselt der Eintrag beim Zuklappen sichtbar auf Ausrücken
    var menuForChild by remember { mutableStateOf(false) }

    // 🆕 v1.8.0: Overflow erkennen (Text länger als maxLines)
    var hasOverflow by remember { mutableStateOf(false) }

    // 🆕 v1.8.0: Höhe für collapsed-Ansicht (aus TextLayout berechnet)
    var collapsedHeightDp by remember { mutableStateOf<Dp?>(null) }

    // 🆕 v1.8.0: ScrollState für dynamischen Gradient
    val scrollState = rememberScrollState()

    // 🆕 v1.8.1: IMPL_05 - Letzte Zeilenanzahl tracken für Auto-Scroll
    var lastLineCount by remember { mutableIntStateOf(0) }

    // Gradient-Sichtbarkeit via derivedStateOf: alle Conditions inline (kein stale-val Problem)
    // rememberUpdatedState für isAnyItemDragging-Parameter, da kein Compose-State
    val currentIsAnyItemDragging by rememberUpdatedState(isAnyItemDragging)
    // IMPL_29e: Per-item isDragging — nur DAS gedraggte Item expandiert (Bug 3 Fix)
    val currentIsDragging by rememberUpdatedState(isDragging)
    val showTopGradient by remember {
        derivedStateOf {
            hasOverflow &&
                collapsedHeightDp != null &&
                !isFocused &&
                !currentIsAnyItemDragging &&
                scrollState.value > 0
        }
    }
    val showBottomGradient by remember {
        derivedStateOf {
            hasOverflow &&
                collapsedHeightDp != null &&
                !isFocused &&
                !currentIsAnyItemDragging &&
                scrollState.value < scrollState.maxValue
        }
    }

    // v1.5.0: Auto-focus AND show keyboard when requestFocus is true (new items)
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    // IMPL_29d: Clear focus when drag starts on THIS item.
    // Prevents oversize (424px instead of 271px) which causes viewport overflow after separator crossing.
    LaunchedEffect(isDragging) {
        if (isDragging && isFocused) {
            focusManager.clearFocus()
        }
    }

    // 🆕 v1.8.0: Cursor ans Ende setzen wenn fokussiert (für Bearbeitung)
    LaunchedEffect(isFocused) {
        if (isFocused && textFieldValue.selection.start == 0) {
            textFieldValue = textFieldValue.copy(
                selection = TextRange(textFieldValue.text.length)
            )
        }
    }

    // Update text field when external state changes
    LaunchedEffect(item.text) {
        if (textFieldValue.text != item.text) {
            textFieldValue = TextFieldValue(
                text = item.text,
                selection = if (isFocused) TextRange(item.text.length) else TextRange(0)
            )
        }
    }

    // IMPL_29b: Force gradient state refresh after drag ends.
    // During drag, onTextLayout guard prevents hasOverflow/collapsedHeightDp updates.
    // After drag, onTextLayout may not refire (no text change).
    // Coercing scroll position triggers scrollState change → gradient derivedStateOf re-evaluates.
    // 🆕 v2.2.0: Zusätzlich Auto-Collapse bei Drag-Start (isAnyItemDragging == true).
    LaunchedEffect(isAnyItemDragging) {
        if (isAnyItemDragging && isFocused && !isDragging) {
            // 🆕 v2.2.0: Auto-Collapse ALL expanded items when ANY drag starts.
            // isAnyItemDragging flips to true in DragDropListState.onDragStart() (T1),
            // BEFORE isDragConfirmed (T3). This ensures every focused item collapses
            // before the first swap calculation uses item heights.
            // The existing LaunchedEffect(isDragging) above handles the dragged item itself;
            // this branch handles all OTHER focused items that aren't being dragged.
            focusManager.clearFocus()
        }
        if (!isAnyItemDragging && hasOverflow && !isFocused) {
            // IMPL_29d: Wait for layout pass to re-establish scrollState.maxValue after
            // verticalScroll modifier is re-added. Without delay, maxValue may still be 0.
            delay(DRAG_END_LAYOUT_DELAY_MS)
            if (scrollState.maxValue > 0) {
                scrollState.scrollTo(scrollState.value.coerceIn(0, scrollState.maxValue))
            }
        }
    }

    // IMPL_29d: Animated alpha for gradient fade-in/out (~200ms)
    val topGradientAlpha by animateFloatAsState(
        targetValue = if (showTopGradient) 1f else 0f,
        animationSpec = tween(GRADIENT_FADE_DURATION_MS),
        label = "topGradientAlpha"
    )
    val bottomGradientAlpha by animateFloatAsState(
        targetValue = if (showBottomGradient) 1f else 0f,
        animationSpec = tween(GRADIENT_FADE_DURATION_MS),
        label = "bottomGradientAlpha"
    )

    val alpha = if (item.isChecked) 0.6f else 1.0f
    val textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None

    // 🆕 v2.5.0: onCheckboxTap notifies parent (DraggableChecklistItem) to set
    // isCheckAnimating = true, which elevates zIndex and drives Scale + Glow animations.
    // onCheckedChange wird synchron danach aufgerufen — das ViewModel sortiert sofort,
    // die LazyColumn animiert die resultierende Reorder via animateItem (placement-only,
    // kein Fade). Es gibt keinen State-Delay mehr; Animation und Reorder laufen parallel
    // und konsistent.
    // DnD: dragModifier ist der einzige DnD-Entry-Point; onCheckboxTap feuert nie
    // während eines Drags.
    // 🆕 Issue #156: Im Lesemodus ruft der Zeilen-Tap denselben Pfad auf.
    val onToggle: (Boolean) -> Unit = { checked ->
        onCheckboxTap() // 🆕 v2.5.0: Trigger Z-Index + Animation im Parent
        onCheckedChange(checked)
    }

    @Suppress("MagicNumber") // UI padding values are self-explanatory
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // 🆕 v2.5.0: Radial glow — only allocate Brush while animation is active.
                // Brush per-frame allocation is acceptable: DrawScope läuft ohnehin pro Frame,
                // Brush ist ein leichtgewichtiges Heap-Objekt (kein nativer Aufruf), und
                // ein remember(glowAlpha) würde durch glowAlpha-Änderungen pro Frame
                // ohnehin neu rechnen — also kein Cache-Vorteil, nur zusätzliche Komplexität.
                if (glowAlpha > 0f) {
                    val radius = size.width * CHECK_GLOW_RADIUS_FACTOR
                    val center = Offset(size.width / 2f, size.height / 2f)
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                primaryContainer.copy(alpha = CHECK_GLOW_CENTER_ALPHA * glowAlpha),
                                primaryContainer.copy(alpha = 0f)
                            ),
                            center = center,
                            radius = radius
                        )
                    )
                }
            }
            .then(
                if (readOnly) {
                    // 🆕 Issue #156: ganze Zeile als ein Toggle (TalkBack liest Checkbox + Text zusammen)
                    Modifier.toggleable(
                        value = checkedOverride ?: item.isChecked,
                        role = Role.Checkbox,
                        onValueChange = onToggle
                    )
                } else {
                    Modifier
                }
            )
            .padding(end = 8.dp, top = 4.dp, bottom = 4.dp) // 🆕 v1.8.0: IMPL_023 - links kein Padding (Handle hat eigene Fläche)
            // Unterpunkte: die ganze Zeile rückt ein, der Griff wandert mit
            .padding(start = INDENT_STEP * item.indentationLevel),
        verticalAlignment = if (hasOverflow) Alignment.Top else Alignment.CenterVertically // 🆕 v1.8.0: Dynamisch
    ) {
        // 🆕 v1.8.0: IMPL_023 - Vergrößerter Drag Handle (48dp Touch-Target)
        if (!readOnly) { // 🆕 Issue #156: kein Umsortieren im Lesemodus
            Box(
                modifier = dragModifier
                    .size(48.dp) // Material Design minimum touch target
                    .alpha(if (isDragging) 1.0f else 0.6f) // Visual feedback beim Drag
                    // 🆕 v2.2.0: Fokus beim ersten Antippen des Handles clearen.
                    // detectDragGesturesAfterLongPress erfasst draggingItemSize erst NACH dem
                    // Long-Press-Timeout (~500ms). Durch clearFocus() hier hat der Layout-Pass
                    // genug Zeit, die Item-Höhe auf collapsed zu aktualisieren, BEVOR
                    // DragDropListState.onDragStart() die Größe für Swap-Berechnungen erfasst.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && isFocused) {
                                    focusManager.clearFocus()
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.DragHandle,
                    contentDescription = stringResource(R.string.drag_to_reorder),
                    modifier = Modifier.size(28.dp), // Icon größer als vorher (24dp → 28dp)
                    tint = if (isDragging) {
                        MaterialTheme.colorScheme.primary // Primary color während Drag
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        Checkbox(
            checked = checkedOverride ?: item.isChecked,
            // 🆕 Issue #156: im Lesemodus übernimmt die Zeile den Tap (siehe toggleable oben)
            onCheckedChange = if (readOnly) null else onToggle,
            modifier = Modifier
                .scale(checkScale) // 🆕 v2.5.0: Scale-pop animation
                .alpha(alpha)
                // Ohne onCheckedChange lässt Checkbox die 48 dp weg, die Zeile würde schrumpfen.
                // Im Bearbeitungsmodus ist das ein No-op.
                .minimumInteractiveComponentSize()
        )

        Spacer(modifier = Modifier.width(4.dp))

        // 🆕 v1.8.0: Text Input mit dynamischem Overflow-Gradient
        Box(modifier = Modifier.weight(1f)) {
            // Scrollbarer Wrapper: begrenzt Höhe auf ~5 Zeilen wenn collapsed.
            // IMPL_29f F1: Gedraggtes Item behält IMMER seine collapsed Höhe.
            // Height-Change während Drag → Layout-Repass → Pointer-Verlust (RC-1).
            // Expansion erst nach Drop (isDragging → false).
            // 🆕 v2.2.0: Auch alle anderen fokussierten Items werden bei Drag-Start sofort
            // collapsed (synchron in der Modifier-Chain, ohne LaunchedEffect-Verzögerung).
            // LaunchedEffect(isAnyItemDragging) setzt isFocused=false permanent (für Drop-Phase).
            Box(
                modifier = if (currentIsDragging) {
                    // Collapsed bleiben (gleiche heightIn), aber ohne verticalScroll
                    // (unnötig, da Item während Drag nicht interaktiv ist).
                    collapsedHeightDp?.takeIf { hasOverflow }?.let { height ->
                        Modifier.heightIn(max = height)
                    } ?: Modifier
                } else {
                    collapsedHeightDp?.takeIf { (!isFocused || isAnyItemDragging) && hasOverflow }?.let { height ->
                        Modifier
                            .heightIn(max = height)
                            .verticalScroll(scrollState)
                    } ?: Modifier
                }
            ) {
                BasicTextField(
                    value = textFieldValue,
                    onValueChange = { newValue ->
                        // Check for newline (Enter key)
                        if (newValue.text.contains("\n")) {
                            val cleanText = newValue.text.replace("\n", "")
                            textFieldValue = TextFieldValue(
                                text = cleanText,
                                selection = TextRange(cleanText.length)
                            )
                            onTextChange(cleanText)
                            onAddNewItem()
                        } else {
                            if (newValue.text != textFieldValue.text) typing = true
                            textFieldValue = newValue
                            onTextChange(newValue.text)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { focusState ->
                            isFocused = focusState.isFocused
                            typing = false
                        }
                        .alpha(alpha),
                    // 🆕 Issue #156: nicht fokussierbar, Taps gehen an die Zeile
                    enabled = !readOnly,
                    textStyle = LocalTextStyle.current.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        textDecoration = textDecoration
                    ),
                    // 🆕 v1.8.2: Auto-Großschreibung für Satzanfänge in Checklist-Items
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { onAddNewItem() }
                    ),
                    singleLine = false,
                    // 🆕 v1.8.1: maxLines IMMER Int.MAX_VALUE — keine Oszillation möglich
                    // Höhenbegrenzung erfolgt ausschließlich über heightIn-Modifier oben.
                    // Vorher: maxLines=5 → lineCount gedeckelt → Overflow nie erkannt → Deadlock
                    maxLines = Int.MAX_VALUE,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    onTextLayout = { textLayoutResult ->
                        // 🆕 v1.8.1: lineCount ist jetzt akkurat (maxLines=MAX_VALUE deckelt nicht)
                        val lineCount = textLayoutResult.lineCount
                        // IMPL_29e: Nur das gedraggte Item pausiert Overflow-Erkennung.
                        // Nicht-gedraggte Items dürfen auch während eines Drags aktualisieren (Bug 2).
                        if (!isDragging) {
                            val overflow = lineCount > COLLAPSED_MAX_LINES
                            hasOverflow = overflow
                            // Höhe der ersten 5 Zeilen berechnen (einmalig)
                            if (overflow && collapsedHeightDp == null) {
                                collapsedHeightDp = with(density) {
                                    textLayoutResult.getLineBottom(COLLAPSED_MAX_LINES - 1).toDp()
                                }
                            }
                            // Reset wenn Text gekürzt wird
                            if (!overflow) {
                                collapsedHeightDp = null
                            }
                        }
                        if (BuildConfig.DEBUG && lineCount > COLLAPSED_MAX_LINES) {
                            Logger.d(
                                "DragDrop",
                                "[GRADIENT:${item.id.takeLast(6)}] " +
                                    "lines=$lineCount overflow=$hasOverflow " +
                                    "collapsed=$collapsedHeightDp isDrag=$isDragging focused=$isFocused"
                            )
                        }
                        // 🆕 v1.8.1 (IMPL_05): Höhenänderung bei Zeilenumbruch melden
                        if (isFocused && lineCount > lastLineCount && lastLineCount > 0) {
                            onHeightChanged?.invoke()
                        }
                        lastLineCount = lineCount
                    },
                    decorationBox = { innerTextField ->
                        Box {
                            if (textFieldValue.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.item_placeholder),
                                    style = LocalTextStyle.current.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    )
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }

            // 🆕 v1.8.0: Dynamischer Gradient basierend auf Scroll-Position
            // IMPL_29d: animateFloatAsState für sanften Fade-Effekt (~200ms)
            // 🆕 v2.5.0: Cross-fade mit Glow-Animation — der surface-farbige OverflowGradient
            // liegt im Draw-Stack vor dem drawBehind-Radial-Glow und würde diesen im
            // Textbereich visuell verdecken (surfaceColor ≈ opaker Hintergrund).
            // (1f - glowAlpha) blendet den Gradient aus, während der Glow aktiv ist,
            // und lässt ihn nach dem Abklingen sanft zurückkehren.
            val effectiveTopAlpha = topGradientAlpha * (1f - glowAlpha)
            val effectiveBottomAlpha = bottomGradientAlpha * (1f - glowAlpha)

            // Oben: sichtbar wenn nach unten gescrollt (Text oberhalb versteckt)
            if (effectiveTopAlpha > 0f) {
                OverflowGradient(
                    modifier = Modifier.align(Alignment.TopCenter).alpha(effectiveTopAlpha),
                    isTopGradient = true
                )
            }

            // Unten: sichtbar wenn noch Text unterhalb vorhanden
            if (effectiveBottomAlpha > 0f) {
                OverflowGradient(
                    modifier = Modifier.align(Alignment.BottomCenter).alpha(effectiveBottomAlpha),
                    isTopGradient = false
                )
            }

            // Issue #184: Abgehakte Einträge unter der Zeile anbieten. Als Popup, damit die Zeilenhöhe
            // gleich bleibt (Placement-/Collapse-Animationen). Nicht fokussierbar: Tastatur und Cursor
            // bleiben in der Zeile, wer weitertippt, ignoriert das Angebot einfach. Nur solange sichtbar
            // komponiert: so verschwindet es sofort, statt beim Antippen über der wandernden Zeile auszublenden.
            if (typing && isFocused && !isAnyItemDragging && suggestions.isNotEmpty()) {
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { typing = false },
                    properties = PopupProperties(focusable = false)
                ) {
                    suggestions.forEach { suggestion ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = suggestion.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textDecoration = TextDecoration.LineThrough
                                )
                            },
                            onClick = { onSuggestionPick(suggestion.id) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.CheckBox,
                                    contentDescription = stringResource(R.string.checklist_suggestion_checked),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        if (!readOnly) { // 🆕 Issue #156: Menü und Löschen nur beim Bearbeiten
            // 🆕 v2.2.0: MoreVert-Button — sichtbar nur bei Fokus, immer allokiert (kein Layout-Sprung)
            Box {
                IconButton(
                    onClick = {
                        menuForChild = item.indentationLevel > 0
                        showContextMenu = true
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .alpha(if (isFocused && !isAnyItemDragging) 1f else 0f),
                    enabled = isFocused && !isAnyItemDragging
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.checklist_item_menu),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = showContextMenu,
                    onDismissRequest = { showContextMenu = false }
                ) {
                    // Unterpunkte: je nach Ebene Einrücken oder Ausrücken
                    if (!menuForChild) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.checklist_indent)) },
                            onClick = {
                                onIndent()
                                showContextMenu = false
                            },
                            enabled = canIndent,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.FormatIndentIncrease,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.checklist_outdent)) },
                            onClick = {
                                onOutdent()
                                showContextMenu = false
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.FormatIndentDecrease,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.checklist_copy_text)) },
                        onClick = {
                            onCopyText()
                            showContextMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.checklist_duplicate_item)) },
                        onClick = {
                            onDuplicate()
                            showContextMenu = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.CopyAll,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.checklist_copy_to_checklist)) },
                        onClick = {
                            onCopyToChecklist()
                            showContextMenu = false
                        },
                        enabled = item.text.isNotBlank(),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.share_to_calendar)) },
                        onClick = {
                            onAddToCalendar()
                            showContextMenu = false
                        },
                        enabled = item.text.isNotBlank(),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.CalendarMonth,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                }
            }

            // Delete Button
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(36.dp)
                    .padding(top = 4.dp) // 🆕 v1.8.0: Ausrichtung mit Top-aligned Text
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.delete_item),
                    // UI-Beta (C1): so zurückhaltend wie der Griff (60 %). Nur die Tint-Farbe ändert sich,
                    // kein Modifier, keine Größe, keine Eingabefläche (Regel aus dnd-protection).
                    tint = if (LocalNewDesign.current) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DELETE_ICON_ALPHA_NEW_DESIGN)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

// UI-Beta (C1): Deckkraft des Löschen-Kreuzes, gleich der des Griffs
private const val DELETE_ICON_ALPHA_NEW_DESIGN = 0.6f

// Unterpunkte: Einzug je Ebene (ungefähr Griff bis Checkbox-Mitte)
private val INDENT_STEP = 28.dp

// 🆕 v1.8.0: Maximum lines when collapsed (not focused)
private const val COLLAPSED_MAX_LINES = 5

// IMPL_29d: Duration for gradient fade animation (ms)
private const val GRADIENT_FADE_DURATION_MS = 200

// IMPL_29d: Delay after drag ends to allow layout pass before reading scrollState.maxValue
private const val DRAG_END_LAYOUT_DELAY_MS = 50L

// 🆕 v2.5.0: Scale-pop animation values for checkbox tap feedback.
// Phase 1: tween to peak (CHECK_ANIM_SCALE_UP_MS ms), Phase 2: spring back to 1f.
private const val CHECK_ANIM_SCALE_PEAK = 1.5f // raised from 1.25f for visibility
private const val CHECK_ANIM_SCALE_UP_MS = 80

// 🆕 v2.5.0: Radial glow animation values for checkbox tap feedback.
// Fast fade-in matches scale-up; slower fade-out feels natural for a soft glow.
// CHECK_GLOW_RADIUS_FACTOR is multiplied with size.width: at factor 0.55 the row's
// horizontal edge sits at ~91% of the gradient radius → edge alpha ≈ 5% of center →
// no visible cutoff, smooth falloff into transparency.
private const val CHECK_GLOW_CENTER_ALPHA = 0.55f
private const val CHECK_GLOW_FADE_OUT_MS = 450
private const val CHECK_GLOW_RADIUS_FACTOR = 0.55f

// ════════════════════════════════════════════════════════════════
// 🆕 v1.8.0: Preview Composables for Manual Testing
// ════════════════════════════════════════════════════════════════

@Suppress("UnusedPrivateMember")
@Preview(showBackground = true)
@Composable
private fun ChecklistItemRowShortTextPreview() {
    ChecklistItemRow(
        item = ChecklistItemState(
            id = "preview-1",
            text = "Kurzer Text",
            isChecked = false
        ),
        onTextChange = {},
        onCheckedChange = {},
        onDelete = {},
        onAddNewItem = {},
        onCopyText = {},
        onDuplicate = {},
        onCopyToChecklist = {},
        onAddToCalendar = {},
        isDragging = false,
        dragModifier = Modifier
    )
}

@Suppress("UnusedPrivateMember")
@Preview(showBackground = true)
@Composable
private fun ChecklistItemRowLongTextPreview() {
    ChecklistItemRow(
        item = ChecklistItemState(
            id = "preview-2",
            text = "Dies ist ein sehr langer Text der sich über viele Zeilen erstreckt " +
                "und dazu dient den Overflow-Gradient zu demonstrieren. Er hat deutlich " +
                "mehr als fünf Zeilen wenn er in der normalen Breite eines Smartphones " +
                "angezeigt wird und sollte einen schönen Fade-Effekt am unteren Rand zeigen. " +
                "Dieser zusätzliche Text sorgt dafür, dass wir wirklich genug Zeilen haben " +
                "um den Gradient sichtbar zu machen.",
            isChecked = false
        ),
        onTextChange = {},
        onCheckedChange = {},
        onDelete = {},
        onAddNewItem = {},
        onCopyText = {},
        onDuplicate = {},
        onCopyToChecklist = {},
        onAddToCalendar = {},
        isDragging = false,
        dragModifier = Modifier
    )
}

@Suppress("UnusedPrivateMember")
@Preview(showBackground = true)
@Composable
private fun ChecklistItemRowCheckedPreview() {
    ChecklistItemRow(
        item = ChecklistItemState(
            id = "preview-3",
            text = "Erledigte Aufgabe mit durchgestrichenem Text",
            isChecked = true
        ),
        onTextChange = {},
        onCheckedChange = {},
        onDelete = {},
        onAddNewItem = {},
        onCopyText = {},
        onDuplicate = {},
        onCopyToChecklist = {},
        onAddToCalendar = {},
        isDragging = false,
        dragModifier = Modifier
    )
}

// 🆕 v1.8.0: IMPL_023 - Preview for dragging state
@Suppress("UnusedPrivateMember")
@Preview(showBackground = true)
@Composable
private fun ChecklistItemRowDraggingPreview() {
    ChecklistItemRow(
        item = ChecklistItemState(
            id = "preview-4",
            text = "Wird gerade verschoben - Handle ist highlighted",
            isChecked = false
        ),
        onTextChange = {},
        onCheckedChange = {},
        onDelete = {},
        onAddNewItem = {},
        onCopyText = {},
        onDuplicate = {},
        onCopyToChecklist = {},
        onAddToCalendar = {},
        isDragging = true,
        dragModifier = Modifier
    )
}
