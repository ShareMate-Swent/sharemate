// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.finance

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.android.sharemate.R
import com.android.sharemate.model.finance.Debt
import com.android.sharemate.ui.components.AppSecondaryButton
import java.util.Locale

@Composable
internal fun CopyRepaymentSummary(debts: List<Debt>, memberNames: Map<String, String>) {
  val context = LocalContext.current
  val locale = LocalConfiguration.current.locales[0]
  val unknownMember = stringResource(R.string.balances_unknown_member)
  val label = stringResource(R.string.balances_copy_repayments)
  val clipboard = context.getSystemService(ClipboardManager::class.java)
  AppSecondaryButton(
      text = label,
      onClick = {
        if (clipboard != null) {
          val summary =
              formatRepaymentSummary(debts, memberNames, unknownMember, locale) {
                  debtor,
                  amount,
                  creditor ->
                context.getString(R.string.balances_copy_repayment_line, debtor, amount, creditor)
              }
          val clip = ClipData.newPlainText(label, summary)
          clip.description.extras =
              PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
          clipboard.setPrimaryClip(clip)
          if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.balances_repayments_copied, Toast.LENGTH_SHORT).show()
          }
        }
      },
      modifier = Modifier.testTag(BalancesTestTags.COPY_REPAYMENTS),
      enabled = debts.isNotEmpty() && clipboard != null)
}

/** Builds one paste-ready line per displayed debt without exposing member IDs. */
internal fun formatRepaymentSummary(
    debts: List<Debt>,
    memberNames: Map<String, String>,
    unknownMember: String,
    locale: Locale,
    formatLine: (String, String, String) -> String,
): String =
    debts.joinToString("\n") { debt ->
      formatLine(
          memberNames[debt.debtorId]?.ifBlank { unknownMember } ?: unknownMember,
          formatUnsignedFinanceAmount(debt.amountCents, locale),
          memberNames[debt.creditorId]?.ifBlank { unknownMember } ?: unknownMember)
    }

// Literal key also works on Android versions predating ClipDescription.EXTRA_IS_SENSITIVE.
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
