package app.orchard.tv.phone.compat

import java.util.Locale

/**
 * A vendor id declared by the vendor catalog (`phone-vendors/`).
 *
 * The catalog owns the list of known vendors: adding a brand is a data change under
 * `app/src/phone/assets/phone-vendors/<id>/`, not an edit to this file. IDs are lower-case
 * slugs; [fromId] only validates the shape and never maps an unknown id to a nearby vendor.
 */
data class PhoneVendor(val id: String) {
    companion object {
        val XIAOMI = PhoneVendor("xiaomi")
        val HONOR = PhoneVendor("honor")
        val HUAWEI = PhoneVendor("huawei")
        val OPPO = PhoneVendor("oppo")
        val VIVO = PhoneVendor("vivo")
        val LENOVO = PhoneVendor("lenovo")
        val SAMSUNG = PhoneVendor("samsung")
        val GENERIC = PhoneVendor("generic")

        /** Built-in ids for tests and code that refers to a measured vendor. */
        val BUILT_IN: List<PhoneVendor> = listOf(
            XIAOMI, HONOR, HUAWEI, OPPO, VIVO, LENOVO, SAMSUNG, GENERIC,
        )

        private val VALID_ID = Regex("[a-z0-9][a-z0-9_-]*")

        /** Null when [id] is not a valid vendor slug; any valid slug is accepted. */
        fun fromId(id: String): PhoneVendor? {
            val normalized = id.trim().lowercase(Locale.ROOT)
            if (normalized.isEmpty() || !VALID_ID.matches(normalized)) return null
            return PhoneVendor(normalized)
        }
    }
}