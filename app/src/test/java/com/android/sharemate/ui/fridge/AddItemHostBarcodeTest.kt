// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.anyK
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.barcode.LiveBarcodeRead
import com.android.sharemate.model.barcode.LiveBarcodeReader
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.ui.barcode.BarcodeScannerTestTags
import com.android.sharemate.ui.barcode.LocalBarcodeAnalysisFactory
import com.android.sharemate.ui.barcode.LocalLiveBarcodeReaderFactory
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * The barcode option of the bottom bar's add button, end to end with a fake camera: a barcode read
 * live is looked up in the catalog and fills the add-item form.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AddItemHostBarcodeTest {
  @get:Rule val compose = createComposeRule()
  private val owners = ViewModelStore()
  private val lookedUp = mutableListOf<String>()
  private lateinit var viewModel: FridgeViewModel
  private val provider = mock(ProcessCameraProvider::class.java)
  private val future = SettableFuture.create<ProcessCameraProvider>()
  private val analysis = mock(ImageAnalysis::class.java)
  private val camera = mock(Camera::class.java)
  private var analyzer: ImageAnalysis.Analyzer? = null
  private val request = mutableStateOf<AddItemMethod?>(AddItemMethod.BARCODE)

  @Before
  fun setUp() {
    // Like the other fridge screen tests: the ViewModel's work runs eagerly, off the real looper.
    Dispatchers.setMain(UnconfinedTestDispatcher())
    viewModel =
        FridgeViewModel(
            FakeItemRepository(),
            RefusedWriteExplainer(FakeItemRepository(), REFUSAL_READ_TIMEOUT_MS),
            "user",
            "household",
            FoodImageSelector(
                object : FoodImageRepository {
                  override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
                }),
            BarcodeScanner { BarcodeScanResult.NotFound },
            object : ProductCatalogRepository {
              override suspend fun lookupByBarcode(barcode: String): ProductLookupResult {
                lookedUp += barcode
                return ProductLookupResult.Found(ProductDetails(barcode, "Milk", "Farm"))
              }
            },
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    owners.put("fridge", viewModel)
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
    `when`(camera.cameraInfo).thenReturn(mock(CameraInfo::class.java))
  }

  @After
  fun tearDown() {
    owners.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun aBarcodeReadFromTheAddButtonIsLookedUpAndFillsTheForm() {
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(
            LocalCameraProviderLoader provides { future },
            LocalLiveBarcodeReaderFactory provides { FoundReader("0012345678905") },
            LocalBarcodeAnalysisFactory provides { analysis }) {
              AddItemHost(
                  viewModel = viewModel,
                  request = request.value,
                  onRequestHandled = { request.value = null },
                  overOtherTab = true,
                  onSaved = {})
            }
      }
    }
    compose.runOnIdle { future.set(provider) }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
    // Once the scanner closes, the add-item form of the add button never settles under Robolectric
    // (also when it is opened manually, without the scanner), so the frames are processed by
    // running the main looper directly, and the result is read from the ViewModel. The form itself
    // is checked on a device by BarcodeFormFlowTest.
    repeat(3) {
      checkNotNull(analyzer).analyze(mock(ImageProxy::class.java))
      ShadowLooper.idleMainLooper()
    }
    assertEquals(listOf("0012345678905"), lookedUp)
    with(viewModel.uiState.value) {
      assertEquals("Milk — Farm", itemName)
      assertEquals("0012345678905", barcodeValue)
      assertTrue(isAddItemDialogOpen)
      assertFalse(isScanningBarcode)
      assertNull(barcodeLookupError)
      // The scan succeeded, so leaving the form no longer cancels it.
      assertFalse(closeOnBarcodeCancel)
    }
  }

  /** Reads [value] in every frame and closes it, like the ML Kit reader. */
  private class FoundReader(private val value: String) : LiveBarcodeReader {
    override fun read(frame: ImageProxy, onResult: (LiveBarcodeRead) -> Unit) {
      frame.close()
      onResult(LiveBarcodeRead.Found(value))
    }

    override fun close() {}
  }
}
