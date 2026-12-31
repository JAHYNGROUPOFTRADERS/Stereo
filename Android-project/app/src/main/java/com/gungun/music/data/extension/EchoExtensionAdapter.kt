package com.gungun.music.data.extension

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import com.gungun.music.data.security.SecureCredentialStore
import com.gungun.music.domain.model.RawStreamProvider
import com.gungun.music.domain.model.ResolvedStream
import com.gungun.music.domain.model.SourceCollection
import com.gungun.music.domain.model.SourceShelf
import com.gungun.music.domain.model.SourceType
import com.gungun.music.domain.model.Track
import com.gungun.music.domain.model.LyricLine
import com.gungun.music.domain.model.TrackChapterInfo
import com.gungun.music.domain.model.TrackLyrics
import com.gungun.music.extension.GungunMusicExtension
import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.clients.PlaylistClient
import dev.brahmkshatriya.echo.common.clients.SearchFeedClient
import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.clients.LyricsClient
import dev.brahmkshatriya.echo.common.clients.QuickSearchClient
import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.clients.SaveClient
import dev.brahmkshatriya.echo.common.clients.ShareClient
import dev.brahmkshatriya.echo.common.clients.TrackChapterClient
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.helpers.ClientException
import dev.brahmkshatriya.echo.common.helpers.WebViewRequest
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.clients.SettingsChangeListenerClient
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.SettingCategory
import dev.brahmkshatriya.echo.common.settings.SettingList
import dev.brahmkshatriya.echo.common.settings.SettingMultipleChoice
import dev.brahmkshatriya.echo.common.settings.SettingOnClick
import dev.brahmkshatriya.echo.common.settings.SettingSlider
import dev.brahmkshatriya.echo.common.settings.SettingSwitch
import dev.brahmkshatriya.echo.common.settings.SettingTextInput
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import dev.brahmkshatriya.echo.common.models.Track as EchoTrack

/**
 * Adapts an Echo-format [ExtensionClient] (`.eapk` / `.apk`) to Stereo's
 * [GungunMusicExtension] interface so Echo music extensions run inside Stereo.
 */
