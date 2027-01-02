package xyz.mpv.rex.kang.player

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KangBossKeyAndSafetyTest {
  @Test
  fun repeatedSingleVolumeKeyPressesNeverTriggerBossKey() {
    val detector = KangBossKeyDetector()
    val volDown = KeyEvent.KEYCODE_VOLUME_DOWN
    val volUp = KeyEvent.KEYCODE_VOLUME_UP

    // Rapidly pressing Volume Down 5 times must NEVER trigger
    var t = 1_000L
    repeat(5) {
      assertFalse(detector.onKeyDown(volDown, repeatCount = 0, nowMs = t))
      detector.onKeyUp(volDown, nowMs = t + 40L)
      t += 120L
    }

    // Rapidly pressing Volume Up 5 times must NEVER trigger
    t += 500L
    repeat(5) {
      assertFalse(detector.onKeyDown(volUp, repeatCount = 0, nowMs = t))
      detector.onKeyUp(volUp, nowMs = t + 40L)
      t += 120L
    }

    // Pressing VolDown then adjusting VolUp 300ms later (after releasing) must NOT trigger
    assertFalse(detector.onKeyDown(volDown, repeatCount = 0, nowMs = 5_000L))
    detector.onKeyUp(volDown, nowMs = 5_050L)
    assertFalse(detector.onKeyDown(volUp, repeatCount = 0, nowMs = 5_350L))
    detector.onKeyUp(volUp, nowMs = 5_400L)
  }

  @Test
  fun triggersBossKeyImmediatelyOnSimultaneousVolumeUpAndDownChord() {
    val detector = KangBossKeyDetector()
    val volDown = KeyEvent.KEYCODE_VOLUME_DOWN
    val volUp = KeyEvent.KEYCODE_VOLUME_UP

    // Hold Volume Down, then press Volume Up -> immediate trigger
    assertFalse(detector.onKeyDown(volDown, repeatCount = 0, nowMs = 1_000L))
    assertFalse(detector.onKeyDown(volDown, repeatCount = 1, nowMs = 1_200L))
    assertTrue(detector.onKeyDown(volUp, repeatCount = 0, nowMs = 1_250L))

    // Releases + next single press do NOT double-fire
    detector.onKeyUp(volDown, nowMs = 1_300L)
    detector.onKeyUp(volUp, nowMs = 1_310L)
    assertFalse(detector.onKeyDown(volDown, repeatCount = 0, nowMs = 1_600L))
    detector.onKeyUp(volDown, nowMs = 1_650L)

    // Simultaneous press with slight 60ms release jitter still triggers
    assertFalse(detector.onKeyDown(volUp, repeatCount = 0, nowMs = 3_000L))
    detector.onKeyUp(volUp, nowMs = 3_020L)
    assertTrue(detector.onKeyDown(volDown, repeatCount = 0, nowMs = 3_080L))
  }
}
