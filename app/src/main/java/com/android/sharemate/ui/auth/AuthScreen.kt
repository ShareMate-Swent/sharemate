// Co-authored-by: Codex
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.android.sharemate.R
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.user.MAX_PSEUDO_LENGTH
import com.android.sharemate.ui.components.AppBackButton
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.ComponentLayout
import com.android.sharemate.ui.theme.Dimens

/** Tags shared by the authentication screens and their tests. */
object AuthTestTags {
  const val BRAND_HEADER = "auth_brand_header"
  const val BACK = "auth_back"
  const val EMAIL = "auth_email"
  const val PASSWORD = "auth_password"
  const val CONFIRM_PASSWORD = "auth_confirm_password"
  const val ERROR = "auth_error"
  const val LOADING = "auth_loading"
  const val SUBMIT = "auth_submit"
  const val SWITCH_MODE = "auth_switch_mode"
  const val WELCOME = "auth_welcome"
  const val GOOGLE_LOADING = "auth_google_loading"
  const val GOOGLE_SIGN_IN = "auth_google_sign_in"
  const val WELCOME_LOGIN = "auth_welcome_login"
  const val WELCOME_SIGNUP = "auth_welcome_signup"
  const val RESTORING = "auth_restoring"
}

/** Test tag for the pseudo input shown during sign-up. */
internal const val AUTH_PSEUDO_TEST_TAG = "auth_pseudo"

/**
 * Presents the authentication form: email log in, email sign up, or only the pseudo when a
 * signed-in account still needs one.
 *
 * @param onPseudoChange Receives changes to the sign-up pseudo input.
 * @param onBack Returns to the welcome screen; no back button is shown when it is null.
 */
@Composable
fun AuthScreen(
    state: AuthUiState,
    onEmailChange: (String) -> Unit,
    onPseudoChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSwitchMode: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
  Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    BoxWithConstraints(Modifier.imePadding(), contentAlignment = Alignment.TopCenter) {
      Column(
          modifier =
              Modifier.widthIn(max = AuthLayout.maxContentWidth)
                  .fillMaxWidth()
                  .verticalScroll(rememberScrollState())
                  .heightIn(min = this@BoxWithConstraints.maxHeight)
                  .padding(Dimens.spacingL),
          verticalArrangement = Arrangement.SpaceBetween) {
            AuthForm(
                state,
                onEmailChange,
                onPseudoChange,
                onPasswordChange,
                onConfirmPasswordChange,
                onSubmit,
                onBack)
            AuthActions(state, onSubmit, onSwitchMode)
          }
    }
  }
}

/** Header and fields of the form, at the top of the screen. */
@Composable
private fun AuthForm(
    state: AuthUiState,
    onEmailChange: (String) -> Unit,
    onPseudoChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: (() -> Unit)?
) {
  val pseudoOnly = state.pendingProfileUpdate != null
  val signingUp = state.mode == AuthMode.SIGN_UP
  val credentialsEnabled = !state.isLoading && !pseudoOnly
  Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
    onBack?.let {
      AppBackButton(
          onBack = it,
          testTag = AuthTestTags.BACK,
          contentDescription = stringResource(R.string.auth_back),
          enabled = credentialsEnabled)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
      Text(
          stringResource(
              when {
                pseudoOnly -> R.string.auth_choose_pseudo
                signingUp -> R.string.auth_sign_up
                else -> R.string.auth_welcome_back
              }),
          style = MaterialTheme.typography.displaySmall)
      Text(
          stringResource(
              when {
                pseudoOnly -> R.string.auth_choose_pseudo_subtitle
                signingUp -> R.string.auth_sign_up_subtitle
                else -> R.string.auth_log_in_subtitle
              }),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!pseudoOnly)
        AuthTextField(
            value = state.email,
            onValueChange = onEmailChange,
            label = stringResource(R.string.auth_email),
            placeholder = stringResource(R.string.auth_email_placeholder),
            enabled = credentialsEnabled,
            keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            fieldModifier = Modifier.testTag(AuthTestTags.EMAIL))
    if (signingUp || pseudoOnly) {
      AuthTextField(
          value = state.pseudo,
          onValueChange = onPseudoChange,
          label = stringResource(R.string.auth_pseudo),
          enabled = !state.isLoading,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
          fieldModifier = Modifier.testTag(AUTH_PSEUDO_TEST_TAG))
    }
    if (!pseudoOnly)
        PasswordField(
            value = state.password,
            onValueChange = onPasswordChange,
            label = stringResource(R.string.auth_password),
            enabled = credentialsEnabled,
            tag = AuthTestTags.PASSWORD,
            mode = state.mode,
            imeAction = if (signingUp) ImeAction.Next else ImeAction.Done,
            onSubmit = onSubmit,
            supportingText =
                if (signingUp)
                    stringResource(
                        R.string.auth_password_hint, PasswordRules.MIN_LENGTH, TextLimits.PASSWORD)
                else null)
    if (signingUp && !pseudoOnly) {
      PasswordField(
          value = state.confirmPassword,
          onValueChange = onConfirmPasswordChange,
          label = stringResource(R.string.auth_confirm_password),
          placeholder = stringResource(R.string.auth_confirm_password_placeholder),
          enabled = credentialsEnabled,
          tag = AuthTestTags.CONFIRM_PASSWORD,
          mode = state.mode,
          imeAction = ImeAction.Done,
          onSubmit = onSubmit)
    }
    state.error?.let {
      Text(
          text = it.messageText(),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
          modifier =
              Modifier.testTag(AuthTestTags.ERROR).semantics { liveRegion = LiveRegionMode.Polite })
    }
  }
}

