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

internal data class ManualDebtOutcome(
    val id: String,
    val creditorName: String,
    val amountCents: Long,
    val succeeded: Boolean,
)

/** Keeps undelivered, account-scoped outcomes independently of the per-household work slot. */
internal class ManualDebtFeedback(context: Context) {
  private val app = context.applicationContext
  private val workManager by lazy { WorkManager.getInstance(app) }
  private val preferences by lazy {
    app.getSharedPreferences(DEBT_FEEDBACK_STORE, Context.MODE_PRIVATE)
  }

  suspend fun publish(
      id: UUID,
      debtor: String,
      creditor: String,
      amount: Long,
      succeeded: Boolean
  ) =
      withContext(Dispatchers.IO) {
        val payload =
            JSONObject()
                .put(FinanceFields.PAYER_ID, debtor)
                .put(FinanceFields.CREDITOR_NAME, creditor)
                .put(FinanceFields.AMOUNT_CENTS, amount)
                .put(SUCCEEDED, succeeded)
        check(preferences.edit().putString(id.toString(), payload.toString()).commit())
      }

  fun observe(debtor: String) =
      callbackFlow {
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
            preferences.registerOnSharedPreferenceChangeListener(listener)
            trySend(Unit)
            awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
          }
          .combine(
              workManager.getWorkInfosByTagFlow(ManualDebtWorker::class.java.name)) { _, work ->
                val running =
                    work.filterNot { it.state.isFinished }.map { it.id.toString() }.toSet()
                preferences.all.mapNotNull { (id, stored) ->
                  if (id in running || stored !is String) return@mapNotNull null
                  val value = JSONObject(stored)
                  if (value.getString(FinanceFields.PAYER_ID) != debtor) return@mapNotNull null
                  // The tag flow can briefly lag behind an inbox write from a fast worker.
                  if (workManager.getWorkInfoByIdFlow(UUID.fromString(id)).first()?.state?.isFinished ==
                      false) return@mapNotNull null
                  ManualDebtOutcome(
                      id,
                      value.getString(FinanceFields.CREDITOR_NAME),
                      value.getLong(FinanceFields.AMOUNT_CENTS),
                      value.getBoolean(SUCCEEDED))
                }
              }
          .flowOn(Dispatchers.IO)

  /** Claims the result once before the foreground activity displays it. */
  fun claim(outcome: ManualDebtOutcome): Boolean =
      synchronized(preferences) {
        if (!preferences.contains(outcome.id)) return false
        preferences.edit().remove(outcome.id).apply()
        true
      }
}
