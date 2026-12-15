package com.skimgh20.kkamangcamera

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 까망카메라 (네이티브, CameraX)
 *
 * 모드 4개(셀피/콘서트/브이로그/제품) + 모든 모드에서 사진/동영상 교체.
 * 미리보기/사진/영상을 라이프사이클에 바인딩하므로 다른 앱에 갔다 와도
 * 미리보기가 자동으로 다시 켜진다.
 */
class MainActivity : ComponentActivity() {

    private enum class Mode(val desc: String, val lensFacing: Int, val defaultVideo: Boolean) {
        SELFIE("🤳 셀피 · 전면 카메라", CameraSelector.LENS_FACING_FRONT, false),
        CONCERT(
            "🎤 콘서트 · 줌은 화면을 두 손가락으로 벌려도 돼. 폰을 두 손으로 잡고 팔꿈치를 몸에 붙이면 덜 흔들려.",
            CameraSelector.LENS_FACING_BACK, false
        ),
        VLOG("👶 육아 브이로그 · 영상 촬영 모드", CameraSelector.LENS_FACING_BACK, true),
        PRODUCT("🛍️ 제품 촬영 · 격자선과 정사각형 가이드", CameraSelector.LENS_FACING_BACK, false)
    }

    private enum class FlashMode(val label: String) {
        OFF("⚡ 끔"), AUTO("⚡ 자동"), ON("⚡ 켬"), TORCH("🔦 손전등")
    }

    // ---- 뷰 ----
    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private lateinit var countdownText: TextView
    private lateinit var modeDesc: TextView
    private lateinit var recTimeText: TextView
    private lateinit var controlsPanel: LinearLayout
    private lateinit var selfieControls: LinearLayout
    private lateinit var concertControls: LinearLayout
    private lateinit var panelInfo: TextView
    private lateinit var msgText: TextView
    private lateinit var shootBtn: Button
    private lateinit var flashBtn: Button
    private lateinit var settingsBtn: Button
    private lateinit var timerBtn: Button
    private lateinit var mirrorBtn: Button
    private lateinit var zoomSeek: SeekBar
    private lateinit var zoomValue: TextView
    private lateinit var brightnessSeek: SeekBar
    private lateinit var brightnessValue: TextView
    private lateinit var mediaPhotoBtn: Button
    private lateinit var mediaVideoBtn: Button
    private lateinit var thumbView: ImageView
    private lateinit var tabButtons: Map<Mode, Button>

    // ---- 상태 ----
    private var mode: Mode = Mode.SELFIE
    private var isVideo: Boolean = false
    private var lensFacing: Int = CameraSelector.LENS_FACING_FRONT
    private var flashMode: FlashMode = FlashMode.OFF
    private var timerOn: Boolean = false
    private var mirrorOn: Boolean = true
    private var settingsOpen: Boolean = false
    private var busy: Boolean = false
    private var recording: Recording? = null
    private var isRecording: Boolean = false
    private var recStartedAt: Long = 0L
    private var lastSavedUri: Uri? = null

    // ---- 카메라 ----
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private lateinit var cameraExecutor: ExecutorService
    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- 인텐트 (기본 카메라 / 결과 반환) ----
    private var captureIntentAction: String? = null
    private var callerOutputUri: Uri? = null
    private var pendingTempFile: File? = null
    private var pendingVideoTempFile: File? = null
    private var pendingOutputStream: OutputStream? = null

