// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.barcode

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks what the scan frame overlay draws: a dimmed area around a clear frame, and the moving line
 * only while scanning. Drawn alone on a white screen, since the camera view around it cannot be
 * drawn under Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanFrameOverlayTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val scanning = mutableStateOf(false)
  private var lineColor = 0

  private fun show() {
    compose.setContent {
      MaterialTheme {
        lineColor = MaterialTheme.colorScheme.primary.toArgb()
        Box(Modifier.fillMaxSize().background(Color.White)) {
          ScanFrameOverlay(scanning.value, Modifier.fillMaxSize())
        }
      }
    }
    compose.waitForIdle()
  }

  /** The screen as drawn now. */
  private fun screen(): Bitmap =
      compose.runOnIdle {
        val view = compose.activity.window.decorView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
          view.draw(Canvas(it))
        }
      }

  /** How many pixels of the centre column have the frame's colour. */
  private fun Bitmap.frameColouredPixelsInCentreColumn(): Int =
      (0 until height).count { getPixel(width / 2, it) == lineColor }

  @Test
  fun dimsAroundTheFrameAndKeepsItsCentreClear() {
    show()
    val screen = screen()
    val corner = screen.getPixel(2, 2)
    val centre = screen.getPixel(screen.width / 2, screen.height / 2)
    assertEquals(Color.White.toArgb(), centre)
    assertNotEquals(Color.White.toArgb(), corner)
    // The frame border is drawn in the theme's primary colour.
    assertTrue(screen.frameColouredPixelsInCentreColumn() > 0)
  }

  @Test
  fun drawsTheScanLineOnlyWhileScanning() {
    show()
    val stopped = screen().frameColouredPixelsInCentreColumn()
    compose.runOnIdle { scanning.value = true }
    compose.mainClock.advanceTimeBy(BarcodeScannerLayout.SCAN_LINE_SWEEP_MS / 2L)
    val running = screen().frameColouredPixelsInCentreColumn()
    // Only the frame border crosses the centre column when stopped; the line adds to it.
    assertTrue("stopped=$stopped running=$running", running > stopped)
  }
}
