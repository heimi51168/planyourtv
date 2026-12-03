package app.orchard.tv.ui.policy

import com.planyourtv.quiz.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.orchard.tv.R
import com.planyourtv.quiz.QuizRuntime
import app.orchard.tv.system.Sounds
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import com.planyourtv.policy.quiz.QuizAnswerScope
import com.planyourtv.policy.quiz.QuizCurriculum
import com.planyourtv.policy.quiz.QuizUnitCatalog
import java.util.Locale

/**
 * The scope preview shown on the round-start film. It repeats the parent's
 * answer range and the format in the child's words, so a stale scope cannot
 * start a round silently after the phone setting changed.
 */
@Composable
internal fun QuizScopeCard(scope: QuizAnswerScope?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Fill)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(R.string.policy_quiz_scope_label),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
            )
            Spacer(Modifier.weight(1f))
            BasicText(
                stringResource(R.string.policy_quiz_format_label),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
            )
            Spacer(Modifier.width(6.dp))
            BasicText(
                stringResource(R.string.policy_quiz_format_mixed),
                style = Type.Caption.copy(
                    color = Palette.Label,
                    fontWeight = FontWeight.W600,
                ),
            )
        }
        Spacer(Modifier.height(3.dp))
        BasicText(
            scopeSummary(scope),
            style = Type.Callout.copy(color = Palette.Label),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The level wheel on the local challenge start film. The parent designs the
 * ordered list on the phone; the child picks one like a game level with the
 * remote's up/down keys. The selected level's scope and stock are repeated
 * below, so a short or changed level is visible before the round starts.
 */
@Composable
internal fun QuizLevelWheel(
    levels: List<QuizRuntime.LevelState>,
    selectedIndex: Int,
    /**
     * PHONE-SEAM: touch screens pass a target here and tap a visible neighbour to move the wheel.
     * TV passes null and keeps the up/down key path untouched.
     */
    onSelect: ((Int) -> Unit)? = null,
    /**
     * PHONE-SEAM: tapping the selected level is the touch equivalent of the remote's OK key, so
     * a wheel face needs no separate start button. TV passes null and starts on OK as before.
     */
    onStart: (() -> Unit)? = null,
    /** Shows the preparing state in the hint while a touch start is in flight. */
    busy: Boolean = false,
) {
    val reducedMotion = LocalReducedMotion.current
    val selected = levels.getOrNull(selectedIndex)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Fill)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(R.string.policy_quiz_scope_label),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
            )
            Spacer(Modifier.weight(1f))
            BasicText(
                stringResource(
                    when {
                        onSelect != null && busy -> R.string.policy_quiz_preparing
                        onSelect != null -> R.string.policy_quiz_level_tap_hint
                        else -> R.string.policy_quiz_level_hint
                    },
                ),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
            )
        }
        Spacer(Modifier.height(4.dp))
        if (levels.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(QuizLevelWheelHeight),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    stringResource(R.string.policy_quiz_reason_no_levels),
                    style = Type.Caption.copy(color = Palette.Orange),
                )
            }
        } else {
            // PHONE-SEAM: touch screens can also drag the wheel; each row height of
            // vertical travel moves the selection one level (swipe up = next). TV
            // passes onSelect = null and keeps the up/down key path untouched.
            val latestSelectedIndex by rememberUpdatedState(selectedIndex)
            val latestOnSelect by rememberUpdatedState(onSelect)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(QuizLevelWheelHeight)
                    .then(
                        if (onSelect != null) {
                            Modifier.pointerInput(levels.size) {
                                val stepPx = QuizLevelRowHeight.toPx()
                                var carried = 0f
                                var cursor = 0
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        carried = 0f
                                        cursor = latestSelectedIndex
                                    },
                                    onDragCancel = { carried = 0f },
                                    onDragEnd = { carried = 0f },
                                ) { change, dragAmount ->
                                    // Claim the drag so the dialog's vertical scroll
                                    // does not fight the wheel while it is being turned.
                                    change.consume()
                                    carried += dragAmount
                                    while (carried <= -stepPx) {
                                        carried += stepPx
                                        if (cursor < levels.lastIndex) {
                                            cursor += 1
                                            // Each step of the wheel gives the same click
                                            // as a tap, so a silent swipe cannot be told
                                            // apart from an ignored gesture.
                                            Sounds.select()
                                            latestOnSelect?.invoke(cursor)
                                        }
                                    }
                                    while (carried >= stepPx) {
                                        carried -= stepPx
                                        if (cursor > 0) {
                                            cursor -= 1
                                            Sounds.select()
                                            latestOnSelect?.invoke(cursor)
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        // PHONE-SEAM: the centre row is the selected level, so tapping it is
                        // the touch form of the remote's OK. Neighbour rows are clickable
                        // children and win their own taps, which keeps selection separate.
                        if (onStart != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                Sounds.select()
                                onStart()
                            }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(QuizLevelPillHeight)
                        .clip(RoundedCornerShape(QuizLevelPillHeight / 2))
                        .background(Palette.Focus),
                )
                AnimatedContent(
                    targetState = selectedIndex,
                    transitionSpec = {
                        val durationMillis = if (reducedMotion) 0 else 160
                        if (targetState > initialState) {
                            (slideInVertically(tween(durationMillis)) { it / 6 } +
                                fadeIn(tween(durationMillis))) togetherWith
                                (slideOutVertically(tween(durationMillis)) { -it / 6 } +
                                    fadeOut(tween(durationMillis)))
                        } else {
                            (slideInVertically(tween(durationMillis)) { -it / 6 } +
                                fadeIn(tween(durationMillis))) togetherWith
                                (slideOutVertically(tween(durationMillis)) { it / 6 } +
                                    fadeOut(tween(durationMillis)))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(QuizLevelWheelHeight)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center,
                    label = "quiz-level",
                ) { value ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        for (offset in -1..1) {
                            val index = value + offset
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(QuizLevelRowHeight)
                                    .then(
                                        // PHONE-SEAM: the neighbouring rows are already the
                                        // visible levels; tapping one selects it. TV keeps null.
                                        if (onSelect != null && offset != 0 && index in levels.indices) {
                                            Modifier.clickable(
                                                interactionSource = remember {
                                                    MutableInteractionSource()
                                                },
                                                indication = null,
                                            ) {
                                                Sounds.select()
                                                onSelect(index)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                val level = levels.getOrNull(index)
                                if (level != null) {
                                    BasicText(
                                        text = "${index + 1} · " + levelWheelLabel(level),
                                        style = when (offset) {
                                            0 -> Type.Headline.copy(color = Palette.OnFocus)
                                            else -> Type.Caption.copy(
                                                color = Palette.Label.copy(alpha = 0.55f),
                                            )
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            BasicText(
                levelSummary(selected),
                style = Type.Caption.copy(color = Palette.SecondaryLabel),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (selected != null) {
                Spacer(Modifier.height(2.dp))
                BasicText(
                    stringResource(R.string.policy_quiz_level_available, selected.available),
                    style = Type.Caption.copy(
                        color = if (selected.available > 0) {
                            Palette.SecondaryLabel
                        } else {
                            Palette.Orange
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val QuizLevelRowHeight = 30.dp
private val QuizLevelWheelHeight = QuizLevelRowHeight * 3
private val QuizLevelPillHeight = 30.dp

@Composable
private fun levelWheelLabel(level: QuizRuntime.LevelState): String =
    level.name.ifBlank { levelSummary(level) }

/**
 * A mixed package names its source count; a single custom level names its tag;
 * wrong review has its own title; and only single course levels have a scope.
 */
@Composable
private fun levelSummary(level: QuizRuntime.LevelState?): String =
    when {
        level == null -> scopeSummary(null)
        // A cloud level has no local curriculum scope: the question bank owns it.
        level.isCloud -> stringResource(R.string.policy_quiz_scope_cloud_level)
        level.packageSourceCount > 1 ->
            stringResource(R.string.policy_quiz_scope_mixed_level, level.packageSourceCount)
        level.wrongReview -> stringResource(R.string.policy_quiz_scope_wrong_review)
        level.presetBank != null -> stringResource(R.string.policy_quiz_scope_preset_life)
        level.isCustom -> stringResource(R.string.policy_quiz_scope_custom_tag, level.tagName)
        else -> scopeSummary(level.scope)
    }

@Composable
internal fun scopeSummary(scope: QuizAnswerScope?): String {
    if (scope == null) return stringResource(R.string.policy_quiz_scope_any)
    val curriculum = QuizCurriculum.current()
    val language = Locale.getDefault().language
    // The bundled curriculum owns these labels so the TV and phone page always
    // name a subject or textbook the same way.
    fun label(labels: Map<String, String>?, fallback: String): String =
        labels?.let { it[language] ?: it["en"] ?: it["zh"] } ?: fallback

    val grade = label(curriculum?.grade(scope.grade)?.labels, scope.grade.toString())
    val subject = label(curriculum?.subject(scope.subject)?.labels, scope.subject)
    val textbook = label(
        curriculum?.textbooks?.firstOrNull { it.id == scope.textbook }?.labels,
        scope.textbook,
    )
    val semester = stringResource(
        if (scope.semester == 2) {
            R.string.policy_quiz_semester_second
        } else {
            R.string.policy_quiz_semester_first
        },
    )
    val topic = when (scope.scopeType.uppercase(Locale.ROOT)) {
        "UNIT" -> QuizUnitCatalog.current()?.unitTitle(
            scope.grade,
            scope.semester,
            scope.subject,
            scope.textbook,
            scope.unitNo ?: 1,
        ) ?: stringResource(R.string.policy_quiz_scope_unit, scope.unitNo ?: 1)
        "FINAL" -> stringResource(R.string.policy_quiz_scope_final)
        "REVIEW" -> stringResource(R.string.policy_quiz_scope_review)
        else -> stringResource(R.string.policy_quiz_scope_midterm)
    }
    val difficulty = when (scope.difficulty?.uppercase(Locale.ROOT)) {
        "EASY" -> stringResource(R.string.policy_quiz_difficulty_easy)
        "MEDIUM" -> stringResource(R.string.policy_quiz_difficulty_medium)
        "HARD" -> stringResource(R.string.policy_quiz_difficulty_hard)
        else -> null
    }
    return listOf(grade, subject, semester, textbook, topic, difficulty)
        .filterNotNull()
        .joinToString(" · ")
}
