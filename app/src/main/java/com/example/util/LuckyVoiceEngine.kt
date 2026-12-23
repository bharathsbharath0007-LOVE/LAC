package com.example.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.ui.components.LuckyVoiceLocale
import com.example.ui.i18n.AppLanguage
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice as GeminiVoice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Pure voice-shaping, Gemini TTS prompt construction & phone TTS fallback rules for Lucky (JVM-testable).
 * - Permanently fixed to Google Gemini TTS voice "Kore" (clear, polite & steady female voice)
 * - Permanently fixed speed: 0.95x, volume: 85% (0.85f)
 * - Automatic fallback to phone's built-in TextToSpeech at 0.95x and 85% if Gemini TTS fails or is offline
 */
object LuckyVoicePolicy {
    const val GEMINI_TTS_MODEL: String = "gemini-3.1-flash-tts-preview"
    const val FIXED_GEMINI_VOICE_NAME: String = "Kore"
    const val FIXED_SPEECH_RATE: Float = 0.95f
    const val FIXED_VOICE_VOLUME: Float = 0.85f
    const val DEFAULT_PCM_SAMPLE_RATE: Int = 24_000
    const val WARM_PITCH: Float = 1.01f
    const val SENTENCE_PAUSE_MS: Long = 220L

    val SUPPORTED_GEMINI_TTS_LANGUAGES: Set<AppLanguage> = setOf(
        AppLanguage.EN,
        AppLanguage.HI,
        AppLanguage.TE
    )

    private val sentenceSplitRegex = Regex("(?<=[.!?।॥])\\s+|\\n+")
    private val whitespaceRegex = Regex("\\s+")
    private val sampleRateRegex = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)

    fun parsePcmSampleRate(mimeType: String): Int {
        val parsed = sampleRateRegex.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return parsed?.coerceIn(8_000, 48_000) ?: DEFAULT_PCM_SAMPLE_RATE
    }

    /**
     * Builds the natural speech prompt sent to Google's Gemini TTS model using the permanent Kore voice
     * at a clear, calm, easy-to-follow 0.95x pace.
     */
    fun buildGeminiTtsPrompt(
        text: String,
        language: AppLanguage
    ): String {
        val cleanText = splitIntoSpokenSentences(text).joinToString(" ").trim()
        val langLabel = when (language) {
            AppLanguage.EN -> "English (Indian accent, natural and warm)"
            AppLanguage.HI -> "Hindi (हिन्दी, soft and natural)"
            AppLanguage.TE -> "Telugu (తెలుగు, soft and natural)"
            AppLanguage.TA -> "Tamil (தமிழ், soft and natural)"
            AppLanguage.ML -> "Malayalam (മലയാളം, soft and natural)"
            AppLanguage.KN -> "Kannada (ಕನ್ನಡ, soft and natural)"
        }
        return "Speak the following text aloud in $langLabel using a clear, polite, steady, and friendly female voice at a calm, unhurried pace (0.95x). Read ONLY the text below without adding any extra words:\n$cleanText"
    }

    fun splitIntoSpokenSentences(rawText: String): List<String> {
        val cleaned = rawText
            .replace("*", "")
            .replace("`", "")
            .replace("#", "")
            .replace("•", ",")
            .trim()
        if (cleaned.isBlank()) return emptyList()
        return cleaned
            .split(sentenceSplitRegex)
            .map { it.replace(whitespaceRegex, " ").trim() }
            .filter { it.isNotBlank() }
    }

    /**
     * Extracts complete sentences (ending in `.`, `!`, `?`, `।`, `॥`, or newline) from a live token buffer.
     * Returns Pair(completedSentences, remainingPartialTail).
     */
    fun extractCompletedSentences(buffer: String): Pair<List<String>, String> {
        if (buffer.isBlank()) return emptyList<String>() to ""
        val sanitized = buffer
            .replace(Regex("```[\\s\\S]*?```"), "Code snippet provided. ")
            .replace("*", "")
            .replace("`", "")
            .replace("#", "")
        val endRegex = Regex("([.!?।॥\\n]+)")
        val matches = endRegex.findAll(sanitized).toList()
        if (matches.isEmpty()) return emptyList<String>() to sanitized
        val completed = mutableListOf<String>()
        var cursor = 0
        for (m in matches) {
            val end = m.range.last + 1
            val seg = sanitized.substring(cursor, end).replace(whitespaceRegex, " ").trim()
            if (seg.length >= 2) completed.add(seg)
            cursor = end
        }
        val tail = sanitized.substring(cursor)
        return completed to tail
    }

    fun scoreVoiceCandidate(
        voiceName: String,
        voiceLanguage: String,
        voiceCountry: String,
        quality: Int,
        isNetworkVoice: Boolean,
        targetLanguage: String,
        targetCountry: String
    ): Int {
        if (!voiceLanguage.equals(targetLanguage, ignoreCase = true)) return Int.MIN_VALUE
        var score = 0
        if (voiceCountry.equals(targetCountry, ignoreCase = true)) score += 35

        score += when {
            quality >= Voice.QUALITY_VERY_HIGH -> 60
            quality >= Voice.QUALITY_HIGH -> 45
            quality >= Voice.QUALITY_NORMAL -> 20
            else -> 0
        }
        val lower = voiceName.lowercase(Locale.ROOT)
        if ("neural" in lower || "natural" in lower || "wavenet" in lower || "studio" in lower) score += 50
        if (isNetworkVoice || "network" in lower) score += 25

        val warmFemaleHints = listOf(
            "female", "en-in-x-ena", "en-in-x-enc", "en-us-x-sfg", "en-us-x-iob",
            "en-gb-x-gba", "hi-in-x-hia", "hi-in-x-hic", "ta-in-x-tac", "te-in-x-tea",
            "kn-in-x-kna", "ml-in-x-mla", "ina", "sfg", "iob"
        )
        if (warmFemaleHints.any { it in lower }) score += 40

        if ("compact" in lower || "espeak" in lower || "pico" in lower) score -= 45
        return score
    }

    fun gentleRepeatPromptFor(lang: AppLanguage): String = when (lang) {
        AppLanguage.EN -> "Sorry, could you say that again?"
        AppLanguage.HI -> "माफ़ कीजिए, क्या आप एक बार फिर से कह सकते हैं?"
        AppLanguage.TA -> "மன்னிக்கவும், அதை மீண்டும் ஒருமுறை சொல்ல முடியுமா?"
        AppLanguage.TE -> "క్షమించండి, దయచేసి మళ్ళీ ఒకసారి చెబుతారా?"
        AppLanguage.ML -> "ക്ഷമിക്കണം, അത് ഒരിക്കൽ കൂടി പറയാമോ?"
        AppLanguage.KN -> "ಕ್ಷಮಿಸಿ, ದಯವಿಟ್ಟು ಇನ್ನೊಮ್ಮೆ ಹೇಳಬಹುದೇ?"
    }
}

