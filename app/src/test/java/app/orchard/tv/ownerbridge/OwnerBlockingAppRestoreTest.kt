package app.orchard.tv.ownerbridge

import android.content.Context
import app.orchard.tv.owner.OwnerBridgeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OwnerBlockingAppRestoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        context.getSharedPreferences(OwnerBridgeStatus.PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        OwnerBridgeStatus.recordRemovedBlockingApp(context, "com.huawei.hwid", "HMS Core", 100L)
    }

    @Test
    fun restoresUninstalledSystemAppAndForgetsRecord() {
        var installed = false
        val commands = mutableListOf<String>()
        val result = OwnerBlockingAppRestore.restore(
            context = context,
            ensureReady = { true },
            exec = { command ->
                commands += command
                when (command) {
                    "pm list packages --user 0 com.huawei.hwid" ->
                        shell(command, 0, if (installed) "package:com.huawei.hwid\n" else "")
                    "cmd package install-existing --user 0 com.huawei.hwid" -> {
                        installed = true
                        shell(command, 0, "Package com.huawei.hwid installed for user: 0")
                    }
                    else -> shell(command, 1, "", "unexpected command")
                }
            },
        )

        assertFalse(result.hasFailures)
        assertEquals(listOf("com.huawei.hwid"), result.restored.map { it.packageName })
        assertTrue(result.failed.isEmpty())
        assertTrue(OwnerBridgeStatus.readRemovedBlockingApps(context).isEmpty())
        assertEquals(
            listOf(
                "pm list packages --user 0 com.huawei.hwid",
                "cmd package install-existing --user 0 com.huawei.hwid",
                "pm list packages --user 0 com.huawei.hwid",
            ),
            commands,
        )
    }

    @Test
    fun alreadyInstalledPackageIsForgottenWithoutInstallingAgain() {
        val commands = mutableListOf<String>()
        val result = OwnerBlockingAppRestore.restore(
            context = context,
            ensureReady = { true },
            exec = { command ->
                commands += command
                shell(command, 0, "package:com.huawei.hwid\n")
            },
        )

        assertFalse(result.hasFailures)
        assertEquals(listOf("com.huawei.hwid"), result.restored.map { it.packageName })
        assertEquals(listOf("pm list packages --user 0 com.huawei.hwid"), commands)
        assertTrue(OwnerBridgeStatus.readRemovedBlockingApps(context).isEmpty())
    }

    @Test
    fun reportsFailureAndKeepsRecordWhenInstallFails() {
        var installAttempts = 0
        val result = OwnerBlockingAppRestore.restore(
            context = context,
            ensureReady = { true },
            exec = { command ->
                when {
                    command.startsWith("pm list packages") -> shell(command, 0, "")
                    command.startsWith("cmd package install-existing") -> {
                        installAttempts++
                        shell(command, 1, "", "Failure")
                    }
                    command.startsWith("pm install-existing") -> {
                        installAttempts++
                        shell(command, 1, "", "Failure")
                    }
                    else -> shell(command, 1, "", "unexpected")
                }
            },
        )

        assertTrue(result.hasFailures)
        assertFalse(result.bridgeUnavailable)
        assertEquals(listOf("com.huawei.hwid"), result.failed.map { it.packageName })
        assertEquals(2, installAttempts)
        assertEquals(1, OwnerBridgeStatus.readRemovedBlockingApps(context).size)
    }

    @Test
    fun unavailableHelperReportsFailureAndKeepsRecord() {
        var ran = false
        val result = OwnerBlockingAppRestore.restore(
            context = context,
            ensureReady = { false },
            exec = {
                ran = true
                shell(it, 0)
            },
        )

        assertTrue(result.hasFailures)
        assertTrue(result.bridgeUnavailable)
        assertFalse(ran)
        assertEquals(1, OwnerBridgeStatus.readRemovedBlockingApps(context).size)
    }

    private fun shell(
        command: String,
        exitCode: Int,
        stdout: String = "",
        stderr: String = "",
    ) = ShizukuOwnerClient.ShellResult(command, exitCode, stdout, stderr)
}
