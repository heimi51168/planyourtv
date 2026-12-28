package app.orchard.tv.phone.compat

/**
 * Decides whether a status-page row may open its manual settings route.
 *
 * Pending rows are always clickable when the catalog has a route. Already granted rows are
 * clickable only in dev/preview builds (to reset permissions while debugging Shizuku); pro and
 * public/GitHub builds keep them locked so a parent cannot revoke a working grant by accident.
 * A route that failed to resolve stays unavailable and shows the catalog manual steps instead.
 */
object StatusJumpPolicy {
    fun canJump(route: SettingsRoute?, granted: Boolean, allowGrantedJump: Boolean): Boolean =
        route is SettingsRoute.Available && (!granted || allowGrantedJump)
}