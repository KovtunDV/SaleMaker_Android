package ru.kovtun.salemaker

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaActionSound
import android.graphics.Matrix
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Съёмка фото оборудования: своя камера, зум щипком, выбор объектива
 * и подтверждение результата (сохранить / переснять).
 */
@Composable
fun PhotoCaptureScreen(
    outputFile: File,
    initialFacing: Int,
    onCaptured: (File) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var lens by remember {
        mutableStateOf(
            if (initialFacing == 1) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        )
    }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var busy by remember { mutableStateOf(false) }
    var captured by remember { mutableStateOf<File?>(null) }
    var aspect by remember {
        mutableStateOf(ru.kovtun.salemaker.data.Util.settings(context)["photo_aspect"] ?: "3:4")
    }
    // автокадр запоминается в настройках и применяется во всех следующих сеансах съёмки
    var autoFrame by remember {
        mutableStateOf(ru.kovtun.salemaker.data.Util.settings(context)["photo_autoframe"] != "0")
    }
    var busyMessage by remember { mutableStateOf("СЪЁМКА…") }

    var zoomRatio by remember { mutableStateOf(1f) }
    val zoomRef = remember { AtomicReference(1f) }
    var minZoom by remember { mutableStateOf(1f) }
    var maxZoom by remember { mutableStateOf(8f) }
    // тап по кадру = снимок
    var tapTick by remember { mutableStateOf(0) }

    val providerRef = remember { arrayOfNulls<ProcessCameraProvider>(1) }
    val previewRef = remember { arrayOfNulls<Preview>(1) }
    val captureRef = remember { arrayOfNulls<ImageCapture>(1) }
    // кадр превью — запасной путь съёмки, если ImageCapture недоступен
    val previewViewRef = remember { arrayOfNulls<androidx.camera.view.PreviewView>(1) }
    var ready by remember { mutableStateOf(0) }

    androidx.activity.compose.BackHandler {
        if (captured != null) captured = null else onCancel()
    }

    DisposableEffect(Unit) {
        onDispose { providerRef[0]?.unbindAll() }
    }

    fun applyZoom(value: Float, remember: Boolean = true) {
        val cam = camera ?: return
        val z = value.coerceIn(minZoom, maxZoom)
        cam.cameraControl.setZoomRatio(z)
        zoomRatio = z
        zoomRef.set(z)
        // зум запоминается и применяется в следующих сеансах съёмки
        if (remember) ru.kovtun.salemaker.data.Util.saveSetting(context, "photo_zoom", z.toString())
    }

    /** Снимок с экрана (запасной путь): берёт кадр из превью, без ImageCapture. */
    fun shootFromPreview() {
        val bmp = previewViewRef[0]?.bitmap
        if (bmp == null) {
            busy = false
            busyMessage = "СЪЁМКА…"
            android.widget.Toast.makeText(context, "Кадр недоступен — камера не готова", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        busyMessage = "ОБРАБОТКА…"
        Thread {
            runCatching {
                outputFile.parentFile?.mkdirs()
                java.io.FileOutputStream(outputFile).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
            }
            val dm = context.resources.displayMetrics
            val processed = processShot(outputFile, aspect, autoFrame, dm.widthPixels, dm.heightPixels)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                busy = false
                busyMessage = "СЪЁМКА…"
                if (processed != null && processed.exists() && processed.length() > 0) {
                    captured = processed
                }
            }
        }.start()
    }

    /** Снимок: вызывается кнопкой «СНИМОК» и тапом по кадру. */
    fun takeShot() {
        if (busy || captured != null) return
        // совместимость: сразу снимаем кадр, который видит пользователь
        // режим совместимости включается в настройках приложения («Съёмка с экрана»)
        if (ru.kovtun.salemaker.data.Util.settings(context)["photo_compat_shot"] == "1" ||
            captureRef[0] == null) {
            shootFromPreview()
            return
        }
        val capture = captureRef[0] ?: return
        busy = true
        if (ru.kovtun.salemaker.data.Util.settings(context)["sound_camera"] != "0") runCatching {
            val sound = MediaActionSound()
            sound.play(MediaActionSound.SHUTTER_CLICK)
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed({ runCatching { sound.release() } }, 600)
        }
        outputFile.parentFile?.mkdirs()
        val options = ImageCapture.OutputFileOptions.Builder(outputFile).build()
        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(res: ImageCapture.OutputFileResults) {
                    busyMessage = "ОБРАБОТКА…"
                    Thread {
                        val dm = context.resources.displayMetrics
                        val processed = processShot(
                            outputFile, aspect, autoFrame, dm.widthPixels, dm.heightPixels
                        )
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            busy = false
                            busyMessage = "СЪЁМКА…"
                            if (processed != null && processed.exists() && processed.length() > 0) {
                                captured = processed
                            }
                        }
                    }.start()
                }

                override fun onError(exception: ImageCaptureException) {
                    // на части устройств (Urovo и др.) ImageCapture не работает — берём кадр превью
                    android.util.Log.w("SaleMaker", "ImageCapture failed, using preview frame", exception)
                    busy = false
                    busyMessage = "СЪЁМКА…"
                    shootFromPreview()
                }
            }
        )
    }

    // тап по области съёмки
    LaunchedEffect(tapTick) {
        if (tapTick > 0) takeShot()
    }

    LaunchedEffect(camera) {
        val cam = camera ?: return@LaunchedEffect
        var applied = false
        cam.cameraInfo.zoomState.observe(lifecycleOwner) { state ->
            minZoom = state.minZoomRatio
            maxZoom = state.maxZoomRatio
            // сохранённый зум применяем, когда камера сообщила границы зума
            if (!applied) {
                applied = true
                val want = (ru.kovtun.salemaker.data.Util.settings(context)["photo_zoom"] ?: "1")
                    .toFloatOrNull()?.coerceIn(minZoom, maxZoom) ?: 1f
                zoomRatio = want
                zoomRef.set(want)
                runCatching { cam.cameraControl.setZoomRatio(want) }
            }
        }
    }

    LaunchedEffect(lens, ready) {
        if (ready == 0) return@LaunchedEffect
        val provider = providerRef[0] ?: return@LaunchedEffect
        val preview = previewRef[0] ?: return@LaunchedEffect
        val capture = captureRef[0] ?: return@LaunchedEffect
        val selector = CameraSelector.Builder().requireLensFacing(lens).build()
        runCatching { provider.unbindAll() }
        camera = runCatching {
            provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
        }.getOrNull()
        // если выбранный объектив не привязывается (бывает на промышленных ТСД) — пробуем другой
        if (camera == null) {
            val other = if (lens == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            val selector2 = CameraSelector.Builder().requireLensFacing(other).build()
            camera = runCatching {
                provider.bindToLifecycle(lifecycleOwner, selector2, preview, capture)
            }.getOrNull()
            if (camera != null) {
                android.widget.Toast.makeText(
                    context,
                    if (other == CameraSelector.LENS_FACING_FRONT)
                        "Основная камера недоступна — включена фронтальная"
                    else "Фронтальная камера недоступна — включена основная",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
        torch = false
        // возвращаем зум последней съёмки
        val savedZoom = (ru.kovtun.salemaker.data.Util.settings(context)["photo_zoom"] ?: "1")
            .toFloatOrNull()?.coerceIn(1f, 8f) ?: 1f
        zoomRatio = savedZoom
        zoomRef.set(savedZoom)
        runCatching { camera?.cameraControl?.setZoomRatio(savedZoom) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                val view = PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                previewViewRef[0] = view
                var lastDist = 0f
                var downAt = 0L
                var downX = 0f
                var downY = 0f
                var multi = false
                view.setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            lastDist = 0f
                            multi = false
                            downAt = System.currentTimeMillis()
                            downX = event.x
                            downY = event.y
                            v.isPressed = true
                        }
                        android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                            lastDist = pointerDistance(event)
                            multi = true
                            v.isPressed = false
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            if (event.pointerCount >= 2) {
                                val d = pointerDistance(event)
                                if (lastDist > 1f && d > 1f) applyZoom(zoomRef.get() * (d / lastDist))
                                lastDist = d
                            }
                        }
                        android.view.MotionEvent.ACTION_UP -> {
                            v.isPressed = false
                            if (!multi && captured == null && !busy) {
                                val dx = event.x - downX
                                val dy = event.y - downY
                                val quick = System.currentTimeMillis() - downAt < 500
                                // одиночный тап по кадру — снимок
                                if (quick && dx * dx + dy * dy < 30f * 30f) tapTick++
                            }
                            multi = false
                            lastDist = 0f
                        }
                        android.view.MotionEvent.ACTION_CANCEL -> {
                            v.isPressed = false
                            multi = false
                            lastDist = 0f
                        }
                    }
                    true
                }
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = future.get()
                    providerRef[0] = provider
                    previewRef[0] = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    captureRef[0] = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()
                    ready++
                }, ContextCompat.getMainExecutor(ctx))
                view
            },
            modifier = Modifier.fillMaxSize()
        )

        if (captured == null) AspectFrameOverlay(aspect)

        Text(
            String.format(Locale.US, "%.1f×", zoomRatio),
            color = Color(0xFF7CFFC4), fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )

        if (captured == null) {
            // подсказка вынесена в нижний блок — вверху её перекрывали кнопки
            Unit
        }

        val shot = captured
        if (shot != null) {
            val bitmap = remember(shot.absolutePath) { decodePreview(shot) }
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Проверьте снимок", color = Color.White, fontSize = 14.sp)
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Снимок",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                } else {
                    Box(Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onCaptured(shot) }, modifier = Modifier.weight(1f)) {
                        Text("СОХРАНИТЬ", fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            shot.delete()
                            captured = null
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("ПЕРЕСНЯТЬ", fontSize = 13.sp) }
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        torch = !torch
                        camera?.cameraControl?.enableTorch(torch)
                    }) { Text(if (torch) "СВЕТ ✓" else "СВЕТ", fontSize = 11.sp) }
                    OutlinedButton(onClick = {
                        lens = if (lens == CameraSelector.LENS_FACING_BACK)
                            CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                    }) {
                        Text(
                            if (lens == CameraSelector.LENS_FACING_BACK) "КАМЕРА: ТЫЛ" else "КАМЕРА: ФРОНТ",
                            fontSize = 11.sp
                        )
                    }
                }

                // формат съёмки и автокадрирование
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("3:4", "4:3", "16:9", "9:16").forEach { a ->
                        val choose = {
                            aspect = a
                            ru.kovtun.salemaker.data.Util.saveSetting(context, "photo_aspect", a)
                        }
                        if (a == aspect) Button(onClick = choose) { Text(a, fontSize = 11.sp) }
                        else OutlinedButton(onClick = choose) { Text(a, fontSize = 11.sp) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        checked = autoFrame,
                        onCheckedChange = {
                            autoFrame = it
                            ru.kovtun.salemaker.data.Util.saveSetting(
                                context, "photo_autoframe", if (it) "1" else "0"
                            )
                        }
                    )
                    Text("Автокадр объекта", fontSize = 12.sp)
                }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Тап по кадру — снимок",
                        color = Color(0xFF7CFFC4), fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x99000000), RoundedCornerShape(8.dp))
                            .padding(vertical = 6.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { applyZoom(zoomRef.get() / 1.5f) },
                            modifier = Modifier.weight(0.6f)
                        ) { Text("−", fontSize = 18.sp) }
                        OutlinedButton(
                            onClick = { applyZoom(1f) },
                            modifier = Modifier.weight(1f)
                        ) { Text(String.format(Locale.US, "ЗУМ %.1f×", zoomRatio), fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { applyZoom(zoomRef.get() * 1.5f) },
                            modifier = Modifier.weight(0.6f)
                        ) { Text("+", fontSize = 18.sp) }
                    }

                    Button(
                        enabled = !busy && captureRef[0] != null,
                        onClick = { takeShot() },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) "СЪЁМКА…" else "СНИМОК", fontSize = 16.sp) }

                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text("Отмена", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun pointerDistance(event: android.view.MotionEvent): Float {
    if (event.pointerCount < 2) return 0f
    val dx = event.getX(0) - event.getX(1)
    val dy = event.getY(0) - event.getY(1)
    return kotlin.math.hypot(dx, dy)
}

/** Уменьшенная копия снимка для экрана проверки. */
private fun decodePreview(file: File): android.graphics.Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 1600) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, opts)
}.getOrNull()

