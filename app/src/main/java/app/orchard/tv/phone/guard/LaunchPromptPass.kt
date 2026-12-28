package app.orchard.tv.phone.guard

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import app.orchard.tv.ProductTraits
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.system.DiagLog

/**
 * Phone-only, brand-neutral pass for a ROM confirmation dialog that asks whether PlanYourTV may
 * open the app it just started (e.g. Honor MagicOS "应用自动跳转提醒"). Only a fresh, currently
 * authorized launch target recorded by MainActivity can use it; the dialog is left in front for
 * the user to confirm.
 *
 * Kept out of HomeGuardService so the Aerial guard file only carries a few one-line seams.
 */
internal class LaunchPromptPass(
    private val service: AccessibilityService,
    private val lockStudyMayStay: (String) -> Boolean,
    private val lastWindow: () -> Pair<String, String>?,
    private val isAlive: () -> Boolean,
    private val onBlocked: (pkg: String, reason: String) -> Unit,
) {
    /** Last ROM launch-prompt package left in front, and when; window enforcement skips it. */
    @Volatile private var launchPromptPackage: String? = null
    private var launchPromptAt = 0L

    /** A launch prompt already recognized, and the authorized app it was opening. */
    private var passedPromptPackage: String? = null
    private var passedPromptTarget: String? = null
    private var passedPromptAt = 0L

    private data class Pending(val pkg: String, val cls: String, val reason: String)
    private var pending: Pending? = null
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Delayed fallback for a blocked foreground whose dialog text was not readable with the
     * window event: if the dialog is not a recognized launch prompt, run the original block.
     */
    private val retry = Runnable {
        val blocked = pending ?: return@Runnable
        pending = null
        if (!isAlive()) return@Runnable
        if (isApprovedPromptWindow(blocked.pkg)) return@Runnable
        val frontPkg = activeWindowPackage()
        val stillThere = frontPkg == blocked.pkg ||
            (frontPkg == null && lastWindow() == (blocked.pkg to blocked.cls))
        if (!stillThere) return@Runnable
        val target = promptTarget(blocked.pkg)
        if (target != null && LaunchPromptGate.isAuthorizedLaunchPrompt(activeWindowTexts(blocked.pkg))) {
            noteLaunchPrompt(blocked.pkg, blocked.cls, target)
            return@Runnable
        }
        launchPromptPackage = null
        onBlocked(blocked.pkg, blocked.reason)
    }

    /** True while a recognized launch prompt is in front and window enforcement must skip it. */
    fun skipsWindowBlock(pkg: String): Boolean =
        ProductTraits.isPhone && pkg == launchPromptPackage &&
            SystemClock.uptimeMillis() - launchPromptAt < LAUNCH_PROMPT_PASS_MS

    /** A foreground change clears the current prompt window (its recognition stays for closing events). */
    fun onForeground() {
        launchPromptPackage = null
    }

    /**
     * Whether [pkg] is a launch prompt already recognized for a target that is still authorized
     * by current policy. Its closing events can arrive after the target app came to the front;
     * ignoring them keeps a deferred block or a late event from bringing Aerial back over the
     * target the user just allowed.
     */
    fun isApprovedPromptWindow(pkg: String): Boolean {
        if (!ProductTraits.isPhone) return false
        if (pkg != passedPromptPackage) return false
        if (SystemClock.uptimeMillis() - passedPromptAt >= LAUNCH_PROMPT_PASS_MS) return false
        val target = passedPromptTarget ?: return false
        val fresh = freshMarkerTarget()
        if (fresh != null && fresh != target) return false
        return targetAuthorized(target)
    }

    /**
     * Returns true when the caller must skip its block of [pkg]. The prompt's text can arrive a
     * moment after its window event: the original block is then deferred once and the retry
     * decides from the rendered tree.
     */
    fun tryPass(pkg: String, cls: String, reason: String): Boolean {
        if (!ProductTraits.isPhone) return false
        if (isApprovedPromptWindow(pkg)) {
            launchPromptPackage = pkg
            launchPromptAt = SystemClock.uptimeMillis()
            return true
        }
        val target = promptTarget(pkg) ?: return false
        if (LaunchPromptGate.isAuthorizedLaunchPrompt(activeWindowTexts(pkg))) {
            noteLaunchPrompt(pkg, cls, target)
            return true
        }
        launchPromptPackage = pkg
        launchPromptAt = SystemClock.uptimeMillis()
        pending = Pending(pkg, cls, reason)
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, LAUNCH_PROMPT_RETRY_MS)
        return true
    }

    /**
     * The authorized app this prompt is opening: a fresh launch marker names this attempt's
     * target; while waiting on the dialog after the marker expires, the target recognized with
     * the prompt stays enough.
     */
    private fun promptTarget(pkg: String): String? {
        val marker = freshMarkerTarget()
        if (marker != null) return marker.takeIf(::targetAuthorized)
        if (pkg == passedPromptPackage && SystemClock.uptimeMillis() - passedPromptAt < LAUNCH_PROMPT_PASS_MS) {
            passedPromptTarget?.let { if (targetAuthorized(it)) return it }
        }
        return null
    }

    private fun freshMarkerTarget(): String? {
        val marker = GuardSetup.lastLeftForApp(service)?.takeIf { it.sameBoot } ?: return null
        if (SystemClock.elapsedRealtime() - marker.elapsedAt > LAUNCH_PROMPT_TARGET_MS) return null
        return marker.packageName
    }

    private fun targetAuthorized(target: String): Boolean = when {
        target == service.packageName -> false
        PolicyModeCoordinator.isLockScreen() -> lockStudyMayStay(target)
        PolicyModeCoordinator.isEnabled() -> !PolicyModeCoordinator.shouldBlock(service, target)
        else -> false
    }

    private fun noteLaunchPrompt(pkg: String, cls: String, target: String) {
        pending = null
        handler.removeCallbacks(retry)
        launchPromptPackage = pkg
        launchPromptAt = SystemClock.uptimeMillis()
        passedPromptPackage = pkg
        passedPromptTarget = target
        passedPromptAt = launchPromptAt
        Log.i(TAG, "launch prompt $pkg/$cls left in front for an authorized launch of $target")
        DiagLog.i("guard: launch prompt $pkg/$cls left in front for an authorized launch of $target")
    }

    private fun activeWindowPackage(): String? =
        runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()

    private fun activeWindowTexts(pkg: String): List<String> {
        if (!ProductTraits.isPhone) return emptyList()
        if (activeWindowPackage() != pkg) return emptyList()
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>()
        collectWindowTexts(root, out, 0)
        return out
    }

    private fun collectWindowTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (out.size >= LAUNCH_PROMPT_MAX_TEXTS || depth > LAUNCH_PROMPT_MAX_DEPTH) return
        runCatching { node.text?.toString() }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        runCatching { node.contentDescription?.toString() }.getOrNull()?.trim()
            ?.takeIf { it.isNotEmpty() && it !in out }?.let { out.add(it) }
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (index in 0 until count) {
            if (out.size >= LAUNCH_PROMPT_MAX_TEXTS || depth >= LAUNCH_PROMPT_MAX_DEPTH) return
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            collectWindowTexts(child, out, depth + 1)
        }
    }

    private companion object {
        const val TAG = "AerialGuard"
        /** How fresh MainActivity's launch-target marker must be for a launch prompt pass. */
        const val LAUNCH_PROMPT_TARGET_MS = 10_000L
        /** How long the blocked path waits for the prompt's accessibility text to appear. */
        const val LAUNCH_PROMPT_RETRY_MS = 250L
        /** Window-enforcement skip window for a launch prompt left in front. */
        const val LAUNCH_PROMPT_PASS_MS = 120_000L
        const val LAUNCH_PROMPT_MAX_TEXTS = 200
        const val LAUNCH_PROMPT_MAX_DEPTH = 16
    }
}
