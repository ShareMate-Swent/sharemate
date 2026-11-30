// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanner as MlKitBarcodeClient
import com.google.mlkit.vision.common.InputImage

/** What reading one live camera frame gave. */
sealed interface LiveBarcodeRead {
  /** The frame shows a readable barcode. */
  data class Found(val value: String) : LiveBarcodeRead

  /** The frame was read but shows no readable barcode. */
  data object Empty : LiveBarcodeRead

  /** The frame could not be read, e.g. the ML Kit model is unavailable. */
  data class Failed(val error: Exception) : LiveBarcodeRead
}

/** Reads barcodes in live camera frames, without saving a photo. */
interface LiveBarcodeReader {
  /**
   * Reads one camera frame and closes it once done, so the camera can send the next one.
   *
   * @param onResult Called once with the outcome of the frame, unless the reader is closed before
   *   the outcome is known: the frame is then closed without calling it.
   */
  fun read(frame: ImageProxy, onResult: (LiveBarcodeRead) -> Unit)

  /** Releases the reader; later frames are closed without being read. */
  fun close()
}

/** Reads live frames with ML Kit, limited to the product formats of [MlKitBarcodeScanner]. */
class MlKitLiveBarcodeReader
internal constructor(
    private val clientFactory: () -> MlKitBarcodeClient,
    private val imageFactory: (ImageProxy) -> InputImage?,
    private val logFailure: (Exception) -> Unit,
) : LiveBarcodeReader {
  constructor() : this(MlKitBarcodeScanner::createBarcodeClient, ::inputImageOf, ::logReadFailure)

  private val client = lazy(clientFactory)
  @Volatile private var closed = false

  override fun read(frame: ImageProxy, onResult: (LiveBarcodeRead) -> Unit) {
    if (closed) {
      frame.close()
      return
    }
    val task =
        try {
          // A frame without image data (an unsupported format) cannot be read.
          val image = imageFactory(frame) ?: throw IllegalStateException("Frame has no image")
          client.value.process(image)
        } catch (error: Exception) {
          // The image conversion, the client creation or the call itself failed.
          frame.close()
          fail(error, onResult)
          return
        }
    task
        .addOnSuccessListener { barcodes ->
          if (closed) return@addOnSuccessListener
          val value = barcodes.firstNotNullOfOrNull { it.rawValue?.trim()?.ifEmpty { null } }
          onResult(value?.let(LiveBarcodeRead::Found) ?: LiveBarcodeRead.Empty)
        }
        // A failure caused by closing the reader is expected: neither logged nor reported.
        .addOnFailureListener { error -> if (!closed) fail(error, onResult) }
        .addOnCompleteListener { frame.close() }
  }

  private fun fail(error: Exception, onResult: (LiveBarcodeRead) -> Unit) {
    logFailure(error)
    onResult(LiveBarcodeRead.Failed(error))
  }

  override fun close() {
    closed = true
    if (client.isInitialized()) client.value.close()
  }
}

private const val TAG = "LiveBarcodeReader"

/** Logs the failure, never the frame or a barcode value. */
private fun logReadFailure(error: Exception) {
  Log.w(TAG, "Unable to read a camera frame", error)
}

@OptIn(ExperimentalGetImage::class)
private fun inputImageOf(frame: ImageProxy): InputImage? =
    frame.image?.let { InputImage.fromMediaImage(it, frame.imageInfo.rotationDegrees) }
