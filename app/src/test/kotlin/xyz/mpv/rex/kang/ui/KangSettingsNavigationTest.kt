package xyz.mpv.rex.kang.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.preferences.AppearancePreferencesScreen
import xyz.mpv.rex.ui.preferences.DecoderPreferencesScreen
import xyz.mpv.rex.ui.preferences.SubtitlesPreferencesScreen

class KangSettingsNavigationTest {
  @Test
  fun queryCanFindRestoredGroupsAndSpecificMediaAndDiagnosticOptions() {
    val resolve = { id: Int -> "resource-$id" }
    assertTrue(kangSettingsSearch("外观", resolve).any { it.screen == AppearancePreferencesScreen })
    assertTrue(kangSettingsSearch("隐藏文件", resolve).any { it.screen == KangMediaSettingsRoute })
    assertTrue(kangSettingsSearch("导出诊断", resolve).any { it.screen == KangDiagnosticsSettingsRoute })
  }

  @Test
  fun searchExcludesDecoderAndSubtitleSettings() {
    val resolve = { id: Int ->
      if (id == R.string.pref_subtitles) "字幕" else "解码"
    }
    val results = kangSettingsSearch("解码", resolve) + kangSettingsSearch("字幕", resolve)
    assertFalse(results.any { it.screen == DecoderPreferencesScreen || it.screen == SubtitlesPreferencesScreen })
  }
}
