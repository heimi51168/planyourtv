package app.orchard.tv.policy

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the high-frequency parent-center QR codes are shown (2026-12-31).
 *
 * LOCAL-mode device switch, edited in the web parent center「系统配置」and stored locally.
 * Default on. It is a presentation switch only: while off, the top-right control panels
 * (Control Center and the lock desktop guard panel) and the quiz level screens draw no
 * parent-center QR. Personalization, binding, setup and the parent center's own code are
 * not governed by it. The cloud-managed switch is a separate device field projected by the
 * backend through `RemotePolicy.parentQrVisible`.
 */
object ParentQrSettings {
    private const val PREFS = "policy_parent_qr"
    private const val KEY_VISIBLE = "visible"

    private var prefs: SharedPreferences? = null

    private val _visible = MutableStateFlow(true)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    /** Called from PolicyProduct before Home builds its first surface. */
    fun install(context: Context) {
        if (prefs != null) return
        val loaded = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = loaded
        _visible.value = loaded.getBoolean(KEY_VISIBLE, true)
    }

    fun isVisible(): Boolean = _visible.value

    fun setVisible(visible: Boolean): Boolean {
        val loaded = prefs ?: return false
        val stored = runCatching {
            loaded.edit().putBoolean(KEY_VISIBLE, visible).commit()
        }.getOrDefault(false)
        if (!stored) return false
        _visible.value = visible
        return true
    }

    internal fun debugResetForTest() {
        prefs?.edit()?.clear()?.commit()
        prefs = null
        _visible.value = true
    }
}
