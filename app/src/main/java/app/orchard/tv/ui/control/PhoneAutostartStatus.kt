package app.orchard.tv.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.orchard.tv.guard.GuardHealth
import app.orchard.tv.owner.OwnerStatus
import app.orchard.tv.phone.setup.PhoneAutostartAutoConfig

/**
 * Whether the vendor autostart row is already covered by the guard's own setup.
 *
 * Read from the live grants on every refresh; a stored flag or a partially applied setup never
 * turns the row green. Only vendors whose profile opts in (Huawei for now) can reach true.
 */
@Composable
internal fun rememberPhoneAutostartAutoConfigured(
    vendor: PhoneVendorState,
    health: GuardHealth?,
    ownerLevel: OwnerStatus.Level,
    refreshKey: Int = 0,
): Boolean {
    val context = LocalContext.current
    return remember(vendor, health, ownerLevel, refreshKey) {
        val loaded = vendor as? PhoneVendorState.Loaded ?: return@remember false
        PhoneAutostartAutoConfig.isConfigured(context, loaded.profile, health, ownerLevel)
    }
}