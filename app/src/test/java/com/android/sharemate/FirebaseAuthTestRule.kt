// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.item.Item
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import org.junit.rules.ExternalResource
import org.mockito.ArgumentMatchers.anyString
import org.mockito.MockedStatic
import org.mockito.Mockito.*
import org.robolectric.Shadows.shadowOf

private const val TEST_EMAIL = "student@example.org"

/** Replaces only the Firebase SDK boundary while exercising real application components. */
class FirebaseAuthTestRule(
    private val startSignedIn: Boolean = false,
    private val pendingHouseholdLookup: Boolean = false,
) : ExternalResource() {
  val auth: FirebaseAuth = mock(FirebaseAuth::class.java)
  private var currentUser: FirebaseUser? = null
  private var listener: FirebaseAuth.AuthStateListener? = null
  private lateinit var firebase: MockedStatic<FirebaseAuth>
  private lateinit var firestore: MockedStatic<FirebaseFirestore>
  private lateinit var database: FirebaseFirestore
  private val initialLookup = TaskCompletionSource<QuerySnapshot>()
  val observedHouseholds = mutableListOf<String>()
  val observedUsers = mutableListOf<String>()
  val removedListeners = mutableListOf<String>()
  private val inventory = mutableMapOf<String, List<Item>>()
  private val callbacks = mutableMapOf<String, MutableList<EventListener<QuerySnapshot>>>()

  fun resolveInitialHousehold(
      householdId: String? = "student-home",
      type: FridgeType = FridgeType.SHARED,
      fromCache: Boolean = false,
  ) {
    initialLookup.setResult(householdSnapshot(householdId, "trusted-student-id", type, fromCache))
  }

  fun setHousehold(
      userId: String,
      householdId: String?,
      type: FridgeType = FridgeType.SHARED,
      fromCache: Boolean = false,
  ) {
    val snapshot = householdSnapshot(householdId, userId, type, fromCache)
    `when`(database.collection("households").whereArrayContains("memberIds", userId).limit(1).get())
        .thenReturn(Tasks.forResult(snapshot))
  }

  /** Sets the mock session, including an optional account [email]. */
  fun setSession(userId: String?, email: String? = TEST_EMAIL) {
    currentUser =
        userId?.let {
          mock(FirebaseUser::class.java).also { user ->
            `when`(user.uid).thenReturn(it)
            `when`(user.email).thenReturn(email)
          }
        }
    listener?.onAuthStateChanged(auth)
  }

  /**
   * Emits [items] for [householdId]; the items whose id is in [pendingIds] have a pending write.
   */
  fun emitItems(householdId: String, items: List<Item>, pendingIds: Set<String> = emptySet()) {
    inventory[householdId] = items
    callbacks[householdId]?.toList()?.forEach { it.onEvent(itemSnapshot(items, pendingIds), null) }
  }

  /**
   * Registers [callback] for the fridge of [householdId] and sends it the current inventory. Only
   * the listeners with [track] set are counted in [observedHouseholds], [observedUsers] and
   * [removedListeners]; the sync stream's listener is a second view of the same fridge.
   */
  private fun listen(
      householdId: String,
      userId: String,
      callback: EventListener<QuerySnapshot>,
      track: Boolean
  ): ListenerRegistration {
    if (track) {
      observedHouseholds += householdId
      observedUsers += userId
    }
    callbacks.getOrPut(householdId) { mutableListOf() }.add(callback)
    callback.onEvent(itemSnapshot(inventory[householdId].orEmpty()), null)
    return mock(ListenerRegistration::class.java).also { registration ->
      doAnswer {
            callbacks[householdId]?.remove(callback)
            if (track) removedListeners += householdId
            null
          }
          .`when`(registration)
          .remove()
    }
  }

  private fun householdSnapshot(
      householdId: String?,
      userId: String,
      type: FridgeType = FridgeType.SHARED,
      fromCache: Boolean = false,
  ): QuerySnapshot {
    val snapshot = mock(QuerySnapshot::class.java)
    val documents =
        householdId
            ?.let {
              val document = mock(DocumentSnapshot::class.java)
              `when`(document.toObject(Household::class.java))
                  .thenReturn(Household(id = it, memberIds = listOf(userId), type = type))
              listOf(document)
            }
            .orEmpty()
    `when`(snapshot.documents).thenReturn(documents)
    // The household lookup reads where the answer came from.
    val metadata = mock(SnapshotMetadata::class.java)
    `when`(metadata.isFromCache).thenReturn(fromCache)
    `when`(snapshot.metadata).thenReturn(metadata)
    return snapshot
  }

  private fun itemSnapshot(items: List<Item>, pendingIds: Set<String> = emptySet()): QuerySnapshot {
    val snapshot = mock(QuerySnapshot::class.java)
    val documents =
        items.map { item ->
          mock(DocumentSnapshot::class.java).also { document ->
            `when`(document.id).thenReturn(item.id)
            val metadata = mock(SnapshotMetadata::class.java)
            `when`(metadata.hasPendingWrites()).thenReturn(item.id in pendingIds)
            `when`(document.metadata).thenReturn(metadata)
            `when`(document.getString("name")).thenReturn(item.name)
            `when`(document.getString("ownerId")).thenReturn(item.ownerId)
            `when`(document.getString("householdId")).thenReturn(item.householdId)
            `when`(document.get("category")).thenReturn(item.category?.name)
            `when`(document.get("quantity")).thenReturn(item.quantity.toLong())
            `when`(document.get("status")).thenReturn(item.status.name)
            `when`(document.get("sharing")).thenReturn(item.sharing.name)
          }
        }
    `when`(snapshot.documents).thenReturn(documents)
    return snapshot
  }

  /**
   * Reads the household and the user out of the fridge query: household == X and (sharing == SHARED
   * or ownerId == user). The SDK's filter classes are internal, hence the reflection.
   */
  private fun fridgeQueryOf(filter: Filter): Pair<String, String> {
    fun children(composite: Any): List<Any> {
      val getFilters = composite.javaClass.getMethod("getFilters").apply { isAccessible = true }
      return (getFilters.invoke(composite) as List<*>).filterNotNull()
    }
    fun valueOf(unary: Any, field: String): Any? {
      val getField = unary.javaClass.getMethod("getField").apply { isAccessible = true }
      val getValue = unary.javaClass.getMethod("getValue").apply { isAccessible = true }
      return if (getField.invoke(unary).toString() == field) getValue.invoke(unary) else null
    }
    val (household, sharedOrOwn) = children(filter)
    val (shared, own) = children(sharedOrOwn)
    check(valueOf(shared, "sharing") == "SHARED") { "Expected the SHARED branch" }
    return checkNotNull(valueOf(household, "householdId") as String) to
        checkNotNull(valueOf(own, "ownerId") as String)
  }

  /** The push token document of the signed-in test user, whichever device id is used. */
  fun pushTokenDocument() =
      database
          .collection(FirestoreCollections.USERS)
          .document(TEST_USER_ID)
          .collection(FirestoreCollections.PUSH_TOKENS)
          .document(anyString())

  override fun before() {
    // Robolectric does not run the content provider that normally initializes WorkManager.
    WorkManagerTestInitHelper.initializeTestWorkManager(
        ApplicationProvider.getApplicationContext<Context>())
    val app = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(app.packageManager)
        .addActivityIfNotPresent(ComponentName(app, ImmediateStoreMainActivity::class.java))
    firebase = mockStatic(FirebaseAuth::class.java)
    firebase.`when`<FirebaseAuth> { FirebaseAuth.getInstance() }.thenReturn(auth)
    firestore = mockStatic(FirebaseFirestore::class.java)
    database = mock(FirebaseFirestore::class.java, RETURNS_DEEP_STUBS)
    firestore.`when`<FirebaseFirestore> { FirebaseFirestore.getInstance() }.thenReturn(database)
    `when`(pushTokenDocument().delete()).thenReturn(Tasks.forResult(null))
    `when`(database.collection("items").where(any<Filter>())).thenAnswer { invocation ->
      val (householdId, userId) = fridgeQueryOf(invocation.getArgument<Filter>(0))
      val query = mock(Query::class.java)
      `when`(query.addSnapshotListener(any<EventListener<QuerySnapshot>>())).thenAnswer {
        listen(householdId, userId, it.getArgument<EventListener<QuerySnapshot>>(0), track = true)
      }
      // The fridge sync stream listens with snapshot metadata, like the SDK overload it calls.
      `when`(query.addSnapshotListener(any<MetadataChanges>(), any<EventListener<QuerySnapshot>>()))
          .thenAnswer {
            listen(
                householdId, userId, it.getArgument<EventListener<QuerySnapshot>>(1), track = false)
          }
      query
    }
    val lookupTask =
        if (pendingHouseholdLookup) initialLookup.task
        else Tasks.forResult(householdSnapshot("student-home", "trusted-student-id"))
    `when`(
            database
                .collection("households")
                .whereArrayContains("memberIds", "trusted-student-id")
                .limit(1)
                .get())
        .thenReturn(lookupTask)
    val user = mock(FirebaseUser::class.java)
    `when`(user.uid).thenReturn(TEST_USER_ID)
    `when`(user.email).thenReturn(TEST_EMAIL)
    currentUser = if (startSignedIn) user else null
    `when`(auth.currentUser).thenAnswer { currentUser }
    doAnswer {
          listener = it.getArgument(0)
          listener?.onAuthStateChanged(auth)
          null
        }
        .`when`(auth)
        .addAuthStateListener(any(FirebaseAuth.AuthStateListener::class.java))
    doAnswer {
          currentUser = user
          listener?.onAuthStateChanged(auth)
          Tasks.forResult(mock(AuthResult::class.java))
        }
        .`when`(auth)
        .signInWithEmailAndPassword(TEST_EMAIL, "secret")
    doAnswer {
          currentUser = null
          listener?.onAuthStateChanged(auth)
          null
        }
        .`when`(auth)
        .signOut()
  }

  override fun after() {
    try {
      firestore.close()
    } finally {
      firebase.close()
    }
  }

  companion object {
    /** Id of the user the rule signs in. */
    const val TEST_USER_ID = "trusted-student-id"
  }
}
