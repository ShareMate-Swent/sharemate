// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import com.android.sharemate.anyK
import com.android.sharemate.model.barcode.BarcodeReadConfirmation
import com.android.sharemate.model.barcode.LiveBarcodeRead
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

/**
 * Drives the live camera with fake frames: when a barcode is reported, when reading stops, the
 * lens, the torch, camera failures and the release of the camera. No device camera is needed.
 */
@RunWith(RobolectricTestRunner::class)
class LiveBarcodeCameraTest {
  @get:Rule val compose = createComposeRule()
  private val provider = mock(ProcessCameraProvider::class.java)
  private val future = SettableFuture.create<ProcessCameraProvider>()
  private val analysis = mock(ImageAnalysis::class.java)
  private val camera = mock(Camera::class.java)
  private val cameraInfo = mock(CameraInfo::class.java)
  private val cameraControl = mock(CameraControl::class.java)
  private val frame = mock(ImageProxy::class.java)
  private var analyzer: ImageAnalysis.Analyzer? = null
  private val reader = FakeReader()
  private val shown = mutableStateOf(true)
  private val scanning = mutableStateOf(true)
  private val barcodes = mutableListOf<String>()
  private var unavailable = 0
  private var failures = 0

  init {
    doAnswer {
          analyzer = it.getArgument(1)
          null
        }
        .`when`(analysis)
        .setAnalyzer(anyK<Executor>(), anyK<ImageAnalysis.Analyzer>())
    `when`(
            provider.bindToLifecycle(
                anyK<LifecycleOwner>(), anyK<CameraSelector>(), anyK<UseCaseGroup>()))
        .thenReturn(camera)
    `when`(camera.cameraInfo).thenReturn(cameraInfo)
    `when`(camera.cameraControl).thenReturn(cameraControl)
  }

  private fun show(flash: Boolean = false) {
    `when`(cameraInfo.hasFlashUnit()).thenReturn(flash)
    compose.setContent {
      MaterialTheme {
        if (shown.value)
            LiveBarcodeCamera(
                scanning = scanning.value,
                onBarcode = { barcodes += it },
                onUnavailable = { unavailable++ },
                onFailure = { failures++ },
                readerFactory = { reader },
                providerLoader = { future },
                analysisFactory = { analysis })
      }
    }
    compose.runOnIdle { future.set(provider) }
    compose.waitForIdle()
  }

  /** Sends one camera frame with what [reader] reports for it. */
  private fun frame(read: LiveBarcodeRead) {
    compose.runOnIdle {
      reader.next = read
      checkNotNull(analyzer).analyze(frame)
    }
    compose.waitForIdle()
  }

  private fun frames(read: LiveBarcodeRead, count: Int) = repeat(count) { frame(read) }

  private fun found(value: String) = LiveBarcodeRead.Found(value)

  private val failed = LiveBarcodeRead.Failed(IllegalStateException("Model unavailable"))

  private fun bindings() =
      mockingDetails(provider).invocations.filter { it.method.name == "bindToLifecycle" }

  @Test
  fun bindsThePreviewAndTheFrameAnalysisTogether() {
    show()
    val group = bindings().single().rawArguments[2] as UseCaseGroup
    assertTrue(group.useCases.any { it is Preview })
    assertTrue(analysis in group.useCases)
    assertEquals(0, failures)
  }

  @Test
  fun aConfirmedBarcodeIsReportedOnceAndLaterFramesAreNotRead() {
    show()
    frames(found("123"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS - 1)
    compose.runOnIdle { assertTrue(barcodes.isEmpty()) }
    frame(found("123"))
    compose.runOnIdle { assertEquals(listOf("123"), barcodes) }
    val readsWhenReported = reader.reads
    frames(found("456"), 4)
    compose.runOnIdle {
      assertEquals(listOf("123"), barcodes)
      // Frames are dropped unread right after the report, before any recomposition.
      assertEquals(readsWhenReported, reader.reads)
    }
  }

  @Test
  fun readingStoppedAfterABarcodeStaysStoppedWhenTheScreenRecomposes() {
    show(flash = true)
    frames(found("123"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS)
    val readsWhenReported = reader.reads
    // A torch tap recomposes the camera while scanning is still on.
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).performClick()
    frames(found("456"), 4)
    compose.runOnIdle {
      assertEquals(readsWhenReported, reader.reads)
      assertEquals(listOf("123"), barcodes)
    }
  }

  @Test
  fun readingStoppedAfterTheCameraWasUnavailableStaysStoppedWhenTheScreenRecomposes() {
    show(flash = true)
    frames(failed, BarcodeReadConfirmation.DEFAULT_MAX_FAILURES)
    compose.runOnIdle { assertEquals(1, unavailable) }
    val readsWhenStopped = reader.reads
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).performClick()
    frames(found("123"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS)
    compose.runOnIdle {
      assertEquals(readsWhenStopped, reader.reads)
      assertTrue(barcodes.isEmpty())
      assertEquals(1, unavailable)
    }
  }

  @Test
  fun thePreviewTakesItsMaximumHeightWhenItHasRoomAndLessOtherwise() {
    val room = mutableStateOf<Dp?>(null)
    compose.setContent {
      MaterialTheme {
        val limit = room.value
        Column(
            if (limit == null) Modifier.verticalScroll(rememberScrollState())
            else Modifier.height(limit)) {
              LiveBarcodeCamera(
                  scanning = true,
                  onBarcode = {},
                  onUnavailable = {},
                  onFailure = {},
                  readerFactory = { reader },
                  providerLoader = { future },
                  analysisFactory = { analysis })
            }
      }
    }
    compose
        .onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER)
        .assertHeightIsEqualTo(BarcodeScannerLayout.previewMaxHeight)
    compose.runOnIdle { room.value = 300.dp }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertHeightIsEqualTo(300.dp)
  }

