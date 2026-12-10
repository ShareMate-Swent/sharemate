// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.GroceryScanFixtures
import com.android.sharemate.R
import com.android.sharemate.ReceiptToFridgeTestActivity
import com.android.sharemate.ShareMateApplication
import com.android.sharemate.model.auth.FirebaseAuthRepository
import com.android.sharemate.model.auth.FirestorePseudoRepository
import com.android.sharemate.model.barcode.MlKitBarcodeScanner
import com.android.sharemate.model.finance.BalanceCalculator
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.FirebaseExpenseSubmissionRepository
import com.android.sharemate.model.finance.FirestoreHouseholdFinanceRepository
import com.android.sharemate.model.finance.FirestoreSettlementRepository
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.image.AndroidTemporaryPhotoStore
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.ExpenseProgress
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptLine
import com.android.sharemate.model.receipt.ReceiptParser
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.resources.C
import com.android.sharemate.ui.finance.BalancesRoute
import com.android.sharemate.ui.finance.BalancesTestTags
import com.android.sharemate.ui.finance.formatSignedFinanceAmount
import com.android.sharemate.ui.fridge.FridgeScreen
import com.android.sharemate.ui.fridge.FridgeUiState
import com.android.sharemate.ui.fridge.FridgeViewModel
import com.android.sharemate.ui.fridge.testMemberNameRepository
import com.android.sharemate.ui.fridge.testPseudoRepository
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.StagedItemEditTestTags
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptToFridgeE2ETest {
  @get:Rule val compose = createAndroidComposeRule<ReceiptToFridgeTestActivity>()
  private val models = ViewModelStore()

  @Before
  fun setUp() {
    FirebaseStorage.getInstance().useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.STORAGE_PORT)
    FirebaseEmulator.clear()
  }

  @After
  fun tearDown() {
    compose.runOnIdle { models.clear() }
    FirebaseEmulator.clear()
  }

  @Test
  fun barcodeAndReviewedReceiptItemsAppearInAnotherMembersFridgeExactlyOnce() {
    saveReceipt(
        sharedReceiptReader(),
        writePhoto = ::writeTinyPng,
        verifyDraft = { rows ->
          assertEquals(
              listOf(MILK_NAME to MILK_QUANTITY, BREAD_NAME to BREAD_QUANTITY),
              rows.map { it.name to it.quantity })
          assertEquals(listOf(MILK_TOTAL_CENTS, BREAD_TOTAL_CENTS), rows.map { it.priceCents })
        },
        editReview = {
          compose.onNodeWithTag(StagingTestTags.item("0")).performClick()
          compose.onNodeWithTag(StagedItemEditTestTags.NAME).performTextReplacement(OAT_MILK_NAME)
          compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
          // Rows are deleted from their "Edit item" dialog.
          compose.onNodeWithTag(StagingTestTags.item("1")).performScrollTo().performClick()
          compose.onNodeWithTag(StagedItemEditTestTags.DELETE).performClick()
          compose.onNodeWithTag(StagingTestTags.ADD).performClick()
          compose.onNodeWithTag(StagedItemEditTestTags.NAME).performTextReplacement(COFFEE_NAME)
          compose.onNodeWithTag(StagedItemEditTestTags.SAVE).assertIsNotEnabled()
          compose
              .onNodeWithTag(StagedItemEditTestTags.PRICE)
              .performTextReplacement(amountInput(COFFEE_TOTAL_CENTS))
          compose.onNodeWithTag(StagedItemEditTestTags.SAVE).assertIsEnabled().performClick()
          compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertDoesNotExist()
        },
        verifySavedRows = { rows ->
          assertEquals(
              listOf(OAT_MILK_NAME to MILK_QUANTITY, COFFEE_NAME to BREAD_QUANTITY),
              rows.map { it.name to it.quantity })
          assertEquals(listOf(MILK_TOTAL_CENTS, COFFEE_TOTAL_CENTS), rows.map { it.priceCents })
        })
  }

  /** A reviewed shared receipt updates inventory and both members' debt after a partial payment. */
  @Test
  fun reviewedSharedReceiptAndPartialRepaymentUpdateBothBalances() {
    saveReceipt(
        sharedReceiptReader(),
        writePhoto = ::writeTinyPng,
        verifyDraft = { rows ->
          assertEquals(listOf(MILK_TOTAL_CENTS, BREAD_TOTAL_CENTS), rows.map { it.priceCents })
        },
        editReview = {
          // Bread enters the fridge but remains a personal cost on this shared receipt.
          compose.onNodeWithTag(StagingTestTags.costSharing("1")).performScrollTo().performClick()
        },
        verifySavedRows = { rows ->
          assertEquals(listOf(true, false), rows.map { it.includedInExpense })
        },
        financialPurchase = true)
  }

  private fun saveReceipt(
      reader: ReceiptReader,
      writePhoto: (File) -> Unit,
      verifyDraft: (List<StagedItem>) -> Unit,
      editReview: () -> Unit,
      verifySavedRows: (List<StagedItem>) -> Unit,
      financialPurchase: Boolean = false,
  ) {
    val firestore = FirebaseEmulator.firestore
    val ownerId = FirebaseEmulator.signInAs("receipt-owner")
    val household = runBlocking {
      HouseholdRepositoryFirestore(firestore).createHousehold("Receipt household", ownerId)
    }
    val member = FirebaseEmulator.newSignedInApp("receipt-member-${UUID.randomUUID()}")
    val screen = mutableStateOf(Screen.OWNER_FRIDGE)
    try {
      InstrumentationRegistry.getInstrumentation().waitForIdleSync()
      runBlocking {
        HouseholdRepositoryFirestore(member.firestore)
            .joinHousehold(household.inviteCode, member.uid)
      }
      val memberItems =
          emulatorItemRepository(member.firestore).getFridgeItems(household.id, member.uid)
      val context = compose.activity
      val ownerFridge = createOwnerFridge(ownerId, household.id)
      val store = AndroidInventorySubmissionStore(context)
      val photo = PhotoPickerViewModel(AndroidTemporaryPhotoStore(context), SavedStateHandle())
      val ownerItems = emulatorItemRepository(firestore)
      val expenseRepository: ExpenseSubmissionRepository =
          if (financialPurchase) {
            val functions =
                FirebaseFunctions.getInstance(FirebaseExpenseSubmissionRepository.REGION)
            functions.useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.FUNCTIONS_PORT)
            FirebaseExpenseSubmissionRepository.forReceipts(
                firestore, FirebaseEmulator.auth, functions)
          } else UnusedReceiptExpenses
      val memberLedger =
          FirestoreHouseholdFinanceRepository(
              member.firestore, FirestoreSettlementRepository(member.firestore))
      val ownerLedger =
          FirestoreHouseholdFinanceRepository(firestore, FirestoreSettlementRepository(firestore))
      val members = household.copy(memberIds = listOf(ownerId, member.uid))
      val profiles =
          object : UserProfileRepository {
            override suspend fun savePublicProfile(profile: UserProfile) = error("unused")

            override fun observeMembers(householdId: String) =
                flowOf(
                    listOf(UserProfile(ownerId, OWNER_NAME), UserProfile(member.uid, MEMBER_NAME)))
          }
      val history =
          ReceiptHistoryViewModel(
              ownerItems,
              store,
              AndroidReceiptPhotoStore(context),
              ownerId,
              household.id,
              expenses = expenseRepository,
              synchronization =
                  ReceiptHistorySync(store, UnusedReceiptCloud, ownerId, household.id),
              now = System::currentTimeMillis)
      compose.runOnIdle {
        models.put("ownerFridge", ownerFridge)
        models.put("photo", photo)
        models.put("history", history)
      }
      // The only receipt of this new household: the draft of the scan, then its saved version.
      fun scanned() = history.receipts.value.singleOrNull()
      compose.setContent {
        MaterialTheme {
          when (screen.value) {
            Screen.OWNER_FRIDGE -> FridgeScreen(ownerFridge)
            Screen.RECEIPTS ->
                ReceiptHistoryFlow(
                    photo,
                    reader,
                    history,
                    sharedHousehold = true,
                    showBalances = financialPurchase,
                    onOpenBalances = {},
                    onPurchase = null,
                    itemRepository = ownerItems,
                    expenseRepository = expenseRepository.takeIf { financialPurchase },
                    userId = ownerId,
                    householdId = household.id,
                    expenseRecordings =
                        (context.application as ShareMateApplication).expenseRecordings,
                    purchaseReview =
                        if (financialPurchase)
                            PurchaseReview(
                                members = mapOf(ownerId to OWNER_NAME, member.uid to MEMBER_NAME),
                                paidBy = ownerId,
                                currentUserId = ownerId)
                        else null)
            Screen.MEMBER_FRIDGE -> {
              val items by memberItems.collectAsState(emptyList())
              FridgeScreen(
                  FridgeUiState(FridgeType.SHARED, items),
                  expiryStatuses = emptyMap(),
                  onBarcodeDetected = {})
            }
            Screen.MEMBER_BALANCES ->
                BalancesRoute(
                    memberLedger,
                    HouseholdRepositoryFirestore(member.firestore),
                    FirebaseAuthRepository(
                        FirebaseAuth.getInstance(member.app),
                        FirestorePseudoRepository(member.firestore)),
                    members,
                    member.uid,
                    profiles,
                    {})
            Screen.OWNER_BALANCES ->
                BalancesRoute(
                    ownerLedger,
                    HouseholdRepositoryFirestore(firestore),
                    FirebaseAuthRepository(
                        FirebaseEmulator.auth, FirestorePseudoRepository(firestore)),
                    members,
                    ownerId,
                    profiles,
                    {})
          }
        }
      }
      if (!financialPurchase)
          GroceryScanFixtures(context).use { addSharedBarcodeItem(it.barcode(), ownerFridge) }
      compose.runOnIdle { screen.value = Screen.RECEIPTS }
      compose.onNodeWithText(context.getString(R.string.scan_receipt)).performClick()
      compose.runOnIdle {
        photo.capture { uri ->
          withContext(Dispatchers.IO) { writePhoto(File(checkNotNull(Uri.parse(uri).path))) }
        }
      }
      compose.waitUntil(TIMEOUT) {
        photo.state.value.selection?.uri != null && !photo.state.value.busy
      }
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      compose.waitUntil(TIMEOUT) { scanned()?.submission?.draft == true }
      verifyDraft(checkNotNull(scanned()).submission.items)
      editReview()
      compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsEnabled().performClick()
      if (financialPurchase) {
        compose.onNodeWithTag(StagingTestTags.participant(ownerId)).performScrollTo().performClick()
        compose
            .onNodeWithTag(StagingTestTags.participant(member.uid))
            .performScrollTo()
            .performClick()
        compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsEnabled().performClick()
      }
      if (financialPurchase) {
        // The review leaves while the process-owned recording continues; this fixture has no
        // cloud history observer, so refresh after the journal reaches its confirmed state.
        val receiptId = checkNotNull(scanned()).submission.id
        compose.waitUntil(TIMEOUT) {
          runBlocking {
            store.loadById(ownerId, household.id, receiptId)?.expenseProgress ==
                ExpenseProgress.CONFIRMED
          }
        }
        history.reload()
      }
      compose.waitUntil(TIMEOUT) { scanned()?.phase == InventorySavePhase.CONFIRMED }
      // Saving goes back to the receipt history.
      compose.onNodeWithText(context.getString(R.string.scan_receipt)).assertIsDisplayed()

      val saved = checkNotNull(scanned()).submission
      assertFalse(saved.draft)
      val savedRows = saved.items
      verifySavedRows(savedRows)
      val expected =
          savedRows.map { it.name to it.quantity } +
              if (financialPurchase) emptyList() else listOf(OLIVE_OIL_NAME to 1)
      val visible = runBlocking {
        withTimeout(TIMEOUT) { memberItems.first { it.size >= expected.size } }
      }
      assertEquals(expected.size, visible.size)
      assertTrue(
          "Fridge did not receive the barcode product and reviewed receipt rows",
          expected.groupingBy { it }.eachCount() ==
              visible.groupingBy { it.name to it.quantity }.eachCount())
      assertTrue(visible.all { it.ownerId == ownerId && it.sharing == ItemSharing.SHARED })

      compose.runOnIdle { screen.value = Screen.MEMBER_FRIDGE }
      compose.waitUntil(TIMEOUT) {
        compose.onAllNodes(hasTestTag(C.Tag.fridge_item_list)).fetchSemanticsNodes().isNotEmpty()
      }
      for (name in expected.map { it.first }.distinct()) {
        compose.onNodeWithTag(C.Tag.fridge_item_list).performScrollToNode(hasText(name))
        compose.onNodeWithText(name).assertIsDisplayed()
      }
      if (financialPurchase) {
        val before = runBlocking {
          withTimeout(TIMEOUT) {
            memberLedger.observeHouseholdFinances(household.id).first {
              it.isSynced && it.expenses.size == 1
            }
          }
        }
        assertEquals(saved.id, before.expenses.single().id)
        assertEquals(MILK_TOTAL_CENTS, before.expenses.single().totalAmountCents)
        assertEquals(
            -MEMBER_SHARE_CENTS,
            BalanceCalculator.calculate(before, listOf(ownerId, member.uid))
                .netBalancesCents[member.uid])
        compose.runOnIdle { screen.value = Screen.MEMBER_BALANCES }
        waitForBalance(-MEMBER_SHARE_CENTS)
        compose.onNodeWithText(context.getString(R.string.settlement_action)).performClick()
        compose
            .onNodeWithTag(BalancesTestTags.SETTLEMENT_AMOUNT)
            .performTextReplacement(amountInput(REPAYMENT_CENTS))
        compose.onNodeWithTag(BalancesTestTags.SETTLEMENT_CONFIRM).performClick()
        waitForBalance(-REMAINING_CENTS)
        val after = runBlocking {
          withTimeout(TIMEOUT) {
            memberLedger.observeHouseholdFinances(household.id).first {
              it.isSynced && it.settlements.size == 1
            }
          }
        }
        assertEquals(REPAYMENT_CENTS, after.settlements.single().amountCents)
        assertEquals(1, after.expenses.size)
        assertEquals(
            -REMAINING_CENTS,
            BalanceCalculator.calculate(after, listOf(ownerId, member.uid))
                .netBalancesCents[member.uid])
        compose.runOnIdle { screen.value = Screen.OWNER_BALANCES }
        waitForBalance(REMAINING_CENTS)
        compose.runOnIdle { screen.value = Screen.RECEIPTS }
        compose.waitForIdle()
        assertEquals(saved.id, history.receipts.value.single().submission.id)
        val reread = runBlocking {
          withTimeout(TIMEOUT) {
            ownerLedger.observeHouseholdFinances(household.id).first { it.isSynced }
          }
        }
        assertEquals(saved.id, reread.expenses.single().id)
        assertEquals(REPAYMENT_CENTS, reread.settlements.single().amountCents)
        assertEquals(
            -REMAINING_CENTS,
            BalanceCalculator.calculate(reread, listOf(ownerId, member.uid))
                .netBalancesCents[member.uid])
      }
    } finally {
      compose.runOnIdle { screen.value = Screen.OWNER_FRIDGE }
      compose.waitForIdle()
      compose.runOnIdle { compose.activity.viewModelStore.clear() }
      runBlocking { member.firestore.terminate().await() }
      member.app.delete()
    }
  }

  private fun createOwnerFridge(ownerId: String, householdId: String): FridgeViewModel {
    val firestore = FirebaseEmulator.firestore
    val productCatalog =
        object : ProductCatalogRepository {
          override suspend fun lookupByBarcode(barcode: String): ProductLookupResult =
              if (barcode == GroceryScanFixtures.OLIVE_OIL_EAN) {
                ProductLookupResult.Found(ProductDetails(barcode, OLIVE_OIL_NAME, null))
              } else ProductLookupResult.NotFound
        }
    val images =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    return FridgeViewModel(
        itemRepository = emulatorItemRepository(firestore),
        refusalExplainer =
            RefusedWriteExplainer(emulatorItemRepository(firestore), REFUSAL_READ_TIMEOUT_MS),
        userId = ownerId,
        householdId = householdId,
        fridgeType = FridgeType.SHARED,
        foodImageSelector = FoodImageSelector(images),
        barcodeScanner = MlKitBarcodeScanner(compose.activity),
        productCatalogRepository = productCatalog,
        expirationPreferences =
            ExpirationPreferencesProvider(FirebaseExpirationPreferencesRepository(firestore)),
        pseudoRepository = testPseudoRepository(),
        memberNameRepository = testMemberNameRepository(),
        currentUserDisplayName = null)
  }

  private fun addSharedBarcodeItem(image: Uri, fridge: FridgeViewModel) {
    // The add button's barcode option: the camera opens first, the form fills in behind it.
    compose.runOnIdle { fridge.openAddItemDialog(AddItemMethod.BARCODE) }
    compose.runOnUiThread { compose.activity.galleryImage = image }
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performScrollTo().performClick()
    compose.waitUntil(TIMEOUT) {
      compose
          .onAllNodes(hasTestTag(PhotoPickerTestTags.CONFIRM) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
    compose.waitUntil(TIMEOUT) { fridge.uiState.value.itemName == OLIVE_OIL_NAME }
    compose.onNodeWithTag(C.Tag.fridge_share_switch).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    compose.waitUntil(TIMEOUT) {
      fridge.uiState.value.items.any { it.name == OLIVE_OIL_NAME && it.isShared }
    }
  }

  private enum class Screen {
    OWNER_FRIDGE,
    RECEIPTS,
    MEMBER_FRIDGE,
    MEMBER_BALANCES,
    OWNER_BALANCES,
  }

  private fun waitForBalance(cents: Long) {
    val amount =
        formatSignedFinanceAmount(cents, compose.activity.resources.configuration.locales[0])
    compose.waitUntil(TIMEOUT) {
      compose
          .onAllNodes(hasTestTag(BalancesTestTags.SUMMARY) and hasText(amount))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose.onNodeWithTag(BalancesTestTags.SUMMARY).assertTextEquals(amount)
  }

  private fun sharedReceiptReader() = ReceiptReader {
    ReceiptParser.parse(
        listOf(
            ReceiptLine("Article", 10, 10, 20),
            ReceiptLine("Quant.", 140, 10, 20),
            ReceiptLine("Prix", 200, 10, 20),
            ReceiptLine("Total", 340, 10, 20),
            ReceiptLine(MILK_NAME, 10, 30, 40),
            ReceiptLine(MILK_QUANTITY.toString(), 149, 30, 40),
            ReceiptLine(amountInput(MILK_UNIT_CENTS), 200, 30, 40),
            ReceiptLine(amountInput(MILK_TOTAL_CENTS), 340, 30, 40),
            ReceiptLine(BREAD_NAME, 10, 50, 60),
            ReceiptLine(BREAD_QUANTITY.toString(), 149, 50, 60),
            ReceiptLine(amountInput(BREAD_TOTAL_CENTS), 200, 50, 60),
            ReceiptLine(amountInput(BREAD_TOTAL_CENTS), 340, 50, 60),
            ReceiptLine(
                "Total CHF ${amountInput(MILK_TOTAL_CENTS + BREAD_TOTAL_CENTS)}", 10, 70, 80)))
  }

  private fun writeTinyPng(file: File) {
    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    try {
      file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } finally {
      bitmap.recycle()
    }
  }

  private fun amountInput(cents: Long) =
      "%d.%02d".format(Locale.ROOT, cents / CENTS_PER_UNIT, cents % CENTS_PER_UNIT)

  private companion object {
    const val TIMEOUT = 90_000L
    const val OLIVE_OIL_NAME = "Olive oil"
    const val MILK_NAME = "Milk"
    const val BREAD_NAME = "Bread"
    const val OAT_MILK_NAME = "Oat milk"
    const val COFFEE_NAME = "Coffee"
    const val OWNER_NAME = "Alice"
    const val MEMBER_NAME = "Bob"
    const val CENTS_PER_UNIT = 100L
    const val MILK_TOTAL_CENTS = 480L
    const val BREAD_TOTAL_CENTS = 310L
    const val COFFEE_TOTAL_CENTS = 460L
    const val REPAYMENT_CENTS = 100L
    const val MILK_QUANTITY = 2
    const val BREAD_QUANTITY = 1
    const val PARTICIPANT_COUNT = 2
    const val MILK_UNIT_CENTS = MILK_TOTAL_CENTS / MILK_QUANTITY
    const val MEMBER_SHARE_CENTS = MILK_TOTAL_CENTS / PARTICIPANT_COUNT
    const val REMAINING_CENTS = MEMBER_SHARE_CENTS - REPAYMENT_CENTS
  }
}
