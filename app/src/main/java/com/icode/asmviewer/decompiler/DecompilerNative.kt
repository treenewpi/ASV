package com.icode.asmviewer.decompiler

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * JNI facade for the separate Apache-2.0 Ghidra-native decompiler library
 * (libasv_decompiler.so). Not linked to the private analysis engine.
 */
class DecompilerNative {
    init {
        System.loadLibrary("asv_decompiler")
    }

    private external fun nativeInit(sleighHome: String): Int
    private external fun nativeDecompile(
        sleighHome: String,
        imagePath: String,
        entry: Long,
        name: String,
        known: Boolean,
        sizeHint: Long,
        timeoutMs: Int,
        maxIns: Int,
        requestId: Long,
    ): String

    private external fun nativeCancel(requestId: Long)

    fun init(sleighHome: String): Int = nativeInit(sleighHome)

    fun decompile(
        sleighHome: String,
        imagePath: String,
        entry: Long,
        name: String,
        known: Boolean,
        sizeHint: Long,
        timeoutMs: Int,
        maxIns: Int,
        requestId: Long,
    ): DecompileResult {
        val raw = nativeDecompile(
            sleighHome, imagePath, entry, name, known, sizeHint, timeoutMs, maxIns, requestId,
        )
        return DecompileResult.parse(raw)
    }

    fun cancel(requestId: Long) {
        if (requestId != 0L) nativeCancel(requestId)
    }

    companion object {
        const val SLEIGH_VERSION = "0.6.2"
        const val CONFIG_ID = "ghidra-native-0.6.2/AARCH64:LE:64:v8A:default/style-native-v1/map-v1"

        @Volatile private var preparedHome: String? = null

        fun prepareSleighHome(context: Context): String {
            preparedHome?.let { existing ->
                if (File(existing, "AARCH64.ldefs").isFile && File(existing, "AARCH64.sla").isFile) {
                    return existing
                }
            }
            val dest = File(context.filesDir, "sleigh/$SLEIGH_VERSION/AARCH64")
            dest.mkdirs()
            val assets = context.assets
            val names = assets.list("sleigh/AARCH64")?.toList().orEmpty()
            if (names.isEmpty()) {
                throw IllegalStateException("SLEIGH AARCH64 assets are missing from the APK")
            }
            for (name in names) {
                val out = File(dest, name)
                if (out.isFile && out.length() > 0L) continue
                assets.open("sleigh/AARCH64/$name").use { input ->
                    FileOutputStream(out).use { output -> input.copyTo(output) }
                }
            }
            val ldefs = File(dest, "AARCH64.ldefs")
            val sla = File(dest, "AARCH64.sla")
            if (!ldefs.isFile || !sla.isFile) {
                throw IllegalStateException("SLEIGH AARCH64 language files failed to extract")
            }
            preparedHome = dest.absolutePath
            return dest.absolutePath
        }
    }
}

data class DecompileResult(
    val status: Int,
    val requestId: Long,
    val entry: Long,
    val known: Boolean,
    val name: String,
    val lang: String,
    val code: String,
    val diagnostics: String,
    val rawCode: String = "",
    val spans: List<CodeAddressSpan> = emptyList(),
) {
    val ok: Boolean get() = status == STATUS_OK

    companion object {
        const val STATUS_OK = 0
        const val STATUS_ERROR = 1
        const val STATUS_TIMEOUT = 2
        const val STATUS_CANCELLED = 3
        const val STATUS_UNSUPPORTED = 4
        const val STATUS_NO_CODE = 5
        const val STATUS_STALE = 6

        fun parse(json: String): DecompileResult {
            val o = JSONObject(json)
            return DecompileResult(
                status = o.optInt("status", STATUS_ERROR),
                requestId = o.optLong("request_id", 0L),
                entry = o.optLong("entry", 0L),
                known = o.optBoolean("known", false),
                name = o.optString("name"),
                lang = o.optString("lang"),
                code = o.optString("code"),
                rawCode = o.optString("raw_code"),
                spans = o.optJSONArray("spans")?.let { a ->
                    (0 until a.length()).map { i ->
                        val s = a.getJSONObject(i)
                        CodeAddressSpan(s.getInt("start"), s.getInt("end"), s.getLong("address"), s.getLong("op"))
                    }
                }.orEmpty(),
                diagnostics = o.optString("diagnostics"),
            )
        }
    }
}

data class DecompileTarget(
    val entry: Long,
    val name: String,
    val known: Boolean,
    val sizeHint: Long,
)

data class DecompileUiState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val target: DecompileTarget? = null,
    val result: DecompileResult? = null,
    val statusText: String = "",
    val staleRejected: Boolean = false,
)
