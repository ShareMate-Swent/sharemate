// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.chat

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.model.incident.IncidentPhotoRepository
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import java.io.File
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class FirebaseChatRepositoryUnitTest {
  private lateinit var collection: CollectionReference
  private lateinit var document: DocumentReference
  private lateinit var profileReference: DocumentReference
  private lateinit var profile: DocumentSnapshot
  private lateinit var repository: FirebaseChatRepository
  private val photos = FakeIncidentPhotos()

  @Before
  fun setUp() {
    val firestore = mock(FirebaseFirestore::class.java)
    val household = mock(DocumentReference::class.java)
    collection = mock(CollectionReference::class.java)
    document = mock(DocumentReference::class.java)
    val households = mock(CollectionReference::class.java)
    val profiles = mock(CollectionReference::class.java)
    profileReference = mock(DocumentReference::class.java)
    profile = mock(DocumentSnapshot::class.java)
    `when`(households.document("h1")).thenReturn(household)
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(household.collection(FirestoreCollections.MESSAGES)).thenReturn(collection)
    `when`(collection.document()).thenReturn(document)
    `when`(collection.document(any())).thenReturn(document)
    `when`(document.id).thenReturn("m1")
    `when`(firestore.collection(FirestoreCollections.PROFILES)).thenReturn(profiles)
    `when`(profiles.document("u1")).thenReturn(profileReference)
    `when`(profileReference.get(Source.CACHE)).thenReturn(Tasks.forResult(profile))
    `when`(profileReference.get(Source.SERVER)).thenReturn(Tasks.forResult(profile))
    val absentDocument = mock(DocumentSnapshot::class.java)
    `when`(absentDocument.exists()).thenReturn(false)
    `when`(document.get()).thenReturn(Tasks.forResult(absentDocument))
    `when`(profile.exists()).thenReturn(true)
    `when`(profile.getString("displayName")).thenReturn("Ann")
    repository = FirebaseChatRepository(firestore, photos)
  }

  @Test
  fun observeMessages_blankHousehold_emitsEmpty() =
      runBlocking<Unit> { assertTrue(repository.observeMessages(" ").first().isEmpty()) }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun observeMessages_emitsOrderedParsedMessages_skippingInvalid() =
      runBlocking<Unit> {
        val query = mock(Query::class.java)
        `when`(collection.orderBy("timestamp", Query.Direction.ASCENDING)).thenReturn(query)
        val captor =
            ArgumentCaptor.forClass(EventListener::class.java)
                as ArgumentCaptor<EventListener<QuerySnapshot>>
        `when`(query.addSnapshotListener(eq(MetadataChanges.INCLUDE), captor.capture()))
            .thenReturn(mock(ListenerRegistration::class.java))

        val emitted = mutableListOf<List<Message>>()
        val job =
            launch(Dispatchers.Unconfined) {
              repository.observeMessages("h1").collect { emitted.add(it) }
            }

        val date = Date(1000)
        val valid = messageDocument()
        `when`(valid.id).thenReturn("a")
        `when`(valid.getString("senderId")).thenReturn("u1")
        `when`(valid.getString("senderName")).thenReturn("Ann")
        `when`(valid.getString("text")).thenReturn("hi")
        `when`(valid.getTimestamp("timestamp", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
            .thenReturn(Timestamp(date))
        val invalid = messageDocument()
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(snapshot.documents).thenReturn(listOf(valid, invalid))

        captor.value.onEvent(snapshot, null)

        assertEquals(listOf(listOf(Message("a", "u1", "Ann", "hi", date))), emitted)
        job.cancel()
      }

  @Test
  fun sendMessage_invalidInput_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        assertNull(repository.sendMessage("h1", "u1", "Ann", ""))
        assertNull(repository.sendMessage("h1", "u1", "Ann", "   "))
        assertNull(
            repository.sendMessage("h1", "u1", "Ann", "x".repeat(Message.MAX_TEXT_LENGTH + 1)))
        assertNull(repository.sendMessage("", "u1", "Ann", "hi"))
        assertNull(repository.sendMessage("h1", "", "Ann", "hi"))
        verify(document, never()).set(any())
      }

  @Test
  fun sendMessage_writesTrimmedMessageWithDocumentId() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertEquals("m1", repository.sendMessage("h1", "u1", "Impersonated", "  hi  ")?.id)
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals("m1", captor.value["id"])
        assertEquals("hi", captor.value["text"])
        assertEquals("u1", captor.value["senderId"])
        assertEquals("Ann", captor.value["senderName"])
        assertEquals(FieldValue.serverTimestamp(), captor.value["timestamp"])
        verify(profileReference).get(Source.CACHE)
      }

  @Test
  fun sendMessage_usesProfileInsteadOfSuppliedNameAndHidesMissingOrEmailNames() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        val captor = ArgumentCaptor.forClass(Map::class.java)
        for (name in listOf(null, "   ", "person@example.com")) {
          `when`(profile.getString("displayName")).thenReturn(name)
          assertEquals("m1", repository.sendMessage("h1", "u1", "Impersonated", "hello")?.id)
        }
        verify(document, org.mockito.Mockito.times(3)).set(captor.capture())
        assertTrue(captor.allValues.all { it["senderName"] == DEFAULT_CHAT_SENDER_NAME })
      }

  @Test
  fun sendMessage_submissionFailureReturnsNull() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenThrow(IllegalStateException("terminated"))
        assertNull(repository.sendMessage("h1", "u1", "Ann", "hi"))
      }

  @Test
  fun sendMessage_queuesMaximumLengthAndConfirmsLater() =
      runBlocking<Unit> {
        val write = TaskCompletionSource<Void>()
        `when`(document.set(any())).thenReturn(write.task)
        val text = "x".repeat(Message.MAX_TEXT_LENGTH)
        val queued =
            checkNotNull(withTimeout(1_000) { repository.sendMessage("h1", "u1", "Ann", text) })
        assertEquals("m1", queued.id)
        assertFalse(queued.confirmation.isCompleted)
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals(text, captor.value["text"])

        write.setResult(null)
        queued.confirmation.await()
        verify(document).set(any())
        verify(profileReference, never()).get(Source.SERVER)
      }

  @Test
  fun sendMessage_rejectionRefreshesProfileWithoutWaitingAndNextSendUsesUpdatedCache() =
      runBlocking<Unit> {
        val refresh = TaskCompletionSource<DocumentSnapshot>()
        `when`(profileReference.get(Source.SERVER)).thenReturn(refresh.task)
        val firstWrite = TaskCompletionSource<Void>()
        `when`(document.set(any())).thenReturn(firstWrite.task, Tasks.forResult(null))
        val queued = checkNotNull(repository.sendMessage("h1", "u1", "New name", "hi"))
        verify(profileReference, never()).get(Source.SERVER)
        val denial =
            FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        firstWrite.setException(denial)
        assertSame(denial, runCatching { queued.confirmation.await() }.exceptionOrNull())
        verify(profileReference).get(Source.SERVER)
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals("Ann", captor.value["senderName"])
        `when`(profile.getString("displayName")).thenReturn("New name")
        refresh.setResult(profile)
        assertEquals("m1", repository.sendMessage("h1", "u1", "New name", "hi again")?.id)
        verify(document, org.mockito.Mockito.times(2)).set(captor.capture())
        assertEquals("New name", captor.allValues.last()["senderName"])
      }

  @Test
  fun sendMessage_rejectionStillFailsWhenRefreshCannotStart() =
      runBlocking<Unit> {
        `when`(profileReference.get(Source.SERVER)).thenThrow(IllegalStateException("terminated"))
        `when`(document.set(any()))
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        val queued = checkNotNull(repository.sendMessage("h1", "u1", "Ann", "hi"))
        val failure = runCatching { queued.confirmation.await() }.exceptionOrNull()
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            (failure as? FirebaseFirestoreException)?.code)
        verify(profileReference).get(Source.SERVER)
      }

  @Test
  fun sendMessage_cacheFailureUsesSanitizedSuppliedName() =
      runBlocking<Unit> {
        `when`(profileReference.get(Source.CACHE))
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "cache unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)))
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertEquals("m1", repository.sendMessage("h1", "u1", "person@example.com", "hi")?.id)
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals(DEFAULT_CHAT_SENDER_NAME, captor.value["senderName"])
      }

  @Test
  fun sendMessage_knownAbsentProfileUsesMemberAndReturnsBeforeWriteRejection() =
      runBlocking<Unit> {
        `when`(profile.exists()).thenReturn(false)
        val write = TaskCompletionSource<Void>()
        `when`(document.set(any())).thenReturn(write.task)
        val queued =
            checkNotNull(withTimeout(1_000) { repository.sendMessage("h1", "u1", "Ann", "hi") })
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals(DEFAULT_CHAT_SENDER_NAME, captor.value["senderName"])
        assertFalse(queued.confirmation.isCompleted)
        val rejection = IllegalStateException("refused")
        write.setException(rejection)
        val failure = runCatching { queued.confirmation.await() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(rejection.message, failure?.message)
        verify(document).set(any())
      }

  @Test
  fun sendMessage_cancelledSdkWriteCompletesConfirmationWithFailure() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forCanceled())
        val queued = checkNotNull(repository.sendMessage("h1", "u1", "Ann", "hi"))
        val failure = runCatching { queued.confirmation.await() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        verify(profileReference, never()).get(Source.SERVER)
      }

  @Test
  fun sendMessage_unexpectedProfileReadFailureDoesNotWrite() =
      runBlocking<Unit> {
        `when`(profileReference.get(Source.CACHE))
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        assertNull(repository.sendMessage("h1", "u1", "Ann", "hi"))
        verify(document, never()).set(any())
        verify(profileReference, never()).get(Source.SERVER)
      }

  @Test
  fun sendMessage_cacheReadCancellationIsRethrownWithoutWriting() {
    `when`(profileReference.get(Source.CACHE)).thenThrow(CancellationException("cancelled"))
    try {
      runBlocking { repository.sendMessage("h1", "u1", "Ann", "hi") }
      org.junit.Assert.fail("expected cancellation")
    } catch (_: CancellationException) {}
    verify(document, never()).set(any())
  }

  @Test
  fun sendActivity_invalidInput_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        assertNull(repository.sendActivity("", "u1", "Ann", MessageType.EATEN, "Milk"))
        assertNull(repository.sendActivity("h1", "", "Ann", MessageType.EATEN, "Milk"))
        assertNull(repository.sendActivity("h1", "u1", "Ann", MessageType.TEXT, "Milk"))
        assertNull(repository.sendActivity("h1", "u1", "Ann", MessageType.THROWN, " "))
        verify(document, never()).set(any())
      }

  @Test
  fun sendActivity_writesActivityMessage() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertEquals(
            "m1",
            repository.sendActivity(
                "h1", "u1", "Impersonated", MessageType.THROWN, " Milk ", "http://i"))
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals(
            mapOf(
                "id" to "m1",
                "senderId" to "u1",
                "senderName" to "Ann",
                "text" to "",
                "timestamp" to FieldValue.serverTimestamp(),
                "type" to "THROWN",
                "itemName" to "Milk",
                "itemImageUrl" to "http://i"),
            captor.value)
        verify(profileReference).get(Source.CACHE)
      }

  @Test
  fun sendActivity_usesStableActionKeyToSeparateSameNameItems() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertNotNull(
            repository.sendActivity(
                "h1", "u1", "Ann", MessageType.EATEN, "Milk", activityId = "item-monday:EATEN"))
        assertNotNull(
            repository.sendActivity(
                "h1", "u1", "Ann", MessageType.EATEN, "Milk", activityId = "item-friday:EATEN"))
        val captor = ArgumentCaptor.forClass(String::class.java)
        verify(collection, times(2)).document(captor.capture())
        assertNotEquals(captor.allValues[0], captor.allValues[1])
      }

  @Test
  fun sendActivity_givesTwoSendersOfTheSameActionTheSameMessageId() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        listOf("u1" to "Ann", "u2" to "Bob").forEach { (sender, name) ->
          repository.sendActivity(
              "h1", sender, name, MessageType.EATEN, "Milk", activityId = "item:EATEN")
        }
        val captor = ArgumentCaptor.forClass(String::class.java)
        verify(collection, times(2)).document(captor.capture())
        assertEquals(captor.allValues[0], captor.allValues[1])
      }

  @Test
  fun sendActivity_keepsSeparateIdsForSeparateItemsAndActions() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        listOf(
                MessageType.EATEN to "i:EATEN",
                MessageType.THROWN to "i:THROWN",
                MessageType.EATEN to "j:EATEN")
            .forEach { (type, activityId) ->
              repository.sendActivity("h1", "u1", "Ann", type, "Milk", activityId = activityId)
            }
        val captor = ArgumentCaptor.forClass(String::class.java)
        verify(collection, times(3)).document(captor.capture())
        assertEquals(3, captor.allValues.toSet().size)
      }

  @Test
  fun sendActivity_transientExistenceCheckFailureIsThrownAndNothingIsWritten() =
      runBlocking<Unit> {
        listOf(
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED)
            .forEach { code ->
              `when`(document.get())
                  .thenReturn(Tasks.forException(FirebaseFirestoreException("offline", code)))
              try {
                repository.sendActivity(
                    "h1", "u1", "Ann", MessageType.EATEN, "Milk", activityId = "i:EATEN")
                fail("Expected TransientActivityException")
              } catch (_: TransientActivityException) {}
            }
        verify(document, never()).set(any())
      }

  @Test
  fun sendActivity_permanentExistenceCheckFailureReturnsNull() =
      runBlocking<Unit> {
        `when`(document.get())
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        assertNull(
            repository.sendActivity(
                "h1", "u1", "Ann", MessageType.EATEN, "Milk", activityId = "i:EATEN"))
      }

  @Test
  fun sendActivity_normalizesBlankImageUrlsToNull() =
      runBlocking<Unit> {
        val blankUrls = listOf("", " \t\n")
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        blankUrls.forEach { url ->
          assertEquals(
              "m1", repository.sendActivity("h1", "u1", "Ann", MessageType.EATEN, "Milk", url))
        }
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document, times(blankUrls.size)).set(captor.capture())
        captor.allValues.forEach { activity ->
          assertNull(activity["itemImageUrl"])
          assertEquals(FieldValue.serverTimestamp(), activity["timestamp"])
        }
      }

  @Test
  fun sendActivity_cacheFailureUsesSuppliedNameAndReportsWriteRejection() =
      runBlocking<Unit> {
        `when`(profileReference.get(Source.CACHE))
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "cache unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)))
        `when`(document.set(any()))
            .thenReturn(
                Tasks.forException(
                    FirebaseFirestoreException(
                        "denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)))
        assertNull(repository.sendActivity("h1", "u1", "Alex", MessageType.EATEN, "Milk"))
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals("Alex", captor.value["senderName"])
        verify(profileReference).get(Source.SERVER)
      }

  @Test
  fun sendActivity_knownAbsentProfileUsesMember() =
      runBlocking<Unit> {
        `when`(profile.exists()).thenReturn(false)
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertEquals("m1", repository.sendActivity("h1", "u1", "Alex", MessageType.EATEN, "Milk"))
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals(DEFAULT_CHAT_SENDER_NAME, captor.value["senderName"])
      }

  @Test
  fun sendActivity_unexpectedProfileReadFailureDoesNotWrite() =
      runBlocking<Unit> {
        `when`(profileReference.get(Source.CACHE))
            .thenReturn(Tasks.forException(IllegalStateException("invalid profile")))
        assertNull(repository.sendActivity("h1", "u1", "Alex", MessageType.EATEN, "Milk"))
        verify(document, never()).set(any())
      }

  @Test
  fun sendActivity_cacheReadCancellationIsRethrownWithoutWriting() {
    `when`(profileReference.get(Source.CACHE)).thenThrow(CancellationException("cancelled"))
    try {
      runBlocking { repository.sendActivity("h1", "u1", "Ann", MessageType.EATEN, "Milk") }
      org.junit.Assert.fail("expected cancellation")
    } catch (_: CancellationException) {}
    verify(document, never()).set(any())
  }

  @Test
  fun sendActivity_returnsNullOnFailure() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forException(RuntimeException("x")))
        assertNull(repository.sendActivity("h1", "u1", "Ann", MessageType.EATEN, "Milk"))
      }

  @Test
  fun sendActivity_rethrowsCancellation() {
    `when`(document.set(any())).thenThrow(CancellationException("c"))
    try {
      runBlocking { repository.sendActivity("h1", "u1", "Ann", MessageType.EATEN, "Milk") }
      org.junit.Assert.fail("expected cancellation")
    } catch (_: CancellationException) {}
  }

  @Test
  fun toMessageOrNull_parsesActivityAndDefaultsUnknownTypeToText() {
    val activity = messageDocument()
    `when`(activity.id).thenReturn("a")
    `when`(activity.getString("senderId")).thenReturn("u1")
    `when`(activity.getString("type")).thenReturn("EATEN")
    `when`(activity.getString("itemName")).thenReturn("Milk")
    `when`(activity.getString("itemImageUrl")).thenReturn("http://i")
    assertEquals(
        Message(
            "a", "u1", DEFAULT_CHAT_SENDER_NAME, "", null, MessageType.EATEN, "Milk", "http://i"),
        activity.toMessageOrNull())

    val noItem = messageDocument()
    `when`(noItem.getString("senderId")).thenReturn("u1")
    `when`(noItem.getString("type")).thenReturn("THROWN")
    assertNull(noItem.toMessageOrNull())

    val unknown = messageDocument()
    `when`(unknown.id).thenReturn("b")
    `when`(unknown.getString("senderId")).thenReturn("u1")
    `when`(unknown.getString("type")).thenReturn("???")
    `when`(unknown.getString("text")).thenReturn("hi")
    assertEquals(
        Message("b", "u1", DEFAULT_CHAT_SENDER_NAME, "hi", null), unknown.toMessageOrNull())
  }

  @Suppress("UNCHECKED_CAST")
  private fun captureListener():
      Pair<ArgumentCaptor<EventListener<QuerySnapshot>>, ListenerRegistration> {
    val query = mock(Query::class.java)
    `when`(collection.orderBy("timestamp", Query.Direction.ASCENDING)).thenReturn(query)
    val captor =
        ArgumentCaptor.forClass(EventListener::class.java)
            as ArgumentCaptor<EventListener<QuerySnapshot>>
    val registration = mock(ListenerRegistration::class.java)
    `when`(query.addSnapshotListener(eq(MetadataChanges.INCLUDE), captor.capture()))
        .thenReturn(registration)
    return captor to registration
  }

  @Test
  fun observeMessages_closesFlowWithListenerError() =
      runBlocking<Unit> {
        val (captor, _) = captureListener()
        var failure: Throwable? = null
        val job =
            launch(Dispatchers.Unconfined) {
              try {
                repository.observeMessages("h1").collect {}
              } catch (e: Exception) {
                failure = e
              }
            }
        val error = mock(FirebaseFirestoreException::class.java)
        captor.value.onEvent(null, error)
        assertEquals(error, failure)
        job.cancel()
      }

  @Test
  fun observeMessages_nullSnapshotEmitsEmpty_andCancelRemovesListener() =
      runBlocking<Unit> {
        val (captor, registration) = captureListener()
        val emitted = mutableListOf<List<Message>>()
        val job =
            launch(Dispatchers.Unconfined) {
              repository.observeMessages("h1").collect { emitted.add(it) }
            }
        captor.value.onEvent(null, null)
        assertEquals(listOf(emptyList<Message>()), emitted)
        job.cancel()
        verify(registration).remove()
      }

  @Test
  fun observeMessages_reportsPendingThenConfirmed_andDropsMetadataOnlySnapshots() =
      runBlocking<Unit> {
        val (captor, _) = captureListener()
        val emitted = mutableListOf<List<Message>>()
        val job =
            launch(Dispatchers.Unconfined) {
              repository.observeMessages("h1").collect { emitted.add(it) }
            }
        val date = Date(1000)
        fun snapshotOf(pending: Boolean): QuerySnapshot {
          val doc = messageDocument(pending)
          `when`(doc.id).thenReturn("a")
          `when`(doc.getString("senderId")).thenReturn("u1")
          `when`(doc.getString("text")).thenReturn("hi")
          `when`(doc.getTimestamp("timestamp", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
              .thenReturn(Timestamp(date))
          val snapshot = mock(QuerySnapshot::class.java)
          `when`(snapshot.documents).thenReturn(listOf(doc))
          return snapshot
        }

        captor.value.onEvent(snapshotOf(pending = true), null)
        // Same content, only other metadata changed (e.g. isFromCache): nothing is emitted.
        captor.value.onEvent(snapshotOf(pending = true), null)
        captor.value.onEvent(snapshotOf(pending = false), null)

        val pending = Message("a", "u1", DEFAULT_CHAT_SENDER_NAME, "hi", date, isPending = true)
        assertEquals(listOf(listOf(pending), listOf(pending.copy(isPending = false))), emitted)
        job.cancel()
      }

  @Test
  fun toMessageOrNull_readsPendingWrites() {
    val doc = messageDocument(pending = true)
    `when`(doc.id).thenReturn("p")
    `when`(doc.getString("senderId")).thenReturn("u1")
    `when`(doc.getString("text")).thenReturn("hi")
    assertEquals(true, doc.toMessageOrNull()?.isPending)
  }

  @Test
  fun sendMessage_rethrowsCancellation() {
    `when`(document.set(any())).thenThrow(CancellationException("cancelled"))
    try {
      runBlocking { repository.sendMessage("h1", "u1", "Ann", "hi") }
      org.junit.Assert.fail("expected cancellation")
    } catch (_: CancellationException) {}
  }

  @Test
  fun toMessageOrNull_handlesMissingFields() {
    assertNull(messageDocument().toMessageOrNull())
    val noText = messageDocument()
    `when`(noText.getString("senderId")).thenReturn("u1")
    assertNull(noText.toMessageOrNull())
    val minimal = messageDocument()
    `when`(minimal.id).thenReturn("x")
    `when`(minimal.getString("senderId")).thenReturn("u1")
    `when`(minimal.getString("text")).thenReturn("hi")
    assertEquals(
        Message("x", "u1", DEFAULT_CHAT_SENDER_NAME, "hi", null), minimal.toMessageOrNull())
    `when`(minimal.getString("senderName")).thenReturn("legacy@example.com")
    assertEquals(DEFAULT_CHAT_SENDER_NAME, minimal.toMessageOrNull()?.senderName)
  }

  @Test
  fun toMessageOrNull_skipsWronglyTypedFields() {
    val doc = messageDocument()
    `when`(doc.getString("senderId")).thenReturn("u1")
    `when`(doc.getString("text")).thenReturn("hi")
    `when`(doc.getString("senderName")).thenThrow(RuntimeException("not a string"))
    assertNull(doc.toMessageOrNull())

    val badTimestamp = messageDocument()
    `when`(badTimestamp.getString("senderId")).thenReturn("u1")
    `when`(badTimestamp.getString("text")).thenReturn("hi")
    `when`(
            badTimestamp.getTimestamp(
                "timestamp", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
        .thenThrow(RuntimeException("bad"))
    assertNull(badTimestamp.toMessageOrNull())
  }

  @Test
  fun sendIncident_invalidInput_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        val tooLong = "a".repeat(Message.MAX_TEXT_LENGTH + 1)
        assertNull(repository.sendIncident("", "u1", "Ann", "Leak", incidentPhoto))
        assertNull(repository.sendIncident("h1", "", "Ann", "Leak", incidentPhoto))
        assertNull(repository.sendIncident("h1", "u1", "Ann", "   ", incidentPhoto))
        assertNull(repository.sendIncident("h1", "u1", "Ann", tooLong, incidentPhoto))
        verify(document, never()).set(any())
      }

  @Test
  fun sendIncident_photoOfAnotherHouseholdOrAuthor_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        val otherHome = IncidentPhotoReference("incidentPhotos/h2/u1/$PHOTO_ID")
        val otherAuthor = IncidentPhotoReference("incidentPhotos/h1/u2/$PHOTO_ID")
        assertNull(repository.sendIncident("h1", "u1", "Ann", "Leak", otherHome))
        assertNull(repository.sendIncident("h1", "u1", "Ann", "Leak", otherAuthor))
        verify(document, never()).set(any())
        assertTrue(photos.checked.isEmpty())
      }

  @Test
  fun sendIncident_nonexistentPhoto_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        photos.exists = Result.success(false)
        assertNull(repository.sendIncident("h1", "u1", "Ann", "Leak", incidentPhoto))
        assertEquals(listOf(incidentPhoto), photos.checked)
        verify(document, never()).set(any())
      }

  @Test
  fun sendIncident_photoCheckFailure_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        photos.exists = Result.failure(IllegalStateException("offline"))
        assertNull(repository.sendIncident("h1", "u1", "Ann", "Leak", incidentPhoto))
        verify(document, never()).set(any())
      }

  @Test
  fun sendIncident_writesTrimmedDescriptionAndPhotoPath() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forResult(null))
        assertEquals(
            "m1", repository.sendIncident("h1", "u1", "Impersonated", "  Leak  ", incidentPhoto))
        val captor = ArgumentCaptor.forClass(Map::class.java)
        verify(document).set(captor.capture())
        assertEquals("m1", captor.value["id"])
        assertEquals("u1", captor.value["senderId"])
        assertEquals("Ann", captor.value["senderName"])
        assertEquals(FieldValue.serverTimestamp(), captor.value["timestamp"])
        assertEquals("INCIDENT", captor.value["type"])
        assertEquals("Leak", captor.value["text"])
        assertEquals(incidentPhoto.path, captor.value["incidentPhotoPath"])
        assertTrue(captor.value.keys.none { it == "itemName" || it == "itemImageUrl" })
        assertEquals(listOf(incidentPhoto), photos.checked)
      }

  @Test
  fun sendIncident_returnsNullOnFailure() =
      runBlocking<Unit> {
        `when`(document.set(any())).thenReturn(Tasks.forException(RuntimeException("x")))
        assertNull(repository.sendIncident("h1", "u1", "Ann", "Leak", incidentPhoto))
      }

  @Test
  fun sendActivity_incidentType_returnsNullWithoutWriting() =
      runBlocking<Unit> {
        assertNull(repository.sendActivity("h1", "u1", "Ann", MessageType.INCIDENT, "Milk"))
        verify(document, never()).set(any())
      }

  @Test
  fun toMessageOrNull_parsesIncident() {
    val doc = incidentDocument(text = "Leak", photoPath = incidentPhoto.path)
    assertEquals(
        Message(
            id = "i1",
            senderId = "u1",
            senderName = "Ann",
            text = "Leak",
            type = MessageType.INCIDENT,
            incidentPhoto = incidentPhoto),
        doc.toMessageOrNull())
  }

  @Test
  fun toMessageOrNull_skipsIncidentWithoutDescriptionOrValidPhoto() {
    assertNull(incidentDocument(text = " ", photoPath = incidentPhoto.path).toMessageOrNull())
    assertNull(incidentDocument(text = null, photoPath = incidentPhoto.path).toMessageOrNull())
    assertNull(incidentDocument(text = "Leak", photoPath = null).toMessageOrNull())
    assertNull(
        incidentDocument(text = "Leak", photoPath = "https://example.com/p.jpg").toMessageOrNull())
  }

  @Test
  fun toMessageOrNull_ignoresPhotoPathOnOtherTypes() {
    val doc = incidentDocument(text = "hi", photoPath = incidentPhoto.path)
    `when`(doc.getString("type")).thenReturn(null)
    val message = doc.toMessageOrNull()
    assertEquals(MessageType.TEXT, message?.type)
    assertNull(message?.incidentPhoto)
  }

  private val incidentPhoto = IncidentPhotoReference("incidentPhotos/h1/u1/$PHOTO_ID")

  private fun incidentDocument(text: String?, photoPath: String?): DocumentSnapshot {
    val doc = messageDocument()
    `when`(doc.id).thenReturn("i1")
    `when`(doc.getString("senderId")).thenReturn("u1")
    `when`(doc.getString("senderName")).thenReturn("Ann")
    `when`(doc.getString("type")).thenReturn("INCIDENT")
    `when`(doc.getString("text")).thenReturn(text)
    `when`(doc.getString("incidentPhotoPath")).thenReturn(photoPath)
    return doc
  }

  /** Answers [exists] for every photo and records which references were checked. */
  private class FakeIncidentPhotos : IncidentPhotoRepository {
    var exists: Result<Boolean> = Result.success(true)
    val checked = mutableListOf<IncidentPhotoReference>()

    override suspend fun upload(
        householdId: String,
        expectedAuthorId: String,
        source: File
    ): Result<IncidentPhotoReference> = error("Not used")

    override suspend fun load(reference: IncidentPhotoReference): Result<ByteArray> =
        error("Not used")

    override suspend fun exists(reference: IncidentPhotoReference): Result<Boolean> {
      checked += reference
      return exists
    }
  }

  private companion object {
    const val PHOTO_ID = "123e4567-e89b-12d3-a456-426614174000"
  }

  /** A message document whose snapshot metadata reports [pending] local writes. */
  private fun messageDocument(pending: Boolean = false): DocumentSnapshot {
    val metadata = mock(SnapshotMetadata::class.java)
    `when`(metadata.hasPendingWrites()).thenReturn(pending)
    val doc = mock(DocumentSnapshot::class.java)
    `when`(doc.metadata).thenReturn(metadata)
    return doc
  }
}
