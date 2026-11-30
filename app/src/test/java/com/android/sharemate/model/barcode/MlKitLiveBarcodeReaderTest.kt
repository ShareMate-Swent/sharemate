// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner as MlKitClient
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class MlKitLiveBarcodeReaderTest {
  private val client = mock(MlKitClient::class.java)
  private val image = mock(InputImage::class.java)
  private val frame = mock(ImageProxy::class.java)
  private val results = mutableListOf<String?>()

  private fun barcode(value: String?) =
      mock(Barcode::class.java).also { `when`(it.rawValue).thenReturn(value) }

  private fun read(reader: LiveBarcodeReader) {
    reader.read(frame) { results += it }
    ShadowLooper.idleMainLooper()
  }

  @Test
  fun reportsTheFirstReadableTrimmedBarcodeAndClosesTheFrame() {
    val barcodes = listOf(barcode(null), barcode("  "), barcode(" 123 "), barcode("456"))
    `when`(client.process(image)).thenReturn(Tasks.forResult(barcodes))
    read(MlKitLiveBarcodeReader({ client }) { image })
    assertEquals(listOf<String?>("123"), results)
    verify(frame).close()
  }

  @Test
  fun aFrameWithoutBarcodeOrAFailedReadReportsNullAndClosesTheFrame() {
    `when`(client.process(image)).thenReturn(Tasks.forResult(emptyList()))
    read(MlKitLiveBarcodeReader({ client }) { image })
    `when`(client.process(image)).thenReturn(Tasks.forException(IllegalStateException("ML Kit")))
    read(MlKitLiveBarcodeReader({ client }) { image })
    assertEquals(listOf<String?>(null, null), results)
    verify(frame, org.mockito.Mockito.times(2)).close()
  }

  @Test
  fun aFrameWithoutImageIsClosedWithoutReachingMlKit() {
    read(MlKitLiveBarcodeReader({ client }) { null })
    read(MlKitLiveBarcodeReader({ client }) { throw IllegalStateException("Bad format") })
    assertEquals(listOf<String?>(null, null), results)
    verify(frame, org.mockito.Mockito.times(2)).close()
    verifyNoInteractions(client)
  }

  @Test
  fun aClientFailingSynchronouslyStillClosesTheFrame() {
    `when`(client.process(image)).thenThrow(IllegalStateException("Closed"))
    read(MlKitLiveBarcodeReader({ client }) { image })
    assertEquals(listOf<String?>(null), results)
    verify(frame).close()
  }

  @Test
  fun closedReaderClosesLaterFramesUnreadAndReleasesOnlyACreatedClient() {
    var created = 0
    val unused =
        MlKitLiveBarcodeReader({
          created++
          client
        }) {
          image
        }
    unused.close()
    assertEquals(0, created)
    read(unused)
    assertEquals(emptyList<String?>(), results)
    verify(frame).close()
    verify(client, never()).process(image)

    `when`(client.process(image)).thenReturn(Tasks.forResult(emptyList()))
    val used = MlKitLiveBarcodeReader({ client }) { image }
    read(used)
    used.close()
    verify(client).close()
  }
}
