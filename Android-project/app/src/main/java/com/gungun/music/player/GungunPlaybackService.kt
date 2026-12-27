package com.gungun.music.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UnstableApi as Media3UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.gungun.music.MainActivity
import com.gungun.music.domain.model.RawStreamProvider
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

class GungunPlaybackService : MediaSessionService() {

    companion object {
        private const val CHROME_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private data class TimedHeaders(val headers: Map<String, String>, val expiresAtMs: Long)
        private data class TimedRaw(val provider: RawStreamProvider, val expiresAtMs: Long)

        private const val STREAM_ENTRY_TTL_MS = 45L * 60L * 1000L
        private val streamHeaders = ConcurrentHashMap<String, TimedHeaders>()
        private val rawStreams = ConcurrentHashMap<String, TimedRaw>()

        private fun pruneExpired() {
            val now = System.currentTimeMillis()
            streamHeaders.entries.removeIf { it.value.expiresAtMs <= now }
            rawStreams.entries.removeIf { it.value.expiresAtMs <= now }
            // Hard bound: drop oldest entries instead of clearing everything.
            while (streamHeaders.size > 64) {
                streamHeaders.entries.minByOrNull { it.value.expiresAtMs }?.let { streamHeaders.remove(it.key) }
            }
            while (rawStreams.size > 16) {
                rawStreams.entries.minByOrNull { it.value.expiresAtMs }?.let { rawStreams.remove(it.key) }
            }
        }

        /** Registers an extension raw byte stream for ExoPlayer (stereo-raw:// URL). */
        fun putRawStream(url: String, provider: RawStreamProvider) {
            if (!url.startsWith("stereo-raw://")) return
            pruneExpired()
            rawStreams[url] = TimedRaw(provider, System.currentTimeMillis() + STREAM_ENTRY_TTL_MS)
        }

        internal fun rawProviderFor(url: String): RawStreamProvider? {
            val entry = rawStreams[url] ?: return null
            if (entry.expiresAtMs <= System.currentTimeMillis()) {
                rawStreams.remove(url)
                return null
            }
            return entry.provider
        }

        internal fun headersFor(url: String): Map<String, String>? {
            val entry = streamHeaders[url] ?: return null
            if (entry.expiresAtMs <= System.currentTimeMillis()) {
                streamHeaders.remove(url)
                return null
            }
            return entry.headers
        }

        fun putStreamHeaders(url: String, headers: Map<String, String>) {
            if (!url.startsWith("https://", ignoreCase = true)) return
            pruneExpired()
            val normalized = LinkedHashMap<String, String>()
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank() &&
                    !k.contains('\r') && !k.contains('\n') &&
                    !v.contains('\r') && !v.contains('\n')
                ) {
                    normalized[k] = v
                }
            }
            val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()
            val isYouTubeHost = host == "googlevideo.com" || host.endsWith(".googlevideo.com") ||
                host == "youtube.com" || host.endsWith(".youtube.com")
            if (isYouTubeHost) {
                if (normalized.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    normalized["User-Agent"] = CHROME_USER_AGENT
                }
                if (normalized.keys.none { it.equals("Origin", ignoreCase = true) }) {
                    normalized["Origin"] = "https://music.youtube.com"
                }
                if (normalized.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    normalized["Referer"] = "https://music.youtube.com/"
                }
                if (normalized.keys.none { it.equals("Accept", ignoreCase = true) }) {
                    normalized["Accept"] = "*/*"
                }
            }
            if (normalized.isNotEmpty()) {
                streamHeaders[url] = TimedHeaders(
                    normalized, System.currentTimeMillis() + STREAM_ENTRY_TTL_MS
                )
            }
        }
    }

    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // Browser-compatible UA + per-stream headers so YouTube/CDN sources don't reject with HTTP 403
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(CHROME_USER_AGENT)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(false)

        val baseDataSourceFactory = DefaultDataSource.Factory(this, httpDataSourceFactory)
        val rawAwareFactory = DataSource.Factory {
            val delegate = baseDataSourceFactory.createDataSource()
            object : DataSource by delegate {
                private var rawSource: RawStreamDataSource? = null
                override fun open(dataSpec: DataSpec): Long {
                    val url = dataSpec.uri.toString()
                    val provider = if (url.startsWith("stereo-raw://")) rawProviderFor(url) else null
                    return if (provider != null) {
                        RawStreamDataSource(provider).also { rawSource = it }.open(dataSpec)
                    } else delegate.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    rawSource?.read(buffer, offset, length) ?: delegate.read(buffer, offset, length)
                override fun close() {
                    rawSource?.close(); rawSource = null
                    runCatching { delegate.close() }
                }
                override fun getUri(): android.net.Uri? = rawSource?.uri ?: delegate.uri
            }
        }
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(rawAwareFactory) { dataSpec: DataSpec ->
            val uriStr = dataSpec.uri.toString()
            val headers = headersFor(uriStr)
            val host = dataSpec.uri.host?.lowercase().orEmpty()
            if (!headers.isNullOrEmpty()) {
                dataSpec.withRequestHeaders(headers)
            } else if (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) {
                dataSpec.withRequestHeaders(
                    mapOf(
                        "User-Agent" to CHROME_USER_AGENT,
                        "Origin" to "https://music.youtube.com",
                        "Referer" to "https://music.youtube.com/",
                        "Accept" to "*/*"
                    )
                )
            } else {
                dataSpec
            }
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(resolvingDataSourceFactory)

        // Start playback after ~600ms of audio buffer instead of ExoPlayer's 2.5s default
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 600,
                /* bufferForPlaybackAfterRebufferMs = */ 1_500
            )
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}

/** ExoPlayer DataSource backed by an extension raw byte-stream provider. */
@OptIn(Media3UnstableApi::class)
private class RawStreamDataSource(
    private val provider: RawStreamProvider
) : BaseDataSource(false) {
    private var input: InputStream? = null
    private var remaining: Long = 0L
    private var openedUri: android.net.Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val length = if (dataSpec.length >= 0) dataSpec.length else -1L
        val (stream, total) = try {
            runBlocking { provider.provide(dataSpec.position, length) }
        } catch (t: Throwable) {
            throw IOException("Raw stream provider failed.", t)
        }
        input = stream
        openedUri = dataSpec.uri
        remaining = when {
            dataSpec.length >= 0 -> dataSpec.length
            total >= 0 -> (total - dataSpec.position).coerceAtLeast(0L)
            else -> Long.MAX_VALUE
        }
        transferStarted(dataSpec)
        return if (remaining == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        val toRead = minOf(length.toLong(), remaining).toInt()
        val read = input?.read(buffer, offset, toRead) ?: C.RESULT_END_OF_INPUT
        if (read > 0) {
            remaining -= read
            bytesTransferred(read)
        }
        return read
    }

    override fun getUri(): android.net.Uri? = openedUri

    override fun close() {
        runCatching { input?.close() }
        input = null
        openedUri = null
        transferEnded()
    }
}
