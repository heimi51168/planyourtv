package app.orchard.tv.parent

import java.net.URI

/** The independent phone pages a TV serves. */
internal enum class PageType(val storageKey: String) {
    PARENT("parent"),

    /** The kids-wall media page, one 16-character session per child. */
    PERSONALIZE("personalize"),

    /** Aerial's own Personalize page (wallpaper, screensaver, weather, apps). */
    AERIAL("aerial"),
}

/**
 * A recognised TV page address.
 *
 * [url] is the exact address to load. Parent Center pages keep the `/quiz` path; the Aerial page
 * is the token root and the kids-wall page keeps its session id, both with a trailing slash
 * because their assets and API use relative paths.
 */
internal data class PageTarget(
    val type: PageType,
    val token: String,
    val url: String,
    val sessionId: String? = null,
)

/**
 * The addresses this shell accepts from a TV: the Parent Center page (`/<8-char-token>/quiz`),
 * Aerial's Personalize page (the bare `/<8-char-token>/` under the TV's Personalize QR) and the
 * independent kids-wall page (`/<8-char-token>/kidswall/<16-char-session>/`).
 *
 * The pages derive their API roots from `location.pathname`, so the URL must be loaded exactly
 * as the TV printed it. Normalization only repairs what a person may type or paste (missing
 * scheme, trailing slash); it never rewrites a known page path.
 */
internal object QuizUrl {
    private const val TOKEN_LENGTH = 8
    private const val TOKEN_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
    private const val PARENT_FRAGMENT = "parent"
    private const val QUIZ_SEGMENT = "quiz"
    private const val KIDS_WALL_SEGMENT = "kidswall"
    private const val SESSION_LENGTH = 16
    private const val SESSION_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    /** Returns the canonical page address, or null when [raw] is not one this shell accepts. */
    fun classify(raw: String): PageTarget? {
        val uri = parse(raw) ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        if (uri.host.isNullOrBlank()) return null
        val authority = uri.rawAuthority ?: return null
        if (authority.isBlank()) return null

        val path = (uri.rawPath ?: return null).trimEnd('/')
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        val type: PageType
        val token: String
        var sessionId: String? = null
        var pagePath: String
        when {
            segments.size == 3 &&
                segments[1] == KIDS_WALL_SEGMENT &&
                isSessionId(segments[2]) -> {
                type = PageType.PERSONALIZE
                token = segments[0]
                sessionId = segments[2]
                // The slash is mandatory: the page fetches `api/action` relative to it.
                pagePath = "/$token/$KIDS_WALL_SEGMENT/${segments[2]}/"
            }
            segments.size == 2 && segments[1] == QUIZ_SEGMENT -> {
                type = PageType.PARENT
                token = segments[0]
                pagePath = "/$token/$QUIZ_SEGMENT"
            }
            // The token root is Aerial's Personalize page (the QR in the TV's Personalize
            // sheet). It needs the trailing slash: the page's assets and API are relative.
            // Shell 1.x printed this address under the Parent Center QR, so a `#parent`
            // fragment still means that page.
            segments.size == 1 && uri.rawFragment == PARENT_FRAGMENT -> {
                type = PageType.PARENT
                token = segments[0]
                pagePath = "/$token/$QUIZ_SEGMENT"
            }
            segments.size == 1 -> {
                type = PageType.AERIAL
                token = segments[0]
                pagePath = "/$token/"
            }
            else -> return null
        }
        if (!isValidToken(token)) return null

        val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        val fragment = when (type) {
            // The TV's "open Parent Center" link adds #parent so the page opens the More tab
            // after the PIN. Drop anything else a browser may have appended.
            PageType.PARENT -> uri.rawFragment
                ?.takeIf { it == PARENT_FRAGMENT }
                ?.let { "#$it" }
                .orEmpty()
            // The Personalize pages may keep an optional `#embed=phone` marker. It has no
            // effect on the LAN page, but preserving it keeps a pasted loopback link intact.
            PageType.PERSONALIZE, PageType.AERIAL -> uri.rawFragment
                ?.takeIf { it.isNotEmpty() }
                ?.let { "#$it" }
                .orEmpty()
        }
        return PageTarget(type, token, "$scheme://$authority$pagePath$query$fragment", sessionId)
    }

    /** Returns the canonical URL to load, or null when [raw] is not a TV page address. */
    fun normalize(raw: String): String? = classify(raw)?.url

