package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

private val TacticalBg = Color(0xFF0E1215)
private val TacticalCard = Color(0xFF161D22)
private val TacticalBorder = Color(0xFF334155)
private val TacticalLime = Color(0xFF84CC16)
private val TacticalAmber = Color(0xFFF59E0B)
private val TacticalTextPrimary = Color(0xFFF1F5F9)
private val TacticalTextMuted = Color(0xFF94A3B8)

internal fun isValidRicochetSignalPayload(raw: String?): Boolean {
  val trimmed = raw?.trim().orEmpty()
  if (trimmed.length < 16) return false
  if (trimmed.startsWith("RT2:") || trimmed.startsWith("RT1:")) return true
  return trimmed.startsWith("{") &&
    trimmed.endsWith("}") &&
    (trimmed.contains("\"sdp\"") || trimmed.contains("\"s\""))
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

@Composable
fun QrScannerOverlay(
  target: String,
  onCodeScanned: (String) -> Unit,
  onDismiss: (reason: String) -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val activity = remember(context) { context.findActivity() }

  var hasPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var permissionRequestedOnce by remember { mutableStateOf(false) }
  var permanentlyDenied by remember { mutableStateOf(false) }
  var cameraError by remember { mutableStateOf<String?>(null) }
  var invalidQrDetected by remember { mutableStateOf(false) }
  var torchEnabled by remember { mutableStateOf(false) }
  var hasFlashUnit by remember { mutableStateOf(false) }
  var activeCamera by remember { mutableStateOf<Camera?>(null) }

  val titleText =
    if (target == "host_answer") {
      stringResource(R.string.qr_scanner_title_host)
    } else {
      stringResource(R.string.qr_scanner_title_join)
    }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      permissionRequestedOnce = true
      hasPermission = granted
      if (!granted) {
        val canAskAgain =
          activity?.let {
            ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
          } ?: true
        permanentlyDenied = !canAskAgain
      } else {
        permanentlyDenied = false
      }
    }

  // Re-check camera permission when returning from system App Settings.
  DisposableEffect(lifecycleOwner, context) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        val grantedNow =
          ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        hasPermission = grantedNow
        if (grantedNow) permanentlyDenied = false
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(Unit) {
    if (!hasPermission && !permissionRequestedOnce) {
      permissionRequestedOnce = true
      permissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  LaunchedEffect(invalidQrDetected) {
    if (invalidQrDetected) {
      delay(2200L)
      invalidQrDetected = false
    }
  }

  BackHandler { onDismiss("cancelled") }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(TacticalBg)
        .testTag("qr_scanner_overlay")
  ) {
    if (hasPermission && cameraError == null) {
      LiveQrCameraPreview(
        onValidCode = onCodeScanned,
        onInvalidQrSeen = { invalidQrDetected = true },
        onCameraReady = { cam ->
          activeCamera = cam
          hasFlashUnit = cam.cameraInfo.hasFlashUnit()
          torchEnabled = false
        },
        onCameraError = { msg -> cameraError = msg },
      )
      ScannerViewfinderMask(invalidHighlight = invalidQrDetected)
    } else if (cameraError != null) {
      ScannerStatusCard(
        title = titleText,
        body = cameraError ?: stringResource(R.string.qr_scanner_camera_error),
        primaryLabel = null,
        onPrimaryClick = null,
        onCancel = { onDismiss("camera_error") },
      )
    } else {
      ScannerStatusCard(
        title = stringResource(R.string.qr_scanner_permission_title),
        body = stringResource(R.string.qr_scanner_permission_body),
        primaryLabel =
          if (permanentlyDenied) {
            stringResource(R.string.qr_scanner_open_settings)
          } else {
            stringResource(R.string.qr_scanner_grant_permission)
          },
        onPrimaryClick = {
          if (permanentlyDenied) {
            val intent =
              Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              }
            try {
              context.startActivity(intent)
            } catch (_: Throwable) {
            }
          } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
          }
        },
        onCancel = { onDismiss("permission_denied") },
      )
    }

    // Top tactical HUD bar (respecting notches/display cutouts)
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .align(Alignment.TopCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing)
          .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Surface(
        color = Color(0xCC0E1215),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.border(1.dp, TacticalBorder, RoundedCornerShape(6.dp)),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.QrCodeScanner,
            contentDescription = null,
            tint = TacticalLime,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = titleText,
            color = TacticalTextPrimary,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            letterSpacing = 1.sp,
          )
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (hasPermission && cameraError == null && hasFlashUnit) {
          IconButton(
            onClick = {
              val next = !torchEnabled
              torchEnabled = next
              try {
                activeCamera?.cameraControl?.enableTorch(next)
              } catch (_: Throwable) {
              }
            },
            colors =
              IconButtonDefaults.iconButtonColors(
                containerColor = if (torchEnabled) TacticalAmber else Color(0xCC0E1215),
                contentColor = if (torchEnabled) TacticalBg else TacticalTextPrimary,
              ),
            modifier =
              Modifier.minimumInteractiveComponentSize()
                .border(1.dp, if (torchEnabled) TacticalAmber else TacticalBorder, CircleShape)
                .testTag("qr_scanner_torch_button"),
          ) {
            Icon(
              imageVector = if (torchEnabled) Icons.Rounded.FlashOff else Icons.Rounded.FlashOn,
              contentDescription =
                stringResource(
                  if (torchEnabled) R.string.qr_scanner_torch_off_cd
                  else R.string.qr_scanner_torch_on_cd
                ),
            )
          }
        }

        IconButton(
          onClick = { onDismiss("cancelled") },
          colors =
            IconButtonDefaults.iconButtonColors(
              containerColor = Color(0xCC0E1215),
              contentColor = TacticalTextPrimary,
            ),
          modifier =
            Modifier.minimumInteractiveComponentSize()
              .border(1.dp, TacticalBorder, CircleShape)
              .testTag("qr_scanner_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.qr_scanner_close_cd),
          )
        }
      }
    }

    // Bottom hint pill when camera is live
    if (hasPermission && cameraError == null) {
      Surface(
        color = Color(0xD90E1215),
        shape = RoundedCornerShape(8.dp),
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .border(
              1.dp,
              if (invalidQrDetected) TacticalAmber else TacticalBorder,
              RoundedCornerShape(8.dp),
            ),
      ) {
        Text(
          text =
            stringResource(
              if (invalidQrDetected) R.string.qr_scanner_invalid_code else R.string.qr_scanner_hint
            ),
          color = if (invalidQrDetected) TacticalAmber else TacticalTextPrimary,
          fontFamily = FontFamily.Monospace,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
      }
    }
  }
}

