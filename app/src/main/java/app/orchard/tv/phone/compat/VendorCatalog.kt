package app.orchard.tv.phone.compat

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * The shipped vendor table read from `assets/phone-vendors.json`.
 *
 * This table is the only place vendor routes and flags are added; a new brand should not need a
 * Kotlin class. Parsing is strict on purpose: a typo that silently turned a route into "no
 * route" would be exactly the kind of quiet degradation the project forbids.
 */
class VendorCatalog private constructor(private val profiles: List<VendorProfile>) {
    val vendors: List<PhoneVendor> get() = profiles.map { it.vendor }

    /**
     * The profile owning this device, or GENERIC. Only entries with a non-empty match can win;
     * an unknown manufacturer/brand is never mapped to a nearby vendor.
     */
    fun profileFor(manufacturer: String?, brand: String?): VendorProfile =
        profiles.firstOrNull {
            it.vendor != PhoneVendor.GENERIC && it.match.matches(manufacturer, brand)
        } ?: generic

    fun profileFor(vendor: PhoneVendor): VendorProfile =
        profiles.firstOrNull { it.vendor == vendor }
            ?: throw IllegalArgumentException("Vendor ${vendor.id} is missing from the catalog")

    val generic: VendorProfile get() = profiles.first { it.vendor == PhoneVendor.GENERIC }

