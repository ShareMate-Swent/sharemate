// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the in-memory store keeps the contract of `DeletedHouseholdStore` that tests rely on. */
class InMemoryDeletedHouseholdStoreTest {
  private val store = InMemoryDeletedHouseholdStore()

  @Test
  fun nothingIsDeletedUntilItIsMarked() = runTest { assertFalse(store.isDeleted(USER, HOUSEHOLD)) }

  @Test
  fun aMarkedHouseholdIsDeletedForThatAccountOnly() = runTest {
    store.markDeleted(USER, HOUSEHOLD)

    assertTrue(store.isDeleted(USER, HOUSEHOLD))
    assertFalse(store.isDeleted(OTHER_USER, HOUSEHOLD))
    assertFalse(store.isDeleted(USER, OTHER_HOUSEHOLD))
  }

  @Test
  fun markingTwiceKeepsTheHouseholdDeleted() = runTest {
    store.markDeleted(USER, HOUSEHOLD)
    store.markDeleted(USER, HOUSEHOLD)

    assertTrue(store.isDeleted(USER, HOUSEHOLD))
  }

  private companion object {
    const val USER = "user-1"
    const val OTHER_USER = "user-2"
    const val HOUSEHOLD = "home-1"
    const val OTHER_HOUSEHOLD = "home-2"
  }
}