@Composable
private fun LiveQrCameraPreview(
  onValidCode: (String) -> Unit,
  onInvalidQrSeen: () -> Unit,
  onCameraReady: (Camera) -> Unit,
  onCameraError: (String) -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val mainHandler = remember { Handler(Looper.getMainLooper()) }
  val delivered = remember { AtomicBoolean(false) }

  val latestOnValidCode by rememberUpdatedState(onValidCode)
  val latestOnInvalidQrSeen by rememberUpdatedState(onInvalidQrSeen)
  val latestOnCameraReady by rememberUpdatedState(onCameraReady)
  val latestOnCameraError by rememberUpdatedState(onCameraError)
  val fallbackErrorText = stringResource(R.string.qr_scanner_camera_error)

  val previewView = remember {
    PreviewView(context).apply {
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
      scaleType = PreviewView.ScaleType.FILL_CENTER
    }
  }

  val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
  val barcodeScanner: BarcodeScanner = remember {
    val options =
      BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()
    BarcodeScanning.getClient(options)
  }

  DisposableEffect(lifecycleOwner, previewView) {
    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
    var boundProvider: ProcessCameraProvider? = null
    var disposed = false

    cameraProviderFuture.addListener(
      {
        if (disposed) return@addListener
        try {
          val provider = cameraProviderFuture.get()
          boundProvider = provider

          val selector =
            when {
              provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                CameraSelector.DEFAULT_BACK_CAMERA
              provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                CameraSelector.DEFAULT_FRONT_CAMERA
              else -> {
                latestOnCameraError(fallbackErrorText)
                return@addListener
              }
            }

          val preview =
            Preview.Builder().build().also {
              it.surfaceProvider = previewView.surfaceProvider
            }

          val resolutionSelector =
            ResolutionSelector.Builder()
              .setResolutionStrategy(
                ResolutionStrategy(
                  Size(1280, 720),
                  ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                )
              )
              .build()

          val imageAnalysis =
            ImageAnalysis.Builder()
              .setResolutionSelector(resolutionSelector)
              .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
              .build()

          imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
            processQrFrame(
              imageProxy = imageProxy,
              scanner = barcodeScanner,
              delivered = delivered,
              onValid = { code -> mainHandler.post { latestOnValidCode(code) } },
              onInvalid = { mainHandler.post { latestOnInvalidQrSeen() } },
            )
          }

          provider.unbindAll()
          val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, imageAnalysis)
          latestOnCameraReady(camera)
        } catch (t: Throwable) {
          Log.e("RicochetTanks", "Failed to bind CameraX QR scanner", t)
          latestOnCameraError(fallbackErrorText)
        }
      },
      ContextCompat.getMainExecutor(context),
    )

    onDispose {
      disposed = true
      try {
        boundProvider?.unbindAll()
      } catch (_: Throwable) {
      }
      try {
        barcodeScanner.close()
      } catch (_: Throwable) {
      }
      analysisExecutor.shutdown()
    }
  }

  AndroidView(
    factory = { previewView },
    modifier = Modifier.fillMaxSize().testTag("qr_camera_preview"),
  )
}

