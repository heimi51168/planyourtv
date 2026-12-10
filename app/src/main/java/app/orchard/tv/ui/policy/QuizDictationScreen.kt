package app.orchard.tv.ui.policy

import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orchard.tv.ProductTraits
import app.orchard.tv.R
import app.orchard.tv.quiz.DictationDraft
import app.orchard.tv.quiz.QuizChallenge
import app.orchard.tv.quiz.QuizSpeechPlayer
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.phoneIsTablet
import app.orchard.tv.ui.phoneIsWide
import app.orchard.tv.ui.phoneShortLandscape
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import com.planyourtv.policy.quiz.DictationToken
import com.planyourtv.policy.quiz.QuizDictationText
import com.planyourtv.policy.quiz.QuizItem
import com.planyourtv.quiz.QuizDictationSettings
import com.planyourtv.quiz.QuizSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The page's own answer states; audio loading and failure live in the audio control. */
private enum class DictationPhase {
    ANSWERING,
    SUBMITTING,
    /** The answer is committed; the runtime replaces this page with feedback. */
    DONE,
}

/**
 * The shared phone/TV English dictation question. The page never shows the word
 * it asks for: the child hears the teacher reading, sees the phonetic and the
 * meaning, and spells the word into per-letter slots. Input comes from the
 * page's own QWERTY keyboard (the remote drives it on TV) and from a physical
 * keyboard; no system IME is ever attached, because a Compose text field would
 * cover half the page. A TV child who hides the on-screen keyboard gets the
 * physical-keyboard layout and keeps that choice per child: Enter submits a
 * typed answer in either state, Space jumps to the next word, and the confirm
 * button stays in the bottom action row beside restore/clear. The remote
 * focus follows the answer's intent: on replay while nothing is typed (one OK
 * press re-hears the word), on the confirm button as soon as the first letter
 * lands (finishing with OK or Enter needs no navigation), and back on replay
 * once every letter is erased. Typing itself needs no focus.
 *
 * On TV the answer is one line and auto-sized: the word/phrase data contract
 * keeps the text short, so it can be much larger than the rest of the page and
 * grow to the measured width of the panel. It never wraps and never splits a
 * word; the keyboard-hidden layout is the largest because the whole width and
 * height above the action row belong to the answer. Phone keeps the wrapping
 * FlowRow of fixed 22sp slots.
 *
 * The answer is graded by [QuizChallenge.answerDictation] with only the typed
 * letters; fixed punctuation and the spaces between words are decoration the
 * child cannot edit. A timeout submits whatever is typed and is always wrong,
 * exactly like every other question kind. Audio is required to hear the word,
 * so a failed load stays visible and retryable instead of being hidden; it
 * never submits on its own, but the countdown keeps running until the child
 * retries or the answer is committed.
 *
 * A unified QB round uses this same page: its pack carries the spelling
 * (`dictation.answerText`), so the slots, local grading and feedback are
 * identical to the local bank. Only the prompt clip differs — [cloudAudio]
 * plays the run's own teacher recording instead of local synthesis.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuizDictationQuestionPage(
    item: QuizItem,
    questionNumber: Int,
    total: Int,
    deadlineAt: Long,
    rewardSeconds: Int,
    penaltySeconds: Int?,
    cloudAudio: Boolean = false,
    onExit: () -> Unit,
) {
    val spec = item.dictation
    if (spec == null || !item.answerKnown) {
        // The session boundary rejects a dictation item without its spec, and a
        // unified QB pack must carry the spelling now that grading is local.
        // Reaching this is a corrupt record: say so instead of inventing a word.
        QuizDictationBrokenPage(onExit)
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(item.questionId) { mutableStateOf(DictationDraft(item.prompt)) }
    // Per-word phonetic hints under the letter slots. The words are fixed for
    // the question, and a word without data shows nothing.
    val wordHints = remember(item.questionId) {
        QuizDictationText.wordHints(draft.words, spec.phonetic, spec.wordPhonetics)
    }
    var phase by remember(item.questionId) { mutableStateOf(DictationPhase.ANSWERING) }
    var remaining by remember(item.questionId, deadlineAt) {
        mutableLongStateOf(QuizChallenge.remainingSeconds())
    }
    var statusError by remember(item.questionId) { mutableStateOf<Int?>(null) }
    // The corner replay button speaks through the shared quiz player, the
    // same control every other kind puts in that corner. A failed load turns
    // its icon orange and the status line says why.
    val speaking by QuizSpeechPlayer.speaking.collectAsState()
    var speechFailed by remember(item.questionId) { mutableStateOf(false) }
    var speechStarted by remember(item.questionId) { mutableStateOf(false) }
    // A TV child who hides the page keyboard answers with a physical one:
    // remember that per child, so every later question and restart keeps the
    // physical-keyboard layout. Phone always opens with its keyboard.
    var keyboardVisible by remember(item.questionId) {
        mutableStateOf(ProductTraits.isPhone || !QuizDictationSettings.keyboardHidden())
    }
    val rootFocus = remember { FocusRequester() }
    val firstKeyFocus = remember { FocusRequester() }
    val showKeyboardFocus = remember { FocusRequester() }
    val replayFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val exitFocus = remember { FocusRequester() }
    // The answer line is a focus target of its own on TV: Left/Right move the
    // caret there so a middle letter can be corrected without retyping the
    // tail. Touch screens park the caret by tapping a slot instead.
    val answerFocus = remember { FocusRequester() }
    var answerFocused by remember(item.questionId) { mutableStateOf(false) }

    fun setKeyboardVisible(visible: Boolean) {
        keyboardVisible = visible
        if (!ProductTraits.isPhone) QuizDictationSettings.setKeyboardHidden(!visible)
    }

    /**
     * Plays the question's English clip: the run's own teacher recording on a
     * unified QB round, the synthetic reading otherwise.
     */
    fun playPromptAudio(manual: Boolean = false) {
        speechFailed = false
        if (cloudAudio) {
            QuizSpeechPlayer.speakDictationPromptCloud(context, item, manual) {
                speechFailed = true
            }
        } else {
            QuizSpeechPlayer.speakDictationPrompt(context, item.prompt, manual) {
                speechFailed = true
            }
        }
    }

    /**
     * The corner replay keeps the shared speech switch every quiz page uses:
     * a stop silences later pages, a replay restores automatic reading. The
     * replay itself is manual, so it sounds even while automatic reading is
     * off; the entry effect stays silent in that state (2026-12-10 user rule).
     */
    fun togglePromptAudio() {
        if (speaking) {
            QuizSpeechPlayer.stop()
            QuizSessionStore.setSpeechAutoRead(false)
        } else {
            QuizSessionStore.setSpeechAutoRead(true)
            playPromptAudio(manual = true)
        }
    }

    fun hasInput(): Boolean = draft.hasInput()

    fun type(letter: Char) {
        if (phase != DictationPhase.ANSWERING) return
        draft = draft.typeLetter(letter)
    }

    fun backspace() {
        if (phase != DictationPhase.ANSWERING) return
        draft = draft.backspace()
    }

    fun jumpToNextWord() {
        if (phase != DictationPhase.ANSWERING) return
        draft = draft.jumpToNextWord()
    }

    fun clear() {
        if (phase != DictationPhase.ANSWERING) return
        draft = draft.clear()
    }

    fun submit(timedOut: Boolean) {
        if (phase != DictationPhase.ANSWERING) return
        val text = draft.answer()
        // An empty normal submit stays on the page; a timeout with nothing
        // typed is still committed, because running out of time is an answer.
        if (!timedOut && text.isEmpty()) return
        phase = DictationPhase.SUBMITTING
        statusError = null
        QuizSpeechPlayer.stop()
        // The verdict is deterministic from the known spelling, so its cue plays
        // before storage, exactly like every other locally judged question.
        announceAnswer(
            correct = !timedOut && QuizDictationText.isMatch(item.prompt, text),
            timedOut = timedOut,
        )
        scope.launch {
            val outcome = withContext(Dispatchers.Default) {
                QuizChallenge.answerDictation(
                    textAnswer = text,
                    timedOut = timedOut,
                    answeredAt = System.currentTimeMillis(),
                )
            }
            when (outcome) {
                is QuizChallenge.AnswerOutcome.Answered -> {
                    phase = DictationPhase.DONE
                }
                is QuizChallenge.AnswerOutcome.Failed -> {
                    phase = DictationPhase.ANSWERING
                    statusError = R.string.policy_quiz_error
                }
            }
        }
    }

    fun leave() {
        if (phase == DictationPhase.SUBMITTING) return
        QuizSpeechPlayer.stop()
        onExit()
    }

    fun handlePhysicalKey(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        // Enter carries two intents. With letters typed it confirms the answer
        // in either layout. With nothing typed the physical-keyboard layout
        // hands it to the focused control instead: right after hiding the
        // keyboard that is the replay button, so one press re-hears the word,
        // and confirming an empty answer was never possible anyway. The
        // on-screen keyboard layout keeps consuming it, so it never types a
        // letter on whatever key happens to be focused.
        val enterIsSubmit = when (native.keyCode) {
            NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER ->
                keyboardVisible || hasInput()
            else -> true
        }
        // Key-up is consumed for keys the page acted on at key-down, so a
        // hardware Enter never falls through to a focused button's own click.
        if (event.type == KeyEventType.KeyUp) {
            return isDictationPhysicalKey(native) && enterIsSubmit
        }
        if (event.type != KeyEventType.KeyDown) return false
        when (native.keyCode) {
            NativeKeyEvent.KEYCODE_DEL -> backspace()
            // Same word jump as the on-screen space key; a no-op for a
            // single-word prompt.
            NativeKeyEvent.KEYCODE_SPACE -> if (native.repeatCount == 0) jumpToNextWord()
            NativeKeyEvent.KEYCODE_ENTER,
            NativeKeyEvent.KEYCODE_NUMPAD_ENTER,
            -> {
                if (!enterIsSubmit) return false
                if (native.repeatCount == 0) submit(timedOut = false)
            }
            NativeKeyEvent.KEYCODE_ESCAPE -> if (native.repeatCount == 0) leave()
            else -> {
                val letter = physicalLetter(native) ?: return false
                if (native.repeatCount == 0) type(letter)
            }
        }
        return true
    }

    /**
     * TV remote while the answer line holds focus: Left/Right move the caret,
     * so any slot can be corrected in place; Up returns to the replay control
     * and Down returns to the keyboard (or the page row while it is hidden).
     */
    fun handleAnswerKey(event: KeyEvent): Boolean {
        if (phase != DictationPhase.ANSWERING) return false
        val code = event.nativeKeyEvent.keyCode
        if (code != NativeKeyEvent.KEYCODE_DPAD_LEFT &&
            code != NativeKeyEvent.KEYCODE_DPAD_RIGHT &&
            code != NativeKeyEvent.KEYCODE_DPAD_UP &&
            code != NativeKeyEvent.KEYCODE_DPAD_DOWN
        ) {
            return false
        }
        // Consume the matching key-up too, so the default focus search never
        // double-moves after a handled key-down.
        if (event.type != KeyEventType.KeyDown) return true
        if (event.nativeKeyEvent.repeatCount > 0) return true
        when (code) {
            NativeKeyEvent.KEYCODE_DPAD_LEFT -> draft = draft.moveCursor(-1)
            NativeKeyEvent.KEYCODE_DPAD_RIGHT -> draft = draft.moveCursor(1)
            NativeKeyEvent.KEYCODE_DPAD_UP -> runCatching { replayFocus.requestFocus() }
            NativeKeyEvent.KEYCODE_DPAD_DOWN -> runCatching {
                (if (keyboardVisible) firstKeyFocus else showKeyboardFocus).requestFocus()
            }
        }
        return true
    }

    BackHandler { leave() }
    DisposableEffect(item.questionId) {
        onDispose { QuizSpeechPlayer.stop() }
    }

    LaunchedEffect(item.questionId, deadlineAt) {
        remaining = QuizChallenge.remainingSeconds()
        while (isActive) {
            val left = QuizChallenge.remainingSeconds()
            remaining = left
            if (left <= 0L) {
                if (phase == DictationPhase.ANSWERING) submit(timedOut = true)
                break
            }
            delay(1_000)
        }
    }
    // Hardware keys need a focused node in the composition; the root preview
    // then sees every key before any focused key button does. A TV has no
    // pointer, and the remote focus follows the answer's intent so no
    // navigation is wasted: the first letter typed (with the on-screen
    // keyboard hidden) parks it on the confirm button, every letter erased
    // parks it back on replay, and a fresh question starts on replay — one OK
    // press hears the word, one more after typing confirms. The on-screen
    // keyboard layout always starts on the first letter, and the phase is a
    // key so a failed submit that leaves this page up restores the focus
    // instead of stranding the physical keyboard.
    // The word is heard once when the question appears, like before the
    // control moved to the corner: the child cannot answer without it, and a
    // later replay comes from that button. Automatic playback follows the
    // shared remembered switch exactly like the choice page: once the child
    // stops the reading, later questions stay silent until the corner control
    // is tapped again (2026-12-10 user rule).
    LaunchedEffect(item.questionId) {
        if (!speechStarted) {
            speechStarted = true
            playPromptAudio()
        }
    }
    LaunchedEffect(item.questionId) {
        if (!ProductTraits.isPhone) return@LaunchedEffect
        withFrameNanos { }
        runCatching { rootFocus.requestFocus() }
    }
    // The visible keyboard parks on its first letter when it appears. It is
    // deliberately not keyed on the draft: typing on the on-screen keys must
    // leave the focus on the key the child is pressing, not yank it back to q
    // after the first letter. Once every letter slot is filled, the answer
    // cannot take more typing, so the remote parks on Confirm and one OK
    // press submits without a trip through the keyboard.
    LaunchedEffect(item.questionId, keyboardVisible, phase) {
        if (ProductTraits.isPhone || !keyboardVisible) return@LaunchedEffect
        withFrameNanos { }
        runCatching { firstKeyFocus.requestFocus() }
    }
    LaunchedEffect(item.questionId, keyboardVisible, phase, draft.isComplete()) {
        if (ProductTraits.isPhone || !keyboardVisible) return@LaunchedEffect
        if (phase != DictationPhase.ANSWERING || !draft.isComplete()) return@LaunchedEffect
        // Only a caret parked past the last slot means the child just finished
        // typing through the word; completing the set while correcting a
        // middle slot must not pull focus off the answer line.
        if (draft.cursor != draft.letterCount) return@LaunchedEffect
        withFrameNanos { }
        runCatching { submitFocus.requestFocus() }
    }
    LaunchedEffect(item.questionId, keyboardVisible, phase, hasInput()) {
        if (ProductTraits.isPhone || keyboardVisible) return@LaunchedEffect
        withFrameNanos { }
        runCatching {
            if (hasInput()) submitFocus.requestFocus() else replayFocus.requestFocus()
        }
    }

    val keyboard: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        DictationKeyboard(
            compact = compact,
            enabled = phase == DictationPhase.ANSWERING,
            multiWord = draft.words.count { word ->
                word.tokens.any { it is DictationToken.Letter }
            } > 1,
            onLetter = ::type,
            onBackspace = ::backspace,
            onWordJump = ::jumpToNextWord,
            onClear = ::clear,
            onHide = { setKeyboardVisible(false) },
            modifier = modifier,
            firstKeyFocus = if (ProductTraits.isPhone) null else firstKeyFocus,
            // Up from the top letter row reaches the answer line above the
            // keyboard, where Left/Right move the caret; Up again reaches the
            // replay control. The grid itself only owns its row moves.
            upFocus = if (ProductTraits.isPhone) null else answerFocus,
        )
    }
    val activeSlot = if (phase == DictationPhase.ANSWERING) draft.cursor else -1
    // A short landscape window has no room for the prompt, the slots and the
    // keyboard stacked; a phone in short landscape splits the slots and the
    // keyboard side by side instead. Portrait and tall windows keep the
    // vertical flow. A TV is always wide, but it has the room underneath the
    // answer line, so its keyboard spans the full width below the slots.
    val wide = !ProductTraits.isPhone || phoneShortLandscape()
    // The TV's measured one-line answer suits any window wide enough for it:
    // a tablet gets it with the keyboard up or down, and a short landscape
    // phone gets it once the side keyboard is gone. The tablet keeps it in
    // portrait too — the FlowRow's fixed 22sp letters and 24dp cells read as
    // tiny input boxes on a 720dp-wide pad panel, while the measured line
    // scales the slots to the width the pad actually has. Beside the 360dp
    // phone keyboard the answer column is only ~383dp, where a long phrase
    // would shrink below the wrapping slots, so that state keeps the FlowRow.
    val tvAnswerLine = !ProductTraits.isPhone ||
        phoneIsTablet() ||
        (phoneIsWide() && (!phoneShortLandscape() || !keyboardVisible))
    // A TV child who hid the on-screen keyboard is answering with a physical
    // keyboard: the page becomes one centered column and the answer keeps the
    // widest, largest line the page can give it. Restore/clear/confirm stay in
    // the bottom row (exit lives beside the progress line). Enter still submits
    // a typed answer from any focused node; with nothing typed it reaches that
    // node instead.
    val physicalKeyboardLayout = wide && !ProductTraits.isPhone && !keyboardVisible

    Column(
        modifier = Modifier
            .fillMaxSize()
            // A full-screen focusable TV root would swallow D-pad searches.
            // The root still previews physical keys from any focused key.
            .then(
                if (ProductTraits.isPhone) {
                    Modifier.focusRequester(rootFocus).focusable()
                } else {
                    Modifier
                },
            )
            .onPreviewKeyEvent { event -> handlePhysicalKey(event) }
            .padding(horizontal = 32.dp, vertical = 16.dp),
    ) {
        QuizHeaderBar(
            questionNumber = questionNumber,
            total = total,
            remaining = remaining,
            hint = when {
                penaltySeconds == null -> stringResource(
                    R.string.policy_quiz_points_hint_duration,
                    durationText(rewardSeconds),
                )
                penaltySeconds > 0 -> stringResource(
                    R.string.policy_quiz_scored_hint_duration,
                    durationText(rewardSeconds),
                    durationText(penaltySeconds),
                )
                else -> stringResource(
                    R.string.policy_quiz_scored_hint_no_penalty_duration,
                    durationText(rewardSeconds),
                )
            },
            exitEnabled = phase != DictationPhase.SUBMITTING,
            onExit = ::leave,
            exitFocusRequester = if (ProductTraits.isPhone) null else exitFocus,
            exitOnKey = if (ProductTraits.isPhone) {
                null
            } else {
                linearDpadFocus(next = replayFocus)
            },
        )
        Spacer(Modifier.height(8.dp))

        val titleRow: @Composable () -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    stringResource(R.string.policy_quiz_dictation_title),
                    style = Type.Headline.copy(
                        color = Palette.Orange,
                        fontSize = if (ProductTraits.isPhone) 15.sp else 20.sp,
                    ),
                )
                Spacer(Modifier.width(10.dp))
                BasicText(
                    stringResource(R.string.policy_quiz_dictation_hint),
                    style = Type.Caption.copy(
                        color = Palette.SecondaryLabel,
                        fontSize = if (ProductTraits.isPhone) 11.sp else 14.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                // The replay lives in the same corner as every other quiz
                // kind's read control, on phone, tablet and TV alike.
                QuizSpeechButton(
                    speaking = speaking,
                    enabled = phase != DictationPhase.SUBMITTING,
                    focusRequester = if (ProductTraits.isPhone) null else replayFocus,
                    previousFocus = null,
                    // Down/Right parks on the answer line. Left/Right move
                    // the caret there; Down again reaches the keyboard (or
                    // the page row while it is hidden), so the replay is not
                    // a dead end and the on-screen keyboard stays reachable.
                    nextFocus = if (ProductTraits.isPhone) null else answerFocus,
                    upFocus = if (ProductTraits.isPhone) null else exitFocus,
                    compact = ProductTraits.isPhone,
                    failed = speechFailed,
                    onClick = ::togglePromptAudio,
                )
            }
        }

        val titleBlock: @Composable () -> Unit = {
            titleRow()
            // The phonetic is not shown up here any more: every word carries
            // its own hint under the answer line. The replay control moved to
            // the title row's right corner, so the strip keeps only the
            // meaning and disappears when there is none.
            if (spec.meaning.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Palette.Fill)
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BasicText(
                        stringResource(R.string.policy_quiz_dictation_meaning_label) +
                            "  " + spec.meaning,
                        style = Type.Callout.copy(
                            color = Palette.SecondaryLabel,
                            textAlign = TextAlign.Center,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // The TV stacks the keyboard under the slots, and the stacked prompt
        // card of the phone page would push it off the 540dp canvas. The strip
        // keeps only the meaning; the replay control moved to the title row's
        // right corner and the phonetic sits under each answer word.
        val tvTitleBlock: @Composable () -> Unit = {
            titleRow()
            if (spec.meaning.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Palette.Fill)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        stringResource(R.string.policy_quiz_dictation_meaning_label) +
                            "  " + spec.meaning,
                        style = Type.Callout.copy(
                            color = Palette.SecondaryLabel,
                            fontSize = 16.sp,
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                }
            }
        }

        val statusLine: @Composable () -> Unit = {
            // A failed clip explains itself here now that the replay control
            // is the corner icon; a submit error keeps priority.
            val text = statusError?.let { stringResource(it) }
                ?: if (speechFailed) {
                    stringResource(R.string.policy_quiz_dictation_audio_failed)
                } else {
                    ""
                }
            if (text.isNotEmpty()) {
                BasicText(
                    text,
                    style = Type.Caption.copy(
                        color = Palette.Orange,
                        fontSize = if (ProductTraits.isPhone) 11.sp else 15.sp,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // A TV sees these pills from the couch, so they grow with the rest of
        // the page; the phone keeps the compact 40dp row.
        val actionHeight = if (ProductTraits.isPhone) 40.dp else 48.dp
        val actionLabelStyle = if (ProductTraits.isPhone) {
            Type.Callout
        } else {
            Type.Callout.copy(fontSize = 16.sp)
        }
        // Up from the bottom row returns to the answer line, where the
        // caret can be moved before going back down to type. Other directions
        // keep their default focus navigation across the row.
        val answerUpKey: (KeyEvent) -> Boolean = { event ->
            if (ProductTraits.isPhone) {
                false
            } else if (
                event.nativeKeyEvent.keyCode == NativeKeyEvent.KEYCODE_DPAD_UP &&
                event.type == KeyEventType.KeyDown &&
                event.nativeKeyEvent.repeatCount == 0
            ) {
                runCatching { answerFocus.requestFocus() }
                true
            } else {
                false
            }
        }
        val submitAction: @Composable () -> Unit = {
            QuizCompactActionButton(
                label = stringResource(R.string.policy_quiz_confirm_answer),
                onClick = { submit(timedOut = false) },
                primary = true,
                enabled = hasInput() && phase == DictationPhase.ANSWERING,
                // The focus effect above parks the remote here as soon as the
                // physical keyboard produces the first letter.
                focusRequester = if (ProductTraits.isPhone) null else submitFocus,
                onKey = if (ProductTraits.isPhone) null else answerUpKey,
                height = actionHeight,
                labelStyle = actionLabelStyle,
            )
        }

        val actions: @Composable () -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // With the on-screen keyboard hidden the page answers from the
                // physical keyboard; the reminder rides the action row on the
                // left, level with the buttons it describes, instead of
                // floating under the answer line.
                if (physicalKeyboardLayout) {
                    BasicText(
                        stringResource(R.string.policy_quiz_dictation_physical_hint),
                        style = Type.Caption.copy(
                            color = Palette.SecondaryLabel,
                            fontSize = 15.sp,
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                }
                if (!keyboardVisible) {
                    QuizCompactActionButton(
                        label = stringResource(R.string.policy_quiz_dictation_keyboard_show),
                        onClick = { setKeyboardVisible(true) },
                        enabled = phase == DictationPhase.ANSWERING,
                        focusRequester = if (ProductTraits.isPhone) null else showKeyboardFocus,
                        onKey = if (ProductTraits.isPhone) null else answerUpKey,
                        height = actionHeight,
                        labelStyle = actionLabelStyle,
                    )
                    // The on-screen keyboard carries its own clear key, so the
                    // page row only offers clear while the keyboard is hidden
                    // (physical-keyboard layout).
                    QuizCompactActionButton(
                        label = stringResource(R.string.policy_quiz_dictation_clear),
                        onClick = ::clear,
                        enabled = hasInput() && phase == DictationPhase.ANSWERING,
                        onKey = if (ProductTraits.isPhone) null else answerUpKey,
                        height = actionHeight,
                        labelStyle = actionLabelStyle,
                    )
                }
                submitAction()
            }
        }

        // The TV and the wide phone/tablet windows answer in one auto-sized
        // line; the portrait phone keeps the wrapping FlowRow of fixed slots.
        val answerLine: @Composable (Modifier) -> Unit = { modifier ->
            val focusModifier = if (ProductTraits.isPhone) {
                Modifier
            } else {
                Modifier
                    .focusRequester(answerFocus)
                    .onFocusChanged { answerFocused = it.isFocused }
                    .onKeyEvent { handleAnswerKey(it) }
                    .focusable()
            }
            DictationSlots(
                draft = draft,
                activeSlot = activeSlot,
                hints = wordHints,
                modifier = modifier.then(focusModifier),
                tvOneLine = tvAnswerLine,
                cursorFocused = answerFocused,
                onSlotTap = if (ProductTraits.isPhone) {
                    { index ->
                        if (phase == DictationPhase.ANSWERING) draft = draft.setCursor(index)
                    }
                } else {
                    null
                },
            )
        }

        if (physicalKeyboardLayout) {
            // Keyboard hidden: the answer owns the page. The strip and the
            // line are centered in the space above the action row, and the
            // line measures the full 896dp content width instead of the old
            // 760dp cap. This is the largest dictation size. The physical
            // keyboard reminder lives in the action row itself, beside the
            // buttons.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                tvTitleBlock()
                Spacer(Modifier.height(18.dp))
                answerLine(Modifier.fillMaxWidth())
                statusLine()
            }
        } else if (!ProductTraits.isPhone) {
            // TV with the on-screen keyboard: the keyboard sits under the
            // answer and spans the full width. The answer takes every dp the
            // keyboard leaves instead of a fixed slot, so the line is as
            // large as that band allows; the measured height of the band caps
            // the font on a short panel.
            tvTitleBlock()
            Spacer(Modifier.height(10.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                answerLine(Modifier.fillMaxWidth())
            }
            statusLine()
            keyboard(Modifier.fillMaxWidth(), false)
        } else if (wide) {
            if (!keyboardVisible) {
                // A short landscape phone that dismissed the side keyboard
                // gives the answer the whole page, mirroring the TV layout:
                // the one-row prompt strip stays and the measured one-line
                // answer takes every dp the strip leaves.
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    tvTitleBlock()
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        answerLine(Modifier.fillMaxWidth())
                    }
                    statusLine()
                }
            } else {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        titleBlock()
                        Spacer(Modifier.height(12.dp))
                        answerLine(Modifier.fillMaxWidth())
                        statusLine()
                    }
                    Spacer(Modifier.width(16.dp))
                    keyboard(
                        Modifier
                            .width(360.dp)
                            .fillMaxSize(),
                        true,
                    )
                }
            }
        } else {
            titleBlock()
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                answerLine(Modifier.fillMaxWidth())
            }
            statusLine()
            if (keyboardVisible) {
                keyboard(Modifier.fillMaxWidth(), false)
                Spacer(Modifier.height(8.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        actions()
    }
}


/**
 * Renders the answer as words of underlined letter slots, with punctuation
 * fixed in place and not editable.
 *
 * Phone keeps the wrapping FlowRow: a word never breaks mid-word, and the
 * slot width shrinks only when the single longest word would overflow the
 * page. [tvOneLine] is the TV layout: every word sits on one line, and the
 * slot size is solved from the measured width and height of this node, so a
 * child across the room reads the largest line the panel allows. The
 * word/phrase data contract keeps prompts short; a longer phrase is simply
 * drawn smaller instead of wrapping or splitting, and the keyboard-hidden
 * page gives the line the whole width.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DictationSlots(
    draft: DictationDraft,
    activeSlot: Int,
    hints: List<String?>,
    modifier: Modifier = Modifier,
    tvOneLine: Boolean = false,
    cursorFocused: Boolean = false,
    onSlotTap: ((Int) -> Unit)? = null,
) {
    if (tvOneLine) {
        TvDictationSlots(
            draft = draft,
            activeSlot = activeSlot,
            hints = hints,
            modifier = modifier,
            cursorFocused = cursorFocused,
            onSlotTap = onSlotTap,
        )
        return
    }
    BoxWithConstraints(modifier = modifier) {
        val longest = draft.words.maxOfOrNull { word ->
            word.tokens.count { it is DictationToken.Letter }
        }?.coerceAtLeast(1) ?: 1
        val gap = 3.dp
        val slotWidth = ((maxWidth - gap * (longest - 1)) / longest)
            .coerceIn(12.dp, 24.dp)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            draft.words.forEachIndexed { wordIndex, word ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        word.tokens.forEach { token ->
                            when (token) {
                                is DictationToken.Fixed -> BasicText(
                                    token.text,
                                    style = Type.Title.copy(fontSize = 24.sp),
                                    modifier = Modifier.padding(
                                        start = 1.dp,
                                        end = 1.dp,
                                        bottom = 4.dp,
                                    ),
                                )
                                is DictationToken.Letter -> DictationSlot(
                                    letter = draft.letterAt(token.index),
                                    active = token.index == activeSlot,
                                    width = slotWidth,
                                    focused = cursorFocused && token.index == activeSlot,
                                    onTap = onSlotTap?.let { tap -> { tap(token.index) } },
                                )
                            }
                        }
                    }
                    hints.getOrNull(wordIndex)?.let { hint ->
                        Spacer(Modifier.height(3.dp))
                        BasicText(
                            hint,
                            style = Type.Caption.copy(
                                fontSize = 12.sp,
                                color = Palette.Orange,
                            ),
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Ceiling for the TV answer line: a poster-sized word on a short prompt. */
private val TvMaxAnswerSp = 96.sp

/**
 * The contract allows up to 120 letters, so the fit may have to go small on a
 * pathological prompt; this floor only keeps the math sane.
 */
private val TvMinAnswerSp = 8.sp

/**
 * The TV's phonetic hint under an answer word: the same size as the answer
 * itself, so it reads from the couch; the cap keeps a lone short word (solved
 * up to the answer max) from growing an oversized annotation, and the floor
 * keeps the hint legible when the on-screen keyboard squeezes the answer line.
 */
private const val TvHintScale = 1.0f
private const val TvHintMinSp = 28f
private const val TvHintMaxSp = 80f

/**
 * One answer word as the fit sees it: how many letter cells and fixed
 * punctuation marks it owns, plus its phonetic hint (empty = none). A hint
 * can be wider than its slots, so width is solved per word.
 */
private data class TvWordShape(
    val letters: Int,
    val fixed: Int,
    val hint: String,
)

/**
 * The TV's one-line answer. The letter cell, its gaps and the slot height all
 * scale with the solved font size, and the ratios match the phone page at
 * 22sp (24dp cell, 3dp letter gap, 22dp word gap, 30dp box), so the small
 * case is exactly the established look. The per-word phonetic hints sit under
 * the underlines and are part of the fit: both their width (a long IPA can
 * outgrow a short word) and their line height are solved together with the
 * answer, so the line never overruns the panel.
 */
private data class TvLineMetrics(
    val fontSize: Float,
    val hintFontSize: Float,
    val glyphDpPerSp: Float,
    val lineHeightDpPerSp: Float,
)

@Composable
private fun TvDictationSlots(
    draft: DictationDraft,
    activeSlot: Int,
    hints: List<String?>,
    modifier: Modifier = Modifier,
    cursorFocused: Boolean = false,
    onSlotTap: ((Int) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier) {
        val words = draft.words
        val shapes = words.mapIndexed { index, word ->
            TvWordShape(
                letters = word.tokens.count { it is DictationToken.Letter },
                fixed = word.tokens.count { it is DictationToken.Fixed },
                hint = hints.getOrNull(index).orEmpty(),
            )
        }
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        val metrics = remember(
            shapes,
            widthPx,
            heightPx,
            constraints.hasBoundedWidth,
            constraints.hasBoundedHeight,
            measurer,
            density,
        ) {
            // Measure one capital cell and a line at 100sp: the result in dp
            // already carries the canvas density and the system font scale,
            // so the solved sp value fits this panel, not a hardcoded 1080p
            // one. Advances scale linearly with the size, so one probe per
            // word hint covers every candidate size.
            val probe = measurer.measure(
                AnnotatedString("W"),
                style = Type.Title.copy(fontSize = 100.sp),
                softWrap = false,
                maxLines = 1,
            )
            val glyphDpPerSp = probe.size.width / density.density / 100f
            val lineHeightDpPerSp = probe.size.height / density.density / 100f
            val hintWidthDpPerSp = shapes.map { shape ->
                if (shape.hint.isEmpty()) {
                    0f
                } else {
                    measurer.measure(
                        AnnotatedString(shape.hint),
                        style = Type.Caption.copy(fontSize = 100.sp),
                        softWrap = false,
                        maxLines = 1,
                    ).size.width / density.density / 100f
                }
            }
            val hintLineHeightDpPerSp = measurer.measure(
                AnnotatedString("Ag"),
                style = Type.Caption.copy(fontSize = 100.sp),
                softWrap = false,
                maxLines = 1,
            ).size.height / density.density / 100f
            val widthDp = widthPx / density.density
            val heightDp = heightPx / density.density
            val hasHints = shapes.any { it.hint.isNotEmpty() }

            fun hintSp(answerSp: Float): Float =
                (answerSp * TvHintScale)
                    .coerceIn(TvHintMinSp, TvHintMaxSp)
                    .coerceAtMost(answerSp)

            // Both constraints shrink monotonically with the answer size, so
            // the largest size that still fits is found by bisection.
            fun fits(answerSp: Float): Boolean {
                val glyph = glyphDpPerSp * answerSp
                val hint = hintSp(answerSp)
                var width = (shapes.size - 1).coerceAtLeast(0) * glyph
                shapes.forEachIndexed { index, shape ->
                    // One letter cell = glyph + 10%; punctuation is about
                    // half a cell; 0.14 glyph letter gaps are the phone
                    // page's 3dp at 22sp.
                    val cells = shape.letters * 1.10f * glyph +
                        shape.fixed * 0.55f * glyph +
                        (shape.letters + shape.fixed - 1).coerceAtLeast(0) * 0.14f * glyph
                    width += maxOf(cells, hintWidthDpPerSp[index] * hint)
                }
                if (constraints.hasBoundedWidth && width > widthDp * 0.98f - 4f) {
                    return false
                }
                if (constraints.hasBoundedHeight) {
                    val slotHeight = 1.12f * lineHeightDpPerSp * answerSp
                    val hintBand = if (hasHints) {
                        (0.16f * hint).coerceIn(2f, 8f) + hintLineHeightDpPerSp * hint
                    } else {
                        0f
                    }
                    // 6dp slack for the underline under the slot box.
                    if (slotHeight + hintBand > heightDp - 6f) return false
                }
                return true
            }

            var low = TvMinAnswerSp.value
            var high = TvMaxAnswerSp.value
            if (fits(high)) {
                low = high
            } else {
                repeat(24) {
                    val mid = (low + high) / 2f
                    if (fits(mid)) low = mid else high = mid
                }
            }
            TvLineMetrics(
                fontSize = low,
                hintFontSize = hintSp(low),
                glyphDpPerSp = glyphDpPerSp,
                lineHeightDpPerSp = lineHeightDpPerSp,
            )
        }
        val fontSize = metrics.fontSize.sp
        val glyph = metrics.glyphDpPerSp
        val cellWidth = (1.10f * glyph * metrics.fontSize).dp
        val letterGap = (0.14f * glyph * metrics.fontSize).dp
        val wordGap = (glyph * metrics.fontSize).dp
        val punctuationWidth = (0.55f * glyph * metrics.fontSize).dp
        val slotHeight = (1.12f * metrics.lineHeightDpPerSp * metrics.fontSize).dp
        val barWidth = (cellWidth.value * 0.09f).coerceIn(2f, 6f).dp
        val hintFontSize = metrics.hintFontSize.sp
        val hintGap = (0.16f * metrics.hintFontSize).coerceIn(2f, 8f).dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(wordGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top,
        ) {
            words.forEachIndexed { wordIndex, word ->
                // The slots of every word are the same height, so top
                // alignment keeps all underlines on one line while each hint
                // hangs below its own word.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(letterGap),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        word.tokens.forEach { token ->
                            when (token) {
                                is DictationToken.Fixed -> Box(
                                    modifier = Modifier.width(punctuationWidth),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    BasicText(
                                        token.text,
                                        style = Type.Title.copy(fontSize = fontSize),
                                        modifier = Modifier.padding(bottom = slotHeight * 0.13f),
                                    )
                                }
                                is DictationToken.Letter -> DictationSlot(
                                    letter = draft.letterAt(token.index),
                                    active = token.index == activeSlot,
                                    width = cellWidth,
                                    fontSize = fontSize,
                                    boxHeight = slotHeight,
                                    caretHeight = slotHeight * 0.73f,
                                    caretWidth = barWidth,
                                    underlineHeight = barWidth,
                                    cornerRadius = (cellWidth.value * 0.25f).coerceIn(6f, 12f).dp,
                                    focused = cursorFocused && token.index == activeSlot,
                                    onTap = onSlotTap?.let { tap -> { tap(token.index) } },
                                )
                            }
                        }
                    }
                    hints.getOrNull(wordIndex)?.let { hint ->
                        Spacer(Modifier.height(hintGap))
                        BasicText(
                            hint,
                            style = Type.Caption.copy(
                                fontSize = hintFontSize,
                                color = Palette.Orange,
                            ),
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DictationSlot(
    letter: Char?,
    active: Boolean,
    width: Dp,
    fontSize: TextUnit = 22.sp,
    boxHeight: Dp = 30.dp,
    caretHeight: Dp = 22.dp,
    caretWidth: Dp = 2.dp,
    underlineHeight: Dp = 2.dp,
    cornerRadius: Dp = 6.dp,
    focused: Boolean = false,
    onTap: (() -> Unit)? = null,
) {
    // The slot under the cursor shows an input caret instead of staying a
    // blank underline: a thin bar that blinks like the caret in a text field,
    // so the child can see where the next letter goes. The state flips twice
    // a second rather than running an animation clock; a text-field caret
    // blinks the same hard on/off, and every other slot stays still. Only the
    // active slot is ever composed with the caret.
    var caretOn by remember(active) { mutableStateOf(true) }
    LaunchedEffect(active) {
        while (active) {
            delay(500)
            caretOn = !caretOn
        }
    }
    val currentTap by rememberUpdatedState(onTap)
    val tapModifier = if (onTap != null) {
        Modifier.pointerInput(Unit) {
            detectTapGestures { currentTap?.invoke() }
        }
    } else {
        Modifier
    }
    // While the answer line owns the focus the caret and underline flip to the
    // focus colour, so the remote user can see which slot Left/Right will move.
    val caretColor = if (focused) Palette.Focus else Palette.Orange
    Column(
        modifier = Modifier.width(width).then(tapModifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(boxHeight)
                .clip(RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius))
                .background(
                    when {
                        active && focused -> Palette.Orange.copy(alpha = 0.32f)
                        active -> Palette.Orange.copy(alpha = 0.18f)
                        else -> Color.Transparent
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                letter != null -> BasicText(
                    letter.toString(),
                    style = Type.Title.copy(fontSize = fontSize, color = Palette.Label),
                )
                active && caretOn -> Box(
                    modifier = Modifier
                        .width(caretWidth)
                        .height(caretHeight)
                        .clip(RoundedCornerShape(caretWidth / 2))
                        .background(caretColor),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(underlineHeight)
                .background(
                    when {
                        active && focused -> Palette.Focus
                        active -> Palette.Orange
                        else -> Palette.SecondaryLabel.copy(alpha = 0.6f)
                    },
                ),
        )
    }
}

/** The three letter rows of the page keyboard, in display order. */
private val KeyboardLetterRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

/** Action-row key widths; the multi-word jump only exists for a phrase. */
private fun keyboardActionWeights(multiWord: Boolean): List<Float> =
    if (multiWord) listOf(1.4f, 3f, 2f, 1.6f) else listOf(1.4f, 2f, 1.6f)

/**
 * The focused plate is near-white, so the content on it flips to dark. Every
 * key label and glyph goes through this, otherwise white-on-white vanishes.
 */
private fun keyContentColor(enabled: Boolean, focused: Boolean): Color = when {
    !enabled -> Palette.SecondaryLabel
    focused -> Palette.OnFocus
    else -> Palette.Label
}

/**
 * The page's own QWERTY keyboard. It emits lowercase letters only and is the
 * only on-screen input for the slots: the page never attaches a system IME, so
 * the keyboard can never cover the slots or the submit row on a short window.
 * The action row carries backspace, the word jump (multi-word prompts only),
 * clear and hide.
 *
 * The rows hold different key counts and the action row uses weighted keys,
 * so Compose's spatial search can lose the row-to-row move on TV. The keyboard
 * resolves Up/Down itself by matching horizontal centres. The outer edges
 * still hand the event back: Up on the top row reaches the replay control and
 * Down on the action row reaches the page buttons, so the grid never traps the
 * remote.
 */
@Composable
private fun DictationKeyboard(
    compact: Boolean,
    enabled: Boolean,
    multiWord: Boolean,
    onLetter: (Char) -> Unit,
    onBackspace: () -> Unit,
    onWordJump: () -> Unit,
    onClear: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    firstKeyFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null,
) {
    // The TV keys grow with the enlarged answer line; the phone keeps the
    // compact sizes it already shipped with.
    val tv = !ProductTraits.isPhone
    val keyHeight = when {
        compact -> 34.dp
        tv -> 44.dp
        else -> 42.dp
    }
    val letterFontSize = when {
        compact -> 14.sp
        tv -> 18.sp
        else -> 16.sp
    }
    val actionWeights = keyboardActionWeights(multiWord)
    val letterRequesters = remember(multiWord, firstKeyFocus) {
        KeyboardLetterRows.mapIndexed { rowIndex, row ->
            List(row.length) { index ->
                // The first letter shares the page's initial-focus requester
                // instead of carrying a second one.
                if (rowIndex == 0 && index == 0 && firstKeyFocus != null) {
                    firstKeyFocus
                } else {
                    FocusRequester()
                }
            }
        }
    }
    val actionRequesters = remember(multiWord) {
        List(actionWeights.size) { FocusRequester() }
    }
    var focusedRow by remember { mutableStateOf(-1) }
    var focusedIndex by remember { mutableStateOf(-1) }

    fun rowLength(row: Int): Int =
        if (row < KeyboardLetterRows.size) KeyboardLetterRows[row].length else actionWeights.size

    // Where a key sits across its row, 0..1. Rows with fewer keys and the
    // weighted action keys shift every centre, so Up/Down picks the key with
    // the nearest centre rather than the same index.
    fun centreFraction(row: Int, index: Int): Float =
        if (row < KeyboardLetterRows.size) {
            (index + 0.5f) / rowLength(row)
        } else {
            val total = actionWeights.sum()
            (actionWeights.take(index).sum() + actionWeights[index] / 2f) / total
        }

    fun nearestIndex(row: Int, fraction: Float): Int {
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (index in 0 until rowLength(row)) {
            val distance = kotlin.math.abs(centreFraction(row, index) - fraction)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }

    fun requestKey(row: Int, index: Int) {
        val requester = if (row < KeyboardLetterRows.size) {
            letterRequesters[row][index]
        } else {
            actionRequesters[index]
        }
        runCatching { requester.requestFocus() }
    }

    val handleRowDpad: (KeyEvent) -> Boolean = { event ->
        val code = event.nativeKeyEvent.keyCode
        val row = focusedRow
        val index = focusedIndex
        val isVertical = code == NativeKeyEvent.KEYCODE_DPAD_UP ||
            code == NativeKeyEvent.KEYCODE_DPAD_DOWN
        when {
            // Only the two directions the keyboard owns, and only while one
            // of its keys holds the focus. Everything else keeps flowing.
            !isVertical || row < 0 || index < 0 -> false
            // Keep the key-up of a move with the keyboard, so the default
            // search never double-moves, and swallow held-key repeats.
            event.type != KeyEventType.KeyDown -> true
            event.nativeKeyEvent.repeatCount > 0 -> true
            code == NativeKeyEvent.KEYCODE_DPAD_UP -> {
                when {
                    row > 0 -> {
                        requestKey(row - 1, nearestIndex(row - 1, centreFraction(row, index)))
                        true
                    }
                    // Leaving the top row lands on the replay control, the
                    // only focusable above the keyboard.
                    upFocus != null -> {
                        runCatching { upFocus.requestFocus() }
                        true
                    }
                    else -> false
                }
            }
            else -> {
                if (row == KeyboardLetterRows.size) {
                    false
                } else {
                    requestKey(row + 1, nearestIndex(row + 1, centreFraction(row, index)))
                    true
                }
            }
        }
    }

    val focusAction: (Int) -> (Boolean) -> Unit = { index ->
        { focused ->
            if (focused) {
                focusedRow = KeyboardLetterRows.size
                focusedIndex = index
            }
        }
    }
    val clearIndex = if (multiWord) 2 else 1
    val hideIndex = if (multiWord) 3 else 2

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Fill)
            .padding(6.dp)
            .onPreviewKeyEvent { handleRowDpad(it) },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        KeyboardLetterRow(
            letters = KeyboardLetterRows[0],
            keyHeight = keyHeight,
            labelFontSize = letterFontSize,
            enabled = enabled,
            onLetter = onLetter,
            focusRequesters = letterRequesters[0],
            onFocus = { focusedRow = 0; focusedIndex = it },
        )
        KeyboardLetterRow(
            letters = KeyboardLetterRows[1],
            keyHeight = keyHeight,
            labelFontSize = letterFontSize,
            enabled = enabled,
            onLetter = onLetter,
            sidePadding = 12.dp,
            focusRequesters = letterRequesters[1],
            onFocus = { focusedRow = 1; focusedIndex = it },
        )
        KeyboardLetterRow(
            letters = KeyboardLetterRows[2],
            keyHeight = keyHeight,
            labelFontSize = letterFontSize,
            enabled = enabled,
            onLetter = onLetter,
            sidePadding = 32.dp,
            focusRequesters = letterRequesters[2],
            onFocus = { focusedRow = 2; focusedIndex = it },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            DictationKeyBox(
                weight = 1.4f,
                height = keyHeight,
                enabled = enabled,
                label = stringResource(R.string.policy_quiz_dictation_backspace),
                onClick = onBackspace,
                focusRequester = actionRequesters[0],
                onFocused = focusAction(0),
            ) { focused ->
                BackspaceGlyph(
                    tint = keyContentColor(enabled, focused),
                    modifier = Modifier.size(if (tv) 22.dp else 20.dp),
                )
            }
            if (multiWord) {
                DictationKeyBox(
                    weight = actionWeights[1],
                    height = keyHeight,
                    enabled = enabled,
                    label = stringResource(R.string.policy_quiz_dictation_space),
                    onClick = onWordJump,
                    focusRequester = actionRequesters[1],
                    onFocused = focusAction(1),
                ) { focused ->
                    Canvas(
                        Modifier.size(
                            width = if (tv) 30.dp else 26.dp,
                            height = if (tv) 16.dp else 14.dp,
                        ),
                    ) {
                        drawLine(
                            color = keyContentColor(enabled, focused),
                            start = Offset(size.width * 0.1f, size.height * 0.75f),
                            end = Offset(size.width * 0.9f, size.height * 0.75f),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            DictationKeyBox(
                weight = actionWeights[clearIndex],
                height = keyHeight,
                enabled = enabled,
                label = stringResource(R.string.policy_quiz_dictation_clear),
                onClick = onClear,
                focusRequester = actionRequesters[clearIndex],
                onFocused = focusAction(clearIndex),
            ) { focused ->
                BasicText(
                    stringResource(R.string.policy_quiz_dictation_clear),
                    style = Type.Caption.copy(
                        color = keyContentColor(enabled, focused),
                        fontSize = if (tv) 14.sp else 12.sp,
                    ),
                    maxLines = 1,
                )
            }
            DictationKeyBox(
                weight = actionWeights[hideIndex],
                height = keyHeight,
                enabled = enabled,
                label = stringResource(R.string.policy_quiz_dictation_keyboard_hide),
                onClick = onHide,
                focusRequester = actionRequesters[hideIndex],
                onFocused = focusAction(hideIndex),
            ) { focused ->
                HideKeyboardGlyph(
                    tint = keyContentColor(enabled, focused),
                    modifier = Modifier.size(if (tv) 20.dp else 18.dp),
                )
            }
        }
    }
}

@Composable
private fun KeyboardLetterRow(
    letters: String,
    keyHeight: Dp,
    labelFontSize: TextUnit,
    enabled: Boolean,
    onLetter: (Char) -> Unit,
    focusRequesters: List<FocusRequester>,
    onFocus: (Int) -> Unit,
    sidePadding: Dp = 0.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = sidePadding),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        letters.forEachIndexed { index, letter ->
            DictationKeyBox(
                weight = 1f,
                height = keyHeight,
                enabled = enabled,
                label = letter.toString(),
                onClick = { onLetter(letter) },
                focusRequester = focusRequesters.getOrNull(index),
                onFocused = { focused -> if (focused) onFocus(index) },
            ) { focused ->
                BasicText(
                    letter.uppercaseChar().toString(),
                    style = Type.Callout.copy(
                        color = keyContentColor(enabled, focused),
                        fontSize = labelFontSize,
                    ),
                )
            }
        }
    }
}

@Composable
private fun RowScope.DictationKeyBox(
    weight: Float,
    height: Dp,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onFocused: ((Boolean) -> Unit)? = null,
    content: @Composable (focused: Boolean) -> Unit,
) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusRequester = focusRequester,
        focusedScale = 1.04f,
        onFocused = onFocused,
        label = label,
        modifier = Modifier
            .weight(weight)
            .height(height),
    ) { state ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp))
                .background(
                    when {
                        !enabled -> Palette.FillStrong.copy(alpha = 0.35f)
                        state.focused -> Palette.Focus
                        else -> Palette.FillStrong.copy(alpha = 0.7f)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            content(state.focused)
        }
    }
}

@Composable
private fun BackspaceGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.width * 0.09f
        drawPath(
            path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.40f, size.height * 0.12f)
                lineTo(size.width * 0.96f, size.height * 0.12f)
                lineTo(size.width * 0.96f, size.height * 0.88f)
                lineTo(size.width * 0.40f, size.height * 0.88f)
                lineTo(size.width * 0.06f, size.height * 0.50f)
                close()
            },
            color = tint,
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.54f, size.height * 0.33f),
            end = Offset(size.width * 0.82f, size.height * 0.67f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.82f, size.height * 0.33f),
            end = Offset(size.width * 0.54f, size.height * 0.67f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun HideKeyboardGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.width * 0.10f
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.06f, size.height * 0.10f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.88f, size.height * 0.56f),
            cornerRadius = CornerRadius(size.width * 0.10f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.30f, size.height * 0.90f),
            end = Offset(size.width * 0.70f, size.height * 0.90f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** Physical keyboard: letters, Space, Backspace, Enter and Escape, never an IME. */
private fun isDictationPhysicalKey(event: NativeKeyEvent): Boolean = when (event.keyCode) {
    NativeKeyEvent.KEYCODE_DEL,
    NativeKeyEvent.KEYCODE_SPACE,
    NativeKeyEvent.KEYCODE_ENTER,
    NativeKeyEvent.KEYCODE_NUMPAD_ENTER,
    NativeKeyEvent.KEYCODE_ESCAPE,
    -> true
    else -> physicalLetter(event) != null
}

private fun physicalLetter(event: NativeKeyEvent): Char? {
    val unicode = event.unicodeChar
    if (unicode != 0) {
        val ch = unicode.toChar()
        when {
            ch in 'a'..'z' -> return ch
            ch in 'A'..'Z' -> return ch.lowercaseChar()
        }
        // A non-Latin system layout (Cyrillic, CJK) reports a character that
        // is not part of the English answer alphabet. The key position still
        // carries the letter the child sees on the keycaps, so fall through to
        // the key-code mapping instead of dropping the key.
    }
    val code = event.keyCode
    return if (code in NativeKeyEvent.KEYCODE_A..NativeKeyEvent.KEYCODE_Z) {
        'a' + (code - NativeKeyEvent.KEYCODE_A)
    } else {
        null
    }
}

@Composable
private fun QuizDictationBrokenPage(onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(
            stringResource(R.string.policy_quiz_error),
            style = Type.Body.copy(color = Palette.Orange, textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        QuizCompactActionButton(
            label = stringResource(R.string.policy_quiz_exit),
            onClick = onExit,
            primary = true,
        )
    }
}