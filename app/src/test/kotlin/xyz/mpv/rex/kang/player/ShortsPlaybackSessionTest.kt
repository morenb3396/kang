package xyz.mpv.rex.kang.player

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.mpv.rex.domain.network.SmbMediaReference

class ShortsPlaybackSessionTest {
  private val first = SmbMediaReference(1, "短视频/第一段.mp4")
  private val second = SmbMediaReference(1, "短视频/第二段.mp4")

  @Test
  fun reenteringTheSelectedVideoPreservesItsPosition() {
    val session = ShortsPlaybackSession()
    session.select(first)
    session.savePosition(first, 15.0)
    session.select(second)
    session.savePosition(second, 32.5)

    assertEquals(second, session.selected)
    session.select(SmbMediaReference(1, "短视频/第二段.mp4"))
    assertEquals(32.5, session.positionFor(second), 0.0)
  }

  @Test
  fun aLateUpdateFromThePreviousVideoCannotChangeTheCurrentPosition() {
    val session = ShortsPlaybackSession()
    session.select(first)
    session.select(second)
    session.savePosition(first, 30.0)

    assertEquals(second, session.selected)
    assertEquals(0.0, session.positionFor(second), 0.0)
  }

  @Test
  fun returningFromASingleTypeFilterPreservesTheMixedOccurrence() {
    val session = ShortsPlaybackSession()
    session.select(first, cycle = 3)
    session.savePosition(first, 10.0)

    session.select(first)
    assertEquals(3, session.mixedCycle)
    assertEquals(10.0, session.positionFor(first), 0.0)

    session.select(second)
    assertEquals(0, session.mixedCycle)
  }
}
