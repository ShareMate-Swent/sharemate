// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.sync

/**
 * How long the network must stay down before the offline banner shows, so that a brief drop (a
 * lift, a handover between networks) never makes it flicker.
 */
const val OFFLINE_BANNER_DEBOUNCE_MS = 2_000L
