// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.annotation.StringRes
import androidx.navigation.NavDestination
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import kotlin.reflect.KClass

/**
 * A tab of the bottom bar: an [AppSection] with a [labelRes] and a [testTag] for its button.
 * Settings is not a tab, it opens from the profile entry ([AppSection.Settings]).
 */
enum class TopLevelDestination(
    override val path: String,
    override val graph: Any,
    override val start: Any,
    @StringRes val labelRes: Int,
    val testTag: String,
    override val opens: List<KClass<*>> = emptyList(),
) : AppSection {
  FRIDGE(
      "fridge",
      AppRoutes.FridgeTab,
      AppRoutes.Fridge,
      R.string.fridge_title,
      NavigationTestTags.FRIDGE_TAB),
  RECIPES(
      "recipes",
      AppRoutes.RecipesTab,
      AppRoutes.Recipes,
      R.string.recipes_title,
      NavigationTestTags.RECIPES_TAB,
      opens = listOf(AppRoutes.RecipeDetail::class)),
  RECEIPTS(
      "receipts",
      AppRoutes.ReceiptsTab,
      AppRoutes.Receipts,
      R.string.receipts_title,
      NavigationTestTags.RECEIPTS_TAB,
      opens = listOf(AppRoutes.Balances::class)),
  CHAT(
      "chat",
      AppRoutes.ChatTab,
      AppRoutes.Chat,
      R.string.chat_title,
      NavigationTestTags.CHAT_TAB,
      opens = listOf(AppRoutes.IncidentReport::class));

  /** Whether this tab is offered in a fridge of [type]. A private fridge has no chat. */
  override fun isAvailableIn(type: FridgeType): Boolean = this != CHAT || type == FridgeType.SHARED

  companion object {
    /** The tabs of the bottom bar, in order. Settings opens from the profile photo instead. */
    val bottomBar = entries.toList()

    /** The tabs of the bottom bar, in order, offered in a fridge of [type]. */
    fun bottomBarFor(type: FridgeType): List<TopLevelDestination> =
        bottomBar.filter { it.isAvailableIn(type) }

    /**
     * The tab whose graph holds [destination], or null for a screen outside every tab, such as
     * Settings; [AppSection.owning] also finds Settings.
     */
    fun owning(destination: NavDestination?): TopLevelDestination? =
        entries.firstOrNull { it.isSelected(destination) }

    /**
     * Whether the bottom bar shows on [destination]: only on its tabs and the screens opened from
     * them, so a new screen has no bar unless it belongs to one of them.
     */
    fun showsBottomBar(destination: NavDestination?): Boolean =
        bottomBar.any { it.isSelected(destination) }
  }
}
