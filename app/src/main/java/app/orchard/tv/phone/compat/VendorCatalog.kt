package app.orchard.tv.phone.compat

import android.content.res.AssetManager
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * The shipped vendor table read from `assets/phone-vendors/`: one file per vendor
 * (`<id>/vendor.json`) and optional version overrides (`<id>/versions/<name>.json`), plus
 * `generic.json`.
 *
 * This directory is the only place vendor routes and flags are added; a new brand or a new ROM
 * version is data, not a shared Kotlin file. Parsing is strict on purpose: a typo that silently
 * turned a route into "no route" would be exactly the kind of quiet degradation the project
 * forbids.
 */
class VendorCatalog private constructor(
    private val profiles: List<VendorProfile>,
    private val versionsByVendor: Map<PhoneVendor, List<VendorVersionProfile>> = emptyMap(),
) {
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

    fun versionsFor(vendor: PhoneVendor): List<VendorVersionProfile> =
        versionsByVendor[vendor].orEmpty()

    val generic: VendorProfile get() = profiles.first { it.vendor == PhoneVendor.GENERIC }

    /**
     * Resolves a version profile for [base] against [osVersion]: exact match within the same
     * ROM family first, otherwise the closest version in that family (distance tie prefers the
     * lower version). An unknown vendor/version uses the brand base profile or generic; it never
     * borrows another brand's or family's version profile.
     */
    fun resolve(base: VendorProfile, osVersion: PhoneOsVersion): ResolvedVendorProfile {
        if (base.vendor == PhoneVendor.GENERIC) {
            return ResolvedVendorProfile(base, osVersion, ProfileMatch.GENERIC)
        }
        val versions = versionsByVendor[base.vendor].orEmpty()
        if (!osVersion.isKnown) {
            return ResolvedVendorProfile(base, osVersion, ProfileMatch.UNKNOWN_VERSION)
        }
        val familyMatches = versions.filter {
            it.os.family.equals(osVersion.family, ignoreCase = true)
        }
        if (familyMatches.isEmpty()) {
            return ResolvedVendorProfile(base, osVersion, ProfileMatch.BASE)
        }
        val deviceMajor = osVersion.major ?: 0
        val deviceMinor = osVersion.minor ?: 0
        val exact = familyMatches.firstOrNull {
            it.os.major == deviceMajor && it.os.minor == deviceMinor
        }
        if (exact != null) {
            return ResolvedVendorProfile(
                profile = applyVersion(base, exact),
                osVersion = osVersion,
                match = ProfileMatch.EXACT,
                selectedVersion = exact.os,
            )
        }
        val nearest = familyMatches.minWithOrNull(
            compareBy<VendorVersionProfile>(
                { kotlin.math.abs(it.os.major - deviceMajor) },
                { kotlin.math.abs(it.os.minor - deviceMinor) },
                { it.os.major },
                { it.os.minor },
            ),
        )!!
        return ResolvedVendorProfile(
            profile = applyVersion(base, nearest),
            osVersion = osVersion,
            match = ProfileMatch.NEAREST,
            selectedVersion = nearest.os,
        )
    }

    private fun applyVersion(base: VendorProfile, version: VendorVersionProfile): VendorProfile {
        val override = version.override
        val navigation = mergeNavigation(base.navigation, override.navigation)
        var capabilities = base.capabilities
        if (override.powerSave != null) {
            capabilities = capabilities +
                (CapabilityId.POWER_SAVE to derivePowerSaveCapability(override.powerSave))
        }
        if (override.capabilities != null) {
            capabilities = capabilities + override.capabilities
        }
        val mergedRoutes = if (override.routes == null) base.routes else base.routes + override.routes
        val mergedRouteManuals = if (override.routes == null) {
            base.routeManuals
        } else {
            mergeRouteManuals(base.routeManuals, override.routeManuals)
        }
        val mergedRouteVerifiedOn = if (override.routes == null) {
            base.routeVerifiedOn
        } else {
            mergeRouteVerifiedOn(base.routeVerifiedOn, override.routeVerifiedOn)
        }
        return base.copy(
            routes = mergedRoutes,
            routeManuals = mergedRouteManuals,
            routeVerifiedOn = mergedRouteVerifiedOn,
            flags = override.flags ?: base.flags,
            manual = override.manual ?: base.manual,
            backgroundPopup = override.backgroundPopup ?: base.backgroundPopup,
            powerSave = override.powerSave ?: base.powerSave,
            hooksClass = version.hooksClass ?: base.hooksClass,
            capabilities = if (override.navigation != null && navigation != null) {
                capabilities + (CapabilityId.NAVIGATION_MODE to deriveNavigationCapability(navigation))
            } else {
                capabilities
            },
            packageRoles = if (override.packageRoles == null) {
                base.packageRoles
            } else {
                base.packageRoles + override.packageRoles
            },
            navigation = navigation,
            brightness = override.brightness ?: base.brightness,
        )
    }

    companion object {
        const val ASSET_PATH = "phone-vendors"

        /** Schema version of the directory layout. */
        const val SCHEMA_VERSION = 3

        /** Legacy single-file test fixture schema, kept read-only for existing parser tests. */
        private const val LEGACY_SCHEMA_VERSION = 2

        private val ROOT_KEYS = setOf("schemaVersion", "vendors")
        private val PROFILE_KEYS =
            setOf("id", "match", "routes", "flags", "manual", "backgroundPopup", "powerSave")
        private val V3_PROFILE_KEYS = setOf(
            "schemaVersion",
            "id",
            "match",
            "hooksClass",
            "versionProps",
            "sdkVersions",
            "routes",
            "flags",
            "manual",
            "backgroundPopup",
            "powerSave",
            "capabilities",
            "packageRoles",
            "navigation",
            "brightness",
        )
        private val V3_VERSION_KEYS = setOf(
            "schemaVersion",
            "os",
            "hooksClass",
            "routes",
            "flags",
            "manual",
            "backgroundPopup",
            "powerSave",
            "capabilities",
            "packageRoles",
            "navigation",
            "brightness",
        )
        private val CAPABILITIES_KEYS = CapabilityId.entries.map { it.id }.toSet()
        private val CAPABILITY_KEYS = setOf(
            "required",
            "state",
            "provision",
            "verifiedOn",
        )
        private val PROBE_KEYS = setOf(
            "probe",
            "permission",
            "appOp",
            "setting",
            "shell",
            "expect",
        )
        private val PROVISION_KEYS = setOf("os", "shell", "route", "manual")
        private val SHELL_COMMAND_KEYS = setOf(
            "cmd",
            "verify",
            "optional",
            "declaredPermission",
        )
        private val PACKAGE_ROLE_KEYS = PackageRole.entries.map { it.id }.toSet()
        private val VERSION_OS_KEYS = setOf("family", "major", "minor")
        private val SDK_VERSION_KEYS = setOf("family", "major", "minor")
        private val MATCH_KEYS = setOf("manufacturer", "brand")
        private val ROUTE_KEYS = setOf("candidates", "manual", "verifiedOn")
        private val NAVIGATION_ROUTE_KEYS = setOf("candidates")
        private val CANDIDATE_KEYS =
            setOf("action", "package", "component", "category", "query", "data", "extras", "os")
        private val OS_KEYS = setOf("family", "majorMin", "majorMax", "sdkMin", "sdkMax")
        private val FLAG_KEYS = setOf(
            "resetsAccessibilityOnBoot",
            "recentTasksTrimExcluded",
            "autostartAutoConfigured",
            "requiresDeveloperOptions",
            "requiresDisablePermissionMonitoring",
            "settingsActionsOpenInMultiPane",
        )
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
        private val NAVIGATION_KEYS = setOf("reads", "switch", "route", "manual", "verifiedOn")
        private val BRIGHTNESS_KEYS = setOf(
            "manualModeSetting",
            "manualModeAction",
            "verifiedOn",
        )
        private val NAVIGATION_READ_KEYS =
            setOf("setting", "resource", "values", "os", "onlyIfPresent", "stopOnUnknown")
        private val NAVIGATION_RESOURCE =
            Regex("^[A-Za-z][A-Za-z0-9_.]*:[a-z][a-z0-9_]*/[A-Za-z0-9_.]+$")
        private val NAVIGATION_SWITCH_KEYS =
            setOf("os", "ifSettingPresent", "shell", "setting", "value")
        private val NAVIGATION_SWITCH_SHELL_KEYS = setOf("cmd", "verify")
        private val NAVIGATION_SETTING_NAMESPACES = setOf("secure", "global", "system")
        private val NAVIGATION_SETTING_VALUE = Regex("^[A-Za-z0-9_.-]+$")

        /**
         * Guards AssetManager directory listing and caches the immutable shipped catalog.
         *
         * Several callers (guard health, status page vendor state, adaptation report) resolve the
         * catalog concurrently; concurrent AssetManager.list/open calls on the same AssetManager
         * can return an empty child list for a real directory on Android 16, turning a directory
         * into a FileNotFoundException. Loading is serialized and the result is reused.
         */
        private val loadLock = Any()
        private val assetCache = HashMap<Pair<AssetManager, String>, VendorCatalog>()

        fun load(assets: AssetManager, path: String = ASSET_PATH): VendorCatalog =
            synchronized(loadLock) {
                assetCache[assets to path]?.let { return it }
                val docs = LinkedHashMap<String, String>()
                collectAssets(assets, path, path, docs)
                val catalog = parseDirectory(docs)
                assetCache[assets to path] = catalog
                catalog
            }

        /** JVM/test loader: reads the same directory tree from disk. */
        fun loadDirectory(root: File): VendorCatalog {
            val docs = LinkedHashMap<String, String>()
            root.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
                .forEach { file ->
                    docs[file.relativeTo(root).invariantSeparatorsPath] =
                        file.readText(Charsets.UTF_8)
                }
            return parseDirectory(docs)
        }

        private fun collectAssets(
            assets: AssetManager,
            root: String,
            dir: String,
            out: MutableMap<String, String>,
        ) {
            val children = assets.list(dir)?.sorted().orEmpty()
            if (children.isEmpty()) {
                val key = dir.removePrefix("$root/")
                out[key] = assets.open(dir).bufferedReader(Charsets.UTF_8).use { it.readText() }
                return
            }
            for (child in children) {
                val path = "$dir/$child"
                val isDir = assets.list(path)?.isNotEmpty() == true
                if (isDir) {
                    collectAssets(assets, root, path, out)
                } else {
                    val key = path.removePrefix("$root/")
                    out[key] = assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            }
        }

        /**
         * Parses the schemaVersion 3 directory documents keyed by relative path:
         * `generic.json`, `<vendor>/vendor.json`, `<vendor>/versions/<name>.json`.
         */
        fun parseDirectory(docs: Map<String, String>): VendorCatalog {
            val profiles = LinkedHashMap<PhoneVendor, VendorProfile>()
            val versionDocs = ArrayList<Pair<String, JSONObject>>()
            val ordered = docs.entries.sortedBy { normalizePath(it.key) }
            for ((rawPath, text) in ordered) {
                val path = normalizePath(rawPath)
                val json = parseJsonObject(text, path)
                when {
                    path == "generic.json" || (path.count { it == '/' } == 1 && path.endsWith("/vendor.json")) -> {
                        val profile = parseV3Profile(json, path)
                        val pathVendor = if (path == "generic.json") "generic" else path.substringBefore('/')
                        if (profile.vendor.id != pathVendor) {
                            throw IllegalArgumentException(
                                "$path declares vendor ${profile.vendor.id}, expected $pathVendor",
                            )
                        }
                        if (profiles.put(profile.vendor, profile) != null) {
                            throw IllegalArgumentException("duplicate vendor profile ${profile.vendor.id}")
                        }
                    }
                    path.count { it == '/' } == 2 && path.substringAfter('/').startsWith("versions/") -> {
                        versionDocs.add(path to json)
                    }
                    else -> throw IllegalArgumentException("unknown vendor catalog file: $path")
                }
            }
            if (PhoneVendor.GENERIC !in profiles) {
                throw IllegalArgumentException("phone-vendors/ must contain generic.json")
            }
            val manufacturers = HashMap<String, PhoneVendor>()
            val brands = HashMap<String, PhoneVendor>()
            for (profile in profiles.values) {
                if (profile.vendor == PhoneVendor.GENERIC) continue
                for (token in profile.match.manufacturers) {
                    val normalized = token.lowercase(Locale.ROOT)
                    val previous = manufacturers.put(normalized, profile.vendor)
                    if (previous != null && previous != profile.vendor) {
                        throw IllegalArgumentException(
                            "manufacturer '$token' is matched by both ${previous.id} and ${profile.vendor.id}",
                        )
                    }
                }
                for (token in profile.match.brands) {
                    val normalized = token.lowercase(Locale.ROOT)
                    val previous = brands.put(normalized, profile.vendor)
                    if (previous != null && previous != profile.vendor) {
                        throw IllegalArgumentException(
                            "brand '$token' is matched by both ${previous.id} and ${profile.vendor.id}",
                        )
                    }
                }
            }
            val versionsByVendor = LinkedHashMap<PhoneVendor, MutableList<VendorVersionProfile>>()
            val seenVersions = HashSet<String>()
            for ((path, json) in versionDocs) {
                val vendorId = path.substringBefore('/')
                val vendor = PhoneVendor.fromId(vendorId)
                    ?: throw IllegalArgumentException("$path has an invalid vendor id '$vendorId'")
                if (vendor !in profiles) {
                    throw IllegalArgumentException("$path references vendor ${vendor.id} without ${vendor.id}/vendor.json")
                }
                val version = parseV3Version(vendor, json, path)
                val key = "${vendor.id}/${version.os.key}"
                if (!seenVersions.add(key)) {
                    throw IllegalArgumentException("duplicate version profile $key")
                }
                versionsByVendor.getOrPut(vendor) { ArrayList() }.add(version)
            }
            val generic = profiles.getValue(PhoneVendor.GENERIC)
            val genericWithNavigation = generic.navigation?.let { navigation ->
                generic.copy(
                    capabilities = generic.capabilities +
                        (CapabilityId.NAVIGATION_MODE to deriveNavigationCapability(navigation)),
                )
            } ?: generic
            val mergedProfiles = profiles.values.map { profile ->
                if (profile.vendor == PhoneVendor.GENERIC) {
                    genericWithNavigation
                } else {
                    val navigation = mergeNavigation(genericWithNavigation.navigation, profile.navigation)
                    val capabilities = genericWithNavigation.capabilities + profile.capabilities
                    profile.copy(
                        routes = genericWithNavigation.routes + profile.routes,
                        routeManuals = mergeRouteManuals(
                            genericWithNavigation.routeManuals,
                            profile.routeManuals,
                        ),
                        routeVerifiedOn = mergeRouteVerifiedOn(
                            genericWithNavigation.routeVerifiedOn,
                            profile.routeVerifiedOn,
                        ),
                        capabilities = if (navigation == null) {
                            capabilities
                        } else {
                            capabilities +
                                (CapabilityId.NAVIGATION_MODE to deriveNavigationCapability(navigation))
                        },
                        packageRoles = genericWithNavigation.packageRoles + profile.packageRoles,
                        navigation = navigation,
                    )
                }
            }
            return VendorCatalog(mergedProfiles, versionsByVendor)
        }

        private fun normalizePath(path: String): String =
            path.replace('\\', '/').removePrefix("./").trimStart('/')

        private fun parseJsonObject(text: String, context: String): JSONObject =
            runCatching { JSONObject(text) }.getOrElse { cause ->
                throw IllegalArgumentException("$context is not valid JSON: ${cause.message}", cause)
            }

        private fun parseV3Profile(json: JSONObject, context: String): VendorProfile {
            json.rejectUnknownKeys(context, V3_PROFILE_KEYS)
            requireSchemaVersion(json, context)
            val id = json.requireNonEmptyString("id", context)
            val vendor = PhoneVendor.fromId(id)
                ?: throw IllegalArgumentException("$context has invalid vendor id '$id'")
            val matchJson = json.optJSONObject("match")
                ?: throw IllegalArgumentException("$context has no match object")
            matchJson.rejectUnknownKeys("$context.match", MATCH_KEYS)
            val manufacturers = matchJson.requireStringSet("manufacturer", "$context.match")
            val brands = matchJson.requireStringSet("brand", "$context.match")
            if (vendor == PhoneVendor.GENERIC && (manufacturers.isNotEmpty() || brands.isNotEmpty())) {
                throw IllegalArgumentException("the generic profile must not match any device")
            }
            if (vendor != PhoneVendor.GENERIC && manufacturers.isEmpty() && brands.isEmpty()) {
                throw IllegalArgumentException("$context.match must name at least one manufacturer or brand")
            }
            val popup = parseBackgroundPopup(
                json.optJSONObject("backgroundPopup"),
                "$context.backgroundPopup",
            )
            if (popup.required == BackgroundPopupRequirement.YES && popup.manual.isEmpty()) {
                throw IllegalArgumentException(
                    "$context.backgroundPopup.manual is required when required is yes",
                )
            }
            val parsedRoutes = parseRoutes(json.optJSONObject("routes"), "$context.routes")
            val routes = parsedRoutes.routes
            val manual = parseManual(json.optJSONArray("manual"), "$context.manual")
            val explicitCapabilities = parseCapabilities(
                json.optJSONObject("capabilities"),
                "$context.capabilities",
            )
            val packageRoles = parsePackageRoles(
                json.optJSONObject("packageRoles"),
                "$context.packageRoles",
            )
            val navigation = parseNavigation(json.optJSONObject("navigation"), "$context.navigation")
            val brightness = parseBrightness(json.optJSONObject("brightness"), "$context.brightness")
            val powerSave = parsePowerSave(json.optJSONObject("powerSave"), 0)
            val derivedCapabilities = deriveCapabilities(
                routes,
                manual,
                popup,
                parsedRoutes.manuals,
                parsedRoutes.verifiedOn,
            ) + (CapabilityId.POWER_SAVE to derivePowerSaveCapability(powerSave))
            return VendorProfile(
                vendor = vendor,
                match = VendorMatch(manufacturers, brands),
                routes = routes,
                routeManuals = parsedRoutes.manuals,
                routeVerifiedOn = parsedRoutes.verifiedOn,
                flags = parseFlags(json.optJSONObject("flags"), 0),
                manual = manual,
                backgroundPopup = popup,
                powerSave = powerSave,
                hooksClass = json.optionalNonEmptyString("hooksClass", context),
                versionProps = parseStringList(
                    json.optJSONArray("versionProps"),
                    "$context.versionProps",
                ),
                sdkVersions = parseSdkVersions(
                    json.optJSONObject("sdkVersions"),
                    "$context.sdkVersions",
                ),
                capabilities = derivedCapabilities + explicitCapabilities,
                packageRoles = packageRoles,
                navigation = navigation,
                brightness = brightness,
            )
        }

        private fun parseV3Version(
            vendor: PhoneVendor,
            json: JSONObject,
            context: String,
        ): VendorVersionProfile {
            json.rejectUnknownKeys(context, V3_VERSION_KEYS)
            requireSchemaVersion(json, context)
            val osJson = json.optJSONObject("os")
                ?: throw IllegalArgumentException("$context has no os object")
            osJson.rejectUnknownKeys("$context.os", VERSION_OS_KEYS)
            val family = osJson.requireNonEmptyString("family", "$context.os")
            val major = osJson.optionalInt("major", "$context.os")
                ?: throw IllegalArgumentException("$context.os.major is required")
            val minor = osJson.optionalInt("minor", "$context.os") ?: 0
            if (major < 0 || minor < 0) {
                throw IllegalArgumentException("$context.os version numbers must not be negative")
            }
            val hooksClass = json.optionalNonEmptyString("hooksClass", context)
            val parsedRoutes = if (json.has("routes")) {
                parseRoutes(json.optJSONObject("routes"), "$context.routes")
            } else {
                null
            }
            val routes = parsedRoutes?.routes
            val flags = if (json.has("flags")) parseFlags(json.optJSONObject("flags"), 0) else null
            val manual = if (json.has("manual")) {
                parseManual(json.optJSONArray("manual"), "$context.manual")
            } else {
                null
            }
            val popup = if (json.has("backgroundPopup")) {
                parseBackgroundPopup(json.optJSONObject("backgroundPopup"), "$context.backgroundPopup")
            } else {
                null
            }
            val powerSave = if (json.has("powerSave")) {
                parsePowerSave(json.optJSONObject("powerSave"), 0)
            } else {
                null
            }
            val capabilities = if (json.has("capabilities")) {
                parseCapabilities(json.optJSONObject("capabilities"), "$context.capabilities")
            } else {
                null
            }
            val packageRoles = if (json.has("packageRoles")) {
                parsePackageRoles(json.optJSONObject("packageRoles"), "$context.packageRoles")
            } else {
                null
            }
            val navigation = if (json.has("navigation")) {
                parseNavigation(json.optJSONObject("navigation"), "$context.navigation")
            } else {
                null
            }
            val brightness = if (json.has("brightness")) {
                parseBrightness(json.optJSONObject("brightness"), "$context.brightness")
            } else {
                null
            }
            val override = VendorProfileOverride(
                routes = routes,
                routeManuals = parsedRoutes?.manuals.orEmpty(),
                routeVerifiedOn = parsedRoutes?.verifiedOn.orEmpty(),
                flags = flags,
                manual = manual,
                backgroundPopup = popup,
                powerSave = powerSave,
                capabilities = capabilities,
                packageRoles = packageRoles,
                navigation = navigation,
                brightness = brightness,
            )
            if (hooksClass == null && routes == null && flags == null && manual == null &&
                popup == null && powerSave == null && capabilities == null && packageRoles == null &&
                navigation == null && brightness == null
            ) {
                throw IllegalArgumentException("$context has no hooksClass or override fields")
            }
            return VendorVersionProfile(
                vendor = vendor,
                os = VendorVersionSpec(family, major, minor),
                hooksClass = hooksClass,
                override = override,
            )
        }

        private fun requireSchemaVersion(json: JSONObject, context: String) {
            val schemaVersion = json.opt("schemaVersion")
            if (schemaVersion !is Int || schemaVersion != SCHEMA_VERSION) {
                throw IllegalArgumentException("$context schemaVersion must be $SCHEMA_VERSION")
            }
        }

        private fun parseSdkVersions(json: JSONObject?, context: String): Map<Int, VendorVersionSpec> {
            if (json == null) return emptyMap()
            val result = LinkedHashMap<Int, VendorVersionSpec>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val sdk = key.trim().toIntOrNull()
                if (sdk == null || sdk <= 0) {
                    throw IllegalArgumentException("$context.$key must be a positive SDK integer")
                }
                val item = json.optJSONObject(key)
                    ?: throw IllegalArgumentException("$context.$key must be an object")
                item.rejectUnknownKeys("$context.$key", SDK_VERSION_KEYS)
                val family = item.requireNonEmptyString("family", "$context.$key")
                val major = item.optionalInt("major", "$context.$key")
                    ?: throw IllegalArgumentException("$context.$key.major is required")
                val minor = item.optionalInt("minor", "$context.$key") ?: 0
                if (major < 0 || minor < 0) {
                    throw IllegalArgumentException("$context.$key numbers must not be negative")
                }
                result[sdk] = VendorVersionSpec(family, major, minor)
            }
            return result
        }

        private fun parseCapabilities(
            json: JSONObject?,
            context: String,
        ): Map<CapabilityId, SetupCapability> {
            if (json == null) return emptyMap()
            json.rejectUnknownKeys(context, CAPABILITIES_KEYS)
            val result = LinkedHashMap<CapabilityId, SetupCapability>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val id = CapabilityId.fromId(key)
                    ?: throw IllegalArgumentException("$context has unknown capability '$key'")
                val item = json.optJSONObject(key)
                    ?: throw IllegalArgumentException("$context.$key must be an object")
                result[id] = parseCapability(item, "$context.$key")
            }
            return result
        }

        private fun parseCapability(json: JSONObject, context: String): SetupCapability {
            json.rejectUnknownKeys(context, CAPABILITY_KEYS)
            val requiredText = json.requireNonEmptyString("required", context)
            val required = CapabilityRequirement.fromId(requiredText)
                ?: throw IllegalArgumentException("$context.required has unknown value '$requiredText'")
            val state = json.optJSONObject("state")?.let { parseCapabilityProbe(it, "$context.state") }
                ?: CapabilityProbe(CapabilityProbeKind.UNKNOWN)
            val verifiedOn = parseStringList(json.optJSONArray("verifiedOn"), "$context.verifiedOn")
            val provisionJson = json.optJSONArray("provision")
                ?: throw IllegalArgumentException("$context.provision must be an array")
            if (required == CapabilityRequirement.YES && provisionJson.length() == 0) {
                throw IllegalArgumentException("$context.provision must not be empty when required is yes")
            }
            val provision = ArrayList<CapabilityProvision>(provisionJson.length())
            for (index in 0 until provisionJson.length()) {
                val raw = provisionJson.optJSONObject(index)
                    ?: throw IllegalArgumentException("$context.provision[$index] must be an object")
                provision.add(parseCapabilityProvision(raw, "$context.provision[$index]"))
            }
            if (required == CapabilityRequirement.YES &&
                provision.none { it.manual.isNotEmpty() || it.route != null || it.shell.isNotEmpty() }
            ) {
                throw IllegalArgumentException("$context needs at least one provision step")
            }
            return SetupCapability(required, state, provision, verifiedOn)
        }

        private fun parseCapabilityProbe(json: JSONObject, context: String): CapabilityProbe {
            json.rejectUnknownKeys(context, PROBE_KEYS)
            val kindText = json.requireNonEmptyString("probe", context)
            val kind = CapabilityProbeKind.fromId(kindText)
                ?: throw IllegalArgumentException("$context.probe has unknown value '$kindText'")
            val permission = json.optionalNonEmptyString("permission", context)
            val appOp = json.optionalNonEmptyString("appOp", context)
            val setting = json.optionalNonEmptyString("setting", context)
            val shell = json.optionalNonEmptyString("shell", context)
            val expect = json.optionalNonEmptyString("expect", context)
            when (kind) {
                CapabilityProbeKind.PERMISSION -> require(permission != null) {
                    "$context.permission is required for probe permission"
                }
                CapabilityProbeKind.APPOPS -> require(appOp != null) {
                    "$context.appOp is required for probe appops"
                }
                CapabilityProbeKind.SETTING -> require(setting != null && ':' in setting && expect != null) {
                    "$context.setting must be namespace:key and expect is required for probe setting"
                }
                CapabilityProbeKind.SHELL -> require(shell != null && expect != null) {
                    "$context.shell and expect are required for probe shell"
                }
                else -> Unit
            }
            return CapabilityProbe(kind, permission, appOp, setting, shell, expect)
        }

        private fun parseCapabilityProvision(json: JSONObject, context: String): CapabilityProvision {
            json.rejectUnknownKeys(context, PROVISION_KEYS)
            val os = parseOs(json.optJSONObject("os"), "$context.os")
            val shell = if (json.has("shell")) {
                val array = json.optJSONArray("shell")
                    ?: throw IllegalArgumentException("$context.shell must be an array")
                if (array.length() == 0) {
                    throw IllegalArgumentException("$context.shell must not be empty")
                }
                val commands = ArrayList<ShellCommand>(array.length())
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                        ?: throw IllegalArgumentException("$context.shell[$index] must be an object")
                    item.rejectUnknownKeys("$context.shell[$index]", SHELL_COMMAND_KEYS)
                    val cmd = item.requireNonEmptyString("cmd", "$context.shell[$index]")
                    val verify = item.requireNonEmptyString("verify", "$context.shell[$index]")
                    val optional = if (item.has("optional")) {
                        val raw = item.opt("optional")
                        if (raw !is Boolean) {
                            throw IllegalArgumentException("$context.shell[$index].optional must be true or false")
                        }
                        raw
                    } else {
                        false
                    }
                    commands.add(
                        ShellCommand(
                            cmd = cmd,
                            verify = verify,
                            optional = optional,
                            declaredPermission = item.optionalNonEmptyString(
                                "declaredPermission",
                                "$context.shell[$index]",
                            ),
                        ),
                    )
                }
                commands
            } else {
                emptyList()
            }
            val route = if (json.has("route")) {
                val routeJson = json.optJSONObject("route")
                    ?: throw IllegalArgumentException("$context.route must be an object")
                parseCandidate(routeJson, "$context.route")
            } else {
                null
            }
            val manual = if (json.has("manual")) {
                val array = json.optJSONArray("manual")
                    ?: throw IllegalArgumentException("$context.manual must be an array")
                parseStringList(array, "$context.manual")
            } else {
                emptyList()
            }
            val populated = listOf(shell.isNotEmpty(), route != null, manual.isNotEmpty()).count { it }
            if (populated != 1) {
                throw IllegalArgumentException(
                    "$context must contain exactly one of shell, route or manual",
                )
            }
            return CapabilityProvision(os, shell, route, manual)
        }

        private fun parsePackageRoles(
            json: JSONObject?,
            context: String,
        ): Map<PackageRole, List<String>> {
            if (json == null) return emptyMap()
            json.rejectUnknownKeys(context, PACKAGE_ROLE_KEYS)
            val result = LinkedHashMap<PackageRole, List<String>>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val role = PackageRole.fromId(key)
                    ?: throw IllegalArgumentException("$context has unknown role '$key'")
                val array = json.optJSONArray(key)
                    ?: throw IllegalArgumentException("$context.$key must be an array")
                val values = parseStringList(array, "$context.$key")
                if (role != PackageRole.BRAND_PACKAGE_KEYWORDS) {
                    for (value in values) {
                        if (value.contains(' ') || value.contains('\t')) {
                            throw IllegalArgumentException("$context.$key has whitespace in package '$value'")
                        }
                    }
                }
                result[role] = values
            }
            return result
        }

        private fun parseNavigation(json: JSONObject?, context: String): VendorNavigation? {
            if (json == null) return null
            json.rejectUnknownKeys(context, NAVIGATION_KEYS)
            val readsArray = json.optJSONArray("reads")
                ?: throw IllegalArgumentException("$context.reads must be an array")
            if (readsArray.length() == 0) {
                throw IllegalArgumentException("$context.reads must not be empty")
            }
            val reads = ArrayList<NavigationReadRule>(readsArray.length())
            for (index in 0 until readsArray.length()) {
                val item = readsArray.optJSONObject(index)
                    ?: throw IllegalArgumentException("$context.reads[$index] must be an object")
                val ctx = "$context.reads[$index]"
                item.rejectUnknownKeys(ctx, NAVIGATION_READ_KEYS)
                val hasSetting = item.has("setting")
                val hasResource = item.has("resource")
                if (hasSetting == hasResource) {
                    throw IllegalArgumentException(
                        "$ctx must contain exactly one of setting or resource",
                    )
                }
                val namespace: String
                val key: String
                val resource: String?
                if (hasSetting) {
                    val setting = item.requireNonEmptyString("setting", ctx)
                    val (ns, k) = parseNavigationSetting(setting, "$ctx.setting")
                    namespace = ns
                    key = k
                    resource = null
                } else {
                    val spec = item.requireNonEmptyString("resource", ctx)
                    if (!NAVIGATION_RESOURCE.matches(spec)) {
                        throw IllegalArgumentException(
                            "$ctx.resource must be package:type/name, got '$spec'",
                        )
                    }
                    namespace = ""
                    key = ""
                    resource = spec
                }
                val valuesJson = item.optJSONObject("values")
                    ?: throw IllegalArgumentException("$ctx.values must be an object")
                if (valuesJson.length() == 0) {
                    throw IllegalArgumentException("$ctx.values must not be empty")
                }
                val values = LinkedHashMap<String, NavigationSettingValue>()
                val valueKeys = valuesJson.keys()
                while (valueKeys.hasNext()) {
                    val rawKey = valueKeys.next()
                    if (rawKey.isEmpty() || rawKey.any { it.isWhitespace() || it.isISOControl() }) {
                        throw IllegalArgumentException("$ctx.values has invalid key '$rawKey'")
                    }
                    val rawValue = valuesJson.opt(rawKey)
                    if (rawValue !is String) {
                        throw IllegalArgumentException("$ctx.values.$rawKey must be a string")
                    }
                    val mapped = NavigationSettingValue.fromId(rawValue.trim())
                        ?: throw IllegalArgumentException(
                            "$ctx.values.$rawKey has unknown navigation value '$rawValue'",
                        )
                    values[rawKey] = mapped
                }
                reads.add(
                    NavigationReadRule(
                        namespace = namespace,
                        key = key,
                        values = values,
                        os = parseOs(item.optJSONObject("os"), "$ctx.os"),
                        onlyIfPresent = item.optionalBoolean("onlyIfPresent", ctx) ?: false,
                        stopOnUnknown = item.optionalBoolean("stopOnUnknown", ctx) ?: false,
                        resource = resource,
                    ),
                )
            }
            val switchArray = json.optJSONArray("switch")
                ?: throw IllegalArgumentException("$context.switch must be an array")
            if (switchArray.length() == 0) {
                throw IllegalArgumentException("$context.switch must not be empty")
            }
            val switch = ArrayList<NavigationSwitchAttempt>(switchArray.length())
            for (index in 0 until switchArray.length()) {
                val item = switchArray.optJSONObject(index)
                    ?: throw IllegalArgumentException("$context.switch[$index] must be an object")
                val ctx = "$context.switch[$index]"
                item.rejectUnknownKeys(ctx, NAVIGATION_SWITCH_KEYS)
                val os = parseOs(item.optJSONObject("os"), "$ctx.os")
                val rawIfPresent = item.optionalNonEmptyString("ifSettingPresent", ctx)
                val ifSettingPresent = rawIfPresent?.let { raw ->
                    val (namespace, key) = parseNavigationSetting(raw, "$ctx.ifSettingPresent")
                    "$namespace:$key"
                }
                val hasShell = item.has("shell")
                val hasSetting = item.has("setting") || item.has("value")
                if (hasShell == hasSetting) {
                    throw IllegalArgumentException(
                        "$ctx must contain exactly one of shell or setting/value",
                    )
                }
                if (hasShell) {
                    val shellJson = item.optJSONObject("shell")
                        ?: throw IllegalArgumentException("$ctx.shell must be an object")
                    shellJson.rejectUnknownKeys("$ctx.shell", NAVIGATION_SWITCH_SHELL_KEYS)
                    val cmd = shellJson.requireNonEmptyString("cmd", "$ctx.shell")
                    val verify = shellJson.requireNonEmptyString("verify", "$ctx.shell")
                    switch.add(
                        NavigationSwitchAttempt(
                            os = os,
                            ifSettingPresent = ifSettingPresent,
                            shell = ShellCommand(cmd, verify),
                        ),
                    )
                } else {
                    val setting = item.requireNonEmptyString("setting", ctx)
                    val (namespace, key) = parseNavigationSetting(setting, "$ctx.setting")
                    val value = item.requireNonEmptyString("value", ctx)
                    if (!NAVIGATION_SETTING_VALUE.matches(value)) {
                        throw IllegalArgumentException("$ctx.value has invalid characters")
                    }
                    switch.add(
                        NavigationSwitchAttempt(
                            os = os,
                            ifSettingPresent = ifSettingPresent,
                            settingNamespace = namespace,
                            settingKey = key,
                            settingValue = value,
                        ),
                    )
                }
            }
            val route = if (json.has("route")) {
                val routeJson = json.optJSONObject("route")
                    ?: throw IllegalArgumentException("$context.route must be an object")
                routeJson.rejectUnknownKeys("$context.route", NAVIGATION_ROUTE_KEYS)
                val candidates = routeJson.optJSONArray("candidates")
                    ?: throw IllegalArgumentException("$context.route.candidates must be an array")
                if (candidates.length() == 0) {
                    throw IllegalArgumentException("$context.route.candidates must not be empty")
                }
                val parsed = ArrayList<VendorRoute>(candidates.length())
                for (index in 0 until candidates.length()) {
                    val candidate = candidates.optJSONObject(index)
                        ?: throw IllegalArgumentException(
                            "$context.route.candidates[$index] must be an object",
                        )
                    parsed.add(parseCandidate(candidate, "$context.route.candidates[$index]"))
                }
                parsed
            } else {
                emptyList()
            }
            return VendorNavigation(
                reads = reads,
                switch = switch,
                route = route,
                manual = parseManual(json.optJSONArray("manual"), "$context.manual"),
                verifiedOn = parseStringList(json.optJSONArray("verifiedOn"), "$context.verifiedOn"),
            )
        }

        private fun parseNavigationSetting(raw: String, context: String): Pair<String, String> {
            val separator = raw.indexOf(':')
            if (separator <= 0 || separator == raw.length - 1 || raw.indexOf(':', separator + 1) >= 0) {
                throw IllegalArgumentException("$context must be namespace:key, got '$raw'")
            }
            val namespace = raw.substring(0, separator)
            val key = raw.substring(separator + 1)
            if (namespace !in NAVIGATION_SETTING_NAMESPACES) {
                throw IllegalArgumentException("$context has unknown namespace '$namespace'")
            }
            if (key.any { it.isWhitespace() || it.isISOControl() }) {
                throw IllegalArgumentException("$context key has invalid characters")
            }
            return namespace to key
        }

        private fun parseSystemSetting(raw: String, context: String): String {
            val (namespace, key) = parseNavigationSetting(raw, context)
            if (namespace != "system") {
                throw IllegalArgumentException("$context must be a system setting, got '$raw'")
            }
            return key
        }

        private fun parseBrightness(json: JSONObject?, context: String): VendorBrightness? {
            if (json == null) return null
            json.rejectUnknownKeys(context, BRIGHTNESS_KEYS)
            val manualModeSetting = json.requireNonEmptyString("manualModeSetting", context)
            val manualModeKey = parseSystemSetting(
                manualModeSetting,
                "$context.manualModeSetting",
            )
            val actionRaw = json.requireNonEmptyString("manualModeAction", context)
            val manualModeAction = BrightnessManualModeAction.fromWire(actionRaw)
                ?: throw IllegalArgumentException(
                    "$context.manualModeAction has unsupported value '$actionRaw'",
                )
            val verifiedOn = parseStringList(json.optJSONArray("verifiedOn"), "$context.verifiedOn")
            if (verifiedOn.isEmpty()) {
                throw IllegalArgumentException("$context.verifiedOn must list the measured device/ROM")
            }
            return VendorBrightness(
                manualModeKey = manualModeKey,
                manualModeAction = manualModeAction,
                verifiedOn = verifiedOn,
            )
        }

        private fun mergeNavigation(
            base: VendorNavigation?,
            override: VendorNavigation?,
        ): VendorNavigation? {
            if (base == null) return override
            if (override == null) return base
            return VendorNavigation(
                reads = override.reads.ifEmpty { base.reads },
                switch = override.switch.ifEmpty { base.switch },
                route = override.route.ifEmpty { base.route },
                manual = override.manual.ifEmpty { base.manual },
                verifiedOn = override.verifiedOn.ifEmpty { base.verifiedOn },
            )
        }

        private fun mergeRouteManuals(
            base: Map<RouteKey, List<VendorManualStep>>,
            override: Map<RouteKey, List<VendorManualStep>>,
        ): Map<RouteKey, List<VendorManualStep>> {
            if (override.isEmpty()) return base
            val merged = LinkedHashMap(base)
            merged.putAll(override)
            return merged
        }

        private fun mergeRouteVerifiedOn(
            base: Map<RouteKey, List<String>>,
            override: Map<RouteKey, List<String>>,
        ): Map<RouteKey, List<String>> {
            if (override.isEmpty()) return base
            val merged = LinkedHashMap(base)
            merged.putAll(override)
            return merged
        }

        private fun derivePowerSaveCapability(powerSave: VendorPowerSave): SetupCapability {
            val provisions = ArrayList<CapabilityProvision>()
            if (powerSave.support == PowerSaveSupport.VERIFIED) {
                for (packageName in powerSave.packages) {
                    provisions.add(
                        CapabilityProvision(
                            shell = listOf(
                                ShellCommand(
                                    cmd = "pm disable-user --user 0 $packageName",
                                    verify = "dumpsys package $packageName | grep -q 'enabled=false'",
                                ),
                            ),
                        ),
                    )
                }
            }
            for (step in powerSave.manualSteps) {
                provisions.add(CapabilityProvision(manual = listOf(step)))
            }
            return SetupCapability(
                required = when (powerSave.support) {
                    PowerSaveSupport.VERIFIED -> CapabilityRequirement.YES
                    PowerSaveSupport.CANDIDATE -> CapabilityRequirement.UNKNOWN
                    PowerSaveSupport.UNSUPPORTED -> CapabilityRequirement.NO
                },
                state = CapabilityProbe(CapabilityProbeKind.UNKNOWN),
                provision = provisions,
                verifiedOn = powerSave.verifiedOn,
            )
        }

        private fun deriveNavigationCapability(navigation: VendorNavigation): SetupCapability {
            val provisions = ArrayList<CapabilityProvision>()
            for (attempt in navigation.switch) {
                provisions.add(CapabilityProvision(os = attempt.os, shell = listOf(attempt.command())))
            }
            for (step in navigation.manual) {
                provisions.add(CapabilityProvision(os = step.os, manual = listOf(step.text)))
            }
            return SetupCapability(
                required = CapabilityRequirement.YES,
                state = CapabilityProbe(CapabilityProbeKind.NAVIGATION),
                provision = provisions,
                verifiedOn = navigation.verifiedOn,
            )
        }

        /** Maps the schema v2 fields into capability records so old data keeps working. */
        private fun deriveCapabilities(
            routes: Map<RouteKey, List<VendorRoute>>,
            manual: List<VendorManualStep>,
            popup: VendorBackgroundPopup,
            routeManuals: Map<RouteKey, List<VendorManualStep>> = emptyMap(),
            routeVerifiedOn: Map<RouteKey, List<String>> = emptyMap(),
        ): Map<CapabilityId, SetupCapability> {
            val result = LinkedHashMap<CapabilityId, SetupCapability>()
            fun routeSteps(key: RouteKey): List<CapabilityProvision> =
                routes[key].orEmpty().map { CapabilityProvision(os = it.os, route = it) }

            fun manualSteps(steps: List<VendorManualStep>): List<CapabilityProvision> =
                steps.map { CapabilityProvision(os = it.os, manual = listOf(it.text)) }

            val autostartProvision = routeSteps(RouteKey.AUTOSTART) +
                manualSteps(routeManuals[RouteKey.AUTOSTART] ?: manual)
            if (autostartProvision.isNotEmpty()) {
                result[CapabilityId.AUTOSTART] = SetupCapability(
                    required = CapabilityRequirement.UNKNOWN,
                    provision = autostartProvision,
                    verifiedOn = routeVerifiedOn[RouteKey.AUTOSTART].orEmpty(),
                )
            }
            val popupProvision = routeSteps(RouteKey.BACKGROUND_POPUP) +
                manualSteps(routeManuals[RouteKey.BACKGROUND_POPUP] ?: popup.manual)
            if (popupProvision.isNotEmpty() || popup.required != BackgroundPopupRequirement.UNKNOWN) {
                result[CapabilityId.BACKGROUND_POPUP] = SetupCapability(
                    required = when (popup.required) {
                        BackgroundPopupRequirement.YES -> CapabilityRequirement.YES
                        BackgroundPopupRequirement.NO -> CapabilityRequirement.NO
                        BackgroundPopupRequirement.UNKNOWN -> CapabilityRequirement.UNKNOWN
                    },
                    state = popup.permission?.let {
                        CapabilityProbe(CapabilityProbeKind.PERMISSION, permission = it)
                    } ?: CapabilityProbe(CapabilityProbeKind.UNKNOWN),
                    provision = popupProvision,
                    verifiedOn = popup.verifiedOn.ifEmpty {
                        routeVerifiedOn[RouteKey.BACKGROUND_POPUP].orEmpty()
                    },
                )
            }
            val accountProvision = routeSteps(RouteKey.ACCOUNTS)
            if (accountProvision.isNotEmpty()) {
                result[CapabilityId.DEVICE_OWNER_ACCOUNTS] = SetupCapability(
                    required = CapabilityRequirement.UNKNOWN,
                    provision = accountProvision,
                )
            }
            val userAccountProvision = routeSteps(RouteKey.USER_ACCOUNTS)
            if (userAccountProvision.isNotEmpty()) {
                result[CapabilityId.USER_ACCOUNTS] = SetupCapability(
                    required = CapabilityRequirement.UNKNOWN,
                    provision = userAccountProvision,
                )
            }
            return result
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
            if (schemaVersion !is Int || schemaVersion != LEGACY_SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "phone-vendors.json schemaVersion must be $LEGACY_SCHEMA_VERSION",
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
            val generic = profiles.first { it.vendor == PhoneVendor.GENERIC }
            val merged = profiles.map { profile ->
                if (profile.vendor == PhoneVendor.GENERIC) {
                    profile
                } else {
                    profile.copy(
                        capabilities = generic.capabilities + profile.capabilities,
                        packageRoles = generic.packageRoles + profile.packageRoles,
                    )
                }
            }
            return VendorCatalog(merged)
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
            val parsedRoutes = parseRoutes(item.optJSONObject("routes"), "vendors[$index].routes")
            val routes = parsedRoutes.routes
            val manual = parseManual(item.optJSONArray("manual"), "vendors[$index].manual")
            return VendorProfile(
                vendor = vendor,
                match = VendorMatch(manufacturers, brands),
                routes = routes,
                routeManuals = parsedRoutes.manuals,
                routeVerifiedOn = parsedRoutes.verifiedOn,
                flags = parseFlags(item.optJSONObject("flags"), index),
                manual = manual,
                backgroundPopup = popup,
                powerSave = parsePowerSave(item.optJSONObject("powerSave"), index),
                capabilities = deriveCapabilities(
                    routes,
                    manual,
                    popup,
                    parsedRoutes.manuals,
                    parsedRoutes.verifiedOn,
                ),
            )
        }

        private data class ParsedRoutes(
            val routes: Map<RouteKey, List<VendorRoute>>,
            val manuals: Map<RouteKey, List<VendorManualStep>>,
            val verifiedOn: Map<RouteKey, List<String>>,
        )

        private fun parseRoutes(json: JSONObject?, context: String): ParsedRoutes {
            if (json == null) return ParsedRoutes(emptyMap(), emptyMap(), emptyMap())
            val routes = LinkedHashMap<RouteKey, List<VendorRoute>>()
            val manuals = LinkedHashMap<RouteKey, List<VendorManualStep>>()
            val verifiedOn = LinkedHashMap<RouteKey, List<String>>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val keyText = keys.next()
                val key = RouteKey.fromId(keyText)
                    ?: throw IllegalArgumentException(
                        "$context has unknown key '$keyText'",
                    )
                val routeJson = json.optJSONObject(keyText)
                    ?: throw IllegalArgumentException(
                        "$context.$keyText is not an object",
                    )
                routeJson.rejectUnknownKeys("$context.$keyText", ROUTE_KEYS)
                val array = routeJson.optJSONArray("candidates")
                    ?: throw IllegalArgumentException(
                        "$context.$keyText.candidates must be an array",
                    )
                if (array.length() == 0) {
                    throw IllegalArgumentException(
                        "$context.$keyText.candidates must not be empty",
                    )
                }
                val candidates = ArrayList<VendorRoute>(array.length())
                for (candidateIndex in 0 until array.length()) {
                    val candidate = array.optJSONObject(candidateIndex)
                        ?: throw IllegalArgumentException(
                            "$context.$keyText.candidates[$candidateIndex] " +
                                "is not an object",
                        )
                    candidates.add(
                        parseCandidate(
                            candidate,
                            "$context.$keyText.candidates[$candidateIndex]",
                        ),
                    )
                }
                routes[key] = candidates
                val manual = parseManual(
                    routeJson.optJSONArray("manual"),
                    "$context.$keyText.manual",
                )
                if (manual.isNotEmpty()) manuals[key] = manual
                val verified = parseStringList(
                    routeJson.optJSONArray("verifiedOn"),
                    "$context.$keyText.verifiedOn",
                )
                if (verified.isNotEmpty()) verifiedOn[key] = verified
            }
            return ParsedRoutes(routes, manuals, verifiedOn)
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
            val sdkMin = json.optionalInt("sdkMin", context)
            val sdkMax = json.optionalInt("sdkMax", context)
            if (sdkMin != null && sdkMin <= 0) {
                throw IllegalArgumentException("$context.sdkMin must be a positive SDK level")
            }
            if (sdkMax != null && sdkMax <= 0) {
                throw IllegalArgumentException("$context.sdkMax must be a positive SDK level")
            }
            if (sdkMin != null && sdkMax != null && sdkMin > sdkMax) {
                throw IllegalArgumentException("$context.sdkMin must not exceed sdkMax")
            }
            return VendorOsCondition(families, majorMin, majorMax, sdkMin, sdkMax)
        }

        private fun parseFlags(json: JSONObject?, index: Int): VendorFlags {
            if (json == null) return VendorFlags()
            json.rejectUnknownKeys("vendors[$index].flags", FLAG_KEYS)
            var resetsAccessibilityOnBoot: Boolean? = null
            var recentTasksTrimExcluded: Boolean? = null
            var autostartAutoConfigured: Boolean? = null
            var requiresDeveloperOptions: Boolean? = null
            var requiresDisablePermissionMonitoring: Boolean? = null
            var settingsActionsOpenInMultiPane: Boolean? = null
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
                    "recentTasksTrimExcluded" -> recentTasksTrimExcluded = raw
                    "autostartAutoConfigured" -> autostartAutoConfigured = raw
                    "requiresDeveloperOptions" -> requiresDeveloperOptions = raw
                    "requiresDisablePermissionMonitoring" ->
                        requiresDisablePermissionMonitoring = raw
                    "settingsActionsOpenInMultiPane" ->
                        settingsActionsOpenInMultiPane = raw
                    else -> throw IllegalArgumentException(
                        "vendors[$index].flags has unknown key '$key'",
                    )
                }
            }
            return VendorFlags(
                resetsAccessibilityOnBoot,
                recentTasksTrimExcluded,
                autostartAutoConfigured,
                requiresDeveloperOptions,
                requiresDisablePermissionMonitoring,
                settingsActionsOpenInMultiPane,
            )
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

        private fun JSONObject.optionalBoolean(key: String, context: String): Boolean? {
            if (!has(key)) return null
            val raw = opt(key)
            if (raw !is Boolean) {
                throw IllegalArgumentException("$context.$key must be true or false")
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