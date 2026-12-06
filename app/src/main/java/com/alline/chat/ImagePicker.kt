package com.alline.chat

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.kyant.shapes.Capsule
import kotlinx.coroutines.launch
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.GlassStyles

/**
 * Real bottom-sheet image picker.
 *
 *  - Light-gray sheet, very rounded top corners, no header / X — the only chrome is a
 *    grab bar.
 *  - Follows the user's finger in real time: the whole sheet's vertical translation is
 *    bound to a draggable state. Releasing the drag either animates back to rest or, if
 *    the user pulled past the dismiss threshold, slides off and closes.
 *  - Camera tile as the first cell (spans 2 cols). Multi-select uses corner rings that
 *    fade their numbered index in over 250 ms.
 *  - When at least one image is picked, a plain TextField + arrow-button row appears at
 *    the bottom — no backdrop, no pill, just text on the sheet colour.
 */
@Composable
fun ImagePicker(
    masterBackdrop: GlassBackdrop, // kept in the signature so the call site doesn't change
    onClose: () -> Unit,
    onImageSelected: (Uri) -> Unit,
    onImagesSelected: (List<Uri>, String) -> Unit,
    onOpenCamera: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val coScope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    Manifest.permission.READ_MEDIA_IMAGES
                else
                    Manifest.permission.READ_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    Manifest.permission.READ_MEDIA_IMAGES
                else
                    Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
    }

    var items by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    LaunchedEffect(hasPermission) {
        if (hasPermission) items = GalleryRepository.recentMedia(context)
    }

    val selected = remember { mutableStateListOf<Uri>() }
    var caption by remember { mutableStateOf("") }

    // Debug log + over-cap warning. On every selection change we sum the byte
    // sizes off the main thread (also lets us count how many individual files
    // exceed the 100MB per-upload cap). When the user just newly selected an
    // over-cap file we surface a Toast right away so they don't tap Send and
    // wonder why one file silently disappeared. `warnedOversizeUris` is keyed by
    // URI so the same file doesn't re-Toast every time the user toggles a sibling.
    val warnedOversizeUris = remember { mutableSetOf<String>() }
    LaunchedEffect(selected.size) {
        if (selected.isEmpty()) return@LaunchedEffect
        val urisSnapshot = selected.toList()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cr = context.contentResolver
            var total = 0L
            var unknownCount = 0
            val newlyOversize = mutableListOf<Uri>()
            for (uri in urisSnapshot) {
                val size = runCatching {
                    cr.openAssetFileDescriptor(uri, "r")?.use { fd ->
                        if (fd.length != android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH) fd.length else -1L
                    } ?: -1L
                }.getOrDefault(-1L)
                if (size >= 0) total += size else unknownCount += 1
                if (size > NetworkModule.MAX_UPLOAD_BYTES && warnedOversizeUris.add(uri.toString())) {
                    newlyOversize += uri
                }
            }
            val mb = total / (1024.0 * 1024.0)
            val unknownNote = if (unknownCount > 0) ", $unknownCount unknown-size" else ""
            DebugState.log(
                "Gallery",
                "selected ${urisSnapshot.size} item(s), total ${"%.2f".format(mb)} MB$unknownNote"
            )
            if (newlyOversize.isNotEmpty()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    val n = newlyOversize.size
                    val msg = if (n == 1) "1 file exceeds 100 MB and won't be sent"
                              else "$n files exceed 100 MB and won't be sent"
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Local backdrop that captures the photo grid below it. The caption pill samples
    // from THIS instead of the masterBackdrop, so its glass effect actually refracts
    // the photos behind it — not the chat sitting under the whole sheet.
    val gridBackdrop = rememberGlassBackdrop()

    // Bouncy snap-point sheet. The sheet's *top* position (from screen-top) is the one
    // value that drives layout. Three rest positions:
    //   - expandedTopPx = 0f                            → full-screen
    //   - collapsedTopPx = screenHeight * 0.25f         → ~75% of the screen
    //   - closedTopPx = screenHeight                    → off-screen / dismissed
    // Drag the handle freely between them; on release, snap to the nearest rest with a
    // bouncy spring. Sheet's height = screenHeight - visibleTop, so as the user drags
    // up the sheet grows upward (no awkward translation overshoot).
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val expandedTopPx = 0f
    val collapsedTopPx = screenHeightPx * 0.25f
    val closedTopPx = screenHeightPx

    var sheetTopPx by remember { androidx.compose.runtime.mutableFloatStateOf(collapsedTopPx) }
    val releaseAnim = remember { Animatable(collapsedTopPx) }
    var isAnimating by remember { mutableStateOf(false) }
    val visibleTopPx = if (isAnimating) releaseAnim.value else sheetTopPx

    val dragState = rememberDraggableState { delta ->
        if (isAnimating) {
            isAnimating = false
            sheetTopPx = releaseAnim.value
        }
        sheetTopPx = (sheetTopPx + delta).coerceIn(expandedTopPx, closedTopPx)
    }

    // Animate-to-nearest-rest spring used both by the drag handle's `onDragStopped`
    // and the nested-scroll fling. Centralised so behaviour stays identical.
    suspend fun snapSheet(velocity: Float) {
        val midExpandCollapse = (expandedTopPx + collapsedTopPx) * 0.5f
        val midCollapseClose = (collapsedTopPx + closedTopPx) * 0.5f
        val target = when {
            velocity > 1800f -> closedTopPx
            velocity < -1800f -> expandedTopPx
            sheetTopPx < midExpandCollapse -> expandedTopPx
            sheetTopPx < midCollapseClose -> collapsedTopPx
            else -> closedTopPx
        }
        isAnimating = true
        releaseAnim.snapTo(sheetTopPx)
        releaseAnim.animateTo(
            targetValue = target,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
        sheetTopPx = target
        isAnimating = false
        if (target == closedTopPx) onClose()
    }

    // Hook grid scrolls into the sheet: scroll up at top → grow the sheet first;
    // grid couldn't scroll further down → shrink the sheet (eventually close it).
    val nestedScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                val dy = available.y
                // Finger up (dy < 0) while sheet isn't fully expanded → consume into
                // sheet expansion before the grid sees it.
                if (dy < 0f && sheetTopPx > expandedTopPx) {
                    val newTop = (sheetTopPx + dy).coerceAtLeast(expandedTopPx)
                    val consumed = newTop - sheetTopPx
                    sheetTopPx = newTop
                    return androidx.compose.ui.geometry.Offset(0f, consumed)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                val dy = available.y
                // Grid couldn't consume a downward drag (it's at the top) → shrink the
                // sheet by that remainder. Eventually it crosses the close threshold.
                if (dy > 0f && sheetTopPx < closedTopPx) {
                    val newTop = (sheetTopPx + dy).coerceAtMost(closedTopPx)
                    val gained = newTop - sheetTopPx
                    sheetTopPx = newTop
                    return androidx.compose.ui.geometry.Offset(0f, gained)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                // Snap the sheet on every fling unless it's already exactly at a rest.
                if (sheetTopPx != expandedTopPx && sheetTopPx != closedTopPx) {
                    snapSheet(available.y)
                    return available
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }

    val onSheet = Color(0xFF1C1C1E)
    val mutedSheet = Color(0xFF8E8E93)

    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val sheetHeightDp = with(density) {
        (screenHeightPx - visibleTopPx).coerceAtLeast(0f).toDp()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(sheetHeightDp)
            // sheet glass, its content kept inside the rounded top
            .glass(masterBackdrop, rememberGlassState(masterBackdrop, GlassStyles.Thick), GlassShape.rounded(28.dp), GlassStyles.Thick)
            .clip(sheetShape)
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStopped = { velocity -> snapSheet(velocity) }
            )
            .nestedScroll(nestedScroll)
    ) {
        // Grab bar — the only chrome up top.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.Black.copy(alpha = 0.22f))
            )
        }

        if (!hasPermission) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Allow gallery access to share photos", color = mutedSheet, fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(AppTheme.accent)
                            .clickable {
                                permissionLauncher.launch(
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                                        Manifest.permission.READ_MEDIA_IMAGES
                                    else
                                        Manifest.permission.READ_EXTERNAL_STORAGE
                                )
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text("Allow", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            return@Column
        }

        // Two siblings inside the same Box:
        //   1) Grid wrapped in `glassSource(gridBackdrop)` — captures the photos.
        //   2) Caption pill on top with `glass(gridBackdrop, ...)` — reads from (1).
        // Crucially the pill is a SIBLING of the captured layer, never a child, so
        // sampling never recurses into itself (that was the v2.0.6 crash).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val gridState = rememberLazyGridState()

            // Photos grouped by calendar month. Labels follow `MMMM - yyyy`, so e.g.
            // "May - 2026". Locale-aware — the month name picks up the system language.
            val monthGroups = remember(items) {
                if (items.isEmpty()) emptyList()
                else {
                    val fmt = java.text.SimpleDateFormat("MMMM - yyyy", java.util.Locale.getDefault())
                    val cal = java.util.Calendar.getInstance()
                    val out = mutableListOf<Pair<String, MutableList<GalleryItem>>>()
                    var lastYM = -1
                    for (g in items) {
                        cal.timeInMillis = g.dateAddedSec * 1000L
                        val ym = cal.get(java.util.Calendar.YEAR) * 100 + cal.get(java.util.Calendar.MONTH)
                        if (ym != lastYM) {
                            out += fmt.format(cal.time) to mutableListOf()
                            lastYM = ym
                        }
                        out.last().second += g
                    }
                    out.map { it.first to it.second.toList() }
                }
            }

            // Total grid rows used by the scrollbar to translate scroll position to
            // thumb position. Each group contributes 1 header row + photo rows;
            // group 0 also has a super-row item (one grid row, two cells tall).
            val totalGridRows = remember(monthGroups) {
                var n = 0
                monthGroups.forEachIndexed { idx, (_, list) ->
                    n += 1
                    if (idx == 0) {
                        n += 1
                        n += (((list.size - 4).coerceAtLeast(0)) + 2) / 3
                    } else {
                        n += (list.size + 2) / 3
                    }
                }
                n
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassSource(gridBackdrop)
            ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)
            ) {
                monthGroups.forEachIndexed { groupIdx, (label, groupItems) ->
                    val groupSize = groupItems.size
                    val drop4Empty = groupIdx == 0 && groupSize <= 4
                    // Section header — left-aligned SF Pro ExtraBold, "May - 2026". Bigger
                    // and with extra top breathing room on every group after the first so
                    // the sections feel like distinct blocks rather than one continuous grid.
                    item(span = { GridItemSpan(maxLineSpan) }, key = "h_$label") {
                        Text(
                            text = label,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 36.sp,
                            lineHeight = 40.sp,
                            letterSpacing = (-0.5).sp,
                            color = onSheet,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 8.dp,
                                    top = if (groupIdx == 0) 6.dp else 32.dp,
                                    bottom = 12.dp
                                )
                        )
                    }
                    if (groupIdx == 0) {
                        // Super-row: camera (1 cell wide × 2 cells tall) + first 4 photos in
                        // a 2×2 block. `BoxWithConstraints` measures the row so children
                        // pixel-align with the 3-col grid below.
                        item(span = { GridItemSpan(maxLineSpan) }, key = "super_$label") {
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val gap = 2.dp
                                val cellSize = (maxWidth - gap * 2) / 3
                                val rowHeight = cellSize * 2 + gap
                                val firstFour = groupItems.take(4)
                                // Outer corners of the section (group 0). The camera always
                                // owns top-left; bottom-left/right belong to the super-row
                                // only when there are no extra photos below.
                                val cameraShape = sectionCornerShape(
                                    tl = true,
                                    tr = false,
                                    bl = drop4Empty,
                                    br = false
                                )
                                Row(
                                    modifier = Modifier.height(rowHeight),
                                    horizontalArrangement = Arrangement.spacedBy(gap)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(cellSize)
                                            .fillMaxHeight()
                                            .clip(cameraShape)
                                            .background(Color(0xFFE5E5EA))
                                            .clickable(onClick = onOpenCamera),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            AppIcons.PhotoCamera,
                                            null,
                                            tint = onSheet,
                                            modifier = Modifier.size(48.dp)
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                        for (rowStart in listOf(0, 2)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                                for (col in 0..1) {
                                                    val photoIdx = rowStart + col
                                                    val photo = firstFour.getOrNull(photoIdx)
                                                    if (photo != null) {
                                                        val isSelected = selected.contains(photo.uri)
                                                        val selectionIndex = if (isSelected) selected.indexOf(photo.uri) + 1 else 0
                                                        // Only the top-right (idx 1) and (if there
                                                        // are no extra photos below) bottom-right
                                                        // (idx 3) cells of the 2×2 touch the
                                                        // section's outer edge.
                                                        val shape = sectionCornerShape(
                                                            tl = false,
                                                            tr = photoIdx == 1,
                                                            bl = false,
                                                            br = drop4Empty && photoIdx == 3
                                                        )
                                                        PhotoCell(
                                                            item = photo,
                                                            isSelected = isSelected,
                                                            selectionIndex = selectionIndex,
                                                            onCircleClick = {
                                                                if (isSelected) selected.remove(photo.uri)
                                                                else selected.add(photo.uri)
                                                            },
                                                            onTileClick = {
                                                                if (selected.isNotEmpty()) {
                                                                    if (isSelected) selected.remove(photo.uri) else selected.add(photo.uri)
                                                                } else {
                                                                    onImageSelected(photo.uri)
                                                                }
                                                            },
                                                            modifier = Modifier.size(cellSize),
                                                            shape = shape
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        val drop4 = groupItems.drop(4)
                        val drop4Last = drop4.size - 1
                        val drop4LastRowFirst = if (drop4.isEmpty()) -1 else (drop4Last / 3) * 3
                        itemsIndexed(drop4, key = { _, it -> it.uri.toString() }) { idx, item ->
                            val isSelected = selected.contains(item.uri)
                            val selectionIndex = if (isSelected) selected.indexOf(item.uri) + 1 else 0
                            // No top corners — the super-row sits above. The last row of
                            // photos owns the section's bottom-left / bottom-right.
                            val shape = sectionCornerShape(
                                tl = false,
                                tr = false,
                                bl = idx == drop4LastRowFirst,
                                br = idx == drop4Last
                            )
                            PhotoCell(
                                item = item,
                                isSelected = isSelected,
                                selectionIndex = selectionIndex,
                                onCircleClick = {
                                    if (isSelected) selected.remove(item.uri)
                                    else selected.add(item.uri)
                                },
                                onTileClick = {
                                    if (selected.isNotEmpty()) {
                                        if (isSelected) selected.remove(item.uri) else selected.add(item.uri)
                                    } else {
                                        onImageSelected(item.uri)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                shape = shape
                            )
                        }
                    } else {
                        val n = groupSize
                        val firstRowLast = minOf(3, n) - 1
                        val lastIdx = n - 1
                        val lastRowFirst = (lastIdx / 3) * 3
                        itemsIndexed(groupItems, key = { _, it -> it.uri.toString() }) { idx, item ->
                            val isSelected = selected.contains(item.uri)
                            val selectionIndex = if (isSelected) selected.indexOf(item.uri) + 1 else 0
                            // Photos at the 4 corners of the section get rounded outer
                            // corners. Tiny groups (1–2 photos) end up with all corners
                            // rounded on the single visible cell — that's the desired look.
                            val shape = sectionCornerShape(
                                tl = idx == 0,
                                tr = idx == firstRowLast,
                                bl = idx == lastRowFirst,
                                br = idx == lastIdx
                            )
                            PhotoCell(
                                item = item,
                                isSelected = isSelected,
                                selectionIndex = selectionIndex,
                                onCircleClick = {
                                    if (isSelected) selected.remove(item.uri)
                                    else selected.add(item.uri)
                                },
                                onTileClick = {
                                    if (selected.isNotEmpty()) {
                                        if (isSelected) selected.remove(item.uri) else selected.add(item.uri)
                                    } else {
                                        onImageSelected(item.uri)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                shape = shape
                            )
                        }
                    }
                }
            }
            }   // ← close the layerBackdrop'd Box: the grid is fully drawn / captured
                //   into `gridBackdrop` by this point.

            // ── Round scrollbar ───────────────────────────────────────────────
            // Two-tier state model so dragging the thumb (or scrolling the grid)
            // doesn't recompose anything:
            //   - `stableMetrics` derives values that only change with viewport /
            //     item geometry. derivedStateOf compares by content, so while the
            //     grid scrolls (layoutInfo updates every frame) the returned value
            //     is identical — no recomposition propagates.
            //   - `thumbTopPxState` changes every scroll frame, but we read it only
            //     inside `Modifier.graphicsLayer { translationY = … }`, which re-runs
            //     the layer phase only, never composition. That's the difference
            //     between buttery and the old laggy version.
            if (totalGridRows > 4) {
                val spacingPx = with(density) { 2.dp.toPx() }
                val minThumbPx = with(density) { 56.dp.toPx() }
                var trackHeightPx by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }

                // Row-based progression. With variable row heights (headers, super-row,
                // photo rows), pixel-accurate math would mean tracking each row's
                // measured height — overkill for a visual indicator. Instead we treat
                // every grid row as a uniform "step": the thumb advances 1/totalRows
                // per row crossed. Within a row, we interpolate using `offset.y / row
                // size.height`. Headers and the super-row are visually a different
                // size than photo rows, so the thumb moves slightly faster/slower over
                // those — acceptable since they only occupy a small fraction of the
                // overall list.
                val stableMetricsState = remember(gridState, totalGridRows) {
                    androidx.compose.runtime.derivedStateOf {
                        val info = gridState.layoutInfo
                        val viewportPx = info.viewportSize.height.toFloat()
                        // Photo cell height: pick a visible item that doesn't span the
                        // full row (headers and the super-row both do).
                        val cellHeightPx = info.visibleItemsInfo
                            .firstOrNull { it.size.width.toFloat() < info.viewportSize.width.toFloat() * 0.9f }
                            ?.size?.height?.toFloat() ?: 0f
                        if (viewportPx <= 0f || cellHeightPx <= 0f || trackHeightPx <= 0f || totalGridRows <= 1) {
                            null
                        } else {
                            val rowStridePx = cellHeightPx + spacingPx
                            val approxContentPx = totalGridRows * rowStridePx
                            val visibleRatio = (viewportPx / approxContentPx).coerceIn(0.06f, 1f)
                            val thumbHeightPx = (trackHeightPx * visibleRatio).coerceAtLeast(minThumbPx)
                            val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                            ScrollbarMetrics(thumbHeightPx, travelPx, rowStridePx, totalGridRows.toFloat())
                        }
                    }
                }

                val thumbTopPxState = remember(gridState) {
                    androidx.compose.runtime.derivedStateOf {
                        val m = stableMetricsState.value ?: return@derivedStateOf 0f
                        val firstVisible = gridState.layoutInfo.visibleItemsInfo.firstOrNull()
                            ?: return@derivedStateOf 0f
                        val withinRow = (-firstVisible.offset.y.toFloat() /
                            firstVisible.size.height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        val progress = firstVisible.row.toFloat() + withinRow
                        val denom = (m.maxScrollPx - 1f).coerceAtLeast(1f)
                        (progress / denom).coerceIn(0f, 1f) * m.travelPx
                    }
                }

                val scrollbarDrag = rememberDraggableState { delta ->
                    val m = stableMetricsState.value ?: return@rememberDraggableState
                    // thumb px → fraction → rows → grid px (rows × stride).
                    val gridPxDelta = delta * (m.maxScrollPx * m.rowHeightPx / m.travelPx)
                    gridState.dispatchRawDelta(gridPxDelta)
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 4.dp, top = 12.dp, bottom = 12.dp)
                        .fillMaxHeight()
                        .width(14.dp)
                        .onSizeChanged { trackHeightPx = it.height.toFloat() }
                ) {
                    val m = stableMetricsState.value
                    if (m != null) {
                        val thumbDp = with(density) { m.thumbHeightPx.toDp() }
                        Box(
                            modifier = Modifier
                                .graphicsLayer { translationY = thumbTopPxState.value }
                                .fillMaxWidth()
                                .height(thumbDp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(Color.Black.copy(alpha = 0.40f))
                                .draggable(
                                    state = scrollbarDrag,
                                    orientation = Orientation.Vertical
                                )
                        )
                    }
                }
            }

            // Floating Liquid-Glass caption — SIBLING of the captured layer, never a
            // child of it (drawing a backdrop while inside it = recursion = crash).
            // Fades in/out as the selection set becomes (non-)empty.
            androidx.compose.animation.AnimatedVisibility(
                visible = selected.isNotEmpty(),
                enter = fadeIn(animationSpec = tween(500)),
                exit = fadeOut(animationSpec = tween(500)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .glass(gridBackdrop, rememberGlassState(gridBackdrop))
                            .padding(horizontal = 18.dp)
                    ) {
                        BasicTextField(
                            value = caption,
                            onValueChange = { caption = it },
                            modifier = Modifier.fillMaxSize(),
                            textStyle = TextStyle(fontSize = 15.sp, color = onSheet),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(AppTheme.accent),
                            decorationBox = { inner ->
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    if (caption.isEmpty()) {
                                        Text("Add a caption", color = mutedSheet, fontSize = 15.sp)
                                    }
                                    inner()
                                }
                            }
                        )
                    }
                    Spacer(Modifier.size(10.dp))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(AppTheme.accent)
                            .clickable {
                                onImagesSelected(selected.toList(), caption)
                                selected.clear()
                                caption = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            AppIcons.ArrowUpward,
                            "Send",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * One photo tile. Coil's `crossfade(220)` makes thumbs fade in as they decode — without
 * it the grid pops abruptly while scrolling fast. `shape` is `RectangleShape` for inner
 * cells and a `RoundedCornerShape` with the outer corner(s) rounded for cells at the
 * visual corners of a month section.
 */
@Composable
private fun PhotoCell(
    item: GalleryItem,
    isSelected: Boolean,
    selectionIndex: Int,
    onCircleClick: () -> Unit,
    onTileClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape
) {
    val context = LocalContext.current
    val request = remember(item.uri, item.isVideo) {
        ImageRequest.Builder(context)
            .data(item.uri)
            .crossfade(220)
            .apply {
                // VideoFrameDecoder picks up `videoFrameMillis` to pull a specific
                // frame from the file. 0 = first frame, which matches every other
                // gallery's video-thumbnail convention.
                if (item.isVideo) videoFrameMillis(0)
            }
            .build()
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color(0xFFE5E5EA))
            .clickable(onClick = onTileClick)
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (item.isVideo) {
            // Centered play badge so a video tile reads as a video at a glance, even
            // before the user notices the duration in the corner.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) AppTheme.accent else Color.Black.copy(alpha = 0.22f)
                )
                .clickable(onClick = onCircleClick),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = isSelected,
                enter = fadeIn(animationSpec = tween(250)),
                exit = fadeOut(animationSpec = tween(180))
            ) {
                Text(
                    text = selectionIndex.toString(),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (!isSelected) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.45f))
                )
            }
        }
        if (item.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                val totalSec = (item.durationMs / 1000).toInt()
                Text(
                    text = "%d:%02d".format(totalSec / 60, totalSec % 60),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * The clip shape for a cell at a given corner of a month "section." `tl`/`tr`/`bl`/`br`
 * mark the corners that should be rounded — inner cells get `RectangleShape`. Used for
 * both photo cells and the camera tile so each section reads as a self-contained block.
 */
private fun sectionCornerShape(tl: Boolean, tr: Boolean, bl: Boolean, br: Boolean): Shape {
    if (!tl && !tr && !bl && !br) return RectangleShape
    val r = 20.dp
    return RoundedCornerShape(
        topStart = if (tl) r else 0.dp,
        topEnd = if (tr) r else 0.dp,
        bottomStart = if (bl) r else 0.dp,
        bottomEnd = if (br) r else 0.dp
    )
}

private data class ScrollbarMetrics(
    val thumbHeightPx: Float,
    val travelPx: Float,
    // Stride between consecutive photo rows: cellHeightPx + spacingPx. Used to convert
    // a row delta back into pixels for `dispatchRawDelta`.
    val rowHeightPx: Float,
    // Total grid rows (each header / super-row / photo row counts as 1). The thumb's
    // travel is divided over this count.
    val maxScrollPx: Float
)
