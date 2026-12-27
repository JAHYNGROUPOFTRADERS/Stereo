package com.gungun.music.data.security

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Non-sensitive extension summary included in user-initiated local diagnostic exports.
 * Deliberately excludes cookies, tokens, account names, and private file paths.
 */
data class DiagnosticExtensionEntry(
    val id: String,
    val version: String,
    val signatureStatus: String,
    val hasSignerPin: Boolean
)

data class DiagnosticSnapshot(
    val packageId: String,
    val versionName: String,
    val versionCode: Int,
    val androidApiLevel: Int,
    val supportedAbis: List<String>,
    val indexedLocalTrackCount: Int,
    val backupExcludesUserData: Boolean,
    val cleartextTrafficDisabled: Boolean,
    val extensions: List<DiagnosticExtensionEntry>,
    val exportedAtIso: String
)

/**
 * Builds a privacy-safe JSON diagnostic report strictly on-device when the user
 * explicitly triggers export. Never uploads data automatically.
 */
object LocalDiagnosticsExporter {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun buildReportJson(snapshot: DiagnosticSnapshot): String {
        val root = JsonObject().apply {
            addProperty("schema", "stereo-diagnostics-v1")
            addProperty("exportedAt", snapshot.exportedAtIso)
            add("app", JsonObject().apply {
                addProperty("packageId", snapshot.packageId)
                addProperty("versionName", snapshot.versionName)
                addProperty("versionCode", snapshot.versionCode)
            })
            add("device", JsonObject().apply {
                addProperty("androidApiLevel", snapshot.androidApiLevel)
                add("supportedAbis", JsonArray().apply {
                    snapshot.supportedAbis.forEach { add(it) }
                })
            })
            add("privacy", JsonObject().apply {
                addProperty("adsAndTrackers", false)
                addProperty("automaticUploads", false)
                addProperty("cleartextTrafficDisabled", snapshot.cleartextTrafficDisabled)
                addProperty("backupExcludesUserData", snapshot.backupExcludesUserData)
            })
            addProperty("indexedLocalTrackCount", snapshot.indexedLocalTrackCount)
            add("extensions", JsonArray().apply {
                snapshot.extensions.forEach { ext ->
                    add(JsonObject().apply {
                        addProperty("id", ext.id)
                        addProperty("version", ext.version)
                        addProperty("signatureStatus", ext.signatureStatus)
                        addProperty("hasSignerPin", ext.hasSignerPin)
                    })
                }
            })
        }
        return gson.toJson(root)
    }
}
