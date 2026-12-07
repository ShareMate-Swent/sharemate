// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import android.content.Context
import android.content.SharedPreferences
import androidx.work.WorkManager
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val DEBT_FEEDBACK_STORE = "manual_debt_feedback"
private const val SUCCEEDED = "succeeded"
private const val CONFLICT = "conflict"
private const val CREATED_AT = "createdAt"

/** A terminal sync result awaiting delivery to the account that queued the write. */
internal data class ManualDebtOutcome(
    val id: String,
    val creditorName: String?,
    val amountCents: Long,
    val succeeded: Boolean,
    val conflict: Boolean,
)

/** Keeps undelivered, account-scoped outcomes independently of the per-household work slot. */
internal class ManualDebtFeedback(
    context: Context,
    private val now: () -> Long = System::currentTimeMillis,
) {
  private val app = context.applicationContext
  private val workUpdates by lazy {
    WorkManager.getInstance(app).getWorkInfosByTagFlow(ManualDebtWorker::class.java.name)
  }
  private val preferences by lazy {
    app.getSharedPreferences(DEBT_FEEDBACK_STORE, Context.MODE_PRIVATE)
  }

  /** Stores the terminal result until delivery or expiry. */
  suspend fun publish(
      id: UUID,
      debtor: String,
      creditor: String?,
      amount: Long,
      succeeded: Boolean,
      conflict: Boolean = false,
  ) =
      withContext(Dispatchers.IO) {
        val payload =
            JSONObject()
                .put(FinanceFields.PAYER_ID, debtor)
                .put(SUCCEEDED, succeeded)
                .put(CONFLICT, conflict)
                .put(CREATED_AT, now())
        if (!succeeded) {
          payload.put(FinanceFields.CREDITOR_NAME, creditor)
          payload.put(FinanceFields.AMOUNT_CENTS, amount)
        }
        activeEntries()
        check(preferences.edit().putString(id.toString(), payload.toString()).commit())
      }

  /** Observes unclaimed, recent results for the authenticated account only. */
  fun observe(debtor: String?) =
      callbackFlow {
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
            preferences.registerOnSharedPreferenceChangeListener(listener)
            trySend(Unit)
            awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
          }
          .combine(workUpdates) { _, _ ->
            val entries = activeEntries()
            if (entries.isEmpty()) return@combine emptyList()
            val work = workUpdates.first()
            val running = work.filterNot { it.state.isFinished }.map { it.id.toString() }.toSet()
            entries.mapNotNull { (id, value) ->
              if (id in running || value.optString(FinanceFields.PAYER_ID) != debtor)
                  return@mapNotNull null
              ManualDebtOutcome(
                  id,
                  value.optString(FinanceFields.CREDITOR_NAME).takeIf(String::isNotBlank),
                  value.optLong(FinanceFields.AMOUNT_CENTS),
                  value.optBoolean(SUCCEEDED),
                  value.optBoolean(CONFLICT))
            }
          }
          .flowOn(Dispatchers.IO)

  private fun activeEntries(): List<Pair<String, JSONObject>> =
      synchronized(preferences) {
        val cutoff = now() - java.util.concurrent.TimeUnit.HOURS.toMillis(24)
        val editor = preferences.edit()
        preferences.all
            .mapNotNull { (id, stored) ->
              val value = (stored as? String)?.let { runCatching { JSONObject(it) }.getOrNull() }
              if (value != null && value.optLong(CREATED_AT, Long.MIN_VALUE) >= cutoff) id to value
              else {
                editor.remove(id)
                null
              }
            }
            .also { editor.apply() }
      }

  /** Claims the result once before the foreground activity displays it. */
  fun claim(outcome: ManualDebtOutcome): Boolean =
      synchronized(preferences) {
        if (!preferences.contains(outcome.id)) return false
        preferences.edit().remove(outcome.id).apply()
        true
      }
}
