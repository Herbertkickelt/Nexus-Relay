package com.example.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import java.nio.charset.StandardCharsets

object ClipboardHelper {

    private const val SAFE_BINDER_CLIPBOARD_BYTES = 450_000

    fun copyText(
        context: Context,
        label: String,
        text: String,
        isSensitive: Boolean = false
    ): Result<Unit> {
        val byteLen = text.toByteArray(StandardCharsets.UTF_8).size
        if (byteLen > SAFE_BINDER_CLIPBOARD_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Text ist für die Zwischenablage zu groß (${byteLen / 1024} KB). Bitte als Datei speichern."
                )
            )
        }
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText(label, text)
            if (isSensitive) {
                val extras = PersistableBundle().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    } else {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                }
                clip.description.extras = extras
            }
            clipboard.setPrimaryClip(clip)
        }
    }
}
