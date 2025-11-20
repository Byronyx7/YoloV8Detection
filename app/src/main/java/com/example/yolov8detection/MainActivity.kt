package com.example.yolov8detection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.image.ops.ResizeOp
import org.tensorflow.lite.support.tensorbuffer.TensorBuffer
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private fun now() = System.currentTimeMillis()

    // UI
    private lateinit var imageView: ImageView
    private lateinit var selectButton: Button
    private lateinit var cameraButton: Button
    private lateinit var detectButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var resultText: TextView

    // Permissions & Location
    private val REQUEST_CODE_PERMISSIONS = 101
    private var currentPhotoUri: android.net.Uri? = null
    private var locationManager: LocationManager? = null
    private var currentLocation: Location? = null

    // YOLO TFLite
    private lateinit var tfliteInterpreter: Interpreter
    private val MODEL_INPUT_SIZE = 640
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private lateinit var imageProcessor: ImageProcessor

    // Current image & detections
    private var currentBitmap: Bitmap? = null
    private var lastDetections: List<Detection> = emptyList()
    private var isDetecting = false // Flag to prevent overlapping detections

    // Data class
    data class Detection(val box: RectF, val confidence: Float, val classIndex: Int)

    // COCO classes
    private val cocoClasses = listOf(
        "fertile", "parthenocarpy"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // UI init
        imageView = findViewById(R.id.imageView)
        selectButton = findViewById(R.id.selectButton)
        cameraButton = findViewById(R.id.cameraButton)
        detectButton = findViewById(R.id.detectButton)
        progressBar = findViewById(R.id.progressBar)
        resultText = findViewById(R.id.resultText)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        detectButton.text = "Save Results" // Button repurposed

        if (!allPermissionsGranted()) requestAppPermissions()

        // Load YOLO TFLite manually with multithreading
        loadTFLiteModel()

        // Preprocess image
        imageProcessor = ImageProcessor.Builder()
            .add(ResizeOp(MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, ResizeOp.ResizeMethod.BILINEAR))
            .add(NormalizeOp(0.0f, 255.0f))
            .build()

        // Button listeners
        selectButton.setOnClickListener { pickImageFromGallery() }
        cameraButton.setOnClickListener { if (allPermissionsGranted()) openCamera() else requestAppPermissions() }
        
        // CHANGED: Button now only saves results
        detectButton.setOnClickListener {
            currentBitmap?.let { bitmap ->
                runYOLO(bitmap, saveResults = true)
            } ?: showToast("No detection performed yet")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tfliteInterpreter.close()
        scope.cancel()
    }

    private fun updateSdCardStatus() {
        if (StorageManager.isSdCardAvailable(this)) {
            selectButton.isEnabled = true
            cameraButton.isEnabled = true
            detectButton.isEnabled = true
            selectButton.alpha = 1f
            cameraButton.alpha = 1f
            detectButton.alpha = 1f
            showToast("SD card found. Features enabled.")
        } else {
            selectButton.isEnabled = false
            cameraButton.isEnabled = false
            detectButton.isEnabled = false
            selectButton.alpha = 0.4f
            cameraButton.alpha = 0.4f
            detectButton.alpha = 0.4f
            showToast("No SD card found. Some features are disabled.")
        }
    }

    // ------------------------------- 
// Permissions
// -------------------------------
    private fun getRequiredPermissions(): Array<String> {
        val perms = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        perms.add(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE)
        return perms.toTypedArray()
    }

    private fun allPermissionsGranted() = getRequiredPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAppPermissions() = ActivityCompat.requestPermissions(this, getRequiredPermissions(), REQUEST_CODE_PERMISSIONS)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!allPermissionsGranted()) showToast("Permissions not granted. App cannot work!")
    }

    // ------------------------------- 
// Gallery & Camera
// -------------------------------
    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, it)
            currentBitmap = bitmap
            imageView.setImageBitmap(bitmap)
            resultText.text = "Image selected"
            
            // CHANGED: Run detection immediately (visual only)
            runYOLO(bitmap, saveResults = false)
        }
    }

    private fun pickImageFromGallery() = galleryLauncher.launch("image/*")

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            currentPhotoUri?.let { uri ->
                val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, uri)
                currentBitmap = bitmap
                imageView.setImageBitmap(bitmap)
                resultText.text = "Photo captured"
                
                // CHANGED: Run detection immediately (visual only)
                runYOLO(bitmap, saveResults = false)
            }
        }
    }

    private fun openCamera() {
        val photoFile = createImageFile()
        currentPhotoUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", photoFile)
        cameraLauncher.launch(currentPhotoUri)
    }

    private fun createImageFile(): File {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val storageDir = StorageManager.getStorageDirectory(this)
        return File(storageDir, "IMG_$timestamp.jpg")
    }

    // ------------------------------- 
