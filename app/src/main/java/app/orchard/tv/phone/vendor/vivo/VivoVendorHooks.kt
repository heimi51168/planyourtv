package app.orchard.tv.phone.vendor.vivo

import android.content.Context
import android.provider.Settings
import app.orchard.tv.phone.compat.VendorHooks

/** vivo Funtouch hooks. */
object VivoVendorHooks : VendorHooks {
    /**
     * vivo stores the developer-options switch in `Settings.Global.vivo_development_show`
     * (Settings.apk `VivoVersionInfoManager.isDevelopmentOptionNeeded`; measured on
     * V2162A / OriginOS 4, where AOSP `development_settings_enabled` stays 0 while USB
     * debugging is on).
     */
    override fun developerOptionsEnabled(context: Context): Boolean? =
        Settings.Global.getInt(context.contentResolver, "vivo_development_show", 0) == 1
}
