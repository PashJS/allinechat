package com.alline.liquidpreview

import com.alline.liquidglass.glassSource
import com.alline.liquidglass.glassDark
import com.alline.liquidglass.GlassInk
import com.alline.liquidglass.components.GlassScrollEdge
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.BookmarkSimple
import com.adamglin.phosphoricons.regular.Camera
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.ArrowsDownUp
import com.adamglin.phosphoricons.regular.CheckCircle
import com.adamglin.phosphoricons.regular.Export
import com.adamglin.phosphoricons.regular.FolderPlus
import com.adamglin.phosphoricons.regular.GridFour
import com.adamglin.phosphoricons.regular.ListBullets
import com.adamglin.phosphoricons.regular.PushPin
import com.adamglin.phosphoricons.regular.SquaresFour
import com.adamglin.phosphoricons.regular.DotsThree
import com.adamglin.phosphoricons.regular.Drop
import com.adamglin.phosphoricons.regular.Flag
import com.adamglin.phosphoricons.regular.Gear
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.Phone
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.ShareNetwork
import com.adamglin.phosphoricons.regular.Sparkle
import com.adamglin.phosphoricons.regular.Star
import com.adamglin.phosphoricons.regular.Trash
import com.adamglin.phosphoricons.regular.VideoCamera
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassContainer
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.LocalGlassLight
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassComposer
import com.alline.liquidglass.components.GlassIcon
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassLabel
import com.alline.liquidglass.components.GlassMenuButton
import com.alline.liquidglass.components.GlassMenuHost
import com.alline.liquidglass.components.GlassMenuState
import com.alline.liquidglass.components.GlassMenuItem
import com.alline.liquidglass.components.GlassMenuSection
import com.alline.liquidglass.components.rememberGlassMenuState
import com.alline.liquidglass.components.GlassSearchField
import com.alline.liquidglass.components.GlassSheet
import com.alline.liquidglass.components.GlassSlider
import com.alline.liquidglass.components.GlassTab
import com.alline.liquidglass.components.GlassTabBar
import com.alline.liquidglass.components.GlassToggle
import com.alline.liquidglass.components.GlassToolbar
import com.alline.liquidglass.components.GlassToolbarItem
import com.alline.liquidglass.glassTouchable
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.rememberGlassState
import kotlin.math.roundToInt

private val Blue = Color(0xFF0A84FF)

/** Our engine: the screen picked in the tab bar, plus the menu and demo sheet overlays. */
@Composable
fun OurScreens(m: PreviewModel, glass: GlassBackdrop) {
    val menu = rememberGlassMenuState()
    val sections = moreMenu()
    MenuHarness(m, menu)
    val menuButton: @Composable () -> Unit = { GlassMenuButton(menu, sections, glass, style = m.style) }
    // the search page records its own content; the tab bar over it sees that
    val searchPage = rememberGlassBackdrop()

    Box(Modifier.fillMaxSize()) {
        when (m.screen) {
            Screen.Gallery -> Gallery(m, glass, menuButton) { m.sheetOpen = true }
            Screen.Merge -> Merge(m, glass, menuButton) { m.sheetOpen = true }
            Screen.Light -> Light(m, glass)
            Screen.Chat -> Chat(m, glass)
            Screen.Search -> Search(m, glass, searchPage)
        }
        if (m.screen != Screen.Chat) {
            GlassTabBar(
                tabs = Screen.entries.map { GlassTab(it.label, it.icon) },
                selected = m.screen.ordinal,
                onSelect = { m.screen = Screen.entries[it] },
                backdrop = if (m.screen == Screen.Search) searchPage else glass,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                accent = Blue,
                style = m.barStyle,
                minimized = m.minimized,
                containerAlpha = m.footerTint,
            )
        }
        GlassMenuHost(menu, glass)
        DemoSheet(m.sheetOpen, { m.sheetOpen = false }, glass, m)
    }
}

/**
 * The screenshot harness opens the menu through the model. Kept in its own scope, so the
 * menu opening and closing doesn't recompose the screen around it.
 */
@Composable
private fun MenuHarness(m: PreviewModel, menu: GlassMenuState) {
    LaunchedEffect(m.menuOpen) { if (m.menuOpen) menu.open() }
    LaunchedEffect(menu.isOpen) { if (!menu.isOpen) m.menuOpen = false }
}

/**
 * What the ⋯ menu holds, as an iOS 26 app's: quick actions side by side, commands with
 * their symbols, a sort submenu whose current choice is checked and shown under its name, a
 * view submenu, and Delete on its own in red.
 */
