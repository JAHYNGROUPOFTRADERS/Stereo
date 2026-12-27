package com.gungun.music.data.extension

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** Parsed metadata from an Echo `.eapk` / `.apk` binary `AndroidManifest.xml`. */
data class EchoManifestMeta(
    val id: String,
    val name: String,
    val version: String,
    val entryClass: String,
    val description: String?
)

/**
 * Extracts Echo `<meta-data>` entries from an `.eapk` archive's binary `AndroidManifest.xml`
 * without needing external APK parsing libraries.
 */
object EchoManifestParser {
    private const val MAX_MANIFEST_BYTES = 5L * 1024L * 1024L
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val TYPE_STRING = 0x03

    fun parse(file: File): EchoManifestMeta? {
        val bytes = ZipFile(file).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml") ?: return null
            if (entry.size > MAX_MANIFEST_BYTES) return null
            zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_MANIFEST_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
        if (bytes.size < 8) return null

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val strings = ArrayList<String>()
        val meta = HashMap<String, String>()
        var packageName: String? = null

        var offset = 8
        while (offset + 8 <= bytes.size) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize <= 0 || offset + chunkSize > bytes.size) break

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    parseStringPool(bytes, buf, offset, headerSize, strings)
                }
                CHUNK_START_ELEMENT -> {
                    if (offset + 28 <= bytes.size) {
                        val nameIdx = buf.getInt(offset + 20)
                        val attrStart = buf.getShort(offset + 24).toInt() and 0xFFFF
                        val attrSize = buf.getShort(offset + 26).toInt() and 0xFFFF
                        val attrCount = buf.getShort(offset + 28).toInt() and 0xFFFF
                        val tag = strings.getOrNull(nameIdx)

                        if (tag == "manifest" || tag == "meta-data") {
                            val attrs = HashMap<String, String>()
                            for (i in 0 until attrCount) {
                                val aOff = offset + 16 + attrStart + i * attrSize
                                if (aOff + 20 > bytes.size) break
                                val attrNameIdx = buf.getInt(aOff + 4)
                                val rawValIdx = buf.getInt(aOff + 8)
                                val dataType = bytes[aOff + 15].toInt() and 0xFF
                                val dataVal = buf.getInt(aOff + 16)
                                val key = strings.getOrNull(attrNameIdx) ?: continue
                                val value = when {
                                    rawValIdx in strings.indices -> strings[rawValIdx]
                                    dataType == TYPE_STRING && dataVal in strings.indices -> strings[dataVal]
                                    else -> dataVal.toString()
                                }
                                attrs[key] = value
                            }
                            if (tag == "manifest") {
                                packageName = attrs["package"]
                            } else if (tag == "meta-data") {
                                val k = attrs["name"]
                                val v = attrs["value"]
                                if (!k.isNullOrBlank() && v != null) {
                                    meta[k] = v
                                }
                            }
                        }
                    }
                }
            }
            offset += chunkSize
        }

        val entryClass = meta["class"]?.trim().orEmpty()
        if (entryClass.isBlank()) return null

        val rawId = meta["id"]?.trim().orEmpty()
            .ifBlank { packageName?.substringAfterLast('.')?.trim().orEmpty() }
            .lowercase()
            .replace(Regex("[^a-z0-9._-]"), "_")
        if (!rawId.matches(Regex("^[a-z0-9][a-z0-9._-]{1,40}$"))) return null

        val name = meta["name"]?.trim().orEmpty().ifBlank { rawId }
        val version = meta["version"]?.trim().orEmpty().ifBlank { "1.0.0" }
        val description = meta["description"]?.trim()?.takeIf { it.isNotEmpty() }

        return EchoManifestMeta(
            id = rawId,
            name = name,
            version = version,
            entryClass = entryClass,
            description = description
        )
    }

    private fun parseStringPool(
        bytes: ByteArray,
        buf: ByteBuffer,
        offset: Int,
        headerSize: Int,
        out: MutableList<String>
    ) {
        if (offset + 28 > bytes.size) return
        val stringCount = buf.getInt(offset + 8)
        val flags = buf.getInt(offset + 16)
        val stringsStart = buf.getInt(offset + 20)
        val isUtf8 = (flags and 0x100) != 0

        for (i in 0 until stringCount) {
            val idxPos = offset + headerSize + i * 4
            if (idxPos + 4 > bytes.size) break
            var sOff = offset + stringsStart + buf.getInt(idxPos)
            if (sOff < 0 || sOff >= bytes.size) {
                out += ""
                continue
            }
            val str = if (isUtf8) {
                val u16Len = bytes[sOff].toInt() and 0xFF
                sOff += if (u16Len and 0x80 != 0) 2 else 1
                var byteLen = bytes[sOff].toInt() and 0xFF
                sOff += 1
                if (byteLen and 0x80 != 0 && sOff < bytes.size) {
                    byteLen = ((byteLen and 0x7F) shl 8) or (bytes[sOff].toInt() and 0xFF)
                    sOff += 1
                }
                val end = (sOff + byteLen).coerceAtMost(bytes.size)
                String(bytes, sOff, (end - sOff).coerceAtLeast(0), Charsets.UTF_8)
            } else {
                var u16Len = buf.getShort(sOff).toInt() and 0xFFFF
                sOff += 2
                if (u16Len and 0x8000 != 0 && sOff + 2 <= bytes.size) {
                    u16Len = ((u16Len and 0x7FFF) shl 16) or (buf.getShort(sOff).toInt() and 0xFFFF)
                    sOff += 2
                }
                val byteLen = u16Len * 2
                val end = (sOff + byteLen).coerceAtMost(bytes.size)
                String(bytes, sOff, (end - sOff).coerceAtLeast(0), Charsets.UTF_16LE)
            }
            out += str
        }
    }
}