class EchoExtensionAdapter(
    override val id: String,
    override val displayName: String,
    private val client: ExtensionClient
) : GungunMusicExtension {

    private val initMutex = Mutex()
    private var initialized = false
    private var credentialStore: SecureCredentialStore? = null

    val supportsWebViewLogin: Boolean
        get() = client is LoginClient.WebView

    val supportsLibraryFeed: Boolean
        get() = client is LibraryFeedClient

    // Keeps full Echo Track/Playlist/Album objects so loadTrack/loadTracks receive
    // the exact data and extras produced by the extension.
    private data class CachedStream(
        val stream: ResolvedStream,
        val expiresAtMs: Long
    )

    private val echoTrackCache = ConcurrentHashMap<String, EchoTrack>()
    private val resolvedStreamCache = ConcurrentHashMap<String, CachedStream>()
    private val echoPlaylistCache = ConcurrentHashMap<String, Playlist>()
    private val echoAlbumCache = ConcurrentHashMap<String, Album>()

    override fun onAttach(context: Context) {
        val store = SecureCredentialStore.forExtension(context.applicationContext, id)
        credentialStore = store
        runCatching { client.setSettings(SecureEchoSettings(store)) }
        (client as? LoginClient)?.let { loginClient ->
            restoreSavedUser()?.let { saved ->
                runCatching { loginClient.setLoginUser(saved) }
            }
        }
    }

    override fun onDetach() {
        echoTrackCache.clear()
        resolvedStreamCache.clear()
        echoPlaylistCache.clear()
        echoAlbumCache.clear()
        initialized = false
    }

    /** Clears any cached stream URL for [trackId] so the next resolve fetches a fresh URL. */
    fun invalidateStreamCache(trackId: String) {
        resolvedStreamCache.remove(trackId)
        echoTrackCache.remove(trackId)
    }

    fun getWebViewLoginRequest(): WebViewRequest<List<User>>? {
        val loginClient = client as? LoginClient.WebView ?: return null
        LoginGuard.missingConfigMessage(id, credentialStore?.getString(LoginGuard.CLIENT_ID_KEY))
            ?.let { throw IllegalStateException(it) }
        return loginClient.webViewRequest
    }

    /** Settings this source declares (e.g. Spotify Client ID), with current values. */
    suspend fun settingItems(): List<ExtensionSettingItem> {
        ensureInitialized()
        val store = credentialStore
        val declared = runCatching { client.getSettingItems() }.getOrDefault(emptyList())
        val out = mutableListOf<ExtensionSettingItem>()
        fun addAll(items: List<Setting>) {
            for (item in items) {
                when (item) {
                    is SettingCategory -> {
                        out += ExtensionSettingItem(item.key, item.title, null, ExtensionSettingKind.CATEGORY)
                        addAll(item.items)
                    }
                    is SettingTextInput -> out += ExtensionSettingItem(
                        key = item.key, title = item.title, summary = item.summary,
                        kind = ExtensionSettingKind.TEXT,
                        textValue = store?.getString(item.key) ?: item.defaultValue.orEmpty()
                    )
                    is SettingSwitch -> out += ExtensionSettingItem(
                        key = item.key, title = item.title, summary = item.summary,
                        kind = ExtensionSettingKind.SWITCH,
                        boolValue = store?.getBoolean(item.key) ?: item.defaultValue
                    )
                    is SettingList -> {
                        val current = store?.getString(item.key)
                        val idx = item.entryValues.indexOf(current)
                            .takeIf { it >= 0 } ?: item.defaultEntryIndex ?: 0
                        out += ExtensionSettingItem(
                            key = item.key, title = item.title, summary = item.summary,
                            kind = ExtensionSettingKind.LIST,
                            entryTitles = item.entryTitles, entryValues = item.entryValues,
                            selectedIndices = setOf(idx)
                        )
                    }
                    is SettingSlider -> out += ExtensionSettingItem(
                        key = item.key, title = item.title, summary = item.summary,
                        kind = ExtensionSettingKind.SLIDER,
                        intValue = store?.getInt(item.key) ?: item.defaultValue ?: item.from,
                        rangeFrom = item.from, rangeTo = item.to
                    )
                    is SettingMultipleChoice -> {
                        val stored = store?.getStringSet(item.key)
                        val selected = if (stored != null) {
                            item.entryValues.mapIndexedNotNull { i, v -> i.takeIf { v in stored } }.toSet()
                        } else item.defaultEntryIndices.orEmpty()
                        out += ExtensionSettingItem(
                            key = item.key, title = item.title, summary = item.summary,
                            kind = ExtensionSettingKind.MULTIPLE_CHOICE,
                            entryTitles = item.entryTitles, entryValues = item.entryValues,
                            selectedIndices = selected
                        )
                    }
                    is SettingOnClick -> out += ExtensionSettingItem(
                        key = item.key, title = item.title, summary = item.summary,
                        kind = ExtensionSettingKind.ACTION
                    )
                    else -> Unit
                }
            }
        }
        addAll(declared)
        return out
    }

    /** Returns false when the value could not be persisted (e.g. Keystore failure). */
    suspend fun updateSetting(item: ExtensionSettingItem): Boolean {
        val store = credentialStore ?: return false
        val saved = when (item.kind) {
            ExtensionSettingKind.TEXT -> store.putString(item.key, item.textValue.trim())
            ExtensionSettingKind.SWITCH -> store.putBoolean(item.key, item.boolValue)
            ExtensionSettingKind.SLIDER -> store.putInt(item.key, item.intValue)
            ExtensionSettingKind.LIST -> item.selectedIndices.firstOrNull()
                ?.let { idx -> item.entryValues.getOrNull(idx)?.let { store.putString(item.key, it) } }
                ?: false
            ExtensionSettingKind.MULTIPLE_CHOICE -> store.putStringSet(
                item.key,
                item.selectedIndices.mapNotNull { item.entryValues.getOrNull(it) }.toSet()
            )
            else -> return true
        }
        resolvedStreamCache.clear()
        (client as? SettingsChangeListenerClient)?.let { listener ->
            runCatching { listener.onSettingsChanged(SecureEchoSettings(store), item.key) }
        }
        return saved
    }

    suspend fun clickSetting(key: String) {
        ensureInitialized()
        val declared = runCatching { client.getSettingItems() }.getOrDefault(emptyList())
        fun find(items: List<Setting>): SettingOnClick? {
            for (item in items) {
                if (item is SettingOnClick && item.key == key) return item
                if (item is SettingCategory) find(item.items)?.let { return it }
            }
            return null
        }
        val action = find(declared)
            ?: throw IllegalStateException("This action is not available for $displayName.")
        action.onClick.invoke()
    }

    suspend fun setLoginUser(user: User?) {
        ensureInitialized()
        val loginClient = client as? LoginClient ?: return
        loginClient.setLoginUser(user)
        saveUser(user)
        if (user == null) {
            // Clear only this extension's WebView cookies on logout so other sources stay signed in.
            clearScopedCookies()
        }
    }

    fun clearCookiesForUninstall() = clearScopedCookies()

    private fun clearScopedCookies() {
        runCatching {
            // Do NOT read webViewRequest here: for Spotify it throws when no
            // Client ID is set and regenerates PKCE state on every access.
            // Derive the origins to clear from the extension id only.
            val key = id.lowercase()
            val origins = buildSet {
                when {
                    key.contains("youtube") -> {
                        add("https://music.youtube.com")
                        add("https://www.youtube.com")
                    }
                    key.contains("spotify") -> {
                        add("https://accounts.spotify.com")
                        add("https://open.spotify.com")
                        add("https://www.spotify.com")
                    }
                }
            }
            if (origins.isEmpty()) return
            val cm = CookieManager.getInstance()
            for (origin in origins) {
                val raw = cm.getCookie(origin).orEmpty()
                raw.split(";").forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                    }
                }
            }
            cm.flush()
        }
    }

    suspend fun getCurrentUser(): User? {
        ensureInitialized()
        val loginClient = client as? LoginClient ?: return null
        return runCatching { loginClient.getCurrentUser() }.getOrNull() ?: restoreSavedUser()
    }

    private fun saveUser(user: User?) {
        val store = credentialStore ?: return
        if (user == null) {
            store.remove(KEY_SAVED_USER)
            return
        }
        val json = JSONObject().apply {
            put("id", user.id)
            put("name", user.name)
            user.subtitle?.let { put("subtitle", it) }
            if (user.extras.isNotEmpty()) {
                val extrasObj = JSONObject()
                user.extras.forEach { (k, v) -> extrasObj.put(k, v) }
                put("extras", extrasObj)
            }
        }
        store.putString(KEY_SAVED_USER, json.toString())
    }

    private fun restoreSavedUser(): User? {
        val raw = credentialStore?.getString(KEY_SAVED_USER) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val extras = HashMap<String, String>()
            json.optJSONObject("extras")?.let { obj ->
                obj.keys().forEach { k -> extras[k] = obj.optString(k) }
            }
            User(
                id = json.getString("id"),
                name = json.optString("name", ""),
                subtitle = json.optString("subtitle").takeIf { it.isNotBlank() },
                extras = extras
            )
        }.getOrNull()
    }

    private suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            runCatching { client.onInitialize() }
            (client as? LoginClient)?.let { loginClient ->
                restoreSavedUser()?.let { saved ->
                    runCatching { loginClient.setLoginUser(saved) }
                }
            }
            runCatching { client.onExtensionSelected() }
            initialized = true
        }
    }

    companion object {
        private const val KEY_SAVED_USER = "__gungun_saved_user__"
        // Spotify Connect extension setting: start device playback on load.
        private const val KEY_START_ON_LOAD = "start_on_load"
    }

    override suspend fun getTrending(limit: Int): List<Track> {
        ensureInitialized()
        val homeClient = client as? HomeFeedClient
            ?: throw IllegalStateException("$displayName does not provide a home feed.")
        val feed = homeClient.loadHomeFeed()
        val tracks = collectTracksFromFeed(feed, limit, preferSongsTab = false)
        return tracks.map { toGungunTrack(it) }
    }

    override suspend fun search(query: String, limit: Int): List<Track> {
        ensureInitialized()
        val searchClient = client as? SearchFeedClient
            ?: throw IllegalStateException("$displayName does not support search.")
        val feed = searchClient.loadSearchFeed(query)
        val tracks = collectTracksFromFeed(feed, limit, preferSongsTab = true)
        return tracks.map { toGungunTrack(it) }
    }

    override suspend fun resolveStreamUrl(track: Track): String {
        return resolveStreamWithHeaders(track).url
    }

    /** Resolves both the playable URL and any required HTTP headers for [track]. */
    suspend fun resolveStreamWithHeaders(track: Track): ResolvedStream {
        val nowWallMs = System.currentTimeMillis()
        resolvedStreamCache[track.id]?.let { cached ->
            if (cached.expiresAtMs > nowWallMs) {
                Log.d("StereoPerf", "[$id] resolve cache hit (0 ms)")
                return cached.stream
            } else {
                resolvedStreamCache.remove(track.id)
            }
        }

        val totalStart = SystemClock.elapsedRealtime()
        ensureInitialized()
        val trackClient = client as? TrackClient
            ?: throw IllegalStateException("$displayName cannot resolve stream URLs.")

        val cachedEchoTrack = echoTrackCache[track.id]
        val loadedTrack = if (cachedEchoTrack != null && cachedEchoTrack.streamables.isNotEmpty()) {
            Log.d("StereoPerf", "[$id] loadTrack cache hit")
            cachedEchoTrack
        } else {
            val t0 = SystemClock.elapsedRealtime()
            val echoTrack = cachedEchoTrack ?: EchoTrack(
                id = track.id,
                title = track.title
            )
            val fetched = trackClient.loadTrack(echoTrack, isDownload = false)
            echoTrackCache[track.id] = fetched
            Log.d("StereoPerf", "[$id] loadTrack took ${SystemClock.elapsedRealtime() - t0} ms")
            fetched
        }

        val serverStreamables = loadedTrack.streamables
            .filter { it.type == Streamable.MediaType.Server }
            .sortedByDescending { it.quality }

        if (serverStreamables.isEmpty()) {
            throw IllegalStateException("$displayName returned no playable audio streams for \"${track.title}\".")
        }

        // Order streamables so audible audio is tried before a silent
        // Spotify Connect stream. Loading the Connect streamable can start
        // playback on a Connect device, so it is only loaded first when the
        // user enabled the extension's start-on-load option; otherwise the
        // HTTPS preview (when offered) plays inside Stereo with sound.
        val connectStartEnabled = SpotifySourceIds.isSpotifyId(id) &&
            credentialStore?.getBoolean(KEY_START_ON_LOAD) == true
        val orderedIds = StreamSelectionLogic.orderCandidates(
            serverStreamables.map {
                StreamSelectionLogic.Candidate(it.id, it.title, it.quality)
            },
            connectStartEnabled = connectStartEnabled
        ).map { it.id }
        val orderedStreamables = orderedIds.mapNotNull { candidateId ->
            serverStreamables.firstOrNull { it.id == candidateId }
        }.ifEmpty { serverStreamables }

        var lastError: Throwable? = null
        // A Raw source is only a fallback: keep looking for a playable HTTPS
        // source in later streamables before settling for Raw (which for
        // Spotify Connect is silent in Stereo).
        var rawFallback: ResolvedStream? = null
        var sawConnectOnly = false
        for ((idx, streamable) in orderedStreamables.withIndex()) {
            val candidate = StreamSelectionLogic.Candidate(
                streamable.id, streamable.title, streamable.quality
            )
            val isConnect = StreamSelectionLogic.isConnectCandidate(candidate)
            if (isConnect && !connectStartEnabled && SpotifySourceIds.isSpotifyId(id)) {
                // The Connect stream is silent inside Stereo and start-on-load
                // is off, so loading/playing it can only produce silence
                // (even when a preview attempt already failed). Skip it and
                // explain instead of pretending the track is playing.
                sawConnectOnly = true
                continue
            }
            val t1 = SystemClock.elapsedRealtime()
            try {
                val media = withTimeout(25_000L) {
                    trackClient.loadStreamableMedia(streamable, isDownload = false)
                }
                if (media is Streamable.Media.Server) {
                    val bestHttp = media.sources
                        .filterIsInstance<Streamable.Source.Http>()
                        .filter { !it.isVideo && !it.isLive }
                        .filter {
                            it.request.url.startsWith("https://")
                        }
                        .sortedWith(
                            compareByDescending<Streamable.Source.Http> { isPreferredM4a(it) }
                                .thenByDescending { it.quality }
                        )
                        .firstOrNull()
                    if (bestHttp != null) {
                        val resolved = ResolvedStream(
                            url = bestHttp.request.url,
                            headers = bestHttp.request.headers
                        )
                        resolvedStreamCache[track.id] = CachedStream(
                            stream = resolved,
                            expiresAtMs = System.currentTimeMillis() + 30L * 60L * 1000L
                        )
                        Log.d(
                            "StereoPerf",
                            "[$id] loadStreamableMedia #$idx (q=${streamable.quality}) took ${SystemClock.elapsedRealtime() - t1} ms, total=${SystemClock.elapsedRealtime() - totalStart} ms"
                        )
                        return resolved
                    }
                    val raw = media.sources
                        .filterIsInstance<Streamable.Source.Raw>()
                        .filter { !it.isVideo && !it.isLive && it.streamProvider != null }
                        .maxByOrNull { it.quality }
                    if (raw != null && rawFallback == null) {
                        val provider = raw.streamProvider!!
                        rawFallback = ResolvedStream(
                            url = "stereo-raw://$id/${java.util.UUID.randomUUID()}",
                            rawProvider = object : RawStreamProvider {
                                override suspend fun provide(
                                    position: Long,
                                    length: Long
                                ): Pair<java.io.InputStream, Long> =
                                    provider.provide(position, length)
                            }
                        )
                        // Connect Raw with start-on-load on is the user's
                        // explicit choice: use it now, do not load previews.
                        if (isConnect && connectStartEnabled) return rawFallback
                    }
                }
                Log.d("StereoPerf", "[$id] loadStreamableMedia #$idx returned no HTTP audio (${SystemClock.elapsedRealtime() - t1} ms)")
            } catch (t: Throwable) {
                lastError = t
                Log.w("StereoPerf", "[$id] loadStreamableMedia #$idx failed after ${SystemClock.elapsedRealtime() - t1} ms (${t.javaClass.simpleName})")
            }
        }
        // Raw fallback is intentionally not cached: providers can be
        // stateful (Connect) and a cached silent stream poisoned retries.
        rawFallback?.let { return it }
        if (sawConnectOnly) {
            throw IllegalStateException(
                "No playable preview was available, and Spotify Connect needs an active " +
                    "Spotify device. Open Spotify and play " +
                    "anything once, enable \"Start Connect playback on track load\" in this " +
                    "source's Settings, or switch Playback mode to Preview."
            )
        }
        throw IllegalStateException(
            lastError?.message ?: "$displayName returned no HTTP audio URL for \"${track.title}\".",
            lastError
        )
    }

    /** Loads structured shelves (tracks + playlists/albums) from HomeFeedClient. */
    suspend fun loadHomeShelves(limitPerShelf: Int = 20): List<SourceShelf> {
        ensureInitialized()
        val homeClient = client as? HomeFeedClient ?: return emptyList()
        val feed = homeClient.loadHomeFeed()
        return extractShelvesFromFeed(feed, limitPerShelf)
    }

    /** Loads user's library/playlists when signed in (LibraryFeedClient). */
    suspend fun loadLibraryShelves(limitPerShelf: Int = 20): List<SourceShelf> {
        ensureInitialized()
        val libClient = client as? LibraryFeedClient ?: return emptyList()
        val feed = libClient.loadLibraryFeed()
        return extractShelvesFromFeed(feed, limitPerShelf)
    }

    /** Loads tracks inside a tapped [SourceCollection] (playlist or album). */
    suspend fun loadCollectionTracks(collection: SourceCollection): List<Track> {
        ensureInitialized()
        val feed: Feed<EchoTrack>? = if (collection.isPlaylist) {
            val playlistClient = client as? PlaylistClient ?: return emptyList()
            val pl = echoPlaylistCache[collection.id] ?: Playlist(id = collection.id, title = collection.title, isEditable = false)
            val loadedPl = runCatching { playlistClient.loadPlaylist(pl) }.getOrDefault(pl)
            echoPlaylistCache[collection.id] = loadedPl
            runCatching { playlistClient.loadTracks(loadedPl) }.getOrNull()
        } else {
            val albumClient = client as? AlbumClient ?: return emptyList()
            val al = echoAlbumCache[collection.id] ?: Album(id = collection.id, title = collection.title)
            val loadedAl = runCatching { albumClient.loadAlbum(al) }.getOrDefault(al)
            echoAlbumCache[collection.id] = loadedAl
            runCatching { albumClient.loadTracks(loadedAl) }.getOrNull()
        }
        val tracks = if (feed != null) {
            val tab = feed.notSortTabs.firstOrNull()
            loadAllPages(feed, tab, maxPages = 20)
        } else {
            emptyList()
        }
        return tracks.map {
            echoTrackCache[it.id] = it
            toGungunTrack(it)
        }
    }

    private fun Throwable.isAuthError(): Boolean = generateSequence(this) { it.cause }.any {
        it is ClientException.LoginRequired || it is ClientException.Unauthorized
    }

    private suspend fun <T : Any> loadAllPages(
        feed: Feed<T>,
        tab: Tab?,
        maxPages: Int
    ): List<T> {
        val data = runCatching { feed.getPagedData(tab) }.getOrElse { t ->
            if (t.isAuthError()) throw t
            return emptyList()
        }
        val result = ArrayList<T>()
        val seenTokens = HashSet<String>()
        var continuation: String? = null
        repeat(maxPages) {
            val page = runCatching { data.pagedData.loadPage(continuation) }.getOrElse { t ->
                if (t.isAuthError()) throw t
                return result
            }
            if (page.data.isEmpty()) return result
            result += page.data
            val next = page.continuation?.takeIf { it.isNotBlank() } ?: return result
            if (!seenTokens.add(next)) return result
            continuation = next
        }
        return result
    }

    /**
     * Resolves a shared Spotify link (track, album, playlist, artist or Liked Songs)
     * into a Stereo collection and its playable tracks.
     */
    suspend fun loadLinkContent(url: String): Pair<SourceCollection?, List<Track>>? {
        ensureInitialized()
        val (type, rawId) = parseSpotifyLink(url) ?: return null
        val uri = when {
            rawId.startsWith("spotify:") -> rawId
            type == "collection" -> "spotify:collection:$rawId"
            else -> "spotify:$type:$rawId"
        }
        return when (type) {
            "track" -> {
                val trackClient = client as? TrackClient ?: return null
                val loaded = runCatching {
                    trackClient.loadTrack(EchoTrack(id = uri, title = ""), isDownload = false)
                }.getOrElse { t ->
                    if (t.isAuthError()) throw t
                    return null
                }
                echoTrackCache[loaded.id] = loaded
                null to listOf(toGungunTrack(loaded))
            }
            "playlist", "collection" -> {
                val playlistClient = client as? PlaylistClient ?: return null
                val fallbackTitle = if (type == "collection") "Liked Songs" else "Spotify Playlist"
                val stub = Playlist(id = uri, title = fallbackTitle, isEditable = false)
                val loaded = runCatching { playlistClient.loadPlaylist(stub) }.getOrElse { t ->
                    if (t.isAuthError()) throw t
                    stub
                }
                echoPlaylistCache[loaded.id] = loaded
                val feed = playlistClient.loadTracks(loaded)
                val echoTracks = if (feed != null) {
                    loadAllPages(feed, feed.notSortTabs.firstOrNull(), maxPages = 40)
                } else {
                    emptyList()
                }
                if (echoTracks.isEmpty()) {
                    null
                } else {
                    echoTracks.forEach { echoTrackCache[it.id] = it }
                    val collection = SourceCollection(
                        id = loaded.id,
                        title = loaded.title.ifBlank { fallbackTitle },
                        subtitle = loaded.subtitle ?: loaded.authors.joinToString(", ") { it.name }.takeIf { it.isNotBlank() },
                        artworkUri = loaded.cover.toUrlOrNull(),
                        isPlaylist = true,
                        extensionId = id
                    )
                    collection to echoTracks.map { toGungunTrack(it) }
                }
            }
            "album" -> {
                val albumClient = client as? AlbumClient ?: return null
                val stub = Album(id = uri, title = "")
                val loaded = runCatching { albumClient.loadAlbum(stub) }.getOrElse { t ->
                    if (t.isAuthError()) throw t
                    stub
                }
                echoAlbumCache[loaded.id] = loaded
                val feed = albumClient.loadTracks(loaded)
                val echoTracks = if (feed != null) {
                    loadAllPages(feed, feed.notSortTabs.firstOrNull(), maxPages = 20)
                } else {
                    emptyList()
                }
                if (echoTracks.isEmpty()) {
                    null
                } else {
                    echoTracks.forEach { echoTrackCache[it.id] = it }
                    val collection = SourceCollection(
                        id = loaded.id,
                        title = loaded.title.ifBlank { "Spotify Album" },
                        subtitle = loaded.subtitle ?: loaded.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() },
                        artworkUri = loaded.cover.toUrlOrNull(),
                        isPlaylist = false,
                        extensionId = id
                    )
                    collection to echoTracks.map { toGungunTrack(it) }
                }
            }
            "artist" -> {
                val artistClient = client as? ArtistClient ?: return null
                val stub = Artist(id = uri, name = "")
                val loaded = runCatching { artistClient.loadArtist(stub) }.getOrDefault(stub)
                val feed = artistClient.loadFeed(loaded) ?: return null
                val shelvesInFeed = loadAllPages(feed, feed.notSortTabs.firstOrNull(), maxPages = 2)
                val echoTracks = ArrayList<EchoTrack>()
                for (shelf in shelvesInFeed) {
                    when (shelf) {
                        is Shelf.Lists.Tracks -> echoTracks += shelf.list
                        is Shelf.Lists.Items -> echoTracks += shelf.list.filterIsInstance<EchoTrack>()
                        is Shelf.Item -> (shelf.media as? EchoTrack)?.let { echoTracks += it }
                        else -> Unit
                    }
                    if (echoTracks.size >= 50) break
                }
                if (echoTracks.isEmpty()) {
                    null
                } else {
                    val chosen = echoTracks.distinctBy { it.id }.take(50)
                    chosen.forEach { echoTrackCache[it.id] = it }
                    null to chosen.map { toGungunTrack(it) }
                }
            }
            else -> null
        }
    }

    /** Extracts a Spotify entity type and id from a URL or `spotify:` URI. */
    private fun parseSpotifyLink(input: String): Pair<String, String>? {
        val text = input.trim()
        val uriMatch = Regex(
            "spotify:(track|album|playlist|artist|collection):([A-Za-z0-9:_-]+)",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (uriMatch != null) {
            return uriMatch.groupValues[1].lowercase() to uriMatch.groupValues[2]
        }
        val url = Regex("https?://[^\\s\"'<>]+").find(text)?.value ?: text
        val parsed = android.net.Uri.parse(url)
        val host = parsed.host?.lowercase().orEmpty()
        if (host != "open.spotify.com" && !host.endsWith(".spotify.com")) return null
        val segments = parsed.pathSegments.filter { it.isNotBlank() }
        val types = setOf("track", "album", "playlist", "artist", "collection")
        val typeIndex = segments.indexOfFirst { it.lowercase() in types }
        if (typeIndex < 0 || typeIndex + 1 >= segments.size) return null
        val type = segments[typeIndex].lowercase()
        var entityId = segments[typeIndex + 1]
        if (type == "collection") entityId = "tracks"
        return type to entityId
    }

    private suspend fun extractShelvesFromFeed(feed: Feed<Shelf>, limitPerShelf: Int): List<SourceShelf> {
        val shelves = ArrayList<SourceShelf>()
        val tabs = if (feed.notSortTabs.isEmpty()) listOf<Tab?>(null) else feed.notSortTabs.take(3)

        fun addItem(
            item: Any,
            tracks: MutableList<Track>,
            collections: MutableList<SourceCollection>
        ) {
            when (item) {
                is EchoTrack -> {
                    echoTrackCache[item.id] = item
                    tracks += toGungunTrack(item)
                }
                is Playlist -> {
                    echoPlaylistCache[item.id] = item
                    collections += SourceCollection(
                        id = item.id,
                        title = item.title,
                        subtitle = item.subtitle ?: item.authors.joinToString(", ") { it.name }.takeIf { it.isNotBlank() },
                        artworkUri = item.cover.toUrlOrNull(),
                        isPlaylist = true,
                        extensionId = id
                    )
                }
                is Album -> {
                    echoAlbumCache[item.id] = item
                    collections += SourceCollection(
                        id = item.id,
                        title = item.title,
                        subtitle = item.subtitle ?: item.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() },
                        artworkUri = item.cover.toUrlOrNull(),
                        isPlaylist = false,
                        extensionId = id
                    )
                }
                else -> Unit
            }
        }

        suspend fun addShelf(shelf: Shelf, depth: Int) {
            when (shelf) {
                is Shelf.Lists.Tracks -> {
                    val tracks = shelf.list.take(limitPerShelf).map { t ->
                        echoTrackCache[t.id] = t
                        toGungunTrack(t)
                    }
                    if (tracks.isNotEmpty()) {
                        shelves += SourceShelf(id = shelf.id, title = shelf.title, tracks = tracks)
                    }
                }
                is Shelf.Lists.Items -> {
                    val tracks = ArrayList<Track>()
                    val collections = ArrayList<SourceCollection>()
                    for (item in shelf.list.take(limitPerShelf)) {
                        addItem(item, tracks, collections)
                    }
                    if (tracks.isNotEmpty() || collections.isNotEmpty()) {
                        shelves += SourceShelf(
                            id = shelf.id,
                            title = shelf.title,
                            tracks = tracks,
                            collections = collections
                        )
                    }
                }
                is Shelf.Item -> {
                    // Spotify returns Recently Played items as single Shelf.Item entries.
                    val tracks = ArrayList<Track>()
                    val collections = ArrayList<SourceCollection>()
                    addItem(shelf.media, tracks, collections)
                    if (tracks.isNotEmpty()) {
                        val existing = shelves.firstOrNull { it.id == "gungun_recent_items" }
                        if (existing != null) {
                            shelves[shelves.indexOf(existing)] = existing.copy(
                                tracks = (existing.tracks + tracks).distinctBy { it.id }.take(limitPerShelf)
                            )
                        } else {
                            shelves += SourceShelf(
                                id = "gungun_recent_items",
                                title = "Recently Played",
                                tracks = tracks.take(limitPerShelf)
                            )
                        }
                    }
                    if (collections.isNotEmpty()) {
                        shelves += SourceShelf(
                            id = shelf.id,
                            title = shelf.title.ifBlank { "More from your account" },
                            collections = collections.take(limitPerShelf)
                        )
                    }
                }
                is Shelf.Lists.Categories -> {
                    if (depth < 1) {
                        for (category in shelf.list.take(4)) {
                            val catFeed = category.feed ?: continue
                            val nested = loadAllPages(
                                catFeed,
                                catFeed.notSortTabs.firstOrNull(),
                                maxPages = 1
                            )
                            for (inner in nested) addShelf(inner, depth + 1)
                        }
                    }
                }
                is Shelf.Category -> {
                    if (depth < 1) {
                        val catFeed = shelf.feed ?: return
                        val nested = loadAllPages(
                            catFeed,
                            catFeed.notSortTabs.firstOrNull(),
                            maxPages = 1
                        )
                        for (inner in nested) addShelf(inner, depth + 1)
                    }
                }
                else -> Unit
            }
        }

        for (tab in tabs) {
            val shelvesInTab = loadAllPages(feed, tab, maxPages = 5)
            for (shelf in shelvesInTab) {
                addShelf(shelf, 0)
            }
        }
        return shelves
    }

    private fun isPreferredM4a(source: Streamable.Source.Http): Boolean {
        val url = source.request.url.lowercase()
        val title = source.title?.lowercase().orEmpty()
        if (title.contains("m4a") || title.contains("mp4") || title.contains("aac")) return true
        if (url.contains("mime=audio%2fmp4") || url.contains("mime=audio/mp4")) return true
        if (url.contains("itag=140") || url.contains("itag=141") || url.contains("itag=139") ||
            url.contains("itag=256") || url.contains("itag=258")
        ) return true
        val cleanPath = url.substringBefore('?')
        return cleanPath.endsWith(".m4a") || cleanPath.endsWith(".mp4") || cleanPath.endsWith(".aac")
    }

    private fun ImageHolder?.toUrlOrNull(): String? = when (this) {
        is ImageHolder.NetworkRequestImageHolder -> request.url
        is ImageHolder.ResourceUriImageHolder -> uri
        else -> null
    }

    /** Resolves the full Echo Track and first playable Server media for EchoDown. */
    suspend fun resolveEchoTrackAndServer(track: Track): Pair<EchoTrack, Streamable.Media.Server>? {
        ensureInitialized()
        val trackClient = client as? TrackClient ?: return null
        val echoTrack = echoTrackCache[track.id] ?: EchoTrack(
            id = track.id,
            title = track.title
        )
        val loadedTrack = runCatching { trackClient.loadTrack(echoTrack, isDownload = true) }
            .getOrElse { trackClient.loadTrack(echoTrack, isDownload = false) }
        echoTrackCache[track.id] = loadedTrack

        val serverStreamables = loadedTrack.streamables
            .filter { it.type == Streamable.MediaType.Server }
            .sortedByDescending { it.quality }
        for (streamable in serverStreamables) {
            val media = runCatching { trackClient.loadStreamableMedia(streamable, isDownload = true) }
                .getOrNull() ?: continue
            if (media is Streamable.Media.Server && media.sources.isNotEmpty()) {
                return loadedTrack to media
            }
        }
        return null
    }

    private suspend fun collectTracksFromFeed(
        feed: Feed<Shelf>,
        limit: Int,
        preferSongsTab: Boolean
    ): List<EchoTrack> {
        val result = ArrayList<EchoTrack>()
        val seenIds = HashSet<String>()

        fun addTrack(t: EchoTrack) {
            if (result.size >= limit) return
            if (t.id.isNotBlank() && seenIds.add(t.id)) {
                echoTrackCache[t.id] = t
                result += t
            }
        }

        fun extractFromShelf(shelf: Shelf) {
            if (result.size >= limit) return
            when (shelf) {
                is Shelf.Lists.Tracks -> shelf.list.forEach(::addTrack)
                is Shelf.Lists.Items -> shelf.list.forEach { item ->
                    if (item is EchoTrack) addTrack(item)
                }
                is Shelf.Item -> {
                    if (shelf.media is EchoTrack) addTrack(shelf.media as EchoTrack)
                }
                else -> Unit
            }
        }

        val tabsToLoad: List<Tab?> = if (feed.notSortTabs.isEmpty()) {
            listOf(null)
        } else if (preferSongsTab) {
            val songTabs = feed.notSortTabs.filter {
                val t = it.title.lowercase()
                t.contains("song") || t.contains("track") || t.contains("music") || t.contains("all")
            }
            if (songTabs.isNotEmpty()) songTabs else feed.notSortTabs
        } else {
            feed.notSortTabs
        }

        for (tab in tabsToLoad) {
            if (result.size >= limit) break
            val data = runCatching { feed.getPagedData(tab) }.getOrNull() ?: continue
            val page = runCatching { data.pagedData.loadPage(null) }.getOrNull() ?: continue
            page.data.forEach(::extractFromShelf)
        }

        return result
    }

    private fun toGungunTrack(echo: EchoTrack): Track {
        val artistText = echo.artists.joinToString(", ") { it.name }
            .ifBlank { echo.subtitle.orEmpty() }
            .ifBlank { displayName }
        val albumTitle = echo.album?.title.orEmpty()
        val artworkUrl = when (val cover = echo.cover) {
            is ImageHolder.NetworkRequestImageHolder -> cover.request.url
            is ImageHolder.ResourceUriImageHolder -> cover.uri
            else -> null
        }
        return Track(
            id = echo.id,
            sourceType = SourceType.EXTENSION,
            extensionId = id,
            externalId = echo.id,
            title = echo.title,
            artist = artistText,
            album = albumTitle,
            artworkUri = artworkUrl,
            durationMs = echo.duration ?: 0L,
            mediaUri = "gungun-extension://$id/${echo.id}",
            genre = echo.genres.firstOrNull().orEmpty(),
            isAvailable = true,
            isStreamable = true
        )
    }


    // ---- Echo clients added in 2.9 (Lyrics/Radio/QuickSearch/Like/Save/Share/Chapters) ----

    val supportsLyrics: Boolean get() = client is LyricsClient
    val supportsRadio: Boolean get() = client is RadioClient
    val supportsQuickSearch: Boolean get() = client is QuickSearchClient
    val supportsLike: Boolean get() = client is LikeClient
    val supportsSave: Boolean get() = client is SaveClient
    val supportsShare: Boolean get() = client is ShareClient
    val supportsChapters: Boolean get() = client is TrackChapterClient

    private fun echoItemFor(track: Track): EchoMediaItem =
        echoTrackCache[track.externalId ?: track.id]
            ?: echoTrackCache[track.id]
            ?: EchoTrack(id = track.externalId ?: track.id, title = track.title)

    /** Lyrics via this extension's Echo LyricsClient; null when unsupported/none found. */
    suspend fun loadLyrics(track: Track): TrackLyrics? {
        ensureInitialized()
        val lyricsClient = client as? LyricsClient ?: return null
        val echoTrack = echoItemFor(track) as? EchoTrack ?: return null
        val query = listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ")
        val feed = lyricsClient.searchTrackLyrics(query, echoTrack)
        val candidates = loadAllPages(feed, feed.notSortTabs.firstOrNull(), maxPages = 1)
        val first = candidates.firstOrNull() ?: return null
        val loaded = runCatching { lyricsClient.loadLyrics(first) }.getOrDefault(first)
        return loaded.toTrackLyrics()
    }

    private fun Lyrics.toTrackLyrics(): TrackLyrics {
        val lines = when (val lyric = lyrics) {
            is Lyrics.Timed -> lyric.list.map { LyricLine(it.text, it.startTime, it.endTime) }
            is Lyrics.WordByWord -> lyric.list.flatten()
                .map { LyricLine(it.text, it.startTime, it.endTime) }
            else -> emptyList()
        }
        val plain = when (val lyric = lyrics) {
            is Lyrics.Simple -> lyric.text
            else -> lines.joinToString("\n") { it.text }
        }
        return TrackLyrics(
            title = title,
            subtitle = subtitle,
            plainText = plain,
            lines = lines,
            sourceExtensionId = id
        )
    }

    /** Radio/related tracks via Echo RadioClient; empty when unsupported. */
    suspend fun loadRadioTracks(track: Track, limit: Int = 30): List<Track> {
        ensureInitialized()
        val radioClient = client as? RadioClient ?: return emptyList()
        val item = echoItemFor(track)
        val radio = radioClient.radio(item, item)
        val loaded = runCatching { radioClient.loadRadio(radio) }.getOrDefault(radio)
        val feed = radioClient.loadTracks(loaded)
        val echoTracks = loadAllPages(feed, feed.notSortTabs.firstOrNull(), maxPages = 2)
            .take(limit)
        return echoTracks.map {
            echoTrackCache[it.id] = it
            toGungunTrack(it)
        }
    }

    /** Quick-search suggestions via Echo QuickSearchClient. */
    suspend fun quickSearch(query: String): List<String> {
        ensureInitialized()
        val quickClient = client as? QuickSearchClient ?: return emptyList()
        if (query.isBlank()) return emptyList()
        return quickClient.quickSearch(query).mapNotNull { item ->
            when (item) {
                is QuickSearchItem.Query -> item.query
                is QuickSearchItem.Media -> item.media.title
                else -> item.title
            }
        }.filter { it.isNotBlank() }.distinct()
    }

    suspend fun likeTrack(track: Track, liked: Boolean) {
        ensureInitialized()
        val likeClient = client as? LikeClient
            ?: throw IllegalStateException("$displayName does not support liking tracks.")
        likeClient.likeItem(echoItemFor(track), liked)
    }

    suspend fun isTrackLiked(track: Track): Boolean? {
        ensureInitialized()
        val likeClient = client as? LikeClient ?: return null
        return likeClient.isItemLiked(echoItemFor(track))
    }

    suspend fun saveTrack(track: Track, saved: Boolean) {
        ensureInitialized()
        val saveClient = client as? SaveClient
            ?: throw IllegalStateException("$displayName does not support saving to library.")
        saveClient.saveToLibrary(echoItemFor(track), saved)
    }

    suspend fun isTrackSaved(track: Track): Boolean? {
        ensureInitialized()
        val saveClient = client as? SaveClient ?: return null
        return saveClient.isItemSaved(echoItemFor(track))
    }

    /** Share text/link from Echo ShareClient; null when unsupported. */
    suspend fun shareText(track: Track): String? {
        ensureInitialized()
        val shareClient = client as? ShareClient ?: return null
        return shareClient.onShare(echoItemFor(track)).takeIf { it.isNotBlank() }
    }

    /** Chapter markers via Echo TrackChapterClient. */
    suspend fun loadChapters(track: Track): List<TrackChapterInfo> {
        ensureInitialized()
        val chapterClient = client as? TrackChapterClient ?: return emptyList()
        val echoTrack = echoItemFor(track) as? EchoTrack ?: return emptyList()
        return chapterClient.getChapters(echoTrack)
            .map { TrackChapterInfo(it.name, it.startTime, it.endTime) }
            .sortedBy { it.startTimeMs }
    }

    internal class SecureEchoSettings(
        private val store: SecureCredentialStore
    ) : Settings {
        override fun getString(key: String): String? = store.getString(key)
        override fun putString(key: String, value: String?) {
            store.putString(key, value)
        }

        override fun getStringSet(key: String): Set<String>? = store.getStringSet(key)
        override fun putStringSet(key: String, value: Set<String>?) {
            store.putStringSet(key, value)
        }

        override fun getInt(key: String): Int? = store.getInt(key)
        override fun putInt(key: String, value: Int?) {
            store.putInt(key, value)
        }

        override fun getBoolean(key: String): Boolean? = store.getBoolean(key)
        override fun putBoolean(key: String, value: Boolean?) {
            store.putBoolean(key, value)
        }
    }
}
