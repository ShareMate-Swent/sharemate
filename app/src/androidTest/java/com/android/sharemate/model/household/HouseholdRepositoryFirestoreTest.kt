// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.utils.FirebaseEmulator
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs against the Firestore emulator with `firestore.rules` enforced, so every operation is
 * performed as the signed-in user it concerns.
 */
@RunWith(AndroidJUnit4::class)
class HouseholdRepositoryFirestoreTest {
  private val firestore = FirebaseEmulator.firestore
  private lateinit var repository: HouseholdRepositoryFirestore

  @Before
  fun setUp() {
    FirebaseEmulator.clear()
    repository = HouseholdRepositoryFirestore(firestore)
  }

  @After
  fun tearDown() {
    FirebaseEmulator.clear()
  }

  @Test
  fun createHouseholdStoresHouseholdAndUpdatesExistingUser() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val userReference = firestore.collection(FirestoreCollections.USERS).document(creatorId)
    Tasks.await(userReference.set(mapOf("uid" to creatorId, "displayName" to "Creator")))

    val household = repository.createHousehold("Home", creatorId)
    val storedHousehold =
        Tasks.await(
                firestore.collection(FirestoreCollections.HOUSEHOLDS).document(household.id).get())
            .toObject(Household::class.java)
    val storedUser = Tasks.await(userReference.get())

