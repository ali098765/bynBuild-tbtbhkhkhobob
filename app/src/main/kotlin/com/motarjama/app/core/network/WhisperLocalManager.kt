package com.motarjama.app.core.network

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class WhisperLocalManager(
    private val context: Context,
    private val client: OkHttpClient
) : TextToSpeech.OnInitListener {

    var onTextMessageReceived: ((String) -> Unit)? = null
    var onSourceTextReceived: ((String) -> Unit)? = null
    var onTurnComplete: (() -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null

    companion object {
        private const val TAG = "WhisperLocalManager"
        const val MODEL_FILE_NAME = "ggml-large-v3-turbo.bin"
        const val MODEL_DOWNLOAD_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo.bin"

        // ~2.5 seconds of 16kHz, 16-bit mono PCM = 80,000 bytes
        private const val CHUNK_THRESHOLD_BYTES = 80_000

        fun getModelFile(context: Context): File {
            val dir = File(context.getExternalFilesDir("models") ?: context.filesDir, "whisper")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, MODEL_FILE_NAME)
        }

        fun isModelDownloaded(context: Context): Boolean {
            val f = getModelFile(context)
            return f.exists() && f.length() > 100_000_000L
        }

        suspend fun downloadModel(
            context: Context,
            client: OkHttpClient,
            onProgress: (Int) -> Unit
        ): Result<File> = withContext(Dispatchers.IO) {
            try {
                val targetFile = getModelFile(context)
                val tempFile = File(targetFile.parentFile, "$MODEL_FILE_NAME.tmp")
                val request = Request.Builder().url(MODEL_DOWNLOAD_URL).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(RuntimeException("HTTP ${response.code}"))
                    }
                    val body = response.body ?: return@withContext Result.failure(RuntimeException("Empty response"))
                    val total = body.contentLength()
                    var downloaded = 0L
                    var lastPercent = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        onProgress(percent)
                                    }
                                }
                            }
                        }
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                tempFile.renameTo(targetFile)
                onProgress(100)
                Result.success(targetFile)
            } catch (e: Exception) {
                Log.e(TAG, "Model download failed", e)
                Result.failure(e)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioBuffer = ByteArrayOutputStream()
    private val isProcessing = AtomicBoolean(false)
    private val languageIdentifier = LanguageIdentification.getClient()
    private val translators = ConcurrentHashMap<String, Translator>()
    private val readyModels = ConcurrentHashMap<String, Boolean>()

    private var whisperModel: WhisperModel? = null
    private var activeJob: Job? = null
    private var isReady = false
    private var dubbingMode: String = "HYBRID"

    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            tts?.language = Locale("ar")
        }
    }

    fun start(dubbingMode: String = "HYBRID") {
        this.dubbingMode = dubbingMode

        if (dubbingMode != "SUBTITLE_ONLY" && tts == null) {
            tts = TextToSpeech(context.applicationContext, this)
        }

        // Pre-warm English -> Arabic ML Kit translation model
        getOrCreateTranslator(TranslateLanguage.ENGLISH)

        scope.launch {
            val modelFile = getModelFile(context)
            if (!isModelDownloaded(context)) {
                onStatusChanged?.invoke("Whisper model missing — download it in Settings")
                return@launch
            }
            try {
                onStatusChanged?.invoke("Loading Whisper Large v3 Turbo...")
                whisperModel = Whisper.loadModel(context.applicationContext, modelFile.absolutePath)
                isReady = true
                onStatusChanged?.invoke("Whisper Offline Ready")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load Whisper model", e)
                onStatusChanged?.invoke("Whisper Error: ${e.message}")
            }
        }
    }

    fun sendAudioChunk(pcmData: ByteArray) {
        if (!isReady || whisperModel == null || pcmData.isEmpty()) return

        val readyChunk: ByteArray? = synchronized(audioBuffer) {
            audioBuffer.write(pcmData)
            if (audioBuffer.size() >= CHUNK_THRESHOLD_BYTES && !isProcessing.get()) {
                val bytes = audioBuffer.toByteArray()
                audioBuffer.reset()
                bytes
            } else {
                null
            }
        }

        if (readyChunk != null && isProcessing.compareAndSet(false, true)) {
            activeJob = scope.launch {
                val tempWav = File(context.cacheDir, "whisper_chunk.wav")
                try {
                    val wavBytes = pcm16ToWav(readyChunk, sampleRate = 16000, channels = 1)
                    tempWav.writeBytes(wavBytes)
                    val model = whisperModel ?: return@launch
                    val result = Whisper.transcribe(model, tempWav.absolutePath, WhisperConfig(language = "auto"))
                    val transcript = result.text.trim()
                    if (transcript.isNotEmpty()) {
                        translateAndEmit(transcript)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Whisper transcribe error", e)
                } finally {
                    tempWav.delete()
                    isProcessing.set(false)
                }
            }
        }
    }

    private fun translateAndEmit(text: String) {
        languageIdentifier.identifyLanguage(text)
            .addOnSuccessListener { langTag ->
                val detected = if (langTag == "und") TranslateLanguage.ENGLISH
                else (TranslateLanguage.fromLanguageTag(langTag) ?: TranslateLanguage.ENGLISH)

                if (detected == TranslateLanguage.ARABIC) {
                    emitArabic(text)
                    return@addOnSuccessListener
                }
                val translator = getOrCreateTranslator(detected)
                if (readyModels[detected] == true) {
                    translator.translate(text)
                        .addOnSuccessListener { arabic -> emitArabic(arabic) }
                } else {
                    // Emit original text briefly while ML Kit model finishes downloading
                    emitArabic(text)
                }
            }
            .addOnFailureListener {
                val translator = getOrCreateTranslator(TranslateLanguage.ENGLISH)
                if (readyModels[TranslateLanguage.ENGLISH] == true) {
                    translator.translate(text)
                        .addOnSuccessListener { arabic -> emitArabic(arabic) }
                }
            }
    }

    private fun emitArabic(arabicText: String) {
        val clean = arabicText.trim()
        if (clean.isEmpty()) return
        onTextMessageReceived?.invoke("$clean ")
        onTurnComplete?.invoke()
        if (dubbingMode != "SUBTITLE_ONLY" && isTtsReady) {
            tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, "whisper_${System.currentTimeMillis()}")
        }
    }

    private fun getOrCreateTranslator(sourceLang: String): Translator {
        return translators.getOrPut(sourceLang) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLang)
                .setTargetLanguage(TranslateLanguage.ARABIC)
                .build()
            val translator = Translation.getClient(options)
            readyModels[sourceLang] = false
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { readyModels[sourceLang] = true }
            translator
        }
    }

    private fun pcm16ToWav(pcmData: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(dataSize + 36)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
        return header + pcmData
    }

    fun disconnect() {
        isReady = false
        activeJob?.cancel()
        synchronized(audioBuffer) { audioBuffer.reset() }
        whisperModel?.let {
            try { Whisper.releaseModel(it) } catch (_: Exception) {}
        }
        whisperModel = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        isTtsReady = false
        translators.values.forEach { it.close() }
        translators.clear()
        readyModels.clear()
        languageIdentifier.close()
        scope.cancel()
        onStatusChanged?.invoke("Disconnected")
    }
}
