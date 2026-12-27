package com.gungun.music.data.security

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.zip.ZipFile

/** Cryptographic and trust status of an extension package. */
enum class ExtensionSignatureStatus {
    /** Valid signature matching an allow-listed trusted publisher or pinned signer from first install. */
    TRUSTED_PINNED,
    /** Valid cryptographic signature, but publisher is not in the trusted allow-list (warn user). */
    VALID_UNTRUSTED,
    /** No JAR/APK signature entries present (supported with warning and content SHA-256 pinning). */
    UNSIGNED,
    /** Signature verification failed (tampered entry, corrupted signature block, or mismatch). */
    INVALID_SIGNATURE
}

/** Result of checking an incoming package against an existing installed extension's pin. */
enum class TrustTransitionDecision {
    ALLOW_FIRST_INSTALL,
    ALLOW_TRUSTED_UPDATE,
    ALLOW_UNSIGNED_TO_SIGNED_UPGRADE,
    BLOCK_INVALID_SIGNATURE,
    BLOCK_SIGNER_MISMATCH,
    BLOCK_SIGNATURE_DOWNGRADE
}

data class SignatureVerificationResult(
    val status: ExtensionSignatureStatus,
    val signerSha256: String?,
    val signerDn: String?,
    val verifiedScheme: String,
    val errorReason: String? = null
)

data class ArchiveValidationSummary(
    val entryCount: Int,
    val totalUncompressedBytes: Long,
    val nativeAbis: Set<String>,
    val hasDex: Boolean
)

data class ExtensionTrustEvaluation(
    val status: ExtensionSignatureStatus,
    val decision: TrustTransitionDecision,
    val warningMessage: String?,
    val blockReason: String?
) {
    val isAllowed: Boolean get() = blockReason == null
}

data class ExtensionTrustRecord(
    val extensionId: String,
    val signerSha256: String?,
    val signerDn: String?,
    val packageSha256: String,
    val signatureStatus: ExtensionSignatureStatus,
    val version: String,
    val pinnedAtMs: Long
)

/** Optional Android platform reader for APK Signature Scheme v2/v3-only packages. */
fun interface PlatformApkSignatureReader {
    fun readSigner(file: File): SignatureVerificationResult?
}

/** Stores pinned signer fingerprints and secure extension trust metadata. */
class ExtensionTrustStore(private val backend: KeyValueBackend) {

    fun getRecord(extensionId: String): ExtensionTrustRecord? {
        val raw = backend.getString(recordKey(extensionId)) ?: return null
        return runCatching {
            val obj = JsonParser.parseString(raw).asJsonObject
            ExtensionTrustRecord(
                extensionId = obj.get("id").asString,
                signerSha256 = obj.get("signerSha256")?.takeIf { !it.isJsonNull }?.asString,
                signerDn = obj.get("signerDn")?.takeIf { !it.isJsonNull }?.asString,
                packageSha256 = obj.get("packageSha256").asString,
                signatureStatus = runCatching {
                    ExtensionSignatureStatus.valueOf(obj.get("status").asString)
                }.getOrDefault(ExtensionSignatureStatus.UNSIGNED),
                version = obj.get("version")?.asString.orEmpty(),
                pinnedAtMs = obj.get("pinnedAtMs")?.asLong ?: 0L
            )
        }.getOrNull()
    }

    fun saveRecord(record: ExtensionTrustRecord) {
        val obj = JsonObject().apply {
            addProperty("id", record.extensionId)
            if (record.signerSha256 != null) addProperty("signerSha256", record.signerSha256)
            if (record.signerDn != null) addProperty("signerDn", record.signerDn)
            addProperty("packageSha256", record.packageSha256)
            addProperty("status", record.signatureStatus.name)
            addProperty("version", record.version)
            addProperty("pinnedAtMs", record.pinnedAtMs)
        }
        backend.putString(recordKey(record.extensionId), obj.toString())
    }

    fun removeRecord(extensionId: String) {
        backend.remove(recordKey(extensionId))
    }

    fun restoreRaw(extensionId: String, rawJson: String?) {
        if (rawJson == null) backend.remove(recordKey(extensionId))
        else backend.putString(recordKey(extensionId), rawJson)
    }

