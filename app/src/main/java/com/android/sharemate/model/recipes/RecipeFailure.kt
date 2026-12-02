// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

/** Shared domain failures. Unknown provider recovery times remain unknown. */
enum class RecipeFailureReason(val retryable: Boolean = false) {
  OFFLINE(true),
  NETWORK(true),
  TIMEOUT(true),
  AUTHENTICATION,
  ACCESS,
  INVALID_REQUEST,
  INVALID_ID,
  NOT_FOUND,
  SERVICE(true),
  MALFORMED(true),
  COOLDOWN,
  DAILY_QUOTA,
  PROJECT_QUOTA,
  PROVIDER_QUOTA,
  QUOTA,
  CONFIGURATION,
  UNKNOWN(true)
}

data class RecipeFailure(
    val reason: RecipeFailureReason,
    val retryAfterMillis: Long? = null,
    val resetAtEpochMillis: Long? = null,
) {
  val offersRetry: Boolean
    get() =
        reason.retryable ||
            (reason in
                setOf(
                    RecipeFailureReason.COOLDOWN,
                    RecipeFailureReason.DAILY_QUOTA,
                    RecipeFailureReason.PROJECT_QUOTA) && retryAfterMillis != null)
}

/** Wall time is presentation only; retry gates use monotonic elapsed time. */
interface RecipeClock {
  fun wallTimeMillis(): Long

  fun elapsedTimeMillis(): Long
}

object SystemRecipeClock : RecipeClock {
  override fun wallTimeMillis() = System.currentTimeMillis()

  override fun elapsedTimeMillis() = android.os.SystemClock.elapsedRealtime()
}

/** Strict allowlist, version and RPC-code matching. Never inspect English exception messages. */
internal fun recipeFailureFromRpc(code: String, details: Any?): RecipeFailure {
  val fallback =
      when (code) {
        "unauthenticated" -> RecipeFailureReason.AUTHENTICATION
        "permission-denied" -> RecipeFailureReason.ACCESS
        "invalid-argument" -> RecipeFailureReason.INVALID_REQUEST
        "not-found" -> RecipeFailureReason.NOT_FOUND
        "deadline-exceeded" -> RecipeFailureReason.TIMEOUT
        "resource-exhausted" -> RecipeFailureReason.QUOTA
        "failed-precondition" -> RecipeFailureReason.CONFIGURATION
        "data-loss" -> RecipeFailureReason.MALFORMED
        else -> RecipeFailureReason.SERVICE
      }
  val row = details as? Map<*, *> ?: return RecipeFailure(fallback)
  if ((row["version"] as? Number)?.toDouble() != 1.0) return RecipeFailure(fallback)
  val reason =
      when (row["reason"]) {
        "authentication" -> RecipeFailureReason.AUTHENTICATION
        "access" -> RecipeFailureReason.ACCESS
        "invalid_request" -> RecipeFailureReason.INVALID_REQUEST
        "not_found" -> RecipeFailureReason.NOT_FOUND
        "timeout" -> RecipeFailureReason.TIMEOUT
        "service" -> RecipeFailureReason.SERVICE
        "malformed" -> RecipeFailureReason.MALFORMED
        "configuration" -> RecipeFailureReason.CONFIGURATION
        "cooldown" -> RecipeFailureReason.COOLDOWN
        "user_daily" -> RecipeFailureReason.DAILY_QUOTA
        "project_daily" -> RecipeFailureReason.PROJECT_QUOTA
        "provider_quota" -> RecipeFailureReason.PROVIDER_QUOTA
        else -> return RecipeFailure(fallback)
      }
  val expected =
      when (reason) {
        RecipeFailureReason.COOLDOWN,
        RecipeFailureReason.DAILY_QUOTA,
        RecipeFailureReason.PROJECT_QUOTA,
        RecipeFailureReason.PROVIDER_QUOTA -> "resource-exhausted"
        RecipeFailureReason.SERVICE -> if (code == "internal") "internal" else "unavailable"
        else -> code.takeIf { fallback == reason }
      }
  if (expected != code) return RecipeFailure(fallback)
  fun integer(key: String): Long? =
      (row[key] as? Number)
          ?.toDouble()
          ?.takeIf {
            it.isFinite() && it >= 0 && it <= 9007199254740991.0 && it == it.toLong().toDouble()
          }
          ?.toLong()
  val quota = reason in setOf(RecipeFailureReason.DAILY_QUOTA, RecipeFailureReason.PROJECT_QUOTA)
  return RecipeFailure(
      reason,
      if (reason.retryable || quota || reason == RecipeFailureReason.COOLDOWN)
          integer("retryAfterMillis")
      else null,
      if (quota) integer("resetAtEpochMillis") else null)
}
