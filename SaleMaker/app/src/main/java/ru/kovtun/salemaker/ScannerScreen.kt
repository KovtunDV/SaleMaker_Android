package ru.kovtun.salemaker


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import ru.kovtun.salemaker.data.Util
import androidx.exifinterface.media.ExifInterface
import java.io.File
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Режимы сканера: значение хранится в настройке `scan_mode`. */
private const val MODE_BARCODE = "0"
private const val MODE_TEXT = "1"
private const val MODE_EXTERNAL = "2"

/**
 * Сканер: CameraX + ML Kit (офлайн).
 * После успешного чтения — пауза и панель результата:
 * «Принять» (в окно ввода), «Найти» (справочник по серийнику и п/п), «История» (30 последних).
 * Тап по области сканирования запускает новый цикл.
 */
@androidx.annotation.OptIn(ExperimentalGetImage::class)
@Composable
fun ScannerScreen(
    cameraGranted: Boolean,
    requestCamera: () -> Unit,
    onAccept: (String) -> Unit,
    searchFor: (String) -> List<ru.kovtun.salemaker.data.RefRow>,
    onWork: (ru.kovtun.salemaker.data.RefRow) -> Unit,
    onCancel: () -> Unit,
    /** Подпись кнопки «в работу»: в «Сборе данных» значение уходит в активную ячейку. */
    workLabel: String = "В РАБОТУ",
    /** Подсказка: раздел и имя поля, куда уйдёт значение после сканирования. */
    targetHint: String = "",
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    androidx.activity.compose.BackHandler { onCancel() }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var torch by remember { mutableStateOf(false) }
    // выбранный режим сканера запоминается и восстанавливается при каждом открытии
    val scanPrefs = remember { Util.settings(context) }
    // режим сканера запоминается: 0 — штрихкод, 1 — текст (OCR), 2 — внешний сканер
    var mode by remember { mutableStateOf(scanPrefs["scan_mode"] ?: MODE_BARCODE) }
    val ocrMode = mode == MODE_TEXT
    val external = mode == MODE_EXTERNAL
    // внешний сканер: «авто Enter» — значение принимается по Enter от устройства (запоминается)
    var autoEnter by remember { mutableStateOf(scanPrefs["scan_auto_enter"] != "0") }
    // цикл считывания штрихкода начинается по тапу (как снимок в режиме «Текст»)
    val barcodeTap = scanPrefs["scan_barcode_tap"] == "1"
    var lensFacing by remember {
        mutableStateOf(
            if ((Util.settings(context)["scan_camera_facing"] ?: "0") == "1")
                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        )
    }
    var regionBar by remember { mutableStateOf(scanPrefs["scan_zone"] == "1") }   // false — строка, true — бар
    var regionScale by remember {
        mutableStateOf((scanPrefs["scan_zone_scale"]?.toFloatOrNull() ?: 1f).coerceIn(0.5f, 2f))
    }
    val regionRef = remember { AtomicReference(floatArrayOf(0.04f, 0.37f, 0.96f, 0.47f)) }

    // доли экрана, которые реально считываются (совпадают с рамкой)
    LaunchedEffect(regionBar, regionScale, ocrMode) {
        val base = when {
            ocrMode -> 0.07f          // одна строка под красной линией
            regionBar -> 0.30f
            else -> 0.10f
        }
        val bh = (base * regionScale).coerceIn(0.04f, 0.55f)
        val top = (0.42f - bh / 2f).coerceAtLeast(0.02f)
        val bottom = (top + bh).coerceAtMost(0.80f)
        val half = (if (regionBar) 0.94f else 0.92f) / 2f
        regionRef.set(floatArrayOf(0.5f - half, top, 0.5f + half, bottom))
    }

    var zoomRatio by remember { mutableStateOf((scanPrefs["scan_zoom"]?.toFloatOrNull() ?: 1f).coerceAtLeast(1f)) }
    val zoomRef = remember { AtomicReference(zoomRatio) }
    var zoomRestored by remember { mutableStateOf(false) }
    var minZoom by remember { mutableStateOf(1f) }
    var maxZoom by remember { mutableStateOf(8f) }
    var result by remember { mutableStateOf<String?>(null) }
    var resultFormat by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var flashText by remember { mutableStateOf("") }
    var diag by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<ru.kovtun.salemaker.data.RefRow>>(emptyList()) }
    var showFound by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<ru.kovtun.salemaker.data.RefRow?>(null) }
    var history by remember { mutableStateOf(loadHistory(context)) }
    // режим поиска по справочнику (общий с основным экраном, хранится в настройках)
    var searchMode by remember { mutableStateOf(Util.searchMode(context)) }
    // включённые столбцы поиска — те же, что в настройках приложения и на рабочем экране
    var activeCols by remember { mutableStateOf(Util.activeSearchColumns(context)) }
    // бегущая линия активна только во время считывания (тап/цикл/распознавание строки)
    var scanActive by remember { mutableStateOf(!ocrMode && !barcodeTap) }

    val paused = remember { AtomicBoolean(barcodeTap && !ocrMode) }
    val ocrRef = remember { AtomicBoolean(ocrMode) }
    // режим «штрихкод по тапу» и граница текущего цикла чтения
    val barcodeTapRef = remember { AtomicBoolean(barcodeTap) }
    // флаг «режим текста» для обработчиков, созданных один раз (жест по превью)
    LaunchedEffect(ocrMode) { ocrRef.set(ocrMode) }
    val cycleUntil = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    // тап по превью: обработчик создаётся один раз, поэтому режим определяем в LaunchedEffect,
    // где значения состояния всегда актуальны
    var tapRequest by remember { mutableStateOf(0) }
    val textRecognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val providerRef = remember { arrayOfNulls<ProcessCameraProvider>(1) }
    val useCases = remember { arrayOfNulls<Any>(3) }
    // кадр превью — запасной путь, если ImageCapture на устройстве не работает (Urovo и др.)
    val previewViewRef = remember { arrayOfNulls<androidx.camera.view.PreviewView>(1) }
    var providerReady by remember { mutableStateOf(0) }
    val frameCounter = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    val codesCounter = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    var boundInfo by remember { mutableStateOf("-") }

    DisposableEffect(Unit) {
        onDispose {
            providerRef[0]?.unbindAll()
            executor.shutdown()
        }
    }

    // привязка use case: в штрихкодах обязателен анализатор, в тексте — снимок,
    // во «внешнем» режиме камера не используется вовсе
    LaunchedEffect(lensFacing, mode, providerReady) {
        val provider = providerRef[0] ?: return@LaunchedEffect
        if (providerReady == 0) return@LaunchedEffect
        val preview = useCases[0] as? Preview ?: return@LaunchedEffect
        if (mode == MODE_EXTERNAL) {
            runCatching { provider.unbindAll() }
            camera = null
            boundInfo = "внешний сканер: камера выключена"
            return@LaunchedEffect
        }
        val analysis = useCases[1] as? ImageAnalysis
        val capture = useCases[2] as? ImageCapture
        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()

        var bindError = ""
        fun bind(vararg cases: androidx.camera.core.UseCase): Camera? {
            runCatching { provider.unbindAll() }
            return runCatching { provider.bindToLifecycle(lifecycleOwner, selector, *cases) }
                .onFailure { bindError = it.message ?: it.javaClass.simpleName }
                .getOrNull()
        }

        var bound: Camera? = null
        var info = ""
        if (ocrMode) {
            val set = listOfNotNull(preview, capture, analysis).toTypedArray()
            bound = bind(*set)
            info = "текст: preview+capture" + if (set.size > 2) "+analysis" else ""
            if (bound == null && capture != null) {
                bound = bind(preview, capture)
                info = "текст: preview+capture (без анализа)"
            }
        } else {
            val set = listOfNotNull(preview, analysis).toTypedArray()
            bound = bind(*set)
            info = if (analysis != null) "штрихкод: preview+analysis" else "штрихкод: нет анализатора"
            if (bound == null && capture != null) {
                bound = bind(preview, capture, *(listOfNotNull(analysis).toTypedArray()))
                info = "штрихкод: preview+capture+analysis (резерв)"
            }
        }
        if (bound != null) camera = bound else info += " · ошибка: $bindError"
        boundInfo = info
    }

    fun applyZoom(value: Float) {
        val cam = camera ?: return
        val z = value.coerceIn(minZoom, maxZoom)
        cam.cameraControl.setZoomRatio(z)
        zoomRatio = z
        zoomRef.set(z)
        Util.saveSetting(context, "scan_zoom", z.toString())
    }

    // реальные пределы зума этой камеры + восстановление последнего зума
    LaunchedEffect(camera) {
        val cam = camera ?: return@LaunchedEffect
        cam.cameraInfo.zoomState.observe(lifecycleOwner) { state ->
            minZoom = state.minZoomRatio
            maxZoom = state.maxZoomRatio
            if (!zoomRestored) {
                zoomRestored = true
                val z = zoomRatio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
                runCatching { cam.cameraControl.setZoomRatio(z) }
                zoomRatio = z
                zoomRef.set(z)
            }
        }
    }

    fun recognizeFile(file: File) {
        val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        if (decoded == null) {
            scanActive = false
            Toast.makeText(context, "Снимок не прочитан", Toast.LENGTH_SHORT).show()
            return
        }
        val upright = rotateByExif(file, decoded)
        val dm = context.resources.displayMetrics
        val crop = cropForOcr(upright, regionRef.get(), dm.widthPixels, dm.heightPixels)
        val extras = Util.settings(context)["scan_extra_chars"] ?: "-"
        textRecognizer.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { text ->
                val best = pickSerialLine(text, crop.height, extras)
                if (best == null) {
                    Toast.makeText(context, "Строка не распознана — наведите красную линию на номер", Toast.LENGTH_SHORT).show()
                } else {
                    paused.set(true)
                    if (Util.settings(context)["sound_scanner"] != "0") beep()
                    result = best
                    resultFormat = "Текст"
                    history = pushHistory(context, best, "Текст")
                }
            }
            .addOnFailureListener {
                Log.w("SaleMaker", "ocr failed", it)
                Toast.makeText(context, "Ошибка распознавания", Toast.LENGTH_SHORT).show()
            }
            .addOnCompleteListener {
                file.delete()
                // цикл распознавания закончен — линия возвращается в центр зоны
                scanActive = false
            }
    }

    /** Распознаёт строку по готовому растру (запасной путь, когда снимок недоступен). */
    fun recognizeBitmap(bitmap: Bitmap) {
        val dm = context.resources.displayMetrics
        val crop = cropForOcr(bitmap, regionRef.get(), dm.widthPixels, dm.heightPixels)
        val extras = Util.settings(context)["scan_extra_chars"] ?: "-"
        textRecognizer.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { text ->
                val best = pickSerialLine(text, crop.height, extras)
                if (best == null) {
                    Toast.makeText(context, "Строка не распознана — наведите красную линию на номер", Toast.LENGTH_SHORT).show()
                } else {
                    paused.set(true)
                    if (Util.settings(context)["sound_scanner"] != "0") beep()
                    result = best
                    resultFormat = "Текст"
                    history = pushHistory(context, best, "Текст")
                }
            }
            .addOnFailureListener {
                Log.w("SaleMaker", "ocr failed", it)
                Toast.makeText(context, "Ошибка распознавания", Toast.LENGTH_SHORT).show()
            }
            .addOnCompleteListener { scanActive = false }
    }

    /** Запасной снимок: берём кадр из превью (для устройств, где ImageCapture не работает). */
    fun captureFromPreview() {
        val bmp = previewViewRef[0]?.bitmap
        if (bmp == null) {
            scanActive = false
            Toast.makeText(context, "Не удалось сделать снимок", Toast.LENGTH_SHORT).show()
            return
        }
        recognizeBitmap(bmp)
    }


    fun captureText() {
        val capture = useCases[2] as? ImageCapture
        if (capture == null) {
            // анализатор есть, а снимка нет — распознаём кадр превью
            captureFromPreview()
            return
        }
        val file = File(context.cacheDir, "ocr_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    recognizeFile(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    // на части устройств (Urovo и др.) снимок недоступен — распознаём кадр превью
                    Log.w("SaleMaker", "capture failed, using preview frame", exception)
                    captureFromPreview()
                }
            }
        )
    }

    // тап по превью: запуск распознавания строки или цикла чтения штрихкода
    LaunchedEffect(tapRequest) {
        if (tapRequest == 0) return@LaunchedEffect
        if (ocrMode) {
            scanActive = true              // узнаём строку — линия бежит
            captureText()
        } else {
            result = null
            resultFormat = ""
            // «штрихкод по тапу»: тап запускает ограниченный цикл чтения
            if (barcodeTap) cycleUntil.set(System.currentTimeMillis() + 6000L)
            paused.set(false)
            scanActive = true              // считывание началось
        }
    }


    // внешний сканер: камера выключена, работаем только с клавиатурой
    if (external) {
        ExternalScannerPanel(
            history = history,
            targetHint = targetHint,
            autoEnter = autoEnter,
            onAutoEnter = { on ->
                autoEnter = on
                Util.saveSetting(context, "scan_auto_enter", if (on) "1" else "0")
            },
            onMode = { value ->
                mode = value
                Util.saveSetting(context, "scan_mode", value)
                ocrRef.set(value == MODE_TEXT)
                paused.set(value == MODE_BARCODE && barcodeTap)
                scanActive = value == MODE_BARCODE && !barcodeTap
            },
            onValue = { value ->
                history = pushHistory(context, value, "Внешний")
                onAccept(value)
            },
            onCancel = onCancel,
        )
        return
    }

    if (!cameraGranted) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Нужен доступ к камере", color = Color.White, fontSize = 16.sp)
            Text("Без разрешения сканирование невозможно.", color = Color(0xFF8FA6C4), fontSize = 13.sp)
            Button(onClick = requestCamera, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Text("Разрешить камеру")
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Назад")
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                previewViewRef[0] = previewView

                var downX = 0f
                var downY = 0f
                var downAt = 0L
                var multi = false
                var lastDist = 0f
                previewView.setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            downX = event.x; downY = event.y
                            downAt = System.currentTimeMillis()
                            multi = false; lastDist = 0f
                            view.isPressed = true
                        }
                        android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                            multi = true
                            lastDist = pointerDistance(event)
                            view.isPressed = false
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            if (multi && event.pointerCount >= 2) {
                                val d = pointerDistance(event)
                                if (lastDist > 1f) {
                                    // развели пальцы (d растёт) — приближение, свели — отдаление
                                    applyZoom(zoomRef.get() * (d / lastDist))
                                }
                                lastDist = d
                            }
                        }
                        android.view.MotionEvent.ACTION_POINTER_UP -> Unit
                        android.view.MotionEvent.ACTION_UP -> {
                            view.isPressed = false
                            if (!multi) {
                                val dx = event.x - downX
                                val dy = event.y - downY
                                val quick = System.currentTimeMillis() - downAt < 500
                                if (quick && dx * dx + dy * dy < 24f * 24f) {
                                    tapRequest++          // режим определит LaunchedEffect
                                }
                            }
                            multi = false; lastDist = 0f
                        }
                        android.view.MotionEvent.ACTION_CANCEL -> {
                            view.isPressed = false
                            multi = false; lastDist = 0f
                        }
                    }
                    true
                }
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = future.get()
                    providerRef[0] = provider

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = runCatching {
                        ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setTargetResolution(android.util.Size(1280, 720))
                            .build()
                    }.getOrElse {
                        ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                    }

                    val scanner = BarcodeScanning.getClient(
                        BarcodeScannerOptions.Builder()
                            .setBarcodeFormats(
                                Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_93,
                                Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_QR_CODE,
                                Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_PDF417, Barcode.FORMAT_ITF,
                                Barcode.FORMAT_CODABAR, Barcode.FORMAT_AZTEC,
                            )
                            .build()
                    )

                    val dm = context.resources.displayMetrics
                    var lastValue = ""
                    var lastTime = 0L
                    // подтверждение: одно и то же значение должно прийти дважды подряд
                    var candidate = ""
                    var candidateCount = 0
                    var candidateAt = 0L

                    analysis.setAnalyzer(executor) { proxy ->
                        val image = proxy.image
                        if (image == null || paused.get()) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        // режим «по тапу»: цикл ограничен по времени
                        if (barcodeTapRef.get() && System.currentTimeMillis() > cycleUntil.get()) {
                            // цикл закончился — гасим линию (один раз, без спама из потока анализа)
                            if (paused.compareAndSet(false, true)) {
                                android.os.Handler(context.mainLooper).post { scanActive = false }
                            }
                            proxy.close()
                            return@setAnalyzer
                        }
                        val f = regionRef.get()
                        val rot = proxy.imageInfo.rotationDegrees
                        val region = uprightRegion(
                            image.width, image.height, rot, dm.widthPixels, dm.heightPixels, f
                        )
                        frameCounter.incrementAndGet()
                        val input = InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees)

                        fun deliver(value: String?, format: String) {
                            // значение штрихкода тоже проходит правило буквы O (без исключений)
                            val v = fixLetterO(value?.trim().orEmpty().uppercase())
                            if (v.length < 3) return                       // слишком коротко — мусор
                            if (v.any { it.code < 32 }) return              // управляющие символы
                            val now = System.currentTimeMillis()
                            if (v == lastValue && now - lastTime < 1500) return
                            // защита от ложных срабатываний: два одинаковых чтения подряд
                            if (v == candidate && now - candidateAt <= 1500) {
                                candidateCount++
                            } else {
                                candidate = v
                                candidateCount = 1
                            }
                            candidateAt = now
                            if (candidateCount < 2) return
                            lastValue = v
                            lastTime = now
                            paused.set(true)
                            if (Util.settings(context)["sound_scanner"] != "0") beep()
                            android.os.Handler(context.mainLooper).post {
                                result = v
                                resultFormat = format
                                scanActive = false            // значение считано — линия встаёт
                                history = pushHistory(context, v, format)
                            }
                        }

                        if (ocrRef.get()) {
                            // в режиме текста кадры не читаем: снимок делается по тапу
                            proxy.close()
                        } else {
                            scanner.process(input)
                                .addOnSuccessListener { codes ->
                                    val usable = codes.filter { !it.rawValue.isNullOrBlank() }
                                    val regionSensor = sensorCropRect(
                                        image.width, image.height, rot,
                                        dm.widthPixels, dm.heightPixels, f
                                    )
                                    // ML Kit может отдавать боксы и в прямых, и в сенсорных
                                    // координатах — принимаем, если код попадает в зону в любой из них
                                    val inside = usable.filter { b ->
                                        val box = b.boundingBox ?: return@filter false
                                        insideRegion(box, region) ||
                                            insideRegion(box, regionSensor) ||
                                            overlapsRegion(box, region) ||
                                            overlapsRegion(box, regionSensor)
                                    }
                                    codesCounter.addAndGet(usable.size)
                                    // код вне зоны НЕ принимаем — иначе читается чужой штрихкод в кадре
                                    val best = inside.maxByOrNull { b ->
                                        val r = b.boundingBox
                                        if (r == null) 0 else r.width() * r.height()
                                    }
                                    android.os.Handler(context.mainLooper).post {
                                        flashText = when {
                                            best != null -> ""
                                            usable.isNotEmpty() -> "Код найден вне зоны — наведите рамку"
                                            else -> flashText
                                        }
                                    }
                                    if (best != null) {
                                        deliver(
                                            best.rawValue,
                                            best.format?.let { formatName(it) } ?: "Штрихкод"
                                        )
                                    }
                                }
                                .addOnFailureListener { e -> Log.w("SaleMaker", "scan failed", e) }
                                .addOnCompleteListener { proxy.close() }
                        }
                    }

                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()

                    useCases[0] = preview
                    useCases[1] = analysis
                    useCases[2] = capture
                    providerReady++
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // область распознавания
        AndroidView(
            factory = { ctx -> ScanOverlayView(ctx) },
            update = { view ->
                view.mode = if (regionBar) 1 else 0
                view.sizeFactor = regionScale
                view.textMode = ocrMode
                view.showReadLine = ocrMode
                view.scanning = scanActive
            },
            modifier = Modifier.fillMaxSize()
        )

        // индикатор зума
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = 262.dp, end = 14.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            Text(
                String.format(Locale.US, "%.1f×", zoomRatio),
                color = Color(0xFF7CFFC4), fontSize = 12.sp,
                modifier = Modifier
                    .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                    .clickable { applyZoom(1f) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(1000)
                val frames = frameCounter.get()
                val codes = codesCounter.get()
                diag = "кадров: $frames · кодов: $codes · привязано: ${boundInfo}"
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // верхняя панель: режим, свет, камера
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // один переключатель режима: штрихкод, текст (OCR), внешний сканер
                    ModeSelector(
                        mode = mode,
                        onMode = { value ->
                            mode = value
                            Util.saveSetting(context, "scan_mode", value)
                            result = null
                            resultFormat = ""
                            ocrRef.set(value == MODE_TEXT)
                            // в режиме «по тапу» после переключения ждём тап
                            paused.set(value == MODE_BARCODE && barcodeTap)
                            scanActive = value == MODE_BARCODE && !barcodeTap
                        },
                        modifier = Modifier.weight(1.1f)
                    )


                    OutlinedButton(
                        onClick = {
                            torch = !torch
                            camera?.cameraControl?.enableTorch(torch)
                        },
                        modifier = Modifier.weight(0.9f)
                    ) { Text(if (torch) "СВЕТ ✓" else "СВЕТ", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                            Util.saveSetting(
                                context, "scan_camera_facing",
                                if (lensFacing == CameraSelector.LENS_FACING_FRONT) "1" else "0"
                            )
                            torch = false
                        },
                        modifier = Modifier.weight(0.9f)
                    ) { Text("КАМЕРА", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            regionScale = (regionScale - 0.15f).coerceAtLeast(0.5f)
                            Util.saveSetting(context, "scan_zone_scale", regionScale.toString())
                        },
                        modifier = Modifier.weight(0.45f)
                    ) { Text("−", fontSize = 16.sp) }
                    OutlinedButton(
                        onClick = {
                            regionBar = !regionBar
                            Util.saveSetting(context, "scan_zone", if (regionBar) "1" else "0")
                        },
                        modifier = Modifier.weight(1.3f)
                    ) { Text(if (regionBar) "ЗОНА: БАР" else "ЗОНА: СТРОКА", fontSize = 11.sp) }
                    OutlinedButton(
                        onClick = {
                            regionScale = (regionScale + 0.15f).coerceAtMost(2f)
                            Util.saveSetting(context, "scan_zone_scale", regionScale.toString())
                        },
                        modifier = Modifier.weight(0.45f)
                    ) { Text("+", fontSize = 16.sp) }
                    OutlinedButton(
                        onClick = { showHistory = true },
                        modifier = Modifier.weight(1f)
                    ) { Text("ИСТОРИЯ", fontSize = 11.sp) }
                }
                Text(
                    when {
                        ocrMode -> "Наведите на серийный номер"
                        barcodeTap -> "Тап по кадру — начать считывание штрихкода"
                        else -> "Наведите камеру на штрихкод"
                    },
                    color = Color(0xFFDDEEFF), fontSize = 12.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(6.dp)
                )
                Text(
                    when {
                        ocrMode -> "Тап — снимок и распознавание строки · щипок — зум"
                        barcodeTap -> "Чтение идёт 6 секунд после тапа · щипок двумя пальцами — зум"
                        else -> "Тап — новый цикл · щипок двумя пальцами — зум"
                    },
                    color = Color(0xFF9FB2C8), fontSize = 11.sp,
                    modifier = Modifier.background(Color(0x99000000)).padding(6.dp)
                )
                if (flashText.isNotEmpty() && result == null) {
                    Text(
                        flashText,
                        color = Color(0xFFFFC46B), fontSize = 12.sp,
                        modifier = Modifier.background(Color(0x99000000)).padding(6.dp)
                    )
                }
            }

            // подсказка: раздел и поле, куда уйдёт значение (над нижними кнопками)
            if (targetHint.isNotBlank() && result == null) {
                Text(
                    targetHint,
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0x99000000), RoundedCornerShape(6.dp))
                        .padding(6.dp),
                    color = Color(0xFFDDEEFF), fontSize = 11.sp,
                    textAlign = TextAlign.End, maxLines = 1
                )
            }
            if (result == null) {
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
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1.4f)) {
                        Text("Отмена", fontSize = 11.sp)
                    }
                }
            } else {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xF2121C2A)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // столбцы поиска и режим «жёсткий» — над строкой значения, как в остальных окнах
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SearchColumnsRow(
                                active = activeCols,
                                modifier = Modifier.weight(1f),
                                onToggle = { key ->
                                    activeCols = Util.toggleSearchColumn(context, key)
                                }
                            )
                            SearchModeCheckbox(searchMode, onMode = { mode ->
                                searchMode = mode
                                Util.setSearchMode(context, mode)
                            })
                        }
                        androidx.compose.material3.OutlinedTextField(
                            value = result.orEmpty(),
                            onValueChange = { result = it },
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = Color(0xFF7CFFC4), fontSize = 20.sp, fontWeight = FontWeight.Bold
                            ),
                            singleLine = true,
                            label = { Text("Считанное значение", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(resultFormat, color = Color(0xFF8FA6C4), fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { onAccept(result.orEmpty()) },
                                modifier = Modifier.weight(1f)
                            ) { Text("ПРИНЯТЬ", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    val value = result.orEmpty().trim()
                                    val rows = if (value.isBlank()) emptyList() else searchFor(value)
                                    if (rows.isEmpty()) {
                                        Toast.makeText(
                                            context,
                                            "В справочнике нет ни серийного номера, ни п/п «$value»",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        found = rows
                                        picked = rows.first()
                                        showFound = true
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("НАЙТИ", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    result = null
                                    resultFormat = ""
                                    if (barcodeTapRef.get()) {
                                        // режим «по тапу»: после «ЕЩЁ» ждём тап, а не читаем сразу
                                        cycleUntil.set(0L)
                                        paused.set(true)
                                        scanActive = false
                                    } else {
                                        paused.set(false)
                                        // в режиме текста считывание начнётся только по тапу
                                        scanActive = !ocrMode
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("ЕЩЁ", fontSize = 11.sp) }
                        }
                        Text(
                            "Тап по области сканирования — новый цикл",
                            color = Color(0xFF6C7C90), fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }

    if (showFound) {
        val current = picked ?: found.firstOrNull()
        AlertDialog(
            onDismissRequest = { showFound = false },
            title = { Text(if (found.size == 1) "Найдено в справочнике" else "Найдено ${found.size} — выберите") },
            text = {
                Column(Modifier.height(460.dp)) {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(found) { row ->
                            val selected = current?.pp == row.pp && current?.serial == row.serial
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) Color(0xFF16334A) else Color(0xFF121C2A)
                                ),
                                modifier = Modifier.fillMaxWidth().clickable { picked = row }
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        row.name.ifBlank { row.type },
                                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                                    )
                                    Text(row.type, fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                    if (row.serial.isNotBlank()) Text("Серийный номер: ${row.serial}", fontSize = 11.sp)
                                    if (row.pp.isNotBlank()) Text("п/п: ${row.pp}", fontSize = 11.sp)
                                    if (row.inv.isNotBlank()) Text("Инв. номер: ${row.inv}", fontSize = 11.sp)
                                    if (row.cost.isNotBlank()) Text("Остаточная стоимость: ${row.cost}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                    if (row.place.isNotBlank()) Text("Местонахождение: ${row.place}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                    if (row.os.isNotBlank()) Text("На балансе: ${row.os}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = current != null,
                    onClick = {
                        current?.let {
                            showFound = false
                            onWork(it)
                        }
                    }
                ) { Text(workLabel) }
            },
            dismissButton = {
                TextButton(onClick = { showFound = false }) { Text("ОТМЕНА") }
            }
        )
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("История сканирований") },
            text = {
                if (history.isEmpty()) {
                    Text("Пока пусто — успешные сканирования появятся здесь.")
                } else {
                    LazyColumn(Modifier.height(420.dp)) {
                        items(history) { item ->
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    result = item.value
                                    resultFormat = item.format
                                    paused.set(true)
                                    scanActive = false
                                    showHistory = false
                                }.padding(vertical = 8.dp)
                            ) {
                                Text(item.value, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text("${item.format} · ${item.date}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clearHistory(context)
                    history = emptyList()
                }) { Text("Очистить", color = Color(0xFFFF8A95)) }
            },
            dismissButton = { TextButton(onClick = { showHistory = false }) { Text("Закрыть") } }
        )
    }
}

// ------------------------------------------------------------------ утилиты

/** Все значения, принятые в режиме «внешний сканер» за время работы приложения (без дедупликации). */
private object ScanLog {
    private val items = mutableListOf<ScanItem>()
    @Synchronized fun add(value: String) {
        items.add(ScanItem(value, "Внешний", System.currentTimeMillis()))
        while (items.size > 200) items.removeAt(0)
    }
    @Synchronized fun all(): List<ScanItem> = items.toList()
    @Synchronized fun clear() { items.clear() }
}

private data class ScanItem(val value: String, val format: String, val ts: Long) {
    val date: String
        get() = SimpleDateFormat("dd.MM HH:mm", Locale("ru")).format(Date(ts))
}

private fun prefs(context: Context) = context.getSharedPreferences("scan_history", Context.MODE_PRIVATE)

private fun loadHistory(context: Context): List<ScanItem> {
    val raw = prefs(context).getString("items", null) ?: return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ScanItem(o.optString("v"), o.optString("f"), o.optLong("t"))
        }
    }.getOrDefault(emptyList())
}

private fun pushHistory(context: Context, value: String, format: String): List<ScanItem> {
    val items = loadHistory(context).filter { it.value != value }.toMutableList()
    items.add(0, ScanItem(value, format, System.currentTimeMillis()))
    val limited = items.take(30)
    val arr = JSONArray()
    limited.forEach { arr.put(JSONObject().put("v", it.value).put("f", it.format).put("t", it.ts)) }
    prefs(context).edit().putString("items", arr.toString()).apply()
    return limited
}

private fun clearHistory(context: Context) {
    prefs(context).edit().remove("items").apply()
}

private fun formatName(format: Int): String = when (format) {
    Barcode.FORMAT_CODE_128 -> "CODE-128"
    Barcode.FORMAT_CODE_39 -> "CODE-39"
    Barcode.FORMAT_CODE_93 -> "CODE-93"
    Barcode.FORMAT_EAN_13 -> "EAN-13"
    Barcode.FORMAT_EAN_8 -> "EAN-8"
    Barcode.FORMAT_QR_CODE -> "QR"
    Barcode.FORMAT_DATA_MATRIX -> "DataMatrix"
    Barcode.FORMAT_PDF417 -> "PDF417"
    Barcode.FORMAT_ITF -> "ITF"
    Barcode.FORMAT_CODABAR -> "Codabar"
    Barcode.FORMAT_AZTEC -> "Aztec"
    else -> "Штрихкод"
}

/** Серийник: латиница/цифры с разделителями, минимум две цифры. */
private fun looksLikeSerial(line: String): Boolean {
    if (line.length < 5 || line.length > 48) return false
    if (!Regex("^[A-Za-z0-9][A-Za-z0-9\\-/._]*$").matches(line)) return false
    return line.count { it.isDigit() } >= 2
}


/** Короткий звуковой сигнал успешного сканирования. */
private fun beep() {
    runCatching {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 140)
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { tone.release() } }, 400)
    }
}

// ------------------------------------------------- OCR серийных номеров

private fun rotateByExif(file: File, bmp: Bitmap): Bitmap {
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

/**
 * Вырезает зону сканирования из снимка с учётом FILL_CENTER и увеличивает мелкий текст.
 * Координаты совпадают с нарисованной рамкой.
 */
private fun cropForOcr(bmp: Bitmap, f: FloatArray, viewW: Int, viewH: Int): Bitmap {
    val iw = bmp.width.toFloat()
    val ih = bmp.height.toFloat()
    val scale = maxOf(viewW / iw, viewH / ih)
    val offX = (iw * scale - viewW) / 2f
    val offY = (ih * scale - viewH) / 2f

    fun ux(u: Float): Float = (((u * viewW + offX) / scale) / iw).coerceIn(0f, 1f)
    fun uy(v: Float): Float = (((v * viewH + offY) / scale) / ih).coerceIn(0f, 1f)

    val margin = 0.06f
    val l = ((ux(f[0]) - margin).coerceIn(0f, 1f) * bmp.width).toInt()
    val t = ((uy(f[1]) - margin).coerceIn(0f, 1f) * bmp.height).toInt()
    val r = ((ux(f[2]) + margin).coerceIn(0f, 1f) * bmp.width).toInt()
    val b = ((uy(f[3]) + margin).coerceIn(0f, 1f) * bmp.height).toInt()
    val w = (r - l).coerceIn(32, bmp.width - l)
    val h = (b - t).coerceIn(32, bmp.height - t)
    val cropped = Bitmap.createBitmap(bmp, l, t, w, h)
    val k = if (cropped.width < 1600) (1600f / cropped.width).coerceIn(1f, 2.5f) else 1f
    return if (k > 1.05f) {
        Bitmap.createScaledBitmap(cropped, (cropped.width * k).toInt(), (cropped.height * k).toInt(), true)
    } else cropped
}

private val CYR_TO_LAT = mapOf(
    'А' to 'A', 'В' to 'B', 'С' to 'C', 'Е' to 'E', 'Н' to 'H', 'К' to 'K', 'М' to 'M',
    'О' to 'O', 'Р' to 'P', 'Т' to 'T', 'Х' to 'X', 'У' to 'Y', 'І' to 'I', 'Ѕ' to 'S',
    'а' to 'a', 'в' to 'b', 'с' to 'c', 'е' to 'e', 'н' to 'h', 'к' to 'k', 'м' to 'm',
    'о' to 'o', 'р' to 'p', 'т' to 't', 'х' to 'x', 'у' to 'y',
)

/** Только латиница и цифры, без пробелов и разделителей. */
private fun normalizeSerial(value: String, extras: String): String {
    val allowedExtras = extras.filter { !it.isLetterOrDigit() && !it.isWhitespace() }.toSet()
    val normalized = value.map { CYR_TO_LAT[it] ?: it }
        .filter { it.isLetterOrDigit() || it in allowedExtras }
        .joinToString("")
        .uppercase()
    return fixLetterO(normalized)
}

/**
 * В серийных номерах буква O обычно означает цифру 0 — но только во второй половине номера.
 *
 * Правило:
 *  - первая половина (позиции 1..N/2): O рядом с цифрой — это ноль, одиночная O остаётся буквой
 *    (буквенные префиксы вроде «OMX…» сохраняются);
 *  - вторая половина (позиции N/2+1..N): любая O — всегда ноль (там букв уже нет).
 *
 * Цепочки вида «OO2» тоже превращаются в «002»: правило применяется, пока есть изменения.
 * Используется только при распознавании сканером; ручной ввод не меняется.
 */
internal fun fixLetterO(value: String): String {
    if (value.length < 2 || value.none { it == 'O' }) return value
    val half = value.length / 2          // позиции 1..half — первая половина
    val chars = value.toCharArray()
    // вторая половина: буква O всегда означает цифру 0
    for (i in half until chars.size) {
        if (chars[i] == 'O') chars[i] = '0'
    }
    // первая половина: прежнее правило «O рядом с цифрой — это ноль», до стабилизации
    repeat(chars.size) {
        var changed = false
        for (i in 0 until half) {
            if (chars[i] != 'O') continue
            val leftDigit = i > 0 && chars[i - 1].isDigit()
            val rightDigit = i < chars.lastIndex && chars[i + 1].isDigit()
            if (leftDigit || rightDigit) {
                chars[i] = '0'
                changed = true
            }
        }
        if (!changed) return String(chars)
    }
    return String(chars)
}


private val SERIAL_LABEL = Regex(
    "^(S\\s*/\\s*N|SN|SERIAL\\s*(NUMBER|NO\\.?)?|SER\\.?|PART\\s*(NO\\.?|NUMBER)|P\\s*/\\s*N|MODEL|MOD|" +
        "СЕРИЙНЫЙ\\s*НОМЕР|СЕРИЙН\\w*|НОМЕР|МОДЕЛЬ)[\\s:№#.\\-]+",
    RegexOption.IGNORE_CASE
)

/** Чистит строку: убирает подпись, нормализует, проверяет «похожесть на серийник». */
private fun cleanSerialValue(raw: String, extras: String): Pair<String, Int>? {
    var value = raw.trim()
    repeat(3) { value = value.replace(SERIAL_LABEL, "") }
    value = value.trim(':', '.', '-', '№', '#', ' ')
    val norm = normalizeSerial(value, extras)
    if (norm.length !in 4..40) return null
    val digits = norm.count { it.isDigit() }
    val letters = norm.count { it.isLetter() }
    if (digits == 0) return null
    var score = norm.length * 2 + digits * 3
    if (letters > 0) score += 14
    if (norm.length in 8..20) score += 10
    if (norm.length > 26) score -= 12
    return norm to score
}

/**
 * В текстовом режиме читается ОДНА строка — та, что ближе к красной линии
 * в центре зоны сканирования. Возвращает лучший кандидат.
 */
private fun pickSerialLine(
    text: com.google.mlkit.vision.text.Text,
    cropHeight: Int,
    extras: String,
): String? {
    val h = cropHeight.toFloat().coerceAtLeast(1f)
    var best: String? = null
    var bestScore = Int.MIN_VALUE
    text.textBlocks.flatMap { it.lines }.forEach { line ->
        val cleaned = cleanSerialValue(line.text, extras) ?: return@forEach
        val centerY = line.boundingBox?.centerY()?.div(h) ?: 0.5f
        val distance = kotlin.math.abs(centerY - 0.5f)
        val score = cleaned.second - (distance * 320f).toInt()
        if (score > bestScore) {
            bestScore = score
            best = cleaned.first
        }
    }
    return best
}

/**
 * Доли экрана → прямоугольник кадра с учётом поворота и режима PreviewView FILL_CENTER.
 * Гарантирует, что читается ровно то, что обведено рамкой.
 */
private fun sensorCropRect(
    imageW: Int,
    imageH: Int,
    rotation: Int,
    viewW: Int,
    viewH: Int,
    f: FloatArray,
): Rect {
    val sw = imageW.toFloat()
    val sh = imageH.toFloat()
    // размеры кадра после поворота
    val uprightW = if (rotation == 90 || rotation == 270) sh else sw
    val uprightH = if (rotation == 90 || rotation == 270) sw else sh
    val scale = maxOf(viewW / uprightW, viewH / uprightH)
    val offX = (uprightW * scale - viewW) / 2f
    val offY = (uprightH * scale - viewH) / 2f

    fun toU(u: Float): Float = (((u * viewW + offX) / scale) / uprightW).coerceIn(0f, 1f)
    fun toV(v: Float): Float = (((v * viewH + offY) / scale) / uprightH).coerceIn(0f, 1f)

    val margin = 0.03f
    val u0 = (toU(f[0]) - margin).coerceIn(0f, 1f)
    val v0 = (toV(f[1]) - margin).coerceIn(0f, 1f)
    val u1 = (toU(f[2]) + margin).coerceIn(0f, 1f)
    val v1 = (toV(f[3]) + margin).coerceIn(0f, 1f)

    // обратное преобразование «прямой» ориентации в координаты сенсора
    val rect = when (rotation) {
        // 90° по часовой: сенсорный X берётся из вертикали, Y — из горизонтали (с инверсией)
        90 -> Rect(
            (v0 * sw).toInt(), ((1f - u1) * sh).toInt(),
            (v1 * sw).toInt(), ((1f - u0) * sh).toInt()
        )
        180 -> Rect(
            ((1f - u1) * sw).toInt(), ((1f - v1) * sh).toInt(),
            ((1f - u0) * sw).toInt(), ((1f - v0) * sh).toInt()
        )
        270 -> Rect(
            ((1f - v1) * sw).toInt(), (u0 * sh).toInt(),
            ((1f - v0) * sw).toInt(), (u1 * sh).toInt()
        )
        else -> Rect(
            (u0 * sw).toInt(), (v0 * sh).toInt(),
            (u1 * sw).toInt(), (v1 * sh).toInt()
        )
    }
    return rect
}

/** Расстояние между первыми двумя пальцами. */
private fun pointerDistance(event: android.view.MotionEvent): Float {
    if (event.pointerCount < 2) return 0f
    val dx = event.getX(0) - event.getX(1)
    val dy = event.getY(0) - event.getY(1)
    return kotlin.math.hypot(dx, dy)
}

/** Пересечение кода и зоны хотя бы на 40 % площади кода. */
private fun overlapsRegion(box: Rect, region: Rect): Boolean {
    val l = maxOf(box.left, region.left)
    val t = maxOf(box.top, region.top)
    val r = minOf(box.right, region.right)
    val b = minOf(box.bottom, region.bottom)
    if (r <= l || b <= t) return false
    val inter = (r - l).toFloat() * (b - t)
    val area = box.width().toFloat() * box.height().coerceAtLeast(1)
    return inter / area >= 0.4f
}

/**
 * Код принимается, только если целиком лежит в зоне сканирования
 * (допуск 10 % по ширине и 35 % по высоте — чтобы не терять символы на краях).
 */
private fun insideRegion(box: Rect?, region: Rect): Boolean {
    if (box == null) return false
    if (region.width() <= 0 || region.height() <= 0) return false
    val cx = box.centerX()
    val cy = box.centerY()
    // центр кода должен быть в зоне, а ширина — не больше самой зоны
    val inX = cx in region.left..region.right
    val inY = cy in region.top..region.bottom
    return inX && inY && box.width() <= region.width() * 1.15f
}

/**
 * Зона сканирования в пикселях «прямого» кадра — именно в этой системе
 * ML Kit возвращает boundingBox найденных штрихкодов.
 */
private fun uprightRegion(
    imageW: Int,
    imageH: Int,
    rotation: Int,
    viewW: Int,
    viewH: Int,
    f: FloatArray,
): Rect {
    val uprightW = if (rotation == 90 || rotation == 270) imageH else imageW
    val uprightH = if (rotation == 90 || rotation == 270) imageW else imageH
    val scale = maxOf(viewW / uprightW.toFloat(), viewH / uprightH.toFloat())
    val offX = (uprightW * scale - viewW) / 2f
    val offY = (uprightH * scale - viewH) / 2f

    fun toU(u: Float): Float = (((u * viewW + offX) / scale) / uprightW).coerceIn(0f, 1f)
    fun toV(v: Float): Float = (((v * viewH + offY) / scale) / uprightH).coerceIn(0f, 1f)

    return Rect(
        (toU(f[0]) * uprightW).toInt(),
        (toV(f[1]) * uprightH).toInt(),
        (toU(f[2]) * uprightW).toInt(),
        (toV(f[3]) * uprightH).toInt(),
    )
}

/**
 * Внешний сканер: камера не используется, значения приходят с устройства,
 * подключённого как клавиатура (USB/Bluetooth). Поле ввода активно для клавиатуры,
 * экранная клавиатура скрыта, но открывается тапом по полю. Ранее введённые значения
 * поднимаются вверх списком мелким шрифтом. «Авто Enter» принимает значение сразу
 * по Enter от сканера (настройка запоминается).
 */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun ExternalScannerPanel(
    history: List<ScanItem>,
    autoEnter: Boolean,
    targetHint: String = "",
    onAutoEnter: (Boolean) -> Unit,
    onValue: (String) -> Unit,
    onMode: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("Ожидание значения от внешнего сканера") }
    // клавиатура открыта вручную (двойной тап) — автоприём по паузе не срабатывает
    var manualInput by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // список всех принятых значений (без дедупликации), переживает пересоздание экрана
    var scanned by remember { mutableStateOf(ScanLog.all()) }
    // локальная копия сохранённой истории: после «Очистить историю» список «Ранее принято» пуст
    var localHistory by remember { mutableStateOf(history) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    /** Поле снова активно для внешнего сканера, экранная клавиатура при этом скрыта. */
    fun refocus(delayMs: Long = 80) {
        scope.launch {
            kotlinx.coroutines.delay(delayMs)
            runCatching { focus.requestFocus() }
            keyboard?.hide()
        }
    }

    fun accept() {
        val value = text.trim()
        if (value.isEmpty()) {
            hint = "Поле пустое — отсканируйте или введите значение"
            return
        }
        text = ""
        manualInput = false
        hint = "Принято: $value"
        ScanLog.add(value)
        scanned = ScanLog.all()
        onValue(value)
        // после приёма значения поле должно быть готово к следующему сканированию
        refocus()
    }

    // поле активно сразу (внешний сканер «печатает» прямо в него), клавиатура при этом скрыта
    LaunchedEffect(Unit) { refocus(delayMs = 150) }

    // автоприём по паузе: внешний сканер присылает значение целиком и замолкает.
    // Работает только при включённом «Авто Enter» и если клавиатуру не открывали вручную
    // (ручной ввод принимается по Enter или кнопкой «ПРИНЯТЬ»).
    LaunchedEffect(text, autoEnter, manualInput) {
        if (!autoEnter || manualInput) return@LaunchedEffect
        if (text.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(600)
        if (text.isNotBlank()) accept()
    }


    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            // Enter от внешнего сканера ловим на уровне панели: поле ввода его «съедает»
            .onPreviewKeyEvent { event ->
                val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                if (enter && event.type == KeyEventType.KeyDown) {
                    if (autoEnter) accept()
                    true
                } else {
                    false
                }
            },
    ) {
        Text("ВНЕШНИЙ СКАНЕР", color = Color(0xFF7CFFC4), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            "Камера выключена. Сканер подключается как клавиатура (USB/Bluetooth): " +
                "значение приходит в поле ввода.",
            color = Color(0xFF9FB2C8), fontSize = 11.sp
        )
        // переключение режимов доступно и здесь, иначе из «внешнего» не выйти
        ModeSelector(mode = MODE_EXTERNAL, onMode = onMode, modifier = Modifier.fillMaxWidth())

        // все принятые значения: старые сверху, свежие внизу; дубли — красным
        val shown = if (scanned.isNotEmpty()) scanned else localHistory.reversed()
        val counts = shown.groupingBy { it.value }.eachCount()
        if (shown.isEmpty()) {
            Text("Ранее введённых значений нет", color = Color(0xFF6F8598), fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (scanned.isNotEmpty()) "Отсканировано (все значения, дубли — красным):"
                    else "Ранее принято:",
                    color = Color(0xFF6F8598), fontSize = 10.sp
                )
                TextButton(
                    onClick = {
                        ScanLog.clear()
                        clearHistory(context)
                        localHistory = emptyList()
                        scanned = emptyList()
                        hint = "История ввода очищена"
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) { Text("Очистить историю", fontSize = 10.sp, color = Color(0xFFFF8A95)) }
            }
            LaunchedEffect(shown.size) {
                if (shown.isNotEmpty()) listState.scrollToItem(shown.lastIndex)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(shown) { item ->
                    val duplicate = (counts[item.value] ?: 0) > 1
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // двойной тап по строке переносит значение в поле ввода
                            .tapToKeyboard(enabled = true) {
                                text = item.value
                                // значение из истории остаётся в поле: «Авто Enter» не срабатывает
                                manualInput = true
                                hint = "Из истории: ${item.value}"
                            }
                            .padding(vertical = 1.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            item.value,
                            color = if (duplicate) Color(0xFFFF6B6B) else Color(0xFF9FD8C0),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                        Text(item.date, color = Color(0xFF6F8598), fontSize = 9.sp)
                        if (duplicate) {
                            Text("дубль", color = Color(0xFFFF6B6B), fontSize = 9.sp)
                        }
                    }
                }
            }
        }



        // подсказка: раздел и поле, куда уйдёт значение (прижата к правому краю)
        if (targetHint.isNotBlank()) {
            Text(
                targetHint,
                Modifier.fillMaxWidth(),
                color = Color(0xFF9FB2C8), fontSize = 10.sp, maxLines = 1,
                textAlign = TextAlign.End
            )
        }
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                // внешний сканер присылает значение с переводом строки: Enter = «принять»
                if (raw.any { it == '\n' || it == '\r' }) {
                    text = raw.filterNot { it == '\n' || it == '\r' }
                    if (autoEnter) accept()
                } else {
                    text = raw
                }
            },
            label = { Text("Значение", fontSize = 12.sp) },
            // клавиатуру при активации поля не показываем — только по двойному тапу
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, showKeyboardOnFocus = false),
            keyboardActions = KeyboardActions(onDone = { if (autoEnter) accept() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged { if (it.isFocused) keyboard?.hide() }
                // Enter ловим до обработки полем, иначе в текст попадёт перевод строки
                .onPreviewKeyEvent { event ->
                    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (enter && event.type == KeyEventType.KeyDown) {
                        if (autoEnter) accept()
                        true
                    } else {
                        false
                    }
                }
                // двойной тап по полю — показать экранную клавиатуру (ручной ввод)
                // одиночный тап по полю клавиатуру НЕ открывает; только двойной тап
                .tapToKeyboard(enabled = !manualInput) {
                    manualInput = true
                    keyboard?.show()
                }
        )
        Text(hint, color = Color(0xFF9FB2C8), fontSize = 10.sp)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = autoEnter, onCheckedChange = onAutoEnter)
            Text("Авто Enter (принимать сразу по Enter)", color = Color(0xFFDDEEFF), fontSize = 12.sp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { accept() }, modifier = Modifier.weight(1f)) {
                Text("ПРИНЯТЬ", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Отмена", fontSize = 12.sp)
            }
        }
    }
}

