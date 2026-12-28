package app.orchard.tv.phone.guard

import android.content.Context
import app.orchard.tv.phone.compat.VendorCompat
import app.orchard.tv.phone.compat.VendorHooks

/**
 * Recent-tasks (overview) surface queries for the phone guard.
 *
 * Keeps HomeGuardService independent of the vendor hook lookup and gives the overview rules
 * one place to evolve (the Honor overview is drawn inside its launcher activity).
 */
object VendorRecentTasks {
    fun hooks(context: Context): VendorHooks = VendorCompat.hooks(context)

    fun hostsRecentTasks(context: Context, pkg: String, cls: String): Boolean =
        hooks(context).hostsRecentTasks(pkg, cls)

    fun isRecentTasksSurface(context: Context, pkg: String, cls: String): Boolean =
        hooks(context).isRecentTasksSurface(context, pkg, cls)

    fun isRecentTasksSurfaceNow(context: Context, pkg: String): Boolean =
        hooks(context).isRecentTasksSurfaceNow(context, pkg)
}