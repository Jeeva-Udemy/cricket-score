package com.example.cricketscorer.ui

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Renders [text] (the 6-character Match Code) as a black-on-white QR bitmap using zxing.
 * Pure on-device rendering — no permissions or network needed. Returns null if [text] is
 * blank or somehow fails to encode.
 */
fun generateQrCodeBitmap(text: String, sizePx: Int = 512): ImageBitmap? {
    if (text.isBlank()) return null
    return runCatching {
        val bitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        val black = Color.Black.toArgb()
        val white = Color.White.toArgb()
        // One write for the whole picture instead of one per dot.
        val dots = IntArray(sizePx * sizePx) { i -> if (bitMatrix[i % sizePx, i / sizePx]) black else white }
        bitmap.setPixels(dots, 0, sizePx, 0, 0, sizePx, sizePx)
        bitmap.asImageBitmap()
    }.getOrNull()
}

/** The QR code of [text], drawn off the main thread. Always black on white, also in dark mode:
 *  scanners need that. */
@Composable
internal fun QrImage(text: String, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, text) {
        value = withContext(Dispatchers.Default) { generateQrCodeBitmap(text) }
    }
    Box(modifier.background(Color.White, MaterialTheme.shapes.small).padding(8.dp)) {
        bitmap?.let { Image(it, contentDescription = "QR code for $text", modifier = Modifier.fillMaxSize()) }
    }
}

/**
 * Launches Google's built-in code-scanner UI (a full-screen Activity supplied by Play
 * services) to scan a QR code, then hands the decoded text back via [onResult]. No CAMERA
 * permission is requested by this app — Play services owns that permission itself, which is
 * also why [context] should be an Activity context (it starts an Activity for the result
 * under the hood).
 */
fun scanQrCodeForMatch(
    context: Context,
    onResult: (String) -> Unit,
    onFailure: (String) -> Unit
) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()
    GmsBarcodeScanning.getClient(context, options)
        .startScan()
        .addOnSuccessListener { barcode ->
            val value = barcode.rawValue?.trim()
            if (value.isNullOrBlank()) {
                onFailure("That QR code didn't contain a match code.")
            } else {
                onResult(value)
            }
        }
        .addOnFailureListener { e ->
            onFailure(e.message ?: "Couldn't scan the code. Try entering it manually.")
        }
        .addOnCanceledListener { /* user backed out of the scanner — no error to show */ }
}

/**
 * req #5: "sometime it shows just packages or module is downloading msg, instead show some
 * loading icon like how much percentage is downloaded." The QR scanner needs Google Play
 * services' on-device barcode-scanning module — if it isn't installed yet, launching
 * [scanQrCodeForMatch] directly shows Play Services' own generic "Getting things ready" sheet
 * with no real progress. Pre-installing the module ourselves via [ModuleInstall] first lets the
 * caller show its own percentage-based progress UI instead (see RoomsScreen's scan flow) —
 * launching the scanner afterwards is then instant since the module is already there.
 */
fun ensureBarcodeScannerModuleInstalled(
    context: Context,
    onProgress: (percent: Int) -> Unit,
    onReady: () -> Unit,
    onFailure: (String) -> Unit
) {
    val scannerClient = GmsBarcodeScanning.getClient(context)
    val moduleInstallClient = ModuleInstall.getClient(context)

    moduleInstallClient.areModulesAvailable(scannerClient)
        .addOnSuccessListener { response ->
            if (response.areModulesAvailable()) {
                onReady()
            } else {
                val request = ModuleInstallRequest.newBuilder()
                    .addApi(scannerClient)
                    .setListener { update ->
                        val progress = update.progressInfo
                        if (progress != null && progress.totalBytesToDownload > 0) {
                            val percent = (progress.bytesDownloaded * 100 / progress.totalBytesToDownload)
                                .toInt()
                                .coerceIn(0, 100)
                            onProgress(percent)
                        }
                    }
                    .build()
                moduleInstallClient.installModules(request)
                    .addOnSuccessListener { onReady() }
                    .addOnFailureListener { e ->
                        onFailure(
                            e.message ?: "Couldn't download the scanner. Check your connection and try again."
                        )
                    }
            }
        }
        .addOnFailureListener { e ->
            onFailure(e.message ?: "Couldn't check the scanner's download status.")
        }
}