/** Кнопка режима сканера с выпадающим списком: одна кнопка вместо трёх. */
@Composable
private fun ModeSelector(mode: String, onMode: (String) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val title = when (mode) {
        MODE_TEXT -> "ТЕКСТ"
        MODE_EXTERNAL -> "ВНЕШНИЙ"
        else -> "ШТРИХКОД"
    }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$title ▾", fontSize = 11.sp, maxLines = 1)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(
                MODE_BARCODE to "Штрихкод",
                MODE_TEXT to "Текст (OCR)",
                MODE_EXTERNAL to "Внешний сканер",
            ).forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontSize = 12.sp) },
                    onClick = {
                        expanded = false
                        onMode(value)
                    }
                )
            }
        }
    }
}

/** Тап по полю: пока клавиатура скрыта — поглощаем (системная клавиатура не всплывает),
 *  двойной тап открывает клавиатуру; дальше тапы проходят в поле (можно ставить курсор). */
private fun Modifier.tapToKeyboard(enabled: Boolean, onDoubleTap: () -> Unit): Modifier = this.pointerInput(enabled) {
    awaitPointerEventScope {
        var lastPress = 0L
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) {
                if (enabled) event.changes.forEach { it.consume() }
                val now = System.currentTimeMillis()
                if (now - lastPress in 1..400) {
                    lastPress = 0L
                    onDoubleTap()
                } else {
                    lastPress = now
                }
            }
        }
    }
}


/**
 * Одиночный тап по полю поглощается (системная клавиатура не открывается),
 * двойной тап вызывает [onDoubleTap] — там показываем клавиатуру для ручного ввода.
 */
