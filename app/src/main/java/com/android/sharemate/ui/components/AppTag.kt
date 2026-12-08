// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.android.sharemate.ui.theme.StatusColor

/**
 * A small pastel label, such as an expiry date or an owner.
 *
 * @param text The label.
 * @param modifier Applied to the tag.
 * @param colors The pastel pair: the status colors for a meaning (`ShareMateTheme.statusColors`),
 *   or by default the neutral pair of the theme, [AppTagDefaults.colors].
 */
@Composable
fun AppTag(
    text: String,
    modifier: Modifier = Modifier,
    colors: StatusColor = AppTagDefaults.colors(),
) {
  SingleLineText(
      text = text,
      color = colors.content,
      style = MaterialTheme.typography.labelSmall,
      modifier =
          modifier
              .background(colors.container, CircleShape)
              .padding(
                  horizontal = ComponentLayout.tagHorizontalPadding,
                  vertical = ComponentLayout.tagVerticalPadding))
}

/** Default values of [AppTag]. */
object AppTagDefaults {
  /** The neutral pair of the theme, for a tag that carries no status: the primary container. */
  @Composable
  fun colors(): StatusColor =
      StatusColor(
          container = MaterialTheme.colorScheme.primaryContainer,
          content = MaterialTheme.colorScheme.onPrimaryContainer)
}
