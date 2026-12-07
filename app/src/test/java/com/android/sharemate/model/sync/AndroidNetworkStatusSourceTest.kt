// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidNetworkStatusSourceTest {
  @Test
  fun validatedCallbackWinsWhenSynchronousNetworkQueryIsStillNull() = runTest {
    val fixture = ConnectivityFixture()
    val states = mutableListOf<Boolean?>()
    val job = backgroundScope.launch { fixture.source().validated().collect { states += it } }
    runCurrent()
    assertEquals(listOf(false), states)

    // Android has delivered validation, but activeNetwork still returns null.
    fixture.callback.onAvailable(fixture.network)
    runCurrent()
    assertEquals(listOf(false), states)
    fixture.callback.onCapabilitiesChanged(fixture.network, fixture.validatedCapabilities)
    runCurrent()
    assertEquals(listOf(false, true), states)
    job.cancel()
  }

  @Test
  fun lostCallbackWinsWhenSynchronousQueryStillReportsValidatedNetwork() = runTest {
    val fixture = ConnectivityFixture()
    `when`(fixture.manager.activeNetwork).thenReturn(fixture.network)
    `when`(fixture.manager.getNetworkCapabilities(fixture.network))
        .thenReturn(fixture.validatedCapabilities)
    val states = mutableListOf<Boolean?>()
    backgroundScope.launch { fixture.source().validated().collect { states += it } }
    runCurrent()
    assertEquals(listOf(true), states)

    fixture.callback.onLost(fixture.network)
    runCurrent()
    assertEquals(listOf(true, false), states)
  }

  @Test
  fun callbackDuringInitialQueryIsNotOverwrittenByStaleSnapshot() = runTest {
    val fixture = ConnectivityFixture()
    `when`(fixture.manager.activeNetwork).thenAnswer {
      fixture.callback.onCapabilitiesChanged(fixture.network, fixture.validatedCapabilities)
      null
    }
    val states = mutableListOf<Boolean?>()
    backgroundScope.launch { fixture.source().validated().collect { states += it } }
    runCurrent()
    assertEquals(listOf(true), states)
  }

  @Test
  fun connectionChangesAreObservedAndCallbackIsReleased() = runTest {
    val context = mock(Context::class.java)
    val manager = mock(ConnectivityManager::class.java)
    val network = mock(Network::class.java)
    val capabilities = mock(NetworkCapabilities::class.java)
    `when`(context.getSystemService(ConnectivityManager::class.java)).thenReturn(manager)
    lateinit var callback: ConnectivityManager.NetworkCallback
    doAnswer {
          callback = it.getArgument(0)
          null
        }
        .`when`(manager)
        .registerDefaultNetworkCallback(any(ConnectivityManager.NetworkCallback::class.java))
    val states = mutableListOf<Boolean?>()
    val job = launch {
      AndroidNetworkStatusSource(context) { _, _ -> }.validated().collect { states += it }
    }
    runCurrent()
    assertEquals(listOf(false), states)
    `when`(manager.activeNetwork).thenReturn(network)
    `when`(manager.getNetworkCapabilities(network)).thenReturn(capabilities)
    `when`(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        .thenReturn(true)
    callback.onCapabilitiesChanged(network, capabilities)
    runCurrent()
    callback.onAvailable(network)
    runCurrent()
    assertEquals(listOf(false, true), states)
    `when`(manager.activeNetwork).thenReturn(null)
    callback.onLost(network)
    runCurrent()
    assertEquals(listOf(false, true, false), states)
    job.cancel()
    runCurrent()
    verify(manager).unregisterNetworkCallback(callback)
  }

  @Test
  fun unavailableServiceIsUnknownRatherThanOfflineAndIsLogged() = runTest {
    val states = mutableListOf<Boolean?>()
    val errors = mutableListOf<Pair<String, Throwable>>()
    AndroidNetworkStatusSource(mock(Context::class.java)) { m, e -> errors += m to e }
        .validated()
        .collect { states += it }
    assertEquals(listOf<Boolean?>(null), states)
    assertEquals(listOf(SyncStatusLog.NETWORK_UNREADABLE), errors.map { it.first })
  }

  @Test
  fun refusedRegistrationIsUnknownAndLogged() = runTest {
    val fixture = ConnectivityFixture()
    doThrow(SecurityException("no permission"))
        .`when`(fixture.manager)
        .registerDefaultNetworkCallback(any(ConnectivityManager.NetworkCallback::class.java))
    val states = mutableListOf<Boolean?>()
    fixture.source().validated().collect { states += it }
    assertEquals(listOf<Boolean?>(null), states)
    assertEquals(listOf(SyncStatusLog.NETWORK_UNREADABLE), fixture.errors.map { it.first })
    assertTrue(fixture.errors.single().second is SecurityException)
  }

  @Test
  fun failingInitialQueryReleasesTheCallbackAndIsUnknown() = runTest {
    val fixture = ConnectivityFixture()
    `when`(fixture.manager.activeNetwork).thenThrow(SecurityException("no permission"))
    val states = mutableListOf<Boolean?>()
    fixture.source().validated().collect { states += it }
    assertEquals(listOf<Boolean?>(null), states)
    verify(fixture.manager).unregisterNetworkCallback(fixture.callback)
    assertEquals(1, fixture.errors.size)
  }

  @Test
  fun oldNetworkCallbacksCannotOverrideTheReplacementOrResurrectALostNetwork() = runTest {
    val fixture = ConnectivityFixture()
    val states = mutableListOf<Boolean?>()
    backgroundScope.launch { fixture.source().validated().collect { states += it } }
    runCurrent()
    fixture.callback.onAvailable(fixture.network)
    fixture.callback.onCapabilitiesChanged(fixture.network, fixture.validatedCapabilities)
    runCurrent()
    val replacement = mock(Network::class.java)
    fixture.callback.onAvailable(replacement)
    fixture.callback.onCapabilitiesChanged(replacement, fixture.validatedCapabilities)
    runCurrent()
    fixture.callback.onLost(fixture.network)
    fixture.callback.onCapabilitiesChanged(fixture.network, mock(NetworkCapabilities::class.java))
    runCurrent()
    assertEquals(true, states.last())
    fixture.callback.onLost(replacement)
    fixture.callback.onCapabilitiesChanged(replacement, fixture.validatedCapabilities)
    runCurrent()
    assertEquals(false, states.last())
  }

  @Test
  fun lossDuringInitialQueryIsNotReplacedByTheStaleValidatedSnapshot() = runTest {
    val fixture = ConnectivityFixture()
    val states = mutableListOf<Boolean?>()
    `when`(fixture.manager.activeNetwork).thenAnswer {
      fixture.callback.onLost(fixture.network)
      fixture.network
    }
    `when`(fixture.manager.getNetworkCapabilities(fixture.network))
        .thenReturn(fixture.validatedCapabilities)
    backgroundScope.launch { fixture.source().validated().collect { states += it } }
    runCurrent()
    assertEquals(listOf(false), states)
  }

  private class ConnectivityFixture {
    val context = mock(Context::class.java)
    val manager = mock(ConnectivityManager::class.java)
    val network = mock(Network::class.java)
    val validatedCapabilities = mock(NetworkCapabilities::class.java)
    val errors = mutableListOf<Pair<String, Throwable>>()
    lateinit var callback: ConnectivityManager.NetworkCallback

    fun source() = AndroidNetworkStatusSource(context) { m, e -> errors += m to e }

    init {
      `when`(context.getSystemService(ConnectivityManager::class.java)).thenReturn(manager)
      `when`(validatedCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
          .thenReturn(true)
      doAnswer {
            callback = it.getArgument(0)
            null
          }
          .`when`(manager)
          .registerDefaultNetworkCallback(any(ConnectivityManager.NetworkCallback::class.java))
    }
  }
}
