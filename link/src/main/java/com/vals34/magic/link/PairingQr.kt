package com.vals34.magic.link

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanOptions

/**
 * QR d'appairage avec zxing-android-embedded (journeyapps, Apache-2.0) : génération côté
 * récepteur, options de scan côté émetteur (à lancer avec registerForActivityResult(ScanContract())).
 */
object PairingQr {
    fun bitmap(info: PairingInfo, sizePx: Int = 720): Bitmap =
        BarcodeEncoder().encodeBitmap(
            info.toQrPayload(), BarcodeFormat.QR_CODE, sizePx, sizePx,
            mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )

    /** Discret : pas de bip, QR uniquement. */
    fun scanOptions(): ScanOptions = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt("Scanne le QR du récepteur")
        .setBeepEnabled(false)
        .setOrientationLocked(false)

    fun parseScan(contents: String?): PairingInfo? = contents?.let(PairingInfo::fromQrPayload)
}
