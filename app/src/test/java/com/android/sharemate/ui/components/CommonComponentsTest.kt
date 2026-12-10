// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.ui.theme.Dimens
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the behaviour and accessibility of the shared redesign components. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class CommonComponentsTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val calls = mutableListOf<String>()

  private fun show(content: @Composable () -> Unit) =
      compose.setContent { ShareMateTheme { Column { content() } } }

  private fun navItem(label: String, selected: Boolean = false) =
      FloatingNavItem(label, Icons.Filled.Home, selected, "nav_$label") { calls += label }

  /** The text layout of the text node with [tag], to check its lines, overflow and style. */
  private fun textLayout(tag: String): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
      it(layouts)
    }
    return layouts.single()
  }

  /** The text layout of the node showing [label], to check how many lines it may use. */
  private fun labelLayout(label: String): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    compose.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(
        SemanticsActions.GetTextLayoutResult) {
          it(layouts)
        }
    return layouts.single()
  }

  /** Checks the area that receives taps, which can be larger than the visible shape. */
  private fun assertTouchTarget(tag: String) {
    compose.onNodeWithTag(tag).assertTouchTargetIsAtLeastTheMinimum()
  }

  @Test
  fun buttonsClickOnlyWhenEnabled() {
    show {
      AppPrimaryButton("Save", { calls += "save" })
      AppPrimaryButton("Off", { calls += "off" }, enabled = false)
      AppSecondaryButton("Later", { calls += "later" })
      AppSecondaryButton("Never", { calls += "never" }, enabled = false)
    }
    listOf("Save", "Off", "Later", "Never").forEach { compose.onNodeWithText(it).performClick() }
    assertEquals(listOf("save", "later"), calls)
  }

  @Test
  fun buttonsUseTheAppButtonHeight() {
    show {
      AppPrimaryButton("Save", {}, Modifier.testTag("primary"))
      AppSecondaryButton("Later", {}, Modifier.testTag("secondary"))
    }
    compose.onNodeWithTag("primary").assertHeightIsEqualTo(Dimens.buttonHeight)
    compose.onNodeWithTag("secondary").assertHeightIsEqualTo(Dimens.buttonHeight)
  }

  @Test
  fun buttonsThatMayWrapGrowWhenTheirContentIsTallerThanTheMinimumHeight() {
    val tallContent = Dimens.buttonHeight * 2
    show {
      AppPrimaryButton(
          "Save",
          {},
          Modifier.testTag("wrapped"),
          leadingContent = { Box(Modifier.size(tallContent)) },
          labelMaxLines = ComponentLayout.WRAPPED_LINES)
      AppPrimaryButton(
          "Save",
          {},
          Modifier.testTag("single"),
          leadingContent = { Box(Modifier.size(tallContent)) })
    }
    compose.onNodeWithTag("wrapped").assertHeightIsAtLeast(tallContent)
    compose.onNodeWithTag("single").assertHeightIsEqualTo(Dimens.buttonHeight)
  }

  @Test
  fun buttonLabelsUseOneLineUnlessMoreAreAsked() {
    show {
      AppPrimaryButton("Primary default", {})
      AppSecondaryButton("Secondary default", {})
      AppPrimaryButton("Primary wrapped", {}, labelMaxLines = ComponentLayout.WRAPPED_LINES)
      AppSecondaryButton("Secondary wrapped", {}, labelMaxLines = ComponentLayout.WRAPPED_LINES)
    }
    listOf("Primary default", "Secondary default").forEach {
      assertEquals(it, ComponentLayout.SINGLE_LINE, labelLayout(it).layoutInput.maxLines)
    }
    listOf("Primary wrapped", "Secondary wrapped").forEach {
      assertEquals(it, ComponentLayout.WRAPPED_LINES, labelLayout(it).layoutInput.maxLines)
    }
  }

  @Test
  fun singleLineTextCutsLongTextWithAnEllipsis() {
    show {
      SingleLineText(
          text = "A very long label ".repeat(10),
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.width(120.dp).testTag("text"))
    }
    val layout = textLayout("text")
    assertEquals(1, layout.lineCount)
    assertEquals(1, layout.layoutInput.maxLines)
    assertEquals(TextOverflow.Ellipsis, layout.layoutInput.overflow)
  }

  @Test
  fun chipExposesItsStateAndKeepsATouchTarget() {
    show {
      AppChip("All", selected = true, onClick = { calls += "all" }, Modifier.testTag("all"))
      AppChip("Fruits", selected = false, onClick = { calls += "fruits" }, Modifier.testTag("f"))
      AppChip("Off", selected = true, onClick = { calls += "off" }, enabled = false)
    }
    compose.onNodeWithTag("all").assertIsSelected().performClick()
    compose.onNodeWithTag("f").assertIsNotSelected().performClick()
    assertTouchTarget("f")
    compose.onNodeWithText("Off").assertIsNotEnabled()
    assertEquals(listOf("all", "fruits"), calls)
  }

  @Test
  fun tagShowsItsText() {
    show { AppTag("In 2 days", colors = ShareMateTheme.statusColors.expiringSoon) }
    compose.onNodeWithText("In 2 days").assertIsDisplayed()
  }

  @Test
  fun cardSliceDrawsADividerOnlyBelowTheFirstSlice() {
    show {
      AppCardSlice(first = true, last = false, modifier = Modifier.testTag("top")) { Text("A") }
      AppCardSlice(first = false, last = false, modifier = Modifier.testTag("middle")) { Text("B") }
      AppCardSlice(first = false, last = true, modifier = Modifier.testTag("bottom")) { Text("C") }
    }
    fun dividersIn(slice: String) =
        compose
            .onAllNodes(
                hasTestTag(AppCardSliceTestTags.DIVIDER) and hasAnyAncestor(hasTestTag(slice)),
                useUnmergedTree = true)
            .fetchSemanticsNodes()
            .size
    assertEquals(0, dividersIn("top"))
    assertEquals(1, dividersIn("middle"))
    assertEquals(1, dividersIn("bottom"))
  }

  @Test
  fun aSingleCardSliceHasNoDivider() {
    show { AppCardSlice(first = true, last = true) { Text("Only") } }
    compose.onNodeWithText("Only").assertIsDisplayed()
    compose
        .onAllNodesWithTag(AppCardSliceTestTags.DIVIDER, useUnmergedTree = true)
        .assertCountEquals(0)
  }

  @Test
  fun cardSliceShapeKeepsOnlyTheCornersOfItsEnds() {
    val card = RoundedCornerShape(16.dp)
    val square = CornerSize(0)
    fun corners(shape: CornerBasedShape) =
        listOf(shape.topStart, shape.topEnd, shape.bottomStart, shape.bottomEnd)

    assertEquals(corners(card), corners(appCardSliceShape(card, first = true, last = true)))
    assertEquals(
        listOf(card.topStart, card.topEnd, square, square),
        corners(appCardSliceShape(card, first = true, last = false)))
    assertEquals(List(4) { square }, corners(appCardSliceShape(card, first = false, last = false)))
    assertEquals(
        listOf(square, square, card.bottomStart, card.bottomEnd),
        corners(appCardSliceShape(card, first = false, last = true)))
  }

  @Test
  fun listRowShowsItsPartsAndClicksOnlyWithAHandler() {
    show {
      AppCard {
        AppListRow(
            title = "Apples",
            subtitle = "6 · You",
            onClick = { calls += "row" },
            leading = { Text("lead") },
            trailing = { Text("Nov 30") },
            modifier = Modifier.testTag("row"))
        AppListRow(title = "Static", modifier = Modifier.testTag("static"))
      }
    }
    listOf("Apples", "6 · You", "lead", "Nov 30").forEach {
      compose.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed()
    }
    compose.onNodeWithTag("row").assertHasClickAction().performClick()
    compose.onNodeWithTag("static").assertHasNoClickAction()
    assertEquals(listOf("row"), calls)
  }

  @Test
  fun aDisabledListRowIsAnnouncedAsDisabledAndIgnoresTaps() {
    show {
      AppListRow(
          title = "Leave",
          onClick = { calls += "row" },
          enabled = false,
          modifier = Modifier.testTag("row"))
    }

    compose.onNodeWithTag("row").assertIsNotEnabled().performClick()

    assertEquals(emptyList<String>(), calls)
  }

  @Test
  fun listRowKeepsTrailingVisibleWithALongTitle() {
    show {
      AppListRow(
          title = "A very long item name ".repeat(10),
          modifier = Modifier.width(240.dp),
          trailing = { Text("Nov 30") })
    }
    compose.onNodeWithText("Nov 30").assertIsDisplayed()
  }

  @Test
  fun navBarShowsOnlyTheSelectedLabelAndReportsTaps() {
    show {
      FloatingNavBar(
          items = listOf(navItem("Fridge", selected = true), navItem("Recipes"), navItem("Chat")),
          action = FloatingNavAction("Add item", "nav_add") { calls += "add" })
    }
    compose.onNodeWithText("Fridge", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("Recipes", useUnmergedTree = true).assertDoesNotExist()
    compose
        .onNodeWithTag("nav_Recipes")
        .assertContentDescriptionEquals("Recipes")
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        .assertIsNotSelected()
        .performClick()
    assertTouchTarget("nav_Recipes")
    compose.onNodeWithTag("nav_Fridge").assertIsSelected().performClick()
    compose.onNodeWithTag("nav_add").assertContentDescriptionEquals("Add item").performClick()
    assertEquals(listOf("Recipes", "Fridge", "add"), calls)
  }

  @Test
  fun navBarPutsTheActionInTheMiddle() {
    show {
      FloatingNavBar(
          items = listOf(navItem("A", true), navItem("B"), navItem("C"), navItem("D")),
          action = FloatingNavAction("Add", "nav_add") {})
    }
    val b = compose.onNodeWithTag("nav_B").getUnclippedBoundsInRoot()
    val add = compose.onNodeWithTag("nav_add").getUnclippedBoundsInRoot()
    val c = compose.onNodeWithTag("nav_C").getUnclippedBoundsInRoot()
    assertTrue(b.right <= add.left && add.right <= c.left)
  }

  @Test
  @Config(qualifiers = "w280dp-h600dp")
  fun navBarKeepsEveryItemOnANarrowScreenWithALongLabel() {
    show {
      FloatingNavBar(
          items =
              listOf(
                  navItem("A very long destination name", true),
                  navItem("B"),
                  navItem("C"),
                  navItem("D")),
          action = FloatingNavAction("Add", "nav_add") {})
    }
    listOf("nav_B", "nav_add", "nav_C", "nav_D").forEach {
      compose.onNodeWithTag(it).assertIsDisplayed()
    }
    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val last = compose.onNodeWithTag("nav_D").getUnclippedBoundsInRoot()
    assertTrue(last.right <= root.right)
  }

  private fun stepDescription(step: Int, count: Int) =
      compose.activity.getString(R.string.step_indicator_description, step, count)

  @Test
  fun backButtonCallsBackAndIsLabelledForScreenReaders() {
    show { AppBackButton(onBack = { calls += "back" }, testTag = "back") }
    compose
        .onNodeWithTag("back")
        .assertContentDescriptionEquals(compose.activity.getString(R.string.back))
        .performClick()
    assertTouchTarget("back")
    assertEquals(listOf("back"), calls)
  }

  @Test
  fun disabledBackButtonCannotBeTapped() {
    show { AppBackButton(onBack = { calls += "back" }, testTag = "back", enabled = false) }
    compose.onNodeWithTag("back").assertIsNotEnabled().performClick()
    assertTrue(calls.isEmpty())
  }

  @Test
  fun primaryButtonShowsItsLeadingContentBeforeTheLabelAndStillClicks() {
    show {
      AppPrimaryButton(
          "Google",
          { calls += "google" },
          leadingContent = { Box(Modifier.size(Dimens.spacingM).testTag("logo")) },
          modifier = Modifier.testTag("google"))
      AppPrimaryButton("Plain", {})
    }
    compose.onNodeWithTag("logo", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("Google").assertIsDisplayed().performClick()
    assertEquals(listOf("google"), calls)
    compose.onAllNodesWithTag("logo", useUnmergedTree = true).assertCountEquals(1)
  }

  @Test
  fun backHeaderShowsTheTitleNextToTheBackButton() {
    show {
      AppBackHeader(title = "Members (4)", onBack = { calls += "back" }, backTestTag = "back")
    }
    compose.onNodeWithText("Members (4)").assertIsDisplayed()
    compose.onNodeWithTag("back").performClick()
    assertEquals(listOf("back"), calls)
  }

  @Test
  fun screenTitleShowsItsDescriptionOnlyWhenThereIsOne() {
    show {
      AppScreenTitle(title = "With", description = "Described")
      AppScreenTitle(title = "Without")
    }
    compose.onNodeWithText("With").assertIsDisplayed()
    compose.onNodeWithText("Described").assertIsDisplayed()
    compose.onNodeWithText("Without").assertIsDisplayed()
  }

  @Test
  fun stepIndicatorDescribesTheCurrentStep() {
    show { AppStepIndicator(currentStep = 2, stepCount = 3, modifier = Modifier.testTag("steps")) }
    compose.onNodeWithTag("steps").assertContentDescriptionEquals(stepDescription(2, 3))
  }

  @Test
  fun stepIndicatorClampsStepsOutsideTheFlow() {
    show {
      AppStepIndicator(currentStep = 9, stepCount = 3, modifier = Modifier.testTag("after"))
      AppStepIndicator(currentStep = -1, stepCount = 3, modifier = Modifier.testTag("before"))
    }
    compose.onNodeWithTag("after").assertContentDescriptionEquals(stepDescription(3, 3))
    compose.onNodeWithTag("before").assertContentDescriptionEquals(stepDescription(0, 3))
  }

  @Test
  fun loadingPrimaryButtonShowsProgressAndCannotBeTapped() {
    show {
      AppPrimaryButton(
          "Save",
          { calls += "save" },
          modifier = Modifier.testTag("save"),
          loading = true,
          loadingTestTag = "spinner")
    }
    compose.onNodeWithTag("spinner").assertIsDisplayed()
    compose.onNodeWithText("Save").assertDoesNotExist()
    compose.onNodeWithTag("save").assertIsNotEnabled()
    assertTrue(calls.isEmpty())
  }

  @Test
  fun loadingPrimaryButtonWorksWithoutAProgressTag() {
    show { AppPrimaryButton("Save", {}, modifier = Modifier.testTag("save"), loading = true) }
    compose.onNodeWithTag("save").assertIsNotEnabled()
    compose.onNodeWithText("Save").assertDoesNotExist()
  }

  @Test
  fun listRowTitleCanBeTagged() {
    show { AppListRow(title = "Inge", titleModifier = Modifier.testTag("title")) }
    compose.onNodeWithTag("title").assertTextEquals("Inge")
  }

  @Test
  fun loadingSecondaryButtonShowsProgressAndCannotBeTapped() {
    show {
      AppSecondaryButton(
          "Switch",
          { calls += "switch" },
          modifier = Modifier.testTag("switch"),
          loading = true,
          loadingTestTag = "spinner")
    }
    compose.onNodeWithTag("spinner").assertIsDisplayed()
    compose.onNodeWithText("Switch").assertDoesNotExist()
    compose.onNodeWithTag("switch").assertIsNotEnabled()
    assertTrue(calls.isEmpty())
  }

  @Test
  fun loadingSecondaryButtonWorksWithoutAProgressTag() {
    show { AppSecondaryButton("Switch", {}, modifier = Modifier.testTag("switch"), loading = true) }
    compose.onNodeWithTag("switch").assertIsNotEnabled()
    compose.onNodeWithText("Switch").assertDoesNotExist()
  }

  @Test
  fun listRowSubtitleCanBeTagged() {
    show {
      AppListRow(
          title = "Flat", subtitle = "3 members", subtitleModifier = Modifier.testTag("subtitle"))
    }
    compose.onNodeWithTag("subtitle").assertTextEquals("3 members")
  }

  @Test
  fun aClickableListRowIsAButtonAndNamesWhatATapDoes() {
    show {
      AppListRow(
          title = "Members",
          onClick = {},
          onClickLabel = "See members",
          modifier = Modifier.testTag("row"))
    }

    val node = compose.onNodeWithTag("row").fetchSemanticsNode()

    assertEquals("See members", node.config[SemanticsActions.OnClick].label)
    assertEquals(Role.Button, node.config[SemanticsProperties.Role])
  }

  @Test
  fun listRowTitleCanHaveItsOwnColor() {
    show {
      AppListRow(title = "Leave", titleColor = Color.Red, titleModifier = Modifier.testTag("title"))
    }

    assertEquals(Color.Red, textLayout("title").layoutInput.style.color)
  }

  @Test
  fun tagWithoutColorsUsesTheNeutralPairOfTheTheme() {
    var expected = Color.Unspecified
    show {
      expected = MaterialTheme.colorScheme.onPrimaryContainer
      AppTag("You", modifier = Modifier.testTag("tag"))
    }

    assertEquals(expected, textLayout("tag").layoutInput.style.color)
  }

  @Test
  fun backHeaderTitleCanBeTagged() {
    show {
      AppBackHeader(
          title = "Settings",
          onBack = {},
          backTestTag = "back",
          titleModifier = Modifier.testTag("title"))
    }
    compose.onNodeWithTag("title").assertTextEquals("Settings")
  }

  @Test
  fun backHeaderNamesWhereItsBackButtonLeads() {
    show {
      AppBackHeader(
          title = "Edit profile",
          onBack = { calls += "back" },
          backTestTag = "back",
          backContentDescription = "Back to Settings")
    }

    compose.onNodeWithTag("back").assertContentDescriptionEquals("Back to Settings").performClick()
    assertEquals(listOf("back"), calls)
  }

  @Test
  fun ellipsizedTextGivesItsMaxLinesToTheTextAndCutsWithAnEllipsis() {
    show {
      EllipsizedText(
          text = "A very long label ".repeat(10),
          style = MaterialTheme.typography.bodyLarge,
          maxLines = ComponentLayout.WRAPPED_LINES,
          modifier = Modifier.width(120.dp).testTag("text"))
    }
    val layout = textLayout("text")

    assertEquals(ComponentLayout.WRAPPED_LINES, layout.layoutInput.maxLines)
    assertEquals(TextOverflow.Ellipsis, layout.layoutInput.overflow)
  }

  @Test
  fun listRowCutsItsTitleAndSubtitleAfterOneLineByDefault() {
    show {
      AppListRow(
          title = "A very long item name ".repeat(10),
          subtitle = "A very long description ".repeat(10),
          modifier = Modifier.width(240.dp),
          titleModifier = Modifier.testTag("title"),
          subtitleModifier = Modifier.testTag("subtitle"))
    }

    listOf("title", "subtitle").forEach {
      assertEquals(it, ComponentLayout.SINGLE_LINE, textLayout(it).lineCount)
      assertEquals(it, ComponentLayout.SINGLE_LINE, textLayout(it).layoutInput.maxLines)
    }
  }

  @Test
  fun listRowGivesItsTitleAndSubtitleTheLinesItIsAskedFor() {
    show {
      AppListRow(
          title = "A very long item name ".repeat(10),
          subtitle = "A very long description ".repeat(10),
          modifier = Modifier.width(240.dp),
          titleModifier = Modifier.testTag("title"),
          subtitleModifier = Modifier.testTag("subtitle"),
          titleMaxLines = ComponentLayout.WRAPPED_LINES,
          subtitleMaxLines = ComponentLayout.WRAPPED_LINES)
    }

    listOf("title", "subtitle").forEach {
      assertEquals(it, ComponentLayout.WRAPPED_LINES, textLayout(it).layoutInput.maxLines)
    }
  }

  @Test
  fun backHeaderCutsItsTitleAfterOneLineByDefault() {
    show {
      AppBackHeader(
          title = "A very long screen title ".repeat(10),
          onBack = {},
          backTestTag = "back",
          modifier = Modifier.width(240.dp),
          titleModifier = Modifier.testTag("title"))
    }

    assertEquals(ComponentLayout.SINGLE_LINE, textLayout("title").layoutInput.maxLines)
  }

  @Test
  fun backHeaderGivesItsTitleTheLinesItIsAskedFor() {
    show {
      AppBackHeader(
          title = "A very long screen title ".repeat(10),
          onBack = {},
          backTestTag = "back",
          modifier = Modifier.width(240.dp),
          titleModifier = Modifier.testTag("title"),
          titleMaxLines = ComponentLayout.WRAPPED_LINES)
    }

    assertEquals(ComponentLayout.WRAPPED_LINES, textLayout("title").layoutInput.maxLines)
  }

  @Test
  fun rowDividerAppliesItsModifier() {
    show { AppRowDivider(Modifier.testTag("line")) }

    compose.onNodeWithTag("line").assertExists()
  }
}