// Load YOLO TFLite
// -------------------------------
    private fun loadTFLiteModel() {
        try {
            val fileDescriptor = assets.openFd("Fruitset_20_float16.tflite")
            val inputStream = fileDescriptor.createInputStream()
            val fileChannel = inputStream.channel
            val startOffset = fileDescriptor.startOffset
            val declaredLength = fileDescriptor.declaredLength
            val modelBuffer = fileChannel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
            inputStream.close()

            val options = Interpreter.Options()
            options.setNumThreads(Runtime.getRuntime().availableProcessors())
            options.setUseXNNPACK(true)

            tfliteInterpreter = Interpreter(modelBuffer, options)
            Log.d("YOLO", "Interpreter loaded with ${Runtime.getRuntime().availableProcessors()} threads")
        } catch (e: Exception) {
            e.printStackTrace()
            showToast("Failed to load TFLite model")
        }
    }


    // ------------------------------- 
// Run YOLO detection
// -------------------------------
    private fun runYOLO(bitmap: Bitmap, saveResults: Boolean) {
        if (isDetecting) {
            if (saveResults) showToast("Please wait, detection in progress...")
            return
        }

        isDetecting = true
        progressBar.visibility = ProgressBar.VISIBLE
        resultText.text = "Detecting..."

        scope.launch {
            val outputBitmap = detect(bitmap)

            withContext(Dispatchers.Main) {
                isDetecting = false
                imageView.setImageBitmap(outputBitmap)
                progressBar.visibility = ProgressBar.GONE
                resultText.text = "Detection complete"

                if (saveResults) {
                    val timestamp = SimpleDateFormat("yyMMdd_HHmmss", Locale.getDefault()).format(Date())
                    saveImageToDownloads(currentBitmap!!, lastDetections, timestamp)
                    saveDetectionMetadata(lastDetections, outputBitmap, timestamp)
                    showToast("Image and CSV metadata saved")
                }
            }
        }
    }

    // ------------------------------- 
