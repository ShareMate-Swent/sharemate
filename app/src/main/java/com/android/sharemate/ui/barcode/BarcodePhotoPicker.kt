// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.android.sharemate.R
import com.android.sharemate.model.image.MAX_INPUT_PHOTO_PIXELS
import com.android.sharemate.model.image.PhotoImportRejection
import com.android.sharemate.ui.photo.CameraPermissionDenied
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.android.sharemate.ui.photo.PREVIEW_MAX_PIXELS
import com.android.sharemate.ui.photo.PhotoFrameHeight
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerState
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.hasCameraPermission
import com.android.sharemate.ui.photo.rememberCameraPermission
import com.android.sharemate.ui.photo.rememberPhotoGalleryLauncher
import com.android.sharemate.ui.theme.Dimens
import kotlinx.coroutines.delay

/** Test tags of the barcode form button and its lookup error. */
internal object BarcodeFormTestTags {
  const val OPEN = "barcode_photo_open"
  const val LOOKUP_ERROR = "barcode_lookup_error"
}

/** Time without a barcode before the scanner suggests moving closer, in milliseconds. */
internal const val BARCODE_HINT_DELAY_MS = 8_000L

/** Why the scanner's camera stopped, when the camera itself is the cause. */
private enum class CameraProblem {
  /** The camera could not be opened. */
  CANNOT_OPEN,
  /** The camera is open but keeps failing to read frames. */
  CANNOT_READ,
}

/**
 * The barcode scanner of the fridge and purchase forms.
 *
 * With the camera allowed, it opens on the live camera, which reads the barcode without taking a
 * photo and passes it to [onBarcodeDetected]. A photo from the gallery stays possible: it is
 * previewed, then passed to [onImageConfirmed] once confirmed. Either callback throws to keep the
 * scanner open with [confirmationError]; the camera then waits for "Scan again". The camera also
 * waits for it, with its own message, when it keeps failing to read frames.
 *
 * The camera comes from [LocalCameraProviderLoader], [LocalLiveBarcodeReaderFactory] and
 * [LocalBarcodeAnalysisFactory], which tests replace.
 *
 * @param picker Holds the scanner visibility, the gallery photo and the busy and failed states.
 * @param confirmationError Message shown when a callback failed.
 * @param onImageConfirmed Reads a confirmed gallery photo; may use the URI until it returns.
 * @param onBarcodeDetected Looks up a barcode read live by the camera; required, so a scanner can
 *   never close on a barcode that nobody looked up.
 */
@Composable
internal fun BarcodePhotoPicker(
    picker: PhotoPickerViewModel,
    confirmationError: String?,
    onImageConfirmed: (suspend (String) -> Unit)?,
    onBarcodeDetected: suspend (String) -> Unit,
) {
  val state by picker.state.collectAsStateWithLifecycle()
  if (!state.visible) return
  val context = LocalContext.current
  val permission =
      rememberCameraPermission(onGranted = picker::showCamera, onFailure = picker::reportFailure)
  val openGallery =
      rememberPhotoGalleryLauncher(
          onResult = { picker.select(it.toString()) }, onFailure = picker::reportFailure)
  // Like a dedicated scanner app, open straight on the camera once it is allowed. Without the
  // permission, wait for the user to ask: a system prompt must not open on its own.
  LaunchedEffect(Unit) {
    if (state.page == PhotoPage.SOURCE && !state.busy && context.hasCameraPermission())
        picker.showCamera()
  }
  // The camera failures have their own messages; they end with the failure.
  var cameraProblem by remember { mutableStateOf<CameraProblem?>(null) }
  LaunchedEffect(state.failed) { if (!state.failed) cameraProblem = null }
  Dialog(
      onDismissRequest = { if (!state.busy) picker.closePreview() },
      properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
          Column(
              Modifier.fillMaxSize()
                  .safeDrawingPadding()
                  .padding(Dimens.spacingL)
                  .verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                Text(
                    stringResource(R.string.barcode_photo_title),
                    style = MaterialTheme.typography.headlineSmall)
                if (state.busy)
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.LOADING))
                if (state.failed)
                    Text(
                        scannerErrorMessage(state, cameraProblem, confirmationError),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                when (state.page) {
                  PhotoPage.CAMERA ->
                      CameraPage(
                          busy = state.busy,
                          failed = state.failed,
                          onBarcode = { value ->
                            picker.confirmWithoutPhoto { onBarcodeDetected(value) }
                          },
                          onUnavailable = {
                            cameraProblem = CameraProblem.CANNOT_READ
                            picker.reportFailure()
                          },
                          onFailure = {
                            cameraProblem = CameraProblem.CANNOT_OPEN
                            picker.showSources()
                            picker.reportFailure()
                          },
                          onScanAgain = picker::showCamera)
                  PhotoPage.PREVIEW ->
                      PreviewPage(
                          uri = state.selection?.uri,
                          busy = state.busy,
                          onError = picker::reportFailure,
                          onConfirm = { picker.confirm { onImageConfirmed?.invoke(it.uri) } })
                  PhotoPage.SOURCE -> Text(stringResource(R.string.barcode_photo_choose))
                }
                CameraPermissionDenied(permission)
                ScannerActions(
                    showCamera = state.page != PhotoPage.CAMERA,
                    enabled = !state.busy,
                    onCamera = permission.request,
                    onGallery = openGallery,
                    onCancel = picker::closePreview)
              }
        }
      }
}

