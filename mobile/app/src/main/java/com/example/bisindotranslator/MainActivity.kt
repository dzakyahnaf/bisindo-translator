package com.example.bisindotranslator

import android.Manifest
import android.graphics.*
import android.os.*
import android.util.Log
import android.view.Surface
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.bisindotranslator.ui.BboxOverlay
import com.example.bisindotranslator.ui.DetBox
import com.example.bisindotranslator.ui.ResultAdapter
import com.example.bisindotranslator.ui.ResultItem
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    // ====== UI ======
    private lateinit var previewView: PreviewView
    private lateinit var overlay: BboxOverlay
    private lateinit var loadingContainer: android.view.View
    private lateinit var efabStart: ExtendedFloatingActionButton
    private lateinit var chipServer: Chip
    private lateinit var bottomBehavior: BottomSheetBehavior<android.view.View>
    private lateinit var adapter: ResultAdapter

    // ====== CameraX ======
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var useFrontCamera = false
    private lateinit var cameraExecutor: ExecutorService

    // ====== Networking ======
    // Perbaikan: Konfigurasi OkHttpClient dengan timeout yang lebih panjang
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS) // Koneksi
        .readTimeout(15, TimeUnit.SECONDS)    // Baca data
        .writeTimeout(15, TimeUnit.SECONDS)   // Kirim data
        .build()

    private var isRunning = false
    private var isSending = false
    private var lastSendTs = 0L
    private val CAPTURE_INTERVAL_MS = 1000L

    // IP telah diperbarui ke 10.89.222.73!
    private val serverUrl = "http://192.168.2.78:5000/predict"
    private val healthUrl = "http://192.168.2.78:5000/health"

    // ====== Permission ======
    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else {
                Toast.makeText(this, "Izin kamera diperlukan", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Toolbar menu
        val toolbar = findViewById<MaterialToolbar>(R.id.topAppBar)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_settings -> { Toast.makeText(this, "Settings", Toast.LENGTH_SHORT).show(); true }
                R.id.action_info -> { Toast.makeText(this, "BISINDO Translator v1.0", Toast.LENGTH_SHORT).show(); true }
                else -> false
            }
        }
        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay) // Dibiarkan untuk menghindari error layout
        loadingContainer = findViewById(R.id.loadingContainer)
        efabStart = findViewById(R.id.efabStart)
        chipServer = findViewById(R.id.chipServer)

        val bottomSheet = findViewById<android.view.View>(R.id.bottomSheet)
        bottomBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomBehavior.state = BottomSheetBehavior.STATE_COLLAPSED

        val rv = findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults)
        adapter = ResultAdapter()
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        cameraExecutor = Executors.newSingleThreadExecutor()

        // Switch camera
        findViewById<com.google.android.material.floatingactionbutton.FloatingActionButton>(R.id.fabSwitchCamera)
            .setOnClickListener {
                useFrontCamera = !useFrontCamera
                rebindCameraUseCases()
            }

        // Start/Stop
        efabStart.setOnClickListener {
            isRunning = !isRunning
            efabStart.isEnabled = false
            Handler(Looper.getMainLooper()).postDelayed({ efabStart.isEnabled = true }, 250)
            if (isRunning) {
                efabStart.text = "Stop"
                Toast.makeText(this, "Mulai menangkap frame…", Toast.LENGTH_SHORT).show()
            } else {
                efabStart.text = "Start Translation"
                imageAnalysis?.clearAnalyzer()
            }
        }

        // Ping server
        checkServer()

        // Minta permission dan start camera
        requestCameraPermissionAndStart()
    }

    // ===== Lifecycle guards: cegah FC saat pause/resume =====

    override fun onResume() {
        super.onResume()
        // Bind ulang kalau provider sudah ada
        if (cameraProvider != null) {
            rebindCameraUseCases()
        } else {
            startCamera()
        }
    }

    override fun onPause() {
        super.onPause()
        isRunning = false
        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (_: Exception) {}
        cameraExecutor.shutdown()
    }

    // ===== Permission & start camera =====

    private fun requestCameraPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) startCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            rebindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun rebindCameraUseCases() {
        val provider = cameraProvider ?: return
        try { provider.unbindAll() } catch (_: Exception) {}

        // Preview
        val preview = Preview.Builder()
            .setTargetRotation(previewView.display?.rotation ?: Surface.ROTATION_0)
            .build()
        preview.setSurfaceProvider(previewView.surfaceProvider)

        // ImageAnalysis: RGBA_8888 agar konversi stabil (1 plane)
        imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()

        imageAnalysis?.clearAnalyzer()
        imageAnalysis?.setAnalyzer(cameraExecutor) { image ->
            try {
                val now = System.currentTimeMillis()
                if (isRunning && !isSending && now - lastSendTs >= CAPTURE_INTERVAL_MS) {
                    lastSendTs = now
                    isSending = true

                    val bmp = rgba8888ToBitmap(image) // aman untuk semua device 1.3.x
                    val rotated = rotateBitmapIfNeeded(bmp, image.imageInfo.rotationDegrees)
                    val baos = ByteArrayOutputStream()
                    rotated.compress(Bitmap.CompressFormat.JPEG, 90, baos)
                    val bytes = baos.toByteArray()
                    sendBytesToServer(bytes, rotated.width, rotated.height)
                }
            } catch (t: Throwable) {
                Log.e("Analyzer", "Frame error: ${t.message}", t)
                isSending = false
            } finally {
                image.close() // WAJIB, hindari deadlock & FC
            }
        }

        val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA
        try {
            provider.bindToLifecycle(this, selector, preview, imageAnalysis)
        } catch (e: Exception) {
            Log.e("CameraBind", "bindToLifecycle failed: ${e.message}", e)
            Toast.makeText(this, "Gagal bind camera: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ===== Converter: RGBA_8888 ImageProxy -> Bitmap =====

    private fun rgba8888ToBitmap(image: ImageProxy): Bitmap {
        // RGBA_8888: 1 plane (planes[0])
        val plane = image.planes[0]
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride           // bisa > width*4
        val pixelStride = plane.pixelStride       // biasanya 4
        val buffer = plane.buffer
        buffer.rewind()

        // Susun ulang per baris untuk hilangkan padding rowStride
        val rgba = ByteBuffer.allocate(width * height * 4)
        val row = ByteArray(rowStride)
        for (y in 0 until height) {
            buffer.position(y * rowStride)
            buffer.get(row, 0, rowStride)
            rgba.put(row, 0, width * pixelStride)
        }
        rgba.rewind()

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(rgba)
        return bmp
    }

    private fun rotateBitmapIfNeeded(src: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return src
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    // ===== Networking =====

    private fun checkServer() {
        val req = Request.Builder().url(healthUrl).build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Tampilkan pesan error jika server offline
                if (!isFinishing) runOnUiThread {
                    chipServer.text = "Server: Offline"
                    Toast.makeText(this@MainActivity, "Gagal cek server: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onResponse(call: Call, response: Response) {
                response.close()
                if (!isFinishing) runOnUiThread { chipServer.text = "Server: Online" }
            }
        })
    }

    private fun sendBytesToServer(jpegBytes: ByteArray, frameW: Int, frameH: Int) {
        runOnUiThread { showLoading(true) }

        val reqBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "image", "frame.jpg",
                jpegBytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
            )
            .build()

        val req = Request.Builder().url(serverUrl).post(reqBody).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                isSending = false
                if (!isFinishing) runOnUiThread {
                    showLoading(false)
                    // Menampilkan pesan error yang lebih jelas (termasuk jenis pengecualian)
                    val errorMsg = "Gagal kirim: ${e.javaClass.simpleName}: ${e.message}"
                    Toast.makeText(this@MainActivity, errorMsg, Toast.LENGTH_LONG).show()
                    Log.e("Networking", errorMsg, e) // Log error untuk debugging
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string().orEmpty()
                response.close()
                isSending = false
                if (!isFinishing) runOnUiThread {
                    showLoading(false)
                    applyPrediction(body, frameW, frameH)
                }
            }
        })
    }

    // ===== Parsing hasil & overlay (Diubah untuk KLASIFIKASI) =====

    private fun applyPrediction(json: String, fw: Int, fh: Int) {
        try {
            val root = JSONObject(json)
            // Pastikan JSON memiliki kunci "predictions"
            val arr = root.optJSONArray("predictions") ?: return

            val items = mutableListOf<ResultItem>()

            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val label = p.getString("label")
                val conf = p.getDouble("confidence").toFloat()

                // TIDAK ADA LAGI PEMBACAAN 'bbox'

                items.add(ResultItem(label, conf))
            }

            // Hapus atau nonaktifkan pembaruan overlay dan cermin kotak (Mirror Boxes)
            // Karena tidak ada bounding box, overlay tidak bisa digambar.
            overlay.setBoxes(emptyList())

            adapter.submitList(items)

            if (items.isNotEmpty()) {
                bottomBehavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        } catch (e: Exception) {
            // Ini akan menangkap jika JSON tidak sesuai format klasifikasi (label, confidence)
            Toast.makeText(this, "Parse error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // Fungsi mirrorBoxesHorizontally dan DetBox tidak diperlukan lagi untuk klasifikasi
    private fun mirrorBoxesHorizontally(list: MutableList<DetBox>, fw: Int) {
        // Dikosongkan, namun idealnya dihapus dari file
    }

    private fun showLoading(show: Boolean) {
        loadingContainer.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
        efabStart.isEnabled = !show
    }
}