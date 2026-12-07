// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.staging.Prices

/** Display-only controls; membership comes from the purchase coordinator, never Firebase here. */
@Composable
internal fun PurchaseReviewContent(
    preview: PurchasePreview?,
    review: PurchaseReview,
    onPayer: (String) -> Unit,
    onParticipant: (String) -> Unit,
    enabled: Boolean,
    showTotal: Boolean = true,
) {
  Column(Modifier.fillMaxWidth().testTag("staging_purchase_review")) {
    if (showTotal) {
      Text(
          stringResource(R.string.purchase_shared_subtotal, receiptCost(preview?.totalCents)),
          color = MaterialTheme.colorScheme.onSurface,
      )
    }
    Text(
        stringResource(R.string.purchase_paid_by),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
    review.members.toSortedMap().forEach { (uid, name) ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(
            selected = review.paidBy == uid,
            onClick = { onPayer(uid) },
            enabled = enabled && !review.fixedPayer,
            modifier = Modifier.testTag(StagingTestTags.payer(uid)),
        )
        Text(name.ifBlank { uid }, color = MaterialTheme.colorScheme.onSurface)
      }
    }
    Text(
        stringResource(R.string.purchase_participants),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
    review.members.toSortedMap().forEach { (uid, name) ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = uid in review.participants,
            onCheckedChange = { onParticipant(uid) },
            enabled = enabled,
            modifier = Modifier.testTag(StagingTestTags.participant(uid)),
        )
        Text(
            name.ifBlank { uid },
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface,
        )
        preview?.shares?.get(uid)?.let {
          Text(
              stringResource(R.string.staging_price, Prices.format(it)),
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.testTag(StagingTestTags.share(uid)),
          )
        }
      }
    }
    preview?.error?.let { error ->
      val message =
          when (error) {
            PurchaseReviewError.MEMBERS_UNAVAILABLE -> R.string.purchase_members_loading
            PurchaseReviewError.MISSING_PRICE -> R.string.purchase_missing_price
            PurchaseReviewError.TOTAL_TOO_LARGE -> R.string.purchase_overflow
            PurchaseReviewError.MEMBERSHIP_CHANGED -> R.string.purchase_membership_changed
            PurchaseReviewError.TOTAL_OVERFLOW -> R.string.purchase_overflow
            PurchaseReviewError.NONPOSITIVE_TOTAL -> R.string.purchase_positive_total
            PurchaseReviewError.INVALID_PAYER -> R.string.purchase_invalid_payer
            PurchaseReviewError.SUBMITTER_NOT_MEMBER -> R.string.purchase_submitter_not_member
            PurchaseReviewError.NO_PARTICIPANTS -> R.string.purchase_no_participants
            PurchaseReviewError.INVALID_PARTICIPANTS -> R.string.purchase_invalid_participants
          }
      Text(
          stringResource(message),
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.testTag(StagingTestTags.PURCHASE_ERROR),
      )
    }
  }
}

/** Formats the amount in CHF. A null [cents] value is shown as "Unavailable". */
@Composable
internal fun receiptCost(cents: Long?): String =
    if (cents == null) stringResource(R.string.purchase_total_unavailable)
    else stringResource(R.string.staging_price, Prices.format(cents))
