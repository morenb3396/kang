package xyz.mpv.rex.kang.player

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy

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
  fun encodesAndDecodesEntriesWithByteOffsetMetadata() {
    val entries = linkedMapOf(
      "kang-smb://1/Movies/Alpha.mp4" to KangQuickMemoryEntry(
        s = 120.5,
        d = 600.0,
        b = 45_000_000L,
        f = 220_000_000L,
      ),
    )
    val encoded = KangVideoQuickMemoryStore.encodeEntries(entries)
    val decoded = KangVideoQuickMemoryStore.decodeEntries(encoded)
    val entry = decoded["kang-smb://1/Movies/Alpha.mp4"]!!
    assertEquals(120.5, entry.seconds, 0.001)
    assertEquals(600.0, entry.durationSeconds, 0.001)
    assertEquals(45_000_000L, entry.byteOffset)
    assertEquals(220_000_000L, entry.fileSize)
  }

  @Test
  fun estimatesTargetByteOffsetPreferringExactStreamPos() {
    val exact = KangQuickMemoryEntry(s = 60.0, d = 300.0, b = 25_000_000L, f = 100_000_000L)
    assertEquals(
      25_000_000L,
      KangVideoQuickMemoryStore.estimateTargetByteOffset(exact, actualFileSize = 100_000_000L),
    )

    // File size changed -> fall back to proportional duration ratio
    assertEquals(
      40_000_000L,
      KangVideoQuickMemoryStore.estimateTargetByteOffset(exact, actualFileSize = 200_000_000L),
    )

    // Legacy bookmark without byteOffset or stored duration -> use runtime duration
    val legacy = KangQuickMemoryEntry(s = 30.0)
    assertNull(KangVideoQuickMemoryStore.estimateTargetByteOffset(legacy, actualFileSize = 100_000_000L))
    assertEquals(
      25_000_000L,
      KangVideoQuickMemoryStore.estimateTargetByteOffset(
        legacy,
        actualFileSize = 100_000_000L,
        actualDurationSeconds = 120.0,
      ),
    )
  }

  @Test
  fun cachedPrefixInputStreamServesRamThenLazilyChainsTail() {
    val cachedBytes = byteArrayOf(10, 11, 12, 13, 14)
    val segment = NetworkStreamingProxy.PrefetchedSegment(startOffset = 100L, bytes = cachedBytes)
    var tailOpened = false
    var capturedTailOffset = -1L
    var capturedTailLength = -1L

    // Request fully inside RAM cache should NEVER open the live tail stream.
    val inside = NetworkStreamingProxy.CachedPrefixInputStream(
      segment = segment,
      requestOffset = 101L,
      requestLength = 3L,
      tailSupplier = { _, _ ->
        tailOpened = true
        null
      },
    )
    assertArrayEquals(byteArrayOf(11, 12, 13), inside.readBytes())
    assertFalse(tailOpened)

    // Request crossing cache boundary serves RAM first, then chains tail at exact boundary.
    val crossing = NetworkStreamingProxy.CachedPrefixInputStream(
      segment = segment,
      requestOffset = 102L,
      requestLength = 6L,
      tailSupplier = { off, len ->
        tailOpened = true
        capturedTailOffset = off
        capturedTailLength = len
        ByteArrayInputStream(byteArrayOf(15, 16, 17, 18))
      },
    )
    assertArrayEquals(byteArrayOf(12, 13, 14, 15, 16, 17), crossing.readBytes())
    assertTrue(tailOpened)
    assertEquals(105L, capturedTailOffset)
    assertEquals(3L, capturedTailLength)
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

  @Test
  fun multiHighlightsEncodeDecodeDeduplicateAndCycleInOrder() {
    val raw = linkedMapOf(
      "kang-smb://1/Movies/Clip.mp4" to listOf(
        KangQuickMemoryEntry(s = 120.0, d = 600.0),
        KangQuickMemoryEntry(s = 30.0, d = 600.0),
        KangQuickMemoryEntry(s = 31.2, d = 600.0), // within 2s dedup window -> merged
        KangQuickMemoryEntry(s = 240.0, d = 600.0),
      ),
    )
    val encoded = KangVideoQuickMemoryStore.encodeHighlights(raw)
    val decoded = KangVideoQuickMemoryStore.decodeHighlights(encoded)
    val list = decoded["kang-smb://1/Movies/Clip.mp4"]!!
    assertEquals(3, list.size)
    assertEquals(listOf(30.0, 120.0, 240.0), list.map { it.seconds })

    // pickNextHighlight cycles forward from current position and wraps to first
    assertEquals(0, KangVideoQuickMemoryStore.pickNextHighlight(list, 10.0)!!.first)
    assertEquals(1, KangVideoQuickMemoryStore.pickNextHighlight(list, 30.5)!!.first)
    assertEquals(2, KangVideoQuickMemoryStore.pickNextHighlight(list, 120.2)!!.first)
    assertEquals(0, KangVideoQuickMemoryStore.pickNextHighlight(list, 250.0)!!.first)
  }

  @Test
  fun abLoopNormalizesInvertedPointsAndClampsQuickWindow() {
    val (lo, hi) = KangAbLoopController.normalizeRange(95.0, 40.0)
    assertEquals(40.0, lo, 0.001)
    assertEquals(95.0, hi, 0.001)

    val (sameLo, sameHi) = KangAbLoopController.normalizeRange(50.0, 50.0)
    assertEquals(50.0, sameLo, 0.001)
    assertEquals(51.0, sameHi, 0.001)

    // Near start -> clamped to 0..20
    val (startLo, startHi) = KangAbLoopController.computeQuickWindow(5.0, 120.0, halfWindowSeconds = 15.0)
    assertEquals(0.0, startLo, 0.001)
    assertEquals(20.0, startHi, 0.001)

    // Near end -> clamped to 100..120
    val (endLo, endHi) = KangAbLoopController.computeQuickWindow(115.0, 120.0, halfWindowSeconds = 15.0)
    assertEquals(100.0, endLo, 0.001)
    assertEquals(120.0, endHi, 0.001)
  }
}