@Composable
private fun moreMenu(): List<GlassMenuSection> {
    var sort by remember { mutableStateOf("Name") }
    var ascending by remember { mutableStateOf(true) }
    var view by remember { mutableStateOf("Icons") }
    var pinned by remember { mutableStateOf(false) }
    return remember(sort, ascending, view, pinned) {
        listOf(
            GlassMenuSection(
                listOf(
                    GlassMenuItem("Copy", PhosphorIcons.Regular.Copy) {},
                    GlassMenuItem("Share", PhosphorIcons.Regular.Export) {},
                    GlassMenuItem("Favourite", PhosphorIcons.Regular.Star) {},
                ),
                compact = true,
            ),
            GlassMenuSection(
                listOf(
                    GlassMenuItem("Select", PhosphorIcons.Regular.CheckCircle) {},
                    GlassMenuItem("New Folder", PhosphorIcons.Regular.FolderPlus) {},
                    GlassMenuItem(if (pinned) "Unpin" else "Pin", PhosphorIcons.Regular.PushPin) { pinned = !pinned },
                ),
            ),
            GlassMenuSection(
                listOf(
                    GlassMenuItem(
                        "Sort By", PhosphorIcons.Regular.ArrowsDownUp,
                        subtitle = sort,
                        submenu = listOf(
                            GlassMenuSection(
                                listOf("Name", "Date", "Size", "Kind").map { option ->
                                    GlassMenuItem(option, checked = option == sort) { sort = option }
                                },
                            ),
                            GlassMenuSection(
                                listOf(
                                    GlassMenuItem("Ascending", checked = ascending) { ascending = true },
                                    GlassMenuItem("Descending", checked = !ascending) { ascending = false },
                                ),
                            ),
                        ),
                    ),
                    GlassMenuItem(
                        "View Options", PhosphorIcons.Regular.SquaresFour,
                        submenu = listOf(
                            GlassMenuSection(
                                listOf(
                                    GlassMenuItem("Icons", PhosphorIcons.Regular.GridFour, checked = view == "Icons") { view = "Icons" },
                                    GlassMenuItem("List", PhosphorIcons.Regular.ListBullets, checked = view == "List") { view = "List" },
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            GlassMenuSection(listOf(GlassMenuItem("Report", PhosphorIcons.Regular.Flag) {})),
            GlassMenuSection(listOf(GlassMenuItem("Delete", PhosphorIcons.Regular.Trash, destructive = true) {})),
        )
    }
}

/** Readable over any background: white with a soft shadow. */
internal val Caption = TextStyle(color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 6f))

@Composable
private fun Title(text: String, sub: String) {
    BasicText(text, style = Caption.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold))
    BasicText(sub, style = Caption.copy(color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp))
}

@Composable
private fun CaptionText(text: String, modifier: Modifier = Modifier) =
    BasicText(text, modifier, style = Caption.copy(fontSize = 15.sp))

@Composable
private fun Gallery(m: PreviewModel, glass: GlassBackdrop, menuButton: @Composable () -> Unit, openSheet: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var wifi by remember { mutableStateOf(true) }
    var bluetooth by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(0.6f) }
    val card = rememberGlassBackdrop()
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 72.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassBackButton(onClick = {}, backdrop = glass, style = m.style)
            Spacer(Modifier.weight(1f))
            GlassButton(onClick = {}, backdrop = glass, style = m.style) { GlassLabel("Edit") }
            menuButton()
        }
        GlassSearchField(query, { query = it }, glass, style = m.style, accent = Blue)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(onClick = {}, backdrop = glass, style = GlassStyles.tinted(Blue)) {
                GlassLabel("Done", color = Color.White)
            }
            GlassButton(onClick = {}, backdrop = glass, style = GlassStyles.Clear) {
                GlassIcon(PhosphorIcons.Regular.Camera, null)
                GlassLabel("Clear")
            }
            GlassButton(onClick = openSheet, backdrop = glass, style = m.style) { GlassLabel("Sheet") }
        }
        GlassSurface(
            glass,
            Modifier.fillMaxWidth(),
            GlassShape.rounded(28.dp),
            m.style,
            export = card,
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassLabel("Wi-Fi", Modifier.weight(1f), weight = FontWeight.Normal)
                    GlassToggle(wifi, { wifi = it }, card)
                }
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassLabel("Bluetooth", Modifier.weight(1f), weight = FontWeight.Normal)
                    GlassToggle(bluetooth, { bluetooth = it }, card)
                }
                GlassLabel("Volume", Modifier.padding(top = 6.dp), weight = FontWeight.Normal)
                GlassSlider(volume, { volume = it }, card)
            }
        }
        GlassToolbar(
            items = listOf(
                GlassToolbarItem(PhosphorIcons.Regular.Heart, "Like") {},
                GlassToolbarItem(PhosphorIcons.Regular.ShareNetwork, "Share") {},
                GlassToolbarItem(PhosphorIcons.Regular.BookmarkSimple, "Save") {},
                GlassToolbarItem(PhosphorIcons.Regular.Trash, "Delete") {},
            ),
            backdrop = glass,
            style = m.style,
        )
    }
}

