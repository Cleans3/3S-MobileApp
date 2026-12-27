package shelftap.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.catalog.BarcodeLookup
import shelftap.android.catalog.LookupResult
import shelftap.android.ui.icons.LucideIcon
import shelftap.android.ui.icons.LucideIcons
import shelftap.android.ui.theme.GlassSize
import shelftap.android.ui.theme.Radius
import shelftap.android.ui.theme.Spacing
import shelftap.android.ui.theme.shelfTap

/** What the scanner notes ([refused], kept across openings) and shows after the camera permission dialog closes. */
internal data class CameraRefusal(val refused: Boolean, val showSettings: Boolean)

/**
 * Android shows the rationale only between a real refusal and "don't ask again". So "no rationale" means the dialog will not come back
 * only if the member has refused before; otherwise the first dialog was just dismissed, and asking again works.
 */
internal fun cameraRefusal(granted: Boolean, rationale: Boolean, refusedBefore: Boolean): CameraRefusal =
    if (granted) CameraRefusal(refused = false, showSettings = false)
    else CameraRefusal(refused = rationale || refusedBefore, showSettings = !rationale && refusedBefore)

private const val PREFS = "scanner"
private const val REFUSED = "camera_refused"

private sealed interface ScannerState {
    data object Scanning : ScannerState
    data class LookingUp(val code: String) : ScannerState
    data class NotFound(val code: String) : ScannerState
    data class Failed(val code: String, val message: UiText, val offline: Boolean) : ScannerState
    data object CameraError : ScannerState
}

/**
 * Full-screen barcode/ISBN scanner opened from CatalogScreen (no nav route needed).
 * Lookup and reserve only — never borrows by barcode. The librarian screens pass [onCode]: the code is handed over as read,
 * with no catalog lookup.
 */
@Composable
fun BarcodeScannerDialog(
    onDismiss: () -> Unit,
    onOpenTitle: (String) -> Unit,
    onCode: ((String) -> Unit)? = null,
    @StringRes hint: Int = R.string.scanner_hint,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val lookup = remember(container) {
        BarcodeLookup(
            offlineIsbnLookup = container.offlineCatalog::lookupIsbn,
            remoteLookup = container.catalogSync::lookup,
        )
    }

    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var refusal by remember { mutableStateOf<CameraRefusal?>(null) }
    var cameraAttempt by remember { mutableStateOf(0) }
    val prefs = remember(context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    fun rationale() = activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA) } ?: false
    var state by remember { mutableStateOf<ScannerState>(ScannerState.Scanning) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        granted = isGranted
        val outcome = cameraRefusal(isGranted, rationale(), prefs.getBoolean(REFUSED, false))
        prefs.edit().putBoolean(REFUSED, outcome.refused).apply()
        refusal = outcome
    }

    LifecycleResumeEffect(Unit) {
        val nowGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (nowGranted) {
            granted = true
            refusal = null
            prefs.edit().remove(REFUSED).apply()
        }
        onPauseOrDispose { }
    }

    fun startLookup(code: String) {
        state = ScannerState.LookingUp(code) // no longer Scanning: a second frame of the same code is ignored
        if (onCode != null) return onCode(code)
        scope.launch {
            when (val res = lookup.lookup(code)) {
                is LookupResult.Found -> onOpenTitle(res.titleId)
                is LookupResult.NotFound -> state = ScannerState.NotFound(res.code)
                is LookupResult.Failed -> state = ScannerState.Failed(res.code, res.message, res.offline)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        val c = MaterialTheme.shelfTap
        Box(Modifier.fillMaxSize().background(if (granted) Color.Black else MaterialTheme.colorScheme.background)) {
            when {
                !granted -> {
                    PermissionContent(
                        denied = refusal?.showSettings == true,
                        // Also offered after any unanswered ask: a phone that had already stopped asking (before anything was noted here)
                        // shows no dialog, and the button above would otherwise do nothing.
                        offerSettings = refusal != null,
                        onAllow = {
                            if (rationale()) prefs.edit().putBoolean(REFUSED, true).apply()
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenSettings = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                },
                            )
                        },
                        onClose = onDismiss,
                    )
                }
                else -> {
                    // A new key builds the preview, the analyzer and the camera binding again.
                    key(cameraAttempt) {
                        CameraBarcodePreview(
                            active = state is ScannerState.Scanning,
                            onBarcode = { code -> if (state is ScannerState.Scanning) startLookup(code) },
                            onCameraError = { state = ScannerState.CameraError },
                        )
                    }
                    ScannerFrameOverlay(
                        state = state,
                        hint = hint,
                        onRetryLookup = ::startLookup,
                        onScanAgain = {
                            if (state == ScannerState.CameraError) cameraAttempt++
                            state = ScannerState.Scanning
                        },
                    )
                }
            }

            // Top bar with close button and title
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = GlassSize.page, vertical = Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                GlassCircleButton(onClick = onDismiss, description = stringResource(R.string.scanner_close)) {
                    LucideIcon(LucideIcons.X, tint = c.ink, size = GlassSize.menuIcon)
                }
                Text(
                    stringResource(R.string.scanner_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (granted) Color.White else c.ink,
                )
            }
        }
    }
}