    private var orientationListener: OrientationEventListener? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val cameraGranted = result[Manifest.permission.CAMERA] == true ||
                hasPermission(Manifest.permission.CAMERA)
            if (cameraGranted) {
                startCamera()
            } else {
                msg("카메라 권한이 필요해. 설정에서 허용해줘.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        cameraExecutor = Executors.newSingleThreadExecutor()

        bindViews()
        applyWindowInsets()
        readCaptureIntent(intent)
        setupUi()
        setupTouch()
        setupOrientation()

        // 인텐트로 열렸으면 그에 맞는 기본값으로 시작한다.
        when (captureIntentAction) {
            MediaStore.ACTION_VIDEO_CAPTURE -> {
                mode = Mode.VLOG
                isVideo = true
                lensFacing = Mode.VLOG.lensFacing
            }
            MediaStore.ACTION_IMAGE_CAPTURE -> {
                mode = Mode.CONCERT
                isVideo = false
                lensFacing = Mode.CONCERT.lensFacing
            }
        }
        refreshUi()

        if (hasPermission(Manifest.permission.CAMERA)) {
            startCamera()
        } else {
            requestNeededPermissions()
        }
    }

    override fun onDestroy() {
        try { recording?.stop() } catch (e: Exception) { Log.w(TAG, "녹화 정지 실패", e) }
        recording = null
        super.onDestroy()
        orientationListener?.disable()
        mainHandler.removeCallbacksAndMessages(null)
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }

    private fun bindViews() {
        previewView = findViewById(R.id.previewView)
        overlayView = findViewById(R.id.overlayView)
        countdownText = findViewById(R.id.countdownText)
        modeDesc = findViewById(R.id.modeDesc)
        recTimeText = findViewById(R.id.recTime)
        controlsPanel = findViewById(R.id.controlsPanel)
        selfieControls = findViewById(R.id.selfieControls)
        concertControls = findViewById(R.id.concertControls)
        panelInfo = findViewById(R.id.panelInfo)
        msgText = findViewById(R.id.msgText)
        shootBtn = findViewById(R.id.shootBtn)
        flashBtn = findViewById(R.id.flashBtn)
        settingsBtn = findViewById(R.id.settingsBtn)
        timerBtn = findViewById(R.id.timerBtn)
        mirrorBtn = findViewById(R.id.mirrorBtn)
        zoomSeek = findViewById(R.id.zoomSeek)
        zoomValue = findViewById(R.id.zoomValue)
        brightnessSeek = findViewById(R.id.brightnessSeek)
        brightnessValue = findViewById(R.id.brightnessValue)
        mediaPhotoBtn = findViewById(R.id.mediaPhotoBtn)
        mediaVideoBtn = findViewById(R.id.mediaVideoBtn)
        thumbView = findViewById(R.id.thumbView)
        tabButtons = mapOf(
            Mode.SELFIE to findViewById(R.id.tabSelfie),
            Mode.CONCERT to findViewById(R.id.tabConcert),
            Mode.VLOG to findViewById(R.id.tabVlog),
            Mode.PRODUCT to findViewById(R.id.tabProduct)
        )
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
        previewView.implementationMode = PreviewView.ImplementationMode.PERFORMANCE
    }

    private fun applyWindowInsets() {
        val topWrap = findViewById<View>(R.id.topWrap)
        val bottomWrap = findViewById<View>(R.id.bottomWrap)
        val topBase = topWrap.paddingTop
        val bottomBase = bottomWrap.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topWrap.setPadding(topWrap.paddingLeft, topBase + bars.top, topWrap.paddingRight, topWrap.paddingBottom)
            bottomWrap.setPadding(bottomWrap.paddingLeft, bottomWrap.paddingTop, bottomWrap.paddingRight, bottomBase + bars.bottom)
            insets
        }
    }

    private fun readCaptureIntent(intent: Intent?) {
        captureIntentAction = intent?.action
        callerOutputUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT) as? Uri
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun requestNeededPermissions() {
        val needed = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(needed.toTypedArray())
    }

    // ---------------------------------------------------------------- UI

    private fun setupUi() {
        tabButtons.forEach { (m, btn) -> btn.setOnClickListener { setMode(m) } }

        mediaPhotoBtn.setOnClickListener { setMedia(video = false) }
        mediaVideoBtn.setOnClickListener { setMedia(video = true) }

        settingsBtn.setOnClickListener {
            settingsOpen = !settingsOpen
            refreshUi()
        }

        flashBtn.setOnClickListener { cycleFlash() }

        timerBtn.setOnClickListener {
            timerOn = !timerOn
            refreshUi()
        }
        mirrorBtn.setOnClickListener {
            mirrorOn = !mirrorOn
            refreshUi()
        }

        findViewById<Button>(R.id.flipBtn).setOnClickListener { flipCamera() }
        shootBtn.setOnClickListener { onShootClicked() }

        thumbView.setOnClickListener {
            val uri = lastSavedUri ?: return@setOnClickListener
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, contentResolver.getType(uri) ?: "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "갤러리 열기 실패", e)
            }
        }

