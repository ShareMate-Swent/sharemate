// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Where [SyncStatusMonitor] reads the state of the device network. */
fun interface NetworkStatusSource {
  /**
   * Whether the device has a validated network: true or false, or null when the state cannot be
   * read. Connectivity is a UI hint, never proof that Firestore received or accepted a write.
   */
  fun validated(): Flow<Boolean?>
}

/**
 * Reads the Android network state with a default network callback. An unavailable service or a
 * failure to register the callback is logged and reported as null, which the monitor handles by
 * falling back to the snapshot metadata.
 *
 * @param context Any context; only the application services are used.
 * @param logError Receives the failure that made the state unreadable.
 */
class AndroidNetworkStatusSource(
    private val context: Context,
    private val logError: SyncErrorLogger,
) : NetworkStatusSource {
  override fun validated(): Flow<Boolean?> =
      callbackFlow {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            if (manager == null) {
              unreadable(IllegalStateException(MISSING_SERVICE))
              return@callbackFlow
            }
            try {
              observe(manager)
            } catch (error: RuntimeException) {
              unreadable(error)
            }
          }
          .distinctUntilChanged()

  private suspend fun ProducerScope<Boolean?>.observe(manager: ConnectivityManager) {
    val stateLock = Any()
    var receivedCallback = false
    var latestNetwork: Network? = null
    var latestLost = false
    val callback =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            synchronized(stateLock) {
              latestNetwork = network
              latestLost = false
              receivedCallback = true
            }
          }

          override fun onLost(network: Network) {
            synchronized(stateLock) {
              if (latestNetwork != null && latestNetwork != network) return
              latestNetwork = network
              latestLost = true
              receivedCallback = true
              trySend(false)
            }
          }

          override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            synchronized(stateLock) {
              if (latestNetwork != null && (latestNetwork != network || latestLost)) return
              latestNetwork = network
              receivedCallback = true
              trySend(capabilities.isValidated())
            }
          }
        }
    manager.registerDefaultNetworkCallback(callback)
    // Seed the initial state only; callback arguments are authoritative after registration.
    // onAvailable is followed by onCapabilitiesChanged, so it needs no synchronous query.
    val (initialNetwork, capabilities) =
        try {
          val network = manager.activeNetwork
          network to manager.getNetworkCapabilities(network)
        } catch (error: RuntimeException) {
          manager.unregisterNetworkCallback(callback)
          throw error
        }
    synchronized(stateLock) {
      // A callback may arrive while the initial snapshot is being read.
      if (!receivedCallback) {
        latestNetwork = initialNetwork
        trySend(capabilities?.isValidated() == true)
      }
    }
    awaitClose { manager.unregisterNetworkCallback(callback) }
  }

  private fun ProducerScope<Boolean?>.unreadable(error: Throwable) {
    logError(SyncStatusLog.NETWORK_UNREADABLE, error)
    trySend(null)
    close()
  }

  private fun NetworkCapabilities.isValidated() =
      hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

  private companion object {
    const val MISSING_SERVICE = "No ConnectivityManager"
  }
}