    companion object {
        const val ASSET_PATH = "phone-vendors.json"

        /** Bumped whenever the schema below changes; a mismatch is a data error, not a guess. */
        const val SCHEMA_VERSION = 2

        private val ROOT_KEYS = setOf("schemaVersion", "vendors")
        private val PROFILE_KEYS =
            setOf("id", "match", "routes", "flags", "manual", "backgroundPopup", "powerSave")
        private val MATCH_KEYS = setOf("manufacturer", "brand")
        private val ROUTE_KEYS = setOf("candidates")
        private val CANDIDATE_KEYS =
            setOf("action", "package", "component", "category", "query", "data", "extras", "os")
        private val OS_KEYS = setOf("family", "majorMin", "majorMax")
        private val FLAG_KEYS = setOf("resetsAccessibilityOnBoot")
        private val POPUP_KEYS = setOf("required", "permission", "verifiedOn", "manual")
        private val MANUAL_STEP_KEYS = setOf("text", "os")
        private val ROUTE_IDS = RouteKey.entries.map { it.id }.toSet()
        private val POWER_SAVE_KEYS = setOf(
            "support",
            "packages",
            "verifiedOn",
            "models",
            "reason",
            "manual",
        )

        fun load(assets: AssetManager, path: String = ASSET_PATH): VendorCatalog {
            val text = assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        /** Parses and validates the catalog. Any inconsistency throws; nothing is defaulted. */
        fun parse(json: String): VendorCatalog {
            val root = runCatching { JSONObject(json) }.getOrElse { cause ->
                throw IllegalArgumentException(
                    "phone-vendors.json is not valid JSON: ${cause.message}",
                    cause,
                )
            }
            root.rejectUnknownKeys("vendor catalog", ROOT_KEYS)
            val schemaVersion = root.opt("schemaVersion")
            if (schemaVersion !is Int || schemaVersion != SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "phone-vendors.json schemaVersion must be $SCHEMA_VERSION",
                )
            }
            val array = root.optJSONArray("vendors")
                ?: throw IllegalArgumentException("phone-vendors.json has no vendors array")
            val profiles = ArrayList<VendorProfile>(array.length())
            val seen = HashSet<PhoneVendor>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index)
                    ?: throw IllegalArgumentException("vendors[$index] is not an object")
                val profile = parseProfile(item, index)
                if (!seen.add(profile.vendor)) {
                    throw IllegalArgumentException(
                        "vendors[$index] duplicates vendor ${profile.vendor.id}",
                    )
                }
                profiles.add(profile)
            }
            if (PhoneVendor.GENERIC !in seen) {
                throw IllegalArgumentException("phone-vendors.json must contain the generic profile")
            }
            return VendorCatalog(profiles)
        }

        private fun parseProfile(item: JSONObject, index: Int): VendorProfile {
            item.rejectUnknownKeys("vendors[$index]", PROFILE_KEYS)
            val id = item.optString("id", "").trim()
            val vendor = PhoneVendor.fromId(id)
                ?: throw IllegalArgumentException("vendors[$index] has unknown id '$id'")
            val matchJson = item.optJSONObject("match")
                ?: throw IllegalArgumentException("vendors[$index] has no match object")
            matchJson.rejectUnknownKeys("vendors[$index].match", MATCH_KEYS)
            val manufacturers = matchJson.requireStringSet("manufacturer", "vendors[$index].match")
            val brands = matchJson.requireStringSet("brand", "vendors[$index].match")
            if (vendor == PhoneVendor.GENERIC && (manufacturers.isNotEmpty() || brands.isNotEmpty())) {
                throw IllegalArgumentException("the generic profile must not match any device")
            }
            val popup = parseBackgroundPopup(
                item.optJSONObject("backgroundPopup"),
                "vendors[$index].backgroundPopup",
            )
            if (popup.required == BackgroundPopupRequirement.YES && popup.manual.isEmpty()) {
                throw IllegalArgumentException(
                    "vendors[$index].backgroundPopup.manual is required when required is yes",
                )
            }
            return VendorProfile(
                vendor = vendor,
                match = VendorMatch(manufacturers, brands),
                routes = parseRoutes(item.optJSONObject("routes"), index),
                flags = parseFlags(item.optJSONObject("flags"), index),
                manual = parseManual(item.optJSONArray("manual"), "vendors[$index].manual"),
                backgroundPopup = popup,
                powerSave = parsePowerSave(item.optJSONObject("powerSave"), index),
            )
        }

        private fun parseRoutes(json: JSONObject?, index: Int): Map<RouteKey, List<VendorRoute>> {
            if (json == null) return emptyMap()
            json.rejectUnknownKeys("vendors[$index].routes", ROUTE_IDS)
            val routes = LinkedHashMap<RouteKey, List<VendorRoute>>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val keyText = keys.next()
                val key = RouteKey.fromId(keyText)
                    ?: throw IllegalArgumentException(
                        "vendors[$index].routes has unknown key '$keyText'",
                    )
                val routeJson = json.optJSONObject(keyText)
                    ?: throw IllegalArgumentException(
                        "vendors[$index].routes.$keyText is not an object",
                    )
                routeJson.rejectUnknownKeys("vendors[$index].routes.$keyText", ROUTE_KEYS)
                val array = routeJson.optJSONArray("candidates")
                    ?: throw IllegalArgumentException(
                        "vendors[$index].routes.$keyText.candidates must be an array",
                    )
                if (array.length() == 0) {
                    throw IllegalArgumentException(
                        "vendors[$index].routes.$keyText.candidates must not be empty",
                    )
                }
                val candidates = ArrayList<VendorRoute>(array.length())
                for (candidateIndex in 0 until array.length()) {
                    val candidate = array.optJSONObject(candidateIndex)
                        ?: throw IllegalArgumentException(
                            "vendors[$index].routes.$keyText.candidates[$candidateIndex] " +
                                "is not an object",
                        )
                    candidates.add(
                        parseCandidate(
                            candidate,
                            "vendors[$index].routes.$keyText.candidates[$candidateIndex]",
                        ),
                    )
                }
                routes[key] = candidates
            }
            return routes
        }

        private fun parseCandidate(json: JSONObject, context: String): VendorRoute {
            json.rejectUnknownKeys(context, CANDIDATE_KEYS)
            val action = json.optString("action", "").trim()
            val component = json.optString("component", "").trim()
            if (action.isEmpty() && component.isEmpty()) {
                throw IllegalArgumentException("$context needs action or component")
            }
            if (component.isNotEmpty()) {
                if (json.has("package")) {
                    throw IllegalArgumentException("$context.package is not valid with component")
                }
                // Pure string validation: the catalog also parses in local unit tests, where
                // framework methods are stubs. The probe re-parses at runtime with ComponentName
                // and reports the route unavailable if it fails there.
                val slash = component.indexOf('/')
                if (slash <= 0 || slash == component.length - 1 ||
                    component.indexOf('/', slash + 1) >= 0
                ) {
                    throw IllegalArgumentException("$context.component is not package/class")
                }
            }
            val packageName = if (json.has("package")) {
                val raw = json.opt("package")
                if (raw !is String || raw.trim().isEmpty()) {
                    throw IllegalArgumentException("$context.package must be a non-empty string")
                }
                raw.trim()
            } else {
                null
            }
            val category = json.optionalNonEmptyString("category", context)
            if (category != null && action.isEmpty()) {
                throw IllegalArgumentException("$context.category is only valid with action")
            }
            val query = json.optionalNonEmptyString("query", context)
            if (query != null && action.isEmpty()) {
                throw IllegalArgumentException("$context.query is only valid with action")
            }
            val data = json.optionalNonEmptyString("data", context)
            val extras = parseExtras(json.optJSONObject("extras"), "$context.extras")
            return VendorRoute(
                action = action.ifEmpty { null },
                packageName = packageName,
                component = component.ifEmpty { null },
                category = category,
                query = query,
                data = data,
                extras = extras,
                os = parseOs(json.optJSONObject("os"), "$context.os"),
            )
        }

        private fun parseExtras(json: JSONObject?, context: String): Map<String, String> {
            if (json == null) return emptyMap()
            val extras = LinkedHashMap<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.trim().isEmpty()) {
                    throw IllegalArgumentException("$context has an empty key")
                }
                val raw = json.opt(key)
                if (raw !is String || raw.isEmpty()) {
                    throw IllegalArgumentException("$context.$key must be a non-empty string")
                }
                extras[key] = raw
            }
            return extras
        }

        private fun parseOs(json: JSONObject?, context: String): VendorOsCondition? {
            if (json == null) return null
            json.rejectUnknownKeys(context, OS_KEYS)
            if (json.length() == 0) {
                throw IllegalArgumentException("$context must not be empty")
            }
            val families = when (val raw = json.opt("family")) {
                null -> emptySet()
                is String -> setOf(raw.trim())
                is JSONArray -> parseStringSet(raw, "$context.family")
                else -> throw IllegalArgumentException(
                    "$context.family must be a string or an array of strings",
                )
            }
            val majorMin = json.optionalInt("majorMin", context)
            val majorMax = json.optionalInt("majorMax", context)
            if (majorMin != null && majorMax != null && majorMin > majorMax) {
                throw IllegalArgumentException("$context.majorMin must not exceed majorMax")
            }
            return VendorOsCondition(families, majorMin, majorMax)
        }

        private fun parseFlags(json: JSONObject?, index: Int): VendorFlags {
            if (json == null) return VendorFlags()
            json.rejectUnknownKeys("vendors[$index].flags", FLAG_KEYS)
            var resetsAccessibilityOnBoot: Boolean? = null
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = json.opt(key)
                if (raw !is Boolean) {
                    throw IllegalArgumentException(
                        "vendors[$index].flags.$key must be true or false",
                    )
                }
                when (key) {
                    "resetsAccessibilityOnBoot" -> resetsAccessibilityOnBoot = raw
                    else -> throw IllegalArgumentException(
                        "vendors[$index].flags has unknown key '$key'",
                    )
                }
            }
            return VendorFlags(resetsAccessibilityOnBoot)
        }

        private fun parseBackgroundPopup(json: JSONObject?, context: String): VendorBackgroundPopup {
            val item = json ?: throw IllegalArgumentException("$context must be an object")
            item.rejectUnknownKeys(context, POPUP_KEYS)
            val requiredText = item.requireNonEmptyString("required", context)
            val required = BackgroundPopupRequirement.fromId(requiredText)
                ?: throw IllegalArgumentException(
                    "$context.required has unknown value '$requiredText'",
                )
            val permission = item.optionalNonEmptyString("permission", context)
            val verifiedOn = parseStringList(item.optJSONArray("verifiedOn"), "$context.verifiedOn")
            val manual = parseManual(item.optJSONArray("manual"), "$context.manual")
            return VendorBackgroundPopup(required, permission, verifiedOn, manual)
        }

        private fun parseManual(json: JSONArray?, context: String): List<VendorManualStep> {
            if (json == null) return emptyList()
            val steps = ArrayList<VendorManualStep>(json.length())
            val seen = HashSet<String>()
            for (index in 0 until json.length()) {
                when (val raw = json.opt(index)) {
                    is String -> {
                        val text = raw.trim()
                        if (text.isEmpty()) {
                            throw IllegalArgumentException("$context[$index] must not be empty")
                        }
                        if (!seen.add(text)) {
                            throw IllegalArgumentException("$context repeats '$text'")
                        }
                        steps.add(VendorManualStep(text))
                    }
                    is JSONObject -> {
                        raw.rejectUnknownKeys("$context[$index]", MANUAL_STEP_KEYS)
                        val text = raw.requireNonEmptyString("text", "$context[$index]")
                        if (!seen.add(text)) {
                            throw IllegalArgumentException("$context repeats '$text'")
                        }
                        steps.add(
                            VendorManualStep(
                                text,
                                parseOs(raw.optJSONObject("os"), "$context[$index].os"),
                            ),
                        )
                    }
                    else -> throw IllegalArgumentException(
                        "$context[$index] must be a string or an object",
                    )
                }
            }
            return steps
        }

        private fun parsePowerSave(json: JSONObject?, index: Int): VendorPowerSave {
            val context = "vendors[$index].powerSave"
            val item = json ?: throw IllegalArgumentException("$context must be an object")
            item.rejectUnknownKeys(context, POWER_SAVE_KEYS)
            val supportText = item.requireNonEmptyString("support", context)
            val support = PowerSaveSupport.fromId(supportText)
                ?: throw IllegalArgumentException(
                    "$context.support has unknown value '$supportText'",
                )
            val packages = item.requireStringList("packages", context)
            val verifiedOn = item.requireStringList("verifiedOn", context)
            val models = parseStringList(item.optJSONArray("models"), "$context.models")
            val reason = item.optionalNonEmptyString("reason", context)
            val manual = parseStringList(item.optJSONArray("manual"), "$context.manual")

            when (support) {
                PowerSaveSupport.UNSUPPORTED -> {
                    if (packages.isNotEmpty()) {
                        throw IllegalArgumentException(
                            "$context.packages must be empty for unsupported",
                        )
                    }
                    if (verifiedOn.isNotEmpty()) {
                        throw IllegalArgumentException(
                            "$context.verifiedOn must be empty for unsupported",
                        )
                    }
                    if (models.isNotEmpty()) {
                        throw IllegalArgumentException(
                            "$context.models must be empty for unsupported",
                        )
                    }
                    if (reason == null) {
                        throw IllegalArgumentException(
                            "$context.reason is required for unsupported",
                        )
                    }
                }
                PowerSaveSupport.CANDIDATE -> {
                    if (packages.isEmpty()) {
                        throw IllegalArgumentException(
                            "$context.packages is required for candidate",
                        )
                    }
                    if (models.isNotEmpty()) {
                        throw IllegalArgumentException(
                            "$context.models must be empty for candidate",
                        )
                    }
                    if (reason == null) {
                        throw IllegalArgumentException(
                            "$context.reason is required for candidate",
                        )
                    }
                }
                PowerSaveSupport.VERIFIED -> {
                    if (packages.isEmpty()) {
                        throw IllegalArgumentException(
                            "$context.packages is required for verified",
                        )
                    }
                    if (verifiedOn.isEmpty()) {
                        throw IllegalArgumentException(
                            "$context.verifiedOn is required for verified",
                        )
                    }
                    if (models.isEmpty()) {
                        throw IllegalArgumentException(
                            "$context.models is required for verified",
                        )
                    }
                }
            }
            return VendorPowerSave(
                support = support,
                packages = packages,
                verifiedOn = verifiedOn,
                models = models,
                reason = reason,
                manualSteps = manual,
            )
        }

        private fun parseStringList(json: JSONArray?, context: String): List<String> {
            if (json == null) return emptyList()
            val values = ArrayList<String>(json.length())
            val seen = HashSet<String>()
            for (index in 0 until json.length()) {
                val raw = json.opt(index)
                if (raw !is String || raw.trim().isEmpty()) {
                    throw IllegalArgumentException(
                        "$context[$index] must be a non-empty string",
                    )
                }
                val value = raw.trim()
                if (!seen.add(value)) {
                    throw IllegalArgumentException("$context repeats '$value'")
                }
                values.add(value)
            }
            return values
        }

        private fun JSONObject.requireStringList(key: String, context: String): List<String> {
            val array = optJSONArray(key)
                ?: throw IllegalArgumentException("$context.$key must be an array")
            return parseStringList(array, "$context.$key")
        }

        private fun JSONObject.requireNonEmptyString(key: String, context: String): String {
            val raw = opt(key)
            if (raw !is String || raw.trim().isEmpty()) {
                throw IllegalArgumentException("$context.$key must be a non-empty string")
            }
            return raw.trim()
        }

        private fun JSONObject.optionalNonEmptyString(key: String, context: String): String? {
            if (!has(key)) return null
            val raw = opt(key)
            if (raw !is String || raw.trim().isEmpty()) {
                throw IllegalArgumentException("$context.$key must be a non-empty string")
            }
            return raw.trim()
        }

        private fun JSONObject.optionalInt(key: String, context: String): Int? {
            if (!has(key)) return null
            val raw = opt(key)
            if (raw !is Int) {
                throw IllegalArgumentException("$context.$key must be an integer")
            }
            return raw
        }

        private fun JSONObject.requireStringSet(key: String, context: String): Set<String> {
            val array = optJSONArray(key)
                ?: throw IllegalArgumentException("$context.$key must be an array")
            return parseStringSet(array, "$context.$key")
        }

        private fun parseStringSet(array: JSONArray, context: String): Set<String> {
            val values = LinkedHashSet<String>()
            for (index in 0 until array.length()) {
                val raw = array.opt(index)
                if (raw !is String || raw.trim().isEmpty()) {
                    throw IllegalArgumentException("$context[$index] must be a non-empty string")
                }
                val value = raw.trim()
                if (!values.add(value)) {
                    throw IllegalArgumentException("$context repeats '$value'")
                }
            }
            return values
        }

        private fun JSONObject.rejectUnknownKeys(context: String, allowed: Set<String>) {
            val unknown = keys().asSequence().filterNot { it in allowed }.toList()
            if (unknown.isNotEmpty()) {
                throw IllegalArgumentException(
                    "$context has unknown keys: ${unknown.joinToString()}",
                )
            }
        }
    }
}