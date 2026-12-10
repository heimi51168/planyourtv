package app.orchard.tv.quiz

import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizDictationSpec
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizReadAloudSpec
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CloudQuizClientsTest {
    private val revision = "sha256:" + "a".repeat(64)
    private val etag = "sha256:" + "b".repeat(64)

    @Test
    fun rulesResponseCarriesResultAndNormalizedEtag() {
        // interpret 只接收已规范化的 ETag；引号剥离由 normalizeEtag 负责（见下一个用例）。
        val result = CloudQuizRulesClient.interpret(
            200,
            etag,
            JSONObject()
                .put("code", 200)
                .put("result", JSONObject().put("documentId", "quizcfg:family:1:member:2"))
                .toString(),
        )

        assertTrue(result is CloudRulesResult.Ok)
        val ok = result as CloudRulesResult.Ok
        assertEquals(etag, ok.response.etag)
        assertEquals("quizcfg:family:1:member:2", ok.response.document.getString("documentId"))
    }

    @Test
    fun rulesAuthFailuresAreNotRetried() {
        assertTrue(
            CloudQuizRulesClient.interpret(401, null, "{}") is CloudRulesResult.Unauthorized,
        )
        assertTrue(
            CloudQuizRulesClient.interpret(
                200,
                null,
                JSONObject().put("code", 403).put("message", "denied").toString(),
            ) is CloudRulesResult.Unauthorized,
        )
    }

    @Test
    fun rulesServerErrorsAreRetryableAnd304IsNotModified() {
        assertTrue(CloudQuizRulesClient.interpret(503, null, "") is CloudRulesResult.Retryable)
        assertTrue(
            CloudQuizRulesClient.interpret(304, etag, "") is CloudRulesResult.NotModified,
        )
        assertTrue(
            CloudQuizRulesClient.interpret(200, null, "not-json") is CloudRulesResult.Invalid,
        )
        assertTrue(
            CloudQuizRulesClient.interpret(200, null, JSONObject().put("code", 200).toString())
                is CloudRulesResult.Invalid,
        )
    }

    @Test
    fun etagNormalizationRejectsMalformedValues() {
        assertEquals(etag, CloudQuizRulesClient.normalizeEtag("W/\"$etag\""))
        assertEquals(etag, CloudQuizRulesClient.normalizeEtag("\"$etag\""))
        assertNull(CloudQuizRulesClient.normalizeEtag("sha256:short"))
        assertNull(CloudQuizRulesClient.normalizeEtag(""))
    }

    @Test
    fun levelParserAcceptsQcdContractShape() {
        val result = validResult()

        val bundle = QbClient.parseLevelsResult(result, requestedLearnerId = 7)

        assertEquals(7L, bundle.learnerId)
        assertEquals(9L, bundle.memberId)
        assertEquals(revision, bundle.revision)
        assertEquals("CUSTOM", bundle.levelsSource)
        assertEquals(1, bundle.levels.size)
        val level = bundle.levels.single()
        assertEquals(11L, level.id)
        assertEquals("EASY", level.difficulty)
        assertEquals(listOf("SINGLE"), level.questionTypes)
        assertEquals(7, level.availableCount)
    }

    @Test
    fun levelParserAcceptsRemoteQuestionCountAboveLegacyTvCap() {
        // The parent app allows 1–50; a valid remote count must reach the
        // planner instead of poisoning the whole levels response.
        val result = validResult()
        result.getJSONArray("levels").getJSONObject(0)
            .put("questionCount", 31)
            .put("advisoryQuestionCount", 30)

        val bundle = QbClient.parseLevelsResult(result, requestedLearnerId = 7)

        assertEquals(31, bundle.levels.single().questionCount)
        assertEquals(30, bundle.levels.single().advisoryQuestionCount)
    }

    @Test
    fun levelParserAcceptsBuiltInDefaultNegativeIds() {
        // QB 未自定义孩子的默认关卡 id 是负数（DEFAULT_LEVEL_MIXED=-4），不能当非法值拒绝。
        val result = validResult().put("levels", JSONArray().put(levelJson(-4)))

        val bundle = QbClient.parseLevelsResult(result, requestedLearnerId = 7)

        assertEquals(-4L, bundle.levels.single().id)
    }

    @Test
    fun levelParserRejectsMismatchedLearnerAndInvalidRevision() {
        val mismatched = validResult().put(
            "learner",
            JSONObject().put("learnerId", 8).put("memberId", 9),
        )
        assertThrows(IOException::class.java) {
            QbClient.parseLevelsResult(mismatched, requestedLearnerId = 7)
        }

        val badRevision = validResult().put("revision", "sha256:short")
        assertThrows(IOException::class.java) {
            QbClient.parseLevelsResult(badRevision, requestedLearnerId = 7)
        }
    }

    @Test
    fun levelParserRejectsMissingQuestionTypesAndDuplicateIds() {
        val missingTypes = validResult()
        missingTypes.getJSONArray("levels").getJSONObject(0).remove("questionTypes")
        assertThrows(IOException::class.java) {
            QbClient.parseLevelsResult(missingTypes, requestedLearnerId = 7)
        }

        val duplicate = validResult()
            .put(
                "levels",
                JSONArray()
                    .put(levelJson(11))
                    .put(levelJson(11)),
            )
        assertThrows(IOException::class.java) {
            QbClient.parseLevelsResult(duplicate, requestedLearnerId = 7)
        }
    }

    @Test
    fun questionParserAcceptsUlidAndWrongPersonalIds() {
        // 公共/年级题是 ULID；错题/我的题库由 QB 合成 WRONG-<id> / PERSONAL-<id>。
        listOf("01HZXK8W6Q9V3M2N7B4T5R8YCD", "WRONG-123", "PERSONAL-45").forEach { uid ->
            val item = QbClient.parseItem(itemJson(uid))
            assertEquals(QbClient.QUESTION_ID_PREFIX + uid, item.questionId)
        }
    }

    @Test
    fun questionParserRejectsUnknownIdShapes() {
        listOf("", "WRONG-", "PERSONAL-abc", "WRONG-12x", "short", "q-123").forEach { uid ->
            assertThrows(IOException::class.java) {
                QbClient.parseItem(itemJson(uid))
            }
        }
    }

    @Test
    fun packParserCarriesAnswersAndTheFrozenSettlement() {
        // 2026-12-08 口径：云端题包就是本地题库 —— 一次取齐题目 + 答案 +
        // 听力原文 + 冻结结算参数，之后判分与结算完全在设备上完成。
        val pack = validPackJson()

        val parsed = CloudRunClient.parsePackItems(
            pack,
            runUid = "run-123",
            expectedStartOrderNo = 1,
        )

        assertEquals(2, parsed.items.size)
        assertTrue(parsed.items.all { it.answerKnown })
        assertEquals(1, parsed.items[0].answerIndex)
        // The transcript is part of the offline pack now (it feeds local TTS).
        assertTrue(parsed.items[0].hasListen)
        assertEquals("听力原文", parsed.items[0].listenText)
        assertEquals(0, parsed.items[1].answerIndex)
        assertEquals(300, parsed.rewardSeconds.easy)
        assertEquals("", parsed.items[1].listenText)
        val profile = parsed.rewardProfile()
        assertEquals(300, profile.correctSeconds.easy)
        assertEquals(240, profile.correctSeconds.medium)
        assertEquals(180, profile.correctSeconds.hard)
        assertEquals(60, profile.penaltySeconds.easy)
        assertEquals(1_800, profile.maxEarnedSeconds)
        assertEquals(300, profile.minUnlockSeconds)
        assertEquals(2, parsed.questionCount)
        assertEquals(2, parsed.plannedCount)
        // 10-question budget, none appended yet: another batch is offerable.
        assertTrue(parsed.canContinueExtra())
    }

    @Test
    fun readAloudRoundsCanContinueExtraPractice() {
        // 2026-12-10 user rule: read-aloud and dictation behave exactly like the
        // other question kinds at a group end. The paid scoring calls stay
        // bounded by the frozen extra budget and the family's daily quota.
        val pack = dictationPack(readAloudItemJson())
            .put("autoExtraEnabled", true)
            .put("autoExtraMaxQuestions", 10)

        val parsed = CloudRunClient.parsePackItems(
            pack,
            runUid = "run-123",
            expectedStartOrderNo = 1,
        )

        assertTrue(parsed.items.single().isReadAloud)
        assertTrue(parsed.canContinueExtra())
    }

    @Test
    fun packParserRejectsAnswersMissingOrOutOfRange() {
        val missingAnswer = validPackJson()
        missingAnswer.getJSONArray("items").getJSONObject(0).remove("answerIndex")
        assertThrows(IOException::class.java) {
            CloudRunClient.parsePackItems(missingAnswer, runUid = "run-123", expectedStartOrderNo = 1)
        }

        val outOfRange = validPackJson()
        outOfRange.getJSONArray("items").getJSONObject(0).put("answerIndex", 9)
        assertThrows(IOException::class.java) {
            CloudRunClient.parsePackItems(outOfRange, runUid = "run-123", expectedStartOrderNo = 1)
        }
    }

    @Test
    fun packParserRejectsMissingSettlementParameters() {
        // 结算参数缺失时整轮显式拒绝：绝不本地补默认值让结算与主后端对不上。
        val noRewards = validPackJson()
        noRewards.remove("rewardsSeconds")
        assertThrows(IOException::class.java) {
            CloudRunClient.parsePackItems(noRewards, runUid = "run-123", expectedStartOrderNo = 1)
        }

        val badCount = validPackJson().put("questionCount", 3)
        assertThrows(IOException::class.java) {
            CloudRunClient.parsePackItems(badCount, runUid = "run-123", expectedStartOrderNo = 1)
        }

        val otherRun = validPackJson().put("runUid", "run-999")
        assertThrows(IOException::class.java) {
            CloudRunClient.parsePackItems(otherRun, runUid = "run-123", expectedStartOrderNo = 1)
        }
    }

    @Test
    fun packParsesDictationSpellingIntoTheLocalPrompt() {
        // 云端听写的拼写随题包下发（dictation.answerText），对本地题项是
        // 「可见答案 + 本地判分」：prompt = 拼写、answerKnown = true、
        // serverJudged = false，与本地题库听写共用同一套字母槽与判分。
        val parsed = CloudRunClient.parsePackItems(
            dictationPack(dictationItemJson()),
            runUid = "run-123",
            expectedStartOrderNo = 1,
        ).items.single()

        assertEquals(QuizAnswerKind.DICTATION, parsed.answerKind)
        assertEquals(QuizPresentation.DICTATION, parsed.presentation)
        assertEquals("apple", parsed.prompt)
        assertTrue(parsed.answerKnown)
        assertTrue(!parsed.serverJudged)
        assertTrue(!parsed.hasListen)
        assertEquals(emptyList<Int>(), parsed.answerIndices)
        assertEquals(
            QuizDictationSpec(
                language = "en",
                phonetic = "/ˈæpəl/",
                meaning = "苹果",
                wordPhonetics = listOf("/ˈæpəl/"),
            ),
            parsed.dictation,
        )
    }

    @Test
    fun packParsesPerWordPhoneticsForPhraseDictation() {
        val item = dictationItemJson().apply {
            getJSONObject("dictation")
                .put("phonetic", "")
                .put("answerText", "red panda")
                .put("wordPhonetics", JSONArray(listOf("/red/", "/ˈpændə/")))
        }
        val parsed = CloudRunClient.parsePackItems(
            dictationPack(item),
            runUid = "run-123",
            expectedStartOrderNo = 1,
        ).items.single()

        assertEquals("red panda", parsed.prompt)
        assertEquals(listOf("/red/", "/ˈpændə/"), parsed.dictation?.wordPhonetics)
    }

    @Test
    fun packRejectsMalformedPerWordPhonetics() {
        fun assertRejected(mutate: JSONObject.() -> Unit) {
            val pack = dictationPack(
                dictationItemJson().apply { getJSONObject("dictation").apply(mutate) },
            )
            assertThrows(QbClient.QbContractException::class.java) {
                CloudRunClient.parsePackItems(pack, runUid = "run-123", expectedStartOrderNo = 1)
            }
        }

        // 逐词音标只有「缺失 = 来源没有数据」与「完整对齐」两种合法形态；
        // 传了就必须是等长、非空的字符串数组，否则整题显式失败。
        assertRejected { put("wordPhonetics", "æpəl") }
        assertRejected { put("wordPhonetics", JSONArray(listOf("/ˈæpəl/", 3))) }
        assertRejected { put("wordPhonetics", JSONArray(listOf("  "))) }
        assertRejected { put("wordPhonetics", JSONArray()) }
        // Two hints for a one-word answer would shift every later word.
        assertRejected { put("wordPhonetics", JSONArray(listOf("/red/", "/panda/"))) }
    }

    @Test
    fun packParsesReadAloudPerWordPhonetics() {
        val hints = listOf(
            "/ðiː;ðə/", "/'ləʊtəs/", "/sˈiːdz/", "/ə/", "/'lɪtl/", "/ənd;ænd/", "/raʊnd/",
        )
        val parsed = CloudRunClient.parsePackItems(
            dictationPack(readAloudItemJson()),
            runUid = "run-123",
            expectedStartOrderNo = 1,
        ).items.single()

        assertEquals(QuizAnswerKind.READ_ALOUD, parsed.answerKind)
        assertEquals(QuizPresentation.READ_ALOUD, parsed.presentation)
        assertEquals("", parsed.readAloud?.phonetic)
        assertEquals(hints, parsed.readAloud?.wordPhonetics)
        assertEquals(
            QuizReadAloudSpec(
                language = "en",
                phonetic = "",
                meaning = "莲子又小又圆。",
                passScore = 90,
                maxRecordSec = 18,
                wordPhonetics = hints,
            ),
            parsed.readAloud,
        )
    }

    @Test
    fun packAllowsReadAloudWithoutPerWordPhonetics() {
        val item = readAloudItemJson().apply {
            getJSONObject("readAloud").remove("wordPhonetics")
        }
        val parsed = CloudRunClient.parsePackItems(
            dictationPack(item),
            runUid = "run-123",
            expectedStartOrderNo = 1,
        ).items.single()

        assertEquals(emptyList<String>(), parsed.readAloud?.wordPhonetics)
    }

    @Test
    fun packRejectsMalformedReadAloudPerWordPhonetics() {
        fun assertRejected(mutate: JSONObject.() -> Unit) {
            val pack = dictationPack(
                readAloudItemJson().apply { getJSONObject("readAloud").apply(mutate) },
            )
            assertThrows(QbClient.QbContractException::class.java) {
                CloudRunClient.parsePackItems(pack, runUid = "run-123", expectedStartOrderNo = 1)
            }
        }

        assertRejected { put("wordPhonetics", "not-an-array") }
        assertRejected { put("wordPhonetics", JSONArray(listOf("/a/", 3))) }
        assertRejected { put("wordPhonetics", JSONArray()) }
        assertRejected { put("wordPhonetics", JSONArray(listOf("/a/"))) }
        assertRejected {
            put(
                "wordPhonetics",
                JSONArray(listOf("/a/", " ", "/a/", "/a/", "/a/", "/a/", "/a/")),
            )
        }
    }

    @Test
    fun packRejectsDictationThatLeaksSpellingOrDropsItsSpec() {
        fun assertRejected(mutate: JSONObject.() -> Unit) {
            val pack = dictationPack(dictationItemJson().apply(mutate))
            assertThrows(QbClient.QbContractException::class.java) {
                CloudRunClient.parsePackItems(pack, runUid = "run-123", expectedStartOrderNo = 1)
            }
        }

        assertRejected { put("stem", "apple") }
        assertRejected { put("options", JSONArray(listOf("apple", "pear"))) }
        assertRejected { put("hasListen", true) }
        assertRejected { put("timeLimitSec", 0) }
        assertRejected { remove("dictation") }
        assertRejected { getJSONObject("dictation").put("language", "zh") }
        assertRejected { getJSONObject("dictation").put("meaning", "  ") }
        // 没有可判分的拼写就只能是契约错误，绝不猜答案或退回服务端判分。
        assertRejected { getJSONObject("dictation").remove("answerText") }
        assertRejected { getJSONObject("dictation").put("answerText", "  ") }
        assertRejected { getJSONObject("dictation").put("answerText", "apple1") }
    }

    @Test
    fun imageUrlAcceptsOnlyPublicHttpsPng() {
        assertNull(QbClient.parseImageUrl(itemJson("01HZXK8W6Q9V3M2N7B4T5R8YCD")))
        assertNull(
            QbClient.parseImageUrl(
                itemJson("01HZXK8W6Q9V3M2N7B4T5R8YCD").put("imageUrl", JSONObject.NULL),
            ),
        )
        val url = "https://quiz-assets.oss-cn-hangzhou.aliyuncs.com/qb_figure/abc.png"
        assertEquals(
            url,
            QbClient.parseImageUrl(
                itemJson("01HZXK8W6Q9V3M2N7B4T5R8YCD").put("imageUrl", url),
            ),
        )
        listOf(
            "http://example.com/figure.png",
            "https://user:pass@example.com/figure.png",
            "https://example.com/figure.jpg",
            "https://example.com/",
            "not-a-url",
        ).forEach { bad ->
            assertThrows(IOException::class.java) {
                QbClient.parseImageUrl(
                    itemJson("01HZXK8W6Q9V3M2N7B4T5R8YCD").put("imageUrl", bad),
                )
            }
        }
        assertThrows(IOException::class.java) {
            QbClient.parseImageUrl(
                itemJson("01HZXK8W6Q9V3M2N7B4T5R8YCD").put("imageUrl", 42),
            )
        }
    }

    @Test
    fun levelParserRejectsMoreThanTwentyLevels() {
        val levels = JSONArray()
        (1..21).forEach { levels.put(levelJson(it.toLong())) }
        val result = validResult().put("levels", levels)

        assertThrows(IOException::class.java) {
            QbClient.parseLevelsResult(result, requestedLearnerId = 7)
        }
    }

    private fun validPackJson(): JSONObject = JSONObject()
        .put("runUid", "run-123")
        .put("status", "IN_PROGRESS")
        .put("questionCount", 2)
        .put("plannedCount", 2)
        .put("maxEarnedSeconds", 1_800)
        .put("minUnlockMinutes", 5)
        .put("autoExtraEnabled", true)
        .put("autoExtraMaxQuestions", 10)
        .put(
            "rewardsSeconds",
            JSONObject().put("EASY", 300).put("MEDIUM", 240).put("HARD", 180),
        )
        .put(
            "penaltiesSeconds",
            JSONObject().put("EASY", 60).put("MEDIUM", 60).put("HARD", 60),
        )
        .put(
            "items",
            JSONArray()
                .put(packItemJson(1, listen = true))
                .put(packItemJson(2, listen = false)),
        )

    private fun packItemJson(orderNo: Int, listen: Boolean): JSONObject = JSONObject()
        .put("orderNo", orderNo)
        .put("questionType", "SINGLE")
        .put("stem", "听录音，选出你所听到的内容。")
        .put("options", JSONArray(listOf("eight", "nine", "ten")))
        .put("answerIndex", if (orderNo == 1) 1 else 0)
        .put("difficulty", "easy")
        .put("subject", "ENGLISH")
        .put("timeLimitSec", 30)
        .put("hasListen", listen)
        .also { if (listen) it.put("listenText", "听力原文") }

    private fun validResult(): JSONObject = JSONObject()
        .put("learner", JSONObject().put("learnerId", 7).put("memberId", 9).put("name", "小明"))
        .put("levels", JSONArray().put(levelJson(11)))
        .put("revision", revision)
        .put("levelsSource", "CUSTOM")
        .put("checkin", JSONObject().put("checkedToday", true))

    private fun levelJson(id: Long): JSONObject = JSONObject()
        .put("id", id)
        .put("name", "第一关")
        .put("enabled", true)
        .put("sortNo", 0)
        .put("sources", JSONArray(listOf("BANK")))
        .put("subjects", JSONArray(listOf("MATH")))
        .put("scopeType", "MIDTERM")
        .put("unitNos", JSONArray(listOf(1, 2)))
        .put("unitGroups", JSONArray())
        .put("textbookId", 3)
        .put("grade", 3)
        .put("semester", 1)
        .put("difficulty", "easy")
        .put("advisoryQuestionCount", 5)
        .put("questionTypes", JSONArray(listOf("SINGLE")))
        .put("sourceScopes", JSONObject())
        // QB always carries the restorable scope now; the key must exist even when null.
        .put("runScope", JSONObject().put("subjects", JSONArray(listOf("MATH"))))
        .put("origin", "CLOUD")
        .put("questionCount", 5)
        .put("available", true)
        .put("availableCount", 7)
        .put("unavailableReason", JSONObject.NULL)

    private fun itemJson(questionId: String): JSONObject = JSONObject()
        .put("questionId", questionId)
        .put("prompt", "1 + 1 = ?")
        .put("options", JSONArray(listOf("1", "2", "3", "4")))
        .put("answerIndex", 1)
        .put("explanation", "1 + 1 = 2")
        .put("subject", "MATH")
        .put("grade", "1")
        .put("difficulty", "easy")
        .put("points", 1)
        .put("timeLimitSec", 60)

    private fun dictationItemJson(): JSONObject = JSONObject()
        .put("orderNo", 1)
        .put("questionType", "DICTATION")
        .put("stem", JSONObject.NULL)
        .put("options", JSONArray())
        .put("subject", "ENGLISH")
        .put("source", "EN_DICTATION")
        .put("difficulty", "easy")
        .put("timeLimitSec", 30)
        .put(
            "dictation",
            JSONObject()
                .put("language", "en")
                .put("phonetic", "/ˈæpəl/")
                .put("meaning", "苹果")
                .put("wordPhonetics", JSONArray(listOf("/ˈæpəl/")))
                .put("answerText", "apple"),
        )

    private fun readAloudItemJson(): JSONObject = JSONObject()
        .put("orderNo", 1)
        .put("questionType", "READ_ALOUD")
        .put("stem", "The lotus seeds are little and round.")
        .put("options", JSONArray())
        .put("subject", "ENGLISH")
        .put("source", "EN_READ_ALOUD")
        .put("difficulty", "hard")
        .put("timeLimitSec", 20)
        .put(
            "readAloud",
            JSONObject()
                .put("language", "en")
                .put("phonetic", "")
                .put("meaning", "莲子又小又圆。")
                .put("passScore", 90)
                .put("maxRecordSec", 18)
                .put(
                    "wordPhonetics",
                    JSONArray(
                        listOf(
                            "/ðiː;ðə/", "/'ləʊtəs/", "/sˈiːdz/", "/ə/",
                            "/'lɪtl/", "/ənd;ænd/", "/raʊnd/",
                        ),
                    ),
                )
                .put("remainingAttempts", 5),
        )

    private fun dictationPack(item: JSONObject): JSONObject = JSONObject()
        .put("runUid", "run-123")
        .put("status", "IN_PROGRESS")
        .put("questionCount", 1)
        .put("plannedCount", 1)
        .put("maxEarnedSeconds", 1_800)
        .put("minUnlockMinutes", 5)
        .put("autoExtraEnabled", false)
        .put("autoExtraMaxQuestions", 0)
        .put(
            "rewardsSeconds",
            JSONObject().put("EASY", 300).put("MEDIUM", 240).put("HARD", 180),
        )
        .put(
            "penaltiesSeconds",
            JSONObject().put("EASY", 60).put("MEDIUM", 60).put("HARD", 60),
        )
        .put("items", JSONArray().put(item))

    @Test
    fun ttsResultAcceptsAStrictPublicMp3Url() {
        val url = "https://cdn.example.com/qb_tts/abc.mp3"
        val clip = QbClient.parseTtsResult(
            JSONObject()
                .put("part", "stem")
                .put("url", url)
                .put("generated", true),
            expectedPart = "stem",
        )
        assertEquals(url, clip.url)
        assertTrue(clip.generated)

        val uppercase = QbClient.parseTtsResult(
            JSONObject().put("part", "option0").put("url", url.uppercase()),
            expectedPart = "option0",
        )
        assertTrue(uppercase.url.endsWith(".MP3"))
    }

    @Test
    fun ttsResultRejectsPartMismatchAndUnsafeUrls() {
        assertThrows(IOException::class.java) {
            QbClient.parseTtsResult(
                JSONObject()
                    .put("part", "option0")
                    .put("url", "https://example.com/a.mp3"),
                expectedPart = "stem",
            )
        }
        val badUrls = listOf<Any?>(
            null,
            42,
            "",
            "http://example.com/a.mp3",
            "https://user:pass@example.com/a.mp3",
            "https://example.com/a.wav",
            "https://example.com/",
            "not-a-url",
            "https://example.com/" + "a".repeat(2048) + ".mp3",
        )
        badUrls.forEach { bad ->
            assertThrows(IOException::class.java) {
                QbClient.parseTtsResult(
                    JSONObject().put("part", "stem").put("url", bad),
                    expectedPart = "stem",
                )
            }
        }
    }

}
