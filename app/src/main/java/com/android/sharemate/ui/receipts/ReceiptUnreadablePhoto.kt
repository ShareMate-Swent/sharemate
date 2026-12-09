// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.android.sharemate.R
import com.android.sharemate.ui.components.AppPrimaryButton
import com.android.sharemate.ui.components.AppSecondaryButton
import com.android.sharemate.ui.photo.CameraPermissionDenied
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerState
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.photoFailureMessage
import com.android.sharemate.ui.photo.rememberCameraPermission
import com.android.sharemate.ui.photo.rememberPhotoGalleryLauncher
import com.android.sharemate.ui.theme.Dimens

/** Test tags of the "Unreadable photo" screen. */
object ReceiptUnreadableTestTags {
  /** The screen itself. */
  const val SCREEN = "receipt_unreadable"
  /** The photo the scan could not read. */
  const val PHOTO = "receipt_unreadable_photo"
  /** Opens the camera for a new photo. */
  const val RETAKE = "receipt_unreadable_retake"
  /** Opens the gallery for another photo. */
  const val GALLERY = "receipt_unreadable_gallery"
  /** Keeps the photo and opens the review with no items, to add them by hand. */
  const val MANUAL = "receipt_unreadable_manual"
  /** Why another photo or saving the draft failed, when one did. */
  const val ERROR = "receipt_unreadable_error"
}

/** Sizes of the "Unreadable photo" screen. */
private object ReceiptUnreadableLayout {
  /** Height of the unread photo. */
  val photoHeight = 200.dp
  /** The tinted circle behind the receipt icon. */
  val iconCircleSize = 56.dp
}

/**
 * Whether the receipt photo picker in [state] shows a photo the scan could not read: its
 * confirmation failed, but not because the photo could not be saved ([saveFailed]). It stays true
 * while the user acts on it (adding the items by hand makes the picker busy and clears its failure)
 * and across recreation, until another photo is chosen or the picker leaves the preview.
 */
@Composable
internal fun rememberUnreadablePhoto(state: PhotoPickerState, saveFailed: Boolean): Boolean {
  val uri = state.selection?.uri
  val readFailed = state.confirmationFailed && !saveFailed
  var unreadableUri by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(readFailed, uri) { if (readFailed) unreadableUri = uri }
  return state.visible &&
      state.page == PhotoPage.PREVIEW &&
      uri != null &&
      (readFailed || uri == unreadableUri)
}

/**
 * The "Unreadable photo" screen, shown when the scan of [photo]'s preview found no items: the user
 * can retake the photo, choose another one, or go on with [onAddByHand]. Back drops the photo and
 * closes the picker. A photo that could not be taken or imported shows why, and so does a draft
 * that could not be saved ([saveFailed]).
 */
@Composable
internal fun ReceiptUnreadablePhoto(
    photo: PhotoPickerViewModel,
    saveFailed: Boolean,
    onAddByHand: () -> Unit
) {
  val state by photo.state.collectAsStateWithLifecycle()
  val permission =
      rememberCameraPermission(onGranted = photo::showCamera, onFailure = photo::reportFailure)
  val openGallery =
      rememberPhotoGalleryLauncher(
          onResult = { photo.select(it.toString()) }, onFailure = photo::reportFailure)
  Dialog(
      onDismissRequest = { if (!state.busy) photo.reset() },
      properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ReceiptUnreadableContent(
            photoUri = state.selection?.uri,
            busy = state.busy,
            error =
                when {
                  state.busy -> null
                  state.confirmationFailed && saveFailed ->
                      stringResource(R.string.receipt_scan_save_failed)
                  // The scan's own failure is this screen; any other is a photo that failed.
                  state.failed && !state.confirmationFailed -> photoFailureMessage(state, null)
                  else -> null
                },
            onBack = photo::reset,
            onRetake = permission.request,
            onChooseAnother = openGallery,
            onAddByHand = onAddByHand,
            permissionNotice = { CameraPermissionDenied(permission) })
      }
}

/**
 * What the "Unreadable photo" screen shows: the receipt header and steps, the unread [photoUri],
 * why it failed and what to do, the [error] of the last action if any, then the three ways on.
 * While [busy], a progress bar shows and the actions are off.
 */
@Composable
internal fun ReceiptUnreadableContent(
    photoUri: String?,
    busy: Boolean,
    error: String? = null,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onChooseAnother: () -> Unit,
    onAddByHand: () -> Unit,
    permissionNotice: @Composable () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  Surface(
      Modifier.fillMaxSize().testTag(ReceiptUnreadableTestTags.SCREEN), color = colors.background) {
        Column(
            Modifier.fillMaxSize()
                .safeDrawingPadding()
                .padding(Dimens.spacingL)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
              ReceiptHeader(
                  stringResource(R.string.receipt_add_title), onBack = { if (!busy) onBack() })
              ReceiptProgress(0)
              AsyncImage(
                  model = photoUri,
                  contentDescription = stringResource(R.string.receipt_photo_preview),
                  contentScale = ContentScale.Crop,
                  modifier =
                      Modifier.fillMaxWidth()
                          .height(ReceiptUnreadableLayout.photoHeight)
                          .clip(RoundedCornerShape(Dimens.cornerRadiusL))
                          .testTag(ReceiptUnreadableTestTags.PHOTO))
              Column(
                  Modifier.fillMaxWidth(),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    Surface(
                        color = colors.errorContainer,
                        shape = CircleShape,
                        modifier = Modifier.size(ReceiptUnreadableLayout.iconCircleSize)) {
                          Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                tint = colors.onErrorContainer)
                          }
                        }
                    Text(
                        stringResource(R.string.receipt_unreadable_title),
                        color = colors.onSurface,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() })
                    Text(
                        stringResource(R.string.receipt_unreadable_hint),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center)
                  }
              if (busy) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.LOADING))
              }
              error?.let {
                Text(
                    it,
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(ReceiptUnreadableTestTags.ERROR))
              }
              permissionNotice()
              AppPrimaryButton(
                  text = stringResource(R.string.receipt_unreadable_retake),
                  onClick = onRetake,
                  enabled = !busy,
                  modifier = Modifier.fillMaxWidth().testTag(ReceiptUnreadableTestTags.RETAKE))
              AppSecondaryButton(
                  text = stringResource(R.string.receipt_unreadable_gallery),
                  onClick = onChooseAnother,
                  enabled = !busy,
                  modifier = Modifier.fillMaxWidth().testTag(ReceiptUnreadableTestTags.GALLERY))
              TextButton(
                  onClick = onAddByHand,
                  enabled = !busy,
                  modifier =
                      Modifier.align(Alignment.CenterHorizontally)
                          .testTag(ReceiptUnreadableTestTags.MANUAL)) {
                    Text(
                        stringResource(R.string.receipt_unreadable_manual),
                        fontWeight = FontWeight.SemiBold)
                  }
            }
      }
}
