package app.orchard.tv.quiz

import com.planyourtv.quiz.*
import android.util.Log
import com.planyourtv.policy.PolicyFlowTrace
import com.planyourtv.policy.PolicyRuntime
import com.planyourtv.policy.quiz.QUIZ_MAX_ITEMS
import com.planyourtv.policy.quiz.QUIZ_MAX_OPTION_CHARS
import com.planyourtv.policy.quiz.QUIZ_MAX_OPTIONS
import com.planyourtv.policy.quiz.QUIZ_MAX_PROMPT_CHARS
import com.planyourtv.policy.quiz.QUIZ_MAX_TIME_LIMIT_SEC
import com.planyourtv.policy.quiz.QUIZ_MIN_OPTIONS
import com.planyourtv.policy.quiz.QUIZ_MIN_TIME_LIMIT_SEC
import com.planyourtv.policy.quiz.QuizAnswerKind
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.policy.quiz.QuizPresentation
import com.planyourtv.policy.quiz.QuizSession
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * 云模式统一取题链路：主后端 `quiz-unlock/runs` + QB `quiz/runs` 的唯一电视客户端。
 *
 * 电视与手机 / QB 网页读取同一轮次、同一份题集：题集由 QB 在 `start` 时快照，
 * 判分 / 加练 / 结算全部由 QB 完成，电视只渲染与提交，不再自行选题、判分或计奖。
 *
 * 身份链（三段，全部一次到位，不缓存跨轮票据）：
 * 1. 设备凭证 → 主后端 `device-entry` 换一次性入口票；
 * 2. 入口票 → `quiz-unlock/sessions` 换受限会话；
 * 3. 受限会话 → `quiz-unlock/runs` 创建 / 续答轮次，拿 `qbTicket`；
 * 4. `qbTicket` → QB `auth/sessions` 换 `qbr_` 轮次令牌，之后所有 QB 调用带它。
 *
 * `qbTicket` 有效期只有 60 秒且一次性；令牌过期或 401 时用本轮留档的
 * [QuizSession.cloudRunRequest] 重新走 3+4（主后端对未结束轮次原样返回并补发新票），
 * 轮次 id 必须不变——变了说明原轮次已不可续答，显式按过期处理，绝不悄悄换一轮。
 */
object CloudRunClient {
    private const val TAG = "CloudRunClient"

    private const val MAIN_TIMEOUT_MS = 10_000
    private const val RUN_TIMEOUT_MS = 15_000
    private const val FINISH_TIMEOUT_MS = 40_000
    private const val TTS_TIMEOUT_MS = 20_000
    /** 令牌剩余不足 2 分钟就先换新，避免提交途中过期。 */
    private const val TOKEN_MARGIN_MS = 120_000L

    private val RUN_UID = Regex("^[A-Za-z0-9_-]{8,80}$")
    private val RUN_QUESTION_ID = Regex("^qb_([0-9]{1,4})_[0-9a-f]{16}$")
    private val DIFFICULTIES = setOf("easy", "medium", "hard")

    /** 电视只能作答选择类题型：创建轮次时冻结，QB 快照按此过滤。 */
    private val SUPPORTED_QUESTION_TYPES = listOf("SINGLE", "MULTIPLE")

    private const val OTHER_DEVICE_MESSAGE =
        "这一轮答题已经开始过了，请先完成那一轮再试"
    private const val MANUAL_ROUND_MESSAGE =
        "这一轮答题是在手动计时模式下开始的，请先在手机上完成那一轮再试"
    private const val RUN_STATUS_CREATED = "CREATED"
    private const val QB_STATUS_IN_PROGRESS = "IN_PROGRESS"
    private const val QB_STATUS_FINISHED = "FINISHED"
    private const val QB_STATUS_SETTLED = "SETTLED"

    /** 业务拒绝（人话可直接展示，不含服务器内部细节）。 */
    class RunRejectedException(val userMessage: String) : IOException(userMessage)

    /** 轮次已不可续答（票据换了另一轮 / 轮次记录缺失）：显式过期，绝不静默重开。 */
    class RunExpiredException(message: String) : IOException(message)

    /** 本轮 QB 令牌；[tokenExpiresAt] 是墙钟毫秒，跨进程重启仍然有效。 */
    data class Credential(
        val runUid: String,
        val token: String,
        val tokenExpiresAt: Long,
    )

    /** 一次成功创建/续答的轮次：留档 [requestJson] 供 401 后原样重放。 */
    data class OpenedRun(
        val runUid: String,
        val credential: Credential,
        val requestJson: JSONObject,
        val runExpiresAt: Long,
        val runStatus: String,
        val state: JSONObject,
    )