/**
 * Dual-engine voice controller for Lucky:
 * 1. Primary: Official Google Gemini TTS (`gemini-3.1-flash-tts-preview`) via Firebase AI Logic
 *    permanently fixed to the "Kore" female voice at 1.10x speed and 85% volume.
 * 2. Automatic Fallback: Android on-device `TextToSpeech` at 1.10x speed and 85% volume if Gemini TTS fails.
 */
class LuckyVoiceEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val utteranceCounter = AtomicLong(0L)
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var activeFinalUtteranceId: String? = null

    @Volatile
    private var activeSpeechJob: Job? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val pendingEarlySentences = mutableListOf<Triple<String, AppLanguage, Boolean>>()
    private val pendingLock = Any()

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsInitStarted = false

    private val ttsLock = Any()

    /**
     * Lazily binds Android's system TextToSpeech service off the startup UI frame so
     * MainActivity never stalls SurfaceSyncGroup during initial draw.
     */
    fun warmupTtsAsync() {
        engineScope.launch {
            ensureTtsInitialized()
        }
    }

    private fun ensureTtsInitialized(): TextToSpeech? {
        tts?.let { return it }
        synchronized(ttsLock) {
            tts?.let { return it }
            if (ttsInitStarted) return tts
            ttsInitStarted = true
            return runCatching {
                val created = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        configureListener()
                        val queued = synchronized(pendingLock) {
                            val copy = pendingEarlySentences.toList()
                            pendingEarlySentences.clear()
                            copy
                        }
                        queued.forEach { (sentence, lang, isFirst) ->
                            enqueueSentenceForStreaming(sentence, lang, isFirst)
                        }
                    }
                }
                tts = created
                created
            }.onFailure { err ->
                ttsInitStarted = false
                AppLogger.w(TAG, "TextToSpeech init skipped: ${err.message}")
            }.getOrNull()
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            stop()
        }
    }

    private fun requestSpeechFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(audioFocusListener)
                    .build()
                activeFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonSpeechFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        }
    }

    /**
     * Queues a single completed sentence immediately via on-device [TextToSpeech]
     * so voice playback begins as soon as the first sentence finishes streaming.
     */
    fun enqueueSentenceForStreaming(
        sentence: String,
        language: AppLanguage,
        isFirstSentence: Boolean = false
    ) {
        val clean = sentence
            .replace(Regex("```[\\s\\S]*?```"), "Code snippet provided.")
            .replace(Regex("[*#`_]"), "")
            .replace("•", ",")
            .trim()
        if (clean.isBlank()) return
        if (!ttsReady) {
            synchronized(pendingLock) {
                if (isFirstSentence) pendingEarlySentences.clear()
                if (pendingEarlySentences.size < 8) {
                    pendingEarlySentences.add(Triple(clean, language, isFirstSentence))
                }
            }
            warmupTtsAsync()
            return
        }
        val activeTts = tts ?: return
        runCatching {
            if (isFirstSentence) {
                requestSpeechFocus()
                applyBestPhoneVoice(language)
            }
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, LuckyVoicePolicy.FIXED_VOICE_VOLUME)
            }
            val id = "lucky_stream_${utteranceCounter.incrementAndGet()}"
            activeFinalUtteranceId = id
            _isSpeaking.value = true
            val mode = if (isFirstSentence) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            activeTts.speak(clean, mode, params, id)
        }.onFailure {
            AppLogger.d(TAG, "Streaming sentence TTS skipped: ${it.message}")
        }
    }

    /**
     * Ultra-low-latency voice playback directly via on-device TTS sentence queue (< 150ms first word).
     * Ideal for instant cached replies or short responses without cloud TTS latency.
     */
    fun speakFast(
        text: String,
        language: AppLanguage
    ) {
        val clean = text
            .replace(Regex("```[\\s\\S]*?```"), "Code snippet provided.")
            .replace(Regex("[*#`_]"), "")
            .trim()
        if (clean.isBlank()) {
            stop()
            return
        }
        val sentences = LuckyVoicePolicy.splitIntoSpokenSentences(clean)
        if (sentences.isEmpty()) {
            stop()
            return
        }
        stop()
        sentences.forEachIndexed { idx, sentence ->
            enqueueSentenceForStreaming(sentence, language, isFirstSentence = idx == 0)
        }
    }

    private fun configureListener() {
        val activeTts = tts ?: return
        activeTts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId != null && utteranceId.startsWith("lucky_")) {
                    _isSpeaking.value = true
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == activeFinalUtteranceId) {
                    _isSpeaking.value = false
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == activeFinalUtteranceId) {
                    _isSpeaking.value = false
                }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (interrupted || utteranceId == activeFinalUtteranceId) {
                    _isSpeaking.value = false
                }
            }
        })
    }

    private fun applyBestPhoneVoice(language: AppLanguage) {
        val activeTts = tts ?: return
        val targetLocale = LuckyVoiceLocale.localeFor(language)
        runCatching {
            activeTts.language = targetLocale
            activeTts.setSpeechRate(LuckyVoicePolicy.FIXED_SPEECH_RATE)
            activeTts.setPitch(LuckyVoicePolicy.WARM_PITCH)

            val voices = activeTts.voices.orEmpty()
            val bestVoice = voices.maxByOrNull { voice ->
                LuckyVoicePolicy.scoreVoiceCandidate(
                    voiceName = voice.name.orEmpty(),
                    voiceLanguage = voice.locale?.language.orEmpty(),
                    voiceCountry = voice.locale?.country.orEmpty(),
                    quality = voice.quality,
                    isNetworkVoice = voice.isNetworkConnectionRequired,
                    targetLanguage = targetLocale.language,
                    targetCountry = targetLocale.country
                )
            }
            if (bestVoice != null &&
                bestVoice.locale?.language.equals(targetLocale.language, ignoreCase = true)
            ) {
                activeTts.voice = bestVoice
            }
        }
    }

    /**
     * Always speaks using the permanent "Kore" Gemini voice at hardcoded 1.10x speed and 85% volume
     * (falling back seamlessly to device TTS at 1.10x / 85% if offline or unavailable).
     */
    @OptIn(PublicPreviewAPI::class)
    fun speak(
        text: String,
        language: AppLanguage
    ) {
        if (text.isBlank()) {
            stop()
            return
        }
        val sentences = LuckyVoicePolicy.splitIntoSpokenSentences(text)
        if (sentences.isEmpty()) {
            stop()
            return
        }

        stop()
        requestSpeechFocus()

        val fixedVolume = LuckyVoicePolicy.FIXED_VOICE_VOLUME
        val fixedSpeed = LuckyVoicePolicy.FIXED_SPEECH_RATE

        activeSpeechJob = engineScope.launch {
            _isSynthesizing.value = true
            val playedByGemini = try {
                val prompt = LuckyVoicePolicy.buildGeminiTtsPrompt(
                    text = sentences.joinToString(" "),
                    language = language
                )
                val model = Firebase.ai.generativeModel(
                    modelName = LuckyVoicePolicy.GEMINI_TTS_MODEL,
                    generationConfig = generationConfig {
                        responseModalities = listOf(ResponseModality.AUDIO)
                        speechConfig = SpeechConfig(voice = GeminiVoice(LuckyVoicePolicy.FIXED_GEMINI_VOICE_NAME))
                    }
                )
                val response = withTimeout(GEMINI_TTS_TIMEOUT_MS) {
                    model.generateContent(prompt)
                }
                val audioPart = response.candidates
                    .firstOrNull()
                    ?.content
                    ?.parts
                    .orEmpty()
                    .filterIsInstance<InlineDataPart>()
                    .firstOrNull { it.mimeType.startsWith("audio/", ignoreCase = true) && it.inlineData.isNotEmpty() }

                if (audioPart != null) {
                    currentCoroutineContext().ensureActive()
                    _isSynthesizing.value = false
                    _isSpeaking.value = true
                    playAudioBytes(
                        bytes = audioPart.inlineData,
                        mimeType = audioPart.mimeType,
                        volume = fixedVolume,
                        speed = fixedSpeed
                    )
                } else {
                    AppLogger.w(TAG, "Gemini TTS returned no audio part; falling back to phone TTS.")
                    false
                }
            } catch (e: CancellationException) {
                _isSynthesizing.value = false
                _isSpeaking.value = false
                throw e
            } catch (e: Exception) {
                AppLogger.w(TAG, "Gemini TTS failed (${e.message}); falling back to phone voice.", e)
                false
            } finally {
                _isSynthesizing.value = false
            }

            if (playedByGemini) {
                _isSpeaking.value = false
            } else {
                currentCoroutineContext().ensureActive()
                speakWithPhoneVoice(sentences, language)
            }
        }
    }

    private suspend fun playAudioBytes(
        bytes: ByteArray,
        mimeType: String,
        volume: Float,
        speed: Float
    ): Boolean {
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        val isWavHeader = bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()

        if ("pcm" in lowerMime || "l16" in lowerMime) {
            val rate = LuckyVoicePolicy.parsePcmSampleRate(mimeType)
            return playPcmAudioTrack(bytes, offset = 0, sampleRate = rate, volume = volume, speed = speed)
        }

        if (isWavHeader) {
            val audioFormat = (bytes[20].toInt() and 0xFF) or ((bytes[21].toInt() and 0xFF) shl 8)
            val channels = (bytes[22].toInt() and 0xFF) or ((bytes[23].toInt() and 0xFF) shl 8)
            val wavSampleRate = (bytes[24].toInt() and 0xFF) or
                ((bytes[25].toInt() and 0xFF) shl 8) or
                ((bytes[26].toInt() and 0xFF) shl 16) or
                ((bytes[27].toInt() and 0xFF) shl 24)
            if (audioFormat == 1 && channels == 1 && wavSampleRate in 8_000..48_000) {
                return playPcmAudioTrack(bytes, offset = 44, sampleRate = wavSampleRate, volume = volume, speed = speed)
            }
        }

        return playViaMediaPlayer(bytes, lowerMime, volume, speed)
    }

    private suspend fun playPcmAudioTrack(
        bytes: ByteArray,
        offset: Int,
        sampleRate: Int,
        volume: Float,
        speed: Float
    ): Boolean {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf * 2)
            .build()

        activeAudioTrack = track
        return try {
            track.setVolume(volume)
            runCatching {
                track.playbackParams = PlaybackParams().setSpeed(speed)
            }
            track.play()
            var cursor = offset
            val chunkSize = 4096
            while (cursor < bytes.size) {
                currentCoroutineContext().ensureActive()
                val toWrite = minOf(chunkSize, bytes.size - cursor)
                val written = track.write(bytes, cursor, toWrite)
                if (written < 0) break
                cursor += written
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "AudioTrack PCM playback failed", e)
            false
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
            if (activeAudioTrack === track) {
                activeAudioTrack = null
            }
        }
    }

    private suspend fun playViaMediaPlayer(
        bytes: ByteArray,
        lowerMime: String,
        volume: Float,
        speed: Float
    ): Boolean {
        val ext = when {
            "wav" in lowerMime -> "wav"
            "ogg" in lowerMime -> "ogg"
            else -> "mp3"
        }
        val tempFile = File.createTempFile("lucky_gemini_", ".$ext", appContext.cacheDir)
        return try {
            tempFile.writeBytes(bytes)
            suspendCancellableCoroutine { cont ->
                val player = MediaPlayer()
                activeMediaPlayer = player
                try {
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    player.setDataSource(tempFile.absolutePath)
                    player.setVolume(volume, volume)
                    player.setOnCompletionListener { mp ->
                        runCatching { mp.release() }
                        if (activeMediaPlayer === mp) activeMediaPlayer = null
                        if (cont.isActive) cont.resume(true)
                    }
                    player.setOnErrorListener { mp, _, _ ->
                        runCatching { mp.release() }
                        if (activeMediaPlayer === mp) activeMediaPlayer = null
                        if (cont.isActive) cont.resume(false)
                        true
                    }
                    cont.invokeOnCancellation {
                        runCatching {
                            if (player.isPlaying) player.stop()
                            player.release()
                        }
                        if (activeMediaPlayer === player) activeMediaPlayer = null
                    }
                    player.prepare()
                    runCatching {
                        player.playbackParams = player.playbackParams.setSpeed(speed)
                    }
                    player.start()
                } catch (e: Exception) {
                    AppLogger.w(TAG, "MediaPlayer playback failed", e)
                    runCatching { player.release() }
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                    if (cont.isActive) cont.resume(false)
                }
            }
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun speakWithPhoneVoice(
        sentences: List<String>,
        language: AppLanguage
    ) {
        if (sentences.isEmpty()) {
            _isSpeaking.value = false
            return
        }
        if (!ttsReady) {
            sentences.forEachIndexed { idx, s ->
                enqueueSentenceForStreaming(s, language, isFirstSentence = idx == 0)
            }
            return
        }
        val activeTts = tts ?: run {
            _isSpeaking.value = false
            return
        }
        runCatching {
            applyBestPhoneVoice(language)
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, LuckyVoicePolicy.FIXED_VOICE_VOLUME)
            }
            val batchId = utteranceCounter.incrementAndGet()
            val finalId = "lucky_${batchId}_s${sentences.lastIndex}"
            activeFinalUtteranceId = finalId
            _isSpeaking.value = true

            sentences.forEachIndexed { index, sentence ->
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val utteranceId = "lucky_${batchId}_s$index"
                activeTts.speak(sentence, queueMode, params, utteranceId)
                if (index < sentences.lastIndex) {
                    activeTts.playSilentUtterance(
                        LuckyVoicePolicy.SENTENCE_PAUSE_MS,
                        TextToSpeech.QUEUE_ADD,
                        "lucky_${batchId}_pause_$index"
                    )
                }
            }
        }.onFailure {
            _isSpeaking.value = false
        }
    }

    fun stop() {
        synchronized(pendingLock) { pendingEarlySentences.clear() }
        activeSpeechJob?.cancel()
        activeSpeechJob = null
        activeAudioTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            activeAudioTrack = null
        }
        activeMediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
            activeMediaPlayer = null
        }
        activeFinalUtteranceId = null
        runCatching { tts?.stop() }
        abandonSpeechFocus()
        _isSynthesizing.value = false
        _isSpeaking.value = false
    }

    fun shutdown() {
        stop()
        engineScope.cancel()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        ttsInitStarted = false
    }

    companion object {
        private const val TAG = "LuckyVoiceEngine"
        private const val GEMINI_TTS_TIMEOUT_MS = 12_000L
    }
}
