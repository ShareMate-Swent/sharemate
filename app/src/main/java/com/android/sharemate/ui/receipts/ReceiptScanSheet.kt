// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.R
import com.android.sharemate.ui.photo.CameraPermissionDenied
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.photoFailureMessage
import com.android.sharemate.ui.photo.rememberCameraPermission
import com.android.sharemate.ui.photo.rememberPhotoGalleryLauncher
import com.android.sharemate.ui.theme.Dimens
import kotlinx.coroutines.launch

/** Test tags of the "Scan purchase receipt" sheet. */
object ReceiptScanSheetTestTags {
  /** The sheet itself. */
  const val SHEET = "receipt_scan_sheet"
  /** Why the last photo could not be used. */
  const val ERROR = "receipt_scan_sheet_error"
  /** Closes the sheet and starts a barcode purchase. */
  const val BARCODE = "receipt_scan_sheet_barcode"
}

/** Sizes of the "Scan purchase receipt" sheet, from the mockup. */
private object ReceiptScanSheetLayout {
  /** The tinted square behind each option's icon. */
  val iconTileSize = 48.dp
}

/**
 * The "Scan purchase receipt" bottom sheet: take a photo of the receipt or pick one from the
 * gallery, with [photo] handling the camera permission, the import and the next pages. A swipe,
 * Back or a tap outside slides it down and closes the picker. When [onPurchase] is set, "Start
 * barcode purchase" closes it and starts one. Specific to receipts: the other photo pickers keep
 * their dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptScanSheet(photo: PhotoPickerViewModel, onPurchase: (() -> Unit)?) {
  val state by photo.state.collectAsStateWithLifecycle()
  val permission =
      rememberCameraPermission(onGranted = photo::showCamera, onFailure = photo::reportFailure)
  val openGallery =
      rememberPhotoGalleryLauncher(
          onResult = { photo.select(it.toString()) }, onFailure = photo::reportFailure)
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scope = rememberCoroutineScope()
  val purchase by rememberUpdatedState(onPurchase)
  ModalBottomSheet(
      onDismissRequest = photo::closePreview,
      sheetState = sheetState,
      containerColor = MaterialTheme.colorScheme.surface,
      modifier = Modifier.testTag(ReceiptScanSheetTestTags.SHEET)) {
        ReceiptScanSheetContent(
            busy = state.busy,
            error = if (state.failed) photoFailureMessage(state, null) else null,
            onTakePhoto = permission.request,
            onChooseGallery = openGallery,
            onPurchase =
                onPurchase?.let {
                  {
                    scope
                        .launch { sheetState.hide() }
                        .invokeOnCompletion {
                          photo.closePreview()
                          purchase?.invoke()
                        }
                  }
                },
            permissionNotice = { CameraPermissionDenied(permission) })
      }
}

/**
 * What the "Scan purchase receipt" sheet shows: its title and hint, an [error] if the last photo
 * could not be used, the camera [permissionNotice], the two photo options, and "Start barcode
 * purchase" when [onPurchase] is set. While [busy], a progress bar shows and the options are off.
 */
@Composable
internal fun ReceiptScanSheetContent(
    busy: Boolean,
    error: String?,
    onTakePhoto: () -> Unit,
    onChooseGallery: () -> Unit,
    onPurchase: (() -> Unit)?,
    permissionNotice: @Composable () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  Column(
      Modifier.fillMaxWidth()
          .padding(horizontal = Dimens.screenHorizontalPadding)
          .padding(bottom = Dimens.spacingL),
      verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Text(
            stringResource(R.string.receipt_scan_purchase),
            color = colors.onSurface,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.receipt_photo_choose),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        if (busy) {
          LinearProgressIndicator(Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.LOADING))
        }
        error?.let {
          Text(
              it, color = colors.error, modifier = Modifier.testTag(ReceiptScanSheetTestTags.ERROR))
        }
        permissionNotice()
        ScanOption(
            Icons.Filled.CameraAlt,
            R.string.receipt_take_photo,
            R.string.receipt_camera_hint,
            enabled = !busy,
            onClick = onTakePhoto,
            tag = PhotoPickerTestTags.CAMERA)
        ScanOption(
            Icons.Filled.Image,
            R.string.receipt_choose_gallery,
            R.string.receipt_gallery_hint,
            enabled = !busy,
            onClick = onChooseGallery,
            tag = PhotoPickerTestTags.GALLERY)
        if (onPurchase != null) {
          TextButton(
              onClick = onPurchase,
              enabled = !busy,
              modifier =
                  Modifier.align(Alignment.CenterHorizontally)
                      .testTag(ReceiptScanSheetTestTags.BARCODE)) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                Text(
                    stringResource(R.string.purchase_barcode_start),
                    modifier = Modifier.padding(start = Dimens.spacingXs),
                    fontWeight = FontWeight.SemiBold)
              }
        }
      }
}

/** One way to get the receipt photo: an icon tile, a [title] with its [hint], and a chevron. */
@Composable
private fun ScanOption(
    icon: ImageVector,
    title: Int,
    hint: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
      onClick = onClick,
      enabled = enabled,
      shape = RoundedCornerShape(Dimens.cornerRadiusL),
      color = colors.background,
      modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Row(
            Modifier.padding(Dimens.spacingM),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            verticalAlignment = Alignment.CenterVertically) {
              Surface(
                  color = colors.primaryContainer,
                  shape = RoundedCornerShape(Dimens.cornerRadiusS),
                  modifier = Modifier.size(ReceiptScanSheetLayout.iconTileSize)) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(icon, contentDescription = null, tint = colors.primary)
                    }
                  }
              Column(Modifier.weight(1f)) {
                Text(
                    stringResource(title),
                    color = colors.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                Text(
                    stringResource(hint),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
              }
              Icon(
                  Icons.AutoMirrored.Filled.KeyboardArrowRight,
                  contentDescription = null,
                  tint = colors.onSurfaceVariant)
            }
      }
}
