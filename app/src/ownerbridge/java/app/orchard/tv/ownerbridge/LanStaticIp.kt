package app.orchard.tv.ownerbridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.currentNetwork
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.InvocationTargetException
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Fixes the currently connected Wi-Fi network to a static IPv4 configuration copied from
 * its active DHCP lease, so LAN clients (ADB, the phone web console, the TV control page)
 * keep using the same address across reconnects and reboots.
 *
 * This runs at the end of Shizuku layer 1 for both the phone and TV builds. Android has no
 * shell command for static Wi-Fi IPs, so the process WifiManager is briefly routed through
 * Shizuku's shell binder while reading and saving the network config. A save is only
 * reported as applied after the saved config is read back from Wi-Fi service with the exact
 * same values; an unchanged static config is an idempotent no-op.
 */
object LanStaticIp {
    private const val TAG = "LanStaticIp"
    private const val READBACK_TIMEOUT_MS = 8_000L
    private const val READBACK_INTERVAL_MS = 250L
    private val wifiLock = Any()

    sealed interface Result {
        data class Applied(val ip: String) : Result
        data class AlreadyStatic(val ip: String) : Result
        data class Skipped(val reason: String) : Result

        /** The platform on this Android version cannot write the Wi-Fi config through shell. */
        data class Unsupported(val reason: String) : Result
        data class Failed(val detail: String) : Result
    }

    private data class Target(
        val address: InetAddress,
        val prefixLength: Int,
        val gateway: InetAddress,
        val dnsServers: List<InetAddress>,
    ) {
        val ip: String get() = address.hostAddress ?: ""
    }

    private data class WifiLookup(
        val hasWifiNetwork: Boolean,
        val linkProperties: LinkProperties?,
    )

    private sealed interface Prepared {
        data class Already(val ip: String) : Prepared
        data class Saved(val networkId: Int, val target: Target) : Prepared
        data object ConfigMissing : Prepared
    }

    fun configure(context: Context): Result =
        try {
            configureInternal(context.applicationContext)
        } catch (t: Throwable) {
            val cause = unwrap(t)
            DiagLog.e("$TAG could not fix the LAN IP", cause)
            Result.Failed(cause.message ?: cause.javaClass.simpleName)
        }

    private fun configureInternal(app: Context): Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Android 10 (measured on AGM3-W09HN): the shell has no `cmd wifi status` access
            // (WifiShellCommand.checkRootPermission), and WifiManager.save() asks for the
            // service messenger with the app's op package name while the binder call runs as
            // shell (uid 2000), which AppOpsManager.checkPackage rejects ("Package
            // com.planyourtv.phone does not belong to 2000"). The static-IP path is not
            // available through the shell on this Android version.
            return Result.Unsupported("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        }
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Result.Failed("connectivity service unavailable")
        val lookup = findWifiLink(cm)
        if (!lookup.hasWifiNetwork) return Result.Skipped("no Wi-Fi network")
        val link = lookup.linkProperties
            ?: return Result.Failed("active Wi-Fi network has no IPv4 configuration")
        val target = extractTarget(link)
            ?: return Result.Failed("active Wi-Fi network is missing IPv4 address, gateway, or DNS")

        val networkId = currentNetworkId()
            ?: return Result.Skipped("no active Wi-Fi connection")
        val prepared = withShellWifi(app) { wm ->
            @Suppress("DEPRECATION")
            val config = wm.configuredNetworks?.firstOrNull { it.networkId == networkId }
                ?: return@withShellWifi Prepared.ConfigMissing
            val wc = WifiConfiguration::class.java
            val assignment = wc.getMethod("getIpAssignment").invoke(config)?.toString()
            val existing = readStatic(wc, config)
            if (assignment == "STATIC" && existing == target) {
                return@withShellWifi Prepared.Already(target.ip)
            }
            applyStatic(wc, config, target)
            val listenerClass = Class.forName("android.net.wifi.WifiManager\$ActionListener")
            val save = WifiManager::class.java.getMethod(
                "save",
                WifiConfiguration::class.java,
                listenerClass,
            )
            save.invoke(wm, config, null)
            Prepared.Saved(networkId, target)
        }

        return when (prepared) {
            is Prepared.Already -> {
                DiagLog.i("$TAG already static ip=${prepared.ip}")
                Result.AlreadyStatic(prepared.ip)
            }
            Prepared.ConfigMissing -> Result.Failed("current Wi-Fi configuration was not found")
            is Prepared.Saved -> verifySaved(app, prepared.networkId, prepared.target)
        }
    }

    /**
     * Reads the current Wi-Fi network id from `cmd wifi status`. Going through WifiManager's
     * getConnectionInfo with this app's package name lets some OEMs redact the network id to -1
     * even when the caller runs as shell, while the shell status command reports it directly.
     */
    private fun currentNetworkId(): Int? {
        val result = ShizukuOwnerClient.exec("cmd wifi status")
            ?: throw IllegalStateException("Wi-Fi status command did not run")
        if (!result.ok) {
            throw IllegalStateException(
                "Wi-Fi status command failed: ${result.combined.ifBlank { "exit ${result.exitCode}" }}",
            )
        }
        return Regex("""Net ID:\s*(\d+)""")
            .find(result.stdout)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
    }

    private fun findWifiLink(cm: ConnectivityManager): WifiLookup {
        val networks = LinkedHashSet<android.net.Network>()
        cm.currentNetwork()?.let { networks.add(it) }
        try {
            cm.allNetworks?.forEach { networks.add(it) }
        } catch (t: Throwable) {
            DiagLog.e("$TAG could not enumerate networks", t)
        }
        var foundWifi = false
        for (network in networks) {
            val caps = try {
                cm.getNetworkCapabilities(network)
            } catch (t: Throwable) {
                DiagLog.e("$TAG could not read network capabilities", t)
                null
            } ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            foundWifi = true
            val lp = try {
                cm.getLinkProperties(network)
            } catch (t: Throwable) {
                DiagLog.e("$TAG could not read link properties", t)
                null
            } ?: continue
            if (lp.linkAddresses.any { it.address is Inet4Address && !it.address.isLoopbackAddress }) {
                return WifiLookup(true, lp)
            }
        }
        return WifiLookup(foundWifi, null)
    }

