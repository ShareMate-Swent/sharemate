// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.components.AppTag
import com.android.sharemate.ui.theme.Dimens

/**
 * The sharing step of a purchase: the shared subtotal, who paid, and who shares the cost with their
 * share, each list in a card. Display-only: membership comes from the purchase coordinator, never
 * Firebase here.
 */
@Composable
internal fun PurchaseReviewContent(
    preview: PurchasePreview?,
    review: PurchaseReview,
    onPayer: (String) -> Unit,
    onParticipant: (String) -> Unit,
    enabled: Boolean,
    showTotal: Boolean = true,
) {
  val members = review.members.toSortedMap().entries.toList()
  Column(
      Modifier.fillMaxWidth().testTag("staging_purchase_review"),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (showTotal) {
          Text(
              stringResource(R.string.purchase_shared_subtotal, receiptCost(preview?.totalCents)),
              color = MaterialTheme.colorScheme.onSurface,
              style = MaterialTheme.typography.titleMedium,
          )
        }
        SectionTitle(R.string.purchase_paid_by)
        AppCard {
          members.forEachIndexed { index, (uid, name) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AppListRow(
                title = name.ifBlank { uid },
                trailing = {
                  RadioButton(
                      selected = review.paidBy == uid,
                      onClick = { onPayer(uid) },
                      enabled = enabled && !review.fixedPayer,
                      modifier = Modifier.testTag(StagingTestTags.payer(uid)),
                  )
                })
          }
        }
        SectionTitle(R.string.purchase_participants)
        AppCard {
          members.forEachIndexed { index, (uid, name) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AppListRow(
                title = name.ifBlank { uid },
                leading = {
                  Checkbox(
                      checked = uid in review.participants,
                      onCheckedChange = { onParticipant(uid) },
                      enabled = enabled,
                      modifier = Modifier.testTag(StagingTestTags.participant(uid)),
                  )
                },
                trailing =
                    preview?.shares?.get(uid)?.let { cents ->
                      {
                        AppTag(
                            stringResource(R.string.staging_price, Prices.format(cents)),
                            Modifier.testTag(StagingTestTags.share(uid)))
                      }
                    })
          }
        }
        preview?.error?.let { error ->
          AppBanner(
              stringResource(error.messageResource()),
              AppBannerTone.ERROR,
              StagingTestTags.PURCHASE_ERROR)
        }
      }
}

@Composable
private fun SectionTitle(text: Int) {
  Text(
      stringResource(text),
      modifier = Modifier.padding(top = Dimens.spacingXs),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
  )
}

/** The message that explains why a purchase cannot be shared. */
private fun PurchaseReviewError.messageResource(): Int =
    when (this) {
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

/** Formats the amount in CHF. A null [cents] value is shown as "Unavailable". */
@Composable
internal fun receiptCost(cents: Long?): String =
    if (cents == null) stringResource(R.string.purchase_total_unavailable)
    else stringResource(R.string.staging_price, Prices.format(cents))
