package xyz.mpv.rex.kang.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbPlaybackBufferTest {
  @Test
  fun frequentUnderrunsRaiseRefillTargetToBoundedMaximum() {
    val buffer = SmbPlaybackBuffer()
    assertEquals(4, buffer.onUnderrun(1_000))
    assertEquals(6, buffer.onUnderrun(8_000))
    assertEquals(8, buffer.onUnderrun(20_000))
    assertEquals(8, buffer.onUnderrun(30_000))
    assertEquals(4, buffer.onUnderrun(80_000))
  }

  @Test
  fun newFileDoesNotInheritPreviousFilesUnderruns() {
    val buffer = SmbPlaybackBuffer()
    buffer.onUnderrun(1_000)
    buffer.onUnderrun(2_000)
    buffer.reset()
    assertEquals(4, buffer.onUnderrun(3_000))
  }

  @Test
  fun smbBufferOptionsKeepPureRamLargeBackBufferAndSeekableCache() {
    assertTrue("cache-on-disk=no" in smbBufferOptions)
    assertTrue("demuxer-max-bytes=$SMB_DEFAULT_MAX_BYTES" in smbBufferOptions)
    assertTrue("demuxer-max-back-bytes=$SMB_DEFAULT_BACK_BYTES" in smbBufferOptions)
    assertTrue("demuxer-seekable-cache=yes" in smbBufferOptions)
    assertTrue("demuxer-donate-buffer=yes" in smbBufferOptions)
    assertTrue("cache-pause-wait=2" in smbBufferOptions)
  }
}
