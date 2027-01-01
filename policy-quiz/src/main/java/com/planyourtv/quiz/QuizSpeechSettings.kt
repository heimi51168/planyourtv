package com.planyourtv.quiz

import org.json.JSONObject
import java.util.Locale

/**
 * Local quiz voice source. The cloud QB bank does not use this choice.
 * [BUILTIN] reads with the phone's own system speech engine and is offered by
 * phone builds only; the TV app never makes it selectable. It sits after Bing
 * in the parent page's source order.
 */
enum class QuizSpeechSource(val wire: String) {
    BING("bing"),
    BUILTIN("builtin"),
    DEEPSEEK("deepseek");

    companion object {
        fun fromWire(raw: String?): QuizSpeechSource? {
            val value = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.wire == value }
        }
    }
}

/**
 * Parent choices for quiz voice reading.
 *
 * The shell supplies the default source through [QuizHost.defaultSpeechSource]:
 * TV builds default to keyless Bing and are on without a separate speech consent
 * (the child-mode enable notice covers that default and the Bing data flow),
 * while the phone shell defaults to its own on-device system engine when one is
 * installed. The pure constructor default stays [QuizSpeechSource.BING] so a
 * caller that has no shell context (tests, previews) keeps the TV baseline;
 * stored choices always win. [enabled] now means automatic reading. The quiz
 * page's one icon saves the last tap in the shared TvStore (MMKV): stop turns
 * later pages silent, while read restores automatic reading and replays the
 * current page. This mirrors the phone quiz's remembered auto-read choice.
 * [initialized] is kept so older records that explicitly chose a source keep
 * their choice; an absent record is on by default.
 *
 * Cloud quiz speech comes from QB's TTS and does not use the local source, so
 * it uses [cloudActive] instead. This does not alter the remote-management
 * speech path.
 */
data class QuizSpeechSettings(
    val initialized: Boolean = true,
    val enabled: Boolean = true,
    val source: QuizSpeechSource = QuizSpeechSource.BING,
    val voice: String = QuizSpeechVoices.DEFAULT,
    val readPrompt: Boolean = true,
    val readOptions: Boolean = true,
    val readAnswer: Boolean = true,
) {
    val hasContent: Boolean get() = readPrompt || readOptions || readAnswer

    /** Local auto-read gate: a part was enabled and a source was saved on this build. */
    val active: Boolean get() = initialized && enabled && hasContent

    /**
     * Local manual replay gate. A child can always ask for the current page to
     * be read, even after stopping automatic reading.
     */
    val manualActive: Boolean get() = initialized && hasContent

    /**
     * Cloud auto-read gate. QB already owns the question text and generates/caches
     * the audio, so the local source and consent/key gate do not apply; the
     * parent's enabled and per-part choices still do.
     */
    val cloudActive: Boolean get() = enabled && hasContent

    /** Cloud manual replay gate: only the selected content parts matter. */
    val cloudManualActive: Boolean get() = hasContent

    /**
     * The source a local reading must use, or null when it has to stay silent.
     *
     * Every local page resolves the source here: the explicit Bing choice always
     * plays, the built-in phone voice plays only when this build offers it (the
     * phone shell with a system speech engine), DeepSeek plays only while its
     * key and official host are available, and an unavailable choice never
     * falls back to another provider. The built-in source exists only after the
     * parent selects and saves it; it is never an automatic fallback for Bing
     * or DeepSeek. Question, answer, read-aloud and dictation clips all share
     * this rule; the cloud branches above do not consult it.
     */
    fun localPlaybackSource(
        deepSeekAvailable: Boolean,
        builtinAvailable: Boolean,
    ): QuizSpeechSource? = when (source) {
        QuizSpeechSource.BING -> QuizSpeechSource.BING
        QuizSpeechSource.BUILTIN ->
            QuizSpeechSource.BUILTIN.takeIf { builtinAvailable }
        QuizSpeechSource.DEEPSEEK ->
            QuizSpeechSource.DEEPSEEK.takeIf { deepSeekAvailable }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("initialized", initialized)
        .put("enabled", enabled)
        .put("source", source.wire)
        .put("voice", QuizSpeechVoices.normalize(voice))
        .put("readPrompt", readPrompt)
        .put("readOptions", readOptions)
        .put("readAnswer", readAnswer)

    companion object {
        fun fromJson(
            raw: JSONObject?,
            defaultSource: QuizSpeechSource = QuizSpeechSource.BING,
        ): QuizSpeechSettings {
            if (raw == null) return QuizSpeechSettings(source = defaultSource)
            val source = QuizSpeechSource.fromWire(raw.optString("source", ""))
            return QuizSpeechSettings(
                initialized = raw.optBoolean("initialized", true),
                enabled = raw.optBoolean("enabled", true),
                // A record from before the source switch follows the shell's
                // default, the same source a new install on that shell uses.
                source = source ?: defaultSource,
                voice = QuizSpeechVoices.normalize(raw.optString("voice", "")),
                readPrompt = raw.optBoolean("readPrompt", true),
                readOptions = raw.optBoolean("readOptions", true),
                readAnswer = raw.optBoolean("readAnswer", true),
            )
        }
    }
}