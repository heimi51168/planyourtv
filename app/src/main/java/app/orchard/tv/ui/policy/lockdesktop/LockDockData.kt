package app.orchard.tv.ui.policy.lockdesktop

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.orchard.tv.R
import app.orchard.tv.apps.AppEntry

/**
 * Everything both child desktop shells draw: the device's own arrangement store, the policy
 * catalog of the member in front, and the tiles built from the two. The host composes this once,
 * so the TV dock and the phone desktop always agree on the item count and the store they arrange.
 */
@Stable
internal class LockDockData(
    val store: LockDockLayoutStore,
    val catalog: LockDockCatalog,
    val items: List<LockDockItem>,
)

/**
 * Builds the child desktop's tiles: the fixed actions first, then the saved arrangement filtered
 * to the apps the current member can see. [revision] is bumped by every move or merge so the
 * arrangement is read again.
 */
@Composable
internal fun rememberLockDockData(
    slots: List<LockDockSlot>,
    gatewayApps: List<AppEntry>,
    gatewayEnabled: Boolean,
    studyApps: List<AppEntry>,
    unlimitedApps: List<AppEntry>,
    revision: Int,
): LockDockData {
    val context = LocalContext.current
    val catalog = remember(gatewayApps, gatewayEnabled, studyApps, unlimitedApps) {
        buildLockDockCatalog(gatewayApps, gatewayEnabled, studyApps, unlimitedApps)
    }
    val store = remember(context) { LockDockLayoutStore(context) }
    return remember(slots, catalog, revision, context) {
        // The first seed is the policy's own order, which is what the dock has always drawn;
        // afterwards new apps append and missing ones keep their place.
        store.arrange(catalog.seed)
        val actions = slots.map { LockDockItem.Action(it, LockDockArt.entry(context, it)) }
        LockDockData(
            store = store,
            catalog = catalog,
            items = buildLockDockItems(
                actions,
                store.visibleHome(catalog.apps.keys),
                catalog,
                ::lockDockFolderEntry,
            ),
        )
    }
}

/** A new folder's name, the way Home names one: after the firmware app it folds, else "Folder". */
internal fun lockDockFolderName(
    context: Context,
    store: LockDockLayoutStore,
    target: AppEntry,
): String {
    val base = if (!target.removable && target.source == null) {
        context.resources.getStringArray(R.array.folder_names)[0]
    } else {
        context.getString(R.string.folder_default)
    }
    val taken = store.folders().map { it.name }.toSet()
    return generateSequence(1) { it + 1 }
        .map { if (it == 1) base else "$base $it" }
        .first { it !in taken }
}