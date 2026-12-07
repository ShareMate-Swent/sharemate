// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: AI Assistant
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.item

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.text.TextLimits
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

private const val ITEM_ID = "item-1"

class FirebaseItemRepositoryTest {

  @Test
  fun inventoryReadsStoredImageAndAttribution() {
    val doc = mock(DocumentSnapshot::class.java).stubRequiredItemFields()
    `when`(doc.id).thenReturn("milk")
    `when`(doc.getString("name")).thenReturn("Milk")
    `when`(doc.getString("ownerId")).thenReturn("owner")
    `when`(doc.getString("householdId")).thenReturn("house-1")
    `when`(doc.get("image"))
        .thenReturn(
            mapOf(
                "origin" to "REMOTE_IMAGE",
                "reference" to "https://example.org/milk.jpg",
                "author" to "Jane",
                "sourceUrl" to "https://example.org/photo",
                "license" to "by"))
    val image = doc.toItemOrNull()!!.image!!
    assertEquals(ItemImageOrigin.REMOTE_IMAGE, image.origin)
    assertEquals("https://example.org/milk.jpg", image.reference)
    assertEquals("Jane", image.author)
    assertEquals("https://example.org/photo", image.sourceUrl)
    assertEquals("by", image.license)
  }

  @Test
  fun invalidOptionalImagesDoNotDiscardInventoryItems() {
    val doc = mock(DocumentSnapshot::class.java).stubRequiredItemFields()
    `when`(doc.id).thenReturn("milk")
    `when`(doc.getString("name")).thenReturn("Milk")
    `when`(doc.getString("ownerId")).thenReturn("owner")
    `when`(doc.getString("householdId")).thenReturn("house-1")
    listOf(
            null,
            "invalid",
            mapOf("reference" to ""),
            mapOf("origin" to "UNKNOWN", "reference" to "photo"))
        .forEach {
          `when`(doc.get("image")).thenReturn(it)
          assertEquals("Milk", doc.toItemOrNull()!!.name)
          assertNull(doc.toItemOrNull()!!.image)
        }
    `when`(doc.get("image"))
        .thenReturn(mapOf("origin" to "PERSONAL_PHOTO", "reference" to "content://photos/42"))
    assertEquals(ItemImageOrigin.PERSONAL_PHOTO, doc.toItemOrNull()!!.image!!.origin)
  }

  private lateinit var firestore: FirebaseFirestore
  private lateinit var collection: CollectionReference
  private lateinit var repository: FirebaseItemRepository

