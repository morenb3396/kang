package xyz.mpv.rex.kang.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SmbPlaybackBufferTest {
  @Test
  fun frequentUnderrunsRaiseRefillTargetToBoundedMaximum() {
    val buffer = SmbPlaybackBuffer()
    assertEquals(8, buffer.onUnderrun(1_000))
    assertEquals(12, buffer.onUnderrun(8_000))
    assertEquals(16, buffer.onUnderrun(20_000))
    assertEquals(16, buffer.onUnderrun(30_000))
    assertEquals(8, buffer.onUnderrun(80_000))
  }

  @Test
  fun newFileDoesNotInheritPreviousFilesUnderruns() {
    val buffer = SmbPlaybackBuffer()
    buffer.onUnderrun(1_000)
    buffer.onUnderrun(2_000)
    buffer.reset()
    assertEquals(8, buffer.onUnderrun(3_000))
  }
}
