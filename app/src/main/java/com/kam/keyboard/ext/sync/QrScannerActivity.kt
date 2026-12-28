package com.kam.keyboard.ext.sync

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.InvertedLuminanceSource
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * 100% Open-Source CameraX + ZXing QR Code Scanner Activity for pairing with KamSync Desktop.
 * Zero Google Play Services dependency; compatible with Android 16 & 17+.
 */
class QrScannerActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val handled = AtomicBoolean(false)
    private val qrReader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
        )
    }
    @android.annotation.SuppressLint("InvalidFragmentVersionForActivityResult")
    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission is required to scan QR code", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(previewView)

        // Viewfinder guide frame
        val frameSize = dp(230)
        val guide = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(3), Color.parseColor("#60A5FA"))
                setColor(Color.TRANSPARENT)
            }
            layoutParams = FrameLayout.LayoutParams(frameSize, frameSize, Gravity.CENTER)
        }
        root.addView(guide)

        val hintTv = TextView(this).apply {
            text = "Point camera at KamSync Desktop QR Code"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#AA0F172A"))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(48)
            }
        }
        root.addView(hintTv)

        val closeTv = TextView(this).apply {
            text = "✕ Cancel"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#AA1E293B"))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = dp(42)
                marginStart = dp(18)
            }
            setOnClickListener { finish() }
        }
        root.addView(closeTv)

        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        analyzeFrame(imageProxy)
                    }
                }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(image: ImageProxy) {
        if (handled.get()) {
            image.close()
            return
        }
        try {
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val data = ByteArray(buffer.remaining())
            buffer.get(data)

            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride

            val luma = if (rowStride == width) {
                data
            } else {
                val packed = ByteArray(width * height)
                for (y in 0 until height) {
                    val srcOffset = y * rowStride
                    if (srcOffset + width <= data.size) {
                        System.arraycopy(data, srcOffset, packed, y * width, width)
                    }
                }
                packed
            }

            val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
            val result = tryDecodeSource(source) ?: run {
                // Portrait camera sensors frequently deliver 90-degree rotated YUV frames
                val rotated = rotateYuv90(luma, width, height)
                val rotSource = PlanarYUVLuminanceSource(rotated, height, width, 0, 0, height, width, false)
                tryDecodeSource(rotSource)
            }

            val qrText = result?.text
            if (!qrText.isNullOrBlank()) {
                val parsed = KamSyncConfig.parseAndSaveQrJson(this, qrText)
                if (parsed != null && handled.compareAndSet(false, true)) {
                    runOnUiThread {
                        KamSyncManager.disconnect()
                        KamSyncManager.connectIfPaired(this)
                        Toast.makeText(
                            this,
                            "Paired with ${parsed.deviceName} (${parsed.ip}) ✓",
                            Toast.LENGTH_SHORT
                        ).show()
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    private fun tryDecodeSource(source: LuminanceSource): Result? {
        runCatching { qrReader.decodeWithState(BinaryBitmap(HybridBinarizer(source))) }
            .getOrNull()?.let { qrReader.reset(); return it }
        qrReader.reset()
        runCatching { qrReader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))) }
            .getOrNull()?.let { qrReader.reset(); return it }
        qrReader.reset()
        val inverted = InvertedLuminanceSource(source)
        runCatching { qrReader.decodeWithState(BinaryBitmap(HybridBinarizer(inverted))) }
            .getOrNull()?.let { qrReader.reset(); return it }
        qrReader.reset()
        return null
    }

    private fun rotateYuv90(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height)
        var i = 0
        for (x in 0 until width) {
            for (y in height - 1 downTo 0) {
                out[i++] = data[y * width + x]
            }
        }
        return out
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()
}
