// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.navigation

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.ComposeNavigatorDestinationBuilder
import androidx.navigation.get
import kotlin.reflect.KClass

/**
 * Declares the screens of [tab]'s nested graph, each once; see [tabGraph]. [graph] stays private,
 * so a screen can only be added through [screen] and its checks.
 */
class TabGraphBuilder
internal constructor(private val tab: TopLevelDestination, private val graph: NavGraphBuilder) {
  private val declared = mutableSetOf<KClass<*>>()

  /**
   * Adds the screen of [route], one of [TopLevelDestination.screens]. The tab's own screen gets the
   * tab's deep links ([AppDeepLinks.navDeepLinks]).
   *
   * @throws IllegalArgumentException if [route] is not a screen of [tab] or is already declared.
   */
  fun screen(
      route: KClass<*>,
      content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
  ) {
    require(route in tab.screens) {
      "${route.simpleName} is not a screen of $tab; add it to $tab.opens"
    }
    require(declared.add(route)) { "${route.simpleName} is declared twice in $tab" }
    graph.destination(
        ComposeNavigatorDestinationBuilder(
                graph.provider[ComposeNavigator::class], route, emptyMap(), content)
            .apply {
              if (route == tab.start::class) AppDeepLinks.navDeepLinks(tab).forEach(::deepLink)
            })
  }

  /** Adds the screen of route [R]; see the other [screen]. */
  inline fun <reified R : Any> screen(
      noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
  ) = screen(R::class, content)

  /** Fails unless every screen of [tab] was declared. */
  internal fun checkComplete() {
    val missing = tab.screens.filterNot { it in declared }.map { it.simpleName }
    require(missing.isEmpty()) { "$tab does not declare its screens $missing" }
  }
}

/**
 * Adds the nested graph of [tab], which starts on [TopLevelDestination.start]. [build] must declare
 * exactly the tab's [TopLevelDestination.screens], so a screen cannot end up in the wrong tab.
 *
 * @throws IllegalArgumentException if [build] declares a screen of another tab or misses one.
 */
fun NavGraphBuilder.tabGraph(tab: TopLevelDestination, build: TabGraphBuilder.() -> Unit) {
  destination(
      NavGraphBuilder(provider, tab.start, tab.graph::class, emptyMap()).apply {
        TabGraphBuilder(tab, this).apply(build).checkComplete()
      })
}
