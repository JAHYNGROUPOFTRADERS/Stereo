package com.gungun.music.data.extension

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.gungun.music.data.local.db.ExtensionDao
import com.gungun.music.data.local.db.ExtensionEntity
import com.gungun.music.data.security.AndroidKeystoreCipher
import com.gungun.music.data.security.ExtensionSecurityVerifier
import com.gungun.music.data.security.ExtensionSignatureStatus
import com.gungun.music.data.security.ExtensionTrustRecord
import com.gungun.music.data.security.ExtensionTrustStore
import com.gungun.music.data.security.PlatformApkSignatureReader
import com.gungun.music.data.security.SecureCredentialStore
import com.gungun.music.data.security.SharedPreferencesBackend
import com.gungun.music.data.security.SignatureVerificationResult
import com.gungun.music.domain.model.OnlineErrorKind
import com.gungun.music.domain.model.OnlineResult
import com.gungun.music.domain.model.ResolvedStream
import com.gungun.music.domain.model.SourceCollection
import com.gungun.music.domain.model.SourceShelf
import com.gungun.music.domain.model.SourceType
import com.gungun.music.domain.model.StreamingResolver
import com.gungun.music.domain.model.Track
import com.gungun.music.domain.model.TrackChapterInfo
import com.gungun.music.domain.model.TrackLyrics
import com.gungun.music.extension.GungunMusicExtension
import dalvik.system.DexClassLoader
import dev.brahmkshatriya.echo.common.clients.DownloadClient
import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.helpers.ClientException
import dev.brahmkshatriya.echo.common.helpers.WebViewRequest
import dev.brahmkshatriya.echo.common.models.DownloadContext
import dev.brahmkshatriya.echo.common.models.Progress
import dev.brahmkshatriya.echo.common.models.User
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

data class InstalledExtension(
    val id: String,
    val name: String,
    val version: String,
    val description: String?,
    val entryClass: String,
    val fileName: String,
    val installedAtMs: Long,
    val supportsSignIn: Boolean = false,
    val supportsLibrary: Boolean = false,
    val signedInUserName: String? = null,
    val signatureStatus: ExtensionSignatureStatus = ExtensionSignatureStatus.UNSIGNED,
    val signerSha256: String? = null,
    val signerDn: String? = null,
    val packageSha256: String? = null,
    /** True when the package is installed but was not loaded (see [quarantineReason]). */
    val quarantined: Boolean = false,
    val quarantineReason: String? = null
)

/**
 * Validated package staged in app-private storage awaiting explicit user consent
 * before any code inside the package is loaded or executed.
 */
data class PendingExtensionInstall(
    val id: String,
    val name: String,
    val version: String,
    val description: String?,
    val entryClass: String,
    val sha256Hex: String,
    val sizeBytes: Long,
    val tempFilePath: String,
    val formatLabel: String,
    val signatureStatus: ExtensionSignatureStatus = ExtensionSignatureStatus.UNSIGNED,
    val signerSha256: String? = null,
    val signerDn: String? = null,
    val trustWarning: String? = null,
    val disclosedPermissions: List<String> = emptyList(),
    val isUpdate: Boolean = false
)

enum class ExtensionSettingKind { TEXT, SWITCH, LIST, SLIDER, MULTIPLE_CHOICE, ACTION, CATEGORY }

/** One user-editable setting declared by an installed extension. */
data class ExtensionSettingItem(
    val key: String,
    val title: String,
    val summary: String? = null,
    val kind: ExtensionSettingKind,
    val textValue: String = "",
    val boolValue: Boolean = false,
    val intValue: Int = 0,
    val entryTitles: List<String> = emptyList(),
    val entryValues: List<String> = emptyList(),
    val selectedIndices: Set<Int> = emptySet(),
    val rangeFrom: Int = 0,
    val rangeTo: Int = 100
)

/**
 * Installs, loads and runs third-party Stereo online music extension packages.
 *
 * Package files are copied into app-private storage, their manifest is validated, and their
 * entry class is loaded at runtime with a DexClassLoader. Packages are untrusted code:
 * they run inside the Stereo process, so only install packages from sources you trust.
 */
