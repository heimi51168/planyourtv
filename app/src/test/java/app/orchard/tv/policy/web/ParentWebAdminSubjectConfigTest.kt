package app.orchard.tv.policy.web

import android.app.Application
import android.os.PowerManager
import app.orchard.tv.policy.PolicyModeCoordinator
import app.orchard.tv.policy.TvRuntimeHost
import app.orchard.tv.policy.UserConfigPinSettings
import com.planyourtv.policy.LocalRules
import com.planyourtv.policy.LocalTimeWindow
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicySource
import com.planyourtv.policy.TvStore
import com.planyourtv.runtime.FamilyHub
import com.planyourtv.runtime.LocalPolicyRuntime
import com.planyourtv.web.ParentCenterActions
import com.planyourtv.web.ParentSensitiveAuth
import com.planyourtv.web.ParentWebAccess
import com.planyourtv.web.ParentWebAdmin
import com.planyourtv.web.QuizAccess
import fi.iki.elonen.NanoHTTPD
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * V41 follow-up (2026-12-10): the parent Web edits any member's configuration without moving
 * the TV's active pointer. A sibling write persists only that member's document; the active
 * member keeps the runtime path and its live/next-session side effects. Unknown or
 * uninitialized subjects are explicit errors instead of falling back to the active member.
 */
@RunWith(RobolectricTestRunner::class)
class ParentWebAdminSubjectConfigTest {
    private val pin = "246810"
    private val addedName = "二宝" + (System.nanoTime() % 100000L).toString().padStart(5, '0')
    private lateinit var app: Application
    private lateinit var server: NanoHTTPD
    private lateinit var quizToken: String
    private lateinit var editorToken: String
    private var port = 0

    private data class HttpResponse(val status: Int, val json: JSONObject)

    private fun rules() = LocalRules(
        dayGroups = LocalRules.fromLegacyWeekdayWeekend(
            weekdayWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekendWindows = listOf(LocalTimeWindow(0, 24 * 60)),
            weekdayLimitMinutes = 60,
            weekendLimitMinutes = 60,
        ),
        sessionLimitMinutes = 20,
        restMinutes = 5,
        allowedPackages = setOf("com.example.video"),
    )

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        assertTrue(TvStore.init(app))
        LocalPolicyRuntime.debugResetForTest()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        LocalPolicyRuntime.initialize(app, TvRuntimeHost(app))
        assertNotNull(LocalPolicyRuntime.completeSetup(pin, rules()))
        LocalPolicyRuntime.setSource(PolicySource.LOCAL)
        PolicyModeCoordinator.debugForceMode(PolicyMode.LOCAL)
        ParentCenterActions.install(app)
        ParentWebAccess.install(app, TvWebHost())
        ParentSensitiveAuth.resetForTest()
        ParentWebAccess.invalidate("test_setup")
        QuizAccess.invalidateWebSession("test_setup")
        QuizAccess.onPinReset()
        UserConfigPinSettings.debugResetForTest()
        UserConfigPinSettings.install(app)
        assertTrue(UserConfigPinSettings.setRequired(true))

        val login = QuizAccess.authenticate(pin)
        assertTrue(login is QuizAccess.AuthResult.Ok)
        quizToken = (login as QuizAccess.AuthResult.Ok).adminToken
        val acquired = ParentWebAccess.acquire(quizToken, takeover = false)
        assertTrue(acquired is ParentWebAccess.AcquireOutcome.Ok)
        editorToken = (acquired as ParentWebAccess.AcquireOutcome.Ok).editorToken

        server = object : NanoHTTPD(0) {
            override fun serve(session: IHTTPSession): Response =
                ParentWebAdmin.handle(app, session, session.uri)
                    ?: newFixedLengthResponse(
                        Response.Status.NOT_FOUND,
                        MIME_PLAINTEXT,
                        "",
                    )
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        port = server.listeningPort
    }

    @After
    fun tearDown() {
        if (::server.isInitialized) server.stop()
        ParentWebAccess.invalidate("test_teardown")
        QuizAccess.invalidateWebSession("test_teardown")
        UserConfigPinSettings.debugResetForTest()
        PolicyModeCoordinator.debugForceMode(PolicyMode.NONE)
        LocalPolicyRuntime.debugResetForTest()
        ParentSensitiveAuth.resetForTest()
        QuizAccess.onPinReset()
    }

    private fun householdHeaders(connection: HttpURLConnection, subject: String? = null) {
        connection.setRequestProperty("X-Parent", "1")
        connection.setRequestProperty("X-Quiz-Admin-Token", quizToken)
        connection.setRequestProperty("X-Parent-Editor-Token", editorToken)
        if (subject != null) connection.setRequestProperty("X-Parent-Subject", subject)
    }