/** The live camera, its instruction, and "Scan again" once reading stopped on a failure. */
@Composable
private fun CameraPage(
    busy: Boolean,
    failed: Boolean,
    onBarcode: (String) -> Unit,
    onUnavailable: () -> Unit,
    onFailure: () -> Unit,
    onScanAgain: () -> Unit,
) {
  val scanning = !busy && !failed
  LiveBarcodeCamera(
      scanning = scanning,
      onBarcode = onBarcode,
      onUnavailable = onUnavailable,
      onFailure = onFailure)
  ScanStatus(scanning)
  if (failed && !busy)
      Button(
          onClick = onScanAgain,
          modifier = Modifier.fillMaxWidth().testTag(BarcodeScannerTestTags.SCAN_AGAIN)) {
            Text(stringResource(R.string.barcode_scanner_scan_again))
          }
}

/** A gallery photo to confirm before it is read. */
@Composable
private fun PreviewPage(uri: String?, busy: Boolean, onError: () -> Unit, onConfirm: () -> Unit) {
  AsyncImage(
      model = ImageRequest.Builder(LocalContext.current).data(uri).size(PREVIEW_MAX_PIXELS).build(),
      contentDescription = stringResource(R.string.barcode_photo_preview),
      contentScale = ContentScale.Fit,
      modifier =
          Modifier.fillMaxWidth().height(PhotoFrameHeight).testTag(PhotoPickerTestTags.PREVIEW),
      onError = { onError() })
  Button(
      onClick = onConfirm,
      enabled = !busy,
      modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.CONFIRM)) {
        Text(stringResource(R.string.photo_picker_confirm))
      }
}

/** The ways out of the scanner: the camera (when not shown), the gallery and Cancel. */
@Composable
private fun ScannerActions(
    showCamera: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onCancel: () -> Unit,
) {
  if (showCamera)
      OutlinedButton(
          onClick = onCamera,
          enabled = enabled,
          modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.CAMERA)) {
            Text(stringResource(R.string.barcode_scanner_camera))
          }
  OutlinedButton(
      onClick = onGallery,
      enabled = enabled,
      modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.GALLERY)) {
        Text(stringResource(R.string.photo_picker_gallery))
      }
  TextButton(
      onClick = onCancel,
      enabled = enabled,
      modifier = Modifier.testTag(PhotoPickerTestTags.CANCEL)) {
        Text(stringResource(R.string.barcode_scanner_cancel))
      }
}

/**
 * The message of the current failure: the lookup error first, then a camera problem, then a refused
 * or unusable gallery photo.
 */
@Composable
private fun scannerErrorMessage(
    state: PhotoPickerState,
    cameraProblem: CameraProblem?,
    confirmationError: String?,
): String =
    when {
      state.confirmationFailed && confirmationError != null -> confirmationError
      cameraProblem == CameraProblem.CANNOT_READ ->
          stringResource(R.string.barcode_scanner_unavailable)
      cameraProblem == CameraProblem.CANNOT_OPEN ->
          stringResource(R.string.barcode_scanner_cannot_open)
      state.galleryImportRejection == PhotoImportRejection.PIXEL_LIMIT ->
          stringResource(R.string.photo_picker_pixel_limit, MAX_INPUT_PHOTO_PIXELS / 1_000_000)
      else -> stringResource(R.string.photo_picker_failed)
    }

/** The instruction while the camera reads, replaced by a hint when nothing was read for a while. */
@Composable
private fun ScanStatus(scanning: Boolean) {
  if (!scanning) return
  var hint by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    delay(BARCODE_HINT_DELAY_MS)
    hint = true
  }
  Text(
      stringResource(if (hint) R.string.barcode_scanner_hint else R.string.barcode_scanner_aim),
      style = MaterialTheme.typography.bodyMedium,
      modifier =
          Modifier.testTag(BarcodeScannerTestTags.STATUS).semantics {
            liveRegion = LiveRegionMode.Polite
          })
}
