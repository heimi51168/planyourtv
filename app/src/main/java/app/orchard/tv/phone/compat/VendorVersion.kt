package app.orchard.tv.phone.compat

/**
 * A ROM family and its major/minor version parsed from a build string.
 *
 * [UNKNOWN] is a legal value. The catalog never guesses a version or falls back to "the closest
 * known one" for a single route condition: an unrecognised build simply has no version here.
 * Profile selection uses [PhoneOsVersion] and the catalog's explicit nearest-version rule.
 */
data class VendorVersion(
    val family: String?,
    val major: Int?,
    val raw: String,
    val minor: Int? = null,
) {
    val isKnown: Boolean get() = family != null

    companion object {
        val UNKNOWN = VendorVersion(family = null, major = null, raw = "")

        private val FAMILIES = mapOf(
            "miui" to "MIUI",
            "hyperos" to "HyperOS",
            "coloros" to "ColorOS",
            "oxygenos" to "OxygenOS",
            "originos" to "OriginOS",
            "funtouch" to "Funtouch",
            "magicos" to "MagicOS",
            "emui" to "EMUI",
            "harmonyos" to "HarmonyOS",
            "one ui" to "One UI",
            "zui" to "ZUI",
        )

        private val PATTERN = Regex(
            "(?<![A-Za-z0-9])(MIUI|HyperOS|ColorOS|OxygenOS|OriginOS|Funtouch|MagicOS|EMUI|HarmonyOS|One UI|ZUI)[\\s_-]*(\\d+(?:\\.\\d+)*)?",
            RegexOption.IGNORE_CASE,
        )

        fun parse(raw: String?): VendorVersion {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return UNKNOWN
            val match = PATTERN.find(text) ?: return VendorVersion(null, null, text)
            val family = FAMILIES[match.groupValues[1].lowercase()] ?: return VendorVersion(null, null, text)
            val numbers = match.groupValues[2].split('.').mapNotNull { it.toIntOrNull() }
            val major = numbers.getOrNull(0)
            val minor = numbers.getOrNull(1)
            return VendorVersion(family, major, text, minor)
        }
    }
}