@OptIn(ExperimentalGetImage::class)
private fun processQrFrame(
  imageProxy: ImageProxy,
  scanner: BarcodeScanner,
  delivered: AtomicBoolean,
  onValid: (String) -> Unit,
  onInvalid: () -> Unit,
) {
  if (delivered.get()) {
    imageProxy.close()
    return
  }
  val mediaImage = imageProxy.image
  if (mediaImage == null) {
    imageProxy.close()
    return
  }
  val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
  scanner
    .process(inputImage)
    .addOnSuccessListener { barcodes ->
      if (delivered.get() || barcodes.isEmpty()) return@addOnSuccessListener
      var sawUnrelatedQr = false
      for (barcode in barcodes) {
        val raw = barcode.rawValue?.trim().orEmpty()
        if (raw.isEmpty()) continue
        if (isValidRicochetSignalPayload(raw)) {
          if (delivered.compareAndSet(false, true)) {
            onValid(raw)
          }
          return@addOnSuccessListener
        } else {
          sawUnrelatedQr = true
        }
      }
      if (sawUnrelatedQr) {
        onInvalid()
      }
    }
    .addOnFailureListener {
      // Transient frame errors are safe to ignore; next frame will be analyzed.
    }
    .addOnCompleteListener {
      imageProxy.close()
    }
}

