package com.gungun.music.data.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDiagnosticsExporterTest {

    @Test
    fun diagnosticsReport_includesSafeMetadataAndExcludesSensitiveFields() {
        val json = LocalDiagnosticsExporter.buildReportJson(
            DiagnosticSnapshot(
                packageId = "com.gungun.music",
                versionName = "2.7.1",
                versionCode = 21,
                androidApiLevel = 35,
                supportedAbis = listOf("arm64-v8a"),
                indexedLocalTrackCount = 42,
                backupExcludesUserData = true,
                cleartextTrafficDisabled = true,
                extensions = listOf(
                    DiagnosticExtensionEntry(
                        id = "demo_ext",
                        version = "1.2.0",
                        signatureStatus = "TRUSTED_PINNED",
                        hasSignerPin = true
                    )
                ),
                exportedAtIso = "2026-12-27T15:00:00Z"
            )
        )

        assertTrue(json.contains("\"schema\": \"stereo-diagnostics-v1\""))
        assertTrue(json.contains("\"packageId\": \"com.gungun.music\""))
        assertTrue(json.contains("\"automaticUploads\": false"))
        assertTrue(json.contains("\"cleartextTrafficDisabled\": true"))
        assertTrue(json.contains("\"backupExcludesUserData\": true"))
        assertTrue(json.contains("\"signatureStatus\": \"TRUSTED_PINNED\""))

        // Sensitive keys must never be present in diagnostic exports.
        for (forbidden in listOf("cookie", "token", "password", "SAPISID", "userName", "history", "trackTitle")) {
            assertFalse("Unexpected sensitive key $forbidden in diagnostics", json.contains(forbidden, ignoreCase = true))
        }
    }
}
