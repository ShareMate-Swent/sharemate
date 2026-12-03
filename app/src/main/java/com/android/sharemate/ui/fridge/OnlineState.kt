// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.sharemate.model.receipt.receiptConnectivity

/**
 * Whether the device has a validated network connection, or null while that is not known yet. It is
 * a hint for the screen (policy 4.1), never proof that Firestore received a write. It reads the
 * only network state the app has, the one of the receipts screen, until one class decides it for
 * every screen.
 */
@Composable
fun rememberIsOnline(): Boolean? {
  val context = LocalContext.current.applicationContext
  val online by
      remember(context) { receiptConnectivity(context) }
          .collectAsStateWithLifecycle(initialValue = null)
  return online
}
