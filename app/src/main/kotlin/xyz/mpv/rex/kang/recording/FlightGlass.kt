package xyz.mpv.rex.kang.recording

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import xyz.mpv.rex.ui.theme.kangGlass

@Composable
internal fun FlightGlass(
  modifier: Modifier = Modifier,
  shape: Shape = MaterialTheme.shapes.extraLarge,
  emphasized: Boolean = false,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(
    modifier.kangGlass(shape, MaterialTheme.colorScheme.surfaceContainerHigh, emphasized),
    content = content,
  )
}
