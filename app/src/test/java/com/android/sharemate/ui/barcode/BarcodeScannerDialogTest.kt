// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import android.Manifest
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.R
import com.android.sharemate.anyK
import com.android.sharemate.model.barcode.BarcodeReadConfirmation
import com.android.sharemate.model.barcode.LiveBarcodeRead
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.model.image.MAX_INPUT_PHOTO_PIXELS
import com.android.sharemate.model.image.PhotoImportRejection
import com.android.sharemate.model.image.PhotoImportValidationException
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

/** Drives the live scanner with fake camera frames; no device camera is needed. */
@RunWith(RobolectricTestRunner::class)
class BarcodeScannerDialogTest {
  @get:Rule val compose = createComposeRule()
  private val owners = ViewModelStore()
  private val picker by lazy { PhotoPickerViewModel(store, SavedStateHandle()) }
  private val provider = mock(ProcessCameraProvider::class.java)
  private val future = SettableFuture.create<ProcessCameraProvider>()
  private val analysis = mock(ImageAnalysis::class.java)
  private val camera = mock(Camera::class.java)
  private val cameraInfo = mock(CameraInfo::class.java)
  private var analyzer: ImageAnalysis.Analyzer? = null
  private val reader = FakeReader()
  private val lookups = mutableListOf<String>()
  private var lookup: suspend (String) -> Unit = {}
  private val galleryReads = mutableListOf<String>()
  private var galleryRead: suspend (String) -> Unit = {}
  private val store = NoPhotoStore()

  init {
    owners.put("picker", picker)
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
  }

  @After fun tearDown() = owners.clear()

  /** The lookup error the forms pass; null when they have none. */
  private var confirmationError: String? = "Product not found"
  /** Whether the form reads gallery photos at all; live barcodes are always looked up. */
  private var readsGalleryPhotos = true