// --------------------------------------------------- обработка снимка

/** Обрезка по найденному ML Kit объекту; null — если объект не найден. */
private fun detectObjectBox(src: Bitmap): android.graphics.Rect? {
    val detector = runCatching {
        com.google.mlkit.vision.objects.ObjectDetection.getClient(
            com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions.Builder()
                .setDetectorMode(com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableMultipleObjects()
                .build()
        )
    }.getOrNull() ?: return null

    val found = runCatching {
        val image = com.google.mlkit.vision.common.InputImage.fromBitmap(src, 0)
        com.google.android.gms.tasks.Tasks.await(detector.process(image))
    }.getOrNull()
    runCatching { detector.close() }

    return found?.mapNotNull { it.boundingBox }
        ?.filter { it.width() > 40 && it.height() > 40 }
        ?.maxByOrNull { it.width().toLong() * it.height() }
}

/**
 * Запасной автокадр: выделяет область вокруг центра кадра, однородную по цвету
 * (подложка/стол под устройством), и обрезает по её границам.
 */
private fun centralRegionBox(src: Bitmap): android.graphics.Rect? {
    val sw = 160
    val sh = (sw.toFloat() * src.height / src.width).toInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(src, sw, sh, true)
    val px = IntArray(sw * sh)
    small.getPixels(px, 0, sw, 0, 0, sw, sh)

    val seed = px[(sh / 2) * sw + sw / 2]
    val sR = (seed shr 16) and 0xFF
    val sG = (seed shr 8) and 0xFF
    val sB = seed and 0xFF

    fun similar(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return kotlin.math.abs(r - sR) + kotlin.math.abs(g - sG) + kotlin.math.abs(b - sB) < 70
    }

    val visited = BooleanArray(sw * sh)
    val queue = IntArray(sw * sh)
    var head = 0
    var tail = 0
    val startIdx = (sh / 2) * sw + sw / 2
    queue[tail++] = startIdx
    visited[startIdx] = true
    var minX = sw; var maxX = -1; var minY = sh; var maxY = -1

    while (head < tail) {
        val idx = queue[head++]
        val x = idx % sw
        val y = idx / sw
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
        for (d in intArrayOf(-1, 1, -sw, sw)) {
            val n = idx + d
            if (n < 0 || n >= px.size || visited[n]) continue
            val nx = n % sw
            if (d == 1 && nx == 0) continue
            if (d == -1 && nx == sw - 1) continue
            if (!similar(px[n])) continue
            visited[n] = true
            queue[tail++] = n
        }
    }

    if (maxX <= minX || maxY <= minY) return null
    val wRatio = (maxX - minX + 1).toFloat() / sw
    val hRatio = (maxY - minY + 1).toFloat() / sh
    if (wRatio * hRatio < 0.15f || wRatio * hRatio > 0.97f) return null

    val margin = 0.03f
    val l = ((minX.toFloat() / sw - margin).coerceIn(0f, 1f) * src.width).toInt()
    val t = ((minY.toFloat() / sh - margin).coerceIn(0f, 1f) * src.height).toInt()
    val r = ((maxX.toFloat() / sw + margin).coerceIn(0f, 1f) * src.width).toInt()
    val b = ((maxY.toFloat() / sh + margin).coerceIn(0f, 1f) * src.height).toInt()
    return android.graphics.Rect(
        l, t, r.coerceIn(l + 32, src.width), b.coerceIn(t + 32, src.height)
    )
}

/** Кадр, который видит пользователь в превью (PreviewView FILL_CENTER). */
private fun cropToView(src: Bitmap, viewW: Int, viewH: Int): Bitmap {
    if (viewW <= 0 || viewH <= 0) return src
    val target = viewW.toFloat() / viewH
    val current = src.width.toFloat() / src.height
    return runCatching {
        if (current > target) {
            val w = (src.height * target).toInt().coerceIn(32, src.width)
            Bitmap.createBitmap(src, (src.width - w) / 2, 0, w, src.height)
        } else {
            val h = (src.width / target).toInt().coerceIn(32, src.height)
            Bitmap.createBitmap(src, 0, (src.height - h) / 2, src.width, h)
        }
    }.getOrDefault(src)
}

private fun aspectRatio(aspect: String): Float {
    val parts = aspect.split(":")
    val w = parts.getOrNull(0)?.toFloatOrNull() ?: 3f
    val h = parts.getOrNull(1)?.toFloatOrNull() ?: 4f
    return w / h
}

/**
 * Кадр заданного формата, в который ЦЕЛИКОМ вписан объект:
 * объект не обрезается, лишний фон по краям убирается.
 */
private fun frameAround(src: Bitmap, box: android.graphics.Rect, ratio: Float): Bitmap {
    val margin = 1.10f
    val needW = box.width() * margin
    val needH = box.height() * margin

    var w = maxOf(needW, needH * ratio)
    var h = w / ratio
    if (h < needH) { h = needH; w = h * ratio }
    // не выходим за пределы изображения
    if (w > src.width) { w = src.width.toFloat(); h = w / ratio }
    if (h > src.height) { h = src.height.toFloat(); w = h * ratio }

    val cx = box.centerX().toFloat()
    val cy = box.centerY().toFloat()
    val left = (cx - w / 2f).coerceIn(0f, (src.width - w).coerceAtLeast(0f))
    val top = (cy - h / 2f).coerceIn(0f, (src.height - h).coerceAtLeast(0f))

    val cw = w.toInt().coerceIn(32, src.width - left.toInt())
    val ch = h.toInt().coerceIn(32, src.height - top.toInt())
    return runCatching { Bitmap.createBitmap(src, left.toInt(), top.toInt(), cw, ch) }
        .getOrDefault(src)
}

/** Поворот по EXIF, автокадрирование объекта и кадрирование под выбранный формат. */
private fun processShot(file: File, aspect: String, autoFrame: Boolean, viewW: Int, viewH: Int): File? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2400) sample *= 2
    val decoded = BitmapFactory.decodeFile(
        file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }
    ) ?: return null

    // 1) выравниваем по EXIF
    var bmp = rotateByExifPhoto(file, decoded)
    // 1а) оставляем ровно то, что видно в превью (FILL_CENTER)
    bmp = cropToView(bmp, viewW, viewH)
    // 2) отсекаем ровно по зелёной рамке выбранного формата — за её пределы не выходим
    bmp = centerCropToRatio(bmp, aspect)
    // 3) автокадр ВНУТРИ рамки: объект вписывается, но ничего извне не захватывается
    if (autoFrame) {
        val box = detectObjectBox(bmp) ?: centralRegionBox(bmp) ?: trimBox(bmp)
        if (box != null) bmp = frameAround(bmp, box, aspectRatio(aspect))
    }

    val out = File(file.parentFile, "shot_${System.currentTimeMillis()}.jpg")
    runCatching {
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }
    file.delete()
    return if (out.exists() && out.length() > 0) out else null
}