  @Before
  fun setUp() {
    firestore = mock(FirebaseFirestore::class.java)
    collection = mock(CollectionReference::class.java)
    `when`(firestore.collection(FirestoreCollections.ITEMS)).thenReturn(collection)
    repository = FirebaseItemRepository(firestore, TEST_USER)
  }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun getFridgeItems_onlyMapsPermissionDenialsToRevokedAccess() =
      runBlocking<Unit> {
        val query = mock(Query::class.java)
        `when`(collection.where(fridgeFilter("house-1", "user-1"))).thenReturn(query)

        val listenerCaptor =
            ArgumentCaptor.forClass(EventListener::class.java)
                as ArgumentCaptor<EventListener<QuerySnapshot>>
        val registration = mock(ListenerRegistration::class.java)
        `when`(query.addSnapshotListener(listenerCaptor.capture())).thenReturn(registration)

        for (code in
            listOf(
                FirebaseFirestoreException.Code.PERMISSION_DENIED,
                FirebaseFirestoreException.Code.UNAVAILABLE)) {
          var caughtError: Throwable? = null
          val job =
              launch(Dispatchers.Unconfined) {
                try {
                  repository.getFridgeItems("house-1", "user-1").collect {}
                } catch (failure: Exception) {
                  caughtError = failure
                }
              }

          val exception = FirebaseFirestoreException("Error", code)
          listenerCaptor.value.onEvent(null, exception)
          job.join()

          if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            assertTrue(caughtError is FridgeAccessDeniedException)
            assertSame(exception, caughtError?.cause)
          } else {
            assertSame(exception, caughtError)
          }
        }
      }

  @Test
  fun getFridgeItems_returnsEmptyFlowWithoutQuery_whenHouseholdOrUserIsBlank() =
      runBlocking<Unit> {
        for ((household, user) in
            listOf("" to "user-1", "  " to "user-1", "house-1" to "", "house-1" to " ")) {
          assertTrue(repository.getFridgeItems(household, user).first().isEmpty())
        }
        verify(collection, never()).where(any(Filter::class.java))
      }

  @Test
  fun getFridgeItems_asksForTheHouseholdsSharedItemsAndTheUsersOwnItemsOnly() {
    // Stubbing with the exact filter proves its shape: any other query returns null and fails.
    // The security rules reject a query that could return the personal items of other members.
    val expected =
        Filter.and(
            Filter.equalTo("householdId", "house-1"),
            Filter.or(Filter.equalTo("sharing", "SHARED"), Filter.equalTo("ownerId", "user-1")))
    assertEquals(expected, fridgeFilter("house-1", "user-1"))
    assertNotEquals(expected, fridgeFilter("house-1", "user-2"))
    assertNotEquals(expected, fridgeFilter("house-2", "user-1"))
    val query = mock(Query::class.java)
    `when`(collection.where(expected)).thenReturn(query)
    `when`(query.addSnapshotListener(any())).thenReturn(mock(ListenerRegistration::class.java))

    runBlocking {
      val job =
          launch(Dispatchers.Unconfined) {
            repository.getFridgeItems("house-1", "user-1").collect {}
          }
      verify(query).addSnapshotListener(any())
      job.cancel()
    }
  }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun observeFridgeSync_splitsEachSnapshotIntoConfirmedItemsAndPendingIds() =
      runBlocking<Unit> {
        val query = mock(Query::class.java)
        `when`(collection.where(fridgeFilter("house-1", "user-1"))).thenReturn(query)
        val listenerCaptor =
            ArgumentCaptor.forClass(EventListener::class.java)
                as ArgumentCaptor<EventListener<QuerySnapshot>>
        `when`(query.addSnapshotListener(eq(MetadataChanges.INCLUDE), listenerCaptor.capture()))
            .thenReturn(mock(ListenerRegistration::class.java))
        val emitted = mutableListOf<FridgeSyncSnapshot>()
        var failure: Throwable? = null
        val job =
            launch(Dispatchers.Unconfined) {
              try {
                repository.observeFridgeSync("house-1", "user-1").collect { emitted += it }
              } catch (e: Exception) {
                failure = e
              }
            }

        fun document(id: String, pending: Boolean): DocumentSnapshot {
          val metadata = mock(SnapshotMetadata::class.java)
          `when`(metadata.hasPendingWrites()).thenReturn(pending)
          val doc = mock(DocumentSnapshot::class.java).stubRequiredItemFields()
          `when`(doc.id).thenReturn(id)
          `when`(doc.getString("name")).thenReturn("Item $id")
          `when`(doc.getString("ownerId")).thenReturn("user-1")
          `when`(doc.getString("householdId")).thenReturn("house-1")
          `when`(doc.metadata).thenReturn(metadata)
          return doc
        }
        fun snapshot(vararg docs: DocumentSnapshot): QuerySnapshot =
            mock(QuerySnapshot::class.java).also { `when`(it.documents).thenReturn(docs.toList()) }

        listenerCaptor.value.onEvent(snapshot(document("a", true), document("b", false)), null)
        listenerCaptor.value.onEvent(snapshot(document("a", false), document("b", false)), null)
        listenerCaptor.value.onEvent(null, null)

        assertEquals(3, emitted.size)
        assertEquals(setOf("a"), emitted[0].pendingWriteIds)
        assertEquals(listOf("b"), emitted[0].confirmedItems.map { it.id })
        assertTrue(emitted[1].pendingWriteIds.isEmpty())
        assertEquals(listOf("a", "b"), emitted[1].confirmedItems.map { it.id })
        assertEquals(FridgeSyncSnapshot(emptyList(), emptySet()), emitted[2])

        listenerCaptor.value.onEvent(
            null,
            FirebaseFirestoreException("Error", FirebaseFirestoreException.Code.PERMISSION_DENIED))
        assertTrue(failure is FirebaseFirestoreException)
        job.cancel()
      }

  @Test
  fun observeFridgeSync_returnsNothingWithoutQuery_whenHouseholdOrUserIsBlank() =
      runBlocking<Unit> {
        val empty = FridgeSyncSnapshot(emptyList(), emptySet())
        assertEquals(empty, repository.observeFridgeSync("", "user-1").first())
        assertEquals(empty, repository.observeFridgeSync("house-1", " ").first())
        verify(collection, never()).where(any(Filter::class.java))
      }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun getFridgeItems_emitsItems() =
      runBlocking<Unit> {
        val query = mock(Query::class.java)
        `when`(collection.where(fridgeFilter("house-1", "user-1"))).thenReturn(query)

        val listenerCaptor =
            ArgumentCaptor.forClass(EventListener::class.java)
                as ArgumentCaptor<EventListener<QuerySnapshot>>
        val registration = mock(ListenerRegistration::class.java)
        `when`(query.addSnapshotListener(listenerCaptor.capture())).thenReturn(registration)

        val emittedLists = mutableListOf<List<Item>>()
        val job =
            launch(Dispatchers.Unconfined) {
              repository.getFridgeItems("house-1", "user-1").collect { emittedLists.add(it) }
            }

        val snapshot = mock(QuerySnapshot::class.java)
        val doc = mock(DocumentSnapshot::class.java).stubRequiredItemFields()
        `when`(doc.id).thenReturn("item-1")
        `when`(doc.getString("name")).thenReturn("Carrot")
        `when`(doc.getString("ownerId")).thenReturn("user-2")
        `when`(doc.getString("householdId")).thenReturn("house-1")
        val date = Date(1_000_000_000L)
        `when`(doc.getTimestamp("expirationDate")).thenReturn(Timestamp(date))

        `when`(snapshot.documents).thenReturn(listOf(doc))

        listenerCaptor.value.onEvent(snapshot, null)

        assertEquals(1, emittedLists.size)
        assertEquals(1, emittedLists[0].size)
        val emittedItem = emittedLists[0][0]
        assertEquals("item-1", emittedItem.id)
        assertEquals("Carrot", emittedItem.name)
        assertEquals("user-2", emittedItem.ownerId)
        assertEquals("house-1", emittedItem.householdId)
        assertEquals(date, emittedItem.expirationDate)

        job.cancel()
      }

  @Test
  fun addItem_failsOnBlankNameOrOwnerId() =
      runBlocking<Unit> {
        assertRejected(
            repository.addItem(Item(name = "  ", ownerId = "user-1", householdId = "house-1")))
        assertRejected(
            repository.addItem(Item(name = "Apple", ownerId = "", householdId = "house-1")))
      }

  @Test
  fun addItem_succeedsAndTrimsData() =
      runBlocking<Unit> {
        val document = mock(DocumentReference::class.java)
        `when`(collection.document()).thenReturn(document)
        `when`(document.id).thenReturn("generated-id")
        `when`(document.set(any(Map::class.java))).thenReturn(Tasks.forResult(null))

        val result =
            repository.addItem(
                Item(name = "  Banana  ", ownerId = "user-1", householdId = "house-1"))

        assertEquals("generated-id", (result as ItemAdd.Queued).itemId)

        verify(document)
            .set(
                storedItem(
                    id = "generated-id",
                    name = "Banana",
                    ownerId = "user-1",
                    householdId = "house-1",
                    quantity = 1,
                    sharing = ItemSharing.PERSONAL))
      }

  @Test
  fun addItem_returnsNullOnGenericException() =
      runBlocking<Unit> {
        val document = mock(DocumentReference::class.java)
        `when`(collection.document()).thenReturn(document)
        `when`(document.id).thenReturn("generated-id")
        `when`(document.set(any(Map::class.java))).thenThrow(RuntimeException("Firestore error"))

        val result =
            repository.addItem(Item(name = "Apple", ownerId = "user-1", householdId = "house-1"))
        assertRejected(result)
      }

  @Test
  fun addItem_returnsAtOnceWhileTheWriteNeverCompletes() {
    val document = mock(DocumentReference::class.java)
    `when`(collection.document()).thenReturn(document)
    `when`(document.id).thenReturn("generated-id")
    val source = TaskCompletionSource<Void>()
    `when`(document.set(any(Map::class.java))).thenReturn(source.task)

    val add =
        repository.addItem(Item(name = "Apple", ownerId = "user-1", householdId = "house-1"))
            as ItemAdd.Queued
    assertFalse(add.confirmation.isCompleted)

    val refusal = RuntimeException("PERMISSION_DENIED")
    source.setException(refusal)
    assertSame(refusal, runBlocking { add.confirmation.await() }.exceptionOrNull())
  }

  @Test
  fun addItem_isRejectedWhenTheIdCannotBeGeneratedOrTheSdkRefusesAtOnce() {
    val refusal = RuntimeException("Firestore error")
    val document = mock(DocumentReference::class.java)
    `when`(collection.document()).thenThrow(refusal).thenReturn(document)
    `when`(document.id).thenReturn("generated-id")
    `when`(document.set(any(Map::class.java))).thenReturn(Tasks.forException(refusal))
    val item = Item(name = "Apple", ownerId = "user-1", householdId = "house-1")

    assertSame(refusal, (repository.addItem(item) as ItemAdd.Rejected).cause)
    assertSame(refusal, (repository.addItem(item) as ItemAdd.Rejected).cause)
  }

  private fun assertRejected(add: ItemAdd) = assertTrue(add is ItemAdd.Rejected)

  @Test
  fun toItemOrNull_readsTheStatusMarkerWithItsEstimateWhileTheWriteIsPending() {
    val doc = itemSnapshot()
    val changedAt = Date()
    `when`(
            doc.getTimestamp(
                ItemFields.STATUS_CHANGED_AT, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        .thenReturn(Timestamp(changedAt))

    assertEquals(changedAt, doc.toItemOrNull()?.statusChangedAt)
  }

  @Test
  fun toItemOrNull_keepsAnItemWithoutTheStatusMarkerValid() {
    val item = itemSnapshot().toItemOrNull()

    assertNotNull(item)
    assertNull(item?.statusChangedAt)
  }

  @Test
  fun readItemFromServer_readsTheDocumentFromTheServerAndReportsItsStatus() =
      runBlocking<Unit> {
        for (status in ItemStatus.values()) {
          val doc = serverDocument(exists = true, status = status.name)

          assertEquals(ItemServerRead.Found(status), repository.readItemFromServer(ITEM_ID))
          verify(doc).get(Source.SERVER)
        }
      }

  @Test
  fun readItemFromServer_keepsAnItemWithAnUnknownStatusAsFound() =
      runBlocking<Unit> {
        serverDocument(exists = true, status = "ARCHIVED")

        assertEquals(ItemServerRead.Found(null), repository.readItemFromServer(ITEM_ID))
      }

  @Test
  fun readItemFromServer_reportsAnAbsentDocumentAsMissing() =
      runBlocking<Unit> {
        serverDocument(exists = false)

        assertEquals(ItemServerRead.Missing, repository.readItemFromServer(ITEM_ID))
      }

  @Test
  fun readItemFromServer_mapsOnlyAPermissionDenialToAccessDenied() =
      runBlocking<Unit> {
        val denied =
            FirebaseFirestoreException("Denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        val unavailable =
            FirebaseFirestoreException("Offline", FirebaseFirestoreException.Code.UNAVAILABLE)

        serverFailure(denied)
        assertEquals(ItemServerRead.AccessDenied, repository.readItemFromServer(ITEM_ID))
        serverFailure(unavailable)
        assertEquals(ItemServerRead.Failed(unavailable), repository.readItemFromServer(ITEM_ID))
      }

  @Test
  fun readItemFromServer_reportsAnyOtherErrorAsFailedWithoutThrowing() =
      runBlocking<Unit> {
        val failure = IllegalArgumentException("Invalid document id")
        `when`(collection.document(ITEM_ID)).thenThrow(failure)

        assertEquals(ItemServerRead.Failed(failure), repository.readItemFromServer(ITEM_ID))
      }

  @Test
  fun readItemFromServer_neverRetriesAFailedRead() =
      runBlocking<Unit> {
        val doc =
            serverFailure(
                FirebaseFirestoreException("Offline", FirebaseFirestoreException.Code.UNAVAILABLE))

        repository.readItemFromServer(ITEM_ID)

        verify(doc, times(1)).get(Source.SERVER)
      }

  @Test
  fun readItemFromServer_letsTheCallerCancel() {
    val pending = TaskCompletionSource<DocumentSnapshot>()
    val doc = mock(DocumentReference::class.java)
    `when`(collection.document(ITEM_ID)).thenReturn(doc)
    `when`(doc.get(Source.SERVER)).thenReturn(pending.task)

    val read = runBlocking {
      val job = launch(Dispatchers.Unconfined) { repository.readItemFromServer(ITEM_ID) }
      job.cancel()
      job.join()
      job.isCancelled
    }

    assertTrue(read)
  }

  private fun serverDocument(exists: Boolean, status: String? = null): DocumentReference {
    val snapshot = mock(DocumentSnapshot::class.java)
    `when`(snapshot.exists()).thenReturn(exists)
    `when`(snapshot.get(ItemFields.STATUS)).thenReturn(status)
    val doc = mock(DocumentReference::class.java)
    `when`(collection.document(ITEM_ID)).thenReturn(doc)
    `when`(doc.get(Source.SERVER)).thenReturn(Tasks.forResult(snapshot))
    return doc
  }

  private fun serverFailure(failure: Exception): DocumentReference {
    val doc = mock(DocumentReference::class.java)
    `when`(collection.document(ITEM_ID)).thenReturn(doc)
    `when`(doc.get(Source.SERVER)).thenReturn(Tasks.forException(failure))
    return doc
  }

  private fun itemSnapshot(): DocumentSnapshot =
      mock(DocumentSnapshot::class.java).stubRequiredItemFields().also { doc ->
        `when`(doc.id).thenReturn("item-1")
        `when`(doc.getString("name")).thenReturn("Apple")
        `when`(doc.getString("ownerId")).thenReturn("user-1")
        `when`(doc.getString("householdId")).thenReturn("house-1")
      }

  @Test
  fun toItemOrNull_parsesCorrectly() {
    val doc = mock(DocumentSnapshot::class.java).stubRequiredItemFields()
    `when`(doc.id).thenReturn("item-1")
    `when`(doc.getString("name")).thenReturn("Apple")
    `when`(doc.getString("ownerId")).thenReturn("user-1")
    `when`(doc.getString("householdId")).thenReturn("house-1")

    val date = Date()
    `when`(doc.getTimestamp("expirationDate")).thenReturn(Timestamp(date))
    `when`(doc.get("category")).thenReturn("Dairy")
    `when`(doc.get("image"))
        .thenReturn(
            mapOf(
                "origin" to "REMOTE_IMAGE",
                "reference" to "https://images.example.org/apple.jpg",
                "author" to "Jane Doe",
                "sourceName" to "Photo library",
                "sourceUrl" to "https://example.org/photos/42",
                "title" to "Fresh apple",
                "license" to "by",
                "licenseUrl" to "https://creativecommons.org/licenses/by/4.0/",
                "licenseVersion" to "4.0",
                "authorUrl" to "https://example.org/jane"))

    val item = doc.toItemOrNull()

    assertEquals("item-1", item?.id)
    assertEquals("Apple", item?.name)
    assertEquals("user-1", item?.ownerId)
    assertEquals("house-1", item?.householdId)
    assertEquals(date, item?.expirationDate)
    assertEquals(ItemCategory.DAIRY, item?.category)
    assertEquals(
        ItemImage(
            origin = ItemImageOrigin.REMOTE_IMAGE,
            reference = "https://images.example.org/apple.jpg",
            author = "Jane Doe",
            sourceName = "Photo library",
            sourceUrl = "https://example.org/photos/42",
            title = "Fresh apple",
            license = "by",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            licenseVersion = "4.0",
            authorUrl = "https://example.org/jane"),
        item?.image)
  }

  /** The query a member's fridge uses: the household, and shared items or the user's own. */
  private fun fridgeFilter(householdId: String, userId: String): Filter =
      Filter.and(
          Filter.equalTo("householdId", householdId),
          Filter.or(Filter.equalTo("sharing", "SHARED"), Filter.equalTo("ownerId", userId)))

  @Test
  fun addItem_refusesANameOverTheLimitWithoutWriting() =
      runBlocking<Unit> {
        val tooLongName = "n".repeat(TextLimits.ITEM_NAME + 1)
        assertRejected(
            repository.addItem(Item(name = tooLongName, ownerId = "u", householdId = "h")))
        assertRejected(
            repository.addItem(
                Item(
                    name = "😀".repeat(TextLimits.ITEM_NAME + 1),
                    ownerId = "u",
                    householdId = "h")))
        verifyNoInteractions(collection)
      }

  @Test
  fun addItem_refusesAQuantityOutsideTheRangeWithoutWriting() =
      runBlocking<Unit> {
        for (quantity in listOf(0, -1, ItemQuantity.MAX + 1, Int.MAX_VALUE)) {
          assertRejected(
              repository.addItem(
                  Item(name = "Milk", ownerId = "u", householdId = "h", quantity = quantity)))
        }
        verifyNoInteractions(collection)
      }

  @Test
  fun addItem_acceptsANameAtTheLimitAfterTrimming() =
      runBlocking<Unit> {
        val document = mock(DocumentReference::class.java)
        `when`(collection.document()).thenReturn(document)
        `when`(document.id).thenReturn("generated-id")
        `when`(document.set(any(Map::class.java))).thenReturn(Tasks.forResult(null))
        val name = "n".repeat(TextLimits.ITEM_NAME)

        val id =
            repository.addItem(
                Item(
                    name = " $name ",
                    category = ItemCategory.DAIRY,
                    ownerId = "u",
                    householdId = "h"))

        assertEquals("generated-id", (id as ItemAdd.Queued).itemId)
      }
}

/** Stubs the fields every stored item document must contain. */
internal fun DocumentSnapshot.stubRequiredItemFields(
    sharing: ItemSharing = ItemSharing.PERSONAL
): DocumentSnapshot = also {
  `when`(it.get("quantity")).thenReturn(1L)
  `when`(it.get("status")).thenReturn(ItemStatus.ACTIVE.name)
  `when`(it.get("sharing")).thenReturn(sharing.name)
}
