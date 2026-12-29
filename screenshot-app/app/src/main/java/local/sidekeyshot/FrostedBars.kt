package local.sidekeyshot

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class BarBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

@Composable
internal fun rememberBarBackdrop(): BarBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { BarBackdrop(layer) }
}

internal fun Modifier.captureBarBackdrop(backdrop: BarBackdrop): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                backdrop.layer.record { this@drawWithContent.drawContent() }
                drawLayer(backdrop.layer)
            } else {
                drawContent()
            }
        }
}

@Composable
internal fun Modifier.frostedBar(backdrop: BarBackdrop, paper: Color, top: Boolean): Modifier {
    val blurLayer = rememberGraphicsLayer()
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInRoot() }.drawWithCache {
        val radius = 14.dp.toPx()
        val padding = ceil(radius * 2f).toInt()
        val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        if (canBlur) blurLayer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        val cropSize = IntSize(size.width.roundToInt(), size.height.roundToInt() + padding * 2)
        val tint = if (top) {
            Brush.verticalGradient(
                0f to paper.copy(alpha = 0.84f),
                0.62f to Color(0xFFF3F8EF).copy(alpha = 0.66f),
                1f to paper.copy(alpha = 0.62f),
            )
        } else {
            Brush.verticalGradient(
                0f to Color(0xFFFCFCF7).copy(alpha = 0.64f),
                0.52f to Color.White.copy(alpha = 0.70f),
                1f to Color(0xFFF2F6EC).copy(alpha = 0.88f),
            )
        }
        val glow = Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.36f), Color.Transparent),
            center = Offset(size.width * (if (top) 0.72f else 0.24f), if (top) 0f else size.height),
            radius = (size.width * 0.74f).coerceAtLeast(1f),
        )
        val rim = Brush.horizontalGradient(
            0f to Color.White.copy(alpha = 0.22f),
            0.45f to Color.White.copy(alpha = 0.86f),
            1f to Color.White.copy(alpha = 0.18f),
        )
        val stroke = 1.dp.toPx()
        val edge = if (top) size.height - stroke / 2f else stroke / 2f

        onDrawBehind {
            if (canBlur && drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                backdrop.layer.size.width > 0 && cropSize.width > 0) {
                val offset = backdrop.origin - origin
                // 保留模糊采样所需的上下边距，仅将栏位范围合成到屏幕。
                blurLayer.record(size = cropSize) {
                    drawRect(paper)
                    translate(offset.x, offset.y + padding) { drawLayer(backdrop.layer) }
                }
                clipRect { translate(top = -padding.toFloat()) { drawLayer(blurLayer) } }
            } else {
                drawRect(paper.copy(alpha = 0.76f))
            }
            drawRect(tint)
            drawRect(glow)
            drawLine(rim, Offset(0f, edge), Offset(size.width, edge), stroke)
        }
    }
}
