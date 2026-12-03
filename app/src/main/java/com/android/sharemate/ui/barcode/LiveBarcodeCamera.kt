// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import android.view.ViewOutlineProvider
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.android.sharemate.R
import com.android.sharemate.model.barcode.BarcodeReadConfirmation
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.model.barcode.MlKitLiveBarcodeReader
import com.android.sharemate.ui.photo.CameraProviderLoader
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.android.sharemate.ui.theme.Dimens
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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

/**
 * Creates the reader of live camera frames that [LiveBarcodeCamera] uses unless one is passed. A
 * screen test provides a fake reader here, like [LocalCameraProviderLoader] for the camera.
 */
internal val LocalLiveBarcodeReaderFactory =
    staticCompositionLocalOf<() -> LiveBarcodeReader> { ::MlKitLiveBarcodeReader }

/**
 * Creates the frame analysis that [LiveBarcodeCamera] uses unless one is passed. A screen test
 * provides a mock here, to send frames itself.
 */
internal val LocalBarcodeAnalysisFactory =
    staticCompositionLocalOf<() -> ImageAnalysis> { ::defaultBarcodeAnalysis }

/** Sizes of the live barcode camera. */
internal object BarcodeScannerLayout {
  /** Height the camera preview takes when it has room. */
  val previewMaxHeight = 420.dp
  /** Height under which the camera preview never shrinks, e.g. in landscape. */
  val previewMinHeight = 200.dp
  /** Share of the preview width the scan frame takes. */
  const val FRAME_WIDTH_FRACTION = 0.8f
  /** Scan frame height, as a share of its width: barcodes are wide. */
  const val FRAME_ASPECT = 0.55f
  /** Corner radius of the scan frame. */
  val frameCornerRadius = 16.dp
  /** Width of the scan frame border. */
  val frameStrokeWidth = 3.dp
  /** Width of the moving scan line. */
  val scanLineWidth = 2.dp
  /** Opacity of the dimmed area around the scan frame. */
  const val SCRIM_ALPHA = 0.55f
  /** Duration of one sweep of the scan line, in milliseconds. */
  const val SCAN_LINE_SWEEP_MS = 1_600
}

/**
 * Shows the live camera preview with a scan frame and reads barcodes from its frames, without
 * taking a photo. [BarcodeReadConfirmation] decides when a barcode is confirmed; it is then
 * reported once, and no other one until [scanning] turns off and on again.
 *
 * The whole preview is read, not only the scan frame, which is a guide for the user. A passing
 * glimpse of another barcode is not used, since a barcode needs several identical reads; with two
 * barcodes steadily in view, either may be read.
 *
 * @param scanning Whether frames are read; turn it off while the reported barcode is used.
 * @param onBarcode Called on the main thread with the confirmed barcode.
 * @param onUnavailable Called on the main thread when frames keep failing to be read, e.g. the ML
 *   Kit model is unavailable; reading stops until [scanning] turns off and on again.
 * @param onFailure Called when the camera cannot be opened.
 * @param modifier Placement of the preview; it takes the full width and up to
 *   [BarcodeScannerLayout.previewMaxHeight], less when the caller has less room.
 * @param readerFactory Creates the frame reader; it is closed when this leaves composition.
 * @param providerLoader Where the CameraX provider comes from.
 * @param analysisFactory Creates the frame analysis bound with the preview.
 */
