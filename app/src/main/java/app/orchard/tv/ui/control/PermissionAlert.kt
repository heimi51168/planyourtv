package app.orchard.tv.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.HomeViewModel
import app.orchard.tv.ProductTraits
import app.orchard.tv.guard.GuardStatusEvaluator
import app.orchard.tv.guard.GuardStatusKind
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.guard.PhoneDebuggingGuard
import app.orchard.tv.phone.guard.PhonePermissionChecks

/**
 * Whether the desktop status pill shows the permission warning triangle left of the Control
 * Center entry because at least one required item is still off.
 *
 * Reuses [GuardStatusEvaluator] with the same extra checks as the Control Center status row, so
 * the triangle can never disagree with its "N items need attention" count. TV ignores the
 * phone-only checks and never requires Device Owner; closed debugging stays mandatory on both.
 * Only a conclusive WARN raises it: an unread, checking or repairing state is never a failure,
 * and an unreadable value never turns into a warning on its own.
 *
 * Each ON_RESUME re-reads the guard health and the checks, so granting a permission in Settings
 * clears the mark when the viewer returns to Home.
 */
@Composable
internal fun rememberPermissionAlert(vm: HomeViewModel): Boolean {
    val phone = ProductTraits.isPhone
    val context = LocalContext.current
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick += 1
                vm.refreshGuardHealth()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val health = vm.guardHealth
    val checking = vm.guardHealthChecking
    val repairing = vm.guardHealthRepairing
    return remember(health, checking, repairing, resumeTick) {
        GuardStatusEvaluator.evaluate(
            phone = phone,
            health = health,
            ownerLevel = if (phone) OwnerStatus.level(context) else null,
            installAllowed = if (phone) PhonePermissionChecks.installAllowed(context) else null,
            micGranted = if (phone) PhonePermissionChecks.micGranted(context) else null,
            debuggingClosed = PhoneDebuggingGuard.read(context).closed,
            checking = checking,
            repairing = repairing,
        ).kind == GuardStatusKind.WARN
    }
}