    assertTrue(household.id.isNotBlank())
    assertEquals("Home", household.name)
    assertValidInviteCode(household.inviteCode)
    assertEquals(listOf(creatorId), household.memberIds)
    assertEquals(creatorId, household.createdBy)
    assertNotNull(household.createdAt)
    assertEquals(FridgeType.SHARED, household.type)
    assertEquals(
        "SHARED",
        Tasks.await(
                firestore.collection(FirestoreCollections.HOUSEHOLDS).document(household.id).get())
            .getString("type"))
    assertEquals(household, storedHousehold)
    assertEquals(household.id, storedUser.getString("householdId"))
    assertEquals("Creator", storedUser.getString("displayName"))
    assertEquals(household.id, storedHouseholdIdForInviteCode(household.inviteCode))
  }

  @Test
  fun createHouseholdCreatesMissingUserDocumentWithHouseholdId() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("missing-creator")

    val household = repository.createHousehold("New Home", creatorId)
    val userSnapshot =
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(creatorId).get())

    assertTrue(userSnapshot.exists())
    assertEquals(household.id, userSnapshot.getString("householdId"))
  }

  @Test
  fun createPrivateHouseholdPersistsEmptyCodeAndRejectsAnotherUserJoining() = runBlocking {
    val owner = FirebaseEmulator.signInAs("owner")
    val household = repository.createHousehold("My fridge", owner, FridgeType.PRIVATE)
    val snapshot =
        Tasks.await(
            firestore.collection(FirestoreCollections.HOUSEHOLDS).document(household.id).get())
    assertEquals("", household.inviteCode)
    assertEquals("", snapshot.getString("inviteCode"))
    assertEquals(FridgeType.PRIVATE, household.type)
    assertEquals("PRIVATE", snapshot.getString("type"))
    assertEquals(household, snapshot.toObject(Household::class.java))

    val outsider = FirebaseEmulator.signInAs("outsider")
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.joinHousehold(household.inviteCode, outsider) }
    }
    assertUserDocumentDoesNotExist(outsider)
    FirebaseEmulator.signInAs("owner")
    assertEquals(listOf(owner), repository.getHousehold(household.id)?.memberIds)
  }

  @Test
  fun blankNameIsRejectedWithoutWritingAnything() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")

    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.createHousehold(" ", creatorId) }
    }

    assertNull(repository.getHouseholdForUser(creatorId))
    assertUserDocumentDoesNotExist(creatorId)
  }

  @Test
  fun inviteCodeCollisionRetriesWithAnotherCode() = runBlocking {
    val firstCode = InviteCodeGenerator(Random(1234)).generate()
    val otherId = FirebaseEmulator.signInAs("other")
    val existing =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234)))
            .createHousehold("Existing", otherId)
    assertEquals(firstCode, existing.inviteCode)

    val creatorId = FirebaseEmulator.signInAs("creator")
    val created =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234)))
            .createHousehold("Home", creatorId)

    assertNotEquals(firstCode, created.inviteCode)
    assertEquals(existing.id, storedHouseholdIdForInviteCode(firstCode))
    assertEquals(created.id, storedHouseholdIdForInviteCode(created.inviteCode))
  }

  @Test
  fun maximumInviteCodeAttemptsThrows() = runBlocking {
    val otherId = FirebaseEmulator.signInAs("other")
    val existing =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(ConstantRandom()))
            .createHousehold("Existing", otherId)
    val creatorId = FirebaseEmulator.signInAs("creator")
    val repositoryWithRepeatedCode =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(ConstantRandom()))

    assertThrows(IllegalStateException::class.java) {
      runBlocking { repositoryWithRepeatedCode.createHousehold("Home", creatorId) }
    }

    assertEquals(existing.id, storedHouseholdIdForInviteCode(existing.inviteCode))
    assertNull(repository.getHouseholdForUser(creatorId))
    assertUserDocumentDoesNotExist(creatorId)
  }

  @Test
  fun concurrentClaimAfterAvailabilityRetriesAndPreservesWinner() = runBlocking {
    val loser = FirebaseEmulator.signInAs("loser")
    var winner: Household? = null
    var commits = 0
    val retrying =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234))) { batch ->
          if (commits++ == 0) {
            val owner = FirebaseEmulator.signInAs("winner")
            winner =
                HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234)))
                    .createHousehold("Winner", owner)
            FirebaseEmulator.signInAs("loser")
          }
          batch.commit().await()
        }
    val created = retrying.createHousehold("Loser", loser, operationId = "concurrent")
    val won = checkNotNull(winner)
    assertEquals(2, commits)
    assertNotEquals(won.inviteCode, created.inviteCode)
    assertEquals(won.id, storedHouseholdIdForInviteCode(won.inviteCode))
    assertEquals(created.id, storedHouseholdIdForInviteCode(created.inviteCode))
    assertEquals(
        created.id,
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(loser).get())
            .getString("householdId"))
    assertEquals(
        1,
        Tasks.await(
                firestore
                    .collection(FirestoreCollections.HOUSEHOLDS)
                    .whereArrayContains("memberIds", loser)
                    .get())
            .size())
    FirebaseEmulator.signInAs("winner")
    assertEquals(won, repository.getHousehold(won.id))
    assertEquals(
        won.id,
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(won.createdBy).get())
            .getString("householdId"))
  }

  @Test
  fun repeatedConcurrentClaimsExhaustWithoutPartialWrites() = runBlocking {
    val loser = FirebaseEmulator.signInAs("loser")
    val winners = mutableListOf<Household>()
    val winningGenerator = InviteCodeGenerator(Random(1234))
    val retrying =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234))) { batch ->
          val owner = FirebaseEmulator.signInAs("winner")
          winners +=
              HouseholdRepositoryFirestore(firestore, winningGenerator)
                  .createHousehold("Winner", owner)
          FirebaseEmulator.signInAs("loser")
          batch.commit().await()
        }
    assertThrows(IllegalStateException::class.java) {
      runBlocking { retrying.createHousehold("Loser", loser, operationId = "exhausted") }
    }
    assertEquals(10, winners.size)
    assertNull(repository.getHousehold("${loser}:exhausted"))
    assertNull(repository.getHouseholdForUser(loser))
    assertUserDocumentDoesNotExist(loser)
    winners.forEach { assertEquals(it.id, storedHouseholdIdForInviteCode(it.inviteCode)) }
  }

  @Test
  fun lostAcknowledgementAndCancellationReuseCommittedPrivateAndSharedOperations() = runBlocking {
    val owner = FirebaseEmulator.signInAs("owner")
    for (type in FridgeType.entries) {
      for ((suffix, failure) in
          listOf(
              "lost" to
                  FirebaseFirestoreException(
                      "lost ack", FirebaseFirestoreException.Code.UNAVAILABLE),
              "cancel" to CancellationException("cancelled after commit"))) {
        val operation = "${type.name}_$suffix"
        val uncertain =
            HouseholdRepositoryFirestore(
                firestore,
                commitCreation = { batch ->
                  batch.commit().await()
                  throw failure
                })
        assertThrows(Exception::class.java) {
          runBlocking { uncertain.createHousehold("Home", owner, type, operation) }
        }
        val original = repository.createHousehold("Home", owner, type, operation)
        repeat(3) {
          assertEquals(original, repository.createHousehold("Home", owner, type, operation))
        }
        assertEquals("${owner}:$operation", original.id)
        if (type == FridgeType.SHARED) {
          assertEquals(original.id, storedHouseholdIdForInviteCode(original.inviteCode))
        }
      }
    }
    assertEquals(
        4,
        Tasks.await(
                firestore
                    .collection(FirestoreCollections.HOUSEHOLDS)
                    .whereArrayContains("memberIds", owner)
                    .get(Source.SERVER))
            .size())
    val old = repository.createHousehold("Home", owner, FridgeType.SHARED, "SHARED_lost")
    val newer = repository.createHousehold("New", owner, operationId = "deliberate")
    assertEquals(old, repository.createHousehold("Home", owner, FridgeType.SHARED, "SHARED_lost"))
    assertEquals(
        newer.id,
        Tasks.await(
                firestore.collection(FirestoreCollections.USERS).document(owner).get(Source.SERVER))
            .getString("householdId"))
  }

  @Test
  fun unrelatedDeniedCommitIsNotRetriedOrPartiallyWritten() = runBlocking {
    val owner = FirebaseEmulator.signInAs("owner")
    var commits = 0
    val unauthorized =
        HouseholdRepositoryFirestore(firestore, InviteCodeGenerator(Random(1234))) { batch ->
          commits++
          batch.commit().await()
        }
    val failure =
        assertThrows(FirebaseFirestoreException::class.java) {
          runBlocking {
            unauthorized.createHousehold("Forged", "another-user", operationId = "forged")
          }
        }
    assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, failure.code)
    assertEquals(1, commits)
    assertNull(repository.getHousehold("another-user:forged"))
    assertFalse(
        Tasks.await(
                firestore
                    .collection(FirestoreCollections.INVITE_CODES)
                    .document(InviteCodeGenerator(Random(1234)).generate())
                    .get(Source.SERVER))
            .exists())
    assertUserDocumentDoesNotExist(owner)
  }

  @Test
  fun identicalPrivateReplayCannotRelinkProfileAfterNewerCreation() = runBlocking {
    val owner = FirebaseEmulator.signInAs("owner")
    var newerId: String? = null
    val overlapping =
        HouseholdRepositoryFirestore(
            firestore,
            commitCreation = { batch ->
              batch.commit().await()
              val original = checkNotNull(repository.getHousehold("$owner:overlap"))
              newerId = repository.createHousehold("New", owner, FridgeType.PRIVATE, "newer").id
              // A paused same-operation request can carry exactly the already-committed payload.
              firestore
                  .batch()
                  .set(
                      firestore.collection(FirestoreCollections.HOUSEHOLDS).document(original.id),
                      original)
                  .set(
                      firestore.collection(FirestoreCollections.USERS).document(owner),
                      mapOf("householdId" to original.id),
                      com.google.firebase.firestore.SetOptions.merge())
                  .commit()
                  .await()
              error("Identical private replay must be rejected by the rules")
            })
    val reconciled = overlapping.createHousehold("Old", owner, FridgeType.PRIVATE, "overlap")
    assertEquals("$owner:overlap", reconciled.id)
    assertEquals(
        newerId,
        Tasks.await(
                firestore.collection(FirestoreCollections.USERS).document(owner).get(Source.SERVER))
            .getString("householdId"))
    assertEquals(
        reconciled, repository.createHousehold("Old", owner, FridgeType.PRIVATE, "overlap"))
  }

  @Test
  fun joinHouseholdWithValidCodeAddsMemberAndUpdatesUser() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")

    val joined = repository.joinHousehold(created.inviteCode, memberId)
    val storedUser =
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(memberId).get())

    assertEquals(listOf(creatorId, memberId), joined.memberIds)
    assertEquals(created.id, storedUser.getString("householdId"))
    assertEquals(joined, repository.getHousehold(created.id))
  }

  @Test
  fun joiningTwiceListsTheMemberOnceAndKeepsTheProfileLink() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")

    val first = repository.joinHousehold(created.inviteCode, memberId)
    val second = repository.joinHousehold(created.inviteCode, memberId)

    assertEquals(listOf(creatorId, memberId), first.memberIds)
    assertEquals(first, second)
    assertEquals(
        created.id,
        Tasks.await(
                firestore
                    .collection(FirestoreCollections.USERS)
                    .document(memberId)
                    .get(Source.SERVER))
            .getString("householdId"))
  }

  @Test
  fun joinHouseholdAcceptsLowercaseCodeAndSurroundingSpaces() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")

    val joined = repository.joinHousehold("  ${created.inviteCode.lowercase()}  ", memberId)
    val storedHousehold =
        Tasks.await(
                firestore.collection(FirestoreCollections.HOUSEHOLDS).document(created.id).get())
            .toObject(Household::class.java)
    val storedUser =
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(memberId).get())

    assertEquals(listOf(creatorId, memberId), joined.memberIds)
    assertEquals(listOf(creatorId, memberId), storedHousehold?.memberIds)
    assertEquals(created.id, storedUser.getString("householdId"))
  }

  @Test
  fun joinHouseholdWithUnknownCodeThrowsWithoutWriting() = runBlocking {
    val memberId = FirebaseEmulator.signInAs("member")

    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.joinHousehold("UNKNOWN", memberId) }
    }

    assertNull(repository.getHouseholdForUser(memberId))
    assertUserDocumentDoesNotExist(memberId)
  }

  @Test
  fun joiningHouseholdAlreadyContainingUserDoesNotDuplicateMember() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)

    val joined = repository.joinHousehold(created.inviteCode, creatorId)
    val storedHousehold =
        Tasks.await(
                firestore.collection(FirestoreCollections.HOUSEHOLDS).document(created.id).get())
            .toObject(Household::class.java)
    val storedUser =
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(creatorId).get())

    assertEquals(created, joined)
    assertEquals(listOf(creatorId), joined.memberIds)
    assertEquals(listOf(creatorId), storedHousehold?.memberIds)
    assertEquals(created.id, storedUser.getString("householdId"))
  }

  @Test
  fun leaveHouseholdRemovesMemberAndUnlinksProfile() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")
    repository.joinHousehold(created.inviteCode, memberId)

    repository.leaveHousehold(memberId)
    val storedUser =
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(memberId).get())

    assertNull(repository.getHouseholdForUser(memberId))
    assertTrue(storedUser.exists())
    assertFalse(storedUser.contains("householdId"))
    assertFalse(storedUser.contains("joinCode"))
    FirebaseEmulator.signInAs("creator")
    assertEquals(listOf(creatorId), repository.getHousehold(created.id)?.memberIds)
  }

  @Test
  fun leavingOfflineFailsAndLeavesNoQueuedWriteSoTheUserIsStillAMemberAfterReconnecting() =
      runBlocking {
        val creatorId = FirebaseEmulator.signInAs("creator")
        val created = repository.createHousehold("Home", creatorId)
        val memberId = FirebaseEmulator.signInAs("member")
        repository.joinHousehold(created.inviteCode, memberId)
        val leave = LeaveHouseholdAction(repository, LeaveHouseholdAction.LEAVE_TIMEOUT_MS)

        Tasks.await(firestore.disableNetwork())
        try {
          assertThrows(Exception::class.java) { runBlocking { leave(memberId) } }
        } finally {
          Tasks.await(firestore.enableNetwork())
        }
        Tasks.await(firestore.waitForPendingWrites())

        val household =
            Tasks.await(
                firestore
                    .collection(FirestoreCollections.HOUSEHOLDS)
                    .document(created.id)
                    .get(Source.SERVER))
        val profile =
            Tasks.await(
                firestore
                    .collection(FirestoreCollections.USERS)
                    .document(memberId)
                    .get(Source.SERVER))
        assertTrue((household.get("memberIds") as List<*>).contains(memberId))
        assertEquals(created.id, profile.getString("householdId"))
      }

  @Test
  fun leavingAgainOnlineAfterAnOfflineFailureSucceeds() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")
    repository.joinHousehold(created.inviteCode, memberId)
    Tasks.await(firestore.disableNetwork())
    try {
      assertThrows(Exception::class.java) { runBlocking { repository.leaveHousehold(memberId) } }
    } finally {
      Tasks.await(firestore.enableNetwork())
    }

    repository.leaveHousehold(memberId)
    repository.leaveHousehold(memberId)

    assertNull(repository.getHouseholdForUser(memberId))
  }

  @Test
  fun afterLeavingOnlineAnOfflineLookupIsAnsweredByTheStaleCacheAndTheFilterHidesIt() =
      runBlocking {
        val creatorId = FirebaseEmulator.signInAs("creator")
        val created = repository.createHousehold("Home", creatorId)
        val memberId = FirebaseEmulator.signInAs("member")
        repository.joinHousehold(created.inviteCode, memberId)
        val filter = LeftHouseholdFilter(repository, repository, LeftHouseholdMemory())

        filter.leaveHousehold(memberId)
        Tasks.await(firestore.disableNetwork())
        try {
          val lookup = repository.lookupHouseholdForUser(memberId)
          assertTrue(lookup.fromCache)
          assertEquals(created.id, lookup.household?.id)
          assertNull(filter.getHouseholdForUser(memberId))
        } finally {
          Tasks.await(firestore.enableNetwork())
        }
      }

  @Test
  fun afterRejoiningTheSameHouseholdAnOfflineLookupShowsItAgain() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)
    val memberId = FirebaseEmulator.signInAs("member")
    repository.joinHousehold(created.inviteCode, memberId)
    val filter = LeftHouseholdFilter(repository, repository, LeftHouseholdMemory())
    filter.leaveHousehold(memberId)
    filter.joinHousehold(created.inviteCode, memberId)

    Tasks.await(firestore.disableNetwork())
    try {
      assertEquals(created.id, filter.getHouseholdForUser(memberId)?.id)
    } finally {
      Tasks.await(firestore.enableNetwork())
    }
  }

  @Test
  fun lastMemberCanLeaveAndJoinAgainWithTheSameCode() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val created = repository.createHousehold("Home", creatorId)

    repository.leaveHousehold(creatorId)

    assertNull(repository.getHouseholdForUser(creatorId))
    assertEquals(created.id, storedHouseholdIdForInviteCode(created.inviteCode))
    val rejoined = repository.joinHousehold(created.inviteCode, creatorId)
    assertEquals(listOf(creatorId), rejoined.memberIds)
  }

  @Test
  fun leavingClearsProfileLinkToHouseholdThatNoLongerListsTheUser() = runBlocking {
    val userId = FirebaseEmulator.signInAs("outsider")
    val userReference = firestore.collection(FirestoreCollections.USERS).document(userId)
    Tasks.await(userReference.set(mapOf("displayName" to "Outsider", "householdId" to "gone")))

    repository.leaveHousehold(userId)
    val storedUser = Tasks.await(userReference.get())

    assertFalse(storedUser.contains("householdId"))
    assertEquals("Outsider", storedUser.getString("displayName"))
  }

  @Test
  fun leavingWithoutHouseholdWritesNothingAndBlankUserIsRejected() = runBlocking {
    val userId = FirebaseEmulator.signInAs("outsider")
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { repository.leaveHousehold(" ") }
    }

    repository.leaveHousehold(userId)

    assertUserDocumentDoesNotExist(userId)
  }

  @Test
  fun householdLookupsReturnHouseholdOrNull() = runBlocking {
    val creatorId = FirebaseEmulator.signInAs("creator")
    val household = repository.createHousehold("Home", creatorId)

    assertEquals(household, repository.getHousehold(household.id))
    assertEquals(household, repository.getHouseholdForUser(creatorId))
    assertNull(repository.getHousehold("unknown"))

    val outsiderId = FirebaseEmulator.signInAs("outsider")
    assertNull(repository.getHouseholdForUser(outsiderId))
  }

  @Test
  fun firestoreTaskAdapterPropagatesFailure() {
    val unavailableApp =
        FirebaseApp.initializeApp(
            InstrumentationRegistry.getInstrumentation().targetContext,
            FirebaseOptions.Builder()
                .setApplicationId("1:694271493315:android:unavailable")
                .setProjectId("sharemate-swent")
                .build(),
            UNAVAILABLE_APP_NAME)
    val unavailableFirestore = FirebaseFirestore.getInstance(unavailableApp)
    unavailableFirestore.useEmulator(FirebaseEmulator.HOST, UNAVAILABLE_FIRESTORE_PORT)
    val unavailableRepository = HouseholdRepositoryFirestore(unavailableFirestore)

    assertThrows(Exception::class.java) {
      runBlocking { unavailableRepository.getHousehold("unknown") }
    }
  }

  private fun assertValidInviteCode(code: String) {
    assertEquals(6, code.length)
    assertTrue(code.all { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" })
  }

  /** Must be called while signed in as [userId], the only user allowed to read that document. */
  private fun assertUserDocumentDoesNotExist(userId: String) {
    assertFalse(
        Tasks.await(firestore.collection(FirestoreCollections.USERS).document(userId).get())
            .exists())
  }

  private fun storedHouseholdIdForInviteCode(inviteCode: String): String? =
      Tasks.await(
              firestore.collection(FirestoreCollections.INVITE_CODES).document(inviteCode).get())
          .getString("householdId")

  private class ConstantRandom : Random() {
    override fun nextBits(bitCount: Int): Int = 0
  }

  private companion object {
    const val UNAVAILABLE_FIRESTORE_PORT = 18080
    const val UNAVAILABLE_APP_NAME = "unavailable-firestore-test"
  }
}
