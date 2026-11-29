package xyz.mpv.rex.kang.player

import xyz.mpv.rex.domain.network.SmbMediaReference

internal class ShortsPlaybackSession {
  var selected: SmbMediaReference? = null
    private set
  var mixedCycle: Int = 0
    private set
  private var positionSeconds = 0.0

  fun select(video: SmbMediaReference, cycle: Int? = null) {
    if (selected != video) {
      positionSeconds = 0.0
      mixedCycle = 0
    }
    selected = video
    if (cycle != null) mixedCycle = cycle
  }

  fun savePosition(video: SmbMediaReference, seconds: Double) {
    if (video == selected && seconds.isFinite()) positionSeconds = seconds.coerceAtLeast(0.0)
  }

  fun positionFor(video: SmbMediaReference): Double =
    if (video == selected) positionSeconds else 0.0
}
