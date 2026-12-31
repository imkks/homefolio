package com.homefolio.privacy

/**
 * Input for the consent-sheet disclosure, kept independent of core/feeds so
 * privacy has no dependency on feed internals; the app maps each feed
 * source to one of these.
 */
data class SourceDisclosure(
    val displayName: String,
    val host: String,
    /** Plain-language: exactly what user-derived data the request contains. */
    val whatIsSent: String,
    val purpose: String,
    val enabledByDefault: Boolean,
)

/** Render-ready consent sheet content. No analytics, no tracking, ever. */
data class NetworkDisclosure(
    val title: String,
    val intro: String,
    val sourceLines: List<String>,
    val neverSentLines: List<String>,
    val controlLines: List<String>,
) {
    fun fullText(): String = buildString {
        appendLine(title)
        appendLine()
        appendLine(intro)
        appendLine()
        sourceLines.forEach { appendLine(it) }
        appendLine()
        neverSentLines.forEach { appendLine(it) }
        appendLine()
        controlLines.forEach { appendLine(it) }
    }.trimEnd()
}

object DisclosureBuilder {
    fun build(sources: List<SourceDisclosure>): NetworkDisclosure {
        require(sources.isNotEmpty()) { "Disclosure needs at least one source" }
        return NetworkDisclosure(
            title = "Prices come from public sources — only with your OK",
            intro = "Homefolio has no server and no account. Your holdings stay on this phone. " +
                "To value them, the app can download public prices from the sources below. " +
                "Nothing is fetched until you allow it, and you can turn each source off separately.",
            sourceLines = sources.map { s ->
                val default = if (s.enabledByDefault) "on if you allow" else "off unless you turn it on"
                "• ${s.displayName} (${s.host}) — ${s.purpose}. Sent: ${s.whatIsSent}. Default: $default."
            },
            neverSentLines = listOf(
                // Accurate, not absolute: a per-holding lookup
                // sends that holding's scheme code or symbol (the
                // per-source lines above say so), which names the
                // instrument. Quantity, amount, PAN and name never go.
                "Never sent, to anyone: your PAN, your name, how much " +
                    "you own, or any amount. Per-holding lookups send " +
                    "only the fund or share code named above.",
                "No analytics, no ads, no tracking SDKs.",
            ),
            controlLines = listOf(
                "Every request is recorded in Privacy Centre → \"What left this phone\" so you can check this yourself.",
                "You can revoke this permission any time; prices already downloaded stay on the phone until you delete them.",
            ),
        )
    }
}