// Detect & Profiling
// -------------------------------
    private suspend fun detect(bitmap: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val tStart = System.currentTimeMillis()
        try {
            val tensorImage = TensorImage(DataType.FLOAT32).apply { load(bitmap) }
            val processedImage = imageProcessor.process(tensorImage)
            val inputBuffer = TensorBuffer.createFixedSize(
                intArrayOf(1, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, 3), DataType.FLOAT32
            ).apply { loadBuffer(processedImage.buffer) }

            val outputBuffer = TensorBuffer.createFixedSize(tfliteInterpreter.getOutputTensor(0).shape(), DataType.FLOAT32)
            tfliteInterpreter.run(inputBuffer.buffer, outputBuffer.buffer)
            val out0 = outputBuffer.floatArray

            val numProposals = out0.size / 6
            val transposedOut = FloatArray(out0.size)
            for (i in 0 until numProposals)
                for (j in 0 until 6)
                    transposedOut[i * 6 + j] = out0[j * numProposals + i]

            val detections = mutableListOf<Detection>()
            for (i in 0 until numProposals) {
                val base = i * 6
                var maxConf = 0f
                var maxIdx = -1
                for (j in 4 until 6) if (transposedOut[base + j] > maxConf) { maxConf = transposedOut[base + j]; maxIdx = j - 4 }
                if (maxConf > 0.25f) {
                    val cx = transposedOut[base]; val cy = transposedOut[base + 1]
                    val w = transposedOut[base + 2]; val h = transposedOut[base + 3]
                    detections.add(Detection(RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f), maxConf, maxIdx))
                }
            }

            val finalDetections = nonMaxSuppression(detections)
            lastDetections = finalDetections

            val mutableBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(mutableBitmap)

            finalDetections.forEach { det ->
                val box = det.box
                val left = box.left * bitmap.width
                val top = box.top * bitmap.height
                val right = box.right * bitmap.width
                val bottom = box.bottom * bitmap.height



                // Force only 2 very different colors for 2 classes
                val fixedColors = arrayOf(
                    Color.RED,      // Class 0
                    Color.CYAN      // Class 1
                )

                val classColor = fixedColors[det.classIndex % fixedColors.size]

                val boxPaint = Paint().apply {
                    color = classColor
                    style = Paint.Style.STROKE
                    strokeWidth = 25f
                    isAntiAlias = true
                }

                canvas.drawRect(left, top, right, bottom, boxPaint)
            }

            // --- ADD LEGEND (SCALED UP + BACKGROUND) ---
            val legendTextSize = 80f
            val boxSize = 80f
            val startX = 50f
            val startY = 80f
            val padding = 40f
            val lineSpacing = 20f
            val backgroundPadding = 30f

            val legendPaint = Paint().apply {
                style = Paint.Style.FILL
                textSize = legendTextSize
                typeface = Typeface.DEFAULT_BOLD
                color = Color.WHITE
                setShadowLayer(4f, 2f, 2f, Color.BLACK)
            }

            // Calculate background dimensions
            val legendWidth = 700f // Approximate width
            val legendHeight = (boxSize * 2) + lineSpacing + (padding * 2)
            
            // Draw Semi-Transparent Background
            val bgPaint = Paint().apply {
                color = Color.argb(150, 0, 0, 0) // Black with transparency
                style = Paint.Style.FILL
            }
            canvas.drawRect(
                startX - backgroundPadding,
                startY - boxSize - backgroundPadding,
                startX + legendWidth,
                startY + boxSize + lineSpacing + backgroundPadding,
                bgPaint
            )
            
            // Draw Fertile (RED)
            val redPaint = Paint().apply { color = Color.RED; style = Paint.Style.FILL }
            canvas.drawRect(startX, startY - boxSize + 10, startX + boxSize, startY + 10, redPaint)
            canvas.drawText("Fertile", startX + boxSize + padding, startY, legendPaint)
            
            // Draw Parthenocarpy (CYAN)
            val cyanPaint = Paint().apply { color = Color.CYAN; style = Paint.Style.FILL }
            val nextY = startY + boxSize + lineSpacing
            canvas.drawRect(startX, nextY - boxSize + 10, startX + boxSize, nextY + 10, cyanPaint)
            canvas.drawText("Parthenocarpy", startX + boxSize + padding, nextY, legendPaint)

            mutableBitmap

        } catch (e: Exception) {
            e.printStackTrace()
            bitmap
        } finally {
            val tEnd = System.currentTimeMillis()
            Log.d("YOLO-PROFILE", "TOTAL detect() TIME = ${tEnd - tStart} ms")
        }
    }

    private fun nonMaxSuppression(detections: List<Detection>, iouThreshold: Float = 0.5f): List<Detection> {
        val sorted = detections.sortedByDescending { it.confidence }
        val selected = mutableListOf<Detection>()
        for (det in sorted)
            if (selected.none { calculateIoU(it.box, det.box) > iouThreshold }) selected.add(det)
        return selected
    }

    private fun calculateIoU(box1: RectF, box2: RectF): Float {
        val x1 = maxOf(box1.left, box2.left)
        val y1 = maxOf(box1.top, box2.top)
        val x2 = minOf(box1.right, box2.right)
        val y2 = minOf(box1.bottom, box2.bottom)
        val intersection = maxOf(0f, x2 - x1) * maxOf(0f, y2 - y1)
        val union = (box1.right - box1.left) * (box1.bottom - box1.top) +
                (box2.right - box2.left) * (box2.bottom - box2.top) - intersection
        return intersection / union
    }

    private fun saveImageToDownloads(bitmap: Bitmap, detections: List<Detection>, timestamp: String): String? {
        return try {
            val saveDir = StorageManager.getStorageDirectory(this)
            val fileName = "fs(V1)_${timestamp}.jpg"
            val imageFile = File(saveDir, fileName)

            FileOutputStream(imageFile).use { out ->
                // Save the original unmodified bitmap
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }

            showToast("Saved ORIGINAL image to ${saveDir.name}")
            imageFile.absolutePath

        } catch (e: Exception) {
            e.printStackTrace()
            showToast("Error saving original image")
            null
        }
    }


    private fun saveDetectionMetadata(detections: List<Detection>, bitmap: Bitmap, timestamp: String) {
        if (detections.isEmpty()) return

        try {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {

                currentLocation = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            }

            val latitude = currentLocation?.latitude ?: 0.0
            val longitude = currentLocation?.longitude ?: 0.0
            // val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

            val saveDir = StorageManager.getStorageDirectory(this)

            val csvFile = File(
                saveDir,
                "fs(V1)_${timestamp}.csv"
            )

            FileOutputStream(csvFile, true).bufferedWriter().use { writer ->
                writer.append("Class,Score,X,Y,W,H,Lat,Lon,TS\n")
                detections.forEach { det ->
                    val label = cocoClasses[det.classIndex]
                    val conf = "%.2f".format(det.confidence)
                    val box = det.box
                    val x = (box.left * bitmap.width).toInt()
                    val y = (box.top * bitmap.height).toInt()
                    val w = ((box.right - box.left) * bitmap.width).toInt()
                    val h = ((box.bottom - box.top) * bitmap.height).toInt()
                    writer.append("$label,$conf,$x,$y,$w,$h,$latitude,$longitude,$timestamp\n")
                }
            }

            showToast("CSV metadata saved to ${saveDir.name}")

        } catch (e: Exception) {
            e.printStackTrace()
            showToast("Error saving metadata")
        }
    }

    private fun showToast(msg: String) = runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
}
