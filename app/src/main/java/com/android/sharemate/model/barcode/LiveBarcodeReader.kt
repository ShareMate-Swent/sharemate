// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.barcode

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanner as MlKitBarcodeClient
import com.google.mlkit.vision.common.InputImage

/** Reads barcodes in live camera frames, without saving a photo. */
interface LiveBarcodeReader {
  /**
   * Reads one camera frame and closes it once done, so the camera can send the next one.
   *
   * @param onResult Called once with the first readable barcode of the frame, or null when it has
   *   none or reading it failed.
   */
  fun read(frame: ImageProxy, onResult: (String?) -> Unit)

  /** Releases the reader; later frames are closed without being read. */
  fun close()
}

/** Reads live frames with ML Kit, limited to the product formats of [MlKitBarcodeScanner]. */
class MlKitLiveBarcodeReader
internal constructor(
    private val clientFactory: () -> MlKitBarcodeClient,
    private val imageFactory: (ImageProxy) -> InputImage?,
) : LiveBarcodeReader {
  constructor() : this(MlKitBarcodeScanner::createBarcodeClient, ::inputImageOf)

  private val client = lazy(clientFactory)
  @Volatile private var closed = false

  override fun read(frame: ImageProxy, onResult: (String?) -> Unit) {
    val image =
        try {
          if (closed) null else imageFactory(frame)
        } catch (_: Exception) {
          null
        }
    if (image == null) {
      frame.close()
      if (!closed) onResult(null)
      return
    }
    try {
      client.value
          .process(image)
          .addOnSuccessListener { barcodes ->
            onResult(barcodes.firstNotNullOfOrNull { it.rawValue?.trim()?.ifEmpty { null } })
          }
          .addOnFailureListener { onResult(null) }
          .addOnCompleteListener { frame.close() }
    } catch (_: Exception) {
      // The client was closed while this frame waited.
      frame.close()
      onResult(null)
    }
  }

  override fun close() {
    closed = true
    if (client.isInitialized()) client.value.close()
  }
}

@OptIn(ExperimentalGetImage::class)
private fun inputImageOf(frame: ImageProxy): InputImage? =
    frame.image?.let { InputImage.fromMediaImage(it, frame.imageInfo.rotationDegrees) }
