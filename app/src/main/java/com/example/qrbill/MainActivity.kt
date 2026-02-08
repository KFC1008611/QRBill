// 关键改动：将包名修正为和你项目一致
package com.example.qrbill

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var cameraExecutor: ExecutorService
    private val CAMERA_REQUEST_CODE = 101

    private lateinit var cameraPreview: PreviewView
    private lateinit var scanResultText: TextView
    private lateinit var flashButton: ImageButton

    // 新增变量：用于存储上一次扫描到的有效值
    private var lastScannedValue: String? = null
    // 新增变量：用于控制相机和手电筒
    private var camera: Camera? = null
    private var isTorchOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        cameraPreview = findViewById(R.id.camera_preview)
        scanResultText = findViewById(R.id.scan_result_text)
        flashButton = findViewById(R.id.toggle_flash)

        cameraExecutor = Executors.newSingleThreadExecutor()

        // 为手电筒按钮设置点击事件
        flashButton.setOnClickListener {
            camera?.let {
                if (it.cameraInfo.hasFlashUnit()) {
                    isTorchOn = !isTorchOn
                    it.cameraControl.enableTorch(isTorchOn)
                    updateFlashButtonIcon()
                } else {
                    Toast.makeText(this, "该设备没有闪光灯", Toast.LENGTH_SHORT).show()
                }
            }
        }

        checkCameraPermission()
    }

    private fun checkCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST_CODE)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(cameraPreview.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setTargetResolution(Size(1920, 1080))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, QrCodeAnalyzer { qrCodeValue ->
                        runOnUiThread {
                            processInvoiceQrCode(qrCodeValue)
                        }
                    })
                }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            try {
                cameraProvider.unbindAll()
                // 绑定用例到相机，并获取Camera对象实例
                camera = cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageAnalyzer)
                // 初始化手电筒按钮状态
                updateFlashButtonIcon()
            } catch (exc: Exception) {
                Log.e("QRCodeScanner", "用例绑定失败", exc)
                Toast.makeText(this, "相机启动失败", Toast.LENGTH_SHORT).show()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * 新增函数：根据手电筒状态更新按钮图标
     */
    private fun updateFlashButtonIcon() {
        if (isTorchOn) {
            flashButton.setImageResource(R.drawable.ic_flash_off)
        } else {
            flashButton.setImageResource(R.drawable.ic_flash_on)
        }
    }

    private fun processInvoiceQrCode(qrCodeValue: String) {
        if (qrCodeValue == lastScannedValue) {
            return
        }
        lastScannedValue = qrCodeValue
        val parts = qrCodeValue.split(",")
        if (parts.size == 8) {
            val invoiceCode = parts[3]
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("发票代码", invoiceCode)
            clipboard.setPrimaryClip(clip)
            scanResultText.text = "发票代码已复制: $invoiceCode"
            Toast.makeText(this, "发票代码已复制到剪贴板", Toast.LENGTH_SHORT).show()
        } else {
            scanResultText.text = "不是发票二维码。"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                Toast.makeText(this, "请授予相机权限才能使用扫描功能", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }

    private class QrCodeAnalyzer(private val onQrCodeScanned: (String) -> Unit) : ImageAnalysis.Analyzer {

        private val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()

        private val scanner = BarcodeScanning.getClient(options)

        @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
        override fun analyze(imageProxy: ImageProxy) {
            val mediaImage = imageProxy.image
            if (mediaImage != null) {
                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

                scanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        if (barcodes.isNotEmpty()) {
                            val barcode = barcodes.first()
                            val rawValue = barcode.rawValue
                            if (rawValue != null) {
                                onQrCodeScanned(rawValue)
                            }
                        }
                    }
                    .addOnFailureListener {
                        Log.e("QRCodeScanner", "条码扫描失败", it)
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            } else {
                imageProxy.close()
            }
        }
    }
}