private fun rotateByExifPhoto(file: File, bmp: Bitmap): Bitmap {
    val orientation = runCatching {
        ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val m = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        else -> return bmp
    }
    return runCatching { Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true) }
        .getOrDefault(bmp)
}

/** Кадрирование по формату кадра (3:4, 4:3, 16:9, 9:16) с центром. */
private fun centerCropToRatio(src: Bitmap, aspect: String): Bitmap {
    val parts = aspect.split(":")
    val rw = parts.getOrNull(0)?.toFloatOrNull() ?: 3f
    val rh = parts.getOrNull(1)?.toFloatOrNull() ?: 4f
    val target = rw / rh
    val current = src.width.toFloat() / src.height
    val w: Int
    val h: Int
    if (current > target) {
        h = src.height
        w = (h * target).toInt().coerceAtMost(src.width).coerceAtLeast(16)
    } else {
        w = src.width
        h = (w / target).toInt().coerceAtMost(src.height).coerceAtLeast(16)
    }
    val x = ((src.width - w) / 2).coerceAtLeast(0)
    val y = ((src.height - h) / 2).coerceAtLeast(0)
    return Bitmap.createBitmap(src, x, y, w, h)
}

/**
 * Автокадрирование: отсекает однородные поля фона по краям кадра.
 * Фон оценивается по медиане цвета кромки, затем каждая сторона подрезается,
 * пока линия у края остаётся преимущественно фоном.
 */
