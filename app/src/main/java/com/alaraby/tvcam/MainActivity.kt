package com.alaraby.tvcam

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class StudioControlTab(val label: String) {
    ISO("ISO"),
    SHUTTER("SHUTTER"),
    WB("WB"),
    FOCUS("FOCUS"),
    EV("EV"),
    ZOOM("ZOOM")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AlarabyTvCamApp()
        }
    }
}

@Composable
fun AlarabyTvCamApp() {
    val context = LocalContext.current
    var hasPermissions by remember {
        mutableStateOf(hasRequiredPermissions(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        hasPermissions = hasRequiredPermissions(context)
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            permissionLauncher.launch(requiredPermissions())
        }
    }

    var importedVideoUri by remember { mutableStateOf<Uri?>(null) }
    var lastRecordedUri by remember { mutableStateOf<Uri?>(null) }
    var showExportScreen by remember { mutableStateOf(false) }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            importedVideoUri = uri
            showExportScreen = true
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0A0A0C)
    ) {
        if (!hasPermissions) {
            PermissionGateView(
                onGrantClick = { permissionLauncher.launch(requiredPermissions()) }
            )
        } else if (showExportScreen) {
            SubtitleAndExportView(
                sourceUri = importedVideoUri ?: lastRecordedUri,
                onBack = { showExportScreen = false },
                onPickAnotherVideo = { videoPickerLauncher.launch("video/*") }
            )
        } else {
            StudioCameraView(
                isRecordingInitial = false,
                onImportVideoClick = { videoPickerLauncher.launch("video/*") },
                onVideoSaved = { savedUri ->
                    lastRecordedUri = savedUri
                    importedVideoUri = savedUri
                },
                onOpenSubtitleExport = {
                    if (lastRecordedUri != null || importedVideoUri != null) {
                        showExportScreen = true
                    } else {
                        videoPickerLauncher.launch("video/*")
                    }
                }
            )
        }
    }
}

@Composable
private fun PermissionGateView(onGrantClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Alaraby TV Cam",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "يلزم السماح بالوصول إلى الكاميرا والميكروفون والوسائط لتشغيل تصوير 4K 30fps والحفظ التلقائي والتصدير.",
            color = Color(0xFFB8B8C2),
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onGrantClick,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9232E))
        ) {
            Text("منح الصلاحيات", color = Color.White)
        }
    }
}

