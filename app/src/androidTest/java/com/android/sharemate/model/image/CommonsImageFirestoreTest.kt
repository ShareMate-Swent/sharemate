// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.image

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.request.ErrorResult
import coil.request.SuccessResult
import com.android.sharemate.AuthenticatedUserRule
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.item.toItemOrNull
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.ui.fridge.FridgeViewModel
import com.android.sharemate.ui.fridge.testMemberNameRepository
import com.android.sharemate.ui.fridge.testProductCatalogRepository
import com.android.sharemate.ui.fridge.testPseudoRepository
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.android.sharemate.utils.withoutAttribution
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Firebase emulators required. Normal runs use a fixed response and never contact Commons. */
@RunWith(AndroidJUnit4::class)
class CommonsImageFirestoreTest {
  @get:Rule val authenticatedUser = AuthenticatedUserRule()

  @Test
  fun commonsImageAndCreditsSurviveCreationAndFirestoreReread() = runBlocking {
    val client =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
              Response.Builder()
                  .request(chain.request())
                  .protocol(Protocol.HTTP_1_1)
                  .code(200)
                  .message("Controlled Commons response")
                  .body(COMMONS_RESPONSE.toResponseBody())
                  .build()
            }
            .build()
    try {
      val saved = createAndReload(CommonsFoodImageRepository(client))
      val image = checkNotNull(saved.image)
      assertEquals("by-sa", image.license)
      assertEquals("4.0", image.licenseVersion)
      assertEquals("Test photographer", image.author)
      assertEquals("https://creativecommons.org/licenses/by-sa/4.0/", image.licenseUrl)
    } finally {
      client.connectionPool.evictAll()
      client.dispatcher.executorService.shutdownNow()
    }
  }

  /** Opt-in manual smoke test: -Pandroid.testInstrumentationRunnerArguments.commonsLive=true. */
  @Test
  fun liveCommonsImageCanBeDecodedAndRereadWhenExplicitlyEnabled() = runBlocking {
    assumeTrue(InstrumentationRegistry.getArguments().getString("commonsLive") == "true")
    val saved = createAndReload(CommonsFoodImageRepository())
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val loader = ImageLoader(context)
    try {
      val decoded =
          withTimeout(20_000) {
            loader.execute(
                fridgeThumbnailRequest(context, 80).data(saved.image!!.reference).build())
          }
      assertTrue(
          "Thumbnail decode failed: ${(decoded as? ErrorResult)?.throwable}",
          decoded is SuccessResult)
    } finally {
      loader.shutdown()
    }
  }

  private suspend fun createAndReload(images: FoodImageRepository): Item {
    val firestore = FirebaseEmulator.firestore
    firestore.enableNetwork().await()
    val userId = checkNotNull(FirebaseEmulator.auth.uid)
    val householdId = HouseholdRepositoryFirestore(firestore).createHousehold("Home", userId).id
    val repository = emulatorItemRepository(firestore)
    val store = ViewModelStore()
    val lookupStarted = CompletableDeferred<Unit>()
    val releaseLookup = CompletableDeferred<Unit>()
    val gatedImages =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String): FoodImageSearchResult {
            lookupStarted.complete(Unit)
            releaseLookup.await()
            return images.searchByTitle(title)
          }
        }
    val vm =
        withContext(Dispatchers.Main) {
          FridgeViewModel(
                  repository,
                  RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
                  userId,
                  householdId,
                  FoodImageSelector(gatedImages),
                  BarcodeScanner { BarcodeScanResult.NotFound },
                  testProductCatalogRepository(),
                  expirationPreferences =
                      ExpirationPreferencesProvider(
                          FirebaseExpirationPreferencesRepository(FirebaseEmulator.firestore)),
                  fridgeType = FridgeType.SHARED,
                  memberNameRepository = testMemberNameRepository(),
                  currentUserDisplayName = null,
                  pseudoRepository = testPseudoRepository(),
              )
              .also { store.put("commons", it) }
        }
    var id: String? = null
    try {
      withTimeout(10_000) { vm.uiState.first { !it.isLoading } }
      withContext(Dispatchers.Main) {
        vm.openAddItemDialog(AddItemMethod.MANUAL)
        vm.updateName("tacos")
        vm.updateQuantity("3")
        vm.updateCategory(ItemCategory.OTHER)
        vm.saveItem()
      }
      val state =
          withTimeout(15_000) {
            vm.uiState.first {
              !it.isAddItemDialogOpen &&
                  !it.isSaving &&
                  it.items.any { item -> item.name == "tacos" }
            }
          }
      assertFalse(state.loadFailed)
      val placeholder = state.items.single { it.name == "tacos" }
      id = placeholder.id
      assertNull("Creation must finish before the lookup is released", placeholder.image)
      withTimeout(10_000) { lookupStarted.await() }
      val document = firestore.collection(FirestoreCollections.ITEMS).document(placeholder.id)
      assertEquals(
          placeholder.withoutAttribution(),
          document.get(Source.SERVER).await().toItemOrNull().withoutAttribution())

      releaseLookup.complete(Unit)
      val enriched =
          withTimeout(80_000) {
            vm.uiState.first { state ->
              state.items.any { it.id == placeholder.id && it.image != null }
            }
          }
      val saved = enriched.items.single { it.id == placeholder.id }
      assertNotNull("Commons must return an image in this test", saved.image)
      val image = checkNotNull(saved.image)
      assertEquals("Wikimedia Commons", image.sourceName)
      assertTrue(image.reference.startsWith("https://"))
      assertNotNull(image.licenseUrl)
      assertEquals(3, saved.quantity)
      assertEquals(ItemCategory.OTHER, saved.category)
      assertEquals(userId, saved.ownerId)
      assertEquals(
          placeholder.copy(image = saved.image).withoutAttribution(), saved.withoutAttribution())
      assertFalse(enriched.isAddItemDialogOpen)
      assertNull(enriched.formError)

      assertEquals(
          saved.withoutAttribution(),
          document.get(Source.SERVER).await().toItemOrNull().withoutAttribution())
      withContext(Dispatchers.Main) { store.clear() }
      val reloaded =
          withTimeout(10_000) {
            emulatorItemRepository(firestore)
                .getFridgeItems(householdId, userId)
                .first { items -> items.any { it.id == saved.id } }
                .single { it.id == saved.id }
          }
      assertEquals(saved, reloaded)
      return reloaded
    } finally {
      releaseLookup.cancel()
      withContext(Dispatchers.Main) { store.clear() }
      id?.let { firestore.collection(FirestoreCollections.ITEMS).document(it).delete().await() }
    }
  }

  private companion object {
    const val COMMONS_RESPONSE =
        """{
      "batchcomplete":true,
      "query":{"pages":[{
        "title":"File:Tacos.jpg","index":1,
        "imageinfo":[{
          "thumburl":"https://images.example.org/tacos.jpg",
          "mime":"image/jpeg",
          "descriptionurl":"https://commons.wikimedia.org/wiki/File:Tacos.jpg",
          "extmetadata":{
            "Artist":{"value":"Test photographer"},
            "ObjectName":{"value":"Tacos"},
            "LicenseShortName":{"value":"CC BY-SA 4.0"},
            "LicenseUrl":{"value":"https://creativecommons.org/licenses/by-sa/4.0/"}
          }
        }]
      }]}
    }"""
  }
}
