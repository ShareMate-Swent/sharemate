// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.android.sharemate.utils.signedInAttribution
import com.android.sharemate.utils.updateAttributed
import com.android.sharemate.utils.withoutAttribution
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real SDK persistence and rules tests; requires Auth and Firestore emulators from firebase.json.
 */
/** Author sent by the client that is signed out, so the rules, not the app, refuse its write. */
private const val SIGNED_OUT_AUTHOR = "signed-out-author"

@RunWith(AndroidJUnit4::class)
class FirebaseItemRepositoryEmulatorTest {
  private val firestore = FirebaseEmulator.firestore
  private val repository = emulatorItemRepository(firestore)
  private lateinit var owner: String
  private lateinit var homeId: String

  @Before
  fun setUp() {
    await(firestore.enableNetwork())
    FirebaseEmulator.clear()
    owner = FirebaseEmulator.signInAs("item-owner")
    // Every item belongs to a household, so the tests need one the owner is a member of.
    homeId = runBlocking {
      HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner).id
    }
  }

  @After
  fun tearDown() {
    await(firestore.enableNetwork())
    await(firestore.waitForPendingWrites())
    FirebaseEmulator.clear()
  }

  @Test
  fun anItemAddedOfflineAppearsAtOnceAndIsSentOnceOnReconnection() = runBlocking {
    await(firestore.disableNetwork())
    try {
      val add =
          repository.addItem(Item(name = "Bread", ownerId = owner, householdId = homeId))
              as ItemAdd.Queued
      assertFalse(add.confirmation.isCompleted)
      val local =
          withTimeout(10_000) {
            repository.getFridgeItems(homeId, owner).first { items ->
              items.any { it.id == add.itemId }
            }
          }
      assertEquals("Bread", local.single { it.id == add.itemId }.name)

      await(firestore.enableNetwork())
      confirm(add.asWrite())

      assertEquals(
          listOf(add.itemId), repository.getFridgeItemsFromServer(homeId, owner).map { it.id })
    } finally {
      await(firestore.enableNetwork())
    }
  }

  @Test
  fun anItemRefusedByTheRulesAfterReconnectionDisappearsFromTheObservedList() =
      runBlocking<Unit> {
        val privateHome =
            HouseholdRepositoryFirestore(firestore)
                .createHousehold("Private", owner, FridgeType.PRIVATE)
        await(firestore.disableNetwork())
        try {
          // Valid locally, but the server refuses a shared item in a private fridge.
          val add =
              repository.addItem(
                  Item(
                      name = "Cheese",
                      ownerId = owner,
                      householdId = privateHome.id,
                      sharing = ItemSharing.SHARED)) as ItemAdd.Queued
          withTimeout(10_000) {
            repository.getFridgeItems(privateHome.id, owner).first { items ->
              items.any { it.id == add.itemId }
            }
          }

          await(firestore.enableNetwork())
          assertWriteDenied(add.asWrite())

          withTimeout(10_000) {
            repository.getFridgeItems(privateHome.id, owner).first { items ->
              items.none { it.id == add.itemId }
            }
          }
        } finally {
          await(firestore.enableNetwork())
        }
      }

  @Test
  fun serverInventoryReadRequiresNetworkEvenWithWarmCache() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Rice", ownerId = owner, householdId = homeId)))
    assertEquals(listOf(id), repository.getFridgeItemsFromServer(homeId, owner).map { it.id })
    await(firestore.disableNetwork())
    try {
      assertTrue(
          await(firestore.collection(FirestoreCollections.ITEMS).get(Source.CACHE))
              .documents
              .isNotEmpty())
      try {
        repository.getFridgeItemsFromServer(homeId, owner)
        fail("A warm cache must not satisfy a server-only read")
      } catch (failure: FirebaseFirestoreException) {
        assertEquals(FirebaseFirestoreException.Code.UNAVAILABLE, failure.code)
      }
    } finally {
      await(firestore.enableNetwork())
    }
  }

  @Test
  fun imageAttachmentPreservesAllOtherFieldsAndRoundTripsCredits() = runBlocking {
    val household = HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner)
    val original =
        Item(
            name = "Milk",
            ownerId = owner,
            householdId = household.id,
            category = ItemCategory.DAIRY,
            expirationDate = Date(1_800_000_000_000),
            quantity = 4,
            status = ItemStatus.EATEN)
    val id = idOf(repository.addItem(original))
    val doc = document(id)
    await(doc.updateAttributed("extraMetadata", mapOf("barcode" to "12345678")))
    val before = await(doc.get(Source.SERVER)).data!!

    assertEquals(
        ItemImageUpdateResult.Updated, repository.updateItemImageIfAbsent(id, "Milk", lookupImage))

    val after = await(doc.get(Source.SERVER))
    assertEquals(before - "image", after.data!! - "image")
    assertEquals(
        original.copy(id = id, image = lookupImage), after.toItemOrNull().withoutAttribution())
  }

  @Test
  fun imageAttachmentIgnoresRenamedAndAlreadyIllustratedItems() = runBlocking {
    val personal = ItemImage(reference = "content://personal")
    for (original in
        listOf(
            Item(name = "Oat milk", ownerId = owner, householdId = homeId),
            Item(name = "Milk", ownerId = owner, image = personal, householdId = homeId),
            Item(name = "Milk", ownerId = owner, image = lookupImage, householdId = homeId))) {
      val id = idOf(repository.addItem(original))
      val before = await(document(id).get(Source.SERVER)).data
      assertEquals(
          ItemImageUpdateResult.Ignored,
          repository.updateItemImageIfAbsent(id, "Milk", lookupImage.copy(reference = "new")))
      assertEquals(before, await(document(id).get(Source.SERVER)).data)
    }
  }

  @Test
  fun personalPhotoAttachmentWithoutNameReachesItemRenamedAfterAdd() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed("Oat milk"))))
    val photo = ItemImage(reference = "itemPhotos/$id/00000000-0000-0000-0000-000000000001")

    assertEquals(ItemImageUpdateResult.Updated, repository.updateItemImageIfAbsent(id, null, photo))

    val stored = await(document(id).get(Source.SERVER)).toItemOrNull()
    assertEquals("Oat milk", stored?.name)
    assertEquals(photo, stored?.image)
  }

  @Test
  fun attachmentWithoutNameIgnoresDeletedAndIllustratedItems() = runBlocking {
    val illustrated =
        idOf(
            repository.addItem(
                Item(name = "Milk", ownerId = owner, image = lookupImage, householdId = homeId)))
    val deleted =
        idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    confirm(repository.deleteItemQueued(deleted))
    val photo = ItemImage(reference = "itemPhotos/x/00000000-0000-0000-0000-000000000001")

    for (id in listOf(illustrated, deleted)) {
      assertEquals(
          ItemImageUpdateResult.Ignored, repository.updateItemImageIfAbsent(id, null, photo))
    }
    assertEquals(lookupImage, await(document(illustrated).get(Source.SERVER)).toItemOrNull()?.image)
    assertFalse(await(document(deleted).get(Source.SERVER)).exists())
  }

  @Test
  fun imageAttachmentIgnoresDeletedItemWithoutRecreatingIt() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    confirm(repository.deleteItemQueued(id))
    assertEquals(
        ItemImageUpdateResult.Ignored, repository.updateItemImageIfAbsent(id, "Milk", lookupImage))
    assertFalse(await(document(id).get(Source.SERVER)).exists())
  }

  @Test
  fun imageWriteDeniedByRulesReturnsErrorAndPreservesDocument() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    // Simulate invalid stored data: reading is allowed, but any update fails validation.
    val fields = JSONObject().put("quantity", field("integerValue", "0"))
    assertEquals(
        200,
        adminRequest(
                id,
                "PATCH",
                JSONObject().put("fields", fields).toString(),
                "?updateMask.fieldPaths=quantity")
            .first)
    val before = await(document(id).get(Source.SERVER)).data
    val result = repository.updateItemImageIfAbsent(id, "Milk", lookupImage)
    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        ((result as ItemImageUpdateResult.Error).cause as FirebaseFirestoreException).code)
    assertEquals(before, await(document(id).get(Source.SERVER)).data)
  }

  @Test
  fun competingImageAttachmentsHaveExactlyOneWinner() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    val images = listOf(lookupImage, lookupImage.copy(reference = "https://example.org/other.jpg"))
    val results =
        images
            .map { image -> async { repository.updateItemImageIfAbsent(id, "Milk", image) } }
            .awaitAll()
    assertEquals(1, results.count { it == ItemImageUpdateResult.Updated })
    assertEquals(1, results.count { it == ItemImageUpdateResult.Ignored })
    assertEquals(
        images[results.indexOf(ItemImageUpdateResult.Updated)],
        await(document(id).get(Source.SERVER)).toItemOrNull()?.image)
  }

  private val lookupImage =
      ItemImage(
          origin = ItemImageOrigin.REMOTE_IMAGE,
          reference = "https://images.example.org/milk.jpg",
          author = "Jane Doe",
          sourceName = "Photo library",
          sourceUrl = "https://example.org/photos/42",
          title = "Fresh milk",
          license = "by",
          licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
          licenseVersion = "4.0",
          authorUrl = "https://example.org/jane")

  @Test
  fun roundTripPartialEditStatusesAndDeletion() = runBlocking {
    val original =
        Item(
            name = "Milk",
            ownerId = owner,
            category = ItemCategory.DAIRY,
            expirationDate = Date(1_800_000_000_000),
            quantity = 3,
            householdId = homeId)
    val id = idOf(repository.addItem(original))
    val doc = document(id)
    assertEquals(
        original.copy(id = id), await(doc.get(Source.SERVER)).toItemOrNull().withoutAttribution())
    // Metadata belongs to other features and must survive ordinary item edits.
    adminPatch(id, JSONObject().put("imageUrl", field("stringValue", "https://example.org/milk")))
    await(doc.updateAttributed("imageUrl", "https://example.org/milk"))
    confirm(repository.updateItem(id, fullItemEdit(" Oat milk ", 2, null, null)))
    val edited =
        original.copy(
            id = id, name = "Oat milk", quantity = 2, category = null, expirationDate = null)
    val snapshot = await(doc.get(Source.SERVER))
    assertEquals(edited, snapshot.toItemOrNull().withoutAttribution())
    assertEquals("https://example.org/milk", snapshot.getString("imageUrl"))
    assertEquals(owner, snapshot.getString("ownerId"))
    assertEquals(homeId, snapshot.getString("householdId"))
    val newExpiry = Date(1_900_000_000_000)
    confirm(repository.updateItem(id, fullItemEdit("Oat milk", 2, ItemCategory.DAIRY, newExpiry)))
    val dated = edited.copy(category = ItemCategory.DAIRY, expirationDate = newExpiry)
    val datedSnapshot = await(doc.get(Source.SERVER))
    assertEquals(dated, datedSnapshot.toItemOrNull().withoutAttribution())
    assertEquals("https://example.org/milk", datedSnapshot.getString("imageUrl"))
    confirm(repository.setItemStatus(id, ItemStatus.EATEN))
    val eaten = await(doc.get(Source.SERVER)).toItemOrNull()
    assertNotNull(eaten?.statusChangedAt)
    assertEquals(
        dated.copy(status = ItemStatus.EATEN),
        eaten?.copy(statusChangedAt = null).withoutAttribution())
    val read =
        withTimeout(10_000) {
          repository.getFridgeItems(homeId, owner).first { items ->
            items.any { it.id == id && it.status == ItemStatus.EATEN }
          }
        }
    assertEquals(ItemStatus.EATEN, read.single { it.id == id }.status)
    // The status is final: the rules refuse any later status write, and the item stays as it was.
    for (status in listOf(ItemStatus.EATEN, ItemStatus.DISCARDED, ItemStatus.ACTIVE)) {
      assertWriteDenied(repository.setItemStatus(id, status))
      assertEquals(eaten, await(doc.get(Source.SERVER)).toItemOrNull())
    }
    confirm(repository.deleteItemQueued(id))
    assertEquals(404, adminRequest(id).first)
    confirm(repository.deleteItemQueued(id))
  }

  @Test
  fun anEditKeepsAnotherMembersChangeToAFieldItDidNotTouch() = runBlocking {
    val id =
        idOf(
            repository.addItem(
                Item(name = "Milk", ownerId = owner, householdId = homeId, quantity = 3)))
    val doc = document(id)
    // Another member changed the quantity after this edit's form opened.
    adminPatch(id, JSONObject().put("quantity", field("integerValue", "8")))

    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed("Oat milk"))))

    val stored = await(doc.get(Source.SERVER))
    assertEquals("Oat milk", stored.getString("name"))
    assertEquals(8L, stored.getLong("quantity"))
  }

  @Test
  fun twoEditsOfTheSameFieldKeepTheLastArrival() = runBlocking {
    val id =
        idOf(
            repository.addItem(
                Item(name = "Milk", ownerId = owner, householdId = homeId, quantity = 3)))
    val doc = document(id)
    adminPatch(id, JSONObject().put("quantity", field("integerValue", "8")))

    confirm(repository.updateItem(id, ItemEdit(quantity = FieldEdit.Changed(5))))

    assertEquals(5L, await(doc.get(Source.SERVER)).getLong("quantity"))
  }

  @Test
  fun oldFreeTextCategoryIsReadAsItsCategoryAndKeptByEditsThatLeaveIt() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Apple", ownerId = owner, householdId = homeId)))
    val doc = document(id)
    // Written as the app did before the fixed list, bypassing the rules.
    adminPatch(id, JSONObject().put("category", field("stringValue", "fruta")))
    assertEquals(ItemCategory.FRUITS, await(doc.get(Source.SERVER)).toItemOrNull()?.category)

    confirm(repository.updateItem(id, ItemEdit(name = FieldEdit.Changed("Green apple"))))
    val kept = await(doc.get(Source.SERVER))
    assertEquals("Green apple", kept.getString("name"))
    assertEquals("fruta", kept.getString("category"))

    confirm(repository.updateItem(id, fullItemEdit("Green apple", 1, ItemCategory.OTHER, null)))
    assertEquals("OTHER", await(doc.get(Source.SERVER)).getString("category"))
  }

  @Test
  fun invalidQuantitiesStatusesAndOwnershipTransfersAreDeniedByRules() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Apple", ownerId = owner, householdId = homeId)))
    val doc = document(id)
    for (quantity in listOf(0, -1, 1.5, "2", 2_147_483_648L)) {
      assertDenied(doc.updateAttributed("quantity", quantity))
    }
    for (status in listOf("UNKNOWN", "eaten", 4, null)) {
      assertDenied(doc.updateAttributed("status", status))
    }
    assertDenied(doc.updateAttributed("ownerId", "another-user"))
    assertDenied(doc.updateAttributed("householdId", "another-household"))
    assertDenied(doc.updateAttributed("name", ""))
    assertTrue(
        repository.updateItem(id, fullItemEdit("Apple", 0, null, null)) is ItemWrite.Rejected)
    // Refused before submission, so the rules are never asked.
    assertTrue(
        repository.addItem(
            Item(name = "Apple", ownerId = owner, quantity = 0, householdId = homeId))
            is ItemAdd.Rejected)
    assertDenied(
        document("invalid")
            .set(
                newItemData(
                    Item(name = "Apple", ownerId = owner, quantity = -1, householdId = homeId),
                    owner)))
    assertEquals(1, await(doc.get(Source.SERVER)).toItemOrNull()?.quantity)
    assertEquals(ItemStatus.ACTIVE, await(doc.get(Source.SERVER)).toItemOrNull()?.status)
  }

  @Test
  fun personalAndSharedItemsAreSeparatedBetweenOwnerMembersOutsidersAndSignedOutUsers() =
      runBlocking {
        val householdRepository = HouseholdRepositoryFirestore(firestore)
        val household = householdRepository.createHousehold("Home", owner)
        val personalId =
            idOf(
                repository.addItem(
                    Item(name = "Personal", ownerId = owner, householdId = household.id)))
        val sharedId =
            idOf(
                repository.addItem(
                    Item(
                        name = "Shared",
                        ownerId = owner,
                        householdId = household.id,
                        sharing = ItemSharing.SHARED)))
        assertEquals(
            setOf(personalId, sharedId),
            withTimeout(10_000) {
              repository
                  .getFridgeItems(household.id, owner)
                  .first { it.size == 2 }
                  .map(Item::id)
                  .toSet()
            })
        val member = FirebaseEmulator.signInAs("item-member")
        householdRepository.joinHousehold(household.inviteCode, member)
        confirm(
            repository.updateItem(
                sharedId, fullItemEdit("Member edit", 2, ItemCategory.PANTRY, null)))
        assertEquals(owner, await(document(sharedId).get(Source.SERVER)).getString("ownerId"))
        assertEquals(
            household.id, await(document(sharedId).get(Source.SERVER)).getString("householdId"))
        // A member sees the shared items, never the personal ones of someone else.
        assertEquals(
            listOf(sharedId),
            withTimeout(10_000) {
              repository
                  .getFridgeItems(household.id, member)
                  .first { it.isNotEmpty() }
                  .map(Item::id)
            })
        assertDenied(document(personalId).get(Source.SERVER))
        assertWriteDenied(repository.updateItem(personalId, fullItemEdit("Stolen", 1, null, null)))
        assertWriteDenied(repository.deleteItemQueued(personalId))
        assertDenied(document(sharedId).updateAttributed("ownerId", member))
        assertDenied(document(sharedId).updateAttributed("householdId", null))
        confirm(repository.setItemStatus(sharedId, ItemStatus.EATEN))
        FirebaseEmulator.signInAs("item-outsider")
        assertDenied(document(sharedId).get(Source.SERVER))
        assertWriteDenied(repository.setItemStatus(sharedId, ItemStatus.DISCARDED))
        assertWriteDenied(repository.deleteItemQueued(sharedId))
        assertAddDenied(
            repository.addItem(Item(name = "Forged", ownerId = owner, householdId = homeId)))
        assertAddDenied(
            repository.addItem(
                Item(
                    name = "Intrusion",
                    ownerId = FirebaseEmulator.auth.uid!!,
                    householdId = household.id)))
        FirebaseEmulator.signOut()
        assertDenied(document(personalId).get(Source.SERVER))
        assertWriteDenied(repository.setItemStatus(personalId, ItemStatus.EATEN))
        FirebaseEmulator.signInAs("item-member")
        confirm(repository.deleteItemQueued(sharedId))
        assertEquals(404, adminRequest(sharedId).first)
      }

  @Test
  fun itemWithoutAHouseholdIsInaccessibleEvenToItsOwner() = runBlocking {
    // Written by an administrator: the client can no longer create such an item.
    val id = UUID.randomUUID().toString()
    val fields =
        JSONObject()
            .put("name", field("stringValue", "Legacy"))
            .put("ownerId", field("stringValue", owner))
            .put("quantity", field("integerValue", "1"))
            .put("status", field("stringValue", "ACTIVE"))
            .put("sharing", field("stringValue", "PERSONAL"))
    assertEquals(
        200, adminRequest(id, "PATCH", JSONObject().put("fields", fields).toString()).first)

    assertDenied(document(id).get(Source.SERVER))
    assertWriteDenied(repository.updateItem(id, fullItemEdit("Renamed", 1, null, null)))
    assertWriteDenied(repository.setItemStatus(id, ItemStatus.EATEN))
    assertWriteDenied(repository.deleteItemQueued(id))
    // Nothing was changed, and the item was not deleted.
    val stored = JSONObject(adminRequest(id).second).getJSONObject("fields")
    assertEquals("Legacy", stored.getJSONObject("name").getString("stringValue"))
  }

  @Test
  fun privateFridgeOnlyHoldsPersonalItemsReadThroughGetFridgeItems() = runBlocking {
    val privateHome =
        HouseholdRepositoryFirestore(firestore)
            .createHousehold("Private", owner, FridgeType.PRIVATE)
    val personalId =
        idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = privateHome.id)))
    // The server refuses a shared item in a private fridge, so nothing is stored.
    assertAddDenied(
        repository.addItem(
            Item(
                name = "Cheese",
                ownerId = owner,
                householdId = privateHome.id,
                sharing = ItemSharing.SHARED)))
    assertEquals(
        listOf(personalId),
        withTimeout(10_000) {
          repository.getFridgeItems(privateHome.id, owner).first { it.isNotEmpty() }.map(Item::id)
        })
    assertWriteDenied(
        repository.updateItem(
            personalId, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))))
    assertEquals(
        ItemSharing.PERSONAL,
        await(document(personalId).get(Source.SERVER)).toItemOrNull()?.sharing)
  }

  @Test
  fun missingUpdateFailsWithoutCreatingADocument() = runBlocking {
    val id = UUID.randomUUID().toString()
    val result = confirmation(repository.updateItem(id, fullItemEdit("Missing", 1, null, null)))
    assertTrue(result.isFailure)
    assertEquals(404, adminRequest(id).first)
    confirm(repository.deleteItemQueued(id))
  }

  @Test
  fun offlineEditsAndStatusUpdateCacheThenSynchronize() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    await(document(id).get(Source.SERVER))
    await(firestore.disableNetwork())
    try {
      val edit =
          repository.updateItem(id, fullItemEdit("Offline milk", 5, ItemCategory.DAIRY, null))
              as ItemWrite.Queued
      val status = repository.setItemStatus(id, ItemStatus.EATEN) as ItemWrite.Queued
      val local =
          withTimeout(10_000) {
                repository.getFridgeItems(homeId, owner).first { items ->
                  items.any {
                    it.id == id && it.name == "Offline milk" && it.status == ItemStatus.EATEN
                  }
                }
              }
              .single { it.id == id }
      assertEquals(5, local.quantity)
      assertEquals(ItemCategory.DAIRY, local.category)
      assertTrue(await(document(id).get(Source.CACHE)).metadata.hasPendingWrites())
      assertFalse(edit.confirmation.isCompleted)
      assertFalse(status.confirmation.isCompleted)
      val server = JSONObject(adminRequest(id).second).getJSONObject("fields")
      assertEquals("Milk", server.getJSONObject("name").getString("stringValue"))
      assertEquals("ACTIVE", server.getJSONObject("status").getString("stringValue"))
      await(firestore.enableNetwork())
      confirm(edit)
      confirm(status)
      val synchronized = await(document(id).get(Source.SERVER))
      // The local marker is an estimate; the server sets the real one.
      assertNotNull(local.statusChangedAt)
      assertNotNull(synchronized.toItemOrNull()?.statusChangedAt)
      assertEquals(
          local.copy(statusChangedAt = null).withoutAttribution(),
          synchronized.toItemOrNull()?.copy(statusChangedAt = null).withoutAttribution())
      assertFalse(synchronized.metadata.hasPendingWrites())
    } finally {
      await(firestore.enableNetwork())
    }
  }

  @Test
  fun offlineDeletionRemovesCachedItemBeforeServerAcknowledgement() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    await(document(id).get(Source.SERVER))
    await(firestore.disableNetwork())
    try {
      val deletion = repository.deleteItemQueued(id) as ItemWrite.Queued
      assertFalse(await(document(id).get(Source.CACHE)).exists())
      assertTrue(
          withTimeout(10_000) { repository.getFridgeItems(homeId, owner).first { it.isEmpty() } }
              .isEmpty())
      assertFalse(deletion.confirmation.isCompleted)
      assertEquals(200, adminRequest(id).first)
      await(firestore.enableNetwork())
      confirm(deletion)
      assertEquals(404, adminRequest(id).first)
    } finally {
      await(firestore.enableNetwork())
    }
  }

  @Test
  fun offlineUnauthorizedWriteReportsServerRejectionAndRollsBack() = runBlocking {
    val id = idOf(repository.addItem(Item(name = "Milk", ownerId = owner, householdId = homeId)))
    await(document(id).get(Source.SERVER))
    FirebaseEmulator.signInAs("item-outsider")
    await(firestore.disableNetwork())
    try {
      val write = repository.setItemStatus(id, ItemStatus.DISCARDED) as ItemWrite.Queued
      val optimistic = await(document(id).get(Source.CACHE))
      assertEquals(ItemStatus.DISCARDED, optimistic.toItemOrNull()?.status)
      assertTrue(optimistic.metadata.hasPendingWrites())
      assertFalse(write.confirmation.isCompleted)
      await(firestore.enableNetwork())
      assertWriteDenied(write)
      val rolledBack = await(document(id).get(Source.CACHE))
      assertEquals(ItemStatus.ACTIVE, rolledBack.toItemOrNull()?.status)
      assertFalse(rolledBack.metadata.hasPendingWrites())
      FirebaseEmulator.signInAs("item-owner")
      assertEquals(ItemStatus.ACTIVE, await(document(id).get(Source.SERVER)).toItemOrNull()?.status)
    } finally {
      await(firestore.enableNetwork())
    }
  }

  @Test
  fun sharingRoundTripsAndTransitionsPreserveOwnerAndHousehold() = runBlocking {
    val household = HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner)
    for (sharing in ItemSharing.values()) {
      val original =
          Item(name = "Milk", ownerId = owner, householdId = household.id, sharing = sharing)
      val id = idOf(repository.addItem(original))
      val doc = document(id)
      val created = await(doc.get(Source.SERVER))
      assertEquals(sharing.name, created.getString("sharing"))
      assertFalse(created.contains("shared"))
      assertEquals(original.copy(id = id), created.toItemOrNull().withoutAttribution())
      for (next in listOf(ItemSharing.PERSONAL, ItemSharing.SHARED)) {
        await(doc.updateAttributed("shared", true))
        confirm(repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(next))))
        val transitioned = await(doc.get(Source.SERVER))
        assertFalse(transitioned.contains("shared"))
        assertEquals(
            original.copy(id = id, sharing = next),
            transitioned.toItemOrNull().withoutAttribution())
      }
      confirm(repository.updateItem(id, fullItemEdit("Updated", 2, null, null)))
      confirm(repository.setItemStatus(id, ItemStatus.EATEN))
      val updated = await(doc.get(Source.SERVER)).toItemOrNull()!!
      assertEquals(ItemSharing.SHARED, updated.sharing)
      assertEquals(owner, updated.ownerId)
      assertEquals(household.id, updated.householdId)
      confirm(repository.deleteItemQueued(id))
    }
  }

  @Test
  fun personalItemsAreHiddenFromMembersAndOnlyOwnerChangesSharing() = runBlocking {
    val households = HouseholdRepositoryFirestore(firestore)
    val home = households.createHousehold("Home", owner)
    val id =
        idOf(
            repository.addItem(
                Item(
                    name = "Milk",
                    ownerId = owner,
                    householdId = home.id,
                    sharing = ItemSharing.PERSONAL)))
    val member = FirebaseEmulator.signInAs("sharing-member")
    households.joinHousehold(home.inviteCode, member)
    // A personal item of someone else can be neither read nor changed by a member.
    assertDenied(document(id).get(Source.SERVER))
    assertWriteDenied(
        repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))))
    assertWriteDenied(repository.updateItem(id, fullItemEdit("Member edit", 2, null, null)))
    assertWriteDenied(repository.setItemStatus(id, ItemStatus.EATEN))
    assertWriteDenied(repository.deleteItemQueued(id))
    // Nothing happened to it: the item is still there, still personal.
    assertEquals(
        "PERSONAL",
        JSONObject(adminRequest(id).second)
            .getJSONObject("fields")
            .getJSONObject("sharing")
            .getString("stringValue"))

    // Once the owner shares it, the member sees and edits it, but still cannot change its sharing.
    FirebaseEmulator.signInAs("item-owner")
    confirm(repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))))
    FirebaseEmulator.signInAs("sharing-member")
    assertTrue(
        withTimeout(10_000) {
              repository.getFridgeItems(home.id, member).first { it.any { item -> item.id == id } }
            }
            .any { it.id == id })
    assertWriteDenied(
        repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
    val deniedSnapshot = await(document(id).get(Source.SERVER))
    assertEquals("SHARED", deniedSnapshot.getString("sharing"))
    assertEquals(owner, deniedSnapshot.getString("ownerId"))
    assertEquals(home.id, deniedSnapshot.getString("householdId"))
    assertDenied(
        document(id).updateAttributed("sharing", com.google.firebase.firestore.FieldValue.delete()))
    assertDenied(document(id).updateAttributed("ownerId", member))
    assertDenied(document(id).updateAttributed("householdId", null))
    // Ordinary member edits are allowed without changing sharing or associations.
    confirm(repository.updateItem(id, fullItemEdit("Member edit", 2, null, null)))
    assertEquals(
        ItemSharing.SHARED, await(document(id).get(Source.SERVER)).toItemOrNull()!!.sharing)

    // The member's live query follows the owner's changes, made from another client so that the
    // member's listener keeps its own identity: the item disappears when the owner makes it
    // personal again, and comes back when it is shared again.
    FirebaseEmulator.secondClientAs("item-owner").use { ownerClient ->
      val ownerRepository = emulatorItemRepository(ownerClient.firestore)
      val seen = MutableStateFlow<List<Item>?>(null)
      val collector =
          launch(Dispatchers.IO) {
            repository.getFridgeItems(home.id, member).collect { seen.value = it }
          }
      try {
        withTimeout(10_000) { seen.first { items -> items?.any { it.id == id } == true } }
        confirm(
            ownerRepository.updateItem(
                id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
        withTimeout(10_000) { seen.first { items -> items != null && items.none { it.id == id } } }
        assertDenied(document(id).get(Source.SERVER))
        confirm(
            ownerRepository.updateItem(
                id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))))
        withTimeout(10_000) { seen.first { items -> items?.any { it.id == id } == true } }
      } finally {
        collector.cancel()
      }
    }

    FirebaseEmulator.signInAs("sharing-outsider")
    assertDenied(document(id).get(Source.SERVER))
    assertWriteDenied(
        repository.updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
    FirebaseEmulator.signOut()
    assertNull(FirebaseEmulator.auth.currentUser)
    // A write during sign-out can still enter the previous user's mutation queue. Use an
    // initially signed-out client so this assertion tests rules, not credential-change timing.
    val signedOutApp =
        FirebaseApp.initializeApp(
            FirebaseApp.getInstance().applicationContext,
            FirebaseApp.getInstance().options,
            "signed-out-sharing-${UUID.randomUUID()}")
    val signedOutAuth = FirebaseAuth.getInstance(signedOutApp)
    signedOutAuth.useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.AUTH_PORT)
    val signedOutFirestore = FirebaseFirestore.getInstance(signedOutApp)
    signedOutFirestore.useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT)
    try {
      assertNull(signedOutAuth.currentUser)
      assertWriteDenied(
          FirebaseItemRepository(signedOutFirestore, CurrentUserIdProvider { SIGNED_OUT_AUTHOR })
              .updateItem(id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
    } finally {
      await(signedOutFirestore.terminate())
      signedOutApp.delete()
    }
  }

  @Test
  fun invalidSharingIsEnforced() = runBlocking {
    val home = HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner)
    val doc = document("sharing-item")
    val stored =
        mapOf(
            "name" to "Milk",
            "ownerId" to owner,
            "householdId" to home.id,
            "quantity" to 1,
            "status" to "ACTIVE",
            "sharing" to "SHARED")
    await(doc.set(stored + signedInAttribution()))
    assertEquals(ItemSharing.SHARED, await(doc.get(Source.SERVER)).toItemOrNull()!!.sharing)
    for (bad in listOf(null, "INVALID", 1L, true)) {
      assertDenied(doc.updateAttributed("sharing", bad))
      assertDenied(
          document("invalid-sharing").set(stored + signedInAttribution() + ("sharing" to bad)))
    }
    val member = FirebaseEmulator.signInAs("sharing-item-member")
    HouseholdRepositoryFirestore(firestore).joinHousehold(home.inviteCode, member)
    assertWriteDenied(
        repository.updateItem(doc.id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
    FirebaseEmulator.signInAs("item-owner")
    confirm(
        repository.updateItem(doc.id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.PERSONAL))))
    assertEquals(home.id, await(doc.get(Source.SERVER)).getString("householdId"))
    // A household the member never joined stands in for "not visible to other members".
    val elsewhere = HouseholdRepositoryFirestore(firestore).createHousehold("Elsewhere", owner)
    val otherHouseholdItem = document("other-household-sharing")
    await(
        otherHouseholdItem.set(
            newItemData(
                Item(
                    name = "Not visible to the member",
                    ownerId = owner,
                    householdId = elsewhere.id),
                owner)))
    assertEquals(
        ItemSharing.PERSONAL, await(otherHouseholdItem.get(Source.SERVER)).toItemOrNull()!!.sharing)
    confirm(
        repository.updateItem(
            otherHouseholdItem.id, ItemEdit(sharing = FieldEdit.Changed(ItemSharing.SHARED))))
    assertEquals(
        elsewhere.id, await(otherHouseholdItem.get(Source.SERVER)).getString("householdId"))
    FirebaseEmulator.signInAs("sharing-item-member")
    assertDenied(otherHouseholdItem.get(Source.SERVER))
  }

  @Test
  fun atomicEditTransitionsPreserveAssociationsAndImages() = runBlocking {
    val home = HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner)
    for (sharing in ItemSharing.values()) {
      val original =
          Item(
              name = "Milk",
              ownerId = owner,
              householdId = home.id,
              image = ItemImage(reference = "content://photos/milk"),
              sharing = sharing)
      val id = idOf(repository.addItem(original))
      await(document(id).updateAttributed("shared", sharing == ItemSharing.SHARED))
      val next = if (sharing == ItemSharing.SHARED) ItemSharing.PERSONAL else ItemSharing.SHARED
      confirm(
          repository.updateItem(id, fullItemEdit("Oat milk", 3, ItemCategory.DAIRY, null, next)))
      val stored = await(document(id).get(Source.SERVER))
      assertEquals(
          original.copy(
              id = id,
              name = "Oat milk",
              quantity = 3,
              category = ItemCategory.DAIRY,
              sharing = next),
          stored.toItemOrNull().withoutAttribution())
      assertFalse(stored.contains("shared"))
    }
  }

  @Test
  fun nonOwnerCombinedSharingEditCannotPartiallyApplyOrdinaryFields() = runBlocking {
    val households = HouseholdRepositoryFirestore(firestore)
    val home = households.createHousehold("Home", owner)
    val original =
        Item(
            name = "Milk",
            ownerId = owner,
            householdId = home.id,
            sharing = ItemSharing.SHARED,
            image = ItemImage(reference = "content://photos/milk"))
    val id = idOf(repository.addItem(original))
    await(document(id).updateAttributed("shared", true))
    val member = FirebaseEmulator.signInAs("atomic-edit-member")
    households.joinHousehold(home.inviteCode, member)
    assertWriteDenied(
        repository.updateItem(id, fullItemEdit("Rejected", 9, null, null, ItemSharing.PERSONAL)))
    val rejected = await(document(id).get(Source.SERVER))
    assertEquals(original.copy(id = id), rejected.toItemOrNull().withoutAttribution())
    assertEquals(true, rejected.getBoolean("shared"))
    confirm(repository.updateItem(id, fullItemEdit("Member edit", 2, null, null)))
    assertEquals(
        original.copy(id = id, name = "Member edit", quantity = 2),
        await(document(id).get(Source.SERVER)).toItemOrNull().withoutAttribution())
  }

  @Test
  fun offlineCombinedEditQueuesThenSynchronizesWithoutLosingMetadata() = runBlocking {
    val home = HouseholdRepositoryFirestore(firestore).createHousehold("Home", owner)
    val original =
        Item(
            name = "Milk",
            ownerId = owner,
            householdId = home.id,
            image = ItemImage(reference = "content://photos/milk"),
            sharing = ItemSharing.SHARED)
    val id = idOf(repository.addItem(original))
    await(document(id).get(Source.SERVER))
    await(firestore.disableNetwork())
    try {
      val write =
          repository.updateItem(
              id, fullItemEdit("Offline milk", 4, null, null, ItemSharing.PERSONAL))
              as ItemWrite.Queued
      val cached = await(document(id).get(Source.CACHE))
      assertEquals(
          original.copy(
              id = id, name = "Offline milk", quantity = 4, sharing = ItemSharing.PERSONAL),
          cached.toItemOrNull().withoutAttribution())
      assertTrue(cached.metadata.hasPendingWrites())
      assertFalse(write.confirmation.isCompleted)
      await(firestore.enableNetwork())
      confirm(write)
      assertEquals(
          cached.toItemOrNull().withoutAttribution(),
          await(document(id).get(Source.SERVER)).toItemOrNull().withoutAttribution())
    } finally {
      await(firestore.enableNetwork())
    }
  }

  private fun document(id: String): DocumentReference =
      firestore.collection(FirestoreCollections.ITEMS).document(id)

  /**
   * Waits for [write] to be confirmed or rejected by the emulator. A timeout fails with the
   * signed-in user and, as its cause, the stack of the test line that made the write (#285).
   */
  private suspend fun confirmation(write: ItemWrite): Result<Unit> {
    // Captured before suspending, so its stack still contains the calling test line.
    val callSite = Throwable("Write made here")
    return when (write) {
      is ItemWrite.Rejected -> Result.failure(write.cause)
      is ItemWrite.Queued ->
          withTimeoutOrNull(WRITE_TIMEOUT_MS) { write.confirmation.await() }
              ?: throw AssertionError(
                  "Write not confirmed within ${WRITE_TIMEOUT_MS / 1000} s " +
                      "as user ${FirebaseEmulator.auth.uid}",
                  callSite)
    }
  }

  /** The id of a new item once the server has confirmed its creation. */
  private suspend fun idOf(add: ItemAdd): String {
    confirm(add.asWrite())
    return (add as ItemAdd.Queued).itemId
  }

  private fun ItemAdd.asWrite(): ItemWrite =
      when (this) {
        is ItemAdd.Queued -> ItemWrite.Queued(confirmation)
        is ItemAdd.Rejected -> ItemWrite.Rejected(cause)
      }

  private suspend fun assertAddDenied(add: ItemAdd) = assertWriteDenied(add.asWrite())

  private suspend fun confirm(write: ItemWrite) {
    confirmation(write).getOrThrow()
  }

  private suspend fun assertWriteDenied(write: ItemWrite) {
    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        (confirmation(write).exceptionOrNull() as? FirebaseFirestoreException)?.code)
  }

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        (failure.cause as? FirebaseFirestoreException)?.code)
  }

  private fun <T> await(task: Task<T>): T = Tasks.await(task, 20, TimeUnit.SECONDS)

  private fun field(type: String, value: Any) = JSONObject().put(type, value)

  /** Writes only the given [fields], bypassing the rules. */
  private fun adminPatch(id: String, fields: JSONObject) {
    val mask = fields.keys().asSequence().joinToString("&") { "updateMask.fieldPaths=$it" }
    val response =
        adminRequest(id, "PATCH", JSONObject().put("fields", fields).toString(), "?$mask")
    assertEquals(200, response.first)
  }

  /** Admin REST access verifies server state while this SDK's network is disabled. */
  private fun adminRequest(
      id: String,
      method: String = "GET",
      body: String? = null,
      query: String = ""
  ): Pair<Int, String> {
    val project = FirebaseApp.getInstance().options.projectId
    val connection =
        URL(
                "http://${FirebaseEmulator.HOST}:${FirebaseEmulator.FIRESTORE_PORT}" +
                    "/v1/projects/$project/databases/(default)/documents/items/$id$query")
            .openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 10_000
      connection.requestMethod = method
      connection.setRequestProperty("Authorization", "Bearer owner")
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      }
      val code = connection.responseCode
      val stream = if (code in 200..299) connection.inputStream else connection.errorStream
      return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
    } finally {
      connection.disconnect()
    }
  }

  private companion object {
    const val WRITE_TIMEOUT_MS = 20_000L
  }
}
