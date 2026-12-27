package com.gungun.music.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ExtensionSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryBackend : KeyValueBackend {
        val map = LinkedHashMap<String, Any?>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun allEntries(): Map<String, Any?> = LinkedHashMap(map)
        override fun clear() {
            map.clear()
        }
    }

    private fun createZip(name: String, entries: Map<String, ByteArray>): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((entryName, bytes) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    private fun generateKeystore(fileName: String, alias: String, cn: String): File {
        val ks = File(tempFolder.root, fileName)
        val javaBin = File(System.getProperty("java.home"), "bin")
        val keytool = File(javaBin, "keytool").absolutePath
        val proc = ProcessBuilder(
            keytool, "-genkeypair", "-v",
            "-keystore", ks.absolutePath,
            "-storepass", "testpass123",
            "-keypass", "testpass123",
            "-alias", alias,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "365",
            "-dname", "CN=$cn, O=StereoTest, C=US"
        ).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("keytool failed: $output", 0, proc.waitFor())
        return ks
    }

    private fun signJar(jarFile: File, keystore: File, alias: String) {
        val javaBin = File(System.getProperty("java.home"), "bin")
        val jarsigner = File(javaBin, "jarsigner").absolutePath
        val proc = ProcessBuilder(
            jarsigner,
            "-keystore", keystore.absolutePath,
            "-storepass", "testpass123",
            "-keypass", "testpass123",
            jarFile.absolutePath,
            alias
        ).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        assertEquals("jarsigner failed: $output", 0, proc.waitFor())
    }

    @Test
    fun validSignedPackage_verifiesAndExtractsSignerCertificate() {
        val jar = createZip(
            "valid-signed.jar",
            mapOf(
                "gungun-extension.json" to """{"id":"demo","name":"Demo","version":"1.0.0","entryClass":"com.example.Demo"}""".toByteArray(),
                "classes.dex" to ByteArray(64) { 0x01 }
            )
        )
        val ks = generateKeystore("pub1.jks", "pub1", "Trusted Publisher")
        signJar(jar, ks, "pub1")

        val untrustedResult = ExtensionSecurityVerifier.verifySignatures(jar)
        assertEquals(ExtensionSignatureStatus.VALID_UNTRUSTED, untrustedResult.status)
        assertNotNull(untrustedResult.signerSha256)
        assertTrue(untrustedResult.signerDn.orEmpty().contains("Trusted Publisher"))

        val trustedResult = ExtensionSecurityVerifier.verifySignatures(
            file = jar,
            trustedPublishers = setOf(untrustedResult.signerSha256!!)
        )
        assertEquals(ExtensionSignatureStatus.TRUSTED_PINNED, trustedResult.status)
    }

    @Test
    fun modifiedSignedPackage_isRejectedAsInvalidSignature() {
        val jar = createZip(
            "tampered.jar",
            mapOf(
                "gungun-extension.json" to """{"id":"demo","name":"Demo","version":"1.0.0","entryClass":"com.example.Demo"}""".toByteArray(),
                "payload.txt" to "original-content".toByteArray()
            )
        )
        val ks = generateKeystore("tamper.jks", "pub", "Publisher")
        signJar(jar, ks, "pub")

        // Copy entries into a new archive while tampering with payload.txt bytes.
        val tampered = tempFolder.newFile("tampered-modified.jar")
        ZipFile(jar).use { src ->
            ZipOutputStream(FileOutputStream(tampered)).use { dst ->
                val entries = src.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    dst.putNextEntry(ZipEntry(e.name))
                    if (e.name == "payload.txt") {
                        dst.write("EVIL-MODIFIED-CONTENT".toByteArray())
                    } else {
                        src.getInputStream(e).copyTo(dst)
                    }
                    dst.closeEntry()
                }
            }
        }

        val result = ExtensionSecurityVerifier.verifySignatures(tampered)
        assertEquals(ExtensionSignatureStatus.INVALID_SIGNATURE, result.status)

        val eval = ExtensionSecurityVerifier.evaluateTrustTransition(result, null)
        assertFalse(eval.isAllowed)
        assertEquals(TrustTransitionDecision.BLOCK_INVALID_SIGNATURE, eval.decision)
    }

    @Test
    fun unsignedPackage_returnsUnsignedWithWarning() {
        val zip = createZip(
            "unsigned.zip",
            mapOf("gungun-extension.json" to """{"id":"u","name":"U","entryClass":"a.B"}""".toByteArray())
        )
        val result = ExtensionSecurityVerifier.verifySignatures(zip)
        assertEquals(ExtensionSignatureStatus.UNSIGNED, result.status)
        assertNull(result.signerSha256)

        val eval = ExtensionSecurityVerifier.evaluateTrustTransition(result, null)
        assertTrue(eval.isAllowed)
        assertNotNull(eval.warningMessage)
    }

    @Test
    fun signerChangeAndDowngrade_areBlockedDuringUpdate() {
        val existingPin = ExtensionTrustRecord(
            extensionId = "demo",
            signerSha256 = "aaaa1111",
            signerDn = "CN=Original Publisher",
            packageSha256 = "hash1",
            signatureStatus = ExtensionSignatureStatus.TRUSTED_PINNED,
            version = "1.0.0",
            pinnedAtMs = 1L
        )

        val sameSigner = SignatureVerificationResult(
            status = ExtensionSignatureStatus.VALID_UNTRUSTED,
            signerSha256 = "AAAA1111",
            signerDn = "CN=Original Publisher",
            verifiedScheme = "JAR/APK v1"
        )
        val okUpdate = ExtensionSecurityVerifier.evaluateTrustTransition(sameSigner, existingPin)
        assertTrue(okUpdate.isAllowed)
        assertEquals(TrustTransitionDecision.ALLOW_TRUSTED_UPDATE, okUpdate.decision)
        assertEquals(ExtensionSignatureStatus.TRUSTED_PINNED, okUpdate.status)

        val differentSigner = SignatureVerificationResult(
            status = ExtensionSignatureStatus.VALID_UNTRUSTED,
            signerSha256 = "bbbb2222",
            signerDn = "CN=Attacker",
            verifiedScheme = "JAR/APK v1"
        )
        val blockedMismatch = ExtensionSecurityVerifier.evaluateTrustTransition(differentSigner, existingPin)
        assertFalse(blockedMismatch.isAllowed)
        assertEquals(TrustTransitionDecision.BLOCK_SIGNER_MISMATCH, blockedMismatch.decision)

        val unsignedUpdate = SignatureVerificationResult(
            status = ExtensionSignatureStatus.UNSIGNED,
            signerSha256 = null,
            signerDn = null,
            verifiedScheme = "None"
        )
        val blockedDowngrade = ExtensionSecurityVerifier.evaluateTrustTransition(unsignedUpdate, existingPin)
        assertFalse(blockedDowngrade.isAllowed)
        assertEquals(TrustTransitionDecision.BLOCK_SIGNATURE_DOWNGRADE, blockedDowngrade.decision)
    }

    @Test
    fun corruptedArchive_isRejected() {
        val corrupt = tempFolder.newFile("corrupt.eapk")
        corrupt.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
        val failed = runCatching { ExtensionSecurityVerifier.validateArchive(corrupt) }.isFailure
        assertTrue(failed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun pathTraversalArchive_isRejected() {
        val bad = createZip("traversal.zip", mapOf("../evil.so" to byteArrayOf(1, 2, 3)))
        ExtensionSecurityVerifier.validateArchive(bad)
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedArchiveEntry_isRejected() {
        val large = createZip("big.zip", mapOf("payload.bin" to ByteArray(2048)))
        ExtensionSecurityVerifier.validateArchive(large, maxEntryBytes = 1024L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zipBombCompressionRatio_isRejected() {
        val bomb = createZip("bomb.zip", mapOf("zeros.bin" to ByteArray(2 * 1024 * 1024)))
        ExtensionSecurityVerifier.validateArchive(
            file = bomb,
            maxEntryBytes = 10L * 1024 * 1024,
            maxUncompressedBytes = 10L * 1024 * 1024,
            maxCompressionRatio = 100L
        )
    }

    @Test
    fun downloadUrlValidation_enforcesHttpsOnly() {
        assertEquals(
            "https://github.com/org/repo/releases/download/v1/ext.eapk",
            ExtensionSecurityVerifier.validateDownloadUrl(
                "https://github.com/org/repo/releases/download/v1/ext.eapk",
                requireGitHubHost = true
            )
        )
        val rejected = listOf(
            "",
            "http://github.com/org/repo/ext.eapk",
            "file:///etc/passwd",
            "https://user:pass@github.com/org/repo/ext.eapk",
            "https://evil.example.com/ext.eapk",
            "https://github.com.evil.example.com/ext.eapk",
            "https://objects.githubusercontent.com.evil.example.com/ext.eapk"
        )
        for (url in rejected) {
            assertTrue(
                "Expected rejection for $url",
                runCatching {
                    ExtensionSecurityVerifier.validateDownloadUrl(url, requireGitHubHost = true)
                }.isFailure
            )
        }
    }

    @Test
    fun atomicReplace_rollsBackPreviousPackageAndPinOnActivationFailure() {
        val target = File(tempFolder.root, "demo.pkg").apply {
            writeText("v1-working-bytes")
            setReadOnly()
        }
        val staged = File(tempFolder.root, "staged.pkg").apply {
            writeText("v2-broken-bytes")
        }
        val store = ExtensionTrustStore(InMemoryBackend())
        val v1Pin = ExtensionTrustRecord("demo", "aaa", "CN=Pub", "sha-v1", ExtensionSignatureStatus.TRUSTED_PINNED, "1.0.0", 10L)
        store.saveRecord(v1Pin)
        val rawBefore = store.getRaw("demo")
        var rollbackCalled = false

        val result = runCatching {
            ExtensionSecurityVerifier.atomicReplaceExtension(
                stagedFile = staged,
                targetFile = target,
                onActivate = {
                    assertEquals("v2-broken-bytes", it.readText())
                    error("Simulated DexClassLoader failure")
                },
                onRollback = {
                    rollbackCalled = true
                    store.restoreRaw("demo", rawBefore)
                }
            )
        }

        assertTrue(result.isFailure)
        assertTrue(rollbackCalled)
        assertEquals("v1-working-bytes", target.readText())
        assertEquals(v1Pin, store.getRecord("demo"))
        assertFalse(staged.exists())
        assertFalse(File(tempFolder.root, "demo.pkg.bak").exists())
    }

    @Test
    fun inspectPermissions_disclosesNativeLibrariesAndEchoWebView() {
        val summary = ArchiveValidationSummary(
            entryCount = 4,
            totalUncompressedBytes = 1024L,
            nativeAbis = setOf("arm64-v8a"),
            hasDex = true
        )
        val disclosures = ExtensionSecurityVerifier.inspectPermissions(summary, "Echo-compatible package")
        assertTrue(disclosures.any { it.contains("arm64-v8a") })
        assertTrue(disclosures.any { it.contains("WebView") })
        assertTrue(disclosures.any { it.contains("HTTPS") })
    }

    @Test
    fun signedArchiveWithUnsignedEntry_isRejectedAsInvalidSignature() {
        val jar = createZip(
            "mixed.jar",
            mapOf(
                "gungun-extension.json" to """{"id":"m","name":"M","entryClass":"a.B"}""".toByteArray(),
                "signed.txt" to "signed-data".toByteArray()
            )
        )
        val ks = generateKeystore("mixed.jks", "pub", "Publisher")
        signJar(jar, ks, "pub")

        val mixed = tempFolder.newFile("mixed-with-unsigned.jar")
        ZipFile(jar).use { src ->
            ZipOutputStream(FileOutputStream(mixed)).use { dst ->
                val entries = src.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    dst.putNextEntry(ZipEntry(e.name))
                    src.getInputStream(e).copyTo(dst)
                    dst.closeEntry()
                }
                // Inject an unsigned payload entry that is NOT listed in MANIFEST.MF.
                dst.putNextEntry(ZipEntry("classes.dex"))
                dst.write(ByteArray(32) { 0x42 })
                dst.closeEntry()
            }
        }

        val result = ExtensionSecurityVerifier.verifySignatures(mixed)
        assertEquals(ExtensionSignatureStatus.INVALID_SIGNATURE, result.status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun overallCompressionRatioBomb_isRejected() {
        // Two sub-1MB entries (each < RATIO_CHECK_MIN_BYTES) whose combined ratio exceeds maxCompressionRatio.
        val entries = (1..3).associate { "chunk_$it.bin" to ByteArray(700_000) }
        val bomb = createZip("split-bomb.zip", entries)
        ExtensionSecurityVerifier.validateArchive(
            file = bomb,
            maxEntryBytes = 10L * 1024 * 1024,
            maxUncompressedBytes = 10L * 1024 * 1024,
            maxCompressionRatio = 100L
        )
    }

    @Test
    fun downloadHosts_allowOnlyGitHubReleaseHosts() {
        assertTrue(ExtensionSecurityVerifier.isAllowedDownloadHost("github.com"))
        assertTrue(ExtensionSecurityVerifier.isAllowedDownloadHost("objects.githubusercontent.com"))
        assertTrue(ExtensionSecurityVerifier.isAllowedDownloadHost("release-assets.githubusercontent.com"))
        assertFalse(ExtensionSecurityVerifier.isAllowedDownloadHost("raw.githubusercontent.com"))
        assertFalse(ExtensionSecurityVerifier.isAllowedDownloadHost("github.com.evil.example.com"))
        assertFalse(ExtensionSecurityVerifier.isAllowedDownloadHost(null))
    }
}
