// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.incident

import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The basic incident sender: upload first, then post, and report any failure as false. */
class ChatIncidentReportSenderTest {
  private val photo = File("incident.jpg")
  private val reference =
      IncidentPhotoReference.forUpload("home", "alice", UUID.fromString(PHOTO_ID))
  private val photos = FakePhotos()
  private val chat = FakeChat()
  private val sender = ChatIncidentReportSender(photos, chat, "home", "alice", "Alice")

  @Test
  fun uploadsThePhotoThenPostsTheIncident() = runTest {
    assertTrue(sender.send("Leak under the sink", photo))

    assertEquals(listOf(Triple("home", "alice", photo)), photos.uploads)
    assertEquals(
        listOf(Post("home", "alice", "Alice", "Leak under the sink", reference)), chat.posts)
  }

  @Test
  fun aFailedUploadIsNotPosted() = runTest {
    photos.result = Result.failure(IOException("offline"))

    assertFalse(sender.send("Leak", photo))

    assertTrue(chat.posts.isEmpty())
  }

  @Test
  fun aRefusedPostFails() = runTest {
    chat.result = null

    assertFalse(sender.send("Leak", photo))

    assertSame(reference, chat.posts.single().photo)
  }

  private data class Post(
      val householdId: String,
      val senderId: String,
      val senderName: String,
      val description: String,
      val photo: IncidentPhotoReference,
  )

  private inner class FakePhotos : IncidentPhotoRepository {
    var result: Result<IncidentPhotoReference> = Result.success(reference)
    val uploads = mutableListOf<Triple<String, String, File>>()

    override suspend fun upload(householdId: String, expectedAuthorId: String, source: File) =
        result.also { uploads += Triple(householdId, expectedAuthorId, source) }

    override suspend fun load(reference: IncidentPhotoReference) = error("Not used")

    override suspend fun exists(reference: IncidentPhotoReference) = error("Not used")
  }

  private class FakeChat : ChatRepository {
    var result: String? = "message-id"
    val posts = mutableListOf<Post>()

    override suspend fun sendIncident(
        householdId: String,
        senderId: String,
        senderName: String,
        description: String,
        photo: IncidentPhotoReference
    ): String? =
        result.also { posts += Post(householdId, senderId, senderName, description, photo) }

    override fun observeMessages(householdId: String): Flow<List<Message>> = emptyFlow()

    override suspend fun sendMessage(
        householdId: String,
        senderId: String,
        senderName: String,
        text: String
    ) = error("Not used")

    override suspend fun sendActivity(
        householdId: String,
        senderId: String,
        senderName: String,
        type: MessageType,
        itemName: String,
        itemImageUrl: String?,
        activityId: String?,
    ) = error("Not used")
  }

  private companion object {
    const val PHOTO_ID = "12345678-1234-1234-1234-123456789abc"
  }
}
