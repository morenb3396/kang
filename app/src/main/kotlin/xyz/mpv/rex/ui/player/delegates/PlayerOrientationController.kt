package xyz.mpv.rex.ui.player.delegates

import android.app.Activity
import android.content.pm.ActivityInfo
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.player.PlayerOrientation

/**
 * Controller responsible for managing screen orientation and rotation states
 * based on user preferences and video aspect ratios.
 */
class PlayerOrientationController(
  private val activity: Activity,
  private val player: MPVView,
) : DefaultLifecycleObserver {

  /**
   * Tracks whether orientation was restored from DB or intent.
   */
  var isOrientationRestored: Boolean = false

  /**
   * Tracks whether user manually cycled/overrode orientation for the current video.
   */
  var isUserOverridden: Boolean = false

  private val currentMode = MutableStateFlow(PlayerOrientation.Portrait)
  val mode = currentMode.asStateFlow()

  fun beginFile() {
    isOrientationRestored = false
    select(PlayerOrientation.Portrait)
  }

  fun select(orientation: PlayerOrientation) {
    isUserOverridden = false
    currentMode.value = orientation
    setOrientation()
  }

  /**
   * Starts orientation tracking / lifecycle observation.
   */
  fun start() {
    // Hook for start lifecycle
  }

  /**
   * Stops orientation tracking / lifecycle observation.
   */
  fun stop() {
    // Hook for stop lifecycle
  }

  override fun onStart(owner: LifecycleOwner) {
    start()
  }

  override fun onStop(owner: LifecycleOwner) {
    stop()
  }

  fun setOrientation() {
    if (isUserOverridden) return
    val orientationPref = currentMode.value

    activity.requestedOrientation =
      when (orientationPref) {
        PlayerOrientation.Free -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        PlayerOrientation.Smart, PlayerOrientation.Video -> {
          // For Smart mode, check if orientation was already restored from database
          val isSmartMode = orientationPref == PlayerOrientation.Smart

          // If in Smart mode and we've already restored a choice from the database,
          // keep using it and don't re-calculate from aspect ratio.
          if (isSmartMode && isOrientationRestored) {
            Log.d(TAG, "setOrientation - Smart mode: using restored orientation ${activity.requestedOrientation}")
            return
          }

          val aspect = player.getVideoOutAspect()
          when {
            aspect == null || aspect <= 0.0 -> activity.requestedOrientation
            aspect > 1.0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
          }
        }
        PlayerOrientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        PlayerOrientation.ReversePortrait -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        PlayerOrientation.SensorPortrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        PlayerOrientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        PlayerOrientation.ReverseLandscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        PlayerOrientation.SensorLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      }
  }

  companion object {
    private const val TAG = "mpvex"
  }
}
