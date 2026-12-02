// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.chat

import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.chat.QueuedChatMessage
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.model.incident.IncidentPhotoRepository
import com.android.sharemate.model.profile.ProfilePhotoPaths
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
  private class FakeChatRepository : ChatRepository {
    val messages = MutableStateFlow<List<Message>>(emptyList())
    var sendResult: QueuedChatMessage? = QueuedChatMessage("id", CompletableDeferred(Unit))
    var beforeSubmit: suspend () -> Unit = {}
    var failObserve = false
    val sent = mutableListOf<List<String>>()

    override fun observeMessages(householdId: String): Flow<List<Message>> =
        if (failObserve) flow { throw IllegalStateException("boom") } else messages

    override suspend fun sendActivity(
        householdId: String,
        senderId: String,
        senderName: String,
        type: MessageType,
        itemName: String,
        itemImageUrl: String?,
        activityId: String?,
    ): String? = null

    override suspend fun sendIncident(
        householdId: String,
        senderId: String,
        senderName: String,
        description: String,
        photo: IncidentPhotoReference
    ): String? = null

    override suspend fun sendMessage(
        householdId: String,
        senderId: String,
        senderName: String,
        text: String
    ): QueuedChatMessage? {
      sent += listOf(householdId, senderId, senderName, text)
      beforeSubmit()
      return sendResult
    }
  }

  private val repository = FakeChatRepository()
  private val failures = ChatSendFailures()

  @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  private fun viewModel() =
      ChatViewModel(repository, "h1", "u1", "Alex", failures, nowMillis = { 0L })

  @Test
  fun exposesMessagesInRealTime() {
    val vm = viewModel()
    assertTrue(vm.state.value.isLoading.not())
    assertTrue(vm.state.value.messages.isEmpty())
    repository.messages.value = listOf(Message("1", "u2", "Sam", "hi"))
    assertEquals(listOf("hi"), vm.state.value.messages.map { it.text })
  }

  @Test
  fun sendClearsDraftOnSuccess() {
    val vm = viewModel()
    vm.onDraftChange("  hello ")
    vm.send()
    assertEquals(listOf("h1", "u1", "Alex", "  hello "), repository.sent.single())
    assertEquals("", vm.state.value.draft)
    assertFalse(vm.state.value.isSending)
    assertEquals(null, vm.state.value.error)
  }

  @Test
  fun pendingConfirmationLeavesComposerAvailableAndLateRefusalKeepsNewDraft() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    repository.sendResult = QueuedChatMessage("id", confirmation)
    val vm = viewModel()
    val stop = vm.observeSendFailures()

    vm.onDraftChange("hello")
    vm.send()
    assertEquals("", vm.state.value.draft)
    assertFalse(vm.state.value.isSending)
    assertFalse(confirmation.isCompleted)
    assertEquals(null, vm.state.value.error)
    assertFalse(vm.state.value.hasRejectedSend)

    vm.onDraftChange("another message")
    assertTrue(vm.state.value.canSend)
    confirmation.completeExceptionally(IllegalStateException("denied"))
    assertTrue(failures.hasRefusals.first())
    failures.deliverPending("u1") {
      throw AssertionError("Visible chat should receive the refusal")
    }
    stop()
    assertEquals("another message", vm.state.value.draft)
    assertTrue(vm.state.value.hasRejectedSend)
    vm.onDraftChange("another message!")
    assertEquals("another message!", vm.state.value.draft)
    assertTrue(vm.state.value.hasRejectedSend)
    assertEquals(1, repository.sent.size)

    repository.sendResult = QueuedChatMessage("next", CompletableDeferred(Unit))
    vm.send()
    assertFalse(vm.state.value.hasRejectedSend)
    assertEquals(2, repository.sent.size)
  }

  @Test
  fun lateRefusalGoesToActivityAfterChatCloses() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    repository.sendResult = QueuedChatMessage("id", confirmation)
    val vm = viewModel()
    val stop = vm.observeSendFailures()
    vm.onDraftChange("hello")
    vm.send()
    stop()
    confirmation.completeExceptionally(IllegalStateException("denied"))

    assertTrue(failures.hasRefusals.first())
    var shown = 0
    failures.deliverPending("u1") { shown++ }
    assertEquals(1, shown)
    assertEquals(null, vm.state.value.error)
    assertFalse(vm.state.value.hasRejectedSend)
    assertFalse(failures.hasRefusals.first())
  }

  @Test
  fun refusalFromPreviousAccountIsDiscarded() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    repository.sendResult = QueuedChatMessage("id", confirmation)
    val vm = viewModel()
    vm.onDraftChange("hello")
    vm.send()
    confirmation.completeExceptionally(IllegalStateException("denied"))

    failures.deliverPending("other user") {
      throw AssertionError("Refusal belongs to another account")
    }
    assertFalse(failures.hasRefusals.first())
  }

  @Test
  fun submissionDoesNotClearAnEditedDraftWithTheSameText() {
    val submission = CompletableDeferred<Unit>()
    repository.beforeSubmit = { submission.await() }
    val vm = viewModel()
    vm.onDraftChange("hello")
    vm.send()
    assertTrue(vm.state.value.isSending)
    vm.onDraftChange("")
    vm.onDraftChange("hello")
    submission.complete(Unit)

    assertFalse(vm.state.value.isSending)
    assertEquals("hello", vm.state.value.draft)
  }

  @Test
  fun sendFailureKeepsDraftAndReportsError() {
    repository.sendResult = null
    val vm = viewModel()
    vm.onDraftChange("hello")
    vm.send()
    assertEquals("hello", vm.state.value.draft)
    assertEquals(ChatError.SEND_FAILED, vm.state.value.error)
  }

  @Test
  fun blankDraftIsNotSent() {
    val vm = viewModel()
    vm.onDraftChange("   ")
    assertFalse(vm.state.value.canSend)
    vm.send()
    assertTrue(repository.sent.isEmpty())
  }

  @Test
  fun loadFailureIsReported() {
    repository.failObserve = true
    val vm = viewModel()
    assertEquals(ChatError.LOAD_FAILED, vm.state.value.error)
    assertFalse(vm.state.value.isLoading)
  }

  @Test
  fun draftIsCappedToMaxLength() {
    val vm = viewModel()
    vm.onDraftChange("a".repeat(Message.MAX_TEXT_LENGTH + 5))
    assertEquals(Message.MAX_TEXT_LENGTH, vm.state.value.draft.length)
  }

  @Test
  fun sendExceptionIsReported() {
    val vm =
        ChatViewModel(
            object : ChatRepository {
              override fun observeMessages(householdId: String): Flow<List<Message>> =
                  MutableStateFlow(emptyList())

              override suspend fun sendActivity(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  type: MessageType,
                  itemName: String,
                  itemImageUrl: String?,
                  activityId: String?,
              ): String? = null

              override suspend fun sendIncident(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  description: String,
                  photo: IncidentPhotoReference
              ): String? = null

              override suspend fun sendMessage(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  text: String
              ): QueuedChatMessage? = throw IllegalStateException("x")
            },
            "h1",
            "u1",
            "Alex",
            failures,
            nowMillis = { 0L })
    vm.onDraftChange("hi")
    vm.send()
    assertEquals(ChatError.SEND_FAILED, vm.state.value.error)
  }

  @Test
  fun newMessagesKeepSendError() {
    repository.sendResult = null
    val vm = viewModel()
    vm.onDraftChange("hello")
    vm.send()
    assertEquals(ChatError.SEND_FAILED, vm.state.value.error)
    repository.messages.value = listOf(Message("1", "u2", "Sam", "hi"))
    assertEquals(ChatError.SEND_FAILED, vm.state.value.error)
  }

  @Test
  fun cancelledSendIsNotReportedAsFailure() {
    val vm =
        ChatViewModel(
            object : ChatRepository {
              override fun observeMessages(householdId: String): Flow<List<Message>> =
                  MutableStateFlow(emptyList())

              override suspend fun sendActivity(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  type: MessageType,
                  itemName: String,
                  itemImageUrl: String?,
                  activityId: String?,
              ): String? = null

              override suspend fun sendIncident(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  description: String,
                  photo: IncidentPhotoReference
              ): String? = null

              override suspend fun sendMessage(
                  householdId: String,
                  senderId: String,
                  senderName: String,
                  text: String
              ): QueuedChatMessage? = throw kotlinx.coroutines.CancellationException("cancelled")
            },
            "h1",
            "u1",
            "Alex",
            failures,
            nowMillis = { 0L })
    vm.onDraftChange("hi")
    vm.send()
    assertEquals(null, vm.state.value.error)
    assertFalse(vm.state.value.isSending)
    assertTrue(vm.state.value.canSend)
  }

  private class FakeProfileRepository : UserProfileRepository {
    val members = MutableStateFlow<List<UserProfile>>(emptyList())
    var fail = false
    val observed = mutableListOf<String>()

    override suspend fun savePublicProfile(profile: UserProfile) = Unit

    override fun observeMembers(householdId: String): Flow<List<UserProfile>> {
      observed += householdId
      return if (fail) flow { throw IllegalStateException("offline") } else members
    }
  }

  private val profiles = FakeProfileRepository()

  private fun viewModelWithPhotos(bucket: String? = BUCKET) =
      ChatViewModel(repository, "h1", "u1", "Alex", failures, profiles, bucket, nowMillis = { 0L })

  @Test
  fun exposesSupportedMemberPhotosInRealTime() {
    val vm = viewModelWithPhotos()
    assertEquals(listOf("h1"), profiles.observed)
    assertTrue(vm.state.value.memberPhotos.isEmpty())

    profiles.members.value =
        listOf(UserProfile("u2", "Sam", GOOGLE_PHOTO), UserProfile("u3", "Lucía", null))
    assertEquals(mapOf("u2" to GOOGLE_PHOTO), vm.state.value.memberPhotos)

    profiles.members.value = listOf(UserProfile("u3", "Lucía", GOOGLE_PHOTO))
    assertEquals(mapOf("u3" to GOOGLE_PHOTO), vm.state.value.memberPhotos)
  }

  @Test
  fun dropsUnsupportedAndBlankPhotoUrls() {
    val vm = viewModelWithPhotos()
    profiles.members.value =
        listOf(
            UserProfile("u2", photoUrl = "https://evil.example.com/a.png"),
            UserProfile("u3", photoUrl = "http://lh3.googleusercontent.com/a"),
            UserProfile("u4", photoUrl = " "),
            UserProfile("u5", photoUrl = "not a url"))
    assertTrue(vm.state.value.memberPhotos.isEmpty())
  }

  @Test
  fun keepsUploadsOnlyFromTheMembersOwnFolderInTheConfiguredBucket() {
    val path = ProfilePhotoPaths.avatar("u2", "photo1").replace("/", "%2F")
    val upload = "https://firebasestorage.googleapis.com/v0/b/$BUCKET/o/$path?alt=media"
    val vm = viewModelWithPhotos()
    // u3 points at u2's photo: it is not their own upload, so it is dropped.
    profiles.members.value =
        listOf(UserProfile("u2", photoUrl = upload), UserProfile("u3", photoUrl = upload))
    assertEquals(mapOf("u2" to upload), vm.state.value.memberPhotos)

    profiles.members.value = listOf(UserProfile("u2", photoUrl = upload))
    val noBucket = viewModelWithPhotos(bucket = null)
    assertTrue(noBucket.state.value.memberPhotos.isEmpty())
  }

  @Test
  fun profileFailureLeavesPhotosOutWithoutBlockingTheChat() {
    profiles.fail = true
    val vm = viewModelWithPhotos()
    repository.messages.value = listOf(Message("1", "u2", "Sam", "hi"))

    assertTrue(vm.state.value.memberPhotos.isEmpty())
    assertEquals(null, vm.state.value.error)
    assertFalse(vm.state.value.isLoading)
    assertEquals(listOf("hi"), vm.state.value.messages.map { it.text })
  }

  @Test
  fun profileFailureAfterALoadClearsThePhotos() {
    val fail = MutableStateFlow(false)
    val failing =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String): Flow<List<UserProfile>> = flow {
            emit(listOf(UserProfile("u2", photoUrl = GOOGLE_PHOTO)))
            fail.first { it }
            throw IllegalStateException("member profile unreadable")
          }
        }
    val vm =
        ChatViewModel(repository, "h1", "u1", "Alex", failures, failing, BUCKET, nowMillis = { 0L })
    assertEquals(mapOf("u2" to GOOGLE_PHOTO), vm.state.value.memberPhotos)

    // For example a member left and a remaining member's profile could not be read.
    fail.value = true
    assertTrue(vm.state.value.memberPhotos.isEmpty())
    assertEquals(null, vm.state.value.error)
  }

  @Test
  fun withoutProfileRepositoryShowsNoPhotos() {
    val vm = viewModel()
    assertTrue(vm.state.value.memberPhotos.isEmpty())
  }

  @Test
  fun loadsAnIncidentPhotoOnceWhenItsCardIsShown() {
    val photos = FakeIncidentPhotos(Result.success(byteArrayOf(1, 2)))
    val vm =
        ChatViewModel(
            repository,
            "h1",
            "u1",
            "Alex",
            failures,
            incidentPhotoRepository = photos,
            nowMillis = { 0L })

    vm.loadIncidentPhoto(INCIDENT_PHOTO)
    vm.loadIncidentPhoto(INCIDENT_PHOTO)

    val load = vm.state.value.incidentPhotos[INCIDENT_PHOTO.path]
    assertEquals(listOf<Byte>(1, 2), (load as IncidentPhotoLoad.Loaded).bytes.toList())
    assertEquals(listOf(INCIDENT_PHOTO), photos.loads)
  }

  @Test
  fun aPhotoThatCannotBeLoadedStaysFailedWithoutRetrying() {
    val photos = FakeIncidentPhotos(Result.failure(IllegalStateException("offline")))
    val vm =
        ChatViewModel(
            repository,
            "h1",
            "u1",
            "Alex",
            failures,
            incidentPhotoRepository = photos,
            nowMillis = { 0L })

    vm.loadIncidentPhoto(INCIDENT_PHOTO)
    vm.loadIncidentPhoto(INCIDENT_PHOTO)

    assertEquals(IncidentPhotoLoad.Failed, vm.state.value.incidentPhotos[INCIDENT_PHOTO.path])
    assertEquals(1, photos.loads.size)
  }

  @Test
  fun onlyTheMostRecentPhotosStayLoadedAndADroppedOneIsDownloadedAgain() {
    val photos = FakeIncidentPhotos(Result.success(byteArrayOf(1)))
    val vm =
        ChatViewModel(
            repository,
            "h1",
            "u1",
            "Alex",
            failures,
            incidentPhotoRepository = photos,
            nowMillis = { 0L })
    val references =
        (0..ChatViewModel.MAX_LOADED_INCIDENT_PHOTOS).map {
          IncidentPhotoReference.forUpload(
              "h1", "u2", UUID.nameUUIDFromBytes(byteArrayOf(it.toByte())))
        }

    references.forEach(vm::loadIncidentPhoto)

    val kept = vm.state.value.incidentPhotos
    assertEquals(ChatViewModel.MAX_LOADED_INCIDENT_PHOTOS, kept.size)
    assertTrue(references.drop(1).all { kept[it.path] is IncidentPhotoLoad.Loaded })
    assertEquals(null, kept[references.first().path])

    vm.loadIncidentPhoto(references.first())

    assertTrue(vm.state.value.incidentPhotos[references.first().path] is IncidentPhotoLoad.Loaded)
    assertEquals(null, vm.state.value.incidentPhotos[references[1].path])
    assertEquals(references + references.first(), photos.loads)
  }

  @Test
  fun failedPhotosAreKeptBesideTheLoadedOnes() {
    val vm = viewModel()
    val references =
        (0..ChatViewModel.MAX_LOADED_INCIDENT_PHOTOS).map {
          IncidentPhotoReference.forUpload(
              "h1", "u2", UUID.nameUUIDFromBytes(byteArrayOf(it.toByte())))
        }

    references.forEach(vm::loadIncidentPhoto)

    assertEquals(references.size, vm.state.value.incidentPhotos.size)
  }

  @Test
  fun withoutAPhotoSourceIncidentPhotosFail() {
    val vm = viewModel()

    vm.loadIncidentPhoto(INCIDENT_PHOTO)

    assertEquals(IncidentPhotoLoad.Failed, vm.state.value.incidentPhotos[INCIDENT_PHOTO.path])
  }

  /** Answers every download with [result] and records what was requested. */
  private class FakeIncidentPhotos(private val result: Result<ByteArray>) :
      IncidentPhotoRepository {
    val loads = mutableListOf<IncidentPhotoReference>()

    override suspend fun load(reference: IncidentPhotoReference) =
        result.also { loads += reference }

    override suspend fun upload(householdId: String, expectedAuthorId: String, source: File) =
        error("Not used")

    override suspend fun exists(reference: IncidentPhotoReference) = error("Not used")
  }

  private companion object {
    val INCIDENT_PHOTO =
        IncidentPhotoReference.forUpload(
            "h1", "u2", UUID.fromString("12345678-1234-1234-1234-123456789abc"))
    const val BUCKET = "sharemate.appspot.com"
    const val GOOGLE_PHOTO = "https://lh3.googleusercontent.com/a/photo"
  }

  /** A ViewModel whose sending indicators run on [scope]'s virtual clock. */
  private fun TestScope.pendingViewModel(chat: ChatRepository = repository): ChatViewModel {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    return ChatViewModel(
        chat, "h1", "u1", "Alex", ChatSendFailures(), nowMillis = { testScheduler.currentTime })
  }

  @Test
  fun pendingMessageShowsIndicatorAtDelayAndConfirmationClearsIt() = runTest {
    val vm = pendingViewModel()
    val pending = Message("m", "u1", "Alex", "hi", isPending = true)
    vm.pendingIndicators.observe(pending.id)
    repository.messages.value = listOf(pending)
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS - 1)
    runCurrent()
    assertTrue(vm.pendingIndicators.visibleIds.value.isEmpty())
    advanceTimeBy(1)
    runCurrent()
    assertEquals(setOf("m"), vm.pendingIndicators.visibleIds.value)

    repository.messages.value = listOf(pending.copy(isPending = false))
    runCurrent()
    assertTrue(vm.pendingIndicators.visibleIds.value.isEmpty())
    assertEquals(listOf(pending.copy(isPending = false)), vm.state.value.messages)
  }

  @Test
  fun confirmationBeforeDelayNeverShowsIndicator() = runTest {
    val vm = pendingViewModel()
    val pending = Message("m", "u1", "Alex", "hi", isPending = true)
    vm.pendingIndicators.observe(pending.id)
    repository.messages.value = listOf(pending)
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS - 1)
    repository.messages.value = listOf(pending.copy(isPending = false))
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertTrue(vm.pendingIndicators.visibleIds.value.isEmpty())
  }

  @Test
  fun rejectedMessageLeavesTheListAndItsIndicator() = runTest {
    val vm = pendingViewModel()
    val confirmed = Message("c", "u2", "Sam", "hello")
    val pending = Message("m", "u1", "Alex", "hi", isPending = true)
    vm.pendingIndicators.observe(pending.id)
    repository.messages.value = listOf(confirmed, pending)
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf("m"), vm.pendingIndicators.visibleIds.value)

    // The server refused the write: the local document leaves the snapshot.
    repository.messages.value = listOf(confirmed)
    runCurrent()
    assertTrue(vm.pendingIndicators.visibleIds.value.isEmpty())
    assertEquals(listOf(confirmed), vm.state.value.messages)
  }

  @Test
  fun listenerErrorKeepsPendingRowsMarkedAndReportsLoadFailure() = runTest {
    val fail = CompletableDeferred<Unit>()
    val pending = Message("m", "u1", "Alex", "hi", isPending = true)
    val failing =
        object : ChatRepository by repository {
          override fun observeMessages(householdId: String): Flow<List<Message>> = flow {
            emit(listOf(pending))
            fail.await()
            throw IllegalStateException("listener failed")
          }
        }
    val vm = pendingViewModel(failing)
    vm.pendingIndicators.observe(pending.id)
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf("m"), vm.pendingIndicators.visibleIds.value)

    fail.complete(Unit)
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    // The message was never confirmed, so it stays on screen with its sending indicator.
    assertEquals(listOf(pending), vm.state.value.messages)
    assertEquals(setOf("m"), vm.pendingIndicators.visibleIds.value)
    assertEquals(ChatError.LOAD_FAILED, vm.state.value.error)
  }
}
