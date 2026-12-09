// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import com.android.sharemate.R
import com.android.sharemate.model.recipes.*
import com.android.sharemate.ui.theme.Dimens
import java.text.DateFormat
import java.util.Date

internal fun recipeDisplayTime(value: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(value))

/** Safe resource-backed messages only, with an explicit action and no automatic requests. */
@Composable
internal fun RecipeFailureContent(
    error: RecipeFailure,
    remainingMillis: Long,
    onRetry: () -> Unit,
    onSignIn: () -> Unit,
    onAccess: () -> Unit,
    errorTag: String,
    retryTag: String,
    detail: Boolean = false,
    retryEnabled: Boolean = true,
) {
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
    Text(
        stringResource(
            if (detail && error.reason == RecipeFailureReason.OFFLINE)
                R.string.recipes_details_online_only
            else recipeFailureResource(error.reason)),
        Modifier.testTag(errorTag).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error)
    error.resetAtEpochMillis
        ?.takeIf {
          error.reason in setOf(RecipeFailureReason.DAILY_QUOTA, RecipeFailureReason.PROJECT_QUOTA)
        }
        ?.let { Text(stringResource(R.string.recipes_known_reset, recipeDisplayTime(it))) }
    if (remainingMillis > 0)
        Text(
            stringResource(R.string.recipes_wait, recipeRetrySeconds(remainingMillis)),
            Modifier.testTag(RecipeDetailTags.RETRY_WAIT))
    when (error.reason) {
      RecipeFailureReason.AUTHENTICATION ->
          TextButton(
              onClick = onSignIn, modifier = Modifier.testTag(RecipeDetailTags.RECOVER_AUTH)) {
                Text(stringResource(R.string.recipes_sign_in))
              }
      RecipeFailureReason.ACCESS ->
          TextButton(
              onClick = onAccess, modifier = Modifier.testTag(RecipeDetailTags.RECOVER_ACCESS)) {
                Text(stringResource(R.string.recipes_check_household))
              }
      else ->
          if (error.offersRetry)
              TextButton(
                  onClick = onRetry,
                  enabled = retryEnabled && remainingMillis == 0L,
                  modifier = Modifier.testTag(retryTag)) {
                    Text(
                        stringResource(
                            if (detail) R.string.recipe_detail_retry else R.string.recipes_retry))
                  }
    }
  }
}

internal fun recipeFailureResource(reason: RecipeFailureReason): Int =
    when (reason) {
      RecipeFailureReason.OFFLINE -> R.string.recipes_offline
      RecipeFailureReason.NETWORK -> R.string.recipes_network_failure
      RecipeFailureReason.TIMEOUT -> R.string.recipes_timeout
      RecipeFailureReason.AUTHENTICATION -> R.string.recipes_auth_failure
      RecipeFailureReason.ACCESS -> R.string.recipes_access_failure
      RecipeFailureReason.INVALID_ID,
      RecipeFailureReason.NOT_FOUND -> R.string.recipe_detail_unavailable
      RecipeFailureReason.INVALID_REQUEST -> R.string.recipes_invalid_request
      RecipeFailureReason.MALFORMED -> R.string.recipes_malformed_failure
      RecipeFailureReason.COOLDOWN -> R.string.recipes_cooldown
      RecipeFailureReason.DAILY_QUOTA -> R.string.recipes_daily_quota
      RecipeFailureReason.PROJECT_QUOTA -> R.string.recipes_project_quota
      RecipeFailureReason.PROVIDER_QUOTA -> R.string.recipes_provider_quota
      RecipeFailureReason.QUOTA -> R.string.recipes_unknown_quota
      RecipeFailureReason.CONFIGURATION -> R.string.recipes_not_configured
      RecipeFailureReason.SERVICE,
      RecipeFailureReason.UNKNOWN -> R.string.recipes_service_failure
    }
