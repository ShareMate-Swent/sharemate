// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.household

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests of [LeftHouseholdMemory]: one entry per user and household. */
class LeftHouseholdMemoryTest {
  private val memory = LeftHouseholdMemory()

  @Test
  fun nothingIsRemembered() {
    assertFalse(memory.hasLeft(USER, HOME))
  }

  @Test
  fun rememberedHouseholdIsLeftOnlyForThatUser() {
    memory.remember(USER, HOME)

    assertTrue(memory.hasLeft(USER, HOME))
    assertFalse(memory.hasLeft(OTHER_USER, HOME))
  }

  @Test
  fun rememberedHouseholdIsLeftOnlyForThatHousehold() {
    memory.remember(USER, HOME)

    assertFalse(memory.hasLeft(USER, OTHER_HOME))
  }

  @Test
  fun forgetClearsOnlyThatEntry() {
    memory.remember(USER, HOME)
    memory.remember(OTHER_USER, HOME)

    memory.forget(USER, HOME)

    assertFalse(memory.hasLeft(USER, HOME))
    assertTrue(memory.hasLeft(OTHER_USER, HOME))
  }

  @Test
  fun forgetWithoutEntryChangesNothing() {
    memory.forget(USER, HOME)

    assertFalse(memory.hasLeft(USER, HOME))
  }

  @Test
  fun rememberingTwiceIsHarmless() {
    memory.remember(USER, HOME)
    memory.remember(USER, HOME)
    memory.forget(USER, HOME)

    assertFalse(memory.hasLeft(USER, HOME))
  }

  private companion object {
    const val USER = "alice"
    const val OTHER_USER = "bob"
    const val HOME = "home-1"
    const val OTHER_HOME = "home-2"
  }
}
