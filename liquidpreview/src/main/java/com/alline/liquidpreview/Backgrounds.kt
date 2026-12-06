package com.alline.liquidpreview

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

enum class Wall(val label: String) {
    Photo("Photo"), Gallery("Your photo"), Chat("Chat"), Pattern("Pattern"), Text("Text"), Motion("Motion"),
    White("White"), Black("Black")
}

/** What the glass sits on. Most scroll, so the glass can be watched over moving content. */
@Composable
fun BackgroundContent(kind: Wall, top: Int, bottom: Int, picked: ImageBitmap? = null) {
    val pad = PaddingValues(top = top.dp, bottom = bottom.dp)
    when (kind) {
        Wall.Photo -> PhotoWall(pad)
        Wall.Gallery -> GalleryWall(picked)
        Wall.Chat -> ChatWall(pad)
        Wall.Pattern -> PatternWall()
        Wall.Text -> TextWall(pad)
        Wall.Motion -> MotionWall()
        Wall.White -> SolidWall(Color.White, Color(0xFFE5E5EA))
        Wall.Black -> SolidWall(Color.Black, Color(0xFF2C2C2E))
    }
}

/** A photo picked from the phone's gallery, twice over, so it scrolls under the glass. */
@Composable
private fun GalleryWall(picked: ImageBitmap?) {
    if (picked == null) {
        Box(Modifier.fillMaxSize().background(Color(0xFF1C1C1E)), contentAlignment = Alignment.Center) {
            BasicText(
                "Settings → Background → Choose from gallery",
                style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp),
            )
        }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .verticalScroll(rememberScrollState())
    ) {
        val aspect = picked.width.toFloat() / picked.height.coerceAtLeast(1)
        repeat(3) {
            Image(
                picked,
                null,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect.coerceIn(0.4f, 2.5f)),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun PhotoWall(pad: PaddingValues) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .verticalScroll(rememberScrollState())
    ) {
        repeat(3) { i ->
            Image(
                painterResource(R.drawable.landscape),
                null,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .graphicsLayer { if (i == 1) scaleX = -1f },
                contentScale = ContentScale.Crop,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
            ) {
                listOf(0xFFFF9500, 0xFFFF2D55, 0xFF5856D6, 0xFF34C759, 0xFFFFCC00).forEach {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .background(Color(it))
                    )
                }
            }
        }
    }
}

private data class Message(val mine: Boolean, val text: String, val photo: Boolean = false)

private val Messages = listOf(
    Message(false, "Did you see the new glass?"),
    Message(true, "The tab bar? It bends the icons when you drag it"),
    Message(false, "Try pressing the send button"),
    Message(true, "It grows out of the field like a drop of water 💧"),
    Message(false, "", photo = true),
    Message(false, "Shot this at the lake on Sunday"),
    Message(true, "Unreal colours"),
    Message(true, "Scroll it under the header, you'll see the edge pull the picture in"),
    Message(false, "Tilt your phone too, the highlights follow the light"),
    Message(true, "Okay that's actually really nice"),
    Message(false, "Menus come out of the button now instead of popping up"),
    Message(true, "Let's ship it 🚀"),
    Message(false, "Checking it on the old phone first"),
    Message(true, "Android 12 gets blur only, older ones a frosted fill"),
    Message(false, "", photo = true),
    Message(false, "Here's the other one"),
    Message(true, "Love it"),
)

@Composable
private fun ChatWall(pad: PaddingValues) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFFEFF3FA), Color(0xFFE3E9F5)))),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(Messages + Messages) { m ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
                if (m.photo) {
                    Image(
                        painterResource(R.drawable.landscape), null,
                        Modifier
                            .size(240.dp, 180.dp)
                            .clip(RoundedCornerShape(18.dp)),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    BasicText(
                        m.text,
                        Modifier
                            .widthIn(max = 280.dp)
                            .background(if (m.mine) Color(0xFF0A84FF) else Color.White, RoundedCornerShape(20.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        style = TextStyle(color = if (m.mine) Color.White else Color(0xFF1D1D1F), fontSize = 16.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PatternWall() {
    Box(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(2400.dp)
        ) {
            drawRect(Color.White)
            val stripe = 18.dp.toPx()
            var x = -size.height
            var i = 0
            val colors = listOf(Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFFCC00), Color(0xFF34C759), Color(0xFF0A84FF), Color(0xFF5856D6))
            while (x < size.width) {
                drawLine(colors[i % colors.size], Offset(x, 0f), Offset(x + size.height, size.height), stripe * 0.5f)
                x += stripe * 2
                i++
            }
            for (k in 0 until 40) {
                val cx = (k * 137.5f % 1f + (k * 0.618f) % 1f) * size.width % size.width
                val cy = k * size.height / 40f
                drawCircle(Color(0xFF1D1D1F), 26.dp.toPx(), Offset(cx, cy))
                drawCircle(Color.White, 16.dp.toPx(), Offset(cx, cy))
            }
        }
    }
}

private val Article = """
Liquid Glass is a material that bends and shapes light. Where it meets an edge it concentrates what is behind it, so a control always shows a little of the content it floats over, pulled in around its rim.

It is not a blur with a border. The centre stays clear enough to read what is underneath; the edges do the work, curving the picture like the lip of a lens. Highlights catch the light as the phone moves, and they sit on the side facing the light, with a softer echo on the far side where the light leaves the glass.

Small pieces of glass that come close melt into one another. A button pressed in a toolbar swells out of the bar and the bar flows around it. A menu is not a new window: it is the button, stretched.

Glass adapts to what is behind it. Over a bright page it lightens and its symbols turn dark; over a dark photo it deepens and the symbols turn white, with a little hysteresis so it never flickers on a boundary.
""".trimIndent()

@Composable
private fun TextWall(pad: PaddingValues) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(pad)
            .padding(horizontal = 20.dp)
    ) {
        repeat(4) {
            BasicText("Liquid Glass", style = TextStyle(color = Color(0xFF1D1D1F), fontSize = 34.sp, fontWeight = FontWeight.Bold))
            Spacer(Modifier.height(10.dp))
            BasicText(Article, style = TextStyle(color = Color(0xFF1D1D1F), fontSize = 17.sp, lineHeight = 25.sp))
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun MotionWall() {
    val t = if (LocalInspectionMode.current) 1f else rememberInfiniteTransition(label = "motion").animateFloat(
        0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "t",
    ).value
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(0xFF0B0B1A))
        val blobs = listOf(Color(0xFFFF2D55), Color(0xFF0A84FF), Color(0xFFFFCC00), Color(0xFF30D158), Color(0xFFBF5AF2))
        blobs.forEachIndexed { i, c ->
            val a = t + i * 1.3f
            val center = Offset(
                size.width * (0.5f + 0.38f * cos(a * (1 + i * 0.2f))),
                size.height * (0.5f + 0.4f * sin(a * (0.8f + i * 0.15f))),
            )
            drawCircle(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), center, size.minDimension * 0.45f), size.minDimension * 0.45f, center)
        }
        val y = (t / (2 * Math.PI).toFloat()) * size.height
        for (k in -2..12) {
            val yy = (y + k * 90.dp.toPx()) % (size.height + 180.dp.toPx()) - 90.dp.toPx()
            drawRect(Color.White.copy(alpha = 0.85f), Offset(0f, yy), androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx()))
        }
    }
}

@Composable
private fun SolidWall(color: Color, line: Color) {
    Canvas(
        Modifier
            .fillMaxSize()
            .background(color)
    ) {
        val step = 64.dp.toPx()
        var y = step
        while (y < size.height) {
            drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            y += step
        }
    }
}