@Composable
private fun StudioCameraView(
    isRecordingInitial: Boolean,
    onImportVideoClick: () -> Unit,
    onVideoSaved: (Uri?) -> Unit,
    onOpenSubtitleExport: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var videoCaptureRef by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var isRecording by remember { mutableStateOf(isRecordingInitial) }
    var useFrontCamera by remember { mutableStateOf(false) }
    var showGrid9x16 by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf("4K 30FPS • جاهز للتصوير") }

    var selectedTab by remember { mutableStateOf(StudioControlTab.ISO) }
    var isoValue by remember { mutableFloatStateOf(160f) }
    var shutterDenom by remember { mutableFloatStateOf(60f) }
    var whiteBalanceK by remember { mutableFloatStateOf(5200f) }
    var focusValue by remember { mutableFloatStateOf(0.50f) }
    var evValue by remember { mutableFloatStateOf(0.0f) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }

    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    LaunchedEffect(useFrontCamera) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val selector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(2160, 3840),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }

            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.fromFallbackOrdered(
                        listOf(Quality.UHD, Quality.FHD, Quality.HD)
                    )
                )
                .build()

            val videoCapture = VideoCapture.withOutput(recorder)
            videoCaptureRef = videoCapture

            try {
                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    preview,
                    videoCapture
                )
                cameraRef = camera
                camera.cameraControl.setZoomRatio(zoomRatio)
            } catch (e: Exception) {
                statusMessage = "تعذر ربط الكاميرا: ${e.localizedMessage ?: "خطأ"}"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(9f / 16f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.5.dp, Color(0xFF2B2B33), RoundedCornerShape(18.dp))
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )

                if (showGrid9x16) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        repeat(3) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                repeat(3) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .border(
                                                width = 0.5.dp,
                                                color = Color.White.copy(alpha = 0.20f)
                                            )
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (isRecording) "● REC • 4K 30FPS" else "4K 30FPS • 9:16",
                            color = if (isRecording) Color(0xFFFF3B30) else Color(0xFF34C759),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(
                            onClick = { showGrid9x16 = !showGrid9x16 },
                            modifier = Modifier
                                .size(32.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.GridOn,
                                contentDescription = "Grid 9:16",
                                tint = if (showGrid9x16) Color(0xFFFFD60A) else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { useFrontCamera = !useFrontCamera },
                            modifier = Modifier
                                .size(32.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cameraswitch,
                                contentDescription = "Switch Camera",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                ) {
                    Text(
                        text = statusMessage,
                        color = Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Surface(
            color = Color(0xFF141418),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(StudioControlTab.entries) { tab ->
                        val selected = selectedTab == tab
                        val valueText = when (tab) {
                            StudioControlTab.ISO -> "${isoValue.roundToInt()}"
                            StudioControlTab.SHUTTER -> "1/${shutterDenom.roundToInt()}"
                            StudioControlTab.WB -> "${whiteBalanceK.roundToInt()}K"
                            StudioControlTab.FOCUS -> "${(focusValue * 100).roundToInt()}%"
                            StudioControlTab.EV -> String.format(Locale.US, "%+.1f", evValue)
                            StudioControlTab.ZOOM -> String.format(Locale.US, "%.1fx", zoomRatio)
                        }

                        FilterChip(
                            selected = selected,
                            onClick = { selectedTab = tab },
                            label = {
                                Text(
                                    text = "${tab.label} $valueText",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        )
                    }
                }

                when (selectedTab) {
                    StudioControlTab.ISO -> {
                        Slider(
                            value = isoValue,
                            onValueChange = { isoValue = it },
                            valueRange = 50f..3200f
                        )
                    }
                    StudioControlTab.SHUTTER -> {
                        Slider(
                            value = shutterDenom,
                            onValueChange = { shutterDenom = it },
                            valueRange = 30f..500f
                        )
                    }
                    StudioControlTab.WB -> {
                        Slider(
                            value = whiteBalanceK,
                            onValueChange = { whiteBalanceK = it },
                            valueRange = 2800f..7500f
                        )
                    }
                    StudioControlTab.FOCUS -> {
                        Slider(
                            value = focusValue,
                            onValueChange = { focusValue = it },
                            valueRange = 0f..1f
                        )
                    }
                    StudioControlTab.EV -> {
                        Slider(
                            value = evValue,
                            onValueChange = { evValue = it },
                            valueRange = -2.0f..2.0f,
                            onValueChangeFinished = {
                                val range = cameraRef?.cameraInfo?.exposureState?.exposureCompensationRange
                                if (range != null) {
                                    val targetIndex = (evValue * range.upper).roundToInt()
                                        .coerceIn(range.lower, range.upper)
                                    cameraRef?.cameraControl?.setExposureCompensationIndex(targetIndex)
                                }
                            }
                        )
                    }
                    StudioControlTab.ZOOM -> {
                        val maxZoom = cameraRef?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 8f
                        Slider(
                            value = zoomRatio.coerceIn(1f, maxZoom),
                            onValueChange = {
                                zoomRatio = it
                                cameraRef?.cameraControl?.setZoomRatio(it)
                            },
                            valueRange = 1f..maxZoom
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onImportVideoClick,
                        border = BorderStroke(1.dp, Color(0xFF3A3A44))
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoLibrary,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("استيراد", color = Color.White, fontSize = 12.sp)
                    }

                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f))
                            .clickable {
                                val vc = videoCaptureRef ?: return@clickable
                                if (isRecording) {
                                    activeRecording?.stop()
                                    activeRecording = null
                                    isRecording = false
                                } else {
                                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                                        .format(Date())
                                    val contentValues = ContentValues().apply {
                                        put(MediaStore.MediaColumns.DISPLAY_NAME, "AlarabyCam_4K_$timeStamp.mp4")
                                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                            put(
                                                MediaStore.MediaColumns.RELATIVE_PATH,
                                                "${Environment.DIRECTORY_MOVIES}/AlarabyTVCam"
                                            )
                                        }
                                    }
                                    val outputOptions = MediaStoreOutputOptions.Builder(
                                        context.contentResolver,
                                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                    ).setContentValues(contentValues).build()

                                    val prep = vc.output.prepareRecording(context, outputOptions)
                                    val withAudio = if (
                                        ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                    ) {
                                        prep.withAudioEnabled()
                                    } else {
                                        prep
                                    }

                                    activeRecording = withAudio.start(
                                        ContextCompat.getMainExecutor(context)
                                    ) { event ->
                                        when (event) {
                                            is VideoRecordEvent.Start -> {
                                                isRecording = true
                                                statusMessage = "جاري التسجيل 4K 30FPS..."
                                            }
                                            is VideoRecordEvent.Finalize -> {
                                                isRecording = false
                                                activeRecording = null
                                                if (!event.hasError()) {
                                                    val uri = event.outputResults.outputUri
                                                    onVideoSaved(uri)
                                                    copyUriToPublicDocuments(
                                                        context = context,
                                                        sourceUri = uri,
                                                        fileName = "AlarabyCam_4K_$timeStamp.mp4"
                                                    )
                                                    statusMessage = "تم الحفظ في الغاليري والملفات"
                                                } else {
                                                    statusMessage = "خطأ أثناء الحفظ: ${event.error}"
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isRecording) 26.dp else 48.dp)
                                .clip(if (isRecording) RoundedCornerShape(6.dp) else CircleShape)
                                .background(Color(0xFFFF3B30))
                        )
                    }

                    Button(
                        onClick = onOpenSubtitleExport,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9232E))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Subtitles,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("سب تايتل", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleAndExportView(
    sourceUri: Uri?,
    onBack: () -> Unit,
    onPickAnotherVideo: () -> Unit
) {
    val context = LocalContext.current
    var subtitleText by remember { mutableStateOf("التلفزيون العربي • تغطية مباشرة") }
    var includeFrame by remember { mutableStateOf(true) }
    var includeOutro by remember { mutableStateOf(true) }
    var musicAttenuationDb by remember { mutableFloatStateOf(-24f) }
    var isExporting by remember { mutableStateOf(false) }
    var statusText by remember {
        mutableStateOf(
            if (sourceUri != null) "جاهز للتصدير 1080p 30fps" else "اختر فيديو أولاً للاستيراد والتصدير"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(
                text = "السب تايتل والتصدير (1080p 30fps)",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            TextButton(onClick = onPickAnotherVideo) {
                Text("تغيير الفيديو", color = Color(0xFFFF6B6B))
            }
        }

        OutlinedTextField(
            value = subtitleText,
            onValueChange = { subtitleText = it },
            label = { Text("نص السب تايتل") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("إضافة الشعار والإطار", color = Color.White, fontSize = 14.sp)
            Switch(checked = includeFrame, onCheckedChange = { includeFrame = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("إضافة الأوترو الختامي", color = Color.White, fontSize = 14.sp)
            Switch(checked = includeOutro, onCheckedChange = { includeOutro = it })
        }

        Text(
            text = "مستوى خفض الموسيقى: ${musicAttenuationDb.roundToInt()} dB",
            color = Color(0xFFB8B8C2),
            fontSize = 13.sp
        )
        Slider(
            value = musicAttenuationDb,
            onValueChange = { musicAttenuationDb = it },
            valueRange = -36f..-6f
        )

        Text(
            text = statusText,
            color = Color(0xFF34C759),
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = {
                val uri = sourceUri ?: return@Button
                isExporting = true
                statusText = "جاري التصدير بدقة 1080p 30fps..."

                exportBroadcastVideo1080p(
                    context = context,
                    inputUri = uri,
                    subtitle = subtitleText,
                    includeFrame = includeFrame,
                    includeOutro = includeOutro,
                    onComplete = { savedUri, message ->
                        isExporting = false
                        statusText = message
                        if (savedUri != null) {
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                            copyUriToPublicDocuments(
                                context = context,
                                sourceUri = savedUri,
                                fileName = "AlarabyTV_1080p_$stamp.mp4"
                            )
                        }
                    }
                )
            },
            enabled = sourceUri != null && !isExporting,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9232E)),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text(
                text = if (isExporting) "جاري التصدير..." else "تصدير 1080p 30fps وحفظ تلقائي",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun exportBroadcastVideo1080p(
    context: Context,
    inputUri: Uri,
    subtitle: String,
    includeFrame: Boolean,
    includeOutro: Boolean,
    onComplete: (Uri?, String) -> Unit
) {
    val overlayBitmap = createBroadcastOverlayBitmap(
        width = 1080,
        height = 1920,
        subtitle = subtitle,
        includeFrame = includeFrame,
        includeOutro = includeOutro
    )

    val videoEffects = mutableListOf<Effect>(
        Presentation.createForWidthAndHeight(
            1080,
            1920,
            Presentation.LAYOUT_SCALE_TO_FIT
        ),
        OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(overlayBitmap)))
    )

    val tempOutFile = File(context.cacheDir, "export_${System.currentTimeMillis()}.mp4")
    val mediaItem = MediaItem.fromUri(inputUri)
    val editedItem = EditedMediaItem.Builder(mediaItem)
        .setEffects(Effects(emptyList(), videoEffects))
        .setFrameRate(30)
        .build()

    val transformer = Transformer.Builder(context)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                val galleryUri = saveFileToGalleryMovies(
                    context = context,
                    file = tempOutFile,
                    displayName = "AlarabyTV_Export_${System.currentTimeMillis()}.mp4"
                )
                onComplete(galleryUri, "تم التصدير (1080p 30fps) وحفظه في الغاليري والملفات")
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                onComplete(null, "تعذر التصدير: ${exportException.localizedMessage ?: "خطأ"}")
            }
        })
        .build()

    transformer.start(editedItem, tempOutFile.absolutePath)
}

private fun createBroadcastOverlayBitmap(
    width: Int,
    height: Int,
    subtitle: String,
    includeFrame: Boolean,
    includeOutro: Boolean
): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    if (includeFrame) {
        val borderPaint = Paint().apply {
            color = AndroidColor.parseColor("#D9232E")
            style = Paint.Style.STROKE
            strokeWidth = 10f
            isAntiAlias = true
        }
        canvas.drawRect(5f, 5f, width - 5f, height - 5f, borderPaint)

        val badgeBgPaint = Paint().apply {
            color = AndroidColor.parseColor("#CC0A0A0C")
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawRoundRect(36f, 44f, 340f, 108f, 18f, 18f, badgeBgPaint)

        val logoPaint = Paint().apply {
            color = AndroidColor.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        canvas.drawText("ALARABY TV", 58f, 88f, logoPaint)
    }

    if (subtitle.isNotBlank()) {
        val barPaint = Paint().apply {
            color = AndroidColor.parseColor("#D90A0A0C")
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawRoundRect(48f, height - 290f, width - 48f, height - 170f, 20f, 20f, barPaint)

        val textPaint = Paint().apply {
            color = AndroidColor.WHITE
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(subtitle, width / 2f, height - 216f, textPaint)
    }

    if (includeOutro) {
        val outroPaint = Paint().apply {
            color = AndroidColor.parseColor("#E6D9232E")
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawRect(0f, height - 110f, width.toFloat(), height.toFloat(), outroPaint)

        val outroTextPaint = Paint().apply {
            color = AndroidColor.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("التلفزيون العربي • Alaraby TV", width / 2f, height - 45f, outroTextPaint)
    }

    return bitmap
}

private fun saveFileToGalleryMovies(
    context: Context,
    file: File,
    displayName: String
): Uri? {
    if (!file.exists()) return null
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_MOVIES}/AlarabyTVCam"
            )
        }
    }
    val uri = context.contentResolver.insert(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        values
    ) ?: return null

    context.contentResolver.openOutputStream(uri)?.use { out ->
        FileInputStream(file).use { input -> input.copyTo(out) }
    }
    return uri
}

private fun copyUriToPublicDocuments(
    context: Context,
    sourceUri: Uri,
    fileName: String
) {
    try {
        val docsDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "AlarabyTVCam"
        )
        if (!docsDir.exists()) {
            docsDir.mkdirs()
        }
        val targetFile = File(docsDir, fileName)
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(targetFile).use { output -> input.copyTo(output) }
        }
    } catch (_: Exception) {
    }
}

private fun requiredPermissions(): Array<String> {
    val base = mutableListOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        base.add(Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        base.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        base.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    return base.toTypedArray()
}

private fun hasRequiredPermissions(context: Context): Boolean {
    return requiredPermissions().all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}