/** Shapes you can drag into each other to watch them melt together and pull apart. */
@Composable
private fun Merge(m: PreviewModel, glass: GlassBackdrop, menuButton: @Composable () -> Unit, openSheet: () -> Unit) {
    val density = LocalDensity.current
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 72.dp, bottom = 100.dp)
    ) {
        Title("Merge & morph", "Drag the shapes into each other. The menu grows out of its button.")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(onClick = openSheet, backdrop = glass, style = m.style) { GlassLabel("Open sheet") }
            Spacer(Modifier.weight(1f))
            menuButton()
        }
        Spacer(Modifier.height(8.dp))
        CaptionText("Spacing ${m.spacing.roundToInt()} dp")
        GlassSlider(m.spacing / 24f, { m.spacing = it * 24f }, glass)
        GlassContainer(glass, Modifier.fillMaxWidth().weight(1f), m.style) {
            Box(Modifier.fillMaxSize()) {
                val start = with(density) { listOf(Offset(30.dp.toPx(), 40.dp.toPx()), Offset(150.dp.toPx(), 70.dp.toPx()), Offset(70.dp.toPx(), 200.dp.toPx())) }
                Blob(this@GlassContainer, start[0], 88.dp, 88.dp, GlassShape.Capsule, PhosphorIcons.Regular.Drop)
                Blob(this@GlassContainer, start[1], 150.dp, 64.dp, GlassShape.Capsule, PhosphorIcons.Regular.Sparkle)
                Blob(this@GlassContainer, start[2], 110.dp, 110.dp, GlassShape.rounded(32.dp), PhosphorIcons.Regular.Heart)
            }
        }
    }
}

@Composable
private fun BoxScope.Blob(
    scope: com.alline.liquidglass.GlassContainerScope,
    start: Offset,
    w: Dp,
    h: Dp,
    shape: GlassShape,
    icon: ImageVector,
) {
    var at by remember { mutableStateOf(start) }
    val state = remember { GlassState() }
    val press = rememberGlassPress(state).apply { follow = 0f }
    with(scope) {
        Box(
            Modifier
                .offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                .size(w, h)
                .glassMember(state, shape)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { press.down(it, size) },
                        onDragEnd = { press.up() },
                        onDragCancel = { press.up() },
                    ) { change, drag ->
                        change.consume()
                        at += drag
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            GlassIcon(icon, null, size = 28.dp)
        }
    }
}

/** Big shapes to watch the light slide round their edges as the phone tilts. */
@Composable
private fun Light(m: PreviewModel, glass: GlassBackdrop) {
    val light = LocalGlassLight.current.value
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 72.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Title("Light", "Tilt the phone: highlights slide round the edges, brightest facing the light.")
        GlassSurface(glass, Modifier.fillMaxWidth().height(96.dp), GlassShape.Capsule, m.style) {
            GlassLabel("x %.2f   y %.2f   z %.2f".format(light.x, light.y, light.z), size = 15.sp, weight = FontWeight.Normal)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlassSurface(glass, Modifier.size(150.dp), GlassShape.Capsule, m.style) {
                GlassIcon(PhosphorIcons.Regular.Drop, null, size = 40.dp)
            }
            GlassSurface(glass, Modifier.weight(1f).height(150.dp), GlassShape.rounded(36.dp), GlassStyles.Clear) {
                GlassLabel("Clear", size = 20.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CaptionText("Use the tilt sensor", Modifier.weight(1f))
            GlassToggle(m.tilt, { m.tilt = it }, glass)
        }
        if (!m.tilt) {
            CaptionText("Light angle ${m.lightAngle.roundToInt()}°")
            GlassSlider((m.lightAngle + 180f) / 360f, { m.lightAngle = it * 360f - 180f }, glass)
        }
    }
}

/**
 * Search, as iOS 27 has it: reached from the tab bar's last tab, its field at the top, and
 * results scrolling under a uniform frosted bar that comes up once they reach the top.
 */
@Composable
private fun Search(m: PreviewModel, glass: GlassBackdrop, top: GlassBackdrop) {
    var query by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val list = rememberScrollState()
    // what the bar sees: the wallpaper with the results over it; what the field and the
    // tab bar see ([top]): that with the bar over it
    val page = rememberGlassBackdrop()
    val rise = with(density) { 40.dp.toPx() }
    val dark = glassDark()
    val shown = SearchResults.filter { query.isBlank() || it.first.contains(query, true) || it.second.contains(query, true) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().glassSource(top, behind = glass)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .glassSource(page, behind = glass)
                    .verticalScroll(list)
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 132.dp, bottom = 140.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CaptionText(if (query.isBlank()) "Recently searched" else "${shown.size} results")
                shown.forEachIndexed { i, (title, sub) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val hue = (i * 47f) % 360f
                        Box(
                            Modifier
                                .size(56.dp)
                                .background(
                                    Brush.linearGradient(listOf(Color.hsv(hue, 0.7f, 0.95f), Color.hsv((hue + 60f) % 360f, 0.8f, 0.7f))),
                                    RoundedCornerShape(12.dp),
                                ),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            BasicText(title, style = Caption.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                            BasicText(sub, style = Caption.copy(color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp))
                        }
                    }
                }
            }
            GlassScrollEdge(page, { list.value / rise }, height = with(density) { WindowInsets.statusBars.getTop(this).toDp() } + 124.dp)
        }
        Column(
            Modifier
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                "Search",
                Modifier.height(48.dp).wrapContentHeight(Alignment.CenterVertically),
                // on the wallpaper white; on the bar, once it is up, the bar's ink
                style = Caption.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold),
                color = {
                    val p = (list.value / rise).coerceIn(0f, 1f)
                    androidx.compose.ui.graphics.lerp(Color.White, if (dark) Color.White else GlassInk.Dark, p)
                },
            )
            GlassSearchField(query, { query = it }, top, style = m.style, accent = Blue, placeholder = "Songs, artists, glass")
        }
    }
}

