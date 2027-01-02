package xyz.mpv.rex.kang.ui

import androidx.compose.runtime.Composable
import kotlinx.serialization.Serializable
import xyz.mpv.rex.R
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.preferences.AppearancePreferencesScreen
import xyz.mpv.rex.ui.preferences.AudioPreferencesScreen
import xyz.mpv.rex.ui.preferences.GesturePreferencesScreen
import xyz.mpv.rex.ui.preferences.PlayerControlsPreferencesScreen
import xyz.mpv.rex.ui.preferences.PlayerPreferencesScreen
import xyz.mpv.rex.ui.preferences.SearchablePreference
import xyz.mpv.rex.ui.preferences.SearchablePreferences
import xyz.mpv.rex.ui.preferences.SettingsSearchContent

internal data class KangSettingsSection(val title: String, val summary: String, val route: Screen)

internal val kangSettingsSections = listOf(
  KangSettingsSection("外观", "主题配色、浅色与深色模式、系统字体", AppearancePreferencesScreen),
  KangSettingsSection("播放器", "画面比例、亮度、自动播放与续播", PlayerPreferencesScreen),
  KangSettingsSection("控件布局", "按钮位置、进度条样式和三点菜单", PlayerControlsPreferencesScreen),
  KangSettingsSection("手势", "双击跳转、滑动调节和播放操作", GesturePreferencesScreen),
  KangSettingsSection("音频", "音频语言和音量行为", AudioPreferencesScreen),
  KangSettingsSection("媒体库", "网格或列表、网络缩略图、文件名、扩展名、文件大小、隐藏文件、观看进度", KangMediaSettingsRoute),
  KangSettingsSection("缓存与诊断", "清空缩略图或媒体信息缓存、详细播放日志、导出诊断日志", KangDiagnosticsSettingsRoute),
)

@Serializable
internal object KangSettingsSearchRoute : Screen {
  @Composable
  override fun Content() = SettingsSearchContent(kangOnly = true)
}

internal fun kangSettingsSearch(query: String, resolveString: (Int) -> String): List<SearchablePreference> {
  val term = query.trim()
  if (term.isEmpty()) return emptyList()
  val sections = kangSettingsSections.associateBy { it.route }
  val excluded = setOf(
    R.string.pref_appearance_language_title,
    R.string.pref_player_orientation,
    R.string.pref_player_auto_pip,
    R.string.pref_auto_pip_title,
    R.string.pref_player_pip_on_home,
    R.string.pref_player_gestures_swipe_to_subtitle_seek_title,
    R.string.pref_player_gestures_move_subtitle_by_dragging_title,
    R.string.pref_player_gestures_pinch_to_resize_subtitle_title,
    R.string.pref_gesture_double_tap_chapter_skip_title,
  )
  val sectionMatches = kangSettingsSections.filter {
    it.title.contains(term, ignoreCase = true) || it.summary.contains(term, ignoreCase = true)
  }.map { section ->
    SearchablePreference(title = section.title, summary = section.summary, category = section.title, screen = section.route)
  }
  val legacyMatches = SearchablePreferences.search(term, resolveString).mapNotNull { preference ->
    val section = sections[preference.screen] ?: return@mapNotNull null
    if (preference.titleRes in excluded || preference.keywords.any { it.contains("subtitle", ignoreCase = true) }) {
      return@mapNotNull null
    }
    preference.copy(category = section.title)
  }
  return (sectionMatches + legacyMatches).distinctBy { (it.titleRes?.let(resolveString) ?: it.title) to it.screen }
}
