// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.android.sharemate.R

/**
 * A count with its noun in the right grammatical number, such as "1 character" or "20 characters",
 * for sentences that state a limit. Read from [resources] so view models and tests share it.
 *
 * @param count The number to show and to pick the singular or plural form with.
 * @param plural The plural resource that holds the noun; it must take [count] as its argument.
 */
fun Resources.countText(count: Int, @PluralsRes plural: Int): String =
    getQuantityString(plural, count, count)

/** [countText] with the app resources; a limit of [count] characters, e.g. "20 characters". */
@Composable
fun characterCountText(count: Int): String =
    LocalContext.current.resources.countText(count, R.plurals.text_length_characters)

/** [countText] with the app resources; a limit of [count] items, e.g. "50 items". */
@Composable
fun itemCountText(count: Int): String =
    LocalContext.current.resources.countText(count, R.plurals.inventory_item_limit)
