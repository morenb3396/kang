package xyz.mpv.rex.ui.player.controls.components.panels

import android.annotation.SuppressLint
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.BorderStyle
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.SubtitleJustification
import xyz.mpv.rex.preferences.SubtitlesPreferences
import xyz.mpv.rex.preferences.preference.deleteAndGet
import xyz.mpv.rex.presentation.components.ExpandableCard
import xyz.mpv.rex.presentation.components.ExposedTextDropDownMenu
import xyz.mpv.rex.presentation.components.SliderItem
import xyz.mpv.rex.ui.theme.spacing
import xyz.mpv.rex.utils.media.equivalentFontsDir
import xyz.mpv.rex.utils.media.needsRendererRebuild
import com.github.k1rakishou.fsaf.FileManager
import com.yubyf.truetypeparser.TTFFile
import `is`.xyz.mpv.MPVLib
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.ListPreference
import me.zhanghai.compose.preference.ListPreferenceType
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import me.zhanghai.compose.preference.preferenceTheme
import org.koin.compose.koinInject

@SuppressLint("MutableCollectionMutableState")
fun setSubtitleFont(font: String) {
  val previousFont = MPVLib.getPropertyString("sub-font")
  val previousSecondaryFont = MPVLib.getPropertyString("secondary-sub-font")
  MPVLib.setPropertyString("sub-font", font)
  MPVLib.setPropertyString("secondary-sub-font", font)
  if (needsRendererRebuild(previousFont, previousSecondaryFont, font)) rebuildSubtitleRenderer()
}

/**
 * Makes a font that was just imported with "Add Font File" the active subtitle font, through the same path as a manual
 * pick in the list (preference + `sub-font` / `secondary-sub-font`), then rebuilds the renderer: libass scans the fonts
 * directory only when its renderer is created, so without the rebuild a font added during playback would be selected
 * but not yet found (this also covers embedded tracks, which `sub-reload` cannot refresh).
 */
fun applyImportedSubtitleFont(
  preferences: SubtitlesPreferences,
  family: String,
) {
  preferences.font.set(family)
  setSubtitleFont(family)
  rebuildSubtitleRenderer()
}

/**
 * Makes mpv rebuild its subtitle renderer without touching the track selection, subtitle visibility, override mode
 * or playback: re-writes `sub-fonts-dir` (an UPDATE_SUB_HARD option) with an equivalent spelling of the same
 * directory. The rebuilt renderer re-reads `sub-font` and re-scans the fonts directory. Works for external and
 * embedded tracks alike; the current track id is unchanged.
 */
internal fun rebuildSubtitleRenderer() {
  val alternative = equivalentFontsDir(MPVLib.getPropertyString("sub-fonts-dir"))
  if (alternative == null) {
    Log.w("SubtitleFont", "sub-fonts-dir unavailable; subtitle renderer not rebuilt")
    return
  }
  MPVLib.setPropertyString("sub-fonts-dir", alternative)
}

fun resetTypography(preferences: SubtitlesPreferences) {
  MPVLib.setPropertyBoolean("sub-bold", preferences.bold.deleteAndGet())
  MPVLib.setPropertyBoolean("sub-italic", preferences.italic.deleteAndGet())
  MPVLib.setPropertyBoolean("sub-ass-justify", false)
  MPVLib.setPropertyString("sub-justify", preferences.justification.deleteAndGet().value)
  setSubtitleFont(preferences.font.deleteAndGet())
  MPVLib.setPropertyInt("sub-font-size", preferences.fontSize.deleteAndGet())
  MPVLib.setPropertyInt("sub-border-size", preferences.borderSize.deleteAndGet())
  MPVLib.setPropertyInt("sub-shadow-offset", preferences.shadowOffset.deleteAndGet())
  MPVLib.setPropertyString("sub-border-style", preferences.borderStyle.deleteAndGet().value)
}

enum class SubtitlesBorderStyle(
  val value: String,
  @StringRes val titleRes: Int,
) {
  OutlineAndShadow("outline-and-shadow", R.string.player_sheets_subtitles_border_style_outline_and_shadow),
  OpaqueBox("opaque-box", R.string.player_sheets_subtitles_border_style_opaque_box),
}
