package app.orchard.tv.phone.guard

/**
 * Pure check for a ROM's "PlanYourTV wants to open another app" confirmation prompt.
 *
 * Honor MagicOS 8 (and comparable dialogs on other brands) inserts a system confirmation before
 * the target app starts, e.g. `“PlanYourTV” 想要打开 “抖音”，是否允许？`. Its package is the
 * vendor's system manager, so the ordinary blocked-app path would close it and cancel the
 * pending launch for an allowed app. The guard leaves it in front only when the text names this
 * app with an open/launch verb and carries no uninstall or settings wording; the caller also
 * requires a fresh, authorized launch target recorded by MainActivity.
 */
internal object LaunchPromptGate {
    private const val SELF_MARK = "planyourtv"

    private val POSITIVE = listOf(
        "打开", "启动", "跳转", "open", "launch", "redirect",
    )

    private val NEGATIVE = listOf(
        "卸载", "强行停止", "结束运行", "停止运行", "清除", "删除", "禁用", "停用",
        "权限", "应用信息", "应用详情", "悬浮窗", "默认应用",
        "uninstall", "force stop", "clear data", "disable", "permission",
    )

    /** Whether [texts] describe a "PlanYourTV wants to open <target>" confirmation prompt. */
    fun isAuthorizedLaunchPrompt(texts: Collection<String>): Boolean {
        val joined = texts.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .lowercase()
        if (joined.isEmpty()) return false
        if (!joined.contains(SELF_MARK)) return false
        if (NEGATIVE.any { joined.contains(it) }) return false
        return POSITIVE.any { joined.contains(it) }
    }
}