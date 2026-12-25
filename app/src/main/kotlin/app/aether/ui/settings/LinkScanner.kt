package app.aether.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.sync.LinkCode
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/**
 * The camera, over the whole screen, reading the computer's QR code (Ajustes → Tu teléfono on the computer). It's read
 * on the phone: nothing the camera sees goes anywhere. Found, the code is handed back and the camera closes.
 */
@Composable
fun LinkScanner(onFound: (LinkCode) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; refused = !it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    val found = rememberUpdatedState(onFound)
    var done by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = onClose)
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            if (granted) {
                val owner = LocalLifecycleOwner.current
                val executor = remember { Executors.newSingleThreadExecutor() }
                DisposableEffect(Unit) { onDispose { executor.shutdown() } }
                AndroidView(
                    factory = { ctx ->
                        val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                        val providing = ProcessCameraProvider.getInstance(ctx)
                        providing.addListener({
                            val provider = providing.get()
                            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                            val reader = QRCodeReader()
                            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
                            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                            analysis.setAnalyzer(executor) { image ->
                                image.use {
                                    if (done) return@use
                                    // The picture's brightness alone (the Y plane) is all a QR code needs.
                                    val plane = it.planes[0]
                                    val buffer = plane.buffer
                                    val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                                    val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, it.height, 0, 0, it.width, it.height, false)
                                    val text = runCatching { reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text }.getOrNull()
                                    reader.reset()
                                    val code = text?.let(LinkCode::parse)
                                    if (code != null && !done) {
                                        done = true
                                        view.post { found.value(code) }
                                    }
                                }
                            }
                            runCatching {
                                provider.unbindAll()
                                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        view
                    },
                    onRelease = { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } },
                    modifier = Modifier.fillMaxSize(),
                )
                // Where to hold the code.
                Box(Modifier.align(Alignment.Center).size(250.dp).border(1.5.dp, Ink.White.copy(alpha = 0.85f), RoundedCornerShape(26.dp)))
            }
            Column(
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 28.dp, vertical = 40.dp)
                    .clip(RoundedCornerShape(22.dp)).background(Color(0xCC000000)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Txt("Escanea el código del PC", Type.Title, align = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Txt(
                    if (refused) "Shiny necesita la cámara para leer el código. Dale permiso en los ajustes de Android."
                    else "En Shiny del PC: Ajustes → Tu teléfono → Vincular. Los dos en el mismo Wi-Fi.",
                    Type.Meta, color = Ink.Grey, align = TextAlign.Center,
                )
            }
            GlassCircle(Glyph.Close, "Cerrar", onClose, Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.systemBars).padding(20.dp), size = 44.dp, iconSize = 15.dp)
        }
    }
}
