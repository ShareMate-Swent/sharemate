// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.ui.theme.Dimens

/**
 * The frame of a sub-page of a tab, such as Settings: a light background, the screen padding, a
 * back header with the title, then [content] below it. The page scrolls when [content] is taller
 * than the screen, and the children are separated by a fixed gap.
 *
 * Like [ScrollingColumn], it must be placed in a parent with a bounded height.
 *
 * @param title The page title shown next to the back button.
 * @param onBack Called when the back button is tapped.
 * @param backTestTag Test tag of the back button.
 * @param modifier Applied to the page background.
 * @param backContentDescription Accessible label of the back button, naming where it leads.
 * @param titleModifier Applied to the title text, for example to tag it in tests.
 * @param titleMaxLines Lines the title may use before it is cut.
 * @param content The page content, placed under the header.
 */
@Composable
fun AppSubPage(
    title: String,
    onBack: () -> Unit,
    backTestTag: String,
    modifier: Modifier = Modifier,
    backContentDescription: String = stringResource(R.string.back),
    titleModifier: Modifier = Modifier,
    titleMaxLines: Int = ComponentLayout.SINGLE_LINE,
    content: @Composable ColumnScope.() -> Unit,
) {
  Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(
                    horizontal = Dimens.screenHorizontalPadding,
                    vertical = Dimens.screenVerticalPadding),
    ) {
      ScrollingColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        AppBackHeader(
            title = title,
            onBack = onBack,
            backTestTag = backTestTag,
            backContentDescription = backContentDescription,
            titleModifier = titleModifier,
            titleMaxLines = titleMaxLines,
        )
        content()
      }
    }
  }
}
