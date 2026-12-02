// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavDeepLinkRequest
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.MainActivity
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.notifications.notificationTapIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class AppDeepLinksTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun buildsOneStableUriPerTopLevelDestination() {
    assertEquals(
        listOf(
            "sharemate://app/fridge",
            "sharemate://app/recipes",
            "sharemate://app/receipts",
            "sharemate://app/chat",
            "sharemate://app/settings"),
        TopLevelDestination.entries.map { AppDeepLinks.uri(it) })
  }

  @Test
  fun findsTheDestinationOfEachUriAndNothingElse() {
    TopLevelDestination.entries.forEach {
      assertEquals(it, AppDeepLinks.destinationOf(AppDeepLinks.uri(it)))
    }
    assertNull(AppDeepLinks.destinationOf("sharemate://app/chat/extra"))
    assertNull(AppDeepLinks.destinationOf("https://app/chat"))
    assertNull(AppDeepLinks.destinationOf(null))
  }

  @Test
  fun keepsSpacesAndReservedCharactersInTheHouseholdId() {
    val householdId = "family + friends & co"
    val uri = AppDeepLinks.uri(TopLevelDestination.CHAT, householdId)

    assertEquals(householdId, Uri.parse(uri).getQueryParameter(AppDeepLinks.HOUSEHOLD_PARAMETER))
    assertEquals(TopLevelDestination.CHAT, AppDeepLinks.destinationOf(uri))
  }

  @Test
  fun declaresTheSameUriAsItsNavDeepLink() {
    TopLevelDestination.entries.forEach { destination ->
      assertEquals(
          listOf(AppDeepLinks.uri(destination)),
          AppDeepLinks.navDeepLinks(destination).map { it.uriPattern })
    }
  }

  @Test
  fun everyUriNavigatesToItsDestination() {
    lateinit var navController: NavHostController
    compose.setContent {
      navController = rememberNavController()
      NavHost(navController, startDestination = "start") {
        composable("start") { Text("start") }
        TopLevelDestination.entries.forEach { destination ->
          composable(destination.route, deepLinks = AppDeepLinks.navDeepLinks(destination)) {
            Text(destination.route)
          }
        }
      }
    }

    TopLevelDestination.entries.forEach { destination ->
      compose.runOnUiThread {
        navController.navigate(
            NavDeepLinkRequest.Builder.fromUri(Uri.parse(AppDeepLinks.uri(destination)))
                .setAction(Intent.ACTION_VIEW)
                .build())
      }
      compose.waitForIdle()
      assertEquals(destination.route, navController.currentBackStackEntry?.destination?.route)
    }
  }

  @Test
  fun inASharedFridgeEveryLinkStillOpensItsDestination() {
    lateinit var navController: NavHostController
    compose.setContent {
      navController = rememberNavController()
      NavHost(navController, startDestination = "start") {
        composable("start") { Text("start") }
        TopLevelDestination.entries.forEach { destination ->
          composable(destination.route, deepLinks = AppDeepLinks.navDeepLinks(destination)) {
            Text(destination.route)
          }
        }
      }
    }

    TopLevelDestination.entries.forEach { destination ->
      val intent = tap(destination, "home")
      compose.runOnUiThread { navController.openDeepLink(intent, FridgeType.SHARED, "home") }
      compose.waitForIdle()
      assertEquals(destination.route, navController.currentBackStackEntry?.destination?.route)
    }

    compose.runOnUiThread {
      var householdMismatchCount = 0
      navController.openDeepLink(
          tap(TopLevelDestination.CHAT, "previous-home"), FridgeType.SHARED, "home") {
            householdMismatchCount++
          }
      assertEquals(1, householdMismatchCount)
      assertEquals(
          TopLevelDestination.SETTINGS.route,
          navController.currentBackStackEntry?.destination?.route)
      navController.openDeepLink(
          Intent(Intent.ACTION_VIEW, Uri.parse("sharemate://app/unknown")),
          FridgeType.SHARED,
          "home")
    }
    assertTrue(
        ShadowLog.getLogsForTag("AppNavigation").any {
          it.msg == "Ignoring a notification link for a different household"
        })
    compose.waitForIdle()
    assertEquals(
        TopLevelDestination.SETTINGS.route, navController.currentBackStackEntry?.destination?.route)
  }

  private fun tap(destination: TopLevelDestination, household: String) =
      notificationTapIntent(
          ApplicationProvider.getApplicationContext(),
          MainActivity::class.java,
          AppDeepLinks.uri(destination, household))
}