    private fun get(path: String, subject: String? = null): HttpResponse {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        householdHeaders(connection, subject)
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return HttpResponse(status, JSONObject(text))
    }

    private fun post(
        path: String,
        body: String,
        subject: String? = null,
        sensitiveToken: String? = null,
    ): HttpResponse {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        householdHeaders(connection, subject)
        if (sensitiveToken != null) {
            connection.setRequestProperty("X-Parent-Sensitive-Token", sensitiveToken)
        }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return HttpResponse(status, JSONObject(text))
    }

    private fun userEditToken(): String {
        val result = ParentSensitiveAuth.verify(
            scopeValue = "USER_EDIT",
            pin = pin,
            editorToken = editorToken,
        )
        assertTrue(result is ParentSensitiveAuth.VerifyResult.Ok)
        return (result as ParentSensitiveAuth.VerifyResult.Ok).token
    }

    @Test
    fun siblingConfigIsSavedWithoutMovingTheActiveMember() {
        val child = FamilyHub.addMember(addedName)
        assertNotNull(child)
        val childId = child!!.userId

        val sibling = get("/api/parent/snapshot", subject = childId)
        assertEquals(200, sibling.status)
        val siblingSnap = sibling.json.getJSONObject("snapshot")
        assertEquals(childId, siblingSnap.getString("editingSubjectId"))
        assertFalse(siblingSnap.getBoolean("editingSubjectActive"))
        assertTrue(siblingSnap.isNull("editingSubjectError"))

        val revision = siblingSnap.getLong("rulesRevision")
        val original = siblingSnap.getJSONObject("rules").getInt("sessionLimitMinutes")
        val updated = original + 7
        val nextRules = siblingSnap.getJSONObject("rules")
            .put("sessionLimitMinutes", updated)
            // rulesJson emits both the V5 name and its legacy alias; they must agree.
            .put("directSessionMinutes", updated)

        val saved = post(
            "/api/parent/rules",
            JSONObject()
                .put("expectedRulesRevision", revision)
                .put("rules", nextRules)
                .toString(),
            subject = childId,
            sensitiveToken = userEditToken(),
        )
        assertEquals(200, saved.status)
        assertEquals("SAVED_FOR_MEMBER", saved.json.getString("messageKey"))
        val savedSnap = saved.json.getJSONObject("snapshot")
        assertEquals(childId, savedSnap.getString("editingSubjectId"))
        assertFalse(savedSnap.getBoolean("editingSubjectActive"))
        assertEquals(updated, savedSnap.getJSONObject("rules").getInt("sessionLimitMinutes"))
        assertEquals(revision + 1L, savedSnap.getLong("rulesRevision"))

        // The TV's active member is untouched: no pointer move, no rule change.
        val active = get("/api/parent/snapshot")
        assertEquals(200, active.status)
        val activeSnap = active.json.getJSONObject("snapshot")
        assertTrue(activeSnap.getBoolean("editingSubjectActive"))
        assertEquals(20, activeSnap.getJSONObject("rules").getInt("sessionLimitMinutes"))
        assertEquals(childId, FamilyHub.state.value.members
            .first { it.userId == childId }.userId)
        assertTrue(FamilyHub.state.value.activeUserId != childId)

        // Switching the TV to that member later executes the saved document.
        assertEquals(FamilyHub.ActivateResult.OK, FamilyHub.activate(childId))
        LocalPolicyRuntime.reloadActiveSubject()
        assertEquals(updated, LocalPolicyRuntime.currentRules?.sessionLimitMinutes)
    }

    @Test
    fun unknownSubjectNeverFallsBackToTheActiveMember() {
        val unknown = "usr_missing_subject"
        val snapshot = get("/api/parent/snapshot", subject = unknown)
        assertEquals(400, snapshot.status)
        assertEquals("SUBJECT_NOT_FOUND", snapshot.json.getString("error"))

        val write = post(
            "/api/parent/rules",
            JSONObject()
                .put("expectedRulesRevision", 0L)
                .put("rules", JSONObject().put("rulesContractVersion", 6))
                .toString(),
            subject = unknown,
            sensitiveToken = userEditToken(),
        )
        assertEquals(404, write.status)
        assertEquals("SUBJECT_NOT_FOUND", write.json.getString("error"))

        // An omitted header still edits the active member, as cached pages expect.
        val active = get("/api/parent/snapshot")
        assertEquals(200, active.status)
        assertTrue(active.json.getJSONObject("snapshot").getBoolean("editingSubjectActive"))
    }
}