private fun trimBox(src: Bitmap): android.graphics.Rect? {
    val sw = 200
    val sh = (sw.toFloat() * src.height / src.width).toInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(src, sw, sh, true)
    val px = IntArray(sw * sh)
    small.getPixels(px, 0, sw, 0, 0, sw, sh)

    fun lum(c: Int) = ((c shr 16) and 0xFF) * 0.299 + ((c shr 8) and 0xFF) * 0.587 + (c and 0xFF) * 0.114

    // медиана цвета кромки
    val border = ArrayList<Int>(2 * (sw + sh))
    for (x in 0 until sw) { border.add(px[x]); border.add(px[(sh - 1) * sw + x]) }
    for (y in 0 until sh) { border.add(px[y * sw]); border.add(px[y * sw + sw - 1]) }
    val bg = border.sortedBy { lum(it) }[border.size / 2]
    val bR = (bg shr 16) and 0xFF
    val bG = (bg shr 8) and 0xFF
    val bB = bg and 0xFF

    fun isBg(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return kotlin.math.abs(r - bR) + kotlin.math.abs(g - bG) + kotlin.math.abs(b - bB) < 90
    }

    fun colBg(x: Int, from: Int, to: Int): Float {
        if (to <= from) return 1f
        var bgCount = 0
        for (y in from..to) if (isBg(px[y * sw + x])) bgCount++
        return bgCount.toFloat() / (to - from + 1)
    }

    fun rowBg(y: Int, from: Int, to: Int): Float {
        if (to <= from) return 1f
        var bgCount = 0
        for (x in from..to) if (isBg(px[y * sw + x])) bgCount++
        return bgCount.toFloat() / (to - from + 1)
    }

    var left = 0
    var right = sw - 1
    var top = 0
    var bottom = sh - 1
    val limitX = sw / 4
    val limitY = sh / 4
    val bgLine = 0.88f

    while (left < limitX && colBg(left, top, bottom) >= bgLine) left++
    while (right > sw - 1 - limitX && colBg(right, top, bottom) >= bgLine) right--
    while (top < limitY && rowBg(top, left, right) >= bgLine) top++
    while (bottom > sh - 1 - limitY && rowBg(bottom, left, right) >= bgLine) bottom--

    if (right <= left || bottom <= top) return null
    val wRatio = (right - left + 1).toFloat() / sw
    val hRatio = (bottom - top + 1).toFloat() / sh
    if (wRatio > 0.92f && hRatio > 0.92f) return null

    val margin = 0.03f
    val l = ((left.toFloat() / sw - margin).coerceIn(0f, 1f) * src.width).toInt()
    val t = ((top.toFloat() / sh - margin).coerceIn(0f, 1f) * src.height).toInt()
    val r = ((right.toFloat() / sw + margin).coerceIn(0f, 1f) * src.width).toInt()
    val b = ((bottom.toFloat() / sh + margin).coerceIn(0f, 1f) * src.height).toInt()
    return android.graphics.Rect(
        l, t, r.coerceIn(l + 32, src.width), b.coerceIn(t + 32, src.height)
    )
}

