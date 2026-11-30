// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate

import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq

/**
 * Mockito `any()` matcher usable where Kotlin declares the parameter non-null, such as the CameraX
 * 1.4+ APIs, which are written in Kotlin.
 *
 * Mockito's own `any()` returns `null`, which Kotlin rejects at the call site before the stubbing
 * can run. This registers the matcher and hands back a placeholder the mocked method never reads.
 */
@Suppress("UNCHECKED_CAST")
fun <T> anyK(): T {
  any<T>()
  return null as T
}

/**
 * Mockito `eq()` matcher usable where Kotlin declares the parameter non-null.
 *
 * Mockito's own `eq()` returns `null`, which Kotlin rejects at the call site. This registers the
 * matcher and returns [value] itself, so the argument is never null.
 */
fun <T> eqK(value: T): T {
  eq(value)
  return value
}
