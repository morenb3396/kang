package xyz.mpv.rex.kang.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FineScrubbingTest {
  @Test
  fun resolvesUpwardPrecisionTiersWithHysteresis() {
    assertEquals(FineScrubTier.Normal, FineScrubTier.resolve(0f))
    assertEquals(FineScrubTier.Normal, FineScrubTier.resolve(35f))
    assertEquals(FineScrubTier.Half, FineScrubTier.resolve(36f))
    assertEquals(FineScrubTier.Quarter, FineScrubTier.resolve(84f))
    assertEquals(FineScrubTier.Fine, FineScrubTier.resolve(140f))

    // Hysteresis prevents flicker when hovering just below threshold
    assertEquals(FineScrubTier.Fine, FineScrubTier.resolve(136f, previous = FineScrubTier.Fine))
    assertEquals(FineScrubTier.Quarter, FineScrubTier.resolve(130f, previous = FineScrubTier.Fine))
    assertEquals(FineScrubTier.Half, FineScrubTier.resolve(32f, previous = FineScrubTier.Half))
    assertEquals(FineScrubTier.Normal, FineScrubTier.resolve(28f, previous = FineScrubTier.Half))
  }

  @Test
  fun preservesPositionContinuityAcrossPrecisionTiers() {
    val session = FineScrubSession()
    val start = session.begin(
      currentPlaybackSeconds = 120f,
      durationSeconds = 600f,
      pointerX = 500f,
      pointerY = 1000f,
      trackWidthPx = 1000f,
      useRelativeSeeking = true,
    )
    assertEquals(120f, start.positionSeconds, 0.01f)
    assertEquals(FineScrubTier.Normal, start.tier)
    assertFalse(start.everEnteredFine)

    // Drag right 100px at Normal (1.0x) on 1000px track of 600s -> +60s = 180s
    val (afterNormal, changed1) = session.update(
      dragDeltaX = 100f,
      pointerY = 1000f,
      trackWidthPx = 1000f,
      density = 2f,
    )
    assertFalse(changed1)
    assertEquals(180f, afterNormal.positionSeconds, 0.01f)

    // Lift finger up 100dp (200px at density 2) -> Quarter tier (0.25x), drag right 100px -> +15s = 195s
    val (afterQuarter, changed2) = session.update(
      dragDeltaX = 100f,
      pointerY = 800f,
      trackWidthPx = 1000f,
      density = 2f,
    )
    assertTrue(changed2)
    assertEquals(FineScrubTier.Quarter, afterQuarter.tier)
    assertTrue(afterQuarter.everEnteredFine)
    assertEquals(195f, afterQuarter.positionSeconds, 0.01f)

    // Lift finger up 160dp (320px at density 2) -> Fine tier (0.10x), drag left 50px -> -3s = 192s
    val (afterFine, changed3) = session.update(
      dragDeltaX = -50f,
      pointerY = 680f,
      trackWidthPx = 1000f,
      density = 2f,
    )
    assertTrue(changed3)
    assertEquals(FineScrubTier.Fine, afterFine.tier)
    assertEquals(192f, afterFine.positionSeconds, 0.01f)

    // Lower finger back down to baseline (Normal 1.0x) with 0 horizontal delta -> ZERO jump!
    val (afterReturn, changed4) = session.update(
      dragDeltaX = 0f,
      pointerY = 1000f,
      trackWidthPx = 1000f,
      density = 2f,
    )
    assertTrue(changed4)
    assertEquals(FineScrubTier.Normal, afterReturn.tier)
    assertTrue(afterReturn.everEnteredFine)
    assertEquals(192f, afterReturn.positionSeconds, 0.01f)
  }

  @Test
  fun formatsTimestampsAndDeltasCleanly() {
    assertEquals("00:00", formatFineScrubTime(0f))
    assertEquals("02:05", formatFineScrubTime(125f))
    assertEquals("1:01:05", formatFineScrubTime(3665f))
    assertEquals("±0:00", formatFineScrubDelta(0.2f))
    assertEquals("+0:08", formatFineScrubDelta(8f))
    assertEquals("-1:05", formatFineScrubDelta(-65f))
  }
}
