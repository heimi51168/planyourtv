package app.orchard.tv.wallpaper

import java.io.File

/** Phone lock screen: the newest Bing daily photo's dedicated 9:16 portrait (1080x1920). */
data class DailyLockPortrait(val date: String, val file: File)

/**
 * Bing's 9:16 cut of a daily photo. Bing composes a dedicated portrait picture for the phone
 * (sharp on the subject, not a centre crop of the 16:9 TV picture); the feed's `urlbase` plus
 * this suffix serves it (checked against the daily feed: 1080x1920 for every day on hand).
 */
internal const val BING_LOCK_PORTRAIT_SUFFIX = "_1080x1920.jpg"

/** The Bing portrait URL for a daily item's root-relative `urlbase` from the HPImageArchive feed. */
internal fun bingLockPortraitUrl(urlbase: String): String {
    require(urlbase.startsWith("/")) { "Bing urlbase must be root-relative: $urlbase" }
    return "https://cn.bing.com$urlbase$BING_LOCK_PORTRAIT_SUFFIX"
}
