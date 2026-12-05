package xyz.mpv.rex.kang.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KangVideoQuickMemoryTest {
  @Test
  fun encodesAndDecodesPerVideoTimestampsIndependently() {
    val map = linkedMapOf(
      "kang-smb://1/Movies/Alpha.mp4" to 84.5,
      "kang-smb://1/Movies/Beta.mkv" to 3725.0,
    )
    val encoded = KangVideoQuickMemoryStore.encode(map)
    val decoded = KangVideoQuickMemoryStore.decode(encoded)

    assertEquals(2, decoded.size)
    assertEquals(84.5, decoded["kang-smb://1/Movies/Alpha.mp4"]!!, 0.001)
    assertEquals(3725.0, decoded["kang-smb://1/Movies/Beta.mkv"]!!, 0.001)
  }

  @Test
  fun ignoresCorruptOrNegativeEntriesDuringDecode() {
    assertTrue(KangVideoQuickMemoryStore.decode("not json").isEmpty())
    assertTrue(KangVideoQuickMemoryStore.decode("{}").isEmpty())
    val decoded = KangVideoQuickMemoryStore.decode("""{"valid":42.0,"neg":-5.0,"":10.0}""")
    assertEquals(1, decoded.size)
    assertEquals(42.0, decoded["valid"]!!, 0.001)
    assertNull(decoded["neg"])
  }

  @Test
  fun formatsTimestampsCleanly() {
    assertEquals("00:00", formatQuickMemoryTime(0.0))
    assertEquals("01:25", formatQuickMemoryTime(84.6))
    assertEquals("1:02:05", formatQuickMemoryTime(3725.0))
  }
}