    data class CallResult(
        /** 已剥掉 `{code,message,result}` 外壳的业务数据。 */
        val result: JSONObject,
        val credential: Credential,
    )

    data class RunItems(
        val items: List<QuizItem>,
        /** 内部题 id -> 需要预下载的公共图形题地址。 */
        val imageUrls: Map<String, String>,
    )

    // ------------------------------------------------------------------
    // 开轮
    // ------------------------------------------------------------------

    /**
     * 为 [level] 创建（或续答）一轮。所有校验失败都以异常返回：
     * - [QbClient.QbException]：服务器业务拒绝，[QbClient.QbException.businessMessage] 可直接展示；
     * - [RunRejectedException]：电视侧判定的确定性拒绝（别的设备 / 手动计时轮次）；
     * - [RunExpiredException]：轮次身份不一致；
     * - [QbClient.QbContractException] / [IOException]：契约不符或网络失败。
     */
    fun open(
        plan: QuizCloudRoundPlan,
        level: QuizCloudLevel,
        deviceNo: String,
    ): OpenedRun {
        if (deviceNo.isBlank()) {
            throw RunRejectedException("这台电视还没有绑定到家庭，请先在 App 里绑定")
        }
        val request = buildRunRequest(plan, level, deviceNo)
        var allowCancelRetry = true
        while (true) {
            val run = createRun(request)
            val runUid = run.optString("runUid", "").trim()
            if (!RUN_UID.matches(runUid)) throw QbClient.QbContractException("run missing runUid")

            if (run.optBoolean("manualTiming", false)) {
                Log.w(TAG, "resumed run belongs to manual timing: $runUid")
                throw RunRejectedException(MANUAL_ROUND_MESSAGE)
            }
            val runDeviceNo = run.optJSONObject("device")
                ?.optString("deviceNo", "")?.trim().orEmpty()
            if (runDeviceNo.isEmpty() || runDeviceNo != deviceNo) {
                // 续答由主后端按 (familyId, memberId) 恢复，轮次可能落在别的设备：
                // 结算会把时长下发给那台设备，电视照答等于白答，显式拒绝。
                Log.w(TAG, "resumed run belongs to another device: $runUid")
                throw RunRejectedException(OTHER_DEVICE_MESSAGE)
            }

            val runStatus = run.optString("status", "").trim()
            // qbTicket 一次性：只兑换一次，start 直接复用这份凭证。
            val credential = credentialFrom(run, runUid)
            val state = startRun(credential, runUid)
            val qbStatus = state.optString("status", "").trim()
            val answeredCount = state.optInt("answeredCount", 0)

            // 已经完全答完、只差结算 / 已结算的轮次交给调用方走 finish；
            // 答到一半的轮次不能抢答，显式拒绝，不静默作废孩子的进度。
            if (qbStatus == QB_STATUS_IN_PROGRESS && answeredCount > 0) {
                Log.w(TAG, "resumed run already has answers: run=$runUid answered=$answeredCount")
                throw RunRejectedException(OTHER_DEVICE_MESSAGE)
            }

            // 主后端续答不比较来源 / 范围（2026-11-25 口径只认 cancel 重开），所以
            // 之前没答过就被中断的轮次可能属于另一个关卡：它与本次选择的关卡不一致时
            // 显式 cancel 后按本次请求重开一轮。有作答的轮次绝不 cancel（上面已拒绝）。
            val mismatched = runStatus == RUN_STATUS_CREATED &&
                qbStatus == QB_STATUS_IN_PROGRESS &&
                !resumedMatchesRequest(run, request)
            if (mismatched && allowCancelRetry) {
                Log.i(TAG, "resumed unstarted run does not match the selected level; cancelling: $runUid")
                PolicyFlowTrace.event("quiz.cloudrun.cancel_stale", "run" to runUid)
                cancelRun(runUid, request.optLong("learnerId", 0L))
                allowCancelRetry = false
                continue
            }

            val expiresAt = parseTimestamp(run.opt("expiresAt"))
            if (expiresAt <= 0L) throw QbClient.QbContractException("run missing expiresAt")
            PolicyFlowTrace.event(
                "quiz.cloudrun.open",
                "run" to runUid,
                "status" to runStatus,
                "qbStatus" to qbStatus,
                "questions" to state.optJSONArray("items")?.length().orZero(),
            )
            Log.i(
                TAG,
                "cloud run opened: run=$runUid status=$runStatus qb=$qbStatus " +
                    "adult=${run.optBoolean("adult", false)} " +
                    "source=${run.optString("source", "-")} " +
                    "sources=${run.optJSONArray("sources")} " +
                    "questions=${state.optJSONArray("items")?.length().orZero()} " +
                    "expiresAt=$expiresAt",
            )
            return OpenedRun(
                runUid = runUid,
                credential = credential,
                requestJson = request,
                runExpiresAt = expiresAt,
                runStatus = runStatus,
                state = state,
            )
        }
    }

