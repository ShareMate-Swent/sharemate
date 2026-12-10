// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.user.ownerDisplayName
import com.android.sharemate.ui.navigation.AddItemMethod

private const val DEFAULT_ITEM_QUANTITY = "1"

data class FridgeUiState(
    /** Type of the fridge shown. Items can only be shared in a [FridgeType.SHARED] fridge. */
    val fridgeType: FridgeType,
    val items: List<Item> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val isAddItemDialogOpen: Boolean = false,
    val editingItemId: String? = null,
    val itemQuantity: String = DEFAULT_ITEM_QUANTITY,
    /** The refused edit and status writes, one notice per reason. */
    val refusalNotices: List<FridgeRefusalNotice> = emptyList(),
    val creationSyncError: FridgeCreationSyncError? = null,
    val pendingStatusIds: Set<String> = emptySet(),
    val statusError: FridgeStatusError? = null,
    val itemName: String = "",
    /** Effective category shown by the picker and saved with the item. */
    val itemCategory: ItemCategory? = null,
    /** Category of the item when its edit form opened, to save the category only if it changed. */
    val originalItemCategory: ItemCategory? = null,
    /** Name of the item when its edit form opened, to save the name only if it changed. */
    val originalItemName: String? = null,
    /** Quantity text of the item when its edit form opened, to save it only if it changed. */
    val originalItemQuantity: String? = null,
    /** Expiration text of the item when its edit form opened, to save it only if it changed. */
    val originalExpirationDateInput: String? = null,
    /** Sharing chosen for the item being created; items are private unless shared explicitly. */
    val itemSharing: ItemSharing = ItemSharing.PERSONAL,
    val expirationDateInput: String = "",
    /** How the add button of the bottom bar opened the add form; null for the edit form. */
    val addButtonMethod: AddItemMethod? = null,
    /** Whether the add-item form must open the barcode photo as soon as it shows. */
    val scanBarcodeOnOpen: Boolean = false,
    /**
     * Whether cancelling the barcode photo also closes the form: the add button opened it only to
     * scan a barcode, and no photo was read yet. After a failed lookup the form stays, to type the
     * item in instead.
     */
    val closeOnBarcodeCancel: Boolean = false,
    /**
     * Whether an item from a form that the add button opened was saved, until the app opens the
     * fridge to show it ([FridgeViewModel.addButtonSaveHandled]).
     */
    val addButtonItemSaved: Boolean = false,
    val isScanningBarcode: Boolean = false,
    val barcodeValue: String? = null,
    val barcodeScanFailed: Boolean = false,
    val barcodeLookupError: BarcodeLookupError? = null,
    val isSaving: Boolean = false,
    val formError: FridgeFormError? = null,
    val pendingRemovalItem: Item? = null,
    val isDeleting: Boolean = false,
    val pendingDeletionIds: Set<String> = emptySet(),
    val removalFailed: Boolean = false,
    val removalSyncError: FridgeRemovalSyncError? = null,
    val originalItemSharing: ItemSharing? = null,
    val showSharingSelector: Boolean = false,
    val canChangeSharing: Boolean = false,
    /** Signed-in user used to mark their own items; null when no viewer is available. */
    val currentUserId: String? = null,
    /** Sanitized own-profile and server-confirmed peer names used by the Owner filter. */
    val ownerNames: Map<String, String> = emptyMap(),
    /** Whether the form was prefilled or the user picked a category, including "No category". */
    val itemCategoryExplicit: Boolean = false,
)

internal fun FridgeUiState.resetItemFields(): FridgeUiState =
    copy(
        itemQuantity = DEFAULT_ITEM_QUANTITY,
        itemName = "",
        itemCategory = null,
        itemCategoryExplicit = false,
        originalItemCategory = null,
        originalItemName = null,
        originalItemQuantity = null,
        originalExpirationDateInput = null,
        itemSharing = ItemSharing.PERSONAL,
        originalItemSharing = null,
        canChangeSharing = false,
        expirationDateInput = "",
        addButtonMethod = null,
        scanBarcodeOnOpen = false,
        closeOnBarcodeCancel = false)

/**
 * Presentation data; sharing is independent of household association and ownership.
 *
 * @property sharing Explicit Shared/Personal status of the item.
 * @property name Sanitized owner label, or null when no authorized name is available.
 * @property isCurrentUser Whether this item belongs to the signed-in viewer.
 */
data class ItemOwnership(
    val sharing: ItemSharing,
    val name: String? = null,
    val isCurrentUser: Boolean = false,
)

/** Builds card ownership from the item sharing, authorized names and current viewer. */
internal fun FridgeUiState.ownershipFor(item: Item) =
    ItemOwnership(item.sharing, ownerNameFor(item.ownerId), item.ownerId == currentUserId)

enum class BarcodeLookupError {
  UNREADABLE,
  SCANNER_FAILED,
  NOT_FOUND,
  LOOKUP_FAILED,
  NO_DETAILS,
}

/** Keeps photo confirmation retryable while the form exposes the specific lookup error. */
class BarcodeLookupException(val error: BarcodeLookupError) : Exception()

enum class FridgeFormError {
  NAME_REQUIRED,
  NAME_TOO_LONG,
  INVALID_QUANTITY,
  INVALID_EXPIRATION_DATE,
  SAVE_FAILED,
}

/**
 * The creations the server refused, in one notice that names every item refused since it was last
 * dismissed, so refusals that arrive together never replace each other. It is kept apart from
 * [FridgeRefusalNotice], so a refused edit or status write cannot replace it either.
 *
 * @property itemNames The names of the refused items, joined.
 */
class FridgeCreationSyncError(val itemNames: String)

/** A status change that could not be sent at all (not refused by the server). */
class FridgeStatusError(val itemName: String)

class FridgeRemovalSyncError(val itemName: String)

/** Returns a sanitized owner label, or null when no authorized name is available. */
internal fun FridgeUiState.ownerNameFor(userId: String) = ownerDisplayName(ownerNames[userId])
