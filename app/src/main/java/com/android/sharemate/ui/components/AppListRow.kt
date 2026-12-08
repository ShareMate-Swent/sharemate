// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.android.sharemate.ui.theme.Dimens

/**
 * A white rounded card that groups content, such as list rows.
 *
 * @param modifier Applied to the card.
 * @param content The card's content.
 */
@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Surface(
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surface,
      modifier = modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(horizontal = Dimens.spacingM), content = content)
  }
}

/**
 * A list row: optional leading content, a title with an optional subtitle, and optional trailing
 * content. Long text is cut with an ellipsis after one line by default, so the trailing content
 * always stays visible; a row whose text must stay readable can allow more lines.
 *
 * @param title The main text.
 * @param modifier Applied to the row.
 * @param subtitle The secondary text, if any.
 * @param onClick Called when the row is tapped; without it the row is not clickable. A clickable
 *   row is announced as a button.
 * @param leading Shown before the text, such as a `ProfileAvatar`.
 * @param trailing Shown after the text, usually an [AppTag] or a date.
 * @param titleModifier Applied to the title text, for example to tag it in tests.
 * @param subtitleModifier Applied to the subtitle text, for example to tag it in tests.
 * @param onClickLabel What a tap does, read by screen readers instead of a generic "activate".
 * @param titleColor The color of the title, for example the error color of a destructive row; by
 *   default the title keeps its style color.
 * @param titleMaxLines Lines the title may use before it is cut. A label that must stay readable
 *   with a large font can wrap, for example to two lines.
 * @param subtitleMaxLines Lines the subtitle may use before it is cut.
 */
@Composable
fun AppListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    titleModifier: Modifier = Modifier,
    subtitleModifier: Modifier = Modifier,
    onClickLabel: String? = null,
    titleColor: Color = Color.Unspecified,
    titleMaxLines: Int = ComponentLayout.SINGLE_LINE,
    subtitleMaxLines: Int = ComponentLayout.SINGLE_LINE,
) {
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              .then(
                  if (onClick != null) {
                    Modifier.clickable(
                        onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                  } else {
                    Modifier
                  })
              .padding(vertical = ComponentLayout.listRowVerticalPadding),
      horizontalArrangement = Arrangement.spacedBy(ComponentLayout.listRowSpacing),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    leading?.invoke()
    Column(
        Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(ComponentLayout.listRowTextSpacing)) {
          EllipsizedText(
              text = title,
              color = titleColor,
              maxLines = titleMaxLines,
              modifier = titleModifier,
              style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
          subtitle?.let {
            EllipsizedText(
                text = it,
                maxLines = subtitleMaxLines,
                modifier = subtitleModifier,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
    trailing?.invoke()
  }
}
