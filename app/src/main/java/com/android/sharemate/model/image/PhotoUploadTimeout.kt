// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.image

/**
 * Longest wait for a photo upload before it is reported as failed, in milliseconds: enough for 5
 * MiB on a slow network. Firebase Storage keeps retrying an upload for minutes while offline, so
 * without this limit a screen would show the upload in progress with no error.
 */
const val UPLOAD_TIMEOUT_MS = 30_000L