        // 줌 슬라이더: 1.0x ~ 10.0x (0.1 단위), 실제 최대 배율은 기기 한계로 제한
        zoomSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val ratio = 1f + progress / 10f
                zoomValue.text = String.format(Locale.US, "%.1fx", ratio)
                if (fromUser) applyZoom(ratio)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 밝기 슬라이더: -50 ~ +50 → 노출 보정 인덱스로 변환
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress - 50
                brightnessValue.text = if (value > 0) "+$value" else "$value"
                if (fromUser) applyBrightness(value)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun setMode(newMode: Mode) {
        if (isRecording) { msg("녹화 중에는 모드를 바꿀 수 없어."); return }
        if (busy) { msg("촬영 중에는 모드를 바꿀 수 없어."); return }
        mode = newMode
        isVideo = newMode.defaultVideo
        if (newMode != Mode.CONCERT) {
            zoomSeek.progress = 0
            brightnessSeek.progress = 50
        }
        refreshUi()
        if (lensFacing != newMode.lensFacing) {
            lensFacing = newMode.lensFacing
            bindCamera()
        } else {
            // 같은 방향이면 줌/밝기만 초기화
            applyZoom(1f)
            applyBrightness(0)
        }
    }

    private fun setMedia(video: Boolean) {
        if (isRecording) { msg("녹화 중에는 바꿀 수 없어."); return }
        isVideo = video
        refreshUi()
    }

    private fun flipCamera() {
        if (isRecording) { msg("녹화 중에는 전환할 수 없어."); return }
        if (busy) { msg("촬영 중에는 전환할 수 없어."); return }
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        bindCamera()
    }

    private fun cycleFlash() {
        val order = FlashMode.entries
        flashMode = order[(flashMode.ordinal + 1) % order.size]
        applyFlash()
        refreshUi()
    }

    private fun refreshUi() {
        modeDesc.text = mode.desc
        overlayView.showGuide = mode == Mode.PRODUCT

        tabButtons.forEach { (m, btn) ->
            btn.setBackgroundResource(if (m == mode) R.drawable.bg_pill_on else R.drawable.bg_pill)
        }
        mediaPhotoBtn.setBackgroundResource(if (!isVideo) R.drawable.bg_pill_on else R.drawable.bg_pill)
        mediaVideoBtn.setBackgroundResource(if (isVideo) R.drawable.bg_pill_on else R.drawable.bg_pill)

        shootBtn.text = when {
            isVideo && isRecording -> "정지"
            isVideo -> "녹화"
            else -> "촬영"
        }
        shootBtn.setBackgroundResource(if (isVideo) R.drawable.bg_shoot_rec else R.drawable.bg_shoot)
        shootBtn.setTextColor(if (isVideo) 0xFFFFFFFF.toInt() else 0xFF111111.toInt())

        flashBtn.text = flashMode.label
        flashBtn.setBackgroundResource(if (flashMode != FlashMode.OFF) R.drawable.bg_pill_on else R.drawable.bg_pill)
        settingsBtn.setBackgroundResource(if (settingsOpen) R.drawable.bg_pill_on else R.drawable.bg_pill)

        controlsPanel.visibility = if (settingsOpen) View.VISIBLE else View.GONE
        selfieControls.visibility = if (mode == Mode.SELFIE) View.VISIBLE else View.GONE
        concertControls.visibility = if (mode == Mode.CONCERT) View.VISIBLE else View.GONE
        when (mode) {
            Mode.VLOG -> {
                panelInfo.visibility = View.VISIBLE
                panelInfo.text = "아래 빨간 버튼을 누르면 녹화 시작, 다시 누르면 저장돼."
            }
            Mode.PRODUCT -> {
                panelInfo.visibility = View.VISIBLE
                panelInfo.text = "노란 정사각형 안에 제품을 맞춰봐. 찍으면 정사각형으로 잘려서 저장돼."
            }
            else -> panelInfo.visibility = View.GONE
        }

        timerBtn.text = if (timerOn) "⏱ 3초 켜짐" else "⏱ 3초 꺼짐"
        timerBtn.setBackgroundResource(if (timerOn) R.drawable.bg_pill_on else R.drawable.bg_pill)
        mirrorBtn.text = if (mirrorOn) "🪞 좌우반전 켜짐" else "🪞 좌우반전 꺼짐"
        mirrorBtn.setBackgroundResource(if (mirrorOn) R.drawable.bg_pill_on else R.drawable.bg_pill)
    }

    private fun msg(text: String) {
        runOnUiThread { if (!isDestroyed) msgText.text = text }
    }

    // ------------------------------------------------------------ 터치

