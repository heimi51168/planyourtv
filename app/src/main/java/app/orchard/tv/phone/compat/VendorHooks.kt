package app.orchard.tv.phone.compat

import android.accessibilityservice.AccessibilityService
import android.content.Context

/**
 * Code-only vendor behaviour. Only add an implementation when a real device proves the JSON
 * table cannot express it; the implementation must name the measured model and ROM version.
 * The default is a no-op, so no vendor accidentally inherits another vendor's workaround.
 */
interface VendorHooks {
    /** Runs after boot before the accessibility watchdog checks the service. */
    fun onBootCompleted(context: Context) = Unit

    /**
     * Whether the ROM honours device-owner persistent preferred HOME. Honor MagicOS 10 accepts
     * the policy yet keeps resolving its own launcher, so callers must not report a failure there.
     */
    fun deviceOwnerHomeDefaultSupported(): Boolean = true

    /**
     * Whether [pkg]/[cls] is the activity that hosts this vendor's recent-tasks (overview)
     * surface, even when the overview panel is not in the accessibility tree yet.
     */
    fun hostsRecentTasks(pkg: String, cls: String): Boolean = false

    /** Whether the accessibility tree shows the vendor's recent-tasks surface right now. */
    fun isRecentTasksSurface(context: Context, pkg: String, cls: String): Boolean = false

    /** Same question while [pkg] stays in front; used to notice the overview closing. */
    fun isRecentTasksSurfaceNow(context: Context, pkg: String): Boolean = false

    /**
     * Whether the vendor's separate developer-options switch is on. Only consulted for
     * profiles whose `flags.requiresDeveloperOptions` is true; null means unreadable.
     */
    fun developerOptionsEnabled(context: Context): Boolean? = null

    companion object {
        val NONE: VendorHooks = object : VendorHooks {}
    }
}

/**
 * Picks the code hook declared by the resolved vendor/version profile.
 *
 * The JSON catalog remains the only source of vendor identity and hook selection; this class
 * has no per-brand `when` table. Adding a brand or a version-specific hook is data
 * (`hooksClass`) plus a class under `app.orchard.tv.phone.vendor.<id>`. Vendors without a
 * declared class keep [VendorHooks.NONE]. A declared class that cannot be loaded is a catalog
 * error: it is logged and thrown instead of silently disabling the hook.
 */
object VendorCompat {
    private const val TAG = "VendorCompat"

    @Volatile
    private var cachedHooks: VendorHooks? = null

    @Volatile
    private var cachedFlags: VendorFlags? = null

    @Volatile
    private var cachedResolved: ResolvedVendorProfile? = null

    fun hooks(context: Context): VendorHooks {
        ensureResolved(context)
        return cachedHooks!!
    }

    /** Data flags of the resolved brand/version profile (see [VendorProfile.flags]). */
    fun flags(context: Context): VendorFlags {
        ensureResolved(context)
        return cachedFlags!!
    }

    /** Resolved brand/version profile and detected ROM version for this device. */
    fun resolved(context: Context): ResolvedVendorProfile {
        ensureResolved(context)
        return cachedResolved!!
    }

    private fun ensureResolved(context: Context) {
        if (cachedHooks != null) return
        synchronized(this) {
            if (cachedHooks != null) return
            val app = context.applicationContext
            val catalog = VendorCatalog.load(app.assets)
            val device = VendorDevice.current()
            val resolved = VendorProbe(app, catalog).resolvedProfileFor(device)
            val className = resolved.profile.hooksClass
            val hooks = if (className == null) {
                VendorHooks.NONE
            } else {
                instantiate(className)
            }
            android.util.Log.i(
                TAG,
                "vendor=${resolved.profile.vendor.id} manufacturer=${device.manufacturer} " +
                    "brand=${device.brand} match=${resolved.match} " +
                    "os=${resolved.osVersion.family ?: "UNKNOWN"} " +
                    "hooks=${className ?: "NONE"}",
            )
            cachedResolved = resolved
            cachedFlags = resolved.profile.flags
            cachedHooks = hooks
        }
    }

    /** Loads and verifies a declared [VendorHooks] implementation; throws on any mismatch. */
    internal fun instantiate(className: String): VendorHooks = try {
        val clazz = Class.forName(className)
        if (!VendorHooks::class.java.isAssignableFrom(clazz)) {
            throw IllegalStateException("$className does not implement VendorHooks")
        }
        val instance = runCatching {
            clazz.getDeclaredField("INSTANCE").get(null)
        }.getOrNull() ?: clazz.getDeclaredConstructor().newInstance()
        instance as VendorHooks
    } catch (e: Throwable) {
        android.util.Log.e(TAG, "hooksClass $className could not be loaded", e)
        throw IllegalStateException("vendor hooksClass $className could not be loaded", e)
    }

    /** Test seam: forget the resolved profile when a unit test switches the device build. */
    internal fun reset() {
        cachedHooks = null
        cachedFlags = null
        cachedResolved = null
    }
}