// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.components

import androidx.compose.ui.test.SemanticsNodeInteraction
import com.android.sharemate.ui.theme.Dimens
import org.junit.Assert.assertTrue

/**
 * Checks that the area that receives taps is at least [Dimens.minTouchTarget] high and wide. It can
 * be larger than the visible shape, so a small circle button still passes.
 */
fun SemanticsNodeInteraction.assertTouchTargetIsAtLeastTheMinimum(): SemanticsNodeInteraction {
  val node = fetchSemanticsNode()
  val bounds = node.touchBoundsInRoot
  val minimum = with(node.layoutInfo.density) { Dimens.minTouchTarget.toPx() }
  assertTrue("Touch target $bounds is too small", bounds.height >= minimum - ONE_PIXEL)
  assertTrue("Touch target $bounds is too small", bounds.width >= minimum - ONE_PIXEL)
  return this
}

/** Rounding of the bounds to whole pixels. */
private const val ONE_PIXEL = 1f