/**
 * Whether the submit button can be tapped: not while loading, nor before a pending profile has a
 * session.
 */
private fun canSubmit(state: AuthUiState): Boolean =
    !state.isLoading &&
        !state.isRestoringSession &&
        (state.pendingProfileUpdate == null || state.session != null)

/** The label of the submit button: saving a pseudo, signing up or logging in. */
private fun submitLabel(pseudoOnly: Boolean, signingUp: Boolean): Int =
    when {
      pseudoOnly -> R.string.auth_save_pseudo
      signingUp -> R.string.auth_sign_up
      else -> R.string.auth_log_in
    }

/** Submit button and mode switch link, at the bottom of the screen. */
@Composable
private fun AuthActions(state: AuthUiState, onSubmit: () -> Unit, onSwitchMode: () -> Unit) {
  val pseudoOnly = state.pendingProfileUpdate != null
  val signingUp = state.mode == AuthMode.SIGN_UP
  Column(
      modifier = Modifier.fillMaxWidth().padding(top = Dimens.spacingL),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (state.isLoading || state.isRestoringSession)
            CircularProgressIndicator(Modifier.testTag(AuthTestTags.LOADING))
        AppPrimaryButton(
            text = stringResource(submitLabel(pseudoOnly, signingUp)),
            onClick = onSubmit,
            enabled = canSubmit(state),
            labelMaxLines = ComponentLayout.WRAPPED_LINES,
            modifier = Modifier.testTag(AuthTestTags.SUBMIT))
        if (!pseudoOnly) {
          AuthLink(
              prompt =
                  stringResource(
                      if (signingUp) R.string.auth_have_account else R.string.auth_new_here),
              action =
                  stringResource(
                      if (signingUp) R.string.auth_log_in else R.string.auth_create_account),
              onClick = onSwitchMode,
              enabled = !state.isLoading,
              modifier = Modifier.testTag(AuthTestTags.SWITCH_MODE))
        }
      }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    tag: String,
    mode: AuthMode,
    imeAction: ImeAction,
    onSubmit: () -> Unit,
    placeholder: String? = null,
    supportingText: String? = null,
) {
  var visible by remember(mode) { mutableStateOf(false) }
  AuthTextField(
      value = value,
      onValueChange = onValueChange,
      label = label,
      placeholder = placeholder,
      supportingText = supportingText,
      enabled = enabled,
      visualTransformation =
          if (visible) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        TextButton(onClick = { visible = !visible }, enabled = enabled) {
          Text(
              stringResource(
                  if (visible) R.string.auth_hide_password else R.string.auth_show_password),
              style = MaterialTheme.typography.labelMedium)
        }
      },
      keyboardOptions =
          KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
      keyboardActions = KeyboardActions(onDone = { onSubmit() }),
      fieldModifier = Modifier.testTag(tag))
}

/** The message of this error, including the limit for the errors that name one. */
@Composable
internal fun AuthUiError.messageText(): String =
    when (this) {
      AuthUiError.PSEUDO_TOO_LONG -> stringResource(messageResource(), MAX_PSEUDO_LENGTH)
      AuthUiError.PASSWORD_TOO_LONG -> stringResource(messageResource(), TextLimits.PASSWORD)
      else -> stringResource(messageResource())
    }

internal fun AuthUiError.messageResource(): Int =
    when (this) {
      AuthUiError.INVALID_EMAIL -> R.string.auth_error_email
      AuthUiError.PSEUDO_REQUIRED -> R.string.auth_error_pseudo_required
      AuthUiError.PSEUDO_TAKEN -> R.string.auth_error_pseudo_taken
      AuthUiError.PSEUDO_TOO_LONG -> R.string.auth_error_pseudo_too_long
      AuthUiError.PASSWORD_REQUIRED -> R.string.auth_error_password_required
      AuthUiError.WEAK_PASSWORD -> R.string.auth_error_weak_password
      AuthUiError.PASSWORD_TOO_LONG -> R.string.auth_error_password_too_long
      AuthUiError.PASSWORD_MISMATCH -> R.string.auth_error_password_mismatch
      AuthUiError.INVALID_CREDENTIALS -> R.string.auth_error_credentials
      AuthUiError.EMAIL_IN_USE -> R.string.auth_error_email_in_use
      AuthUiError.NETWORK -> R.string.auth_error_network
      AuthUiError.TOO_MANY_REQUESTS -> R.string.auth_error_rate_limit
      AuthUiError.PROVIDER_DISABLED -> R.string.auth_error_provider_disabled
      AuthUiError.GOOGLE_UNAVAILABLE -> R.string.auth_error_google_unavailable
      AuthUiError.ACCOUNT_CONFLICT -> R.string.auth_error_account_conflict
      AuthUiError.UNKNOWN -> R.string.auth_error_unknown
    }
