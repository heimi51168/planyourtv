package app.orchard.tv.owner

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.os.Build

/**
 * The sync account RevivalSync creates to bring Home Guard back after a force-stop.
 *
 * Device owner setup refuses to run while user 0 has any account. The account check now happens
 * on the user's computer as part of the AI install guide (site/agent.md), so the uninstall
 * protection page no longer lists accounts; OwnerStatus still reads them to keep its snapshot
 * complete. The account type is the package name, which keeps isolated test builds from touching
 * another build's account.
 *
 * Other apps' accounts also block setup, but Android 8+ only shows an app the accounts its
 * authenticators have shared with it when the app targets 26+. Callers must not claim the device
 * is clear when the platform hides accounts.
 */
object OwnerAccounts {
    data class Entry(val label: String, val type: String, val own: Boolean)

    fun ownAccounts(context: Context): Result<List<Account>> = runCatching {
        AccountManager.get(context).getAccountsByType(context.packageName).toList()
    }

    /**
     * Accounts this app is allowed to see, with a safe label. Own accounts always come last so
     * the in-app removal row reads before the manual entries.
     */
    fun visibleAccounts(context: Context): Result<List<Entry>> = runCatching {
        val ownType = context.packageName
        AccountManager.get(context).getAccounts().map { account ->
            val own = account.type == ownType
            Entry(
                label = if (own) context.applicationInfo.loadLabel(context.packageManager).toString()
                else labelFor(context, account.type),
                type = account.type,
                own = own,
            )
        }.sortedWith(compareBy<Entry> { it.own }.thenBy { it.label })
    }

    /**
     * True only when Android lets an app see every account on the user. Apps targeting Android 8+
     * are limited to accounts their authenticators share, so the page cannot promise a clear
     * device on those versions and says so instead.
     */
    fun canEnumerateAll(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.applicationInfo.targetSdkVersion < Build.VERSION_CODES.O

    /** A readable label when the authenticator's package is installed; the raw type otherwise. */
    private fun labelFor(context: Context, type: String): String {
        val pm = context.packageManager
        var candidate = type
        while (candidate.isNotEmpty()) {
            val info = runCatching { pm.getApplicationInfo(candidate, 0) }.getOrNull()
            if (info != null) {
                return runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(type)
            }
            val dot = candidate.lastIndexOf('.')
            if (dot <= 0) break
            candidate = candidate.substring(0, dot)
        }
        return type
    }

    /**
     * Removes every account this build owns. Returns how many were removed.
     *
     * A false result from AccountManager is an explicit failure, not something to hide: the
     * computer-side setup will keep failing until the account is gone.
     */
    fun removeOwnAccounts(context: Context): Int {
        val manager = AccountManager.get(context)
        val accounts = ownAccounts(context).getOrThrow()
        accounts.forEach { account ->
            val removed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                manager.removeAccountExplicitly(account)
            } else {
                @Suppress("DEPRECATION")
                manager.removeAccount(account, null, null).result
            }
            check(removed) {
                "AccountManager refused to remove the PlanYourTV account"
            }
        }
        return accounts.size
    }
}
