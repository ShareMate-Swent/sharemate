// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify

/** Checks the configured cache and the fallback when Firestore has already started. */
class FirestoreCacheConfiguratorTest {
  @Test
  fun appliesPersistentCacheWithNamedSizeOnlyOnce() {
    val firestore = mock(FirebaseFirestore::class.java)
    val failures = mutableListOf<IllegalStateException>()
    val configurator = FirestoreCacheConfigurator(firestore, failures::add)

    configurator.configure()
    configurator.configure()

    val settings = ArgumentCaptor.forClass(FirebaseFirestoreSettings::class.java)
    verify(firestore, times(1)).firestoreSettings = settings.capture()
    val cache = settings.value.cacheSettings
    assertTrue(cache is PersistentCacheSettings)
    assertEquals(FIRESTORE_CACHE_SIZE_BYTES, (cache as PersistentCacheSettings).sizeBytes)
    assertTrue(failures.isEmpty())
  }

  @Test
  fun logsLateConfigurationFailureWithoutRetryingOrCrashing() {
    val firestore = mock(FirebaseFirestore::class.java)
    val failure = IllegalStateException("Firestore already started")
    doThrow(failure).`when`(firestore).firestoreSettings = org.mockito.ArgumentMatchers.any()
    val failures = mutableListOf<IllegalStateException>()
    val configurator = FirestoreCacheConfigurator(firestore, failures::add)

    configurator.configure()
    configurator.configure()

    verify(firestore, times(1)).firestoreSettings = org.mockito.ArgumentMatchers.any()
    assertSame(failure, failures.single())
  }
}
