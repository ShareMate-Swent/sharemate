// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import com.android.sharemate.ui.theme.Dimens

/**
 * The main action of a screen: a full-width button in the primary color.
 *
 * While [loading] the label is replaced by a progress indicator and the button cannot be tapped, so
 * a slow action is not started twice.
 *
 * @param text The button's label.
 * @param onClick Called when the button is tapped.
 * @param modifier Applied to the button.
 * @param enabled Whether the button can be tapped.
 * @param loading Whether the action is running.
 * @param loadingTestTag Test tag of the progress indicator shown while [loading].
 * @param leadingContent Shown before the label, for example a brand logo; nothing when null.
 * @param labelMaxLines The number of lines the label may use before it is cut. With one line the
 *   button is exactly [Dimens.buttonHeight] high; with more it is at least that high and grows when
 *   the label wraps.
 */
@Composable
fun AppPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingTestTag: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    labelMaxLines: Int = ComponentLayout.SINGLE_LINE,
) {
  val progressTag = if (loadingTestTag == null) Modifier else Modifier.testTag(loadingTestTag)
  Button(
      onClick = onClick,
      enabled = enabled && !loading,
      shape = MaterialTheme.shapes.medium,
      modifier = modifier.fillMaxWidth().buttonHeight(labelMaxLines),
  ) {
    if (loading) {
      CircularProgressIndicator(
          modifier = Modifier.size(Dimens.progressSize).then(progressTag),
          color = LocalContentColor.current,
          strokeWidth = Dimens.progressStrokeWidth,
      )
    } else {
      leadingContent?.let {
        it()
        Spacer(Modifier.width(Dimens.spacingS))
      }
      EllipsizedText(text, MaterialTheme.typography.labelLarge, labelMaxLines)
    }
  }
}

/**
 * A secondary action: a full-width button on the surface color with a light shadow.
 *
 * While [loading] the label is replaced by a progress indicator and the button cannot be tapped, so
 * a slow action is not started twice.
 *
 * @param text The button's label.
 * @param onClick Called when the button is tapped.
 * @param modifier Applied to the button.
 * @param enabled Whether the button can be tapped.
 * @param loading Whether the action is running.
 * @param loadingTestTag Test tag of the progress indicator shown while [loading].
 * @param labelMaxLines The number of lines the label may use before it is cut. With one line the
 *   button is exactly [Dimens.buttonHeight] high; with more it is at least that high and grows when
 *   the label wraps.
 */
@Composable
fun AppSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingTestTag: String? = null,
    labelMaxLines: Int = ComponentLayout.SINGLE_LINE,
) {
  val progressTag = if (loadingTestTag == null) Modifier else Modifier.testTag(loadingTestTag)
  Button(
      onClick = onClick,
      enabled = enabled && !loading,
      shape = MaterialTheme.shapes.medium,
      colors =
          ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.surface,
              contentColor = MaterialTheme.colorScheme.onSurface),
      // A Material elevation would tint the surface, so the shadow is drawn separately.
      elevation = null,
      modifier =
          modifier
              .fillMaxWidth()
              .buttonHeight(labelMaxLines)
              .shadow(ComponentLayout.secondaryButtonElevation, MaterialTheme.shapes.medium),
  ) {
    if (loading) {
      CircularProgressIndicator(
          modifier = Modifier.size(Dimens.progressSize).then(progressTag),
          color = LocalContentColor.current,
          strokeWidth = Dimens.progressStrokeWidth,
      )
    } else {
      EllipsizedText(text, MaterialTheme.typography.labelLarge, labelMaxLines)
    }
  }
}

/**
 * The height of an app button: fixed with a one-line label, and a minimum that grows with the label
 * when it may wrap onto more than one line.
 */
private fun Modifier.buttonHeight(labelMaxLines: Int): Modifier =
    if (labelMaxLines > ComponentLayout.SINGLE_LINE) heightIn(min = Dimens.buttonHeight)
    else height(Dimens.buttonHeight)
