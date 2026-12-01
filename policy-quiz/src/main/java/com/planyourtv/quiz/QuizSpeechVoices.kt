package com.planyourtv.quiz

/**
 * The local quiz voice catalogue.
 *
 * The ids are the public Bing translator voice names; the shared settings and every shell's
 * TTS client resolve through this one list so a saved voice always maps back to the same id.
 */
object QuizSpeechVoices {
    const val DEFAULT = "zh-CN-XiaoxiaoNeural"

    data class Voice(val id: String, val gender: String)

    val ALL: List<Voice> = listOf(
        Voice("zh-CN-XiaoxiaoNeural", "Female"),
        Voice("zh-CN-YunxiNeural", "Male"),
        Voice("zh-CN-XiaoyanNeural", "Female"),
        Voice("zh-CN-YunxiaNeural", "Male"),
    )

    fun voice(id: String?): Voice? {
        val normalized = id?.trim().orEmpty()
        return ALL.firstOrNull { it.id.equals(normalized, ignoreCase = true) }
    }

    /** The stored voice id, or the default when the saved value is unknown. */
    fun normalize(id: String?): String = voice(id)?.id ?: DEFAULT

    fun namespace(voiceId: String): String = "bing:${normalize(voiceId)}"
}