class ExtensionManager(
    private val context: Context,
    private val dao: ExtensionDao
) : StreamingResolver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val extDir = File(context.filesDir, "extensions").apply { mkdirs() }
    private val optRoot = File(context.codeCacheDir, "gungun_extensions").apply { mkdirs() }
    private val nativeLibRoot = File(context.filesDir, "ext_native_libs").apply { mkdirs() }

    private val loaded = ConcurrentHashMap<String, GungunMusicExtension>()
    @Volatile
    private var downloadClient: DownloadClient? = null
    @Volatile
    private var downloadExtId: String? = null
    @Volatile
    private var downloadInitReady = CompletableDeferred<Boolean>()
    private val _downloadReady = MutableStateFlow(false)
    val downloadReady: StateFlow<Boolean> = _downloadReady.asStateFlow()

    // Redirects are followed manually so every hop can be host-checked.
    private val httpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val extMutex = kotlinx.coroutines.sync.Mutex()
    private val trustPrefs by lazy {
        context.applicationContext.getSharedPreferences("stereo_ext_trust", Context.MODE_PRIVATE)
    }
    private val trustStore by lazy {
        ExtensionTrustStore(SharedPreferencesBackend(trustPrefs))
    }
    private val platformApkSignatureReader = PlatformApkSignatureReader { file ->
        readAndroidApkSignature(file)
    }

    /** Why each installed-but-not-loaded extension was quarantined, by id. */
    private val quarantineReasons = ConcurrentHashMap<String, String>()

    private val _extensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledExtension>> = _extensions.asStateFlow()

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    init {
        scope.launch { restoreInstalled() }
    }

    private suspend fun restoreInstalled() {
        // Drop abandoned staged packages from cancelled/failed installs.
        runCatching {
            val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
            extDir.listFiles { f -> f.name.startsWith("staged_") && f.lastModified() < cutoff }
                ?.forEach { it.setWritable(true); it.delete() }
        }
        try {
            // Upgrade migration: purge sources Stereo no longer supports
            // (package, pin, credentials, cookies) before anything loads.
            purgeRemovedSources()
            val entities = runCatching { dao.getAll() }.getOrDefault(emptyList())
                .filterNot { RemovedSources.isRemovedId(it.id) }
            val active = mutableListOf<InstalledExtension>()
            for (entity in entities) {
                runCatching {
                    verifyInstalledIntegrity(entity)
                    ensureLoaded(entity)
                    val ext = loaded[entity.id] ?: return@runCatching
                    val user = (ext as? EchoExtensionAdapter)?.let {
                        if (it.supportsWebViewLogin) currentUserOrNull(it) else null
                    }
                    quarantineReasons.remove(entity.id)
                    active += entity.toInstalled(
                        supportsSignIn = (ext as? EchoExtensionAdapter)?.supportsWebViewLogin == true,
                        supportsLibrary = (ext as? EchoExtensionAdapter)?.supportsLibraryFeed == true,
                        signedInUserName = user?.name?.takeIf { it.isNotBlank() },
                        trust = trustStore.getRecord(entity.id)
                    )
                }.onFailure {
                    // Keep the DB entry so transient failures never permanently drop a source,
                    // but surface the quarantined state instead of silently hiding it.
                    // (The download source lives outside [loaded]; it is not quarantined.)
                    android.util.Log.e("ExtensionManager", "Failed to load extension ${entity.id}", it)
                    if (entity.id != downloadExtId) {
                        val reason = quarantineReasonFor(it)
                        quarantineReasons[entity.id] = reason
                        active += entity.toInstalled(
                            trust = trustStore.getRecord(entity.id),
                            quarantined = true,
                            quarantineReason = reason
                        )
                    }
                }
            }
            _extensions.value = active
        } finally {
            _isInitialized.value = true
        }
    }

    /** Deletes every trace of removed sources left by older Stereo versions. */
    private suspend fun purgeRemovedSources() {
        val entities = runCatching { dao.getAll() }.getOrDefault(emptyList())
        for (entity in entities.filter { RemovedSources.isRemovedId(it.id) }) {
            runCatching {
                val pkg = File(extDir, entity.fileName)
                if (pkg.exists()) { pkg.setWritable(true); pkg.delete() }
            }
            runCatching { File(nativeLibRoot, entity.id).deleteRecursively() }
            runCatching {
                optRoot.listFiles { f -> f.name.startsWith("${entity.id}_") }
                    ?.forEach { it.deleteRecursively() }
            }
            runCatching { trustStore.removeRecord(entity.id) }
            runCatching {
                SecureCredentialStore.clearForExtension(context.applicationContext, entity.id)
            }
            quarantineReasons.remove(entity.id)
            // Row deleted last: if the process dies mid-purge, the next
            // launch still finds the record and retries the cleanup.
            runCatching { dao.delete(entity.id) }
        }
        // Also clear the removed source's WebView cookies, if any survive.
        runCatching {
            val cm = android.webkit.CookieManager.getInstance()
            for (origin in RemovedSources.COOKIE_ORIGINS) {
                cm.getCookie(origin).orEmpty().split(";").forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                        cm.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.spotify.com")
                    }
                }
            }
            cm.flush()
        }
    }

    /**
     * First-launch default sources: JioSaavn (the default/active source) and
     * YouTube are downloaded from the official Stereo-Sources releases and
     * installed automatically, through the same archive/signature/pinning
     * verification as a manual install. Already-installed sources are left
     * untouched. Failures (e.g. offline) are reported in the returned status
     * and retried on the next launch; they never block or crash the app.
     */
    suspend fun ensureDefaultSources(onStatus: (String) -> Unit): String {
        val defaults = listOf(
            Triple(DEFAULT_SOURCE_ID, "JioSaavn", StereoSources.JIOSAAVN_SOURCE_URL),
            Triple(YOUTUBE_SOURCE_ID, "YouTube", StereoSources.YOUTUBE_SOURCE_URL)
        )
        val installedIds = _extensions.value.map { it.id.lowercase() }.toSet()
        val missing = defaults.filter { it.first.lowercase() !in installedIds }
        if (missing.isEmpty()) {
            val quarantinedDefaults = _extensions.value.filter {
                it.quarantined && defaults.any { d -> d.first.equals(it.id, ignoreCase = true) }
            }
            return if (quarantinedDefaults.isEmpty()) {
                "Default sources ready."
            } else {
                "Default source quarantined hai — Sources list me uska reason " +
                    "dekho aur repair/remove karke phir install karo."
            }
        }
        val failures = mutableListOf<String>()
        for ((expectedId, label, url) in missing) {
            onStatus("Installing $label source…")
            val result = downloadSourcePackage(url).mapCatching { pending ->
                if (pending.id.lowercase() != expectedId.lowercase()) {
                    discardStagedPackage(pending)
                    error("$label package had unexpected id ${pending.id}.")
                }
                installConfirmed(pending).getOrThrow()
            }
            result.onFailure {
                android.util.Log.e("ExtensionManager", "Default source $label install failed", it)
                failures += label
            }
        }
        return if (failures.isEmpty()) {
            "JioSaavn is ready as your default source. YouTube source bhi installed hai."
        } else {
            "${failures.joinToString(" aur ")} source install nahi ho paya " +
                "(internet check karo) — app dobara kholne par phir try hoga, " +
                "ya Sources list se one-tap install kar sakte ho."
        }
    }

    /**
     * Stages a user-picked extension file, validates its ZIP structure and manifest,
     * and computes its SHA-256 fingerprint WITHOUT loading or executing any code.
     */
    suspend fun inspectPackage(uri: Uri): Result<PendingExtensionInstall> = withContext(Dispatchers.IO) {
        runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open the selected file.")
            input.use { stageAndInspect(it) }
        }
    }

    /** Downloads a source package from a GitHub release link (HTTPS-only) and stages it for consent. */
    suspend fun downloadSourcePackage(url: String): Result<PendingExtensionInstall> =
        withContext(Dispatchers.IO) {
            runCatching {
                var currentUrl = ExtensionSecurityVerifier.validateDownloadUrl(url, requireGitHubHost = true)
                var pending: PendingExtensionInstall? = null
                var hops = 0
                while (pending == null) {
                    val request = Request.Builder()
                        .url(currentUrl)
                        .header("User-Agent", "Stereo")
                        .build()
                    httpClient.newCall(request).execute().use { response ->
                        if (response.code in 300..399) {
                            val location = response.header("Location")
                                ?: error("Download redirect had no target.")
                            check(++hops <= 5) { "Too many download redirects." }
                            val next = response.request.url.resolve(location)?.toString()
                                ?: error("Invalid download redirect.")
                            // Every hop must stay on an allowed GitHub release host.
                            currentUrl = ExtensionSecurityVerifier.validateDownloadUrl(
                                next, requireGitHubHost = true
                            )
                        } else {
                            if (!response.isSuccessful) error("Download failed (HTTP ${response.code}).")
                            val declared = response.body.contentLength()
                            if (declared > MAX_PACKAGE_BYTES) {
                                error("Extension package exceeds the maximum allowed size.")
                            }
                            pending = response.body.byteStream().use { stageAndInspect(it) }
                        }
                    }
                }
                pending!!
            }
        }

    private fun stageAndInspect(input: InputStream): PendingExtensionInstall {
        val tempFile = File(extDir, "staged_${UUID.randomUUID()}.pkg")
        try {
            var totalRead = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            tempFile.outputStream().use { target ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    totalRead += read
                    if (totalRead > MAX_PACKAGE_BYTES) {
                        error("Extension package exceeds the maximum allowed size (${MAX_PACKAGE_BYTES / (1024 * 1024)} MB).")
                    }
                    digest.update(buffer, 0, read)
                    target.write(buffer, 0, read)
                }
            }
            if (totalRead == 0L) error("The selected file is empty.")

            val archiveSummary = ExtensionSecurityVerifier.validateArchive(
                file = tempFile,
                maxEntries = MAX_ARCHIVE_ENTRIES,
                maxUncompressedBytes = MAX_UNCOMPRESSED_BYTES
            )
            val manifest = parseManifest(tempFile)
            if (RemovedSources.isRemovedId(manifest.id)) {
                error("This source is no longer supported in Stereo.")
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val sigResult = ExtensionSecurityVerifier.verifySignatures(
                file = tempFile,
                platformReader = platformApkSignatureReader
            )
            val existingPin = trustStore.getRecord(manifest.id)
            val evaluation = ExtensionSecurityVerifier.evaluateTrustTransition(sigResult, existingPin)
            if (!evaluation.isAllowed) {
                error(evaluation.blockReason ?: "Extension package failed security verification.")
            }
            val permissions = ExtensionSecurityVerifier.inspectPermissions(archiveSummary, manifest.formatLabel)
            return PendingExtensionInstall(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                description = manifest.description,
                entryClass = manifest.entryClass,
                sha256Hex = sha256,
                sizeBytes = totalRead,
                tempFilePath = tempFile.absolutePath,
                formatLabel = manifest.formatLabel,
                signatureStatus = evaluation.status,
                signerSha256 = sigResult.signerSha256,
                signerDn = sigResult.signerDn,
                trustWarning = evaluation.warningMessage,
                disclosedPermissions = permissions,
                isUpdate = existingPin != null
            )
        } catch (t: Throwable) {
            if (tempFile.exists()) {
                tempFile.setWritable(true)
                tempFile.delete()
            }
            throw t
        }
    }

    /** Deletes a staged package when the user cancels the consent dialog. */
    fun discardStagedPackage(pending: PendingExtensionInstall) {
        runCatching {
            val f = File(pending.tempFilePath)
            if (f.exists()) {
                f.setWritable(true)
                f.delete()
            }
        }
    }

    /**
     * Installs a previously inspected package after explicit user consent.
     * Re-verifies integrity and signer pin before execution, and atomically rolls back
     * to the previous working version if loading fails.
     */
    suspend fun installConfirmed(pending: PendingExtensionInstall): Result<InstalledExtension> =
        withContext(Dispatchers.IO) {
            extMutex.lock()
            try {
                installConfirmedLocked(pending)
            } finally {
                extMutex.unlock()
            }
        }

    private suspend fun installConfirmedLocked(pending: PendingExtensionInstall): Result<InstalledExtension> =
            runCatching {
                val id = pending.id
                require(id.matches(Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,40}$"))) {
                    "Invalid extension identifier."
                }
                val tempFile = File(pending.tempFilePath).canonicalFile
                val canonicalExtDir = extDir.canonicalFile
                if (tempFile.parentFile != canonicalExtDir || !tempFile.isFile) {
                    error("Staged extension file is missing or outside staging directory.")
                }

                // Re-verify integrity and trust right before execution (TOCTOU guard).
                val actualSha256 = ExtensionSecurityVerifier.computeSha256(tempFile)
                if (!actualSha256.equals(pending.sha256Hex, ignoreCase = true)) {
                    discardStagedPackage(pending)
                    error("Staged package integrity check failed (SHA-256 mismatch).")
                }
                val sigResult = ExtensionSecurityVerifier.verifySignatures(
                    file = tempFile,
                    platformReader = platformApkSignatureReader
                )
                val existingTrustRaw = trustStore.getRaw(id)
                val existingPin = trustStore.getRecord(id)
                if (existingTrustRaw != null && existingPin == null) {
                    discardStagedPackage(pending)
                    error("Existing trust record for $id is corrupted; refusing update.")
                }
                val evaluation = ExtensionSecurityVerifier.evaluateTrustTransition(sigResult, existingPin)
                if (!evaluation.isAllowed) {
                    discardStagedPackage(pending)
                    error(evaluation.blockReason ?: "Extension package failed trust verification.")
                }

                val previousEntity = runCatching { dao.getAll().firstOrNull { it.id == id } }.getOrNull()
                if (loaded.containsKey(id)) unload(id)

                val fileName = "$id.pkg"
                val target = File(extDir, fileName)
                val newEntity = ExtensionEntity(
                    id = id,
                    name = pending.name,
                    version = pending.version,
                    entryClass = pending.entryClass,
                    fileName = fileName,
                    description = pending.description,
                    enabled = true,
                    installedAtMs = System.currentTimeMillis()
                )
                val newTrustRecord = ExtensionTrustRecord(
                    extensionId = id,
                    signerSha256 = sigResult.signerSha256,
                    signerDn = sigResult.signerDn,
                    packageSha256 = actualSha256,
                    signatureStatus = evaluation.status,
                    version = pending.version,
                    pinnedAtMs = existingPin?.pinnedAtMs ?: System.currentTimeMillis()
                )

                var installed: InstalledExtension? = null
                ExtensionSecurityVerifier.atomicReplaceExtension(
                    stagedFile = tempFile,
                    targetFile = target,
                    onActivate = {
                        ensureLoaded(newEntity, fresh = true)
                        trustStore.saveRecord(newTrustRecord)
                        kotlinx.coroutines.runBlocking { dao.upsert(newEntity) }
                        quarantineReasons.remove(id)
                        kotlinx.coroutines.runBlocking { publish() }
                        installed = _extensions.value.firstOrNull { it.id == id }
                            ?: newEntity.toInstalled(trust = newTrustRecord)
                    },
                    onRollback = {
                        unload(id)
                        trustStore.restoreRaw(id, existingTrustRaw)
                        if (previousEntity != null) {
                            kotlinx.coroutines.runBlocking { runCatching { dao.upsert(previousEntity) } }
                            runCatching { ensureLoaded(previousEntity, fresh = true) }
                        } else {
                            kotlinx.coroutines.runBlocking { runCatching { dao.delete(id) } }
                        }
                        kotlinx.coroutines.runBlocking { publish() }
                    }
                )
                installed ?: error("Extension installation did not produce an active instance.")
            }.recoverCatching { error ->
                // Never surface a bare "unknown error": log the full stack and
                // hand the UI the real cause (e.g. NoClassDefFoundError from a
                // missing host library, wrapped by reflection).
                android.util.Log.e("ExtensionManager", "Extension install failed for ${pending.id}", error)
                throw IllegalStateException(describeInstallError(error), error)
            }

    // NOTE: user-picked packages must pass through the consent dialog
    // (inspect -> user confirms -> installConfirmed). The only exception is
    // ensureDefaultSources(), which auto-installs Stereo's own official
    // JioSaavn/YouTube packages from Stereo-Sources after the same
    // verification, as the user asked for them pre-installed by default.

    /** Removes an installed extension, its code file, extracted native libs, and signer pin. */
    suspend fun uninstall(id: String) {
        withContext(Dispatchers.IO) {
            extMutex.lock()
            try {
                (loaded[id] as? EchoExtensionAdapter)?.clearCookiesForUninstall()
                unload(id)
                runCatching { SecureCredentialStore.clearForExtension(context.applicationContext, id) }
                runCatching { dao.delete(id) }
                runCatching {
                    val pkg = File(extDir, "$id.pkg")
                    if (pkg.exists()) {
                        pkg.setWritable(true)
                        pkg.delete()
                    }
                }
                runCatching { File(nativeLibRoot, id).deleteRecursively() }
                runCatching {
                    optRoot.listFiles { f -> f.name.startsWith("${id}_") }?.forEach { it.deleteRecursively() }
                }
                runCatching { trustStore.removeRecord(id) }
                quarantineReasons.remove(id)
                publish()
            } finally {
                extMutex.unlock()
            }
        }
    }

    suspend fun getTrending(limit: Int = 25, sourceId: String? = null): OnlineResult<List<Track>> =
        withContext(Dispatchers.IO) {
            val active = activeExtensions(sourceId)
            if (active.isEmpty()) {
                return@withContext if (!sourceId.isNullOrBlank()) {
                    OnlineResult.Error("Selected source is not available.", OnlineErrorKind.UNAVAILABLE)
                } else OnlineResult.Success(emptyList())
            }
            val tracks = mutableListOf<Track>()
            var lastError: Throwable? = null
            for (extension in active) {
                runCatching {
                    withTimeoutOrNull(EXTENSION_CALL_TIMEOUT_MS) { extension.getTrending(limit) }
                        ?: error("Source timed out.")
                }
                    .onSuccess { list -> tracks += list.take(limit).map { wrapTrack(extension.id, it) } }
                    .onFailure { lastError = it }
            }
            if (tracks.isEmpty() && lastError != null) {
                OnlineResult.Error(
                    message = lastError.message ?: "Could not load trending tracks.",
                    kind = classifyError(lastError),
                    cause = lastError
                )
            } else {
                OnlineResult.Success(tracks.distinctBy { it.id }.take(limit))
            }
        }

    suspend fun search(query: String, limit: Int = 25, sourceId: String? = null): OnlineResult<List<Track>> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext OnlineResult.Success(emptyList())
            val active = activeExtensions(sourceId)
            if (active.isEmpty()) {
                return@withContext if (!sourceId.isNullOrBlank()) {
                    OnlineResult.Error("Selected source is not available.", OnlineErrorKind.UNAVAILABLE)
                } else OnlineResult.Success(emptyList())
            }
            val tracks = mutableListOf<Track>()
            var lastError: Throwable? = null
            for (extension in active) {
                runCatching {
                    withTimeoutOrNull(EXTENSION_CALL_TIMEOUT_MS) { extension.search(q, limit) }
                        ?: error("Source timed out.")
                }
                    .onSuccess { list -> tracks += list.take(limit).map { wrapTrack(extension.id, it) } }
                    .onFailure { lastError = it }
            }
            if (tracks.isEmpty() && lastError != null) {
                OnlineResult.Error(
                    message = lastError.message ?: "Search failed.",
                    kind = classifyError(lastError),
                    cause = lastError
                )
            } else {
                OnlineResult.Success(tracks.distinctBy { it.id }.take(limit))
            }
        }

    fun getWebViewLoginRequest(sourceId: String): WebViewRequest<List<User>>? =
        (loaded[sourceId] as? EchoExtensionAdapter)?.getWebViewLoginRequest()

    suspend fun completeLogin(sourceId: String, user: User): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val adapter = loaded[sourceId] as? EchoExtensionAdapter
                    ?: error("The source is not available.")
                adapter.setLoginUser(user)
                publish()
            }
        }

    suspend fun signOut(sourceId: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                (loaded[sourceId] as? EchoExtensionAdapter)?.setLoginUser(null)
                publish()
            }
        }
    }

    /**
     * Downloads an online track to `Music/Stereo/` through the DownloadClient source only.
     * When no download source is installed, downloads are refused.
     */
    suspend fun downloadTrack(track: Track): OnlineResult<String> = withContext(Dispatchers.IO) {
        val dc = downloadClient
            ?: return@withContext OnlineResult.Error(
                message = "Add the download source first to download songs.",
                kind = OnlineErrorKind.UNAVAILABLE
            )
        val extId = track.extensionId
            ?: return@withContext OnlineResult.Error(
                message = "This track has no music source.",
                kind = OnlineErrorKind.UNAVAILABLE
            )
        val adapter = loaded[extId] as? EchoExtensionAdapter
            ?: return@withContext OnlineResult.Error(
                message = "The music source for this track is not available.",
                kind = OnlineErrorKind.UNAVAILABLE
            )

        val safeBase = "${track.artist} - ${track.title}"
            .replace(Regex("[^A-Za-z0-9._()\\- ]"), "_")
            .trim()
            .take(80)
            .ifBlank { "stereo_track" }

        val initOk = withTimeoutOrNull(30_000L) { downloadInitReady.await() } ?: false
        if (!initOk) return@withContext OnlineResult.Error("Download source is not ready yet.", OnlineErrorKind.UNAVAILABLE)

        return@withContext runCatching {
            val originalId = track.externalId ?: track.id.removePrefix(idPrefix(extId))
            val originalTrack = track.copy(id = originalId, extensionId = null)
            val (echoTrack, server) = adapter.resolveEchoTrackAndServer(originalTrack)
                ?: error("No downloadable media for this song.")
            val progress = MutableStateFlow(Progress())
            val ctx = DownloadContext(
                extensionId = extId,
                track = echoTrack,
                context = null
            )
            runCatching { dc.selectServer(ctx) }
            val sources = dc.selectSources(ctx, server)
            if (sources.isEmpty()) error("No download source available for this song.")
            val files = sources.map { source -> dc.download(progress, ctx, source) }
            val merged = if (files.size > 1) dc.merge(progress, ctx, files) else files.first()
            val tagged = runCatching { dc.tag(progress, ctx, merged) }.getOrDefault(merged)
            require(tagged.isFile && tagged.length() in 1..MAX_DOWNLOAD_BYTES) {
                "Downloaded file is empty or too large."
            }
            val rawExt = tagged.extension.lowercase()
            val allowedExts = setOf("m4a", "mp3", "ogg", "opus", "flac", "webm", "aac", "wav")
            val ext = if (rawExt in allowedExts) rawExt else "m4a"
            val savedPath = saveFileToMusicDir(tagged, "$safeBase-${System.currentTimeMillis() % 100000}.$ext", guessAudioMime(ext))
            runCatching { tagged.delete() }
            "Downloaded \"${track.title}\" to $savedPath."
        }.fold(
            onSuccess = { OnlineResult.Success(it) },
            onFailure = {
                OnlineResult.Error(
                    message = it.message ?: "Failed to download \"${track.title}\".",
                    kind = OnlineErrorKind.UNAVAILABLE,
                    cause = it
                )
            }
        )
    }

    private fun guessAudioMime(ext: String): String = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "ogg", "opus" -> "audio/ogg"
        "flac" -> "audio/flac"
        "webm" -> "audio/webm"
        else -> "audio/mp4"
    }

    private fun saveFileToMusicDir(source: File, fileName: String, mimeType: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Gungun")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore entry.")
            try {
                val out = resolver.openOutputStream(uri)
                    ?: error("Could not open MediaStore output stream.")
                out.use { o -> source.inputStream().use { input -> input.copyTo(o) } }
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Music/Stereo"
        } else {
            @Suppress("DEPRECATION")
            val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Stereo")
            val dest = runCatching {
                publicDir.mkdirs()
                val target = File(publicDir, fileName)
                source.copyTo(target, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(target.absolutePath),
                    arrayOf(mimeType),
                    null
                )
                target
            }.getOrNull()
            if (dest != null) return "Music/Stereo"

            // Fallback to app-specific external Music directory if WRITE_EXTERNAL_STORAGE isn't granted
            val appMusicDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Stereo")
            appMusicDir.mkdirs()
            val fallbackTarget = File(appMusicDir, fileName)
            source.copyTo(fallbackTarget, overwrite = true)
            return "Stereo Music folder"
        }
    }

    /**
     * Extracts native libraries into a package-hash-versioned directory.
     * Every .so is SHA-256 verified against the package entry, so a stale or
     * same-size modified library is never reused. Total size is capped.
     */
    private fun extractNativeLibs(file: File, extId: String): String? {
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        if (abis.isEmpty()) return null
        val pkgHash = ExtensionSecurityVerifier.computeSha256(file).take(16)
        val extRoot = File(nativeLibRoot, extId)
        val outDir = File(extRoot, pkgHash)
        var extractedAny = false
        ZipFile(file).use { zip ->
            for (abi in abis) {
                val prefix = "lib/$abi/"
                val entries = zip.entries().toList().filter {
                    !it.isDirectory && it.name.startsWith(prefix) && it.name.endsWith(".so")
                }
                if (entries.isEmpty()) continue
                var totalBytes = 0L
                for (entry in entries) {
                    val libName = entry.name.substringAfterLast('/')
                    require(libName.isNotBlank() && !libName.contains("/")) { "Invalid native library name." }
                    // Hash the package entry first.
                    val entryDigest = MessageDigest.getInstance("SHA-256")
                    var entryBytes = 0L
                    zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            entryBytes += read
                            require(entryBytes <= MAX_NATIVE_LIB_BYTES) {
                                "Extension native library exceeds the maximum allowed size."
                            }
                            entryDigest.update(buffer, 0, read)
                        }
                    }
                    totalBytes += entryBytes
                    require(totalBytes <= MAX_TOTAL_NATIVE_BYTES) {
                        "Extension native libraries exceed the total size limit."
                    }
                    val expectedHash = entryDigest.digest().joinToString("") { "%02x".format(it) }
                    outDir.mkdirs()
                    val target = File(outDir, libName)
                    val existingHash = if (target.isFile) {
                        ExtensionSecurityVerifier.computeSha256(target)
                    } else null
                    if (existingHash != expectedHash) {
                        val tmp = File(outDir, "$libName.tmp")
                        if (tmp.exists()) { tmp.setWritable(true); tmp.delete() }
                        zip.getInputStream(entry).use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output) }
                        }
                        check(ExtensionSecurityVerifier.computeSha256(tmp) == expectedHash) {
                            "Native library hash mismatch after extraction."
                        }
                        if (target.exists()) { target.setWritable(true); target.delete() }
                        check(tmp.renameTo(target)) { "Could not install native library." }
                        target.setReadOnly()
                    }
                    extractedAny = true
                }
                if (extractedAny) break
            }
        }
        if (!extractedAny) return null
        // Remove libraries from older package versions.
        runCatching {
            extRoot.listFiles { f -> f.isDirectory && f.name != pkgHash }
                ?.forEach { dir ->
                    dir.walkBottomUp().forEach { it.setWritable(true) }
                    dir.deleteRecursively()
                }
        }
        return outDir.absolutePath
    }

    fun invalidateStreamCache(track: Track) {
        val extId = track.extensionId ?: return
        val adapter = loaded[extId] as? EchoExtensionAdapter ?: return
        val originalId = track.externalId ?: track.id.removePrefix(idPrefix(extId))
        adapter.invalidateStreamCache(originalId)
    }

    override suspend fun resolveStreamUrl(track: Track): OnlineResult<String> {
        return when (val res = resolveStream(track)) {
            is OnlineResult.Success -> OnlineResult.Success(res.data.url)
            is OnlineResult.Error -> res
        }
    }

    override suspend fun resolveStream(track: Track): OnlineResult<ResolvedStream> =
        withContext(Dispatchers.IO) {
            val extensionId = track.extensionId
                ?: return@withContext OnlineResult.Error(
                    message = "Track has no extension source.",
                    kind = OnlineErrorKind.UNAVAILABLE
                )
            val extension = loaded[extensionId]
                ?: return@withContext OnlineResult.Error(
                    message = "The extension that provides this track is not installed.",
                    kind = OnlineErrorKind.UNAVAILABLE
                )
            val originalId = track.externalId ?: track.id.removePrefix(idPrefix(extensionId))
            val originalTrack = track.copy(
                id = originalId,
                extensionId = null,
                mediaUri = "gungun-extension://$extensionId/$originalId"
            )
            try {
                val resolved = withTimeoutOrNull(45_000L) {
                    if (extension is EchoExtensionAdapter) {
                        extension.resolveStreamWithHeaders(originalTrack)
                    } else {
                        ResolvedStream(extension.resolveStreamUrl(originalTrack))
                    }
                } ?: return@withContext OnlineResult.Error(
                    message = "Source timed out while resolving the stream.",
                    kind = OnlineErrorKind.TIMEOUT
                )
                val url = resolved.url.trim()
                val uri = runCatching { java.net.URI(url) }.getOrNull()
                val isHttps = uri?.scheme.equals("https", ignoreCase = true) &&
                    !uri?.host.isNullOrBlank() && uri?.userInfo == null
                if (isHttps || resolved.rawProvider != null) {
                    OnlineResult.Success(resolved.copy(url = url))
                } else {
                    OnlineResult.Error(
                        message = "Extension returned no playable HTTPS or raw stream.",
                        kind = OnlineErrorKind.UNAVAILABLE
                    )
                }
            } catch (t: Throwable) {
                OnlineResult.Error(
                    message = t.message ?: "Extension failed to resolve the stream.",
                    kind = OnlineErrorKind.UNAVAILABLE,
                    cause = t
                )
            }
        }

    suspend fun getHomeShelves(sourceId: String, limitPerShelf: Int = 20): List<SourceShelf> =
        withContext(Dispatchers.IO) {
            val adapter = loaded[sourceId] as? EchoExtensionAdapter ?: return@withContext emptyList()
            runCatching {
                (withTimeoutOrNull(EXTENSION_CALL_TIMEOUT_MS) { adapter.loadHomeShelves(limitPerShelf) } ?: emptyList()).map { shelf ->
                    shelf.copy(tracks = shelf.tracks.map { wrapTrack(sourceId, it) })
                }
            }.getOrDefault(emptyList())
        }

    suspend fun getLibraryShelves(sourceId: String, limitPerShelf: Int = 20): List<SourceShelf> =
        withContext(Dispatchers.IO) {
            val adapter = loaded[sourceId] as? EchoExtensionAdapter ?: return@withContext emptyList()
            runCatching {
                (withTimeoutOrNull(EXTENSION_CALL_TIMEOUT_MS) { adapter.loadLibraryShelves(limitPerShelf) } ?: emptyList()).map { shelf ->
                    shelf.copy(tracks = shelf.tracks.map { wrapTrack(sourceId, it) })
                }
            }.getOrDefault(emptyList())
        }

    suspend fun getCollectionTracks(collection: SourceCollection): OnlineResult<List<Track>> =
        withContext(Dispatchers.IO) {
            val adapter = loaded[collection.extensionId] as? EchoExtensionAdapter
                ?: return@withContext OnlineResult.Error("Source is not available.", OnlineErrorKind.UNAVAILABLE)
            runCatching {
                adapter.loadCollectionTracks(collection).map { wrapTrack(collection.extensionId, it) }
            }.fold(
                onSuccess = { OnlineResult.Success(it) },
                onFailure = {
                    OnlineResult.Error(
                        message = it.message ?: "Could not load playlist tracks.",
                        kind = classifyError(it),
                        cause = it
                    )
                }
            )
        }

    // ---- Echo client wrappers: lyrics/radio/quick-search/like/save/share/chapters ----

    private fun adapterFor(track: Track): EchoExtensionAdapter? {
        val extId = track.extensionId ?: return null
        return loaded[extId] as? EchoExtensionAdapter
    }

    private fun extensionError(action: String, track: Track, t: Throwable): OnlineResult.Error =
        OnlineResult.Error(
            message = "$action failed for '${track.title}': " +
                (t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName),
            kind = classifyError(t),
            cause = t
        )

    suspend fun loadLyrics(track: Track): OnlineResult<TrackLyrics> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error(
                "Lyrics need an online source. This track has no extension attached.",
                OnlineErrorKind.UNAVAILABLE
            )
        if (!adapter.supportsLyrics) {
            return OnlineResult.Error(
                "${adapter.displayName} does not provide lyrics. Install a lyrics extension (.eapk) to use this.",
                OnlineErrorKind.UNAVAILABLE
            )
        }
        return try {
            val lyrics = withContext(Dispatchers.IO) { adapter.loadLyrics(track) }
            if (lyrics == null || lyrics.plainText.isBlank()) {
                OnlineResult.Error(
                    "${adapter.displayName} found no lyrics for '${track.title}'.",
                    OnlineErrorKind.NOT_FOUND
                )
            } else OnlineResult.Success(lyrics)
        } catch (t: Throwable) {
            extensionError("Lyrics", track, t)
        }
    }

    suspend fun loadRadioTracks(track: Track, limit: Int = 30): OnlineResult<List<Track>> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error(
                "Radio needs an online source. This track has no extension attached.",
                OnlineErrorKind.UNAVAILABLE
            )
        if (!adapter.supportsRadio) {
            return OnlineResult.Error(
                "${adapter.displayName} does not support radio/related tracks.",
                OnlineErrorKind.UNAVAILABLE
            )
        }
        return try {
            val tracks = withContext(Dispatchers.IO) { adapter.loadRadioTracks(track, limit) }
                .map { wrapTrack(adapter.id, it) }
            if (tracks.isEmpty()) {
                OnlineResult.Error(
                    "${adapter.displayName} returned no radio tracks for '${track.title}'.",
                    OnlineErrorKind.NOT_FOUND
                )
            } else OnlineResult.Success(tracks)
        } catch (t: Throwable) {
            extensionError("Radio", track, t)
        }
    }

    suspend fun quickSearch(query: String, sourceId: String? = null): List<String> {
        val adapters = activeExtensions(sourceId).filterIsInstance<EchoExtensionAdapter>()
            .filter { it.supportsQuickSearch }
        for (adapter in adapters) {
            val result = runCatching {
                withContext(Dispatchers.IO) { adapter.quickSearch(query) }
            }.getOrDefault(emptyList())
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    suspend fun likeTrack(track: Track, liked: Boolean): OnlineResult<Unit> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error("No extension attached to this track.", OnlineErrorKind.UNAVAILABLE)
        return try {
            withContext(Dispatchers.IO) { adapter.likeTrack(track, liked) }
            OnlineResult.Success(Unit)
        } catch (t: Throwable) {
            extensionError(if (liked) "Like" else "Unlike", track, t)
        }
    }

    suspend fun saveTrack(track: Track, saved: Boolean): OnlineResult<Unit> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error("No extension attached to this track.", OnlineErrorKind.UNAVAILABLE)
        return try {
            withContext(Dispatchers.IO) { adapter.saveTrack(track, saved) }
            OnlineResult.Success(Unit)
        } catch (t: Throwable) {
            extensionError(if (saved) "Save" else "Remove from library", track, t)
        }
    }

    suspend fun shareText(track: Track): OnlineResult<String> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error("No extension attached to this track.", OnlineErrorKind.UNAVAILABLE)
        return try {
            val text = withContext(Dispatchers.IO) { adapter.shareText(track) }
            if (text.isNullOrBlank()) {
                OnlineResult.Error(
                    "${adapter.displayName} did not provide a share link for '${track.title}'.",
                    OnlineErrorKind.UNAVAILABLE
                )
            } else OnlineResult.Success(text)
        } catch (t: Throwable) {
            extensionError("Share", track, t)
        }
    }

    suspend fun loadChapters(track: Track): OnlineResult<List<TrackChapterInfo>> {
        val adapter = adapterFor(track)
            ?: return OnlineResult.Error("No extension attached to this track.", OnlineErrorKind.UNAVAILABLE)
        return try {
            val chapters = withContext(Dispatchers.IO) { adapter.loadChapters(track) }
            OnlineResult.Success(chapters)
        } catch (t: Throwable) {
            extensionError("Chapters", track, t)
        }
    }

    private fun classifyError(t: Throwable?): OnlineErrorKind {
        if (t == null) return OnlineErrorKind.UNAVAILABLE
        val auth = generateSequence(t) { it.cause }.any {
            it is ClientException.LoginRequired || it is ClientException.Unauthorized
        }
        return if (auth) OnlineErrorKind.UNAUTHORIZED else OnlineErrorKind.UNAVAILABLE
    }

    private fun activeExtensions(sourceId: String? = null): List<GungunMusicExtension> {
        if (!sourceId.isNullOrBlank()) {
            // A named source must never silently fall back to other sources.
            return listOfNotNull(loaded[sourceId])
        }
        val orderedIds = _extensions.value.map { it.id }
        return orderedIds.mapNotNull { loaded[it] }
    }

    private fun wrapTrack(extensionId: String, track: Track): Track {
        val originalId = (track.externalId ?: track.id).ifBlank { return track }
        return track.copy(
            id = "${idPrefix(extensionId)}$originalId",
            extensionId = extensionId,
            externalId = originalId,
            sourceType = SourceType.EXTENSION,
            mediaUri = "gungun-extension://$extensionId/$originalId",
            isAvailable = true,
            isStreamable = true
        )
    }

    private fun idPrefix(extensionId: String) = "ext_${extensionId}_"

    private fun ensureLoaded(entity: ExtensionEntity, fresh: Boolean = false) {
        if (!fresh && loaded.containsKey(entity.id)) return
        val file = File(extDir, entity.fileName)
        if (!file.isFile) error("Extension file is missing: ${entity.fileName}")
        // Android 14+ forbids loading writable dex files via DexClassLoader.
        if (file.canWrite()) file.setReadOnly()
        val nativeLibPath = extractNativeLibs(file, entity.id)
        val optDir = File(optRoot, "${entity.id}_${System.currentTimeMillis()}").apply { mkdirs() }
        runCatching {
            optRoot.listFiles { f -> f.name.startsWith("${entity.id}_") && f != optDir }
                ?.forEach { it.deleteRecursively() }
        }
        val classLoader = DexClassLoader(file.absolutePath, optDir.absolutePath, nativeLibPath, context.classLoader)
        val clazz = try {
            classLoader.loadClass(entity.entryClass)
        } catch (t: Throwable) {
            android.util.Log.e("ExtensionManager", "Extension class load failed for ${entity.id}", t)
            throw IllegalStateException(
                "Could not load extension class ${entity.entryClass}: ${describeInstallError(t)}", t
            )
        }
        when {
            GungunMusicExtension::class.java.isAssignableFrom(clazz) -> {
                val instance = instantiateEntryClass(clazz, entity) as GungunMusicExtension
                instance.onAttach(context.applicationContext)
                loaded[entity.id] = instance
            }
            DownloadClient::class.java.isAssignableFrom(clazz) && !HomeFeedClient::class.java.isAssignableFrom(clazz) -> {
                val dc = instantiateEntryClass(clazz, entity) as DownloadClient
                val secureStore = SecureCredentialStore.forExtension(context.applicationContext, entity.id)
                runCatching { dc.setSettings(EchoExtensionAdapter.SecureEchoSettings(secureStore)) }
                val ready = CompletableDeferred<Boolean>()
                downloadInitReady = ready
                downloadClient = dc
                downloadExtId = entity.id
                scope.launch {
                    val ok = runCatching {
                        dc.onInitialize()
                        dc.onExtensionSelected()
                    }.onFailure {
                        android.util.Log.e("ExtensionManager", "Download source init failed (${it.javaClass.simpleName})")
                    }.isSuccess
                    _downloadReady.value = ok
                    ready.complete(ok)
                }
                android.util.Log.i("ExtensionManager", "Loaded download source: ${entity.id}")
            }
            ExtensionClient::class.java.isAssignableFrom(clazz) -> {
                val echoClient = instantiateEntryClass(clazz, entity) as ExtensionClient
                val instance = EchoExtensionAdapter(
                    id = entity.id,
                    displayName = entity.name,
                    client = echoClient
                )
                instance.onAttach(context.applicationContext)
                loaded[entity.id] = instance
            }
            else -> {
                error("Entry class ${entity.entryClass} does not implement GungunMusicExtension or Echo ExtensionClient.")
            }
        }
    }

    private fun unload(id: String) {
        loaded.remove(id)?.let { runCatching { it.onDetach() } }
        if (downloadExtId == id) {
            downloadClient = null
            downloadExtId = null
            downloadInitReady = CompletableDeferred()
            _downloadReady.value = false
        }
    }

    private fun verifyInstalledIntegrity(entity: ExtensionEntity) {
        val file = File(extDir, entity.fileName).canonicalFile
        if (file.parentFile != extDir.canonicalFile || !file.isFile) {
            error("Extension file is missing or invalid: ${entity.fileName}")
        }
        val rawTrust = trustStore.getRaw(entity.id)
        val pin = trustStore.getRecord(entity.id)
        if (rawTrust != null && pin == null) {
            error("Trust record for ${entity.id} is corrupted; refusing to load.")
        }
        if (pin == null) {
            // Legacy install without a trust pin: quarantine, never execute.
            // User must re-add the source so it goes through inspect + consent.
            error("Extension ${entity.id} has no trust record; re-add the source to verify it.")
        }
        val actualSha256 = ExtensionSecurityVerifier.computeSha256(file)
        if (!actualSha256.equals(pin.packageSha256, ignoreCase = true)) {
            error("Extension integrity check failed for ${entity.id} (file modified on disk).")
        }
        val sig = ExtensionSecurityVerifier.verifySignatures(file, platformReader = platformApkSignatureReader)
        val evaluation = ExtensionSecurityVerifier.evaluateTrustTransition(sig, pin)
        if (!evaluation.isAllowed) {
            error(evaluation.blockReason ?: "Extension signature check failed for ${entity.id}.")
        }
    }

    @Suppress("DEPRECATION")
    private fun readAndroidApkSignature(file: File): SignatureVerificationResult? {
        return runCatching {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val info = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return null
            val sigBytes: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return null
                // Use current apkContentsSigners only (do not trust retired rotation history).
                signingInfo.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
            } else {
                info.signatures?.map { it.toByteArray() }.orEmpty()
            }
            if (sigBytes.isEmpty()) return null
            val cf = java.security.cert.CertificateFactory.getInstance("X.509")
            val certs = sigBytes.mapNotNull {
                runCatching { cf.generateCertificate(it.inputStream()) as? X509Certificate }.getOrNull()
            }
            if (certs.isEmpty()) return null
            val sha256List = certs.map {
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest(it.encoded)
                    .joinToString("") { b -> "%02x".format(b) }
            }.sorted()
            SignatureVerificationResult(
                status = ExtensionSignatureStatus.VALID_UNTRUSTED,
                signerSha256 = sha256List.joinToString(","),
                signerDn = certs.first().subjectX500Principal?.name,
                verifiedScheme = "APK v2/v3"
            )
        }.getOrNull()
    }

    private suspend fun publish() {
        val entities = runCatching { dao.getAll() }.getOrDefault(emptyList())
        _extensions.value = entities
            .filter { loaded.containsKey(it.id) || it.id != downloadExtId }
            .map { entity ->
                val ext = loaded[entity.id]
                if (ext == null) {
                    // Installed but not loaded: show it as quarantined with the
                    // reason instead of making the source silently disappear.
                    val reason = quarantineReasons[entity.id]
                        ?: "This source could not be loaded. Remove it and add it again to verify it."
                    entity.toInstalled(
                        trust = trustStore.getRecord(entity.id),
                        quarantined = true,
                        quarantineReason = reason
                    )
                } else {
                    val user = (ext as? EchoExtensionAdapter)?.let {
                        if (it.supportsWebViewLogin) currentUserOrNull(it) else null
                    }
                    entity.toInstalled(
                        supportsSignIn = (ext as? EchoExtensionAdapter)?.supportsWebViewLogin == true,
                        supportsLibrary = (ext as? EchoExtensionAdapter)?.supportsLibraryFeed == true,
                        signedInUserName = user?.name?.takeIf { it.isNotBlank() },
                        trust = trustStore.getRecord(entity.id)
                    )
                }
            }
    }

    /** Current user with a short timeout so a hung network call cannot stall the source list. */
    private suspend fun currentUserOrNull(adapter: EchoExtensionAdapter): User? =
        runCatching {
            withTimeoutOrNull(CURRENT_USER_TIMEOUT_MS) { adapter.getCurrentUser() }
        }.getOrNull()

    private fun quarantineReasonFor(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            "no trust record" in message ->
                "Installed by an older Stereo version without security verification. " +
                    "Remove it and add the source again so it can be verified."
            "integrity" in message.lowercase() || "modified" in message.lowercase() ->
                "The installed package changed on disk and was not loaded. " +
                    "Remove it and add the source again."
            "missing" in message.lowercase() ->
                "The installed package file is missing. Remove it and add the source again."
            message.isNotBlank() -> message
            else -> "This source could not be loaded. Remove it and add it again."
        }
    }

    private data class Manifest(
        val id: String,
        val name: String,
        val version: String,
        val entryClass: String,
        val description: String?,
        val formatLabel: String
    )

    private fun parseManifest(file: File): Manifest {
        // 1. Check Stereo-native manifest first.
        val gungunText = ZipFile(file).use { zip ->
            zip.getEntry(MANIFEST_NAME)?.let { entry ->
                zip.getInputStream(entry).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_MANIFEST_BYTES) {
                            error("Extension manifest exceeds the maximum allowed size.")
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }
        }
        if (gungunText != null) {
            val json = runCatching { JSONObject(gungunText) }
                .getOrElse { error("Invalid $MANIFEST_NAME: ${it.message}") }
            val id = json.optString("id").trim()
            val name = json.optString("name").trim()
            val version = json.optString("version").trim().ifBlank { "1.0.0" }
            val entryClass = json.optString("entryClass").trim()
            val description = json.optString("description").trim().takeIf { it.isNotEmpty() }
            if (!id.matches(Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,40}$"))) {
                error("Manifest id must be 2-41 chars of letters, digits, dot, dash or underscore.")
            }
            if (name.isBlank()) error("Manifest name is required.")
            if (entryClass.isBlank()) error("Manifest entryClass is required.")
            return Manifest(
                id = id,
                name = name,
                version = version,
                entryClass = entryClass,
                description = description,
                formatLabel = "Stereo package"
            )
        }

        // 2. Fallback to Echo .eapk/.apk AndroidManifest.xml metadata.
        val echoMeta = EchoManifestParser.parse(file)
            ?: error("Not a supported extension: missing $MANIFEST_NAME and Echo AndroidManifest metadata.")
        return Manifest(
            id = echoMeta.id,
            name = echoMeta.name,
            version = echoMeta.version,
            entryClass = echoMeta.entryClass,
            description = echoMeta.description,
            formatLabel = "Echo-compatible package"
        )
    }

    private fun ExtensionEntity.toInstalled(
        supportsSignIn: Boolean = false,
        supportsLibrary: Boolean = false,
        signedInUserName: String? = null,
        trust: ExtensionTrustRecord? = null,
        quarantined: Boolean = false,
        quarantineReason: String? = null
    ) = InstalledExtension(
        id = id,
        name = name,
        version = version,
        description = description,
        entryClass = entryClass,
        fileName = fileName,
        installedAtMs = installedAtMs,
        supportsSignIn = supportsSignIn,
        supportsLibrary = supportsLibrary,
        signedInUserName = signedInUserName,
        signatureStatus = trust?.signatureStatus ?: ExtensionSignatureStatus.UNSIGNED,
        signerSha256 = trust?.signerSha256,
        signerDn = trust?.signerDn,
        packageSha256 = trust?.packageSha256,
        quarantined = quarantined,
        quarantineReason = quarantineReason
    )

    /** Settings declared by an installed Echo source, with current values. */
    suspend fun getExtensionSettings(sourceId: String): List<ExtensionSettingItem> =
        withContext(Dispatchers.IO) {
            (loaded[sourceId] as? EchoExtensionAdapter)?.settingItems().orEmpty()
        }

    /** Returns false when the value could not be persisted. */
    suspend fun updateExtensionSetting(sourceId: String, item: ExtensionSettingItem): Boolean =
        withContext(Dispatchers.IO) {
            (loaded[sourceId] as? EchoExtensionAdapter)?.updateSetting(item) ?: false
        }

    suspend fun clickExtensionSetting(sourceId: String, key: String) {
        withContext(Dispatchers.IO) {
            val adapter = loaded[sourceId] as? EchoExtensionAdapter
                ?: error("The source is not available.")
            adapter.clickSetting(key)
        }
    }

    /** Reflective construction, unwrapping InvocationTargetException (null message). */
    private fun instantiateEntryClass(clazz: Class<*>, entity: ExtensionEntity): Any =
        try {
            clazz.getDeclaredConstructor().newInstance()
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            android.util.Log.e("ExtensionManager", "Extension init failed for ${entity.id}", cause)
            throw IllegalStateException(
                "Extension ${entity.name} failed to initialise: ${describeInstallError(cause)}",
                cause
            )
        }

    companion object {
        /** Human-readable cause chain; never blank, never just "unknown error". */
        internal fun describeInstallError(error: Throwable): String {
            val parts = mutableListOf<String>()
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 4) {
                val unwrapped =
                    (current as? java.lang.reflect.InvocationTargetException)?.targetException
                        ?: current
                val label = unwrapped.javaClass.simpleName.ifBlank { "Error" }
                val message = unwrapped.message?.takeIf { it.isNotBlank() }
                val part = if (message != null) "$label: $message" else label
                if (part !in parts) parts += part
                current = unwrapped.cause?.takeIf { it !== unwrapped }
                depth++
            }
            return parts.joinToString(" caused by ").ifBlank { "unknown error" }
        }

        private const val EXTENSION_CALL_TIMEOUT_MS = 20_000L
        private const val MAX_DOWNLOAD_BYTES = 200L * 1024L * 1024L
        private const val MAX_TOTAL_NATIVE_BYTES = 100L * 1024L * 1024L
        const val MANIFEST_NAME = "gungun-extension.json"
        const val DISPLAY_NAME = "Stereo"
        const val DEFAULT_SOURCE_ID = "saavn_music"
        /** Id of the official YouTube source after manifest normalisation. */
        const val YOUTUBE_SOURCE_ID = "youtube_music"
        private const val CURRENT_USER_TIMEOUT_MS = 5_000L
        const val SOURCE_RELEASE_BASE = StereoSources.RELEASE_DOWNLOAD_BASE
        private const val MAX_PACKAGE_BYTES = 50L * 1024L * 1024L
        private const val MAX_ARCHIVE_ENTRIES = 5_000
        private const val MAX_UNCOMPRESSED_BYTES = 200L * 1024L * 1024L
        private const val MAX_NATIVE_LIB_BYTES = 50L * 1024L * 1024L
        private const val MAX_MANIFEST_BYTES = 1L * 1024L * 1024L
    }
}
