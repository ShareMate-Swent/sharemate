// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.incident

import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.image.UPLOAD_TIMEOUT_MS
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** The basic incident sender: upload first, then post, and report any failure as false. */
class ChatIncidentReportSenderTest {
  private val photo = File("incident.jpg")
  private val reference =
      IncidentPhotoReference.forUpload(
          "home", "alice", UUID.fromString("12345678-1234-1234-1234-123456789abc"))
  private val photos = FakePhotos()
  private val chat = FakeChat()
  private val sender = ChatIncidentReportSender(photos, chat, "home", "alice", "Alice")

  @Test
  fun uploadsThePhotoThenPostsTheIncident() = runTest {
    assertTrue(sender.send("Leak under the sink", photo))

    assertEquals(listOf(Triple("home", "alice", photo)), photos.uploads)
    assertEquals(
        listOf(listOf("home", "alice", "Alice", "Leak under the sink", reference)), chat.posts)
  }

  @Test
  fun aFailedOrStuckUploadIsNotPosted() = runTest {
    photos.result = Result.failure(IOException("offline"))
    assertFalse(sender.send("Leak", photo))

    photos.stuck = true
    assertFalse(sender.send("Leak", photo))
    assertEquals(UPLOAD_TIMEOUT_MS, currentTime)
    assertTrue(chat.posts.isEmpty())
  }

  @Test
  fun aRefusedPostFails() = runTest {
    chat.result = null

    assertFalse(sender.send("Leak", photo))

    assertSame(reference, chat.posts.single().last())
  }

  private inner class FakePhotos : IncidentPhotoRepository {
    var result: Result<IncidentPhotoReference> = Result.success(reference)
    var stuck = false
    val uploads = mutableListOf<Triple<String, String, File>>()

    override suspend fun upload(householdId: String, expectedAuthorId: String, source: File) =
        result.also {
          uploads += Triple(householdId, expectedAuthorId, source)
          if (stuck) awaitCancellation()
        }

    override suspend fun load(reference: IncidentPhotoReference) = error("Not used")

    override suspend fun exists(reference: IncidentPhotoReference) = error("Not used")
  }

  /** Records incident posts; the sender uses no other chat call. */
  private class FakeChat : ChatRepository by mock(ChatRepository::class.java) {
    var result: String? = "message-id"
    val posts = mutableListOf<List<Any>>()

    override suspend fun sendIncident(
        householdId: String,
        senderId: String,
        senderName: String,
        description: String,
        photo: IncidentPhotoReference
    ): String? =
        result.also { posts += listOf(householdId, senderId, senderName, description, photo) }
  }
}
