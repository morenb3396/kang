package xyz.mpv.rex.kang.player

internal val smbBufferOptions = listOf(
  "cache=yes",
  "cache-on-disk=no",
  "cache-secs=45",
  "demuxer-max-bytes=100663296",
  "demuxer-max-back-bytes=8388608",
  "cache-pause=yes",
  "cache-pause-wait=4",
  "cache-pause-initial=yes",
)

/** Gives repeated underruns more time to refill without increasing the memory limit. */
internal class SmbPlaybackBuffer {
  private var lastUnderrunMs: Long? = null
  private var targetSeconds = 4

  fun reset() {
    lastUnderrunMs = null
    targetSeconds = 4
  }

  fun onUnderrun(nowMs: Long): Int {
    val last = lastUnderrunMs
    targetSeconds = if (last != null && nowMs - last <= 45_000) {
      (targetSeconds + 4).coerceAtMost(16)
    } else {
      8
    }
    lastUnderrunMs = nowMs
    return targetSeconds
  }
}
