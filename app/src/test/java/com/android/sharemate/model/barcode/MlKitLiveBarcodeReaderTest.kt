// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner as MlKitClient
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Checks that [MlKitLiveBarcodeReader] tells a found barcode, an empty frame and a failed read
 * apart, logs failures and always closes the frame.
 */
@RunWith(RobolectricTestRunner::class)
class MlKitLiveBarcodeReaderTest {
  private val client = mock(MlKitClient::class.java)
  private val image = mock(InputImage::class.java)
  private val frame = mock(ImageProxy::class.java)
  private val results = mutableListOf<LiveBarcodeRead>()
  private val logged = mutableListOf<Exception>()

  private fun barcode(value: String?) =
      mock(Barcode::class.java).also { `when`(it.rawValue).thenReturn(value) }

  private fun reader(
      clientFactory: () -> MlKitClient = { client },
      imageFactory: (ImageProxy) -> InputImage? = { image },
  ) = MlKitLiveBarcodeReader(clientFactory, imageFactory) { logged += it }

  private fun read(reader: LiveBarcodeReader) {
    reader.read(frame) { results += it }
    ShadowLooper.idleMainLooper()
  }

  @Test
  fun reportsTheFirstReadableTrimmedBarcodeAndClosesTheFrame() {
    val barcodes = listOf(barcode(null), barcode("  "), barcode(" 123 "), barcode("456"))
    `when`(client.process(image)).thenReturn(Tasks.forResult(barcodes))
    read(reader())
    assertEquals(listOf(LiveBarcodeRead.Found("123")), results)
    verify(frame).close()
    assertTrue(logged.isEmpty())
  }

  @Test
  fun aFrameWithoutBarcodeIsEmptyAndNotLogged() {
    val blank = listOf(barcode(" "))
    `when`(client.process(image)).thenReturn(Tasks.forResult(blank))
    read(reader())
    assertEquals(listOf(LiveBarcodeRead.Empty), results)
    verify(frame).close()
    assertTrue(logged.isEmpty())
  }

  @Test
  fun aFailedMlKitTaskIsReportedAsAFailureAndLogged() {
    val error = IllegalStateException("Model unavailable")
    `when`(client.process(image)).thenReturn(Tasks.forException(error))
    read(reader())
    assertEquals(listOf(LiveBarcodeRead.Failed(error)), results)
    assertEquals(listOf<Exception>(error), logged)
    verify(frame).close()
  }

  @Test
  fun aFrameWithoutImageOrABadFormatIsAFailureWithoutReachingMlKit() {
    read(reader(imageFactory = { null }))
    val badFormat = IllegalArgumentException("Bad format")
    read(reader(imageFactory = { throw badFormat }))
    assertEquals(2, results.size)
    assertTrue(results.all { it is LiveBarcodeRead.Failed })
    assertSame(badFormat, (results[1] as LiveBarcodeRead.Failed).error)
    assertEquals(2, logged.size)
    verify(frame, times(2)).close()
    verifyNoInteractions(client)
  }

  @Test
  fun aClientThatCannotBeCreatedOrCalledIsAFailureAndStillClosesTheFrame() {
    val creation = IllegalStateException("No client")
    read(reader(clientFactory = { throw creation }))
    val call = IllegalStateException("Closed")
    `when`(client.process(image)).thenThrow(call)
    read(reader())
    assertEquals(listOf(LiveBarcodeRead.Failed(creation), LiveBarcodeRead.Failed(call)), results)
    assertEquals(listOf<Exception>(creation, call), logged)
    verify(frame, times(2)).close()
  }

  @Test
  fun aFrameStillBeingReadWhenTheReaderClosesIsNeitherReportedNorLogged() {
    for (outcome in
        listOf<(TaskCompletionSource<List<Barcode>>) -> Unit>(
            { it.setException(IllegalStateException("Client closed")) },
            { it.setResult(listOf(barcode("123"))) })) {
      val pending = TaskCompletionSource<List<Barcode>>()
      `when`(client.process(image)).thenReturn(pending.task)
      val reader = reader()
      reader.read(frame) { results += it }
      reader.close()
      outcome(pending)
      ShadowLooper.idleMainLooper()
    }
    assertTrue(results.isEmpty())
    assertTrue(logged.isEmpty())
    verify(frame, times(2)).close()
  }

  @Test
  fun closedReaderClosesLaterFramesUnreadAndReleasesOnlyACreatedClient() {
    var created = 0
    val unused =
        reader(
            clientFactory = {
              created++
              client
            })
    unused.close()
    assertEquals(0, created)
    read(unused)
    assertTrue(results.isEmpty())
    verify(frame).close()
    verify(client, never()).process(image)

    `when`(client.process(image)).thenReturn(Tasks.forResult(emptyList()))
    val used = reader()
    read(used)
    used.close()
    verify(client).close()
  }
}
