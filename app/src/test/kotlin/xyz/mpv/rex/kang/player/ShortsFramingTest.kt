package xyz.mpv.rex.kang.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsFramingTest {
  private val viewport = IntSize(300, 600)
  private val center = Offset(150f, 300f)

  @Test
  fun panStopsAtTheEdgesOfTheScaledFrame() {
    val zoomed = ShortsFraming().transform(viewport, 0.5f, center, 2f, Offset(1000f, -1000f))

    assertEquals(2f, zoomed.scale, 0f)
    assertEquals(0.25f, zoomed.panX, 0f)
    assertEquals(-0.25f, zoomed.panY, 0f)
  }

  @Test
  fun landscapeVideoStaysCenteredOnLetterboxedAxis() {
    val zoomed = ShortsFraming().transform(viewport, 2f, center, 2f, Offset(20f, 200f))

    assertTrue(zoomed.panX > 0f)
    assertEquals(0f, zoomed.panY, 0f)
  }

  @Test
  fun capsZoomAndRecentersWhenPinchedBackToFit() {
    val zoomed = ShortsFraming().transform(viewport, 0.5f, center, 10f, Offset(30f, 50f))

    assertEquals(4f, zoomed.scale, 0f)
    assertEquals(ShortsFraming(), zoomed.transform(viewport, 0.5f, center, 0.24f, Offset.Zero))
  }
}
