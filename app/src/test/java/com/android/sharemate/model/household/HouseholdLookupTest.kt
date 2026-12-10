// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import com.android.sharemate.model.FirestoreCollections
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests of [HouseholdRepositoryFirestore.lookupHouseholdForUser]: it says whether the server or the
 * local cache answered, and [HouseholdRepositoryFirestore.getHouseholdForUser] is unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HouseholdLookupTest {
  private val firestore = mock(FirebaseFirestore::class.java)
  private val households = mock(CollectionReference::class.java)
  private val query = mock(Query::class.java)
  private val snapshot = mock(QuerySnapshot::class.java)
  private val metadata = mock(SnapshotMetadata::class.java)
  private val repository = HouseholdRepositoryFirestore(firestore)
  private val home = Household(id = HOME_ID, name = "Home", memberIds = listOf(USER))

  init {
    `when`(firestore.collection(FirestoreCollections.HOUSEHOLDS)).thenReturn(households)
    `when`(households.whereArrayContains(HouseholdFields.MEMBER_IDS, USER)).thenReturn(query)
    `when`(query.limit(1)).thenReturn(query)
    `when`(query.get()).thenReturn(Tasks.forResult(snapshot))
    `when`(snapshot.metadata).thenReturn(metadata)
  }

  private fun answer(fromCache: Boolean, household: Household?) {
    `when`(metadata.isFromCache).thenReturn(fromCache)
    val document = mock(DocumentSnapshot::class.java)
    `when`(document.toObject(Household::class.java)).thenReturn(household)
    `when`(snapshot.documents).thenReturn(if (household == null) emptyList() else listOf(document))
  }

  @Test
  fun serverAnswerIsNotFromCache() = runBlocking {
    answer(fromCache = false, household = home)

    val lookup = repository.lookupHouseholdForUser(USER)

    assertEquals(home, lookup.household)
    assertFalse(lookup.fromCache)
  }

  @Test
  fun cacheAnswerIsFromCache() = runBlocking {
    answer(fromCache = true, household = home)

    val lookup = repository.lookupHouseholdForUser(USER)

    assertEquals(home, lookup.household)
    assertTrue(lookup.fromCache)
  }

  @Test
  fun noHouseholdGivesNullWhateverTheSource() = runBlocking {
    answer(fromCache = true, household = null)

    assertNull(repository.lookupHouseholdForUser(USER).household)
  }

  @Test
  fun getHouseholdForUserReturnsTheHousehold() = runBlocking {
    answer(fromCache = true, household = home)

    assertEquals(home, repository.getHouseholdForUser(USER))
  }

  @Test
  fun failedQueryIsThrown() {
    `when`(query.get())
        .thenReturn(Tasks.forException(FirebaseFirestoreException("unavailable", Code.UNAVAILABLE)))

    assertThrows(FirebaseFirestoreException::class.java) {
      runBlocking { repository.lookupHouseholdForUser(USER) }
    }
  }

  private companion object {
    const val USER = "alice"
    const val HOME_ID = "home-1"
  }
}
