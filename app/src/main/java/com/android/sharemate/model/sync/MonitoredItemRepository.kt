// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

import com.android.sharemate.model.item.FridgeSyncSnapshot
import com.android.sharemate.model.item.ItemRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach

/**
 * An [ItemRepository] that tells [tracker] what the fridge listener sees, so the fridge feeds the
 * sync status without any change to its repository or ViewModel. Everything else is delegated.
 */
class MonitoredItemRepository(
    private val delegate: ItemRepository,
    private val tracker: PendingWriteTracker,
) : ItemRepository by delegate {
  override fun observeFridgeSync(householdId: String, userId: String): Flow<FridgeSyncSnapshot> =
      flow {
        val source = tracker.open()
        try {
          emitAll(
              delegate.observeFridgeSync(householdId, userId).onEach {
                source.update(it.isFromCache, it.pendingWriteIds.isNotEmpty())
              })
        } finally {
          source.close()
        }
      }
}
