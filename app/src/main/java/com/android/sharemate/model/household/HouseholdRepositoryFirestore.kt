// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.text.exceeds
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.WriteBatch
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Firestore-backed implementation of [HouseholdRepository]. */
class HouseholdRepositoryFirestore(
    private val firestore: FirebaseFirestore,
    private val inviteCodeGenerator: InviteCodeGenerator = InviteCodeGenerator(),
    private val commitCreation: suspend (WriteBatch) -> Unit = { it.commit().await() }
) : HouseholdRepository, HouseholdLookupSource {

  override suspend fun createHousehold(
      name: String,
      creatorId: String,
      type: FridgeType,
      operationId: String
  ): Household {
    require(name.isNotBlank()) { "Household name must not be blank" }
    require(!name.exceeds(TextLimits.HOUSEHOLD_NAME)) {
      "Household name must have at most ${TextLimits.HOUSEHOLD_NAME} characters"
    }
    require(creatorId.isNotBlank()) { "Creator ID must not be blank" }
    require(operationId.matches(CREATION_OPERATION_ID_PATTERN)) { "Invalid creation operation ID" }
    val householdReference =
        firestore.collection(FirestoreCollections.HOUSEHOLDS).document("$creatorId:$operationId")

    suspend fun reconcile(): Household? {
      val snapshot = householdReference.get(Source.SERVER).await()
      check(!snapshot.metadata.hasPendingWrites()) { "Creation outcome is still pending" }
      if (!snapshot.exists()) return null
      val previous = checkNotNull(snapshot.toObject(Household::class.java))
      require(previous.createdBy == creatorId && previous.name == name && previous.type == type) {
        "Creation operation does not match the original request"
      }
      return previous
    }
    reconcile()?.let {
      return it
    }

    repeat(MAX_INVITE_CODE_ATTEMPTS) {
      val inviteCode = if (type == FridgeType.SHARED) inviteCodeGenerator.generate() else ""
      if (type == FridgeType.SHARED) {
        val existing =
            firestore
                .collection(FirestoreCollections.INVITE_CODES)
                .document(inviteCode)
                .get(Source.SERVER)
                .await()
        if (existing.exists()) return@repeat
      }

      val household =
          Household(
              id = householdReference.id,
              name = name,
              inviteCode = inviteCode,
              memberIds = listOf(creatorId),
              createdBy = creatorId,
              createdAt = Date(),
              type = type)
      val batch = firestore.batch().set(householdReference, household)
      if (type == FridgeType.SHARED) {
        val inviteCodeReference =
            firestore.collection(FirestoreCollections.INVITE_CODES).document(inviteCode)
        batch.set(inviteCodeReference, mapOf(HOUSEHOLD_ID_FIELD to household.id))
      }

      try {
        commitCreation(
            batch.set(
                firestore.collection(FirestoreCollections.USERS).document(creatorId),
                mapOf(HOUSEHOLD_ID_FIELD to household.id),
                SetOptions.merge()))
      } catch (failure: FirebaseFirestoreException) {
        if (failure.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw failure
        // Another caller may have completed this same operation. Reconcile it before deciding
        // whether a shared code was claimed; a denied commit alone is not a collision.
        try {
          reconcile()?.let {
            return it
          }
          if (type != FridgeType.SHARED) throw failure
          val claimed =
              firestore
                  .collection(FirestoreCollections.INVITE_CODES)
                  .document(inviteCode)
                  .get(Source.SERVER)
                  .await()
          check(!claimed.metadata.hasPendingWrites())
          val claimedBy = claimed.getString(HOUSEHOLD_ID_FIELD)
          if (claimedBy.isNullOrBlank() || claimedBy == household.id) throw failure
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          throw failure
        }
        return@repeat
      }
      return household
    }

    throw IllegalStateException("Could not generate a unique household invite code")
  }

  /**
   * Joins the household of [inviteCode]: one transaction reads the code on the server and adds the
   * member, so joining needs the server and queues nothing: offline, or if the connection is lost,
   * the call fails instead of leaving a write that would run later without the user knowing.
   * Repeating it is harmless: the member is added with an array union, so a user who is already a
   * member is not listed twice. The household is then read from the server, as a member, because
   * the rules do not let a non-member read it before.
   *
   * @throws IllegalArgumentException if the code is unknown.
   */
  override suspend fun joinHousehold(inviteCode: String, userId: String): Household {
    require(inviteCode.isNotBlank()) { "Invite code must not be blank" }
    require(userId.isNotBlank()) { "User ID must not be blank" }

    val normalizedCode = inviteCode.trim().uppercase()
    val householdId =
        firestore.runTransaction { joinIn(it, normalizedCode, userId) }.await()
            ?: throw IllegalArgumentException("Invalid invite code")
    return firestore
        .collection(FirestoreCollections.HOUSEHOLDS)
        .document(householdId)
        .get(Source.SERVER)
        .await()
        .toObject(Household::class.java)
        ?: throw IllegalStateException("Household does not exist for invite code")
  }

  /**
   * Reads the invite code, then adds [userId] to the members of its household and links their
   * profile. Returns the household id, or null, with nothing written, when the code is unknown. The
   * household itself is not read: a non-member cannot, and the rules check the join.
   */
  private fun joinIn(transaction: Transaction, code: String, userId: String): String? {
    val codeSnapshot =
        transaction.get(firestore.collection(FirestoreCollections.INVITE_CODES).document(code))
    val householdId = codeSnapshot.getString(HOUSEHOLD_ID_FIELD)
    if (!codeSnapshot.exists() || householdId == null) return null

    transaction.update(
        firestore.collection(FirestoreCollections.HOUSEHOLDS).document(householdId),
        HouseholdFields.MEMBER_IDS,
        FieldValue.arrayUnion(userId))
    // The rules only accept a join that carries the household's invite code, so knowing a
    // household ID is not enough to become a member.
    transaction.set(
        firestore.collection(FirestoreCollections.USERS).document(userId),
        mapOf(HOUSEHOLD_ID_FIELD to householdId, JOIN_CODE_FIELD to code),
        SetOptions.merge())
    return householdId
  }

  override suspend fun leaveHousehold(userId: String) {
    require(userId.isNotBlank()) { "User ID must not be blank" }

    // Read from the server: offline this fails at once, and the answer is never a stale cache.
    val memberships =
        firestore
            .collection(FirestoreCollections.HOUSEHOLDS)
            .whereArrayContains(HouseholdFields.MEMBER_IDS, userId)
            .get(Source.SERVER)
            .await()
    if (memberships.documents.any { it.isPrivate() }) throw PrivateHouseholdLeaveException()

    // A transaction needs the server and queues nothing: if the connection is lost, it fails
    // instead of leaving a write that would run later without the user knowing.
    try {
      firestore
          .runTransaction { transaction -> removeMembership(transaction, memberships, userId) }
          .await()
    } catch (failure: FirebaseFirestoreException) {
      throw failure.cause as? PrivateHouseholdLeaveException ?: failure
    }
  }

  /**
   * Re-reads what the transaction changes, then removes [userId] from the households that still
   * list them and unlinks their profile. Repeating it after it succeeded writes nothing.
   */
  private fun removeMembership(
      transaction: Transaction,
      memberships: QuerySnapshot,
      userId: String
  ) {
    val households = memberships.documents.map { transaction.get(it.reference) }
    if (households.any { it.isPrivate() }) throw PrivateHouseholdLeaveException()
    val userReference = firestore.collection(FirestoreCollections.USERS).document(userId)
    // memberIds is the source of truth, but a profile can still point at a household that no
    // longer lists the user; clear that copy too so both sides agree after leaving.
    val hasStaleProfileLink = transaction.get(userReference).contains(HOUSEHOLD_ID_FIELD)
    val joined = households.filter { it.lists(userId) }
    if (joined.isEmpty() && !hasStaleProfileLink) return

    joined.forEach {
      transaction.update(it.reference, HouseholdFields.MEMBER_IDS, FieldValue.arrayRemove(userId))
    }
    transaction.set(
        userReference,
        mapOf(HOUSEHOLD_ID_FIELD to FieldValue.delete(), JOIN_CODE_FIELD to FieldValue.delete()),
        SetOptions.merge())
  }

  private fun DocumentSnapshot.isPrivate() =
      getString(HouseholdFields.TYPE) == FridgeType.PRIVATE.name

  private fun DocumentSnapshot.lists(userId: String) =
      (get(HouseholdFields.MEMBER_IDS) as? List<*>)?.contains(userId) == true

  override suspend fun getHousehold(householdId: String): Household? {
    val snapshot =
        firestore.collection(FirestoreCollections.HOUSEHOLDS).document(householdId).get().await()
    return if (snapshot.exists()) snapshot.toObject(Household::class.java) else null
  }

  override suspend fun getHouseholdForUser(userId: String): Household? =
      lookupHouseholdForUser(userId).household

  override suspend fun lookupHouseholdForUser(userId: String): HouseholdLookup {
    val snapshot =
        firestore
            .collection(FirestoreCollections.HOUSEHOLDS)
            .whereArrayContains(HouseholdFields.MEMBER_IDS, userId)
            .limit(1)
            .get()
            .await()
    return HouseholdLookup(
        household = snapshot.documents.firstOrNull()?.toObject(Household::class.java),
        fromCache = snapshot.metadata.isFromCache)
  }

  private companion object {
    const val HOUSEHOLD_ID_FIELD = "householdId"
    const val INVITE_CODE_FIELD = "inviteCode"
    const val JOIN_CODE_FIELD = "joinCode"
    const val MAX_INVITE_CODE_ATTEMPTS = 10
    val CREATION_OPERATION_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,128}")
  }
}
