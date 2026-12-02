// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import android.Manifest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.resources.C
import com.android.sharemate.ui.barcode.BarcodeScannerTestTags
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.photo.LocalCameraProviderLoader
import com.google.common.util.concurrent.SettableFuture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Checks that the barcode option of the add-item form opens the live scanner straight away, alone,
 * when the camera is allowed.
 */
@RunWith(RobolectricTestRunner::class)
class AddItemBarcodeScannerTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun barcodeOptionOpensTheLiveScannerAloneWhenTheCameraIsAllowed() {
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    var opened = 0
    val state =
        FridgeUiState(
            fridgeType = FridgeType.SHARED,
            isAddItemDialogOpen = true,
            addButtonMethod = AddItemMethod.BARCODE,
            scanBarcodeOnOpen = true,
            closeOnBarcodeCancel = true)
    compose.setContent {
      MaterialTheme {
        // The camera never starts: the scanner waits for a provider that does not come.
        CompositionLocalProvider(
            LocalCameraProviderLoader provides { SettableFuture.create<ProcessCameraProvider>() }) {
              AddItemDialog(
                  state,
                  onNameChange = {},
                  onCategoryChange = {},
                  onExpirationDateChange = {},
                  onSave = {},
                  onDismiss = {},
                  onBarcodeScanOpened = { opened++ },
                  onBarcodeDetected = {})
            }
      }
    }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
    // Only the scanner shows: the form waits behind it.
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    compose.runOnIdle { assertEquals(1, opened) }
  }

  @Test
  fun theFridgeScreenPassesItsLiveBarcodeLookupToTheScanner() {
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    val state =
        FridgeUiState(
            fridgeType = FridgeType.SHARED,
            isAddItemDialogOpen = true,
            addButtonMethod = AddItemMethod.BARCODE,
            scanBarcodeOnOpen = true,
            closeOnBarcodeCancel = true)
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(
            LocalCameraProviderLoader provides { SettableFuture.create<ProcessCameraProvider>() }) {
              FridgeScreen(uiState = state, expiryStatuses = emptyMap(), onBarcodeDetected = {})
            }
      }
    }
    compose.onNodeWithTag(BarcodeScannerTestTags.VIEWFINDER).assertExists()
  }
}
