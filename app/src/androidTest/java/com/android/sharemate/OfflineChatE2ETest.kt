// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.chat.MessageFields
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.ui.auth.AuthTestTags
import com.android.sharemate.ui.chat.ChatTestTags
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.utils.FirebaseEmulator
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.Source
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/** One real-app chat journey across an offline sender and a second household member. */
@RunWith(AndroidJUnit4::class)
class OfflineChatE2ETest {
  private lateinit var ownerAlias: String
  private lateinit var memberAlias: String
  private lateinit var ownerId: String
  private lateinit var householdId: String

  @get:Rule(order = 0) val notificationPermission = notificationPermissionRule()

  @get:Rule(order = 0)
  val firebase =
      object : ExternalResource() {
        override fun before() {
          FirebaseEmulator.clear()
          ownerAlias = "m3-chat-owner-${UUID.randomUUID()}"
          memberAlias = "m3-chat-member-${UUID.randomUUID()}"
          ownerId = FirebaseEmulator.signInAs(ownerAlias)
          val households = HouseholdRepositoryFirestore(FirebaseEmulator.firestore)
          val household = runBlocking { households.createHousehold(HOUSEHOLD_NAME, ownerId) }
          householdId = household.id
          val memberId = FirebaseEmulator.signInAs(memberAlias)
          runBlocking { households.joinHousehold(household.inviteCode, memberId) }
          assertEquals(ownerId, FirebaseEmulator.signInAs(ownerAlias))
        }

        override fun after() {
          Tasks.await(
              FirebaseEmulator.firestore.enableNetwork(), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
          FirebaseEmulator.clear()
        }
      }

  @get:Rule(order = 1) val compose = createAndroidComposeRule<MainUserFlowTestActivity>()

  @Test
  fun offlineMessageSurvivesNavigationAndReachesOtherMemberOnce() {
    waitForTag(NavigationTestTags.CHAT_TAB)
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForTag(ChatTestTags.INPUT)
    waitForTag(ChatTestTags.EMPTY)
    Tasks.await(FirebaseEmulator.firestore.disableNetwork(), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)

    compose.onNodeWithTag(ChatTestTags.INPUT).performTextInput(MESSAGE)
    compose.onNodeWithTag(ChatTestTags.SEND).performClick()
    Espresso.closeSoftKeyboard()
    waitForTag(ChatTestTags.OWN_MESSAGE)
    compose.onNodeWithText(MESSAGE).assertIsDisplayed()
    compose
        .onNodeWithTag(ChatTestTags.INPUT)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    waitForTag(ChatTestTags.SENDING, unmerged = true)

    val messages =
        FirebaseEmulator.firestore
            .collection(FirestoreCollections.HOUSEHOLDS)
            .document(householdId)
            .collection(FirestoreCollections.MESSAGES)
    val queued = Tasks.await(messages.get(Source.CACHE), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    assertEquals(1, queued.size())
    val messageId = queued.documents.single().id
    assertEquals(MESSAGE, queued.documents.single().getString(MessageFields.TEXT))
    val messagePath = messages.document(messageId).path
    assertNull(FirebaseEmulator.documentFields(messagePath))

    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).performClick()
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForTag(ChatTestTags.OWN_MESSAGE)
    compose.onNodeWithText(MESSAGE).assertIsDisplayed()
    waitForTag(ChatTestTags.SENDING, unmerged = true)

    Tasks.await(FirebaseEmulator.firestore.enableNetwork(), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    val reconnected =
        Tasks.await(messages.get(Source.SERVER), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    assertEquals(1, reconnected.size())
    assertEquals(messageId, reconnected.documents.single().id)
    assertEquals(ownerId, reconnected.documents.single().getString(MessageFields.SENDER_ID))
    compose.waitUntil(UI_TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag(ChatTestTags.SENDING, true).fetchSemanticsNodes().isEmpty()
    }
    val stored = checkNotNull(FirebaseEmulator.documentFields(messagePath))
    assertEquals(MESSAGE, stored.getJSONObject(MessageFields.TEXT).getString(STRING_VALUE))
    assertEquals(ownerId, stored.getJSONObject(MessageFields.SENDER_ID).getString(STRING_VALUE))

    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).performClick()
    FirebaseEmulator.signOut()
    waitForTag(AuthTestTags.WELCOME)
    FirebaseEmulator.signInAs(memberAlias)
    waitForTag(NavigationTestTags.CHAT_TAB)
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForTag(ChatTestTags.OTHER_MESSAGE)
    compose.onNodeWithText(MESSAGE).assertIsDisplayed()
    assertEquals(
        1, compose.onAllNodesWithTag(ChatTestTags.OTHER_MESSAGE).fetchSemanticsNodes().size)
    assertEquals(1, compose.onAllNodesWithText(MESSAGE).fetchSemanticsNodes().size)
    val delivered = Tasks.await(messages.get(Source.SERVER), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    assertEquals(1, delivered.size())
    assertEquals(messageId, delivered.documents.single().id)
  }

  private fun waitForTag(tag: String, unmerged: Boolean = false) {
    compose.waitUntil(UI_TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag(tag, unmerged).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private companion object {
    const val MESSAGE = "Can you check the milk tonight?"
    const val HOUSEHOLD_NAME = "Chat E2E"
    const val STRING_VALUE = "stringValue"
    const val UI_TIMEOUT_MILLIS = 30_000L
    const val TASK_TIMEOUT_SECONDS = 20L
  }
}