@Composable
private fun ScannerViewfinderMask(invalidHighlight: Boolean) {
  val accentColor = if (invalidHighlight) TacticalAmber else TacticalLime
  val infiniteTransition = rememberInfiniteTransition(label = "qr_scan_laser")
  val laserProgress by
    infiniteTransition.animateFloat(
      initialValue = 0.08f,
      targetValue = 0.92f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 1900, easing = LinearEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "laser_progress",
    )

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val frameSide = minOf(maxWidth, maxHeight) * 0.66f
    val clampedSide = frameSide.coerceIn(190.dp, 290.dp)

    Canvas(
      modifier =
        Modifier.fillMaxSize()
          .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
      val sidePx = clampedSide.toPx()
      val left = (size.width - sidePx) * 0.5f
      val top = (size.height - sidePx) * 0.5f
      val right = left + sidePx
      val bottom = top + sidePx
      val cutout = Rect(left, top, right, bottom)
      val cornerRadius = 12.dp.toPx()

      // Semi-transparent tactical mask with clear square window
      drawRect(color = Color(0x9E0A0E11))
      drawRoundRect(
        color = Color.Transparent,
        topLeft = cutout.topLeft,
        size = cutout.size,
        cornerRadius = CornerRadius(cornerRadius, cornerRadius),
        blendMode = BlendMode.Clear,
      )

      // Subtle inner border
      drawRoundRect(
        color = Color.White.copy(alpha = 0.24f),
        topLeft = cutout.topLeft,
        size = cutout.size,
        cornerRadius = CornerRadius(cornerRadius, cornerRadius),
        style = Stroke(width = 1.dp.toPx()),
      )

      // Tactical corner L-brackets
      val bracketLen = 28.dp.toPx()
      val strokeW = 3.5.dp.toPx()

      // Top-left
      drawLine(accentColor, Offset(left, top + bracketLen), Offset(left, top), strokeW, StrokeCap.Square)
      drawLine(accentColor, Offset(left, top), Offset(left + bracketLen, top), strokeW, StrokeCap.Square)
      // Top-right
      drawLine(accentColor, Offset(right - bracketLen, top), Offset(right, top), strokeW, StrokeCap.Square)
      drawLine(accentColor, Offset(right, top), Offset(right, top + bracketLen), strokeW, StrokeCap.Square)
      // Bottom-left
      drawLine(accentColor, Offset(left, bottom - bracketLen), Offset(left, bottom), strokeW, StrokeCap.Square)
      drawLine(accentColor, Offset(left, bottom), Offset(left + bracketLen, bottom), strokeW, StrokeCap.Square)
      // Bottom-right
      drawLine(accentColor, Offset(right - bracketLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Square)
      drawLine(accentColor, Offset(right, bottom), Offset(right, bottom - bracketLen), strokeW, StrokeCap.Square)

      // Horizontal laser sweep line
      val laserY = top + sidePx * laserProgress
      val inset = 14.dp.toPx()
      drawLine(
        color = accentColor.copy(alpha = 0.72f),
        start = Offset(left + inset, laserY),
        end = Offset(right - inset, laserY),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
      )
    }
  }
}

@Composable
private fun ScannerStatusCard(
  title: String,
  body: String,
  primaryLabel: String?,
  onPrimaryClick: (() -> Unit)?,
  onCancel: () -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      color = TacticalCard,
      shape = RoundedCornerShape(10.dp),
      modifier =
        Modifier.widthIn(max = 420.dp)
          .fillMaxWidth()
          .border(1.dp, TacticalBorder, RoundedCornerShape(10.dp)),
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(
          imageVector = Icons.Rounded.CameraAlt,
          contentDescription = null,
          tint = TacticalAmber,
          modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = title,
          color = TacticalTextPrimary,
          fontFamily = FontFamily.Monospace,
          fontWeight = FontWeight.Bold,
          fontSize = 15.sp,
          letterSpacing = 1.sp,
          textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text = body,
          color = TacticalTextMuted,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(20.dp))
        if (primaryLabel != null && onPrimaryClick != null) {
          Button(
            onClick = onPrimaryClick,
            colors =
              ButtonDefaults.buttonColors(
                containerColor = TacticalLime,
                contentColor = TacticalBg,
              ),
            shape = RoundedCornerShape(6.dp),
            modifier =
              Modifier.fillMaxWidth()
                .height(48.dp)
                .testTag("qr_scanner_permission_primary"),
          ) {
            Text(
              text = primaryLabel,
              fontFamily = FontFamily.Monospace,
              fontWeight = FontWeight.ExtraBold,
              letterSpacing = 1.sp,
            )
          }
          Spacer(modifier = Modifier.height(10.dp))
        }
        OutlinedButton(
          onClick = onCancel,
          shape = RoundedCornerShape(6.dp),
          modifier =
            Modifier.fillMaxWidth()
              .height(48.dp)
              .testTag("qr_scanner_permission_cancel"),
        ) {
          Text(
            text = stringResource(R.string.qr_scanner_cancel),
            color = TacticalTextPrimary,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
          )
        }
      }
    }
  }
}
