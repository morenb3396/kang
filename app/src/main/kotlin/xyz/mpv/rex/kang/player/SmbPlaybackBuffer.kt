package xyz.mpv.rex.kang.player

internal const val SMB_DEFAULT_MAX_BYTES = 167_772_160L   // 160 MiB forward RAM cache
internal const val SMB_DEFAULT_BACK_BYTES = 100_663_296L  // 96 MiB backward RAM cache
internal const val SMB_AB_LOOP_MAX_BYTES = 201_326_592L   // 192 MiB forward when A-B loop active
internal const val SMB_AB_LOOP_BACK_BYTES = 201_326_592L  // 192 MiB backward when A-B loop active

/**
 * Pure-RAM (zero disk writes) extreme-smooth SMB playback options:
 * - 160 MiB forward + 96 MiB backward demuxer cache keeps jumps & short loops entirely in RAM.
 * - `demuxer-seekable-cache=yes` + `demuxer-donate-buffer=yes` serves backward/A-B seeks at 0ms
 *   without issuing new HTTP Range requests or re-buffering from SMB.
 * - `cache-pause-wait=2` with `cache-pause-initial=yes` pre-fills 2 seconds at start so weak
 *   links begin smoothly without stuttering on frame 1.
 */
internal val smbBufferOptions = listOf(
  "cache=yes",
  "cache-on-disk=no",
  "cache-secs=90",
  "demuxer-readahead-secs=90",
  "demuxer-max-bytes=$SMB_DEFAULT_MAX_BYTES",
  "demuxer-max-back-bytes=$SMB_DEFAULT_BACK_BYTES",
  "demuxer-donate-buffer=yes",
  "demuxer-seekable-cache=yes",
  "cache-pause=yes",
  "cache-pause-wait=2",
  "cache-pause-initial=yes",
  "stream-buffer-size=1048576",
  "network-timeout=30",
)

/** Gives repeated underruns slightly more time to refill without blocking for long stalls. */
internal class SmbPlaybackBuffer {
  private var lastUnderrunMs: Long? = null
  private var targetSeconds = 2

  fun reset() {
    lastUnderrunMs = null
    targetSeconds = 2
  }

  fun onUnderrun(nowMs: Long): Int {
    val last = lastUnderrunMs
    targetSeconds = if (last != null && nowMs - last <= 45_000) {
      (targetSeconds + 2).coerceAtMost(8)
    } else {
      4
    }
    lastUnderrunMs = nowMs
    return targetSeconds
  }
}
