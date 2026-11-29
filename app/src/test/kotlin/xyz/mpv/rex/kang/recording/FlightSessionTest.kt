package xyz.mpv.rex.kang.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightSessionTest {
  @Test
  fun firstTapAndExpiredConfirmationDoNotStopEitherClock() {
    val session = FlightSession("record", 100, 0)
    val first = WatchedVideo("first", "甲.mp4")
    session.updatePlayback(first, 500, 8_000)
    assertFalse(session.requestFinish(1_000))
    session.updatePlayback(first, 2_000, 9_500)
    assertEquals(2_000L, session.elapsed(2_000))
    assertFalse(session.requestFinish(4_000))
    session.updatePlayback(first, 4_250, 11_500)
    assertTrue(session.requestFinish(4_500))

    session.updatePlayback(first, 5_000, 12_500)
    assertEquals(4_500L, session.elapsed(8_000))
    assertEquals(4_000L, session.videoRows().single().watchedMs)
    assertEquals(11_500L, session.videoRows().single().lastPositionMs)
  }

  @Test
  fun eachVideoKeepsItsLatestSampleAcrossVisits() {
    val session = FlightSession("record", 100, 0)
    val first = WatchedVideo("first", "甲.mp4")
    val second = WatchedVideo("second", "乙.mp4")
    session.updatePlayback(first, 500, 4_000)
    session.updatePlayback(second, 1_500, 9_000)
    session.updatePlayback(first, 2_500, 1_000)
    session.updatePlayback(first, 3_000)
    session.pause(3_500)

    assertEquals(listOf(1_000L, 9_000L), session.videoRows().map { it.lastPositionMs })
  }

  @Test
  fun repeatVisitsAreMergedAndIdleTimeOnlyCountsTowardTheSession() {
    val session = FlightSession("record", 100, 0)
    val first = WatchedVideo("first", "甲.mp4")
    val second = WatchedVideo("second", "乙.mp4")
    session.updatePlayback(first, 1_000)
    session.updatePlayback(null, 5_000)
    session.updatePlayback(second, 8_000)
    session.updatePlayback(first, 10_000)
    session.pause(13_000)
    session.updatePlayback(second, 15_000)

    assertEquals(13_000L, session.elapsed(17_000))
    assertEquals(listOf("first", "second"), session.videoRows().map { it.mediaUri })
    assertEquals(listOf(7_000L, 2_000L), session.videoRows().map { it.watchedMs })
  }

  @Test
  fun repeatedReportsDoNotRestartAnInterval() {
    val session = FlightSession("record", 100, 0)
    val first = WatchedVideo("first", "甲.mp4")
    session.updatePlayback(first, 500)
    session.updatePlayback(first, 750)
    session.updatePlayback(first, 1_000)
    session.pause(1_500)

    assertEquals(1_000L, session.videoRows().single().watchedMs)
  }

  @Test
  fun aSessionWithoutPlaybackCanStillBeSaved() {
    val session = FlightSession("record", 100, 1_000)
    session.pause(4_000)

    assertEquals(3_000L, session.elapsed(5_000))
    assertTrue(session.videoRows().isEmpty())
  }
}
