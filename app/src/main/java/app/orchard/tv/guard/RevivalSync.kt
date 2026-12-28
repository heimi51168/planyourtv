package app.orchard.tv.guard

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.orchard.tv.R
import app.orchard.tv.owner.OwnerAccounts

/**
 * Brings Home Guard back after the firmware kills Aerial, where the notification listener cannot.
 *
 * Android 9 refuses every notification listener on a device with ro.config.low_ram=true
 * (NotificationManagerService.canUseManagedServices), which is what MiTV-MFTP0 is, so
 * RevivalListener never binds there. The sync framework has no such limit and still binds a
 * force-stopped app: the jobs belong to the system, so force-stop leaves them in place.
 *
 * Aerial registers a sync adapter, with an account of its own, on the "settings" authority.
 * SettingsProvider reports every write with syncToNetwork, so SyncManager runs a local sync
 * about 30 seconds after any setting changes, and the firmware's kill is itself such a write:
 * Android drops Aerial's accessibility service from enabled_accessibility_services. Xiaomi
 * switching ADB off on wake is another. Nothing is synced; the sync only starts Aerial's process.
 */
object RevivalSync {
    const val TAG = "AerialGuard"
    private const val AUTHORITY = "settings"

    fun ensure(context: Context) {
        // Accounts live in credential storage.
        if (!GuardSetup.isUserUnlocked(context)) return
        if (OwnerAccounts.isRevivalSuspended(context)) {
            // The parent or the owner worker removed the account so device-owner setup can run.
            // Once the app holds device owner OR profile owner the account no longer blocks
            // setup and is needed again for the sync framework to revive the guard, so resume
            // without asking. Profile owner matters here: Shizuku-assisted setup usually ends
            // at profile owner, and checking only device owner left the account off forever.
            if (hasOwner(context)) {
                OwnerAccounts.setRevivalSuspended(context, false)
                Log.i(TAG, "an owner is set; resuming the revival account")
            } else {
                return
            }
        }
        runCatching {
            // Must match the account-authenticator and sync-adapter XML; the phone flavor ships
            // its own applicationId, so the type is a resource, not the package name at runtime.
            val accountType = context.getString(R.string.revival_account_type)
            val accounts = AccountManager.get(context)
            val account = accounts.getAccountsByType(accountType).firstOrNull()
                ?: Account("PlanYourTV", accountType).also {
                    if (!accounts.addAccountExplicitly(it, null, null)) {
                        Log.w(TAG, "AccountManager refused the revival account type=$accountType")
                        return
                    }
                    Log.i(TAG, "added the account that lets the sync framework revive Aerial")
                }
            if (ContentResolver.getIsSyncable(account, AUTHORITY) <= 0) ContentResolver.setIsSyncable(account, AUTHORITY, 1)
            if (!ContentResolver.getSyncAutomatically(account, AUTHORITY)) ContentResolver.setSyncAutomatically(account, AUTHORITY, true)
            if (!ContentResolver.getMasterSyncAutomatically()) Log.w(TAG, "auto-sync is off on this TV; the sync framework cannot revive Aerial")
        }.onFailure { Log.w(TAG, "could not set up the sync revival", it) }
    }

    /**
     * Puts the revival account back after the parent removed it for device-owner setup and the
     * setup is abandoned. The account really existing is verified; failure re-suspends it, so a
     * later [ensure] cannot pretend the revival path is ready.
     */
    fun restoreAccount(context: Context) {
        OwnerAccounts.setRevivalSuspended(context, false)
        ensure(context)
        val present = OwnerAccounts.ownAccounts(context).getOrThrow().isNotEmpty()
        if (!present) {
            OwnerAccounts.setRevivalSuspended(context, true)
            throw IllegalStateException("the revival account was not recreated")
        }
        Log.i(TAG, "revival account restored")
    }

    private fun hasOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
    }
}

class RevivalSyncService : Service() {
    private val adapter by lazy { Adapter(applicationContext) }

    override fun onBind(intent: Intent): IBinder = adapter.syncAdapterBinder

    private class Adapter(context: Context) : AbstractThreadedSyncAdapter(context, false) {
        override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, result: SyncResult) {
            // Credential storage is still locked; the guard and the boot receiver catch up on unlock.
            if (!GuardSetup.isUserUnlocked(context)) return
            GuardSetup.ensureAdb(context)
            // Runs after every settings write, mostly while the guard is fine (or not bound yet, right
            // after Aerial is opened). Only a guard Android had switched off counts as a revival, or
            // the LeTV check (GuardSetup.revivedOften) trips after a few writes.
            val turnedOn = GuardSetup.ensureEnabled(context, autoRevivalSource = "sync framework")
            if (HomeGuardService.isRunning) return
            val now = SystemClock.elapsedRealtime()
            if (turnedOn) {
                Log.i(RevivalSync.TAG, "revived by the sync framework")
                GuardSetup.noteRevival(context, source = "sync framework")
            } else {
                // Still enabled but not bound: XGIMI Z6X 4th gen (Android 8, low-RAM) kills Aerial's
                // whole process and Android keeps the setting without binding the guard again
                // (issue #1326). Not counted as a revival, and once a minute at most: the rebind's own
                // writes start this sync again.
                if (now - lastStalledRebindAt < STALLED_REBIND_GAP_MS) return
                lastStalledRebindAt = now
                Log.i(RevivalSync.TAG, "sync framework: Home Guard enabled but not bound")
            }
            Handler(Looper.getMainLooper()).postDelayed(
                { GuardSetup.rebindIfStalled(context, autoRevivalSource = "sync framework") },
                5_000,
            )
        }
    }

    private companion object {
        const val STALLED_REBIND_GAP_MS = 60_000L
        @Volatile var lastStalledRebindAt = Long.MIN_VALUE / 2
    }
}

/** The account type RevivalSync's account needs. It cannot sign in to anything. */
class RevivalAccountService : Service() {
    private val authenticator by lazy { Authenticator(this) }

    override fun onBind(intent: Intent): IBinder = authenticator.iBinder

    private class Authenticator(context: Context) : AbstractAccountAuthenticator(context) {
        override fun editProperties(response: AccountAuthenticatorResponse, accountType: String) = null
        override fun addAccount(response: AccountAuthenticatorResponse, accountType: String, authTokenType: String?, requiredFeatures: Array<out String>?, options: Bundle) = null
        override fun confirmCredentials(response: AccountAuthenticatorResponse, account: Account, options: Bundle?) = null
        override fun getAuthToken(response: AccountAuthenticatorResponse, account: Account, authTokenType: String, options: Bundle) = null
        override fun getAuthTokenLabel(authTokenType: String) = null
        override fun updateCredentials(response: AccountAuthenticatorResponse, account: Account, authTokenType: String?, options: Bundle?) = null
        override fun hasFeatures(response: AccountAuthenticatorResponse, account: Account, features: Array<out String>) =
            Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false) }
    }
}
