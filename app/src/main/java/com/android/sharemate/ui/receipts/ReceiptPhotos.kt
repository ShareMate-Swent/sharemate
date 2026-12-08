// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.android.sharemate.R
import com.android.sharemate.ui.photo.PhotoPickerLabels
import com.android.sharemate.ui.theme.Dimens

/** Labels for the receipt photo picker, including receipt scanning progress. */
internal val receiptPhotoLabels =
    PhotoPickerLabels(
        R.string.receipt_add_title,
        R.string.receipt_photo_preview,
        R.string.receipt_photo_choose,
        receiptProgress = true,
    )

/** Side of the receipt thumbnail in the photo strip of the review. */
private val ReviewPhotoSize = 48.dp

/**
 * A white strip with the receipt thumbnail, "View receipt" and "Tap to expand the photo", only when
 * a photo URI is available. Tapping it opens the photo full screen.
 */
@Composable
internal fun ReceiptPhotoButton(uri: String?, onExpand: (String) -> Unit) {
  uri?.takeIf { it.isNotBlank() }
      ?.let {
        val colors = MaterialTheme.colorScheme
        val description = stringResource(R.string.receipt_view_receipt_description)
        Surface(
            onClick = { onExpand(it) },
            shape = MaterialTheme.shapes.large,
            color = colors.surface,
            modifier =
                Modifier.fillMaxWidth().testTag(ReceiptHistoryTestTags.VIEW_PHOTO).semantics(
                    mergeDescendants = true) {
                      contentDescription = description
                    }) {
              Row(
                  Modifier.padding(Dimens.spacingS),
                  horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                  verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = it,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier.size(ReviewPhotoSize)
                                .clip(RoundedCornerShape(Dimens.cornerRadiusXs)))
                    Column(Modifier.weight(1f)) {
                      Text(
                          stringResource(R.string.receipt_view_receipt),
                          color = colors.onSurface,
                          style = MaterialTheme.typography.titleSmall)
                      Text(
                          stringResource(R.string.receipt_photo_expand_hint),
                          color = colors.onSurfaceVariant,
                          style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant)
                  }
            }
      }
}

/** Displays a receipt photo in a full-screen, dismissible dialog. */
@Composable
internal fun ExpandedReceiptPhoto(uri: String, onDismiss: () -> Unit) {
  Dialog(
      onDismissRequest = onDismiss,
      properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim)
            .clickable(onClick = onDismiss)
            .testTag(ReceiptHistoryTestTags.PHOTO_EXPANDED)) {
          AsyncImage(
              model = uri,
              contentDescription = stringResource(R.string.receipt_photo_preview),
              modifier = Modifier.fillMaxSize(),
              contentScale = ContentScale.Fit,
          )
        }
  }
}
