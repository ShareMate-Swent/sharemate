// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import android.Manifest
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.R
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.model.image.TemporaryPhotoStore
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
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Drives the live scanner with fake camera frames; no device camera is needed. */
@RunWith(RobolectricTestRunner::class)
class BarcodeScannerDialogTest {
  @get:Rule val compose = createComposeRule()
  private val owners = ViewModelStore()
  private val picker = PhotoPickerViewModel(NoPhotoStore(), SavedStateHandle())
  private val provider = mock(ProcessCameraProvider::class.java)
  private val future = SettableFuture.create<ProcessCameraProvider>()
  private val analysis = mock(ImageAnalysis::class.java)
  private val camera = mock(Camera::class.java)
  private val cameraInfo = mock(CameraInfo::class.java)
  private val cameraControl = mock(CameraControl::class.java)
  private var analyzer: ImageAnalysis.Analyzer? = null
  private val reader = FakeReader()
  private val lookups = mutableListOf<String>()
  private var lookup: suspend (String) -> Unit = {}

  init {
    owners.put("picker", picker)
    doAnswer {
          analyzer = it.getArgument(1)
          null
        }
        .`when`(analysis)
        .setAnalyzer(any(Executor::class.java), any(ImageAnalysis.Analyzer::class.java))
    `when`(
            provider.bindToLifecycle(
                any(LifecycleOwner::class.java),
                any(androidx.camera.core.CameraSelector::class.java),
                any(UseCaseGroup::class.java)))
        .thenReturn(camera)
    `when`(camera.cameraInfo).thenReturn(cameraInfo)
    `when`(camera.cameraControl).thenReturn(cameraControl)
  }

  @After fun tearDown() = owners.clear()

  private fun show(cameraAllowed: Boolean = true, flash: Boolean = false) {
    val app = shadowOf(RuntimeEnvironment.getApplication())
    if (cameraAllowed) app.grantPermissions(Manifest.permission.CAMERA)
    else app.denyPermissions(Manifest.permission.CAMERA)
    `when`(cameraInfo.hasFlashUnit()).thenReturn(flash)
    picker.open()
    compose.setContent {
      MaterialTheme {
        BarcodePhotoPicker(
            picker,
            confirmationError = "Product not found",
            onImageConfirmed = null,
            onBarcodeDetected = { value ->
              lookups += value
              lookup(value)
            },
            readerFactory = { reader },
            providerLoader = { future },
            analysisFactory = { analysis })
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
    frame(null)
    frames("123", 2)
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
  fun torchIsShownOnlyWithAFlashAndTogglesIt() {
    show(flash = true)
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertIsOff().performClick()
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).assertIsOn()
    verify(cameraControl).enableTorch(true)
    compose.onNodeWithTag(BarcodeScannerTestTags.TORCH).performClick()
    verify(cameraControl).enableTorch(false)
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
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performScrollTo().assertExists()
  }

  /** Reports [next] for every frame and closes it, like the ML Kit reader. */
  private class FakeReader : LiveBarcodeReader {
    var next: String? = null
    var reads = 0
    var closed = false

    override fun read(frame: ImageProxy, onResult: (String?) -> Unit) {
      reads++
      frame.close()
      onResult(next)
    }

    override fun close() {
      closed = true
    }
  }

  /** The live scanner takes no photo; only the gallery path would use the store. */
  private class NoPhotoStore : TemporaryPhotoStore {
    override suspend fun createCapture(): String = error("No capture")

    override suspend fun importImage(uri: String): String = uri

    override suspend fun validate(uri: String) {}

    override suspend fun delete(uri: String) {}
  }
}
