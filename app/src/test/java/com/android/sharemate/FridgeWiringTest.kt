// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStoreOwner
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.sync.PendingWriteTracker
import com.android.sharemate.model.sync.SyncStatusHost
import com.android.sharemate.resources.C
import com.android.sharemate.ui.auth.AuthTestTags
import com.android.sharemate.ui.chat.ChatTestTags
import com.android.sharemate.ui.household.HouseholdGateTestTags
import com.android.sharemate.ui.household.HouseholdGateViewModel
import com.android.sharemate.ui.navigation.NavigationTestTags
import com.android.sharemate.ui.settings.SettingsTestTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FridgeWiringTest {
  @get:Rule(order = 0)
  val firebase = FirebaseAuthTestRule(startSignedIn = true, pendingHouseholdLookup = true)
  @get:Rule(order = 1) val compose = createAndroidComposeRule<ImmediateStoreMainActivity>()

  @Test
  fun inventoryIsNotObservedUntilHouseholdIsResolved() {
    compose.onNodeWithTag("launch_reveal").assertExists()
    compose.onNodeWithTag(HouseholdGateTestTags.LOADING).assertDoesNotExist()
    compose.onNodeWithTag(C.Tag.fridge_type).assertDoesNotExist()
    assertEquals(emptyList<String>(), firebase.observedHouseholds)
    resolve()
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Shared")
    compose.onNodeWithTag(C.Tag.fridge_add_item).assertIsEnabled()
    assertEquals(listOf("student-home"), firebase.observedHouseholds)
    // The fridge is read for the signed-in user, so other members' personal items stay hidden.
    assertEquals(listOf("trusted-student-id"), firebase.observedUsers)
  }

  @Test
  fun chatTabShowsChatScreen() {
    resolve()
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun privateFridgeHasNoChatTab() {
    resolve(FridgeType.PRIVATE)
    compose.onNodeWithTag(NavigationTestTags.CHAT_TAB).assertDoesNotExist()
    compose.onNodeWithTag(NavigationTestTags.RECIPES_TAB).performClick().assertIsSelected()
    compose.onNodeWithTag(NavigationTestTags.FRIDGE_TAB).performClick().assertIsSelected()
    compose.onNodeWithTag(ChatTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun noHouseholdShowsOnboardingWithoutObservingInventory() {
    compose.runOnIdle { firebase.resolveInitialHousehold(null) }
    compose.onNodeWithTag(HouseholdGateTestTags.SIGN_OUT).assertExists()
    compose.onNodeWithTag(C.Tag.fridge_screen_container).assertDoesNotExist()
    assertEquals(emptyList<String>(), firebase.observedHouseholds)
  }

  @Test
  fun inventoryUpdatesAndTabNavigationDoNotDuplicateObservation() {
    resolve(FridgeType.PRIVATE)
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Private")
    emit("student-home", "Milk")
    compose.onNodeWithText("Milk").assertExists()
    emit("student-home", "Bread")
    compose.onNodeWithText("Bread").assertExists()
    compose.onNodeWithText("Milk").assertDoesNotExist()
    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithTag(SettingsTestTags.BACK).performClick()
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Private")
    compose.onNodeWithText("Bread").assertExists()
    assertEquals(listOf("student-home"), firebase.observedHouseholds)
    assertEquals(emptyList<String>(), firebase.removedListeners)
  }

  @Test
  fun signOutRemovesInventoryListenerEvenWhenFridgeEntryIsSaved() {
    resolve()
    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.onNodeWithText(compose.activity.getString(R.string.auth_sign_out)).performClick()
    compose.onNodeWithTag(AuthTestTags.WELCOME).assertExists()
    compose.onNodeWithTag(C.Tag.fridge_type).assertDoesNotExist()
    compose.waitUntil { firebase.removedListeners == listOf("student-home") }
    assertEquals(listOf("student-home"), firebase.observedHouseholds)
  }

  @Test
  fun accountChangeClearsPreviousInventoryAndUsesNewHousehold() {
    resolve(FridgeType.PRIVATE)
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Private")
    emit("student-home", "Old inventory")
    compose.onNodeWithText("Old inventory").assertExists()
    compose.runOnIdle {
      firebase.setHousehold("other-user", "other-home")
      firebase.setSession("other-user")
    }
    // Drain main-thread work after IO activation before reading the observation recorded by the UI.
    compose.waitUntil {
      compose.runOnIdle { firebase.observedHouseholds == listOf("student-home", "other-home") }
    }
    compose.waitUntil { firebase.removedListeners == listOf("student-home") }
    compose.onNodeWithText("Old inventory").assertDoesNotExist()
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Shared")
    emit("other-home", "New inventory")
    compose.onNodeWithText("New inventory").assertExists()
  }

  @Test
  fun householdRefreshClearsSavedInventoryBeforeObservingReplacement() {
    resolve()
    emit("student-home", "Old inventory")
    compose.onNodeWithText("Old inventory").assertExists()
    compose.onNodeWithTag(NavigationTestTags.PROFILE_ENTRY).performClick()
    compose.runOnIdle {
      firebase.setHousehold("trusted-student-id", "replacement-home")
      val activityStore = compose.activity.viewModelStore
      val householdStore =
          activityStore
              .keys()
              .mapNotNull { activityStore[it] }
              .filterIsInstance<ViewModelStoreOwner>()
              .single()
              .viewModelStore
      householdStore
          .keys()
          .mapNotNull { householdStore[it] }
          .filterIsInstance<HouseholdGateViewModel>()
          .single()
          .refresh()
    }
    // Reading the list alone does not drain Robolectric's main looper after IO activation.
    compose.waitUntil {
      compose.runOnIdle { firebase.observedHouseholds.contains("replacement-home") }
    }
    compose.waitUntil { firebase.removedListeners.contains("student-home") }
    compose.onNodeWithText("Old inventory").assertDoesNotExist()
    emit("replacement-home", "Replacement inventory")
    compose.onNodeWithText("Replacement inventory").assertExists()
  }

  @Test
  fun activityRecreationRetainsTheInventoryListener() {
    resolve(FridgeType.PRIVATE)
    emit("student-home", "Milk")
    compose.activityRule.scenario.recreate()
    compose.onNodeWithText("Milk").assertExists()
    compose.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Fridge type: Private")
    assertEquals(listOf("student-home"), firebase.observedHouseholds)
    assertEquals(emptyList<String>(), firebase.removedListeners)
  }

  @Test
  fun syncStatusSeesFridgePendingWrites() {
    resolve(FridgeType.PRIVATE)
    compose.runOnIdle {
      firebase.emitItems(
          "student-home",
          listOf(
              Item(
                  id = "item-student-home",
                  name = "Milk",
                  ownerId = "trusted-student-id",
                  householdId = "student-home")),
          pendingIds = setOf("item-student-home"))
    }
    val tracker = (RuntimeEnvironment.getApplication() as SyncStatusHost).pendingWriteTracker
    compose.waitUntil(5_000) { runBlocking { tracker.summary.first().hasPendingWrites } }
    assertEquals(
        PendingWriteTracker.Summary(hasPendingWrites = true, allFromCache = false),
        runBlocking { tracker.summary.first() })
  }

  @Test
  fun syncStatusStillSeesFridgePendingWritesAfterActivityRecreation() {
    resolve(FridgeType.PRIVATE)
    compose.activityRule.scenario.recreate()
    // The fridge ViewModel survives the rotation with the repository of the first activity; the
    // tracker it reports to must still be the one the new activity's monitor reads.
    compose.runOnIdle {
      firebase.emitItems(
          "student-home",
          listOf(
              Item(
                  id = "item-student-home",
                  name = "Milk",
                  ownerId = "trusted-student-id",
                  householdId = "student-home")),
          pendingIds = setOf("item-student-home"))
    }
    val tracker = (RuntimeEnvironment.getApplication() as SyncStatusHost).pendingWriteTracker
    compose.waitUntil(5_000) { runBlocking { tracker.summary.first().hasPendingWrites } }
    assertEquals(
        PendingWriteTracker.Summary(hasPendingWrites = true, allFromCache = false),
        runBlocking { tracker.summary.first() })
  }

  private fun resolve(type: FridgeType = FridgeType.SHARED) {
    compose.runOnIdle { firebase.resolveInitialHousehold(type = type) }
    // Household activation finishes on IO after the Firebase task resolves.
    compose.waitUntil(5_000) {
      compose.onAllNodesWithTag(C.Tag.fridge_add_item).fetchSemanticsNodes().size == 1
    }
    compose.onNodeWithTag(C.Tag.fridge_add_item).assertIsEnabled()
  }

  private fun emit(householdId: String, name: String) {
    compose.runOnIdle {
      firebase.emitItems(
          householdId,
          listOf(
              Item(
                  id = "item-$householdId",
                  name = name,
                  ownerId = "trusted-student-id",
                  householdId = householdId)))
    }
  }
}
