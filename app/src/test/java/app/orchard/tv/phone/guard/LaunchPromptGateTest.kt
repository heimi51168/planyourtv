package app.orchard.tv.phone.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPromptGateTest {
    @Test
    fun honorAutoRedirectPromptPasses() {
        val honorDialog = listOf(
            "“PlanYourTV” 想要打开 “抖音”，是否允许？",
            "拒绝",
            "允许",
            "允许（今日不再提醒）",
            "今日不再提醒",
            "荣耀安全提示",
        )
        assertTrue(LaunchPromptGate.isAuthorizedLaunchPrompt(honorDialog))
    }

    @Test
    fun otherBrandsOpenOrLaunchPromptsPass() {
        assertTrue(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("是否允许“PlanYourTV”启动“抖音”？", "允许", "拒绝"),
            ),
        )
        assertTrue(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("PlanYourTV wants to open Douyin", "Allow", "Deny"),
            ),
        )
    }

    @Test
    fun appInfoAndUninstallPagesAreRejected() {
        assertFalse(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("PlanYourTV", "应用信息", "打开", "卸载", "强行停止"),
            ),
        )
        assertFalse(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("PlanYourTV 卸载", "确定要卸载此应用吗？", "取消", "卸载"),
            ),
        )
        assertFalse(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("PlanYourTV", "权限", "允许打开通知", "拒绝"),
            ),
        )
    }

    @Test
    fun promptsWithoutTheAppNameOrWithBlockedWordingAreRejected() {
        assertFalse(LaunchPromptGate.isAuthorizedLaunchPrompt(listOf("是否允许打开“抖音”？", "允许")))
        assertFalse(LaunchPromptGate.isAuthorizedLaunchPrompt(emptyList()))
        assertFalse(
            LaunchPromptGate.isAuthorizedLaunchPrompt(
                listOf("“PlanYourTV” 想要打开 “抖音”，是否允许？", "强行停止"),
            ),
        )
    }
}