    /**
     * 续答轮次与本次请求是否是同一关：来源集合、范围、题型快照都一致才算。
     * 题数不参与比较——免费家庭 / 当日剩余额度会让服务端合法截断题数。
     */
    private fun resumedMatchesRequest(run: JSONObject, request: JSONObject): Boolean {
        val runSources = stringSet(run.optJSONArray("sources"))
        if (runSources.isEmpty()) {
            run.optString("source", "").trim().takeIf { it.isNotEmpty() }
                ?.let { runSources += it.uppercase(Locale.ROOT) }
        }
        if (runSources != stringSet(request.optJSONArray("sources"))) return false
        val requestScope = request.optJSONObject("scope") ?: return true
        val runScope = run.optJSONObject("scope") ?: return false
        if (canonicalJson(runScope) != canonicalJson(requestScope)) return false
        // 旧轮次没有题型快照时主后端已按不兼容拒绝，这里只校验显式快照。
        val runTypes = run.optJSONObject("plan")?.optJSONArray("questionTypes") ?: return true
        return stringSet(runTypes) == SUPPORTED_QUESTION_TYPES.toSet()
    }

    private fun stringSet(array: JSONArray?): MutableSet<String> {
        if (array == null) return mutableSetOf()
        val values = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val value = array.optString(index, "").trim().uppercase(Locale.ROOT)
            if (value.isNotEmpty()) values += value
        }
        return values
    }

    /**
     * Key-order independent JSON comparison. Android's org.json has no `similar`,
     * and the echoed scope may reorder keys or widen whole numbers, so compare a
     * canonical form instead of raw strings.
     */
    private fun canonicalJson(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(prefix = "{", postfix = "}") { key ->
                JSONObject.quote(key) + ":" + canonicalJson(value.opt(key))
            }
        is JSONArray -> (0 until value.length()).joinToString(prefix = "[", postfix = "]") {
            canonicalJson(value.opt(it))
        }
        is Number -> value.toString()
        is Boolean -> value.toString()
        JSONObject.NULL, null -> "null"
        else -> JSONObject.quote(value.toString())
    }

    /**
     * 孩子主动退出本轮：取消服务端轮次，下次进入必须重新选关。
     *
     * 自动重开链路（[open]）只对从未作答的轮次调用 [cancelRun]；主动退出是
     * 用户明确放弃，答到一半的轮次也照常取消，服务端只拒绝已结算轮次。
     * 业务拒绝与网络失败都原样抛出：前者说明轮次已不可用，后者说明服务端
     * 状态未知，都不能假装已经作废。
     */
    fun cancelRound(session: QuizSession) {
        val runUid = session.cloudRunUid ?: throw RunExpiredException("cloud run is missing")
        val learnerId = session.cloudRunRequest?.optLong("learnerId", 0L) ?: 0L
        if (learnerId <= 0L) throw QbClient.QbContractException("run request has no learnerId")
        cancelRun(runUid, learnerId)
        PolicyFlowTrace.event("quiz.cloudrun.cancel_exit", "run" to runUid)
        Log.i(TAG, "cloud run cancelled on child exit: run=$runUid")
    }

    /** 取消一轮未结算轮次；调用方决定有作答的轮次是否允许取消。 */
    private fun cancelRun(runUid: String, learnerId: Long) {
        val entry = createDeviceEntry(learnerId)
        val sessionToken = createSession(entry.ticket)
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.mainApiBase()}/quiz-unlock/runs/$runUid/cancel",
                token = sessionToken,
                body = "{}",
                timeoutMs = RUN_TIMEOUT_MS,
            ),
            "quiz-unlock cancel",
        )
        val cancelled = result.optString("runUid", "").trim()
        if (cancelled != runUid) {
            throw QbClient.QbContractException("cancel returned another run")
        }
        Log.i(TAG, "cloud run cancelled: run=$runUid")
    }

    /**
     * 用留档的创建请求重新走「换票 → 换会话 → 续答」链，只接受同一轮次。
     * 轮次不同 = 原轮次已过期 / 被作废，显式过期。
     */
    fun reauthorize(session: QuizSession): Credential {
        val runUid = session.cloudRunUid ?: throw RunExpiredException("cloud run is missing")
        val request = session.cloudRunRequest ?: throw RunExpiredException("cloud run is missing")
        val run = createRun(request)
        val resumedUid = run.optString("runUid", "").trim()
        if (resumedUid != runUid || !RUN_UID.matches(resumedUid)) {
            Log.w(TAG, "reauthorize returned another run: expected=$runUid actual=$resumedUid")
            throw RunExpiredException("cloud run is no longer resumable")
        }
        if (run.optBoolean("manualTiming", false)) {
            throw RunExpiredException("cloud run is no longer resumable")
        }
        val credential = credentialFrom(run, runUid)
        Log.i(TAG, "cloud run reauthorized: run=$runUid")
        PolicyFlowTrace.event("quiz.cloudrun.reauth", "run" to runUid)
        return credential
    }

    // ------------------------------------------------------------------
    // 答题 / 加练 / 结算 / 语音
    // ------------------------------------------------------------------

    /**
     * 提交一题（题库按发布序号作答）。[choiceIndex] / [choiceIndexes] 是**发布序号**：
     * 电视的显示序号由 [QuizItem.optionOrder] 映射，绝不能再走索引平移。
     */
    fun answer(
        session: QuizSession,
        orderNo: Int,
        choiceIndex: Int?,
        choiceIndexes: List<Int>?,
        elapsedSec: Int,
    ): CallResult {
        val body = JSONObject().put("orderNo", orderNo).put("elapsedSec", elapsedSec)
        if (choiceIndexes != null) {
            body.put("choiceIndexes", JSONArray(choiceIndexes))
        } else if (choiceIndex != null) {
            body.put("choiceIndex", choiceIndex)
        }
        return call(session, "POST", "/answers", body, RUN_TIMEOUT_MS)
    }

    fun autoExtra(session: QuizSession): CallResult =
        call(session, "POST", "/auto-extra", JSONObject(), RUN_TIMEOUT_MS)

    fun finish(session: QuizSession, waiveMinUnlock: Boolean): CallResult {
        val body = JSONObject().put("waiveMinUnlock", waiveMinUnlock)
        return call(session, "POST", "/finish", body, FINISH_TIMEOUT_MS)
    }

    /**
     * 重新读取本轮全量状态：QB `start` 对 IN_PROGRESS / FINISHED / SETTLED 轮次
     * 幂等返回快照（含全部题目与已答记录），用于本地保存失败后按服务端重建会话。
     */
    fun state(session: QuizSession): CallResult =
        call(session, "POST", "/start", JSONObject(), RUN_TIMEOUT_MS)

    /** 取本轮某题的读题语音地址；[part] 是 QB 的发布口径（stem/optionN/answer/explanation）。 */
    fun ttsClip(session: QuizSession, orderNo: Int, part: String): QbClient.CloudTtsClip {
        val path = "/tts?orderNo=$orderNo&part=" + URLEncoder.encode(part, "UTF-8")
        val result = call(session, "GET", path, null, TTS_TIMEOUT_MS).result
        return QbClient.parseTtsResult(result, part)
    }

    /**
     * 结束一个在 [open] 时已处于 FINISHED / SETTLED 的轮次：按「不改门槛」重放
     * `finish`（QB 对两种终态都幂等），让上一次结算把结果落库并下发给设备。
     * 返回的业务数据与正常 [finish] 相同。
     */
    fun finishEnded(opened: OpenedRun): JSONObject = finishWith(
        runUid = opened.runUid,
        requestJson = opened.requestJson,
        credential = opened.credential,
        waiveMinUnlock = false,
    )

    // ------------------------------------------------------------------
    // 题集解析（唯一入口：开轮状态与加练追加共用）
    // ------------------------------------------------------------------

    /**
     * 把 QB `start` / `auto-extra` 的题集投影成电视题项。
     *
     * 题项**不带答案**（[QuizItem.answerKnown] = false）：对错只来自服务器判分。
     * 契约不符一律抛 [QbClient.QbContractException]，绝不丢题或猜答案。
     */
    fun parseItems(
        state: JSONObject,
        runUid: String,
        expectedStartOrderNo: Int,
    ): RunItems {
        val array = state.optJSONArray("items")
            ?: throw QbClient.QbContractException("run state missing items")
        if (array.length() == 0) throw QbClient.QbContractException("run has no questions")
        if (array.length() > QUIZ_MAX_ITEMS) {
            throw QbClient.QbContractException("run question count is out of range")
        }
        val imageUrls = linkedMapOf<String, String>()
        val items = (0 until array.length()).map { index ->
            val raw = array.optJSONObject(index)
                ?: throw QbClient.QbContractException("run item is not an object")
            val orderNo = raw.optInt("orderNo", 0)
            if (orderNo != expectedStartOrderNo + index) {
                throw QbClient.QbContractException("run item order is not sequential")
            }
            val item = parseItem(raw, runUid, orderNo)
            QbClient.parseImageUrl(raw)?.let { imageUrls[item.questionId] = it }
            item
        }
        // 取题链路排查：题数 / 首题题型 / 首题题干前缀（不含答案）。
        Log.i(
            TAG,
            "run items parsed: run=$runUid count=${items.size} " +
                "figures=${imageUrls.size} first=${items.first().prompt.take(30)}",
        )
        return RunItems(items = items, imageUrls = imageUrls)
    }

    private fun parseItem(raw: JSONObject, runUid: String, orderNo: Int): QuizItem {
        val type = raw.optString("questionType", "").trim().uppercase(Locale.ROOT)
        val answerKind = when (type) {
            "SINGLE" -> QuizAnswerKind.SINGLE
            "MULTIPLE" -> QuizAnswerKind.MULTIPLE
            else -> throw QbClient.QbContractException("run carries an unsupported question type")
        }
        val prompt = raw.optString("stem", "").trim()
        if (prompt.isEmpty() || prompt.length > QUIZ_MAX_PROMPT_CHARS) {
            throw QbClient.QbContractException("run question stem is out of range")
        }
        val optionsArray = raw.optJSONArray("options")
            ?: throw QbClient.QbContractException("run question options missing")
        if (optionsArray.length() !in QUIZ_MIN_OPTIONS..QUIZ_MAX_OPTIONS) {
            throw QbClient.QbContractException("run question option count is out of range")
        }
        val options = (0 until optionsArray.length()).map { index ->
            val text = optionsArray.optString(index, "").trim()
            if (text.isEmpty() || text.length > QUIZ_MAX_OPTION_CHARS) {
                throw QbClient.QbContractException("run question option is out of range")
            }
            text
        }
        if (options.map { it.lowercase(Locale.ROOT) }.toSet().size != options.size) {
            throw QbClient.QbContractException("run question options are duplicated")
        }
        val subject = raw.optString("subject", "").trim()
        if (subject.length > 32) throw QbClient.QbContractException("run question subject is too long")
        val difficulty = raw.optString("difficulty", "").trim().lowercase(Locale.ROOT)
        if (difficulty.isNotEmpty() && difficulty !in DIFFICULTIES) {
            throw QbClient.QbContractException("run question difficulty is invalid")
        }
        val source = raw.optString("source", "").trim()
        if (source.length > 32) throw QbClient.QbContractException("run question source is too long")
        val timeLimit = raw.optInt("timeLimitSec", 0)
        if (timeLimit !in QUIZ_MIN_TIME_LIMIT_SEC..QUIZ_MAX_TIME_LIMIT_SEC) {
            throw QbClient.QbContractException("run question time limit is out of range")
        }
        return QuizItem(
            questionId = questionId(runUid, orderNo),
            prompt = prompt,
            options = options,
            answerIndex = -1,
            explanation = "",
            subject = subject,
            difficulty = difficulty,
            timeLimitSec = timeLimit,
            recommendedTimeSec = timeLimit,
            sourceKind = source,
            answerIndices = emptyList(),
            answerKind = answerKind,
            presentation = QuizPresentation.CHOICE,
            answerKnown = false,
            serverJudged = true,
            hasListen = raw.optBoolean("hasListen", false),
        )
    }

    // ------------------------------------------------------------------
    // 内部：身份链
    // ------------------------------------------------------------------

    private fun buildRunRequest(
        plan: QuizCloudRoundPlan,
        level: QuizCloudLevel,
        deviceNo: String,
    ): JSONObject {
        val sources = level.sources.map { mapSource(it) }.distinct()
        if (sources.isEmpty()) {
            throw RunRejectedException(
                level.unavailableReason ?: "这个关卡暂时没有可用的题目，请换一关试试",
            )
        }
        val scope = level.runScope
            ?: throw RunRejectedException("题库服务未返回出题范围，请升级题库服务后再试")
        return JSONObject()
            .put("learnerId", plan.memberId)
            .put("deviceNo", deviceNo)
            .put("source", sources[0])
            .put("sources", JSONArray(sources))
            .put("scope", scope)
            .put("questionCount", level.questionCount)
            .put("questionTypes", JSONArray(SUPPORTED_QUESTION_TYPES))
    }

    /**
     * QB 关卡来源 → 主后端来源编码。QB 用 `BANK` 表示公共题库，主后端只认
     * `PUBLIC`；其余代码两端一致。未知代码原样上交，由主后端显式拒绝。
     */
    private fun mapSource(raw: String): String = when {
        raw.isBlank() -> "PUBLIC"
        raw.equals("BANK", ignoreCase = true) -> "PUBLIC"
        else -> raw.trim().uppercase(Locale.ROOT)
    }

    private fun createRun(request: JSONObject): JSONObject {
        val entry = createDeviceEntry(request.optLong("learnerId", 0L))
        val sessionToken = createSession(entry.ticket)
        Log.i(
            TAG,
            "run request: learner=${request.optLong("learnerId", 0L)} " +
                "device=${request.optString("deviceNo", "-")} " +
                "source=${request.optString("source", "-")} " +
                "sources=${request.optJSONArray("sources")} " +
                "questionCount=${request.optInt("questionCount", 0)} " +
                "questionTypes=${request.optJSONArray("questionTypes")} " +
                "scope=${request.optJSONObject("scope")}",
        )
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.mainApiBase()}/quiz-unlock/runs",
                token = sessionToken,
                body = request.toString(),
                timeoutMs = RUN_TIMEOUT_MS,
            ),
            "quiz-unlock runs",
        )
        // 取题链路排查：主后端实际给出的轮次 / 来源 / 范围 / 题数。票据只记存在性。
        Log.i(
            TAG,
            "run response: run=${result.optString("runUid", "-")} " +
                "status=${result.optString("status", "-")} " +
                "adult=${result.optBoolean("adult", false)} " +
                "manualTiming=${result.optBoolean("manualTiming", false)} " +
                "source=${result.optString("source", "-")} " +
                "sources=${result.optJSONArray("sources")} " +
                "device=${result.optJSONObject("device")?.optString("deviceNo", "-")} " +
                "planQuestionCount=${result.optJSONObject("plan")?.optInt("questionCount", 0)} " +
                "planGrade=${result.optJSONObject("plan")?.optString("grade", "-")} " +
                "scope=${result.optJSONObject("scope")} " +
                "qbTicket=${if (result.optString("qbTicket", "").isBlank()) "missing" else "ok"}",
        )
        return result
    }

    private data class DeviceEntry(
        val ticket: String,
        val learnerId: Long,
        val familyId: Long,
    )

    private fun createDeviceEntry(learnerId: Long): DeviceEntry {
        val deviceToken = PolicyRuntime.deviceToken()
        if (deviceToken.isBlank()) throw IOException("device credential missing")
        if (learnerId <= 0L) throw QbClient.QbContractException("run request has no learnerId")
        val body = JSONObject().put("learnerId", learnerId).put("service", "quiz")
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.mainApiBase()}/quiz-unlock/device-entry",
                token = deviceToken,
                body = body.toString(),
                timeoutMs = MAIN_TIMEOUT_MS,
            ),
            "quiz-unlock device-entry",
        )
        val ticket = result.optString("ticket", "").trim()
        if (ticket.isEmpty()) throw QbClient.QbContractException("device entry ticket is empty")
        val entryLearnerId = result.optLong("learnerId", 0L)
        // 成人（大果农）同样允许：主后端 device-entry 只对练字拒绝非孩子，答题走 ADULT 题库。
        val isChild = result.optBoolean("isChild", false)
        if (entryLearnerId != learnerId) {
            throw QbClient.QbContractException("device entry learner mismatch")
        }
        val familyId = result.optLong("familyId", 0L)
        if (familyId <= 0L) throw QbClient.QbContractException("device entry family is missing")
        // 取题链路排查：身份链第一步实际拿到的成员身份。票据只记长度，不记内容。
        Log.i(
            TAG,
            "device entry: requested=$learnerId learner=$entryLearnerId isChild=$isChild " +
                "name=${result.optString("learnerName", "-")} family=$familyId " +
                "ticketLength=${ticket.length}",
        )
        return DeviceEntry(ticket, entryLearnerId, familyId)
    }

    private fun createSession(entryTicket: String): String {
        val body = JSONObject().put("ticket", entryTicket)
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.mainApiBase()}/quiz-unlock/sessions",
                token = null,
                body = body.toString(),
                timeoutMs = MAIN_TIMEOUT_MS,
            ),
            "quiz-unlock sessions",
        )
        val token = result.optString("token", "").trim()
        if (token.isEmpty()) throw QbClient.QbContractException("quiz session token is empty")
        if (result.optLong("expiresIn", 0L) <= 0L) {
            throw QbClient.QbContractException("quiz session ttl is invalid")
        }
        Log.i(TAG, "quiz session: ttl=${result.optLong("expiresIn", 0L)}s length=${token.length}")
        return token
    }

    /** 主后端 runResponse → 一次性 `qbTicket` → QB `qbr_` 令牌。 */
    private fun credentialFrom(run: JSONObject, runUid: String): Credential {
        val ticket = run.optString("qbTicket", "").trim()
        if (ticket.isEmpty()) throw QbClient.QbContractException("run has no qb ticket")
        if (run.optInt("ticketExpiresIn", 0) <= 0) {
            throw QbClient.QbContractException("run ticket ttl is invalid")
        }
        val body = JSONObject().put("ticket", ticket)
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.qbBase}/api/v1/auth/sessions",
                token = null,
                body = body.toString(),
                timeoutMs = MAIN_TIMEOUT_MS,
            ),
            "qb auth session",
        )
        val token = result.optString("token", "").trim()
        if (token.isEmpty()) throw QbClient.QbContractException("qb run token is empty")
        val scope = result.optString("scope", "").trim()
        if (scope.isNotEmpty() && scope != "QUIZ_RUN") {
            throw QbClient.QbContractException("qb run token scope is invalid")
        }
        val boundRun = result.optString("runUid", "").trim()
        if (boundRun != runUid) {
            throw QbClient.QbContractException("qb run token belongs to another run")
        }
        val expiresIn = result.optLong("expiresIn", 0L)
        if (expiresIn <= 0L) throw QbClient.QbContractException("qb run token ttl is invalid")
        Log.i(
            TAG,
            "qb auth: run=$runUid scope=${scope.ifEmpty { "QUIZ_RUN" }} " +
                "expiresIn=${expiresIn}s tokenLength=${token.length}",
        )
        return Credential(
            runUid = runUid,
            token = token,
            tokenExpiresAt = System.currentTimeMillis() + expiresIn * 1_000L,
        )
    }

    private fun startRun(credential: Credential, runUid: String): JSONObject {
        val result = requireResult(
            CloudRunHttp.post(
                url = "${QbClient.qbBase}/api/v1/quiz/runs/$runUid/start",
                token = credential.token,
                body = "{}",
                timeoutMs = RUN_TIMEOUT_MS,
            ),
            "qb run start",
        )
        val stateRunUid = result.optString("runUid", "").trim()
        if (stateRunUid != runUid) {
            throw QbClient.QbContractException("qb run start returned another run")
        }
        val status = result.optString("status", "").trim()
        if (status !in QB_RUN_STATUSES) {
            throw QbClient.QbContractException("qb run status is invalid")
        }
        val items = result.optJSONArray("items")
        // 取题链路排查：QB 快照实际返回的题集摘要（序号 / 题型 / 科目 / 难度 / 限时）。
        Log.i(
            TAG,
            "qb start: run=$runUid status=$status " +
                "answered=${result.optInt("answeredCount", 0)} " +
                "items=${items?.length() ?: 0} detail=${describeItems(items)}",
        )
        return result
    }

    /** 题集摘要，最多 10 题；只记元数据，不记选项与答案。 */
    private fun describeItems(items: JSONArray?): String {
        if (items == null) return "missing"
        val head = (0 until minOf(items.length(), 10)).joinToString(",") { index ->
            val raw = items.optJSONObject(index)
            if (raw == null) {
                "#$index=bad"
            } else {
                "#${raw.optInt("orderNo", 0)}/${raw.optString("questionType", "-")}/" +
                    "${raw.optString("subject", "-")}/${raw.optString("difficulty", "-")}/" +
                    "limit=${raw.optInt("timeLimitSec", 0)}s" +
                    if (raw.optBoolean("hasListen", false)) "/listen" else ""
            }
        }
        return if (items.length() > 10) "$head,…+${items.length() - 10}" else head
    }

    // ------------------------------------------------------------------
    // 内部：令牌自动续期
    // ------------------------------------------------------------------

    private fun call(
        session: QuizSession,
        method: String,
        path: String,
        body: JSONObject?,
        timeoutMs: Int,
    ): CallResult {
        var credential = credentialOf(session)
        if (credential.tokenExpiresAt - TOKEN_MARGIN_MS <= System.currentTimeMillis()) {
            credential = reauthorize(session)
        }
        val url = "${QbClient.qbBase}/api/v1/quiz/runs/${credential.runUid}$path"
        val text = body?.toString()
        return try {
            CallResult(
                requireResult(
                    CloudRunHttp.request(method, url, credential.token, text, timeoutMs),
                    "qb run $path",
                ),
                credential,
            )
        } catch (error: QbClient.QbException) {
            if (!isAuthFailure(error)) throw error
            // 令牌过期（30 分钟或 QB 重启）：原样重放本轮创建请求后重试一次。
            Log.w(TAG, "cloud run token rejected; reauthorizing run=${credential.runUid}")
            val fresh = reauthorize(session)
            CallResult(
                requireResult(
                    CloudRunHttp.request(method, url, fresh.token, text, timeoutMs),
                    "qb run $path",
                ),
                fresh,
            )
        }
    }

    /** [finishEnded] 专用：无会话（还没落库）时结束已终态轮次，只允许同一轮次。 */
    private fun finishWith(
        runUid: String,
        requestJson: JSONObject,
        credential: Credential,
        waiveMinUnlock: Boolean,
    ): JSONObject {
        val body = JSONObject().put("waiveMinUnlock", waiveMinUnlock)
        val url = "${QbClient.qbBase}/api/v1/quiz/runs/$runUid/finish"
        val text = body.toString()
        return try {
            requireResult(
                CloudRunHttp.request("POST", url, credential.token, text, FINISH_TIMEOUT_MS),
                "qb run finish",
            )
        } catch (error: QbClient.QbException) {
            if (!isAuthFailure(error)) throw error
            Log.w(TAG, "cloud run token rejected during finish; reauthorizing run=$runUid")
            val run = createRun(requestJson)
            val resumedUid = run.optString("runUid", "").trim()
            if (resumedUid != runUid) throw RunExpiredException("cloud run is no longer resumable")
            val fresh = credentialFrom(run, runUid)
            requireResult(
                CloudRunHttp.request("POST", url, fresh.token, text, FINISH_TIMEOUT_MS),
                "qb run finish",
            )
        }
    }

    private fun credentialOf(session: QuizSession): Credential {
        val runUid = session.cloudRunUid ?: throw RunExpiredException("cloud run is missing")
        if (!RUN_UID.matches(runUid)) throw RunExpiredException("cloud run id is invalid")
        val token = session.cloudRunToken
        if (token.isNullOrEmpty()) throw RunExpiredException("cloud run token is missing")
        if (session.cloudRunTokenExpiresAt <= 0L) {
            throw RunExpiredException("cloud run token expiry is missing")
        }
        return Credential(runUid, token, session.cloudRunTokenExpiresAt)
    }

    internal fun isAuthFailure(error: QbClient.QbException): Boolean =
        error.httpCode == 401 || error.apiCode == 401

    // ------------------------------------------------------------------
    // 内部：题 id
    // ------------------------------------------------------------------

    /**
     * 电视内部题 id：`qb_<orderNo>_<sha256(runUid:orderNo) 前 16 位>`。
     * 前缀固定 `qb_`（语音层据此识别云端题），并满足会话校验的题 id 规则。
     */
    fun questionId(runUid: String, orderNo: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$runUid:$orderNo".toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "qb_${orderNo}_$hex"
    }

    fun orderNoOf(questionId: String): Int? =
        RUN_QUESTION_ID.matchEntire(questionId)?.groupValues?.get(1)?.toIntOrNull()

    private val QB_RUN_STATUSES = setOf("IN_PROGRESS", "FINISHED", "SETTLED")

    private fun Int?.orZero(): Int = this ?: 0
}