@Composable
internal fun LiveBarcodeCamera(
    scanning: Boolean,
    onBarcode: (String) -> Unit,
    onUnavailable: () -> Unit,
    onFailure: () -> Unit,
    modifier: Modifier = Modifier,
    readerFactory: () -> LiveBarcodeReader = LocalLiveBarcodeReaderFactory.current,
    providerLoader: CameraProviderLoader = LocalCameraProviderLoader.current,
    analysisFactory: () -> ImageAnalysis = LocalBarcodeAnalysisFactory.current,
) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val haptics = LocalHapticFeedback.current
  val previewView = remember {
    PreviewView(context).apply {
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
      scaleType = PreviewView.ScaleType.FILL_CENTER
      // AndroidView does not clip the transformed camera texture to its Compose bounds.
      outlineProvider = ViewOutlineProvider.BOUNDS
      clipToOutline = true
    }
  }
  val preview = remember { Preview.Builder().build() }
  val analysis = remember { analysisFactory() }
  val reader = remember { readerFactory() }
  val confirmation = remember { BarcodeReadConfirmation() }
  val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
  val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
  // Read by the analysis thread, which must not wait for a recomposition to stop reading.
  val reading = remember { AtomicBoolean(scanning) }
  val latestOnBarcode by rememberUpdatedState(onBarcode)
  val latestOnUnavailable by rememberUpdatedState(onUnavailable)
  val failure by rememberUpdatedState(onFailure)
  var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
  var camera by remember { mutableStateOf<Camera?>(null) }
  var torchOn by remember { mutableStateOf(false) }

  // Arm or disarm reading only when [scanning] changes, as soon as the change is applied. Reading
  // stopped after a report must not restart on an unrelated recomposition, e.g. a torch tap.
  DisposableEffect(scanning) {
    // Each scanning period accepts one new barcode, e.g. after a failed lookup.
    if (scanning) confirmation.reset()
    reading.set(scanning)
    onDispose {}
  }
  DisposableEffect(reader) {
    analysis.setAnalyzer(analysisExecutor) { frame ->
      if (!reading.get()) frame.close()
      else
          reader.read(frame) { read ->
            mainExecutor.execute {
              if (reading.get()) {
                when (val outcome = confirmation.offer(read)) {
                  is BarcodeReadConfirmation.Outcome.Accepted -> {
                    reading.set(false)
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnBarcode(outcome.value)
                  }
                  BarcodeReadConfirmation.Outcome.Unavailable -> {
                    reading.set(false)
                    latestOnUnavailable()
                  }
                  BarcodeReadConfirmation.Outcome.Pending -> Unit
                }
              }
            }
          }
    }
    onDispose {
      reading.set(false)
      analysis.clearAnalyzer()
      analysisExecutor.shutdown()
      reader.close()
    }
  }
  DisposableEffect(owner) {
    var disposed = false
    val future = providerLoader(context)
    future.addListener(
        {
          if (!disposed) {
            try {
              provider = future.get()
            } catch (_: Exception) {
              failure()
            }
          }
        },
        mainExecutor)
    onDispose { disposed = true }
  }
  DisposableEffect(provider, owner) {
    val cameraProvider = provider ?: return@DisposableEffect onDispose {}
    var disposed = false
    previewView.doOnLayout {
      if (!disposed) {
        try {
          val useCases =
              UseCaseGroup.Builder()
                  .setViewPort(checkNotNull(previewView.viewPort))
                  .addUseCase(preview)
                  .addUseCase(analysis)
                  .build()
          preview.setSurfaceProvider(previewView.surfaceProvider)
          camera = cameraProvider.bindToLifecycle(owner, cameraProvider.scanSelector(), useCases)
        } catch (_: Exception) {
          failure()
        }
      }
    }
    onDispose {
      disposed = true
      camera = null
      torchOn = false
      cameraProvider.unbind(preview, analysis)
    }
  }

  val description = stringResource(R.string.barcode_scanner_viewfinder)
  Box(
      modifier
          .fillMaxWidth()
          .heightIn(
              min = BarcodeScannerLayout.previewMinHeight,
              max = BarcodeScannerLayout.previewMaxHeight)
          .clip(RoundedCornerShape(Dimens.cornerRadiusM))
          .testTag(BarcodeScannerTestTags.VIEWFINDER)
          .semantics { contentDescription = description }) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize().clipToBounds())
        ScanFrameOverlay(scanning, Modifier.fillMaxSize())
        val activeCamera = camera
        if (activeCamera?.cameraInfo?.hasFlashUnit() == true) {
          FilledTonalIconToggleButton(
              checked = torchOn,
              onCheckedChange = { on ->
                activeCamera.cameraControl.enableTorch(on)
                torchOn = on
              },
              modifier =
                  Modifier.align(Alignment.TopEnd)
                      .padding(Dimens.spacingS)
                      .testTag(BarcodeScannerTestTags.TORCH)) {
                Icon(
                    if (torchOn) Icons.Filled.FlashlightOff else Icons.Filled.FlashlightOn,
                    contentDescription =
                        stringResource(
                            if (torchOn) R.string.barcode_scanner_torch_off
                            else R.string.barcode_scanner_torch_on))
              }
        }
      }
}

/** Dims the preview around the scan frame and sweeps a line across it while [scanning]. */
@Composable
internal fun ScanFrameOverlay(scanning: Boolean, modifier: Modifier) {
  val frameColor = MaterialTheme.colorScheme.primary
  val sweep =
      if (scanning) {
        rememberInfiniteTransition(label = "scanLine")
            .animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec =
                    infiniteRepeatable(
                        tween(BarcodeScannerLayout.SCAN_LINE_SWEEP_MS, easing = LinearEasing),
                        RepeatMode.Reverse),
                label = "scanLinePosition")
            .value
      } else null
  Canvas(modifier) {
    val frame = scanFrame()
    val radius = CornerRadius(BarcodeScannerLayout.frameCornerRadius.toPx())
    val scrim =
        Path().apply {
          fillType = PathFillType.EvenOdd
          addRect(Rect(Offset.Zero, size))
          addRoundRect(RoundRect(frame, radius))
        }
    drawPath(scrim, Color.Black.copy(alpha = BarcodeScannerLayout.SCRIM_ALPHA))
    drawRoundRect(
        frameColor,
        frame.topLeft,
        frame.size,
        radius,
        style = Stroke(BarcodeScannerLayout.frameStrokeWidth.toPx()))
    if (sweep != null) {
      val inset = radius.x
      val y = frame.top + inset + (frame.height - 2 * inset) * sweep
      drawLine(
          frameColor,
          Offset(frame.left + inset, y),
          Offset(frame.right - inset, y),
          BarcodeScannerLayout.scanLineWidth.toPx())
    }
  }
}

/** The scan frame, centred in the preview. */
private fun DrawScope.scanFrame(): Rect {
  val width = size.width * BarcodeScannerLayout.FRAME_WIDTH_FRACTION
  val frameSize = Size(width, width * BarcodeScannerLayout.FRAME_ASPECT)
  return Rect(
      Offset((size.width - frameSize.width) / 2, (size.height - frameSize.height) / 2), frameSize)
}

/** Frame analysis that drops frames read too slowly, so the reads follow the camera. */
internal fun defaultBarcodeAnalysis(): ImageAnalysis =
    ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()

/** The back camera, or the front one on devices without a back camera. */
private fun ProcessCameraProvider.scanSelector(): CameraSelector =
    try {
      if (hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
      else CameraSelector.DEFAULT_FRONT_CAMERA
    } catch (_: Exception) {
      CameraSelector.DEFAULT_BACK_CAMERA
    }
