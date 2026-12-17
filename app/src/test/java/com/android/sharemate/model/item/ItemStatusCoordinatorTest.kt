// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.item

import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.chat.PendingFridgeActivity
import com.android.sharemate.model.chat.PendingFridgeActivityStore
import com.android.sharemate.model.chat.QueuedChatMessage
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.incident.IncidentPhotoReference
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ItemStatusCoordinatorTest {
  private val milk =
      Item(id = "milk", name = "Milk", householdId = "home", sharing = ItemSharing.SHARED)
  private val repository = FakeItemRepository()
  private val store = TestActivityStore()
  private val chat = RecordingChat()
  private val errors = mutableListOf<String>()
  private val refusals = mutableListOf<Triple<RefusalReason, String, String>>()
  private var items = listOf(milk)

  @Test
  fun activityIsPersistedBeforeSubmissionAndSentOnceAfterConfirmation() = runTest {
    val coordinator = session(backgroundScope)
    for ((status, type) in
        listOf(ItemStatus.EATEN to MessageType.EATEN, ItemStatus.DISCARDED to MessageType.THROWN)) {
      items = listOf(milk)
      repository.emitItems(items)
      val confirmation = CompletableDeferred<Result<Unit>>()
      repository.statusConfirmation = confirmation
      val saving = CompletableDeferred<Unit>()
      store.saveGate = saving
      val activity = activity(type)
      val writesBefore = repository.statusChanges.size
      val sendsBefore = chat.sent.size
      var submissionFinished = false

      coordinator.changeStatus(milk, status) { submissionFinished = true }
      runCurrent()
      assertEquals(writesBefore, repository.statusChanges.size)
      assertFalse(submissionFinished)
      saving.complete(Unit)
      runCurrent()
      assertEquals(listOf(activity), store.list("home", "user"))
      assertEquals(listOf(milk.id to status), repository.statusChanges.drop(writesBefore))
      assertTrue(submissionFinished)

      items = listOf(milk.copy(status = status))
      coordinator.onFridgeSync(FridgeSyncSnapshot(items, emptySet()))
      runCurrent()
      assertEquals(sendsBefore, chat.sent.size)

      confirmation.complete(Result.success(Unit))
      runCurrent()
      assertFalse(confirmation.complete(Result.success(Unit)))
      repeat(2) { coordinator.onFridgeSync(FridgeSyncSnapshot(items, emptySet())) }
      runCurrent()
      assertEquals(listOf(activity), chat.sent.drop(sendsBefore))
      assertTrue(store.list("home", "user").isEmpty())
    }
  }

  @Test
  fun immediateFailureAndServerRefusalAreReportedWithoutPosting() = runTest {
    val coordinator = session(backgroundScope)
    repository.emitItems(items)
    repository.statusFailure = IOException("Submission failed")
    coordinator.changeStatus(milk, ItemStatus.EATEN) {}
    runCurrent()
    assertEquals(listOf(milk.name), errors)
    assertTrue(repository.serverReadItemIds.isEmpty())
    assertTrue(store.list("home", "user").isEmpty())

    repository.statusFailure = null
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = confirmation
    repository.serverRead = ItemServerRead.Found(ItemStatus.DISCARDED)
    coordinator.changeStatus(milk, ItemStatus.EATEN) {}
    runCurrent()
    assertEquals(listOf(activity(MessageType.EATEN)), store.list("home", "user"))
    confirmation.complete(Result.failure(IOException("Refused")))
    runCurrent()

    assertEquals(listOf(milk.id), repository.serverReadItemIds)
    assertEquals(listOf(Triple(RefusalReason.ALREADY_DISCARDED, milk.id, milk.name)), refusals)
    assertEquals(listOf(milk.name), errors)
    assertTrue(chat.sent.isEmpty())
    assertTrue(store.list("home", "user").isEmpty())
  }

  @Test
  fun personalItemIsSubmittedWithoutPersistingOrSendingActivity() = runTest {
    val personal = milk.copy(sharing = ItemSharing.PERSONAL, ownerId = "user")
    items = listOf(personal)
    repository.emitItems(items)
    val coordinator = session(backgroundScope)
    coordinator.changeStatus(personal, ItemStatus.EATEN) {}
    runCurrent()

    assertEquals(listOf(personal.id to ItemStatus.EATEN), repository.statusChanges)
    assertTrue(store.saved.isEmpty())
    assertTrue(store.list("home", "user").isEmpty())
    assertTrue(chat.sent.isEmpty())
    assertTrue(errors.isEmpty())
  }

  @Test
  fun clearedOwnerStopsHandlingConfirmationAndReplayIsScopedToTheOriginalSession() = runTest {
    val ownerScope = CoroutineScope(backgroundScope.coroutineContext + Job())
    val confirmations = ItemWriteConfirmations(ownerScope)
    val coordinator = session(ownerScope, confirmations)
    repository.emitItems(items)
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = confirmation
    coordinator.changeStatus(milk, ItemStatus.EATEN) {}
    runCurrent()
    val pending = activity(MessageType.EATEN)
    assertEquals(listOf(pending), store.list("home", "user"))

    ownerScope.cancel()
    confirmations.clear()
    coordinator.clear()
    items = listOf(milk.copy(status = ItemStatus.EATEN))
    confirmation.complete(Result.success(Unit))
    runCurrent()
    assertTrue(chat.sent.isEmpty())
    assertEquals(listOf(pending), store.list("home", "user"))

    val sync = FridgeSyncSnapshot(items, emptySet())
    session(backgroundScope, userId = "other-user").onFridgeSync(sync)
    session(backgroundScope, householdId = "other-home")
        .onFridgeSync(
            FridgeSyncSnapshot(listOf(items.single().copy(householdId = "other-home")), emptySet()))
    runCurrent()
    assertTrue(chat.sent.isEmpty())
    assertEquals(listOf(pending), store.list("home", "user"))

    val restarted = session(backgroundScope)
    restarted.onFridgeSync(FridgeSyncSnapshot(emptyList(), setOf(milk.id)))
    runCurrent()
    assertTrue(chat.sent.isEmpty())
    assertEquals(listOf(pending), store.list("home", "user"))
    restarted.onFridgeSync(sync)
    runCurrent()
    assertEquals(listOf(pending), chat.sent)
    assertEquals(1, repository.statusChanges.size)
    assertTrue(store.list("home", "user").isEmpty())
  }

  @Test
  fun reconnectSkipsBusyActivityAndRetriesItAfterTheSendFails() = runTest {
    val pending = activity(MessageType.EATEN)
    store.save(pending)
    val failureGate = CompletableDeferred<Unit>()
    chat.firstSendFailureGate = failureGate
    val coordinator = session(backgroundScope)
    val sync = FridgeSyncSnapshot(listOf(milk.copy(status = ItemStatus.EATEN)), emptySet())

    coordinator.onFridgeSync(sync.copy(isFromCache = true))
    runCurrent()
    assertEquals(listOf(pending), chat.attempts)

    coordinator.onFridgeSync(sync)
    runCurrent()
    assertEquals(listOf(pending), chat.attempts)
    assertEquals(listOf(pending), store.list("home", "user"))

    failureGate.complete(Unit)
    runCurrent()
    assertEquals(listOf(pending, pending), chat.attempts)
    assertEquals(listOf(pending), chat.sent)
    assertTrue(store.list("home", "user").isEmpty())
  }

  private fun session(
      scope: CoroutineScope,
      confirmations: ItemWriteConfirmations = ItemWriteConfirmations(scope),
      householdId: String = "home",
      userId: String = "user",
  ) =
      ItemStatusCoordinator(
          repository,
          RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
          scope,
          confirmations,
          householdId,
          userId,
          FridgeType.SHARED,
          chat,
          "Ana",
          store,
          { items },
          { errors += it },
          { reason, id, name -> refusals += Triple(reason, id, name) })

  private fun activity(type: MessageType) =
      PendingFridgeActivity("milk:${type.name}", "home", "user", type, milk.name)

  private class TestActivityStore : PendingFridgeActivityStore {
    private val entries = mutableSetOf<PendingFridgeActivity>()
    val saved = mutableListOf<PendingFridgeActivity>()
    var saveGate: CompletableDeferred<Unit>? = null

    override suspend fun save(activity: PendingFridgeActivity) {
      saveGate?.await()
      saved += activity
      entries.add(activity)
    }

    override suspend fun remove(activity: PendingFridgeActivity) {
      entries.remove(activity)
    }

    override suspend fun list(householdId: String, userId: String) =
        entries.filter { it.householdId == householdId && it.userId == userId }
  }

  private class RecordingChat : ChatRepository {
    val sent = mutableListOf<PendingFridgeActivity>()
    val attempts = mutableListOf<PendingFridgeActivity>()
    var firstSendFailureGate: CompletableDeferred<Unit>? = null

    override fun observeMessages(householdId: String) = flowOf(emptyList<Message>())

    override suspend fun sendMessage(
        householdId: String,
        senderId: String,
        senderName: String,
        text: String,
    ): QueuedChatMessage? = error("Unexpected text message")

    override suspend fun sendIncident(
        householdId: String,
        senderId: String,
        senderName: String,
        description: String,
        photo: IncidentPhotoReference,
    ): String? = error("Unexpected incident")

    override suspend fun sendActivity(
        householdId: String,
        senderId: String,
        senderName: String,
        type: MessageType,
        itemName: String,
        itemImageUrl: String?,
        activityId: String?,
    ): String {
      val id = requireNotNull(activityId)
      val activity = PendingFridgeActivity(id, householdId, senderId, type, itemName)
      attempts += activity
      firstSendFailureGate?.let { gate ->
        firstSendFailureGate = null
        gate.await()
        throw IOException("Connection lost")
      }
      sent += activity
      return id
    }
  }
}
