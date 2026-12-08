// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.notifications.push.CurrentUserIdProvider
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * Every user write of an item carries `lastEditedBy` and `lastEditedAt` (policy 2.2); with nobody
 * signed in nothing is sent; the parser reads the two fields and tolerates their absence.
 */
class ItemAttributionTest {
  private lateinit var firestore: FirebaseFirestore
  private lateinit var collection: CollectionReference
  private lateinit var document: DocumentReference
  private lateinit var batch: WriteBatch

  @Before
  fun setUp() {
    firestore = mock(FirebaseFirestore::class.java)
    collection = mock(CollectionReference::class.java)
    document = mock(DocumentReference::class.java)
    batch = mock(WriteBatch::class.java)
    `when`(firestore.collection(FirestoreCollections.ITEMS)).thenReturn(collection)
    `when`(collection.document()).thenReturn(document)
    `when`(collection.document(ITEM_ID)).thenReturn(document)
    `when`(document.id).thenReturn(ITEM_ID)
    `when`(firestore.batch()).thenReturn(batch)
  }

  private fun repositoryFor(userId: String?) =
      FirebaseItemRepository(firestore, CurrentUserIdProvider { userId })

  private fun newItem() = Item(name = "Milk", ownerId = TEST_USER_ID, householdId = "home")

  private fun submission() =
      InventorySubmission(
          SUBMISSION_ID, TEST_USER_ID, "home", listOf(StagedItem("row", "Milk", 1, 100)))

  @Test
  fun attributionNamesTheCallerAndAskForTheServerTime() {
    assertEquals(
        mapOf(
            ItemFields.LAST_EDITED_BY to "someone",
            ItemFields.LAST_EDITED_AT to FieldValue.serverTimestamp()),
        attributionFields("someone"))
    assertEquals("lastEditedBy", ItemFields.LAST_EDITED_BY)
    assertEquals("lastEditedAt", ItemFields.LAST_EDITED_AT)
  }

  @Test
  fun aCreatedItemCarriesTheAttribution() {
    `when`(document.set(any(Map::class.java))).thenReturn(Tasks.forResult(null))

    assertTrue(repositoryFor(TEST_USER_ID).addItem(newItem()) is ItemAdd.Queued)

    verify(document).set(newItemData(newItem().copy(id = ITEM_ID), TEST_USER_ID))
  }

  @Test
  fun withNobodySignedInNoWriterSendsAnything() {
    for (userId in listOf(null, "", "  ")) {
      val repository = repositoryFor(userId)
      assertTrue(repository.addItem(newItem()) is ItemAdd.Rejected)
      assertTrue(repository.addItems(submission()) is ItemWrite.Rejected)
      assertTrue(
          repository.updateItem(ITEM_ID, ItemEdit(quantity = FieldEdit.Changed(2)))
              is ItemWrite.Rejected)
      assertTrue(repository.setItemStatus(ITEM_ID, ItemStatus.EATEN) is ItemWrite.Rejected)
    }
    verify(document, never()).set(any(Map::class.java))
    verify(document, never()).update(anyMap<String, Any>())
    verify(batch, never()).commit()
  }

  @Test
  fun deletionCarriesNoAttribution() {
    `when`(document.delete()).thenReturn(Tasks.forResult(null))

    assertTrue(repositoryFor(null).deleteItemQueued(ITEM_ID) is ItemWrite.Queued)

    verify(document).delete()
  }

  @Test
  fun theParserReadsTheAttributionWithTheEstimateForAPendingTime() {
    val editedAt = Date(1_700_000_000_000)
    val doc = snapshot()
    `when`(doc.getString(ItemFields.LAST_EDITED_BY)).thenReturn(TEST_USER_ID)
    `when`(
            doc.getTimestamp(
                ItemFields.LAST_EDITED_AT, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        .thenReturn(Timestamp(editedAt))

    val item = checkNotNull(doc.toItemOrNull())

    assertEquals(TEST_USER_ID, item.lastEditedBy)
    assertEquals(editedAt, item.lastEditedAt)
  }

  @Test
  fun anItemSavedBeforeTheFieldsExistedStaysValidWithoutAttribution() {
    val item = checkNotNull(snapshot().toItemOrNull())

    assertNull(item.lastEditedBy)
    assertNull(item.lastEditedAt)
  }

  @Test
  fun aBlankAuthorReadsAsNoAuthor() {
    val doc = snapshot()
    `when`(doc.getString(ItemFields.LAST_EDITED_BY)).thenReturn(" ")

    assertNull(checkNotNull(doc.toItemOrNull()).lastEditedBy)
  }

  private fun snapshot(): DocumentSnapshot =
      mock(DocumentSnapshot::class.java).stubRequiredItemFields().also {
        `when`(it.id).thenReturn(ITEM_ID)
        `when`(it.getString(ItemFields.NAME)).thenReturn("Milk")
        `when`(it.getString(ItemFields.OWNER_ID)).thenReturn(TEST_USER_ID)
        `when`(it.getString(ItemFields.HOUSEHOLD_ID)).thenReturn("home")
      }

  private companion object {
    const val ITEM_ID = "item"
    const val SUBMISSION_ID = "6f1c1d6e-6c41-4b1e-9a5e-0a1f2d3c4b5a"
  }
}
