package xyz.mpv.rex.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.mpv.rex.ui.player.delegates.PlayerOrientationController

class PlayerVideoOptionsTest {
  @Test
  fun configuredDecoderIsDisplayedAsTheRequestedMode() {
    assertEquals(Decoder.Auto, Decoder.getDecoderFromValue("auto"))
    assertEquals(Decoder.Auto, Decoder.getDecoderFromValue("auto-copy"))
    assertEquals(Decoder.Auto, Decoder.getDecoderFromValue("mediacodec,no"))
    assertEquals(Decoder.HW, Decoder.getDecoderFromValue("mediacodec-copy"))
    assertEquals(Decoder.SW, Decoder.getDecoderFromValue("no"))
  }

  @Test
  fun portraitAppliesOnOpenAndManualRotationSurvivesOrientationRechecks() {
    val activity = mockk<Activity>(relaxed = true)
    val controller = PlayerOrientationController(activity, mockk<MPVView>())
    controller.beginFile()
    controller.isUserOverridden = true
    controller.setOrientation()
    verify(exactly = 1) { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }

    controller.select(PlayerOrientation.Landscape)
    verify(exactly = 1) { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    controller.beginFile()
    assertEquals(PlayerOrientation.Portrait, controller.mode.value)
    verify(exactly = 2) { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
  }
}
