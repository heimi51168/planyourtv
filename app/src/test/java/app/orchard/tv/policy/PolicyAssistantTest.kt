package app.orchard.tv.policy

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TSV is the only package policy. These tests pin the shipped table and the model/SDK
 * matching rules that decide what the PC script may disable and what the TV blocks.
 */
class PolicyAssistantTest {
    private val rows = PolicyAssistant.parseTable(
        File("src/main/assets/assistant_packages.tsv").readText(),
    )

    @Test
    fun shippedTableParsesAndContainsTheVerifiedXiaomiRows() {
        assertTrue(rows.size >= 20)
        val xiaomi = rows.filter {
            it.brandPatterns.any { pattern -> pattern == "xiaomi" || pattern == "redmi" }
        }
        assertTrue(xiaomi.any {
            it.packageName == "com.xiaomi.voicecontrol" &&
                it.action == PolicyAssistant.Action.DISABLE &&
                it.verified == PolicyAssistant.Verified.OWN
        })
        assertTrue(xiaomi.any {
            it.packageName == "com.xiaomi.mitv.karaoke.service" &&
                it.action == PolicyAssistant.Action.KEEP
        })
    }

    @Test
    fun xiaomiMftr0HasAnOwnDisableAndNeverTouchesTheSharedUidService() {
        val policy = PolicyAssistant.match(rows, "Xiaomi", "MiTV-MFTR0", 34)
        val byPackage = policy.rows.associateBy { it.row.packageName }

        val voice = byPackage.getValue("com.xiaomi.voicecontrol").row
        assertEquals(PolicyAssistant.Action.DISABLE, voice.action)
        assertEquals(PolicyAssistant.Verified.OWN, voice.verified)
        assertEquals(PolicyAssistant.Restore.MANUAL, voice.restore)

        val karaoke = byPackage.getValue("com.xiaomi.mitv.karaoke.service").row
        assertEquals(PolicyAssistant.Action.KEEP, karaoke.action)

        val blocked = PolicyAssistant.blockedPackages(policy)
        assertTrue("com.xiaomi.voicecontrol" in blocked)
        assertFalse("com.xiaomi.mitv.karaoke.service" in blocked)
    }

    @Test
    fun aDifferentXiaomiModelStaysDetectOnly() {
        val policy = PolicyAssistant.match(rows, "Xiaomi", "MiTV-OTHER", 34)
        val voice = policy.rows.first { it.row.packageName == "com.xiaomi.voicecontrol" }.row
        assertEquals(PolicyAssistant.Action.DETECT, voice.action)
        assertEquals(PolicyAssistant.Verified.NO, voice.verified)
        assertTrue(PolicyAssistant.blockedPackages(policy).isEmpty())
    }

    @Test
    fun tclT7kDisablesWalleveWhileM7221StaysDetectOnly() {
        val t7k = PolicyAssistant.match(rows, "TCL", "TCL T7K", 30)
        val t7kRow = t7k.rows.first { it.row.packageName == "com.tcl.walleve" }.row
        assertEquals(PolicyAssistant.Action.DISABLE, t7kRow.action)
        assertEquals(PolicyAssistant.Verified.UPSTREAM, t7kRow.verified)
        assertTrue("com.tcl.walleve" in PolicyAssistant.blockedPackages(t7k))

        val m7221 = PolicyAssistant.match(rows, "TCL", "sugarcane", 26)
        val m7221Row = m7221.rows.first { it.row.packageName == "com.tcl.walleve" }.row
        assertEquals(PolicyAssistant.Action.DETECT, m7221Row.action)
        assertEquals(PolicyAssistant.Verified.NO, m7221Row.verified)
        assertTrue(PolicyAssistant.blockedPackages(m7221).isEmpty())
    }

    @Test
    fun ffalconUsesTheGuardChannelAndNeverDirectAdbDisable() {
        val policy = PolicyAssistant.match(rows, "ffalcon", "75R79A", 34)
        val walleve = policy.rows.first { it.row.packageName == "com.tcl.walleve" }.row
        assertEquals(PolicyAssistant.Action.GUARD, walleve.action)
        assertEquals(PolicyAssistant.Restore.GUARD, walleve.restore)
        // Guard is still a suppression: the TV blocks it until the vendor guard applies it.
        assertTrue("com.tcl.walleve" in PolicyAssistant.blockedPackages(policy))
    }

    @Test
    fun hisenseVidaaDisablesVoicePackagesButKeepsItsSystemAssistant() {
        val policy = PolicyAssistant.match(rows, "Hisense", "VIDAA_TV", 30)
        val blocked = PolicyAssistant.blockedPackages(policy)
        assertEquals(8, blocked.size)
        assertTrue("com.keylab.speech.view.vidaa" in blocked)
        assertTrue("com.aispeech.dui.dds.tvassistant" in blocked)
        assertFalse("com.hisense.vidaaassistant" in blocked)
    }

    @Test
    fun hisenseU8nUninstallsKatnissAndClearsTheAssistantSlots() {
        val policy = PolicyAssistant.match(rows, "Hisense", "55U8N", 31)
        val byPackage = policy.rows.associateBy { it.row.packageName }
        val katniss = byPackage.getValue("com.google.android.katniss").row
        assertEquals(PolicyAssistant.Action.UNINSTALL, katniss.action)
        assertEquals(PolicyAssistant.Restore.INSTALL_EXISTING, katniss.restore)
        assertTrue(katniss.post.contains("persist.vt.katniss_status_backup=3"))
        assertTrue(katniss.post.contains("settings:secure/voice_interaction_service="))
        assertTrue(katniss.post.contains("settings:secure/assistant="))
        assertTrue(PolicyAssistant.blockedPackages(policy).contains("com.google.android.katniss"))
    }

    @Test
    fun skyworthLegacyRemainsDetectOnlyUntilRestoreIsAdapted() {
        val policy = PolicyAssistant.match(rows, "Skyworth", "55G7200", 21)
        val speech = policy.rows.first {
            it.row.packageName == "com.skyworth.lafite.srtnj.speechserver"
        }.row
        assertEquals(PolicyAssistant.Action.DETECT, speech.action)
        assertTrue(PolicyAssistant.blockedPackages(policy).isEmpty())
    }

    @Test
    fun aMalformedRowIsRejectedInsteadOfBeingGuessed() {
        val bad = "xiaomi\t*\t*\t*\tNot A Package\tassistant\tdisable\tno\tmanual\tnone\tevidence\tnote"
        val error = runCatching { PolicyAssistant.parseTable(bad) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun verifiedNoCanNeverBecomeAWriteAction() {
        val bad = "xiaomi\t*\t*\t*\tcom.example.assistant\tassistant\tdisable\tno\tmanual\tnone\tevidence\tnote"
        val error = runCatching { PolicyAssistant.parseTable(bad) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun aVerifiedWriteMustNameTheTestedModel() {
        val bad = "xiaomi\t*\t*\t*\tcom.example.assistant\tassistant\tdisable\tupstream\tmanual\tnone\tevidence\tnote"
        val error = runCatching { PolicyAssistant.parseTable(bad) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}