package app.orchard.tv.quiz

import com.planyourtv.policy.CloudMember
import com.planyourtv.policy.PolicyRuntime
import com.planyourtv.policy.PolicySyncSnapshot
import com.planyourtv.policy.TvStore
import com.planyourtv.quiz.*
import com.planyourtv.policy.quiz.QuizConfig
import com.planyourtv.policy.quiz.QuizConfigDocument
import com.planyourtv.policy.quiz.QuizConfigDocumentCodec
import com.planyourtv.policy.quiz.QuizDayType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/** Pins the read side of a cloud round: the active QCD alone selects levels and payout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuizCloudRoundPlannerTest {
    private val now = 1_760_000_000_000L

    @Before
    fun setUp() {
        TvStore.init(RuntimeEnvironment.getApplication())
    }

    @After
    fun tearDown() {
        PolicyRuntime.debugUnbind()
        QuizConfigDocumentStore.clearActiveDocument()
        QuizConfigDocumentStore.clearCloudDocuments()
    }

    /**
     * 大果农（成人）没有 QCD，也没有按孩子的关卡表：直接给出成人趣味题库的固定计划，
     * 绝不停在「答题设置还没有同步」（2026-12-04）。
     *
     * 设备端开轮时显式带 deviceNo，主后端按设备娱乐分钟 + 本地时间结算；成人从
     * QB web / 果园入口答题走独立的果时结算（2026-12-10 用户口径），两条链路互不影响。
     */
    @Test
    fun anAdultWithoutADocumentGetsTheAdultFunBankPlan() {
        seedFamily(
            activeMemberId = 5L,
            members = listOf(CloudMember(memberId = 5L, name = "妈妈", isChild = false)),
        )
        QuizConfigDocumentStore.clearActiveDocument()

        val result = QuizCloudRoundPlanner.plan(at(2026, Calendar.NOVEMBER, 14, 10))
        assertTrue("expected Ready, got $result", result is QuizCloudPlanResult.Ready)
        val plan = (result as QuizCloudPlanResult.Ready).plan
        assertTrue(plan.adult)
        assertNull(plan.document)
        assertNull(plan.profile)
        assertNull(plan.qbLearnerId)
        assertNull(plan.dayType)
        assertEquals(5L, plan.memberId)
        assertEquals(5, plan.config.pullCount)
        assertFalse(plan.checkinBlocked)

        val level = plan.levels.single()
        assertEquals(QuizCloudRoundPlanner.ADULT_LEVEL_ID, level.id)
        assertEquals(0L, level.qbLevelId)
        assertEquals("趣味题库", level.name)
        assertEquals(5, level.questionCount)
        assertEquals(5, level.available)
        assertEquals(listOf("ADULT"), level.sources)
        assertEquals(listOf("SINGLE", "MULTIPLE"), level.questionTypes)
        assertNull(level.unavailableReason)
        val scope = level.runScope!!
        assertEquals(
            listOf("ADULT"),
            (0 until scope.getJSONArray("subjects").length())
                .map { scope.getJSONArray("subjects").getString(it) },
        )
    }

    /** The previous child's document mismatch keeps its existing adult branch (helper-tested). */
    @Test
    fun aChildWithoutADocumentKeepsTheExistingSyncReason() {
        seedFamily(
            activeMemberId = 9L,
            members = listOf(CloudMember(memberId = 9L, name = "小明", isChild = true)),
        )
        QuizConfigDocumentStore.clearActiveDocument()

        assertEquals(
            QuizCloudPlanResult.Rejected(QuizCloudRoundPlanner.NO_ACTIVE_DOCUMENT),
            QuizCloudRoundPlanner.plan(at(2026, Calendar.NOVEMBER, 14, 10)),
        )
    }

    /** A backend without the child flag keeps the existing behaviour instead of guessing. */
    @Test
    fun anUnknownMemberFlagKeepsTheSyncReason() {
        seedFamily(
            activeMemberId = 5L,
            members = listOf(CloudMember(memberId = 5L, name = "妈妈", isChild = null)),
        )
        QuizConfigDocumentStore.clearActiveDocument()

        assertEquals(
            QuizCloudPlanResult.Rejected(QuizCloudRoundPlanner.NO_ACTIVE_DOCUMENT),
            QuizCloudRoundPlanner.plan(at(2026, Calendar.NOVEMBER, 14, 10)),
        )
    }

    @Test
    fun plansTheFrozenWeekendProfileAndItsLevelAvailability() {
        val result = QuizCloudRoundPlanner.plan(active(), at(2026, Calendar.NOVEMBER, 14, 10))

        assertTrue("expected Ready, got $result", result is QuizCloudPlanResult.Ready)
        val plan = (result as QuizCloudPlanResult.Ready).plan
        val profile = requireNotNull(plan.profile)
        assertEquals(QuizDayType.WEEKEND, plan.dayType)
        // The local defaults are frozen into the active document by the assembler.
        assertEquals(60, profile.correctSeconds.easy)
        assertEquals(120, profile.correctSeconds.medium)
        assertEquals(300, profile.correctSeconds.hard)
        assertEquals(3600, profile.maxEarnedSeconds)
        assertEquals(9L, plan.memberId)
        assertEquals(7L, plan.qbLearnerId)
        assertEquals(5, plan.config.pullCount)
        assertFalse(plan.checkinBlocked)

        val level = plan.levels.single()
        assertEquals("cloud:11", level.id)
        assertEquals(11L, level.qbLevelId)
        assertEquals(5, level.questionCount)
        assertEquals(5, level.available)
    }

    @Test
    fun aLevelWithoutItsDailyStatusIsRejectedInsteadOfAddedBlindly() {
        val result = QuizCloudRoundPlanner.plan(
            active(levelStatus = JSONObject()),
            at(2026, Calendar.NOVEMBER, 14, 10),
        )

        assertEquals(
            QuizCloudPlanResult.Rejected(QuizCloudRoundPlanner.LEVEL_STATUS_MISSING),
            result,
        )
    }

    @Test
    fun aDisabledDocumentRejectsTheRound() {
        val active = active()
        val disabled = active.copy(
            cloud = active.cloud.copy(document = active.cloud.document.copy(enabled = false)),
        )

        assertEquals(
            QuizCloudPlanResult.Rejected(QuizCloudRoundPlanner.DISABLED),
            QuizCloudRoundPlanner.plan(disabled, at(2026, Calendar.NOVEMBER, 14, 10)),
        )
    }

    private fun active(levelStatus: JSONObject = status()): ActiveCloudQuizDocument {
        val assembled = QuizConfigDocumentAssembler.assemble(rulesRoot(), levelsBundle())
        assertTrue("fixture must assemble", assembled is QuizConfigDocumentAssembler.Result.Ok)
        val bundle = (assembled as QuizConfigDocumentAssembler.Result.Ok).bundle
        return ActiveCloudQuizDocument(
            learnerId = bundle.qbLearnerId,
            cloud = CloudQuizDocument(
                document = bundle.document,
                fetchedAt = now,
                qbRevision = bundle.qbRevision,
                levelsSource = bundle.levelsSource,
                checkin = JSONObject().put("blocked", false),
                levelStatus = levelStatus,
            ),
        )
    }

    /** Bound cloud TV whose desktop has [activeMemberId] and the shipped roster. */
    private fun seedFamily(activeMemberId: Long, members: List<CloudMember>) {
        val app = RuntimeEnvironment.getApplication()
        TvStore.init(app)
        PolicyRuntime.start(app, active = true)
        PolicyRuntime.debugUnbind()
        PolicyRuntime.onCloudBound()
        PolicyRuntime.onCloudMembers(
            PolicySyncSnapshot(
                grant = null,
                remotePolicy = null,
                activeMemberId = activeMemberId,
                members = members,
            ),
        )
    }

    private fun status(): JSONObject = JSONObject().put(
        "cloud:11",
        JSONObject()
            .put("qbLevelId", 11L)
            .put("available", true)
            .put("availableCount", 5)
            .put("questionCount", 5),
    )

    private fun rulesRoot(): JSONObject {
        val local: QuizConfigDocument = QuizLocalConfigDocument.create(
            installId = "planner-test",
            nowMs = now,
            config = QuizConfig(pullCount = 5),
            legacyAnswerDisplaySec = 3,
            levels = emptyList(),
            migrated = false,
        )
        val root = QuizConfigDocumentCodec.encodeDocument(local)
        root.put("origin", "CLOUD")
        root.put("documentId", "quizcfg:family:3:member:9")
        root.put("updatedBy", "PARENT_APP")
        root.put("revision", 4L)
        root.put("etag", "")
        root.put("levelsEtag", "")
        root.put("levels", JSONArray())
        return root
    }

    private fun levelsBundle(): CloudLevelsBundle = CloudLevelsBundle(
        learnerId = 7,
        memberId = 9,
        levels = listOf(
            CloudLevel(
                id = 11,
                name = "第一关",
                enabled = true,
                sortNo = 0,
                sources = listOf("BANK"),
                subjects = listOf("MATH"),
                scopeType = "MIDTERM",
                unitNos = listOf(1, 2),
                unitGroups = emptyList(),
                textbookId = 3,
                grade = 3,
                semester = 1,
                difficulty = "easy",
                advisoryQuestionCount = 5,
                questionTypes = listOf("SINGLE"),
                sourceScopes = JSONObject()
                    .put("subjects", JSONArray(listOf("MATH")))
                    .put("units", JSONObject().put("MATH", JSONArray(listOf(1, 2))))
                    .put("categories", JSONObject())
                    .put("knowledgePoints", JSONObject()),
                // QB now always returns the restorable scope; a level without it is unusable.
                runScope = JSONObject()
                    .put("subjects", JSONArray(listOf("MATH")))
                    .put("units", JSONObject().put("MATH", JSONArray(listOf(1, 2)))),
                origin = "CLOUD",
                questionCount = 5,
                available = true,
                availableCount = 5,
                unavailableReason = null,
            ),
        ),
        checkin = JSONObject().put("checkedToday", true),
        revision = "sha256:" + "a".repeat(64),
        levelsSource = "CUSTOM",
    )

    /** 10:00 local time in the QCD's Shanghai timezone. */
    private fun at(year: Int, month: Int, day: Int, hour: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            clear()
            set(year, month, day, hour, 0, 0)
        }.timeInMillis
}
