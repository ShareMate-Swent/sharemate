// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.photo

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.android.sharemate.R

/**
 * The camera permission of a picker.
 *
 * @property denied Whether the user refused the last request.
 * @property request Opens the camera when allowed, else asks for the permission.
 * @property openSettings Opens the app settings, where a refused permission can be granted.
 */
internal class CameraPermission(
    val denied: Boolean,
    val request: () -> Unit,
    val openSettings: () -> Unit,
)

/**
 * Asks for the camera permission, and notices when it is granted in the app settings.
 *
 * @param onGranted Called when the camera may be opened.
 * @param onFailure Called when the request or the settings screen cannot be opened.
 */
@Composable
internal fun rememberCameraPermission(
    onGranted: () -> Unit,
    onFailure: () -> Unit
): CameraPermission {
  val context = LocalContext.current
  val granted by rememberUpdatedState(onGranted)
  val failed by rememberUpdatedState(onFailure)
  var denied by rememberSaveable { mutableStateOf(false) }
  var waitingForSettings by rememberSaveable { mutableStateOf(false) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val launcher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        denied = !allowed
        if (allowed) granted()
      }
  // Register once and read the latest state on each event: re-registering when the settings open
  // would replay ON_RESUME while the screen is still resumed, and end the wait before the user
  // even left.
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME && waitingForSettings) {
        waitingForSettings = false
        if (context.hasCameraPermission()) {
          denied = false
          granted()
        }
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  return CameraPermission(
      denied = denied,
      request = {
        if (context.hasCameraPermission()) granted()
        else
            try {
              launcher.launch(Manifest.permission.CAMERA)
            } catch (_: Exception) {
              failed()
            }
      },
      openSettings = {
        try {
          waitingForSettings = true
          context.startActivity(
              Intent(
                  Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                  Uri.parse("package:${context.packageName}")))
        } catch (_: Exception) {
          waitingForSettings = false
          failed()
        }
      })
}

/**
 * Explains a refused camera permission and, once Android stops asking, links to the app settings.
 * Shows nothing while the permission was not refused.
 */
@Composable
internal fun CameraPermissionDenied(permission: CameraPermission) {
  if (!permission.denied) return
  val context = LocalContext.current
  Text(stringResource(R.string.photo_picker_camera_denied), color = MaterialTheme.colorScheme.error)
  val activity = context.findActivity()
  if (activity != null &&
      !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)) {
    TextButton(onClick = permission.openSettings) {
      Text(stringResource(R.string.photo_picker_camera_settings))
    }
  }
}

/** Whether the app may use the camera. */
internal fun Context.hasCameraPermission() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
