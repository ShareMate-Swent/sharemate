// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.android.sharemate.R
import com.android.sharemate.ui.photo.PhotoPickerLabels

/** Labels for the receipt photo picker, including receipt scanning progress. */
internal val receiptPhotoLabels =
    PhotoPickerLabels(
        R.string.receipt_add_title,
        R.string.receipt_photo_preview,
        R.string.receipt_photo_choose,
        receiptProgress = true,
    )

/**
 * Shows a receipt icon button that opens the photo full screen, only when a photo URI is available.
 * A long press shows a "View receipt" tooltip, so sighted users know what the icon does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptPhotoButton(uri: String?, onExpand: (String) -> Unit) {
  uri?.takeIf { it.isNotBlank() }
      ?.let {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(stringResource(R.string.receipt_view_receipt)) } },
            state = rememberTooltipState(),
        ) {
          IconButton(
              onClick = { onExpand(it) },
              modifier = Modifier.testTag(ReceiptHistoryTestTags.VIEW_PHOTO),
          ) {
            Icon(
                Icons.AutoMirrored.Filled.ReceiptLong,
                contentDescription = stringResource(R.string.receipt_view_receipt_description),
            )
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
