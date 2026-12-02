// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import androidx.camera.core.ImageAnalysis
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
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.model.barcode.MlKitLiveBarcodeReader
import com.android.sharemate.model.image.MAX_INPUT_PHOTO_PIXELS
import com.android.sharemate.model.image.PhotoImportRejection
import com.android.sharemate.ui.photo.CameraPermissionDenied
import com.android.sharemate.ui.photo.CameraProviderLoader
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.android.sharemate.ui.photo.PREVIEW_MAX_PIXELS
import com.android.sharemate.ui.photo.PhotoFrameHeight
import com.android.sharemate.ui.photo.PhotoPage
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

/** Test tags of the live barcode scanner. */
internal object BarcodeScannerTestTags {
  /** The live camera preview and its scan frame. */
  const val VIEWFINDER = "barcode_scanner_viewfinder"
  /** Turns the flashlight on or off; shown only on devices with one. */
  const val TORCH = "barcode_scanner_torch"
  /** Reads again after a failed lookup. */
  const val SCAN_AGAIN = "barcode_scanner_scan_again"
  /** Instruction, or hint when nothing was read for a while. */
  const val STATUS = "barcode_scanner_status"
}

/** Time without a barcode before the scanner suggests moving closer, in milliseconds. */
internal const val BARCODE_HINT_DELAY_MS = 8_000L

/**
 * The barcode scanner of the fridge and purchase forms.
 *
 * With the camera allowed, it opens on the live camera, which reads the barcode without taking a
 * photo and passes it to [onBarcodeDetected]. A photo from the gallery stays possible: it is
 * previewed, then passed to [onImageConfirmed] once confirmed. Either callback throws to keep the
 * scanner open with [confirmationError]; the camera then waits for "Scan again". The camera also
 * waits for it, with its own message, when it keeps failing to read frames.
 *
 * @param picker Holds the scanner visibility, the gallery photo and the busy and failed states.
 * @param confirmationError Message shown when a callback failed.
 * @param onImageConfirmed Reads a confirmed gallery photo; may use the URI until it returns.
 * @param onBarcodeDetected Looks up a barcode read live by the camera.
 * @param readerFactory Creates the reader of live camera frames.
 */
@Composable
internal fun BarcodePhotoPicker(
    picker: PhotoPickerViewModel,
    confirmationError: String?,
    onImageConfirmed: (suspend (String) -> Unit)?,
    onBarcodeDetected: (suspend (String) -> Unit)?,
    readerFactory: () -> LiveBarcodeReader = ::MlKitLiveBarcodeReader,
    providerLoader: CameraProviderLoader = LocalCameraProviderLoader.current,
    analysisFactory: () -> ImageAnalysis = ::defaultBarcodeAnalysis,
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
  // Whether the current failure is the camera unable to read frames, which has its own message.
  var cameraUnavailable by remember { mutableStateOf(false) }
  LaunchedEffect(state.failed) { if (!state.failed) cameraUnavailable = false }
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
                        if (cameraUnavailable && !state.confirmationFailed)
                            stringResource(R.string.barcode_scanner_unavailable)
                        else
                            failureMessage(
                                state.confirmationFailed,
                                confirmationError,
                                state.galleryImportRejection),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                when (state.page) {
                  PhotoPage.CAMERA -> {
                    val scanning = !state.busy && !state.failed
                    LiveBarcodeCamera(
                        scanning = scanning,
                        onBarcode = { value ->
                          picker.confirmWithoutPhoto { onBarcodeDetected?.invoke(value) }
                        },
                        onUnavailable = {
                          cameraUnavailable = true
                          picker.reportFailure()
                        },
                        onFailure = {
                          picker.showSources()
                          picker.reportFailure()
                        },
                        readerFactory = readerFactory,
                        providerLoader = providerLoader,
                        analysisFactory = analysisFactory)
                    ScanStatus(scanning)
                    if (state.failed && !state.busy)
                        Button(
                            onClick = picker::showCamera,
                            modifier =
                                Modifier.fillMaxWidth()
                                    .testTag(BarcodeScannerTestTags.SCAN_AGAIN)) {
                              Text(stringResource(R.string.barcode_scanner_scan_again))
                            }
                  }
                  PhotoPage.PREVIEW -> {
                    AsyncImage(
                        model =
                            ImageRequest.Builder(context)
                                .data(state.selection?.uri)
                                .size(PREVIEW_MAX_PIXELS)
                                .build(),
                        contentDescription = stringResource(R.string.barcode_photo_preview),
                        contentScale = ContentScale.Fit,
                        modifier =
                            Modifier.fillMaxWidth()
                                .height(PhotoFrameHeight)
                                .testTag(PhotoPickerTestTags.PREVIEW),
                        onError = { picker.reportFailure() })
                    Button(
                        onClick = { picker.confirm { onImageConfirmed?.invoke(it.uri) } },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.CONFIRM)) {
                          Text(stringResource(R.string.photo_picker_confirm))
                        }
                  }
                  PhotoPage.SOURCE -> Text(stringResource(R.string.barcode_photo_choose))
                }
                CameraPermissionDenied(permission)
                if (state.page != PhotoPage.CAMERA)
                    OutlinedButton(
                        onClick = permission.request,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.CAMERA)) {
                          Text(stringResource(R.string.barcode_scanner_camera))
                        }
                OutlinedButton(
                    onClick = openGallery,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag(PhotoPickerTestTags.GALLERY)) {
                      Text(stringResource(R.string.photo_picker_gallery))
                    }
                TextButton(
                    onClick = picker::closePreview,
                    enabled = !state.busy,
                    modifier = Modifier.testTag(PhotoPickerTestTags.CANCEL)) {
                      Text(stringResource(R.string.barcode_scanner_cancel))
                    }
              }
        }
      }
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

@Composable
private fun failureMessage(
    confirmationFailed: Boolean,
    confirmationError: String?,
    rejection: PhotoImportRejection?,
): String =
    when {
      confirmationFailed && confirmationError != null -> confirmationError
      rejection == PhotoImportRejection.PIXEL_LIMIT ->
          stringResource(R.string.photo_picker_pixel_limit, MAX_INPUT_PHOTO_PIXELS / 1_000_000)
      else -> stringResource(R.string.photo_picker_failed)
    }
