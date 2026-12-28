package app.orchard.tv.owner

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OwnerBridgeStatusTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(OwnerBridgeStatus.PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun removedBlockingAppsReplaceSamePackageAndKeepOrder() {
        OwnerBridgeStatus.recordRemovedBlockingApp(context, "com.huawei.hwid", "HMS Core", 100L)
        OwnerBridgeStatus.recordRemovedBlockingApp(context, "com.example.other", "Other", 200L)
        OwnerBridgeStatus.recordRemovedBlockingApp(context, "com.huawei.hwid", "HMS Core", 300L)

        val removed = OwnerBridgeStatus.readRemovedBlockingApps(context)
        assertEquals(
            listOf("com.example.other", "com.huawei.hwid"),
            removed.map { it.packageName },
        )
        assertEquals(300L, removed.last().removedAt)

        OwnerBridgeStatus.removeRemovedBlockingApp(context, "com.huawei.hwid")
        assertEquals(
            listOf("com.example.other"),
            OwnerBridgeStatus.readRemovedBlockingApps(context).map { it.packageName },
        )
    }

    @Test
    fun invalidPackageNamesAreNotRecorded() {
        OwnerBridgeStatus.recordRemovedBlockingApp(context, "com.bad;rm -rf /", "Bad", 1L)
        assertTrue(OwnerBridgeStatus.readRemovedBlockingApps(context).isEmpty())
    }

    @Test
    fun blockingAppRestorableFlagIsPersisted() {
        val app = OwnerBridgeStatus.BlockingApp(
            packageName = "com.huawei.hwid",
            accountName = "user@example.com",
            accountType = "com.huawei.hwid",
            label = "HMS Core",
            removable = true,
            restorable = true,
        )
        OwnerBridgeStatus.writeBlockingApps(context, listOf(app))

        val read = OwnerBridgeStatus.readBlockingApps(context).single()
        assertEquals(app, read)
        assertTrue(read.restorable)
    }

    @Test
    fun restoreFailureMessageNamesMissingApps() {
        val result = OwnerBridgeProbe.RemovedAppsRestoreResult(
            restored = emptyList(),
            failed = listOf(
                OwnerBridgeStatus.RemovedBlockingApp("com.huawei.hwid", "HMS Core", 1L),
            ),
            bridgeUnavailable = false,
        )
        val message = OwnerUninstallFlow.restoreFailureMessage(context, result)
        assertNotNull(message)
        assertTrue(message!!.contains("HMS Core"))
    }
}
