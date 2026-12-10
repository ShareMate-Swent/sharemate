// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate

import com.android.sharemate.model.household.DeletedHouseholdStore

/**
 * [DeletedHouseholdStore] kept in memory, whose reads and writes finish without leaving the calling
 * thread.
 *
 * The real store reads the disk on `Dispatchers.IO`, which Compose does not wait for: a test that
 * asserts right after sign-in can see the household still loading.
 */
class InMemoryDeletedHouseholdStore : DeletedHouseholdStore {
  private val deleted = mutableSetOf<Pair<String, String>>()

  override suspend fun markDeleted(userId: String, householdId: String) {
    deleted += userId to householdId
  }

  override suspend fun isDeleted(userId: String, householdId: String): Boolean =
      (userId to householdId) in deleted
}

/**
 * [MainActivity] wired with an [InMemoryDeletedHouseholdStore], so the household is resolved before
 * Compose reports idle.
 *
 * Robolectric only launches activities it knows: [FirebaseAuthTestRule] registers this one.
 */
open class ImmediateStoreMainActivity : MainActivity() {
  // Keep existing navigation tests deterministic; recovery tests override these boundaries.
  override fun recipeConnectivity(): kotlinx.coroutines.flow.Flow<Boolean?> =
      kotlinx.coroutines.flow.flowOf(true)

  override fun createRecipePreviewStore(
      userId: String,
      householdId: String
  ): com.android.sharemate.model.recipes.RecipePreviewStore =
      com.android.sharemate.model.recipes.NoRecipePreviewStore

  override fun createDeletedHouseholdStore(): DeletedHouseholdStore =
      InMemoryDeletedHouseholdStore()
}