  private fun show(cameraAllowed: Boolean = true) {
    val app = shadowOf(RuntimeEnvironment.getApplication())
    if (cameraAllowed) app.grantPermissions(Manifest.permission.CAMERA)
    else app.denyPermissions(Manifest.permission.CAMERA)
    picker.open()
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(
            LocalCameraProviderLoader provides { future },
            LocalLiveBarcodeReaderFactory provides { reader },
            LocalBarcodeAnalysisFactory provides { analysis }) {
              BarcodePhotoPicker(
                  picker,
                  confirmationError = confirmationError,
                  onImageConfirmed =
                      if (readsGalleryPhotos)
                          { uri ->
                            galleryReads += uri
                            galleryRead(uri)
                          }
                      else null,
                  onBarcodeDetected = { value ->
                    lookups += value
                    lookup(value)
                  })
            }
      }
    }
    compose.runOnIdle { future.set(provider) }
    compose.waitForIdle()
  }

  /** Sends one camera frame whose barcode is [value]. */
  private fun frame(value: String?) {
    compose.runOnIdle {
      reader.next = value
      checkNotNull(analyzer).analyze(mock(ImageProxy::class.java))
    }
    compose.waitForIdle()
  }

  private fun frames(value: String?, count: Int) = repeat(count) { frame(value) }

  @Test
  fun opensStraightOnTheLiveCameraWithoutCaptureOrConfirmButtons() {
    show()
    compose.runOnIdle { assertEquals(PhotoPage.CAMERA, picker.state.value.page) }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.STATUS).assertExists()
    compose.onNodeWithTag(PhotoPickerTestTags.CAPTURE).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performScrollTo().assertExists()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertDoesNotExist()
  }

  @Test
  fun aBarcodeReadOnConsecutiveFramesIsLookedUpOnceAndClosesTheScanner() {
    show()
    frames("123", 2)
    // A missed frame does not break the series: the next read confirms the barcode.
    frame(null)
    compose.runOnIdle { assertTrue(lookups.isEmpty()) }
    frame("123")
    compose.runOnIdle {
      assertEquals(listOf("123"), lookups)
      assertTrue(picker.state.value.confirmed)
      assertFalse(picker.state.value.visible)
    }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertDoesNotExist()
    // The camera and its reader are released with the scanner.
    assertTrue(reader.closed)
    assertTrue(mockingDetails(provider).invocations.any { it.method.name == "unbind" })
    verify(analysis).clearAnalyzer()
  }

  @Test
  fun framesAreIgnoredWhileTheBarcodeIsLookedUp() {
    val gate = CompletableDeferred<Unit>()
    lookup = { gate.await() }
    show()
    frames("123", 3)
    frames("456", 3)
    compose.runOnIdle { assertEquals(listOf("123"), lookups) }
    val readsWhileBusy = reader.reads
    frames("456", 2)
    // The camera does not even read frames while busy.
    compose.runOnIdle {
      assertEquals(readsWhileBusy, reader.reads)
      gate.complete(Unit)
    }
    compose.waitForIdle()
    compose.runOnIdle { assertTrue(picker.state.value.confirmed) }
  }

  @Test
  fun aFailedLookupShowsTheErrorAndWaitsForScanAgain() {
    lookup = { throw IOException("Not found") }
    show()
    frames("123", 3)
    compose.onNodeWithText("Product not found").assertExists()
    compose.runOnIdle {
      assertTrue(picker.state.value.visible)
      assertFalse(picker.state.value.confirmed)
    }
    frames("123", 3)
    compose.runOnIdle { assertEquals(listOf("123"), lookups) }

    lookup = {}
    compose.onNodeWithTag(BarcodeScannerTestTags.SCAN_AGAIN).performScrollTo().performClick()
    compose.onNodeWithTag(BarcodeScannerTestTags.SCAN_AGAIN).assertDoesNotExist()
    // Reads from before the failure do not count toward the new scan.
    frames("456", 2)
    compose.runOnIdle { assertEquals(listOf("123"), lookups) }
    frame("456")
    compose.runOnIdle {
      assertEquals(listOf("123", "456"), lookups)
      assertTrue(picker.state.value.confirmed)
    }
  }

  @Test
  fun withoutCameraPermissionTheScannerWaitsForTheUserToAsk() {
    show(cameraAllowed = false)
    compose.runOnIdle { assertEquals(PhotoPage.SOURCE, picker.state.value.page) }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performScrollTo().assertExists()
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performScrollTo().assertExists()
    compose
        .onNodeWithText(
            RuntimeEnvironment.getApplication().getString(R.string.barcode_photo_choose))
        .assertExists()
  }

  @Test
  fun cancelClosesWithoutLookupAndReleasesTheCamera() {
    show()
    frames("123", 2)
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().performClick()
    compose.runOnIdle {
      assertFalse(picker.state.value.visible)
      assertFalse(picker.state.value.confirmed)
      assertTrue(lookups.isEmpty())
    }
    assertTrue(reader.closed)
  }

  @Test
  fun aCameraThatCannotOpenFallsBackToTheSources() {
    future.setException(IllegalStateException("No camera"))
    show()
    compose.runOnIdle {
      assertEquals(PhotoPage.SOURCE, picker.state.value.page)
      assertTrue(picker.state.value.failed)
    }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertDoesNotExist()
    // The message is about the camera, not about a photo.
    compose.onNodeWithText(string(R.string.barcode_scanner_cannot_open)).assertExists()
    compose.onNodeWithText(string(R.string.photo_picker_failed)).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performScrollTo().assertExists()
  }

  private fun string(id: Int, vararg args: Any) =
      RuntimeEnvironment.getApplication().getString(id, *args)

  @Test
  fun readingThatKeepsFailingShowsItsOwnErrorAndScanAgainResumes() {
    show()
    reader.failing = true
    // Just below the limit: still reading, no error.
    frames(null, BarcodeReadConfirmation.DEFAULT_MAX_FAILURES - 1)
    compose.onNodeWithText(string(R.string.barcode_scanner_unavailable)).assertDoesNotExist()
    // At the limit: reading stops with the camera's own message.
    frame(null)
    compose.onNodeWithText(string(R.string.barcode_scanner_unavailable)).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.SCAN_AGAIN).performScrollTo().assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.STATUS).assertDoesNotExist()
    val readsWhenStopped = reader.reads
    frames(null, 3)
    compose.runOnIdle {
      assertEquals(readsWhenStopped, reader.reads)
      assertTrue(picker.state.value.visible)
      assertTrue(lookups.isEmpty())
    }

    reader.failing = false
    compose.onNodeWithTag(BarcodeScannerTestTags.SCAN_AGAIN).performScrollTo().performClick()
    compose.onNodeWithText(string(R.string.barcode_scanner_unavailable)).assertDoesNotExist()
    // A later lookup failure shows the lookup error, not the camera one.
    lookup = { throw IOException("Not found") }
    frames("123", 3)
    compose.onNodeWithText("Product not found").assertExists()
    compose.onNodeWithText(string(R.string.barcode_scanner_unavailable)).assertDoesNotExist()
    compose.runOnIdle { assertEquals(listOf("123"), lookups) }
  }

  @Test
  fun aFewFailedFramesAmongReadsDoNotStopTheScanner() {
    show()
    reader.failing = true
    frames(null, BarcodeReadConfirmation.DEFAULT_MAX_FAILURES - 1)
    reader.failing = false
    frame(null)
    reader.failing = true
    frames(null, BarcodeReadConfirmation.DEFAULT_MAX_FAILURES - 1)
    compose.onNodeWithText(string(R.string.barcode_scanner_unavailable)).assertDoesNotExist()
    reader.failing = false
    frames("123", 3)
    compose.runOnIdle { assertEquals(listOf("123"), lookups) }
  }

  @Test
  fun theInstructionTurnsIntoAHintWhenNothingIsReadForAWhile() {
    show()
    compose.mainClock.advanceTimeBy(BARCODE_HINT_DELAY_MS - 1_000)
    compose.onNodeWithText(string(R.string.barcode_scanner_aim)).assertExists()
    compose.mainClock.advanceTimeBy(2_000)
    compose.onNodeWithText(string(R.string.barcode_scanner_hint)).assertExists()
    compose.onNodeWithText(string(R.string.barcode_scanner_aim)).assertDoesNotExist()
  }

  @Test
  fun aGalleryPhotoIsPreviewedThenReadOnlyOnceConfirmed() {
    show()
    compose.runOnIdle { picker.select("content://gallery/barcode") }
    compose.onNodeWithTag(PhotoPickerTestTags.PREVIEW).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertDoesNotExist()
    compose.runOnIdle { assertTrue(galleryReads.isEmpty()) }
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
    compose.runOnIdle {
      assertEquals(listOf("content://gallery/barcode"), galleryReads)
      assertTrue(picker.state.value.confirmed)
      assertFalse(picker.state.value.visible)
      assertTrue(lookups.isEmpty())
    }
  }

  @Test
  fun aGalleryPhotoWhoseLookupFailsShowsTheLookupError() {
    galleryRead = { throw IOException("Not found") }
    show()
    compose.runOnIdle { picker.select("content://gallery/barcode") }
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
    compose.onNodeWithText("Product not found").assertExists()
    compose.runOnIdle {
      assertTrue(picker.state.value.visible)
      assertFalse(picker.state.value.confirmed)
    }
  }

  @Test
  fun aRefusedGalleryPhotoExplainsWhy() {
    show()
    store.importFailure =
        PhotoImportValidationException(PhotoImportRejection.PIXEL_LIMIT, "Too many pixels")
    compose.runOnIdle { picker.select("content://gallery/huge") }
    compose
        .onNodeWithText(
            string(R.string.photo_picker_pixel_limit, MAX_INPUT_PHOTO_PIXELS / 1_000_000))
        .assertExists()
    store.importFailure = IOException("Unreadable")
    compose.runOnIdle { picker.select("content://gallery/broken") }
    compose.onNodeWithText(string(R.string.photo_picker_failed)).assertExists()
    compose.runOnIdle { assertTrue(galleryReads.isEmpty()) }
  }

  @Test
  fun theCameraButtonOpensTheLiveCameraOnceAllowed() {
    show(cameraAllowed = false)
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performScrollTo().performClick()
    compose.runOnIdle { assertEquals(PhotoPage.CAMERA, picker.state.value.page) }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
  }

  @Test
  fun byDefaultTheScannerUsesTheCompositionCameraLoaderAndRealUseCases() {
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    picker.open()
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalCameraProviderLoader provides { future }) {
          BarcodePhotoPicker(
              picker, confirmationError = null, onImageConfirmed = null, onBarcodeDetected = {})
        }
      }
    }
    compose.runOnIdle { future.set(provider) }
    compose.waitForIdle()
    val binding =
        mockingDetails(provider).invocations.single { it.method.name == "bindToLifecycle" }
    val useCases = (binding.rawArguments[2] as UseCaseGroup).useCases
    assertTrue(useCases.any { it is ImageAnalysis })
    assertEquals(
        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST,
        useCases.filterIsInstance<ImageAnalysis>().single().backpressureStrategy)
  }

  @Test
  fun aCameraThatCannotBindFallsBackToTheSources() {
    `when`(
            provider.bindToLifecycle(
                anyK<LifecycleOwner>(), anyK<CameraSelector>(), anyK<UseCaseGroup>()))
        .thenThrow(IllegalArgumentException("No camera"))
    show()
    compose.runOnIdle {
      assertEquals(PhotoPage.SOURCE, picker.state.value.page)
      assertTrue(picker.state.value.failed)
    }
  }

  /** Presses back on the open scanner dialog. */
  private fun pressBack() {
    compose.runOnIdle { checkNotNull(ShadowDialog.getLatestDialog()).onBackPressed() }
    compose.waitForIdle()
  }

  @Test
  fun backClosesTheScannerUnlessAnOperationIsRunning() {
    val gate = CompletableDeferred<Unit>()
    lookup = { gate.await() }
    show()
    frames("123", 3)
    compose.runOnIdle { assertTrue(picker.state.value.busy) }
    // Busy with the lookup: back is ignored.
    pressBack()
    compose.runOnIdle { assertTrue(picker.state.value.visible) }
    compose.runOnIdle { gate.complete(Unit) }
    compose.waitForIdle()
    compose.runOnIdle { picker.open() }
    compose.waitForIdle()
    pressBack()
    compose.runOnIdle {
      assertFalse(picker.state.value.visible)
      assertEquals(listOf("123"), lookups)
    }
  }

  @Test
  fun reopeningOnAPreviewedGalleryPhotoDoesNotJumpToTheCamera() {
    show()
    compose.runOnIdle { picker.select("content://gallery/barcode") }
    compose.waitForIdle()
    pressBack()
    compose.runOnIdle { picker.open() }
    compose.onNodeWithTag(PhotoPickerTestTags.PREVIEW).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertDoesNotExist()
    compose.runOnIdle { assertEquals(PhotoPage.PREVIEW, picker.state.value.page) }
  }

  @Test
  fun aFormThatDoesNotReadGalleryPhotosStillClosesOnConfirm() {
    readsGalleryPhotos = false
    show()
    compose.runOnIdle { picker.select("content://gallery/barcode") }
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
    compose.runOnIdle { assertTrue(picker.state.value.confirmed) }
  }

  @Test
  fun actionsAreDisabledWhileAPhotoIsImportedOrRead() {
    show()
    store.importGate = CompletableDeferred()
    compose.runOnIdle { picker.select("content://gallery/barcode") }
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performScrollTo().assertIsNotEnabled()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().assertIsNotEnabled()
    compose.runOnIdle { checkNotNull(store.importGate).complete(Unit) }
    val reading = CompletableDeferred<Unit>()
    galleryRead = { reading.await() }
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).assertIsNotEnabled()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performScrollTo().assertIsNotEnabled()
    compose.runOnIdle { reading.complete(Unit) }
    compose.waitForIdle()
    compose.runOnIdle { assertTrue(picker.state.value.confirmed) }
  }

  @Test
  fun aFailedLookupWithoutItsOwnMessageShowsTheGenericError() {
    confirmationError = null
    lookup = { throw IOException("Not found") }
    show()
    frames("123", 3)
    compose.onNodeWithText(string(R.string.photo_picker_failed)).assertExists()
    compose.onNodeWithTag(BarcodeScannerTestTags.SCAN_AGAIN).performScrollTo().assertExists()
  }

  /**
   * Reports [next], or an empty frame when null, for every frame and closes it; with [failing],
   * every frame fails to be read instead.
   */
  private class FakeReader : LiveBarcodeReader {
    var next: String? = null
    var failing = false
    var reads = 0
    var closed = false

    override fun read(frame: ImageProxy, onResult: (LiveBarcodeRead) -> Unit) {
      reads++
      frame.close()
      onResult(
          when {
            failing -> LiveBarcodeRead.Failed(IllegalStateException("Model unavailable"))
            else -> next?.let(LiveBarcodeRead::Found) ?: LiveBarcodeRead.Empty
          })
    }

    override fun close() {
      closed = true
    }
  }

  /** The live scanner takes no photo; only the gallery path uses the store, which may refuse. */
  private class NoPhotoStore : TemporaryPhotoStore {
    var importFailure: Exception? = null

    override suspend fun createCapture(): String = error("No capture")

    /** While set, imports wait for it, so the picker stays busy. */
    var importGate: CompletableDeferred<Unit>? = null

    override suspend fun importImage(uri: String): String {
      importGate?.await()
      return importFailure?.let { throw it } ?: uri
    }

    override suspend fun validate(uri: String) {}

    override suspend fun delete(uri: String) {}
  }
}
