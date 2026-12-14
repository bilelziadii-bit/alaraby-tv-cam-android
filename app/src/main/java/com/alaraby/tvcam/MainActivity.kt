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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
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
    var videoCaptureRef by remember { mutableStateOf
