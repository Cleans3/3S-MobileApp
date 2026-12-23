package shelftap.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import shelftap.android.R
import shelftap.android.ui.theme.Radius

// The colours of the front of the chip CCCD: a pale blue-green-rose ground, the red emblem and title, a gold star.
private val GROUND = listOf(Color(0xFFCFE3EE), Color(0xFFE6F0DC), Color(0xFFF4E2E0))
private val GUILLOCHE = Color(0x335B8FA8)
private val RED = Color(0xFFB71C1C)
private val GOLD = Color(0xFFFFD54F)
private val INK = Color(0xFF2B2B33)
private val PHOTO = Color(0xFFAFC3D1)
private val SILHOUETTE = Color(0xFF6F879A)

private val WIDTH = 200.dp
private val HEIGHT = 126.dp // the ID-1 proportion, as a real card

/**
 * A drawing of the front of a chip CCCD: emblem and national heading, the red title, the photo bottom left, the lines of data beside it
 * and the QR code top right. No real data is on it. Its lettering is part of the picture, so it does not grow with the font size.
 */
@Composable
internal fun CccdFace() {
    Box(Modifier.size(WIDTH, HEIGHT).clip(RoundedCornerShape(Radius.tile))) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(GROUND, Offset.Zero, Offset(size.width, size.height)))
            val centre = Offset(size.width * 0.62f, size.height * 0.66f)
            for (i in 1..6) drawCircle(GUILLOCHE, radius = i * 9.dp.toPx(), center = centre, style = Stroke(0.6.dp.toPx()))
            emblem(Offset(17.dp.toPx(), 17.dp.toPx()), 10.dp.toPx())
            qr(Offset(size.width - 33.dp.toPx(), 30.dp.toPx()), 25.dp.toPx())
            photo(Offset(10.dp.toPx(), 58.dp.toPx()), Size(40.dp.toPx(), 56.dp.toPx()))
            // Number, name, date of birth, place of origin: bars in place of writing.
            listOf(74f to 86f, 86f to 70f, 97f to 52f, 108f to 96f).forEach { (top, width) ->
                drawRoundRect(INK.copy(alpha = 0.55f), Offset(58.dp.toPx(), top.dp.toPx()), Size(width.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
        }
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 28.dp, end = 6.dp, top = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ArtText(stringResource(R.string.cccd_art_country), 5.5.dp, INK, FontWeight.Bold)
            ArtText(stringResource(R.string.cccd_art_motto), 5.dp, INK, FontWeight.Medium)
        }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 36.dp)) { ArtText(stringResource(R.string.cccd_art_title), 10.dp, RED, FontWeight.Bold) }
    }
}

@Composable
private fun ArtText(text: String, height: Dp, color: Color, weight: FontWeight) {
    val size = with(LocalDensity.current) { height.toSp() }
    Text(text, color = color, fontSize = size, lineHeight = size * 1.3f, fontWeight = weight, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
}

private fun DrawScope.emblem(centre: Offset, radius: Float) {
    drawCircle(GOLD, radius, centre)
    drawCircle(RED, radius * 0.86f, centre)
    val star = Path()
    for (i in 0 until 10) {
        val r = radius * if (i % 2 == 0) 0.62f else 0.25f
        val angle = -PI / 2 + i * PI / 5
        val x = centre.x + r * cos(angle).toFloat()
        val y = centre.y + r * sin(angle).toFloat()
        if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
    }
    star.close()
    drawPath(star, GOLD)
}

private const val QR_CELLS = 9

private fun DrawScope.qr(at: Offset, side: Float) {
    drawRect(Color.White, at, Size(side, side))
    val cell = side / QR_CELLS
    for (y in 0 until QR_CELLS) for (x in 0 until QR_CELLS) {
        val finder = (x < 3 && y < 3) || (x > 5 && y < 3) || (x < 3 && y > 5)
        val dark = if (finder) x % 3 != 1 || y % 3 != 1 else (x * 7 + y * 5 + x * y) % 3 == 0
        if (dark) drawRect(INK, Offset(at.x + x * cell, at.y + y * cell), Size(cell, cell))
    }
}

private fun DrawScope.photo(at: Offset, size: Size) {
    drawRoundRect(PHOTO, at, size, CornerRadius(3.dp.toPx()))
    drawCircle(SILHOUETTE, size.width * 0.22f, Offset(at.x + size.width / 2, at.y + size.height * 0.36f))
    drawArc(SILHOUETTE, 180f, 180f, useCenter = true, topLeft = Offset(at.x + size.width * 0.12f, at.y + size.height * 0.64f), size = Size(size.width * 0.76f, size.height * 0.72f))
}
