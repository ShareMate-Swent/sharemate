// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.resources

import com.android.sharemate.model.item.ItemCategory

// Like R, but C
object C {
  object Tag {
    const val greeting = "main_screen_greeting"
    const val greeting_robo = "second_screen_greeting"

    const val main_screen_container = "main_screen_container"
    const val second_screen_container = "second_screen_container"
    const val fridge_screen_container = "fridge_screen_container"
    const val fridge_title = "fridge_title"
    const val fridge_type = "fridge_type"
    const val fridge_empty = "fridge_empty"
    const val fridge_add_dialog = "fridge_add_dialog"
    const val fridge_sharing_selector = "fridge_sharing_selector"
    const val fridge_sharing_shared = "fridge_sharing_shared"
    const val fridge_sharing_personal = "fridge_sharing_personal"
    const val fridge_name_input = "fridge_name_input"
    const val fridge_quantity_input = "fridge_quantity_input"

    /** A notice naming the items whose edit or status write the server refused, and why. */
    const val fridge_refusal_notice = "fridge_refusal_notice"

    /** The explanation shown instead of the photo button while the device is offline. */
    const val personal_photo_offline = "personal_photo_offline"

    /** The notice naming the items whose creation the server refused. */
    const val fridge_creation_sync_error = "fridge_creation_sync_error"
    const val fridge_edit_prefix = "fridge_edit_"
    const val fridge_eaten_prefix = "fridge_eaten_"
    const val fridge_discard_prefix = "fridge_discard_"

    /** The background revealed while a fridge row is swiped left to mark it as eaten. */
    const val fridge_swipe_eaten_background = "fridge_swipe_eaten_background"

    /** The background revealed while a fridge row is swiped right to mark it as thrown away. */
    const val fridge_swipe_discard_background = "fridge_swipe_discard_background"

    /** The info button next to the fridge sort and owner filters, which explains the swipes. */
    const val fridge_swipe_info_button = "fridge_swipe_info_button"

    /** The dialog explaining the fridge swipes, and its button that closes it. */
    const val fridge_swipe_info_dialog = "fridge_swipe_info_dialog"
    const val fridge_swipe_info_close = "fridge_swipe_info_close"
    const val fridge_status_error = "fridge_status_error"
    const val fridge_category_input = "fridge_category_input"
    const val fridge_expiration_input = "fridge_expiration_input"

    /** The calendar opened by the expiration field, and its buttons. */
    const val fridge_expiration_calendar = "fridge_expiration_calendar"
    const val fridge_expiration_confirm = "fridge_expiration_confirm"
    const val fridge_expiration_remove = "fridge_expiration_remove"
    const val fridge_expiration_cancel = "fridge_expiration_cancel"
    const val fridge_share_switch = "fridge_share_switch"
    const val fridge_save_item = "fridge_save_item"
    const val fridge_cancel_item = "fridge_cancel_item"
    const val fridge_form_error = "fridge_form_error"

    /** The "Edited by" line of the edit dialog. */
    const val fridge_edited_by = "fridge_edited_by"
    const val fridge_inventory_error = "fridge_inventory_error"
    const val fridge_filter_category_all = "fridge_filter_category_all"
    const val fridge_filter_owner_all = "fridge_filter_owner_all"
    const val fridge_item_actions_prefix = "fridge_item_actions_"
    const val fridge_item_list = "fridge_item_list"
    /** Sharing-badge tag prefix; append the item ID. */
    const val fridge_sharing_badge_prefix = "fridge_sharing_badge_"
    /** Owner-name tag prefix; append the item ID. */
    const val fridge_owner_name_prefix = "fridge_owner_name_"

    fun fridgeFilterCategory(category: ItemCategory) = "fridge_filter_category_${category.name}"

    /** An option of the category picker; null is "No category". */
    fun fridgeCategoryOption(category: ItemCategory?) =
        "fridge_category_option_${category?.name ?: "NONE"}"

    fun fridgeFilterOwner(ownerId: String) = "fridge_filter_owner_$ownerId"

    /** The swipeable container of the fridge row of the item with this ID. */
    fun fridgeSwipe(itemId: String) = "fridge_swipe_$itemId"

    fun fridgeProductSquare(itemId: String) = "fridge_product_square_$itemId"

    fun fridgeItemActions(itemId: String) = fridge_item_actions_prefix + itemId

    const val fridge_item_prefix = "fridge_item_"
    /** Test tag prefix for an item's delayed pending badge. */
    const val fridge_pending_prefix = "fridge_pending_"
    const val fridge_image = "fridge_image"
    const val fridge_image_loading = "fridge_image_loading"
    const val fridge_image_placeholder = "fridge_image_placeholder"
    const val fridge_remove_prefix = "fridge_remove_"
    const val fridge_remove_dialog = "fridge_remove_dialog"
    const val fridge_confirm_remove = "fridge_confirm_remove"
    const val fridge_cancel_remove = "fridge_cancel_remove"
    const val fridge_removal_error = "fridge_removal_error"
    const val fridge_removal_sync_error = "fridge_removal_sync_error"
  }
}