    private fun setupTouch() {
        val scaleDetector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val zoomState = camera?.cameraInfo?.zoomState?.value ?: return true
                    val newRatio = (zoomState.zoomRatio * detector.scaleFactor)
                        .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                    camera?.cameraControl?.setZoomRatio(newRatio)
                    syncZoomSlider(newRatio)
                    return true
                }
            })
        val tapDetector = GestureDetector(this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    focusAt(e.x, e.y)
                    return true
                }
            })
        previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (!scaleDetector.isInProgress) tapDetector.onTouchEvent(event)
            true
        }
    }

    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    private fun syncZoomSlider(ratio: Float) {
        val progress = ((ratio - 1f) * 10f).roundToInt().coerceIn(0, zoomSeek.max)
        if (zoomSeek.progress != progress) zoomSeek.progress = progress
        zoomValue.text = String.format(Locale.US, "%.1fx", ratio)
    }

    private fun setupOrientation() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when {
                    orientation >= 315 || orientation < 45 -> Surface.ROTATION_0
                    orientation < 135 -> Surface.ROTATION_270
                    orientation < 225 -> Surface.ROTATION_180
                    else -> Surface.ROTATION_90
                }
                if (imageCapture?.targetRotation != rotation) {
                    imageCapture?.targetRotation = rotation
                }
                if (videoCapture?.targetRotation != rotation) {
                    videoCapture?.targetRotation = rotation
                }
            }
        }
        orientationListener?.enable()
    }

    // ------------------------------------------------------------ 카메라 바인딩

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                cameraProvider = future.get()
                bindCamera()
            } catch (e: Exception) {
                Log.e(TAG, "카메라 초기화 실패", e)
                msg("카메라를 못 켰어. 권한을 허용했는지 확인해줘.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Preview + ImageCapture + VideoCapture를 라이프사이클에 바인딩한다.
     * 바인딩이 라이프사이클을 따르므로 다른 앱에 갔다 돌아와도 미리보기가 살아난다.
     */
    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(
                AspectRatioStrategy(
                    AspectRatio.RATIO_16_9,
                    AspectRatioStrategy.FALLBACK_RULE_AUTO
                )
            )
            .build()
        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }

        val image = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .build()

        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(
                    Quality.FHD,
                    FallbackStrategy.higherQualityOrLowerThan(Quality.FHD)
                )
            )
            .build()
        val video = VideoCapture.withOutput(recorder)

        val selector = CameraSelector.Builder()
            .requireLensFacing(lensFacing)
            .build()

        try {
            provider.unbindAll()
            camera = provider.bindToLifecycle(this, selector, preview, image, video)
            imageCapture = image
            videoCapture = video
        } catch (e: Exception) {
            // 세 유스케이스 동시 바인딩이 안 되는 기기면 현재 미디어에 맞춰 줄인다.
            Log.w(TAG, "전체 바인딩 실패, 축소 바인딩 시도", e)
            try {
                provider.unbindAll()
                if (isVideo) {
                    camera = provider.bindToLifecycle(this, selector, preview, video)
                    imageCapture = null
                    videoCapture = video
                } else {
                    camera = provider.bindToLifecycle(this, selector, preview, image)
                    imageCapture = image
                    videoCapture = null
                }
                msg("이 카메라에서는 사진/동영상 중 하나만 쓸 수 있어.")
            } catch (e2: Exception) {
                Log.e(TAG, "카메라 바인딩 실패", e2)
                msg("카메라를 못 켰어. 권한을 허용했는지 확인해줘.")
                return
            }
        }

        applyFlash()
        if (mode == Mode.CONCERT) {
            applyZoom(1f + zoomSeek.progress / 10f)
            applyBrightness(brightnessSeek.progress - 50)
        } else {
            syncZoomSlider(camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f)
        }
    }

    private fun applyFlash() {
        imageCapture?.flashMode = when (flashMode) {
            FlashMode.OFF, FlashMode.TORCH -> ImageCapture.FLASH_MODE_OFF
            FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
            FlashMode.ON -> ImageCapture.FLASH_MODE_ON
        }
        val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
        if (hasFlash) {
            camera?.cameraControl?.enableTorch(flashMode == FlashMode.TORCH)
        }
    }

    private fun applyZoom(ratio: Float) {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value
        val clamped = if (state != null) {
            ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        } else ratio
        cam.cameraControl.setZoomRatio(clamped)
    }

    private fun applyBrightness(value: Int) {
        val cam = camera ?: return
        val exposure = cam.cameraInfo.exposureState
        if (!exposure.isExposureCompensationSupported) return
        val range = exposure.exposureCompensationRange
        val index = when {
            value >= 0 -> (range.upper * value / 50f).roundToInt()
            else -> (range.lower * -value / 50f).roundToInt()
        }.coerceIn(range.lower, range.upper)
        cam.cameraControl.setExposureCompensationIndex(index)
    }

    // ------------------------------------------------------------ 촬영

    private fun onShootClicked() {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            requestNeededPermissions()
            return
        }
        if (busy) return
        if (isVideo) {
            toggleRecording()
            return
        }
        busy = true
        if (mode == Mode.SELFIE && timerOn) {
            countdown(3) { takePhoto() }
        } else {
            takePhoto()
        }
    }

    private fun countdown(seconds: Int, onDone: () -> Unit) {
        countdownText.visibility = View.VISIBLE
        var remaining = seconds
        countdownText.text = remaining.toString()
        val tick = object : Runnable {
            override fun run() {
                remaining -= 1
                if (remaining <= 0) {
                    countdownText.visibility = View.GONE
                    onDone()
                } else {
                    countdownText.text = remaining.toString()
                    mainHandler.postDelayed(this, 1000)
                }
            }
        }
        mainHandler.postDelayed(tick, 1000)
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /**
     * 사진 촬영.
     * - 제품 모드: 임시 파일로 찍어 정사각형 크롭 후 저장
     * - IMAGE_CAPTURE + EXTRA_OUTPUT: 호출 앱이 준 Uri에 직접 저장 후 결과 반환
     * - IMAGE_CAPTURE (출력 없음): 썸네일 비트맵을 "data"로 반환
     * - 일반: MediaStore 갤러리에 저장 (방향은 CameraX가 정상으로 저장)
     */
    private fun takePhoto() {
        val capture = imageCapture
        if (capture == null) {
            busy = false
            msg("사진 촬영을 쓸 수 없어. 모드를 바꿔봐.")
            return
        }
        val mirror = mode == Mode.SELFIE && mirrorOn &&
            lensFacing == CameraSelector.LENS_FACING_FRONT
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = mirror
        }

        val needsTempFile = mode == Mode.PRODUCT ||
            (captureIntentAction == MediaStore.ACTION_IMAGE_CAPTURE && callerOutputUri == null)

        val outputOptions: ImageCapture.OutputFileOptions
        if (needsTempFile) {
            val temp = File(cacheDir, "kkamang_${timestamp()}.jpg")
            pendingTempFile = temp
            // 임시 파일 경로는 후처리에서 반전을 직접 적용하므로 메타데이터 반전은 끈다.
            val tempMetadata = ImageCapture.Metadata().apply { isReversedHorizontal = false }
            outputOptions = ImageCapture.OutputFileOptions.Builder(temp)
                .setMetadata(tempMetadata)
                .build()
        } else if (callerOutputUri != null &&
            captureIntentAction == MediaStore.ACTION_IMAGE_CAPTURE
        ) {
            // 호출 앱이 준 Uri에는 OutputStream으로 직접 쓴다.
            val stream = contentResolver.openOutputStream(callerOutputUri!!)
            if (stream == null) {
                busy = false
                msg("저장 위치를 열 수 없어.")
                return
            }
            pendingOutputStream = stream
            outputOptions = ImageCapture.OutputFileOptions.Builder(stream)
                .setMetadata(metadata).build()
        } else {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "kkamang_${timestamp()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KkamangCamera")
                }
            }
            outputOptions = ImageCapture.OutputFileOptions.Builder(
                contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values
            ).setMetadata(metadata).build()
        }

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    closePendingStream()
                    if (needsTempFile) {
                        processTempPhoto(mirror)
                    } else {
                        busy = false
                        val uri = output.savedUri ?: callerOutputUri
                        if (uri != null) showThumbnail(uri)
                        msg("저장했어 📸")
                        finishCaptureIntent(uri)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    closePendingStream()
                    busy = false
                    Log.e(TAG, "사진 촬영 실패", exception)
                    msg("촬영에 실패했어. 카메라 권한을 확인해줘.")
                    pendingTempFile?.delete()
                    pendingTempFile = null
                }
            }
        )
    }

    private fun closePendingStream() {
        try { pendingOutputStream?.close() } catch (e: Exception) { Log.w(TAG, "스트림 닫기 실패", e) }
        pendingOutputStream = null
    }

    /** 임시 파일 사진 후처리: EXIF 방향 적용 → (제품) 정사각형 크롭 → 저장/반환 */
    private fun processTempPhoto(mirror: Boolean) {
        val temp = pendingTempFile
        pendingTempFile = null
        if (temp == null || !temp.exists()) {
            busy = false
            msg("찍긴 했는데 저장에 실패했어.")
            return
        }
        cameraExecutor.execute {
            try {
                var bitmap = decodeUpright(temp)
                if (mirror) bitmap = flipHorizontal(bitmap)
                if (mode == Mode.PRODUCT) {
                    bitmap = squareCrop(bitmap)
                    bitmap = applyProductColor(bitmap)
                }

                val isImageCaptureIntent =
                    captureIntentAction == MediaStore.ACTION_IMAGE_CAPTURE
                when {
                    isImageCaptureIntent && callerOutputUri != null -> {
                        contentResolver.openOutputStream(callerOutputUri!!)?.use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                        } ?: throw IllegalStateException("출력 Uri를 열 수 없음")
                        runOnUiThread {
                            busy = false
                            showThumbnail(bitmap)
                            msg("저장했어 📸")
                            finishCaptureIntent(callerOutputUri)
                        }
                    }
                    isImageCaptureIntent -> {
                        // 출력 Uri가 없으면 썸네일을 data로 반환한다.
                        val thumb = scaleDown(bitmap, 512)
                        runOnUiThread {
                            busy = false
                            showThumbnail(bitmap)
                            val result = Intent().putExtra("data", thumb)
                            setResult(Activity.RESULT_OK, result)
                            finish()
                        }
                    }
                    else -> {
                        val uri = saveBitmapToGallery(bitmap)
                        runOnUiThread {
                            busy = false
                            if (uri != null) {
                                lastSavedUri = uri
                                showThumbnail(bitmap)
                                msg("저장했어 📸")
                            } else {
                                msg("찍긴 했는데 저장에 실패했어. 저장 공간을 확인해줘.")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "사진 후처리 실패", e)
                runOnUiThread {
                    busy = false
                    msg("찍긴 했는데 저장에 실패했어.")
                }
            } finally {
                temp.delete()
            }
        }
    }

    private fun decodeUpright(file: File): Bitmap {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw IllegalStateException("사진 디코딩 실패")
        val orientation = ExifInterface(file).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun flipHorizontal(bitmap: Bitmap): Bitmap {
        val matrix = Matrix().apply { postScale(-1f, 1f) }
        val flipped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (flipped !== bitmap) bitmap.recycle()
        return flipped
    }

    private fun squareCrop(bitmap: Bitmap): Bitmap {
        val side = min(bitmap.width, bitmap.height)
        val x = (bitmap.width - side) / 2
        val y = (bitmap.height - side) / 2
        val cropped = Bitmap.createBitmap(bitmap, x, y, side, side)
        if (cropped !== bitmap) bitmap.recycle()
        return cropped
    }

    /** 제품 모드 선명한 색감 (채도/대비 살짝 올림) */
    private fun applyProductColor(bitmap: Bitmap): Bitmap {
        val result = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val saturation = ColorMatrix().apply { setSaturation(1.25f) }
        val contrast = 1.12f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        saturation.postConcat(contrastMatrix)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(saturation) }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        bitmap.recycle()
        return result
    }

    private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    private fun saveBitmapToGallery(bitmap: Bitmap): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "kkamang_${timestamp()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KkamangCamera")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: return null
        return try {
            contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } ?: throw IllegalStateException("출력 스트림 없음")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "갤러리 저장 실패", e)
            contentResolver.delete(uri, null, null)
            null
        }
    }

    private fun showThumbnail(uri: Uri) {
        lastSavedUri = uri
        thumbView.visibility = View.VISIBLE
        // 큰 원본을 UI 스레드에서 디코딩하지 않도록 백그라운드에서 썸네일만 읽는다.
        cameraExecutor.execute {
            val bitmap = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    contentResolver.loadThumbnail(uri, android.util.Size(256, 256), null)
                } else {
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        ?.let { scaleDown(it, 256) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "썸네일 로딩 실패", e)
                null
            }
            if (bitmap != null) {
                runOnUiThread { if (!isDestroyed) thumbView.setImageBitmap(bitmap) }
            }
        }
    }

    private fun showThumbnail(bitmap: Bitmap) {
        thumbView.visibility = View.VISIBLE
        thumbView.setImageBitmap(scaleDown(bitmap, 256))
    }

    // ------------------------------------------------------------ 동영상

    private fun toggleRecording() {
        val active = recording
        if (active != null) {
            active.stop()
            recording = null
            return
        }
        val capture = videoCapture
        if (capture == null) {
            msg("동영상 촬영을 쓸 수 없어. 모드를 바꿔봐.")
            return
        }
        if (mode == Mode.SELFIE && timerOn) {
            if (busy) return
            busy = true
            countdown(3) {
                busy = false
                startRecording(capture)
            }
        } else {
            startRecording(capture)
        }
    }

    private fun startRecording(capture: VideoCapture<Recorder>) {
        val isVideoCaptureIntent = captureIntentAction == MediaStore.ACTION_VIDEO_CAPTURE
        val pending = if (isVideoCaptureIntent && callerOutputUri != null) {
            // 호출 앱 Uri에는 직접 녹화할 수 없어 임시 파일에 녹화 후 복사한다.
            val temp = File(cacheDir, "kkamang_video_${timestamp()}.mp4")
            pendingVideoTempFile = temp
            capture.output.prepareRecording(this, FileOutputOptions.Builder(temp).build())
        } else {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "kkamang_video_${timestamp()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/KkamangCamera")
                }
            }
            val options = MediaStoreOutputOptions.Builder(
                contentResolver,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(values).build()
            capture.output.prepareRecording(this, options)
        }

        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            pending.withAudioEnabled()
        } else {
            msg("마이크 권한이 없어 소리 없이 녹화해.")
        }

        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    isRecording = true
                    recStartedAt = System.currentTimeMillis()
                    recTimeText.visibility = View.VISIBLE
                    updateRecTime()
                    msg("녹화 중…")
                    refreshUi()
                }
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    recording = null
                    recTimeText.visibility = View.GONE
                    mainHandler.removeCallbacks(recTimeTicker)
                    refreshUi()
                    if (event.hasError()) {
                        Log.e(TAG, "녹화 실패: ${event.error}", event.cause)
                        msg("녹화에 실패했어. 카메라/마이크 권한을 확인해줘.")
                        pendingVideoTempFile?.delete()
                        pendingVideoTempFile = null
                    } else {
                        onVideoSaved(event.outputResults.outputUri)
                    }
                }
            }
        }
    }

    private val recTimeTicker = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val seconds = (System.currentTimeMillis() - recStartedAt) / 1000
            recTimeText.text = String.format(
                Locale.US, "● %02d:%02d", seconds / 60, seconds % 60
            )
            mainHandler.postDelayed(this, 500)
        }
    }

    private fun updateRecTime() {
        mainHandler.removeCallbacks(recTimeTicker)
        mainHandler.post(recTimeTicker)
    }

    private fun onVideoSaved(savedUri: Uri) {
        val temp = pendingVideoTempFile
        pendingVideoTempFile = null
        if (temp != null && callerOutputUri != null) {
            cameraExecutor.execute {
                try {
                    contentResolver.openOutputStream(callerOutputUri!!)?.use { out ->
                        temp.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("출력 Uri를 열 수 없음")
                    runOnUiThread {
                        msg("영상 저장했어 🎬")
                        finishCaptureIntent(callerOutputUri)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "영상 복사 실패", e)
                    runOnUiThread { msg("녹화는 끝났는데 저장에 실패했어.") }
                } finally {
                    temp.delete()
                }
            }
            return
        }
        if (savedUri != Uri.EMPTY) {
            lastSavedUri = savedUri
        }
        msg("영상 저장했어 🎬")
        finishCaptureIntent(if (savedUri != Uri.EMPTY) savedUri else null)
    }

    // ------------------------------------------------------------ 인텐트 결과

    /** IMAGE_CAPTURE / VIDEO_CAPTURE로 열렸으면 결과를 돌려주고 종료한다. */
    private fun finishCaptureIntent(uri: Uri?) {
        val action = captureIntentAction
        if (action != MediaStore.ACTION_IMAGE_CAPTURE &&
            action != MediaStore.ACTION_VIDEO_CAPTURE
        ) {
            return
        }
        val result = Intent()
        if (uri != null) {
            result.data = uri
            result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    companion object {
        private const val TAG = "KkamangCamera"
    }
}