private val SearchResults = listOf(
    "Liquid Glass" to "Design · iOS 27", "More Clear" to "Setting", "Tab bar" to "Component",
    "Menus" to "Component", "Scroll edge" to "Behaviour", "Darker edges" to "Rendering",
    "Specular highlights" to "Rendering", "Switch" to "Control", "Slider" to "Control",
    "Sheets" to "Component", "Toolbars" to "Component", "Search field" to "Control",
    "Context menu" to "Component", "Layered tint" to "Rendering",
)

/** Alline's chat screen in our glass: header pill, call buttons, composer. */
@Composable
private fun Chat(m: PreviewModel, glass: GlassBackdrop) {
    var text by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassBackButton(onClick = { m.screen = Screen.Gallery }, backdrop = glass, style = m.style)
            // the header answers a finger as glass buttons do
            val header = rememberGlassState(glass, m.style)
            val headerPress = rememberGlassPress(header)
            GlassSurface(
                glass, Modifier.weight(1f).height(48.dp).glassTouchable(headerPress), GlassShape.Capsule, m.style, header,
            ) {
                Row(
                    Modifier
                        .graphicsLayer {
                            scaleX = header.contentScale
                            scaleY = header.contentScale
                            translationX = header.contentOffset.x
                            translationY = header.contentOffset.y
                        }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(Brush.linearGradient(listOf(Color(0xFFFF9F0A), Color(0xFFFF375F))), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText("M", style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        GlassLabel("Maya", size = 16.sp)
                        GlassLabel("online", size = 12.sp, weight = FontWeight.Normal, color = LocalGlassContentColor.current.copy(alpha = 0.6f))
                    }
                }
            }
            GlassToolbar(
                items = listOf(
                    GlassToolbarItem(PhosphorIcons.Regular.Phone, "Call") {},
                    GlassToolbarItem(PhosphorIcons.Regular.VideoCamera, "Video") {},
                ),
                backdrop = glass,
                style = m.style,
            )
            GlassIconButton(onClick = { m.settings = true }, backdrop = glass, icon = PhosphorIcons.Regular.Gear, contentDescription = "Settings", style = m.style)
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassIconButton(onClick = {}, backdrop = glass, icon = PhosphorIcons.Regular.Plus, contentDescription = "Attach", size = 44.dp, style = m.style)
            GlassComposer(text, { text = it }, { text = "" }, glass, Modifier.weight(1f), accent = Blue, style = m.style)
        }
    }
}

@Composable
private fun DemoSheet(open: Boolean, close: () -> Unit, glass: GlassBackdrop, m: PreviewModel) {
    var notify by remember { mutableStateOf(true) }
    var size by remember { mutableFloatStateOf(0.4f) }
    GlassSheet(open, close, glass) { sheet ->
        GlassLabel("Sheet", size = 22.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        GlassLabel("Drag down to dismiss, or fling it.", size = 15.sp, weight = FontWeight.Normal)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassLabel("Notifications", Modifier.weight(1f), weight = FontWeight.Normal)
            GlassToggle(notify, { notify = it }, sheet)
        }
        GlassLabel("Text size", weight = FontWeight.Normal)
        GlassSlider(size, { size = it }, sheet, steps = 6)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(onClick = close, backdrop = sheet, modifier = Modifier.weight(1f)) { GlassLabel("Cancel") }
            GlassButton(onClick = close, backdrop = sheet, modifier = Modifier.weight(1f), style = GlassStyles.tinted(Blue)) {
                GlassLabel("Save", color = Color.White)
            }
        }
    }
}
