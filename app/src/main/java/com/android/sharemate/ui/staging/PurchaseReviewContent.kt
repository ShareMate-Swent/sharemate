// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.staging.Prices
import com.android.sharemate.ui.components.AppBanner
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.components.AppCard
import com.android.sharemate.ui.components.AppListRow
import com.android.sharemate.ui.profile.ProfileAvatar
import com.android.sharemate.ui.theme.Dimens

/**
 * The sharing step of a purchase: who paid, as a dropdown, and who shares the cost, each with their
 * share, next to their photo from [memberPhotos] or a placeholder. With [totals], the subtotals
 * card follows, ending with the current user's cost. The current user is called "You".
 * Display-only: membership comes from the purchase coordinator, never Firebase here.
 */
@Composable
internal fun PurchaseReviewContent(
    preview: PurchasePreview?,
    review: PurchaseReview,
    onPayer: (String) -> Unit,
    onParticipant: (String) -> Unit,
    enabled: Boolean,
    showTotal: Boolean = true,
    totals: ReceiptTotals? = null,
    memberPhotos: Map<String, String> = emptyMap(),
) {
  val you = stringResource(R.string.household_members_you)
  val members =
      review.members.toSortedMap().mapValues { (uid, name) ->
        if (uid == review.currentUserId) you else name.ifBlank { uid }
      }
  Column(
      Modifier.fillMaxWidth().testTag("staging_purchase_review"),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (showTotal && totals == null) {
          Text(
              stringResource(R.string.purchase_shared_subtotal, receiptCost(preview?.totalCents)),
              color = MaterialTheme.colorScheme.onSurface,
              style = MaterialTheme.typography.titleMedium,
          )
        }
        SectionTitle(R.string.purchase_paid_by)
        PayerDropdown(members, review.paidBy, onPayer, enabled && !review.fixedPayer)
        SectionTitle(R.string.purchase_participants)
        AppCard {
          members.entries.forEachIndexed { index, (uid, name) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AppListRow(
                title = name,
                leading = {
                  Row(
                      horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                      verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = uid in review.participants,
                            onCheckedChange = { onParticipant(uid) },
                            enabled = enabled,
                            modifier = Modifier.testTag(StagingTestTags.participant(uid)),
                        )
                        // Decorative: the name next to it already says who it is.
                        ProfileAvatar(
                            photoUrl = memberPhotos[uid],
                            size = PurchaseReviewLayout.avatarSize,
                            iconSize = PurchaseReviewLayout.avatarIconSize,
                            contentDescription = null,
                            photoTestTag = StagingTestTags.avatar(uid),
                            placeholderTestTag = StagingTestTags.avatarPlaceholder(uid),
                        )
                      }
                },
                trailing =
                    preview?.shares?.get(uid)?.let { cents ->
                      {
                        Text(
                            stringResource(R.string.staging_price, Prices.format(cents)),
                            Modifier.testTag(StagingTestTags.share(uid)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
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
        totals?.let {
          // The current user's share, or nothing to pay when they are not a participant.
          val yourCost =
              preview
                  ?.takeIf { it.error == null && it.totalCents != null }
                  ?.let { it.shares[review.currentUserId] ?: 0L }
          ReceiptCostSummary(it, Modifier.padding(top = Dimens.spacingS), yourCost = yourCost)
        }
      }
}

/**
 * "Paid by" as a read-only field that opens the list of [members]; each option is tagged
 * [StagingTestTags.payer] and reports whether it is the current payer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PayerDropdown(
    members: Map<String, String>,
    paidBy: String?,
    onPayer: (String) -> Unit,
    enabled: Boolean,
) {
  var expanded by remember { mutableStateOf(false) }
  ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it && enabled }) {
    OutlinedTextField(
        value = members[paidBy].orEmpty(),
        onValueChange = {},
        readOnly = true,
        enabled = enabled,
        singleLine = true,
        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        modifier = Modifier.fillMaxWidth().menuAnchor().testTag(StagingTestTags.PAYER))
    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      members.forEach { (uid, name) ->
        DropdownMenuItem(
            text = { Text(name) },
            onClick = {
              onPayer(uid)
              expanded = false
            },
            modifier =
                Modifier.testTag(StagingTestTags.payer(uid)).semantics { selected = uid == paidBy })
      }
    }
  }
}

@Composable
private fun SectionTitle(text: Int) {
  Text(
      stringResource(text),
      modifier = Modifier.padding(top = Dimens.spacingXs),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** Sizes of the sharing step that are specific to it. */
internal object PurchaseReviewLayout {
  /** Diameter of a member's photo, as in the mockup. */
  val avatarSize = 32.dp

  /** Size of the placeholder icon inside [avatarSize]. */
  val avatarIconSize = 18.dp
}