    fun getRaw(extensionId: String): String? = backend.getString(recordKey(extensionId))

    private fun recordKey(extensionId: String) = "ext_trust_$extensionId"
}

/**
 * Pure-JVM extension package validator, cryptographic verifier, signer-pinning evaluator,
 * capability inspector, and atomic installer/rollback helper.
 */
object ExtensionSecurityVerifier {
    const val MAX_PACKAGE_BYTES = 50L * 1024L * 1024L
    const val MAX_ARCHIVE_ENTRIES = 5_000
    const val MAX_UNCOMPRESSED_BYTES = 200L * 1024L * 1024L
    const val MAX_ENTRY_BYTES = 64L * 1024L * 1024L
    const val MAX_NATIVE_LIB_BYTES = 50L * 1024L * 1024L
    const val MAX_MANIFEST_BYTES = 1L * 1024L * 1024L
    const val MAX_COMPRESSION_RATIO = 100L
    private const val RATIO_CHECK_MIN_BYTES = 1024L * 1024L

    /**
     * Allow-list of verified publisher certificate SHA-256 fingerprints (lowercase hex, no colons).
     * Populate only with audited official release signing certificates.
     */
    val DEFAULT_TRUSTED_PUBLISHERS: Set<String> = emptySet()

    /** Validates download URL strictly enforces HTTPS with no embedded credentials. */
    fun validateDownloadUrl(rawUrl: String, requireGitHubHost: Boolean = false): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "Download URL is empty." }
        val uri = runCatching { URI(trimmed) }
            .getOrElse { error("Invalid download URL.") }
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "Only HTTPS URLs are allowed for extension downloads."
        }
        val host = uri.host?.lowercase()
        require(!host.isNullOrBlank()) { "Download URL is missing a valid host." }
        require(uri.userInfo == null) { "Download URL must not contain embedded credentials." }
        if (requireGitHubHost) {
            require(isAllowedDownloadHost(host)) { "Unsupported extension download host: $host" }
        }
        return trimmed
    }

    /** Hosts an official extension download (including every redirect hop) may use. */
    val ALLOWED_DOWNLOAD_HOSTS: Set<String> = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    fun isAllowedDownloadHost(host: String?): Boolean =
        host?.lowercase() in ALLOWED_DOWNLOAD_HOSTS

    /** Validates archive structure, path safety, streamed byte limits, and ZIP-bomb ratios. */
    fun validateArchive(
        file: File,
        maxEntries: Int = MAX_ARCHIVE_ENTRIES,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
        maxEntryBytes: Long = MAX_ENTRY_BYTES,
        maxCompressionRatio: Long = MAX_COMPRESSION_RATIO
    ): ArchiveValidationSummary {
        require(file.isFile && file.length() > 0L) { "Extension package file is empty or missing." }
        require(file.length() <= MAX_PACKAGE_BYTES) {
            "Extension package exceeds the maximum allowed size (${MAX_PACKAGE_BYTES / (1024 * 1024)} MB)."
        }
        val nativeAbis = LinkedHashSet<String>()
        var hasDex = false
        var entryCount = 0
        var totalUncompressed = 0L
        val buffer = ByteArray(8192)
        val seenNames = HashSet<String>()

        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                require(entryCount <= maxEntries) {
                    "Extension archive contains too many entries ($entryCount)."
                }
                val name = entry.name
                require(isSafeArchivePath(name)) {
                    "Extension archive contains an unsafe path: $name"
                }
                require(seenNames.add(name)) {
                    "Extension archive contains duplicate entry: $name"
                }
                if (entry.isDirectory) continue

                if (name.endsWith(".dex", ignoreCase = true)) hasDex = true
                if (name.startsWith("lib/") && name.endsWith(".so")) {
                    val parts = name.split("/")
                    if (parts.size >= 3) nativeAbis += parts[1]
                }

                // Stream actual bytes so forged ZIP headers cannot bypass size limits.
                var entryBytes = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        entryBytes += read
                        totalUncompressed += read
                        require(entryBytes <= maxEntryBytes) {
                            "Archive entry exceeds maximum allowed size: $name"
                        }
                        require(totalUncompressed <= maxUncompressedBytes) {
                            "Archive decompresses beyond maximum allowed limit (${maxUncompressedBytes / (1024 * 1024)} MB)."
                        }
                    }
                }
                val compressed = entry.compressedSize
                if (entryBytes >= RATIO_CHECK_MIN_BYTES && compressed > 0L) {
                    val ratio = entryBytes / compressed
                    require(ratio <= maxCompressionRatio) {
                        "Archive entry rejected due to suspicious compression ratio ($ratio:1): $name"
                    }
                }
            }
        }
        require(entryCount > 0) { "Extension archive is empty." }
        if (totalUncompressed >= RATIO_CHECK_MIN_BYTES && file.length() > 0L) {
            val overallRatio = totalUncompressed / file.length()
            require(overallRatio <= maxCompressionRatio) {
                "Archive rejected due to suspicious overall compression ratio ($overallRatio:1)."
            }
        }
        return ArchiveValidationSummary(
            entryCount = entryCount,
            totalUncompressedBytes = totalUncompressed,
            nativeAbis = nativeAbis,
            hasDex = hasDex
        )
    }

    /** Returns true when a ZIP entry name cannot escape the extraction directory. */
    fun isSafeArchivePath(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.startsWith("/") || name.startsWith("\\")) return false
        if (name.contains("\\") || name.contains("\u0000")) return false
        val segments = name.split("/")
        return segments.none { it == ".." }
    }

    /** Computes lowercase hex SHA-256 of [file]. */
    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    /** Returns true when the ZIP contains an APK Signature Scheme v2/v3 block magic marker. */
    private fun hasApkSigningBlock(file: File): Boolean {
        return runCatching {
            val len = file.length()
            if (len < 32L) return false
            val readLen = len.coerceAtMost(256L * 1024L).toInt()
            val tail = ByteArray(readLen)
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(len - readLen)
                raf.readFully(tail)
            }
            val marker = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
            outer@ for (i in 0..(tail.size - marker.size)) {
                for (j in marker.indices) {
                    if (tail[i + j] != marker[j]) continue@outer
                }
                return true
            }
            false
        }.getOrDefault(false)
    }

    /**
     * Verifies JAR/APK cryptographic signatures by streaming every entry through [JarFile]
     * with verification enabled:
     * - Rejects archives with signature metadata if ANY non-META-INF entry is unsigned.
     * - Requires ALL signed entries to share the exact same leaf signer certificate set.
     * - Checks trusted allow-list against leaf signer certificates only (never chains/mixed sets).
     * - Fails closed (INVALID_SIGNATURE) if an APK v2/v3 signing block is present but unreadable.
     */
    fun verifySignatures(
        file: File,
        trustedPublishers: Set<String> = DEFAULT_TRUSTED_PUBLISHERS,
        platformReader: PlatformApkSignatureReader? = null
    ): SignatureVerificationResult {
        return try {
            var hasSignatureBlock = false
            var unsignedPayloadEntries = 0
            var signedPayloadEntries = 0
            var expectedLeafSet: Set<String>? = null
            var leafCerts: List<X509Certificate> = emptyList()
            val buffer = ByteArray(8192)
            val normalizedTrusted = trustedPublishers.map { it.lowercase().replace(":", "") }.toSet()

            JarFile(file, true).use { jar ->
                val entries = jar.entries()
                while (entries.hasMoreElements()) {
                    val entry: JarEntry = entries.nextElement()
                    val upper = entry.name.uppercase()
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC") || upper.endsWith(".SF"))
                    ) {
                        hasSignatureBlock = true
                    }
                    if (entry.isDirectory) continue
                    // Reading full stream forces JarFile to validate digest & signature for every entry.
                    jar.getInputStream(entry).use { input ->
                        while (input.read(buffer) > 0) {
                            // consume to verify
                        }
                    }
                    if (upper.startsWith("META-INF/")) continue
                    val certs = entry.certificates?.filterIsInstance<X509Certificate>().orEmpty()
                    if (certs.isEmpty()) {
                        unsignedPayloadEntries++
                        continue
                    }
                    signedPayloadEntries++
                    // Extract leaf signer certificate(s) (first cert per signer chain) only.
                    val entryLeaves = listOf(certs.first())
                    val entryLeafFps = entryLeaves.map { sha256Of(it.encoded) }.toSet()
                    if (expectedLeafSet == null) {
                        expectedLeafSet = entryLeafFps
                        leafCerts = entryLeaves
                    } else if (expectedLeafSet != entryLeafFps) {
                        return SignatureVerificationResult(
                            status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                            signerSha256 = null,
                            signerDn = null,
                            verifiedScheme = "JAR/APK v1",
                            errorReason = "Package contains mixed or inconsistent signer certificates."
                        )
                    }
                }
            }

            if (signedPayloadEntries > 0) {
                if (unsignedPayloadEntries > 0) {
                    return SignatureVerificationResult(
                        status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                        signerSha256 = null,
                        signerDn = null,
                        verifiedScheme = "JAR/APK v1",
                        errorReason = "Package contains unsigned entries alongside signed entries."
                    )
                }
                val v1Fingerprints = expectedLeafSet!!.sorted()
                val v1PrimaryFp = v1Fingerprints.joinToString(",")
                // If APK v2/v3 signing block is also present on Android, verify agreement.
                if (hasApkSigningBlock(file) && platformReader != null) {
                    val v2 = platformReader.readSigner(file)
                    if (v2 == null || v2.status == ExtensionSignatureStatus.INVALID_SIGNATURE) {
                        return SignatureVerificationResult(
                            status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                            signerSha256 = null,
                            signerDn = null,
                            verifiedScheme = "APK v2/v3",
                            errorReason = "APK v2/v3 signature verification failed on dual-signed package."
                        )
                    }
                    if (!v2.signerSha256.equals(v1PrimaryFp, ignoreCase = true)) {
                        return SignatureVerificationResult(
                            status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                            signerSha256 = null,
                            signerDn = null,
                            verifiedScheme = "JAR/APK v1+v2/v3",
                            errorReason = "Mismatch between v1 and v2/v3 signer certificates."
                        )
                    }
                }
                val isTrusted = v1Fingerprints.all { it in normalizedTrusted }
                return SignatureVerificationResult(
                    status = if (isTrusted) ExtensionSignatureStatus.TRUSTED_PINNED else ExtensionSignatureStatus.VALID_UNTRUSTED,
                    signerSha256 = v1PrimaryFp,
                    signerDn = leafCerts.first().subjectX500Principal?.name,
                    verifiedScheme = "JAR/APK v1"
                )
            }

            if (hasSignatureBlock) {
                return SignatureVerificationResult(
                    status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                    signerSha256 = null,
                    signerDn = null,
                    verifiedScheme = "JAR/APK v1",
                    errorReason = "Package contains signature metadata that did not verify any entries."
                )
            }

            // No v1 signature block — verify APK v2/v3 signing block if present.
            val hasV2Block = hasApkSigningBlock(file)
            val platformResult = platformReader?.readSigner(file)
            if (platformResult != null) {
                return if (platformResult.status == ExtensionSignatureStatus.VALID_UNTRUSTED) {
                    val fpList = platformResult.signerSha256.orEmpty().split(",").filter { it.isNotBlank() }
                    val isTrusted = fpList.isNotEmpty() && fpList.all { it.lowercase().replace(":", "") in normalizedTrusted }
                    platformResult.copy(
                        status = if (isTrusted) ExtensionSignatureStatus.TRUSTED_PINNED else ExtensionSignatureStatus.VALID_UNTRUSTED
                    )
                } else {
                    platformResult
                }
            }
            if (hasV2Block) {
                return SignatureVerificationResult(
                    status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                    signerSha256 = null,
                    signerDn = null,
                    verifiedScheme = "APK v2/v3",
                    errorReason = "APK v2/v3 signature block is present but failed verification."
                )
            }

            SignatureVerificationResult(
                status = ExtensionSignatureStatus.UNSIGNED,
                signerSha256 = null,
                signerDn = null,
                verifiedScheme = "None"
            )
        } catch (se: SecurityException) {
            SignatureVerificationResult(
                status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                signerSha256 = null,
                signerDn = null,
                verifiedScheme = "JAR/APK v1",
                errorReason = "Signature verification failed (modified or tampered entry)."
            )
        } catch (t: Throwable) {
            SignatureVerificationResult(
                status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                signerSha256 = null,
                signerDn = null,
                verifiedScheme = "Unknown",
                errorReason = "Could not verify package signature: ${t.javaClass.simpleName}."
            )
        }
    }

    /** Evaluates whether installing/updating [signature] is permitted given [existingPin]. */
    fun evaluateTrustTransition(
        signature: SignatureVerificationResult,
        existingPin: ExtensionTrustRecord?
    ): ExtensionTrustEvaluation {
        if (signature.status == ExtensionSignatureStatus.INVALID_SIGNATURE) {
            return ExtensionTrustEvaluation(
                status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                decision = TrustTransitionDecision.BLOCK_INVALID_SIGNATURE,
                warningMessage = null,
                blockReason = signature.errorReason ?: "Extension signature is invalid or package was modified."
            )
        }

        if (existingPin == null) {
            return when (signature.status) {
                ExtensionSignatureStatus.TRUSTED_PINNED -> ExtensionTrustEvaluation(
                    status = ExtensionSignatureStatus.TRUSTED_PINNED,
                    decision = TrustTransitionDecision.ALLOW_FIRST_INSTALL,
                    warningMessage = null,
                    blockReason = null
                )
                ExtensionSignatureStatus.VALID_UNTRUSTED -> ExtensionTrustEvaluation(
                    status = ExtensionSignatureStatus.VALID_UNTRUSTED,
                    decision = TrustTransitionDecision.ALLOW_FIRST_INSTALL,
                    warningMessage = "Publisher is not on Stereo's trusted allow-list. Signer will be pinned on first install.",
                    blockReason = null
                )
                ExtensionSignatureStatus.UNSIGNED -> ExtensionTrustEvaluation(
                    status = ExtensionSignatureStatus.UNSIGNED,
                    decision = TrustTransitionDecision.ALLOW_FIRST_INSTALL,
                    warningMessage = "This package is unsigned. Only install packages from sources you trust. Its SHA-256 will be pinned.",
                    blockReason = null
                )
                ExtensionSignatureStatus.INVALID_SIGNATURE -> error("unreachable")
            }
        }

        // Updating an existing pinned extension.
        val pinnedSigner = existingPin.signerSha256
        val incomingSigner = signature.signerSha256

        if (pinnedSigner != null && incomingSigner == null) {
            return ExtensionTrustEvaluation(
                status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                decision = TrustTransitionDecision.BLOCK_SIGNATURE_DOWNGRADE,
                warningMessage = null,
                blockReason = "Update rejected: cannot replace a signed extension with an unsigned package."
            )
        }

        if (pinnedSigner != null && incomingSigner != null) {
            if (!pinnedSigner.equals(incomingSigner, ignoreCase = true)) {
                return ExtensionTrustEvaluation(
                    status = ExtensionSignatureStatus.INVALID_SIGNATURE,
                    decision = TrustTransitionDecision.BLOCK_SIGNER_MISMATCH,
                    warningMessage = null,
                    blockReason = "Update rejected: signer certificate changed from the pinned publisher."
                )
            }
            return ExtensionTrustEvaluation(
                status = ExtensionSignatureStatus.TRUSTED_PINNED,
                decision = TrustTransitionDecision.ALLOW_TRUSTED_UPDATE,
                warningMessage = null,
                blockReason = null
            )
        }

        // Previously unsigned package.
        return if (incomingSigner != null) {
            ExtensionTrustEvaluation(
                status = signature.status,
                decision = TrustTransitionDecision.ALLOW_UNSIGNED_TO_SIGNED_UPGRADE,
                warningMessage = "Upgrading an unsigned extension to a signed package. Verify the publisher fingerprint before continuing.",
                blockReason = null
            )
        } else {
            ExtensionTrustEvaluation(
                status = ExtensionSignatureStatus.UNSIGNED,
                decision = TrustTransitionDecision.ALLOW_TRUSTED_UPDATE,
                warningMessage = "Updating an unsigned package. Verify its SHA-256 fingerprint before installing.",
                blockReason = null
            )
        }
    }

    /** Produces human-readable capability/permission disclosures shown before install consent. */
    fun inspectPermissions(summary: ArchiveValidationSummary, formatLabel: String): List<String> {
        return buildList {
            add("Runs dynamic code inside Stereo's process ($formatLabel)")
            add("Uses network access (HTTPS-enforced stream/search requests)")
            if (summary.nativeAbis.isNotEmpty()) {
                add("Includes native libraries (${summary.nativeAbis.sorted().joinToString(", ")})")
            }
            if (formatLabel.contains("Echo", ignoreCase = true)) {
                add("May request WebView sign-in and store encrypted session data")
            }
        }
    }

    /**
     * Atomically replaces [targetFile] with [stagedFile], rolling back to the previous file
     * and invoking [onRollback] if [onActivate] throws any error.
     */
    fun atomicReplaceExtension(
        stagedFile: File,
        targetFile: File,
        onActivate: (File) -> Unit,
        onRollback: () -> Unit = {}
    ) {
        val parent = targetFile.parentFile ?: error("Target file has no parent directory.")
        val backupFile = File(parent, "${targetFile.name}.bak")
        val tempNewFile = File(parent, "${targetFile.name}.new")
        val hadExisting = targetFile.isFile
        var backupReady = false
        var targetReplaced = false
        if (backupFile.exists()) {
            backupFile.setWritable(true)
            backupFile.delete()
        }
        if (tempNewFile.exists()) {
            tempNewFile.setWritable(true)
            tempNewFile.delete()
        }
        try {
            if (hadExisting) {
                targetFile.copyTo(backupFile, overwrite = true)
                backupReady = backupFile.isFile && backupFile.length() == targetFile.length()
                check(backupReady) { "Failed to create complete backup before extension update." }
            }
            stagedFile.copyTo(tempNewFile, overwrite = true)
            tempNewFile.setReadOnly()
            if (targetFile.exists()) targetFile.setWritable(true)
            if (!tempNewFile.renameTo(targetFile)) {
                tempNewFile.copyTo(targetFile, overwrite = true)
                tempNewFile.setWritable(true)
                tempNewFile.delete()
            }
            targetFile.setReadOnly()
            targetReplaced = true
            onActivate(targetFile)
            // Activation succeeded — remove backup.
            if (backupFile.exists()) {
                backupFile.setWritable(true)
                backupFile.delete()
            }
        } catch (t: Throwable) {
            if (targetReplaced) {
                if (hadExisting && backupReady && backupFile.isFile) {
                    runCatching {
                        targetFile.setWritable(true)
                        backupFile.copyTo(targetFile, overwrite = true)
                        targetFile.setReadOnly()
                    }
                } else if (!hadExisting && targetFile.exists()) {
                    runCatching {
                        targetFile.setWritable(true)
                        targetFile.delete()
                    }
                }
                runCatching { onRollback() }
            }
            if (backupFile.exists()) {
                runCatching {
                    backupFile.setWritable(true)
                    backupFile.delete()
                }
            }
            if (tempNewFile.exists()) {
                runCatching {
                    tempNewFile.setWritable(true)
                    tempNewFile.delete()
                }
            }
            throw t
        } finally {
            if (stagedFile.exists()) {
                runCatching {
                    stagedFile.setWritable(true)
                    stagedFile.delete()
                }
            }
        }
    }

    fun toJsonMetadata(record: ExtensionTrustRecord): String = JsonObject().apply {
        addProperty("id", record.extensionId)
        addProperty("packageSha256", record.packageSha256)
        addProperty("status", record.signatureStatus.name)
        addProperty("version", record.version)
        addProperty("pinnedAtMs", record.pinnedAtMs)
        if (record.signerSha256 != null) addProperty("signerSha256", record.signerSha256)
        if (record.signerDn != null) addProperty("signerDn", record.signerDn)
    }.toString()

    private fun sha256Of(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
