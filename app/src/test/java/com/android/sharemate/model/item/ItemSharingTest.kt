// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.android.sharemate.model.FirestoreCollections
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

class ItemSharingTest {
  private lateinit var repository: FirebaseItemRepository
  private lateinit var collection: CollectionReference
  private lateinit var document: DocumentReference

  @Before
  fun setUp() {
    val firestore = mock(FirebaseFirestore::class.java)
    collection = mock(CollectionReference::class.java)
    document = mock(DocumentReference::class.java)
    `when`(firestore.collection(FirestoreCollections.ITEMS)).thenReturn(collection)
    `when`(collection.document("item")).thenReturn(document)
    `when`(collection.document()).thenReturn(document)
    `when`(document.id).thenReturn("item")
    repository = FirebaseItemRepository(firestore, TEST_USER)
  }

  @Test
  fun itemsDefaultToPersonal() {
    assertEquals(ItemSharing.PERSONAL, Item("item", "Milk", "owner", "home").sharing)
    assertFalse(Item("item", "Milk", "owner", "home").isShared)
  }

  @Test
  fun storedSharingIsRestoredAsIs() {
    val shared = snapshot("home", ItemSharing.SHARED).toItemOrNull()!!
    assertEquals(ItemSharing.SHARED, shared.sharing)
    assertTrue(shared.isShared)
    val personal = snapshot("home", ItemSharing.PERSONAL).toItemOrNull()!!
    assertEquals(ItemSharing.PERSONAL, personal.sharing)
    assertFalse(personal.isShared)
  }

  @Test
  fun storedItemsWithoutAHouseholdAreSkipped() {
    assertNull(snapshot(null).toItemOrNull())
    assertNull(snapshot("").toItemOrNull())
    assertNull(snapshot("  ").toItemOrNull())
  }

  @Test
  fun personalHouseholdItemsRetainTheirFridgeAndOwnerAcrossTransitions() = runBlocking {
    val fake = FakeItemRepository()
    val original = Item("item", "Milk", "owner", "home")
    fake.emitItems(listOf(original))
    for (sharing in listOf(ItemSharing.PERSONAL, ItemSharing.SHARED)) {
      val write =
          fake.updateItem("item", ItemEdit(sharing = FieldEdit.Changed(sharing)))
              as ItemWrite.Queued
      assertTrue(write.confirmation.await().isSuccess)
      assertEquals(
          original.copy(sharing = sharing), fake.getFridgeItems("home", "owner").first().single())
    }
  }

  @Test
  fun ordinaryMutationsPreservePersonalSharing() = runBlocking {
    val fake = FakeItemRepository()
    val personal = Item("personal", "Milk", "owner", "home", sharing = ItemSharing.PERSONAL)
    fake.emitItems(listOf(personal))
    assertTrue(
        fake.updateItem(personal.id, ItemEdit(name = FieldEdit.Changed("Oat milk")))
            is ItemWrite.Queued)
    assertTrue(fake.setItemStatus(personal.id, ItemStatus.EATEN) is ItemWrite.Queued)
    assertEquals(
        personal.copy(name = "Oat milk", status = ItemStatus.EATEN),
        fake.getFridgeItems("home", "owner").first().single())
    assertTrue(fake.deleteItemQueued(personal.id) is ItemWrite.Queued)
    assertTrue(fake.getFridgeItems("home", "owner").first().isEmpty())
  }

  @Test
  fun creationSubmitsSelectedSharingAndOriginalAssociations() = runBlocking {
    `when`(document.set(any(Map::class.java))).thenReturn(Tasks.forResult(null))
    for (sharing in ItemSharing.values()) {
      val item = Item(name = "Milk", ownerId = "owner", householdId = "home", sharing = sharing)
      assertEquals("item", (repository.addItem(item) as ItemAdd.Queued).itemId)
    }
    val captor = ArgumentCaptor.forClass(Map::class.java)
    verify(document, times(2)).set(captor.capture())
    assertEquals(
        ItemSharing.values().map { it.name }, captor.allValues.map { it[ItemFields.SHARING] })
    assertTrue(
        captor.allValues.all {
          it[ItemFields.OWNER_ID] == "owner" && it[ItemFields.HOUSEHOLD_ID] == "home"
        })
  }

  @Test
  fun firestoreSerializationPersistsSharingWithoutDerivedBoolean() {
    for (householdId in listOf("home", "other-home")) {
      for (sharing in ItemSharing.values()) {
        val item =
            Item(name = "Milk", ownerId = "owner", householdId = householdId, sharing = sharing)
        val fields = newItemData(item, TEST_USER_ID)
        assertEquals(sharing.name, fields["sharing"])
        assertFalse(fields.containsKey("shared"))
        assertFalse(fields.containsKey("isShared"))
        assertEquals("owner", fields["ownerId"])
        assertEquals(householdId, fields["householdId"])
        assertEquals(sharing == ItemSharing.SHARED, item.isShared)
      }
    }
  }

  @Test
  fun mapperRestoresBothSharingValuesWithoutChangingAssociations() {
    for (sharing in ItemSharing.values()) {
      val doc = snapshot("home")
      `when`(doc.contains("sharing")).thenReturn(true)
      `when`(doc.get("sharing")).thenReturn(sharing.name)
      val item = doc.toItemOrNull()!!
      assertEquals(sharing, item.sharing)
      assertEquals("owner", item.ownerId)
      assertEquals("home", item.householdId)
      assertEquals(sharing == ItemSharing.SHARED, item.isShared)
    }
  }

  @Test
  fun malformedSharingDoesNotSilentlyBecomeShared() {
    for (value in listOf(null, "UNKNOWN", "personal", 1L, true)) {
      val doc = snapshot("home")
      `when`(doc.contains("sharing")).thenReturn(true)
      `when`(doc.get("sharing")).thenReturn(value)
      assertNull(doc.toItemOrNull())
    }
  }

  private fun snapshot(
      householdId: String?,
      sharing: ItemSharing = ItemSharing.PERSONAL
  ): DocumentSnapshot =
      mock(DocumentSnapshot::class.java).also {
        `when`(it.id).thenReturn("item")
        `when`(it.getString("name")).thenReturn("Milk")
        `when`(it.getString("ownerId")).thenReturn("owner")
        `when`(it.getString("householdId")).thenReturn(householdId)
        it.stubRequiredItemFields(sharing)
      }
}
