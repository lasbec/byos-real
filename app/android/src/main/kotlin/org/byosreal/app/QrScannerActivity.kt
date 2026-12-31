package org.byosreal.app

import android.os.Bundle
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView

class QrScannerActivity : CaptureActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scanner = findViewById<DecoratedBarcodeView>(R.id.zxing_barcode_scanner)
        scanner.barcodeView.cameraSettings.isContinuousFocusEnabled = true
    }
}
