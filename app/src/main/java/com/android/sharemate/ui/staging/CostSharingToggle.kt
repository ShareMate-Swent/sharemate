// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.android.sharemate.R
import com.android.sharemate.ui.theme.Dimens

/**
 * A switch that shares a row's cost with the household, labelled "Shared" or "Personal". [itemName]
 * is used only to identify the row in its accessibility label.
 */
@Composable
internal fun CostSharingToggle(
    included: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    itemName: String? = null,
) {
  val description =
      itemName?.let { stringResource(R.string.purchase_share_named_row_cost, it) }
          ?: stringResource(R.string.purchase_share_row_cost)
  Row(
      modifier
          .toggleable(included, enabled, Role.Switch, onChange)
          .minimumInteractiveComponentSize()
          .semantics { contentDescription = description },
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
        stringResource(
            if (included) R.string.receipt_cost_shared else R.string.receipt_cost_personal),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium)
    Spacer(Modifier.width(Dimens.spacingXs))
    Switch(checked = included, onCheckedChange = null, enabled = enabled)
  }
}