/** Затемнение вокруг кадра выбранного формата: видно, что попадёт в снимок. */
@Composable
private fun AspectFrameOverlay(aspect: String) {
    val parts = aspect.split(":")
    val rw = parts.getOrNull(0)?.toFloatOrNull() ?: 3f
    val rh = parts.getOrNull(1)?.toFloatOrNull() ?: 4f
    val ratio = rw / rh

    Canvas(Modifier.fillMaxSize()) {
        val pad = 12f
        val availW = size.width - pad * 2
        val availH = size.height - pad * 2
        var w = availW
        var h = w / ratio
        if (h > availH) {
            h = availH
            w = h * ratio
        }
        val left = (size.width - w) / 2f
        val top = (size.height - h) / 2f
        val dim = Color(0x66000000)
        drawRect(dim, Offset(0f, 0f), Size(size.width, top))
        drawRect(dim, Offset(0f, top + h), Size(size.width, size.height - top - h))
        drawRect(dim, Offset(0f, top), Size(left, h))
        drawRect(dim, Offset(left + w, top), Size(size.width - left - w, h))
        val stroke = 4f
        val len = minOf(w, h) * 0.12f
        val corner = Color(0xFF4CFFB0)
        drawLine(corner, Offset(left, top), Offset(left + len, top), stroke)
        drawLine(corner, Offset(left, top), Offset(left, top + len), stroke)
        drawLine(corner, Offset(left + w, top), Offset(left + w - len, top), stroke)
        drawLine(corner, Offset(left + w, top), Offset(left + w, top + len), stroke)
        drawLine(corner, Offset(left, top + h), Offset(left + len, top + h), stroke)
        drawLine(corner, Offset(left, top + h), Offset(left, top + h - len), stroke)
        drawLine(corner, Offset(left + w, top + h), Offset(left + w - len, top + h), stroke)
        drawLine(corner, Offset(left + w, top + h), Offset(left + w, top + h - len), stroke)
    }
}