/** 主后端返回体 `ApiResponse` 的 `result`；缺失即契约失败。 */
private fun requireResult(json: JSONObject, label: String): JSONObject =
    json.optJSONObject("result")
        ?: throw QbClient.QbContractException("$label response missing result")

/**
 * 主后端把 `java.util.Date` 序列化成 ISO-8601 字符串（`write-dates-as-timestamps: false`），
 * 但旧接口 / QB 有的字段是毫秒数，两种都接受；解析不了显式返回 0 由调用方拒绝。
 */
private fun parseTimestamp(raw: Any?): Long = when (raw) {
    is Number -> raw.toLong()
    is String -> {
        val text = raw.trim()
        if (text.isEmpty()) {
            0L
        } else {
            runCatching {
                java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli()
            }.getOrElse {
                runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrDefault(0L)
            }
        }
    }
    else -> 0L
}

/**
 * 主后端 / QB 的裸 HTTP。业务拒绝（HTTP 200 + 非 200 code）与 HTTP 错误都抛
 * [QbClient.QbException]，`message` 原样保留供 UI 展示。
 */
private object CloudRunHttp {
    fun post(
        url: String,
        token: String?,
        body: String,
        timeoutMs: Int,
    ): JSONObject = request("POST", url, token, body, timeoutMs)

    fun request(
        method: String,
        url: String,
        token: String?,
        body: String?,
        timeoutMs: Int,
    ): JSONObject = QbClient.requestRaw(method, url, token, body, timeoutMs)
}