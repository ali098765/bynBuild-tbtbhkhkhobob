package com.motarjama.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "motarjama_settings")

class UserPreferencesRepository(private val context: Context) {

    companion object {
        val WS_URL = stringPreferencesKey("ws_url")
        val API_KEY = stringPreferencesKey("api_key")
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val TARGET_DIALECT = stringPreferencesKey("target_dialect")
        val VOLUME_RATIO = floatPreferencesKey("volume_ratio") // Dubbing volume
        val IS_DUBBING_MUTED = booleanPreferencesKey("is_dubbing_muted")
        val ORIGINAL_VOLUME = floatPreferencesKey("original_volume")
        val IS_ORIGINAL_MUTED = booleanPreferencesKey("is_original_muted")
        val VOICE_PERSONA = stringPreferencesKey("voice_persona")
        val DUBBING_MODE = stringPreferencesKey("dubbing_mode")
        val SHOW_DUAL_SUBTITLES = booleanPreferencesKey("show_dual_subtitles")
        val AUDIO_CHUNK_SIZE_MS = intPreferencesKey("audio_chunk_size_ms")
        val MAXIMUM_LATENCY_QUEUE_MS = intPreferencesKey("maximum_latency_queue_ms")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")

        const val PROVIDER_GEMINI = "GEMINI"
        const val PROVIDER_OFFLINE = "OFFLINE"

        const val MODE_HYBRID = "HYBRID"               // Voice dubbing + Live subtitles
        const val MODE_AUDIO_ONLY = "AUDIO_ONLY"       // Voice dubbing only
        const val MODE_SUBTITLE_ONLY = "SUBTITLE_ONLY" // Live subtitles only (silent mode)

        const val DEFAULT_GEMINI_MODEL = "models/gemini-3.5-live-translate-preview"
        val AVAILABLE_GEMINI_MODELS = listOf(
            "models/gemini-3.5-live-translate-preview"
        )

        val AVAILABLE_VOICES = listOf(
            "Kore",    // Energetic & Friendly
            "Leda",    // Youthful & Clear
            "Aoede",   // Melodic & Warm
            "Zephyr",  // Bright & Expressive
            "Kore"     // Gentle & Calm
        )
    }

    val wsUrlFlow: Flow<String> = context.dataStore.data.map { it[WS_URL] ?: "ws://192.168.1.100:8000/ws/dub" }.distinctUntilChanged()
    val apiKeyFlow: Flow<String> = context.dataStore.data.map { it[API_KEY] ?: "" }.distinctUntilChanged()
    val sourceLangFlow: Flow<String> = context.dataStore.data.map { it[SOURCE_LANG] ?: "en" }.distinctUntilChanged()
    val targetLangFlow: Flow<String> = context.dataStore.data.map { it[TARGET_LANG] ?: "ar" }.distinctUntilChanged()
    val targetDialectFlow: Flow<String> = context.dataStore.data.map { it[TARGET_DIALECT] ?: "ar-STANDARD" }.distinctUntilChanged()
    val volumeRatioFlow: Flow<Float> = context.dataStore.data.map { it[VOLUME_RATIO] ?: 1.0f }.distinctUntilChanged()
    val isDubbingMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_DUBBING_MUTED] ?: false }.distinctUntilChanged()
    val originalVolumeFlow: Flow<Float> = context.dataStore.data.map { it[ORIGINAL_VOLUME] ?: 0.30f }.distinctUntilChanged()
    val isOriginalMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_ORIGINAL_MUTED] ?: false }.distinctUntilChanged()
    val voicePersonaFlow: Flow<String> = context.dataStore.data.map { prefs ->
        val saved = prefs[VOICE_PERSONA] ?: "Kore"
        if (saved in setOf("Achernar", "Aoede", "Autonoe", "Callirrhoe", "Despina", "Erinome", "Gacrux", "Kore", "Laomedeia", "Leda", "Pulcherrima", "Sulafat", "Vindemiatrix", "Zephyr")) saved else "Kore"
    }.distinctUntilChanged()
    val dubbingModeFlow: Flow<String> = context.dataStore.data.map { it[DUBBING_MODE] ?: MODE_HYBRID }.distinctUntilChanged()
    val showDualSubtitlesFlow: Flow<Boolean> = context.dataStore.data.map { false }.distinctUntilChanged()
    val audioChunkSizeMsFlow: Flow<Int> = context.dataStore.data.map { it[AUDIO_CHUNK_SIZE_MS] ?: 0 }.distinctUntilChanged()
    val maximumLatencyQueueMsFlow: Flow<Int> = context.dataStore.data.map { it[MAXIMUM_LATENCY_QUEUE_MS] ?: 0 }.distinctUntilChanged()
    val geminiModelFlow: Flow<String> = context.dataStore.data.map {
        DEFAULT_GEMINI_MODEL
    }.distinctUntilChanged()
    val aiProviderFlow: Flow<String> = context.dataStore.data.map { prefs ->
        val saved = prefs[AI_PROVIDER] ?: PROVIDER_GEMINI
        if (saved == PROVIDER_OFFLINE) PROVIDER_OFFLINE else PROVIDER_GEMINI
    }.distinctUntilChanged()

    suspend fun updateWsUrl(url: String) { context.dataStore.edit { it[WS_URL] = url } }
    suspend fun updateApiKey(key: String) { context.dataStore.edit { it[API_KEY] = key } }
    suspend fun updateSourceLang(lang: String) { context.dataStore.edit { it[SOURCE_LANG] = lang } }
    suspend fun updateTargetLang(lang: String) { context.dataStore.edit { it[TARGET_LANG] = lang } }
    suspend fun updateTargetDialect(dialect: String) { context.dataStore.edit { it[TARGET_DIALECT] = dialect } }
    suspend fun updateVolumeRatio(ratio: Float) { context.dataStore.edit { it[VOLUME_RATIO] = ratio } }
    suspend fun updateDubbingMuted(muted: Boolean) { context.dataStore.edit { it[IS_DUBBING_MUTED] = muted } }
    suspend fun updateOriginalVolume(volume: Float) { context.dataStore.edit { it[ORIGINAL_VOLUME] = volume } }
    suspend fun updateOriginalMuted(muted: Boolean) { context.dataStore.edit { it[IS_ORIGINAL_MUTED] = muted } }
    suspend fun updateVoicePersona(voice: String) { context.dataStore.edit { it[VOICE_PERSONA] = voice } }
    suspend fun updateDubbingMode(mode: String) { context.dataStore.edit { it[DUBBING_MODE] = mode } }
    suspend fun updateShowDualSubtitles(show: Boolean) { context.dataStore.edit { it[SHOW_DUAL_SUBTITLES] = false } }
    suspend fun updateAudioChunkSizeMs(value: Int) { context.dataStore.edit { it[AUDIO_CHUNK_SIZE_MS] = value.coerceIn(0, 100) } }
    suspend fun updateMaximumLatencyQueueMs(value: Int) { context.dataStore.edit { it[MAXIMUM_LATENCY_QUEUE_MS] = value.coerceIn(0, 3600) } }
    suspend fun updateGeminiModel(model: String) {
        context.dataStore.edit { it[GEMINI_MODEL] = DEFAULT_GEMINI_MODEL }
    }
    suspend fun updateAiProvider(provider: String) {
        val safeProvider = if (provider == PROVIDER_OFFLINE) PROVIDER_OFFLINE else PROVIDER_GEMINI
        context.dataStore.edit { it[AI_PROVIDER] = safeProvider }
    }
}
