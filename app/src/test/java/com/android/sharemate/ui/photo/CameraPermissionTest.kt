// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.photo

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.android.sharemate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Checks the camera permission helper: the request, the denial message, and the round trip through
 * the app settings, including failures and state restoration.
 */
@RunWith(RobolectricTestRunner::class)
class CameraPermissionTest {
  @get:Rule val compose = createComposeRule()

  private val app = shadowOf(RuntimeEnvironment.getApplication())
  private var granted = 0
  private var failures = 0
  private var permission: CameraPermission? = null

  /** What the system permission prompt answers; null cancels it. */
  private var promptAnswer: Boolean? = false
  private var promptUnavailable = false
  private var prompts = 0

  /** Settings screens opened; with [settingsUnavailable], opening one throws. */
  private val settingsOpened = mutableListOf<Intent>()
  private var settingsUnavailable = false

  /** Whether the screen is shown outside an activity, where the settings cannot be linked. */
  private var withoutActivity = false

  private val registry =
      object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
          if (promptUnavailable) throw ActivityNotFoundException("No prompt")
          check(contract is ActivityResultContracts.RequestPermission)
          assertEquals(Manifest.permission.CAMERA, input)
          prompts++
          dispatchResult(requestCode, promptAnswer)
        }
      }

  /** The host screen, which the app settings pause and resume. */
  private val host =
      object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle
          get() = registry
      }

  private fun setPermission(allowed: Boolean) {
    if (allowed) app.grantPermissions(Manifest.permission.CAMERA)
    else app.denyPermissions(Manifest.permission.CAMERA)
  }

  private fun show(restoration: StateRestorationTester? = null) {
    host.registry.currentState = Lifecycle.State.RESUMED
    val content: @androidx.compose.runtime.Composable () -> Unit = {
      val base =
          if (withoutActivity) RuntimeEnvironment.getApplication() as Context
          else LocalContext.current
      val context =
          object : ContextWrapper(base) {
            override fun startActivity(intent: Intent) {
              if (settingsUnavailable) throw ActivityNotFoundException("No settings")
              settingsOpened += intent
            }
          }
      CompositionLocalProvider(
          LocalContext provides context,
          LocalLifecycleOwner provides host,
          LocalActivityResultRegistryOwner provides
              object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
              }) {
            MaterialTheme {
              val current = rememberCameraPermission({ granted++ }, { failures++ })
              permission = current
              CameraPermissionDenied(current)
            }
          }
    }
    if (restoration != null) restoration.setContent(content) else compose.setContent(content)
  }

  private fun permission() = checkNotNull(permission)

  /** Refuses the prompt, so the denial message and its settings link show. */
  private fun deny() {
    setPermission(false)
    promptAnswer = false
    compose.runOnIdle { permission().request() }
    compose.waitForIdle()
  }

  /** The user leaves for the app settings, which pauses the host screen. */
  private fun openSettings() {
    compose.onNodeWithText(string(R.string.photo_picker_camera_settings)).performClick()
    compose.waitForIdle()
    compose.runOnIdle { host.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    compose.waitForIdle()
  }

  /** The user comes back to the app. */
  private fun comeBack() {
    compose.runOnIdle {
      host.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
      host.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    compose.waitForIdle()
  }

  private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

  private fun assertDenialShown(shown: Boolean) {
    val message = compose.onNodeWithText(string(R.string.photo_picker_camera_denied))
    if (shown) message.assertExists() else message.assertDoesNotExist()
  }

  @Test
  fun requestWithThePermissionAlreadyGrantedOpensTheCameraWithoutPrompt() {
    setPermission(true)
    show()
    compose.runOnIdle { permission().request() }
    compose.runOnIdle {
      assertEquals(1, granted)
      assertEquals(0, prompts)
      assertFalse(permission().denied)
    }
    assertDenialShown(false)
  }

  @Test
  fun acceptedPromptOpensTheCameraAndRefusedPromptShowsTheDenialWithASettingsLink() {
    setPermission(false)
    show()
    promptAnswer = true
    compose.runOnIdle { permission().request() }
    compose.runOnIdle {
      assertEquals(1, granted)
      assertFalse(permission().denied)
    }
    promptAnswer = false
    compose.runOnIdle { permission().request() }
    compose.runOnIdle {
      assertEquals(1, granted)
      assertTrue(permission().denied)
      assertEquals(0, failures)
    }
    assertDenialShown(true)
    compose.onNodeWithText(string(R.string.photo_picker_camera_settings)).assertExists()
  }

  @Test
  fun aPromptThatCannotOpenReportsAFailure() {
    setPermission(false)
    promptUnavailable = true
    show()
    compose.runOnIdle { permission().request() }
    compose.runOnIdle {
      assertEquals(1, failures)
      assertEquals(0, granted)
      assertFalse(permission().denied)
    }
  }

  @Test
  fun backFromTheSettingsWithThePermissionGrantedOpensTheCameraOnce() {
    show()
    deny()
    openSettings()
    compose.runOnIdle {
      val intent = settingsOpened.single()
      assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
      assertEquals("package:${RuntimeEnvironment.getApplication().packageName}", "${intent.data}")
      assertEquals(0, granted)
    }
    setPermission(true)
    comeBack()
    compose.runOnIdle {
      assertEquals(1, granted)
      assertFalse(permission().denied)
    }
    assertDenialShown(false)
    // Coming back again does not open the camera a second time.
    comeBack()
    compose.runOnIdle { assertEquals(1, granted) }
  }

  @Test
  fun backFromTheSettingsStillRefusedDoesNothingAndASecondResumeNeither() {
    show()
    deny()
    openSettings()
    comeBack()
    compose.runOnIdle {
      assertEquals(0, granted)
      assertTrue(permission().denied)
    }
    // The permission is granted later, without going through the settings link again.
    setPermission(true)
    comeBack()
    compose.runOnIdle {
      assertEquals(0, granted)
      assertEquals(0, failures)
    }
    assertDenialShown(true)
  }

  @Test
  fun settingsThatCannotOpenReportOneFailureAndStopWaitingForThem() {
    show()
    deny()
    settingsUnavailable = true
    compose.onNodeWithText(string(R.string.photo_picker_camera_settings)).performClick()
    compose.runOnIdle {
      assertEquals(1, failures)
      assertTrue(settingsOpened.isEmpty())
    }
    // Not waiting for the settings: a later resume, even allowed, does nothing.
    setPermission(true)
    comeBack()
    compose.runOnIdle {
      assertEquals(0, granted)
      assertEquals(1, failures)
    }
  }

  @Test
  fun resumeWithoutOpeningTheSettingsDoesNothing() {
    setPermission(true)
    show()
    comeBack()
    compose.runOnIdle {
      assertEquals(0, granted)
      assertEquals(0, failures)
    }
  }

  @Test
  fun denialAndWaitingForTheSettingsSurviveStateRestoration() {
    val restoration = StateRestorationTester(compose)
    show(restoration)
    deny()
    openSettings()
    restoration.emulateSavedInstanceStateRestore()
    compose.runOnIdle { assertTrue(permission().denied) }
    assertDenialShown(true)
    setPermission(true)
    comeBack()
    compose.runOnIdle {
      assertEquals(1, granted)
      assertFalse(permission().denied)
    }
  }

  @Test
  fun denialShowsNoSettingsLinkWhileAndroidCanStillAskAgain() {
    shadowOf(RuntimeEnvironment.getApplication().packageManager)
        .setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
    show()
    deny()
    assertDenialShown(true)
    compose.onNodeWithText(string(R.string.photo_picker_camera_settings)).assertDoesNotExist()
  }

  @Test
  fun denialOutsideAnActivityShowsNoSettingsLink() {
    withoutActivity = true
    show()
    deny()
    assertDenialShown(true)
    compose.onNodeWithText(string(R.string.photo_picker_camera_settings)).assertDoesNotExist()
  }
}
