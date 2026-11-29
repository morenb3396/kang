package xyz.mpv.rex.kang.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.min

internal data class ShortsFraming(
  val scale: Float = 1f,
  val panX: Float = 0f,
  val panY: Float = 0f,
) {
  val isZoomed: Boolean get() = scale > 1f

  fun transform(viewport: IntSize, aspect: Float, center: Offset, zoom: Float, pan: Offset): ShortsFraming {
    if (viewport.width <= 0 || viewport.height <= 0 || !aspect.isFinite() || aspect <= 0f) return this
    val target = (scale * zoom).coerceIn(1f, 4f)
    if (target < 1.01f) return ShortsFraming()

    val fitted = Offset(min(viewport.width.toFloat(), viewport.height * aspect), min(viewport.height.toFloat(), viewport.width / aspect))
    val scaled = fitted * target
    val previous = Offset(panX * fitted.x * scale, panY * fitted.y * scale)
    val anchor = center - Offset(viewport.width / 2f, viewport.height / 2f)
    val moved = (previous - anchor) * (target / scale) + anchor + pan
    val maxX = ((scaled.x - viewport.width) / 2f).coerceAtLeast(0f)
    val maxY = ((scaled.y - viewport.height) / 2f).coerceAtLeast(0f)
    return ShortsFraming(target, moved.x.coerceIn(-maxX, maxX) / scaled.x, moved.y.coerceIn(-maxY, maxY) / scaled.y)
  }
}