@Composable
private fun PermissionContent(
    denied: Boolean,
    offerSettings: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    Column(
        Modifier.fillMaxSize().padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.l, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LucideIcon(LucideIcons.ScanBarcode, tint = c.primary, size = 56.dp)
        Text(
            stringResource(if (denied) R.string.scanner_perm_denied_title else R.string.scanner_perm_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(if (denied) R.string.scanner_perm_denied_body else R.string.scanner_perm_body),
            style = MaterialTheme.typography.bodyMedium,
            color = c.ink2,
            textAlign = TextAlign.Center,
        )
        if (denied) {
            PrimaryButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.scanner_perm_settings))
            }
        } else {
            PrimaryButton(onClick = onAllow, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.scanner_perm_allow))
            }
            if (offerSettings) {
                SecondaryButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.scanner_perm_settings))
                }
            }
        }
        SecondaryButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ScannerFrameOverlay(
    state: ScannerState,
    @StringRes hint: Int,
    onRetryLookup: (String) -> Unit,
    onScanAgain: () -> Unit,
) {
    val c = MaterialTheme.shelfTap
    Box(Modifier.fillMaxSize()) {
        // Viewfinder frame
        Box(
            Modifier.align(Alignment.Center)
                .size(width = 260.dp, height = 160.dp)
                .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.85f)), RoundedCornerShape(Radius.card)),
        )

        // Bottom feedback panel
        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(GlassSize.page)
                .clip(RoundedCornerShape(Radius.panel))
                .background(c.dialog.copy(alpha = 0.94f))
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                ScannerState.Scanning -> {
                    Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium, color = c.ink, textAlign = TextAlign.Center)
                }
                is ScannerState.LookingUp -> {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    Text(stringResource(R.string.scanner_looking_up, state.code), style = MaterialTheme.typography.bodyMedium, color = c.ink, textAlign = TextAlign.Center)
                }
                is ScannerState.NotFound -> {
                    LucideIcon(LucideIcons.CircleAlert, tint = c.danger, size = Spacing.xl)
                    Text(stringResource(R.string.scanner_not_found, state.code), style = MaterialTheme.typography.bodyMedium, color = c.danger, textAlign = TextAlign.Center)
                    PrimaryButton(onClick = onScanAgain, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.scanner_scan_again))
                    }
                }
                is ScannerState.Failed -> {
                    ErrorBanner(state.message, offline = state.offline, onRetry = { onRetryLookup(state.code) })
                    SecondaryButton(onClick = onScanAgain, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.scanner_scan_again))
                    }
                }
                ScannerState.CameraError -> {
                    Text(stringResource(R.string.scanner_camera_error), style = MaterialTheme.typography.bodyMedium, color = c.danger, textAlign = TextAlign.Center)
                    PrimaryButton(onClick = onScanAgain, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraBarcodePreview(
    active: Boolean,
    onBarcode: (String) -> Unit,
    onCameraError: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val emitted = remember { AtomicBoolean(false) }

    if (active) emitted.set(false)

    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_CODE_39,
                    Barcode.FORMAT_CODABAR,
                )
                .build(),
        )
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        var disposed = false

        providerFuture.addListener({
            // Closed before the camera was ready: binding now would leave it running, feeding a shut-down executor.
            if (disposed) return@addListener
            try {
                val provider = providerFuture.get()
                boundProvider = provider
                val preview = Preview.Builder().build().apply {
                    surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage == null || emitted.get()) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                    scanner.process(input)
                        .addOnSuccessListener { barcodes ->
                            val raw = barcodes.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf(String::isNotEmpty) }
                            if (raw != null && emitted.compareAndSet(false, true)) {
                                mainExecutor.execute { onBarcode(raw) }
                            }
                        }
                        .addOnCompleteListener { imageProxy.close() }
                }
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) {
                mainExecutor.execute(onCameraError)
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            boundProvider?.unbindAll()
            scanner.close()
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}
