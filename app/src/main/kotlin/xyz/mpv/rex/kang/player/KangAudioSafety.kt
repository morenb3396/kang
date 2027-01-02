package xyz.mpv.rex.kang.player

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Private-listening audio safety utilities:
 * 1. Provides a composable `ACTION_AUDIO_BECOMING_NOISY` monitor for Shorts & embedded playback
 *    so playback immediately pauses & mutes if headphones disconnect mid-playback.
 * 2. Provides [KangBossKeyDetector] for simultaneous Volume Up + Volume Down emergency stop
 *    (zero false triggers during normal repeated volume adjustments).
 */
internal object KangAudioSafety {

  /**
   * Executes the emergency Boss Key exit sequence:
   * 1. Synchronously pauses & mutes playback via [onImmediatePauseAndMute].
   * 2. Shows the pure-black native privacy curtain before moving to background.
   * 3. Sends the entire task cleanly back to the launcher home screen.
   */
  fun executeEmergencyBossKey(
    activity: Activity,
    onImmediatePauseAndMute: () -> Unit,
    onShowPrivacyCurtain: () -> Unit,
  ) {
    runCatching { onImmediatePauseAndMute() }
    runCatching { onShowPrivacyCurtain() }
    runCatching {
      activity.moveTaskToBack(true)
    }.onFailure {
      runCatching {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
          addCategory(Intent.CATEGORY_HOME)
          flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        activity.startActivity(homeIntent)
      }
    }
  }
}

/**
 * Simultaneous Volume Up + Volume Down chord detector for emergency Boss Key exit.
 *
 * Triggers ONLY when both Volume Up and Volume Down are pressed together (either simultaneously,
 * or holding one while pressing the other, with a narrow [overlapToleranceMs] grace window for
 * slight finger release jitter). Rapidly tapping Volume Down or Volume Up repeatedly NEVER triggers.
 */
internal class KangBossKeyDetector(
  private val holdExpireMs: Long = DEFAULT_HOLD_EXPIRE_MS,
  private val overlapToleranceMs: Long = DEFAULT_OVERLAP_TOLERANCE_MS,
) {
  private var volUpDownAtMs: Long = -1L
  private var volDownDownAtMs: Long = -1L
  private var volUpReleasedAtMs: Long = -1L
  private var volDownReleasedAtMs: Long = -1L

  fun onKeyDown(
    keyCode: Int,
    repeatCount: Int,
    nowMs: Long = SystemClock.elapsedRealtime(),
  ): Boolean {
    if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
      return false
    }
    if (repeatCount > 0) return false
    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
      volUpDownAtMs = nowMs
      val downHeld = volDownDownAtMs >= 0L && (nowMs - volDownDownAtMs) in 0L..holdExpireMs
      val downJustReleased = volDownReleasedAtMs >= 0L && (nowMs - volDownReleasedAtMs) in 0L..overlapToleranceMs
      if (downHeld || downJustReleased) {
        reset()
        return true
      }
    } else {
      volDownDownAtMs = nowMs
      val upHeld = volUpDownAtMs >= 0L && (nowMs - volUpDownAtMs) in 0L..holdExpireMs
      val upJustReleased = volUpReleasedAtMs >= 0L && (nowMs - volUpReleasedAtMs) in 0L..overlapToleranceMs
      if (upHeld || upJustReleased) {
        reset()
        return true
      }
    }
    return false
  }

  fun onKeyUp(
    keyCode: Int,
    nowMs: Long = SystemClock.elapsedRealtime(),
  ) {
    when (keyCode) {
      KeyEvent.KEYCODE_VOLUME_UP -> {
        if (volUpDownAtMs >= 0L) volUpReleasedAtMs = nowMs
        volUpDownAtMs = -1L
      }
      KeyEvent.KEYCODE_VOLUME_DOWN -> {
        if (volDownDownAtMs >= 0L) volDownReleasedAtMs = nowMs
        volDownDownAtMs = -1L
      }
    }
  }

  fun reset() {
    volUpDownAtMs = -1L
    volDownDownAtMs = -1L
    volUpReleasedAtMs = -1L
    volDownReleasedAtMs = -1L
  }

  companion object {
    const val DEFAULT_HOLD_EXPIRE_MS = 2_500L
    const val DEFAULT_OVERLAP_TOLERANCE_MS = 140L
  }
}

/**
 * Listens for [AudioManager.ACTION_AUDIO_BECOMING_NOISY] (Bluetooth or wired headphones
 * disconnected) inside Composables such as Shorts so audio never blasts through the speaker.
 */
@Composable
internal fun BecomingNoisyEffect(
  enabled: Boolean = true,
  onBecomingNoisy: () -> Unit,
) {
  val context = LocalContext.current
  DisposableEffect(context, enabled) {
    if (!enabled) return@DisposableEffect onDispose {}
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(ctx: Context?, intent: Intent?) {
        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
          onBecomingNoisy()
        }
      }
    }
    val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("UnspecifiedRegisterReceiverFlag")
        context.registerReceiver(receiver, filter)
      }
    }
    onDispose {
      runCatching { context.unregisterReceiver(receiver) }
    }
  }
}
