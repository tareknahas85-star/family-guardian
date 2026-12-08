package com.tarek.guardian.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tarek.guardian.L10n
import com.tarek.guardian.R

/**
 * QR code generation and zero-permission scanning for pairing devices.
 * Payloads use `"FG:{CODE}"` for child pairing or `"FG-PARENT:{CODE}"` for
 * inviting a second parent, while also accepting plain codes.
 */
object QrPairing {

    fun parsePairCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
        val upper = s.uppercase()
        s = when {
            upper.startsWith("FG-PARENT:") -> s.substring("FG-PARENT:".length)
            upper.startsWith("FG:") -> s.substring("FG:".length)
            else -> s
        }
        val clean = s.trim().uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        return clean.takeIf { it.length in 4..16 }
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 640): Bitmap {
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val pixels = IntArray(sizePx * sizePx)
        val dark = Color.parseColor("#0F172A")
        val light = Color.WHITE
        for (y in 0 until sizePx) {
            val rowOffset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) dark else light
            }
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }

    fun showQrDialog(
        ctx: Context,
        code: String,
        title: String,
        message: String,
        prefix: String = "FG",
        onDismiss: (() -> Unit)? = null
    ) {
        val bmp = runCatching { generateQrBitmap("$prefix:$code") }.getOrNull()
        val pad = (16 * ctx.resources.displayMetrics.density).toInt()
        val qrSize = (220 * ctx.resources.displayMetrics.density).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad / 2)
        }
        root.addView(TextView(ctx).apply {
            text = message
            textSize = 14f
            gravity = Gravity.CENTER
        })
        if (bmp != null) {
            root.addView(ImageView(ctx).apply {
                setImageBitmap(bmp)
                layoutParams = LinearLayout.LayoutParams(qrSize, qrSize).apply {
                    topMargin = pad
                }
            })
        }
        root.addView(TextView(ctx).apply {
            text = code.toCharArray().joinToString(" ")
            textSize = 22f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(com.tarek.guardian.ThemeManager.primaryColor(ctx))
            gravity = Gravity.CENTER
            setPadding(0, pad / 2, 0, 0)
        })

        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(root)
            .setNeutralButton(R.string.copy_code) { _, _ ->
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("pair_code", code))
                Toast.makeText(ctx, L10n.s(R.string.code_copied, code), Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { onDismiss?.invoke() }
            .show()
    }

    fun scanQr(act: Activity, onCode: (String) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        try {
            GmsBarcodeScanning.getClient(act, options)
                .startScan()
                .addOnSuccessListener { barcode ->
                    val parsed = parsePairCode(barcode.rawValue)
                    if (parsed != null) {
                        onCode(parsed)
                    } else {
                        Toast.makeText(act, L10n.s(R.string.pair_invalid_code), Toast.LENGTH_SHORT).show()
                    }
                }
                .addOnFailureListener {
                    Toast.makeText(act, L10n.s(R.string.qr_scan_unavailable), Toast.LENGTH_LONG).show()
                }
        } catch (_: Exception) {
            Toast.makeText(act, L10n.s(R.string.qr_scan_unavailable), Toast.LENGTH_LONG).show()
        }
    }
}