    private fun extractTarget(lp: LinkProperties): Target? {
        val linkAddress = lp.linkAddresses.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress
        } ?: return null
        val prefix = linkAddress.prefixLength
        if (prefix !in 1..32) return null
        val gateway = lp.routes
            .firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway as? Inet4Address ?: return null
        val dns = lp.dnsServers.filterIsInstance<Inet4Address>()
        if (dns.isEmpty()) return null
        return Target(linkAddress.address, prefix, gateway, dns)
    }

    private fun readStatic(wc: Class<*>, config: WifiConfiguration): Target? {
        val static = wc.getMethod("getStaticIpConfiguration").invoke(config) ?: return null
        val staticClass = static.javaClass
        val linkAddress = staticClass.getMethod("getIpAddress").invoke(static) ?: return null
        val address = linkAddress.javaClass.getMethod("getAddress").invoke(linkAddress) as? Inet4Address
            ?: return null
        val prefix = linkAddress.javaClass.getMethod("getPrefixLength").invoke(linkAddress) as? Int
            ?: return null
        val gateway = staticClass.getMethod("getGateway").invoke(static) as? Inet4Address
            ?: return null
        val dns = (staticClass.getMethod("getDnsServers").invoke(static) as? List<*>)
            .orEmpty()
            .filterIsInstance<Inet4Address>()
        return Target(address, prefix, gateway, dns)
    }

    private fun applyStatic(wc: Class<*>, config: WifiConfiguration, target: Target) {
        val inetAddressClass = InetAddress::class.java
        val linkAddressClass = Class.forName("android.net.LinkAddress")
        val linkAddress = linkAddressClass
            .getConstructor(inetAddressClass, Int::class.javaPrimitiveType)
            .newInstance(target.address, target.prefixLength)
        val builderClass = Class.forName("android.net.StaticIpConfiguration\$Builder")
        val builder = builderClass.getDeclaredConstructor().newInstance()
        builderClass.getMethod("setIpAddress", linkAddressClass).invoke(builder, linkAddress)
        builderClass.getMethod("setGateway", inetAddressClass).invoke(builder, target.gateway)
        builderClass.getMethod("setDnsServers", Iterable::class.java)
            .invoke(builder, target.dnsServers)
        val staticClass = Class.forName("android.net.StaticIpConfiguration")
        val static = builderClass.getMethod("build").invoke(builder)
        val assignmentClass = Class.forName("android.net.IpConfiguration\$IpAssignment")
        val staticAssignment = assignmentClass.enumConstants
            .firstOrNull { (it as Enum<*>).name == "STATIC" }
            ?: throw IllegalStateException("IpAssignment.STATIC is unavailable")
        wc.getMethod("setIpAssignment", assignmentClass).invoke(config, staticAssignment)
        wc.getMethod("setStaticIpConfiguration", staticClass).invoke(config, static)
    }

    private fun verifySaved(app: Context, networkId: Int, target: Target): Result {
        val deadline = SystemClock.elapsedRealtime() + READBACK_TIMEOUT_MS
        var last = "no read-back yet"
        while (true) {
            val ok = withShellWifi(app) { wm ->
                @Suppress("DEPRECATION")
                val config = wm.configuredNetworks?.firstOrNull { it.networkId == networkId }
                if (config == null) {
                    last = "network $networkId not found"
                    return@withShellWifi false
                }
                val wc = WifiConfiguration::class.java
                val assignment = wc.getMethod("getIpAssignment").invoke(config)?.toString()
                val saved = readStatic(wc, config)
                last = "assignment=$assignment static=$saved"
                assignment == "STATIC" && saved == target
            }
            if (ok) {
                DiagLog.i("$TAG saved static ip=${target.ip}/${target.prefixLength} " +
                    "gateway=${target.gateway.hostAddress}")
                return Result.Applied(target.ip)
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                return Result.Failed("saved config read-back did not match ($last)")
            }
            try {
                Thread.sleep(READBACK_INTERVAL_MS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return Result.Failed("interrupted while waiting for read-back")
            }
        }
    }

    /**
     * Temporarily replaces WifiManager.mService with an IWifiManager proxy backed by
     * Shizuku so the binder call runs with shell identity and its NETWORK_SETTINGS
     * permission. The original service is restored in finally, also on failure.
     */
    private fun <T> withShellWifi(context: Context, block: (WifiManager) -> T): T {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: throw IllegalStateException("Wi-Fi service unavailable")
        val binder = SystemServiceHelper.getSystemService("wifi")
            ?: throw IllegalStateException("Wi-Fi binder unavailable")
        val stub = Class.forName("android.net.wifi.IWifiManager\$Stub")
        val proxy = stub.getMethod("asInterface", IBinder::class.java)
            .invoke(null, ShizukuBinderWrapper(binder))
        val field = WifiManager::class.java.getDeclaredField("mService")
        field.isAccessible = true
        synchronized(wifiLock) {
            val original = field.get(wm)
            field.set(wm, proxy)
            try {
                return block(wm)
            } finally {
                field.set(wm, original)
            }
        }
    }

    private fun unwrap(t: Throwable): Throwable {
        var current = t
        while (current is InvocationTargetException && current.targetException != null) {
            current = current.targetException
        }
        return current
    }
}