    /**
     * The stable identity of a TV: the token in the path, never the IP or port. A DHCP change
     * preserves the token, so re-scanning the same TV updates the saved address instead of
     * creating a second entry.
     */
    fun deviceKey(raw: String): String? = classify(raw)?.token

    /** True when both addresses belong to the same scheme, host and port. */
    fun sameOrigin(a: String, b: String): Boolean {
        val first = runCatching { URI(a) }.getOrNull() ?: return false
        val second = runCatching { URI(b) }.getOrNull() ?: return false
        return first.scheme.equals(second.scheme, ignoreCase = true) &&
            first.host.equals(second.host, ignoreCase = true) &&
            effectivePort(first) == effectivePort(second)
    }

    /**
     * True when both addresses name the same document, i.e. only the fragment may differ.
     * WebView treats loading such an address as a same-document navigation: the old page keeps
     * its state and its scripts never boot again, so the shell must force a fresh document
     * instead of merely calling `loadUrl` when re-scanning the page already shown.
     */
    fun sameDocument(a: String, b: String): Boolean {
        if (!sameOrigin(a, b)) return false
        val first = runCatching { URI(a) }.getOrNull() ?: return false
        val second = runCatching { URI(b) }.getOrNull() ?: return false
        val firstPath = first.rawPath.orEmpty().ifEmpty { "/" }
        val secondPath = second.rawPath.orEmpty().ifEmpty { "/" }
        return firstPath == secondPath && first.rawQuery.orEmpty() == second.rawQuery.orEmpty()
    }

    /** Builds a token-guarded API address below [pageUrl]'s TV, e.g. `api/tv-info`. */
    fun apiUrl(pageUrl: String, tail: String): String? {
        val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = uri.rawAuthority ?: return null
        if (authority.isBlank()) return null
        val token = deviceKey(pageUrl) ?: return null
        val cleanTail = tail.trim().trimStart('/')
        if (cleanTail.isEmpty()) return null
        return "$scheme://$authority/$token/$cleanTail"
    }

    /** Builds the canonical Personalize address for [sessionId], validated before use. */
    fun sessionUrl(pageUrl: String, sessionId: String): String? {
        if (!isSessionId(sessionId)) return null
        return apiUrl(pageUrl, "$KIDS_WALL_SEGMENT/$sessionId/")
    }

    /**
     * Moves [pageUrl] to the TV at [originSource] while keeping its path, query and fragment.
     * Used when one page type is re-scanned after a DHCP change and the sibling entry for the
     * same token still points at the old address.
     */
    fun withOrigin(pageUrl: String, originSource: String): String? {
        val target = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val source = runCatching { URI(originSource) }.getOrNull() ?: return null
        val scheme = source.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = source.rawAuthority ?: return null
        if (authority.isBlank()) return null
        val path = target.rawPath?.takeIf { it.isNotEmpty() } ?: return null
        val query = target.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        val fragment = target.rawFragment?.takeIf { it.isNotEmpty() }?.let { "#$it" }.orEmpty()
        return "$scheme://$authority$path$query$fragment"
    }

    /** True for the 16-character kids-wall session ids the TV mints. */
    fun isSessionId(value: String): Boolean =
        value.length == SESSION_LENGTH && value.all { it in SESSION_ALPHABET }

    private fun parse(raw: String): URI? {
        var text = raw.trim()
        if (text.isEmpty()) return null

        // QR payloads are the bare address, but a label wrapped around it is a common scanning
        // failure; start at the first http(s) marker.
        val start = listOf("http://", "https://")
            .map { text.indexOf(it, ignoreCase = true) }
            .filter { it >= 0 }
            .minOrNull()
        if (start != null && start > 0) text = text.substring(start)
        text = text.substringBefore(' ')
            .substringBefore('\n')
            .substringBefore('\r')
            .substringBefore('\t')
        if (!text.contains("://")) text = "http://$text"
        return runCatching { URI(text) }.getOrNull()
    }

    /**
     * The TV mints 8 characters from [TOKEN_ALPHABET] (no i/l/o/0/1). Checking the same shape
     * keeps route words such as `/quiz` or `/kidswall` from being mistaken for a bare token.
     */
    private fun isValidToken(token: String): Boolean =
        token.length == TOKEN_LENGTH && token.all { it in TOKEN_ALPHABET }

    private fun effectivePort(uri: URI): Int = if (uri.port >= 0) {
        uri.port
    } else {
        when (uri.scheme?.lowercase()) {
            "http" -> 80
            "https" -> 443
            else -> -1
        }
    }
}