  @Test
  fun framesAreDroppedUnreadWhileNotScanning() {
    scanning.value = false
    show()
    frames(found("123"), 5)
    compose.runOnIdle {
      assertEquals(0, reader.reads)
      assertTrue(barcodes.isEmpty())
    }
  }

  @Test
  fun scanningAgainAcceptsANewBarcodeWithoutCountingEarlierReads() {
    show()
    frames(found("123"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS)
    compose.runOnIdle { scanning.value = false }
    compose.waitForIdle()
    compose.runOnIdle { scanning.value = true }
    compose.waitForIdle()
    frames(found("456"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS - 1)
    compose.runOnIdle { assertEquals(listOf("123"), barcodes) }
    frame(found("456"))
    compose.runOnIdle { assertEquals(listOf("123", "456"), barcodes) }
  }

  @Test
  fun framesThatKeepFailingReportTheCameraUnavailableOnceAndStopReading() {
    show()
    frames(failed, BarcodeReadConfirmation.DEFAULT_MAX_FAILURES - 1)
    compose.runOnIdle { assertEquals(0, unavailable) }
    frame(failed)
    compose.runOnIdle { assertEquals(1, unavailable) }
    val readsWhenStopped = reader.reads
    frames(found("123"), BarcodeReadConfirmation.DEFAULT_REQUIRED_READS)
    compose.runOnIdle {
      assertEquals(1, unavailable)
      assertEquals(readsWhenStopped, reader.reads)
      assertTrue(barcodes.isEmpty())
    }
  }

  @Test
  fun torchIsShownOnlyWithAFlashAndTogglesIt() {
    show(flash = true)
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertIsOff().performClick()
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertIsOn()
    verify(cameraControl).enableTorch(true)
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).performClick()
    verify(cameraControl).enableTorch(false)
  }

  @Test
  fun noTorchWithoutAFlash() {
    show(flash = false)
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertDoesNotExist()
  }

  @Test
  fun aProviderThatFailsReportsAFailureWithoutBinding() {
    future.setException(IllegalStateException("No camera"))
    show()
    compose.runOnIdle {
      assertEquals(1, failures)
      assertTrue(bindings().isEmpty())
    }
  }

  @Test
  fun aCameraThatCannotBindReportsAFailure() {
    `when`(
            provider.bindToLifecycle(
                anyK<LifecycleOwner>(), anyK<CameraSelector>(), anyK<UseCaseGroup>()))
        .thenThrow(IllegalArgumentException("No camera"))
    show()
    compose.runOnIdle { assertEquals(1, failures) }
  }

  /** The lens the camera binds, given what the device reports about its back camera. */
  private fun boundLens(back: Boolean?): CameraSelector {
    if (back == null)
        `when`(provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
            .thenThrow(IllegalStateException("Unknown"))
    else `when`(provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)).thenReturn(back)
    show()
    return bindings().single().rawArguments[1] as CameraSelector
  }

  @Test
  fun scansWithTheBackCameraWhenTheDeviceHasOne() {
    assertSame(CameraSelector.DEFAULT_BACK_CAMERA, boundLens(back = true))
  }

  @Test
  fun scansWithTheFrontCameraOnDevicesWithoutABackOne() {
    assertSame(CameraSelector.DEFAULT_FRONT_CAMERA, boundLens(back = false))
  }

  @Test
  fun anUnknownBackCameraStillTriesTheBackOne() {
    assertSame(CameraSelector.DEFAULT_BACK_CAMERA, boundLens(back = null))
  }

  @Test
  fun leavingReleasesTheReaderTheAnalyzerAndOnlyItsOwnUseCases() {
    show()
    val useCases = (bindings().single().rawArguments[2] as UseCaseGroup).useCases.toSet()
    compose.runOnIdle { shown.value = false }
    compose.waitForIdle()
    assertTrue(reader.closed)
    verify(analysis).clearAnalyzer()
    val unbind = mockingDetails(provider).invocations.single { it.method.name == "unbind" }
    assertEquals(useCases, (unbind.rawArguments[0] as Array<*>).toSet())
    assertTrue(mockingDetails(provider).invocations.none { it.method.name == "unbindAll" })
  }

  @Test
  fun byDefaultItUsesTheCompositionLoaderAndAnAnalysisKeepingOnlyTheLatestFrame() {
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalCameraProviderLoader provides { future }) {
          LiveBarcodeCamera(scanning = true, onBarcode = {}, onUnavailable = {}, onFailure = {})
        }
      }
    }
    compose.runOnIdle { future.set(provider) }
    compose.waitForIdle()
    val useCases = (bindings().single().rawArguments[2] as UseCaseGroup).useCases
    assertEquals(
        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST,
        useCases.filterIsInstance<ImageAnalysis>().single().backpressureStrategy)
  }

  /** Reports [next] for every frame and closes it, like the ML Kit reader. */
  private class FakeReader : LiveBarcodeReader {
    var next: LiveBarcodeRead = LiveBarcodeRead.Empty
    var reads = 0
    var closed = false

    override fun read(frame: ImageProxy, onResult: (LiveBarcodeRead) -> Unit) {
      reads++
      frame.close()
      onResult(next)
    }

    override fun close() {
      closed = true
    }
  }
}
