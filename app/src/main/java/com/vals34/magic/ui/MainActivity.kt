package com.vals34.magic.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.vals34.magic.MagicApplication
import com.vals34.magic.MagicDeps
import com.vals34.magic.data.Role
import com.vals34.magic.device.OemBackgroundHelper
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.show.SoloPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.vals34.magic.sheet.MarkerSheetPdf
import com.vals34.magic.ui.emitter.EmitterConnectScreen
import com.vals34.magic.ui.emitter.EmitterInputScreen
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.AnalysisScreen
import com.vals34.magic.ui.receiver.AnalysisUi
import com.vals34.magic.ui.receiver.ReceiverHomeScreen
import com.vals34.magic.ui.receiver.RecordRoute
import com.vals34.magic.ui.gallery.GalleryHost
import com.vals34.magic.ui.gallery.VlcLikePlayer
import com.vals34.magic.ui.receiver.ManualTestScreen
import com.vals34.magic.ui.receiver.SetupViewModel
import com.vals34.magic.ui.receiver.SheetScreen
import com.vals34.magic.ui.receiver.ShowScreen
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.ui.receiver.SlotsScreen
import com.vals34.magic.ui.receiver.VideoScreen
import com.vals34.magic.ui.theme.MagicTheme
import com.vals34.magic.ui.theme.Register
import java.io.File

/** Point d'entrée d'une icône du lanceur (même APK, même applicationId). */
enum class Entry { GALLERY, OPERATOR }

/** Icône « ctl » : émetteur, préparation de la vidéo, appairage, réglages (menu opérateur). */
open class MainActivity : ComponentActivity() {
    protected open val entry: Entry = Entry.OPERATOR

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val deps = (application as MagicApplication).deps
        if (entry == Entry.GALLERY && deps.settings.settings.value.role != Role.RECEIVER) {
            // La Galerie est toujours le téléphone de show : pas de choix de rôle à l'ouverture.
            deps.settings.update { it.copy(role = Role.RECEIVER) }
        }
        setContent { MagicApp(deps, entry) }
    }
}

/** Icône « Galerie » : ouvre directement la galerie (mode show), jamais le menu opérateur. */
class GalleryActivity : MainActivity() {
    override val entry: Entry = Entry.GALLERY
}

/** Afficher / masquer l'icône « ctl » du lanceur (la Galerie reste toujours visible). */
object LauncherIcons {
    fun remoteVisible(ctx: Context): Boolean =
        ctx.packageManager.getComponentEnabledSetting(ComponentName(ctx, MainActivity::class.java)) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    fun setRemoteVisible(ctx: Context, visible: Boolean) {
        ctx.packageManager.setComponentEnabledSetting(
            ComponentName(ctx, MainActivity::class.java),
            if (visible) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
}

object Routes {
    const val ROLE = "role"
    const val RECEIVER = "receiver"
    const val SHEET = "sheet"
    const val VIDEO = "video"
    const val RECORD = "record"
    const val ANALYSIS = "analysis"
    const val SLOTS = "slots"
    const val SHOW = "show"
    const val PREFLIGHT = "preflight"
    const val SETTINGS = "settings"
    const val MANUAL = "manual"
    const val EMITTER = "emitter"
    const val GALLERY = "gallery"

    fun home(role: Role?, gallery: Boolean = false) = when (role) {
        null -> ROLE
        Role.RECEIVER -> if (gallery) GALLERY else RECEIVER
        Role.EMITTER -> EMITTER
    }
}

@Composable
fun MagicApp(deps: MagicDeps, entry: Entry = Entry.OPERATOR) {
    val settings by deps.settings.settings.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val dim = settings.role == Role.EMITTER && settings.dimEmitter
    MagicTheme(dim = dim) {
        NavHost(nav, startDestination = remember { if (entry == Entry.GALLERY) Routes.GALLERY else Routes.home(settings.role) }) {
            composable(Routes.ROLE) {
                RoleScreen { role ->
                    deps.settings.update { it.copy(role = role) }
                    nav.goHome(role)
                }
            }
            composable(Routes.RECEIVER) { ReceiverHomeRoute(deps, nav) }
            composable(Routes.GALLERY) {
                val vm = showVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                // Registre « Galerie banale » : aucune personnalité de marque, aucun token opérateur.
                MagicTheme(register = Register.Gallery) {
                    GalleryHost(
                        store = deps.store, settings = settings, show = ui.show,
                        onRetry = vm::retry, onPlaying = vm::onPlaying,
                        onOperator = { nav.navigate(Routes.RECEIVER) { launchSingleTop = true } },
                        onOperatorShow = { nav.navigate(Routes.SHOW) { launchSingleTop = true } },
                    )
                }
            }
            composable(Routes.SHEET) { SheetRoute(deps) { nav.popBackStack() } }
            composable(Routes.VIDEO) {
                val vm = setupVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                val ctx = LocalContext.current
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) vm.importVideo { ctx.contentResolver.openInputStream(uri) }
                }
                VideoScreen(ui, onRecord = { nav.navigate(Routes.RECORD) }, onImport = { pick.launch(arrayOf("video/*")) },
                    onAnalyze = { vm.analyze(); nav.navigate(Routes.ANALYSIS) }, onBack = { nav.popBackStack() })
            }
            composable(Routes.RECORD) {
                val vm = setupVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                RecordRoute(
                    deps.store, ui.enabledSlots.map { it.markerId }.ifEmpty { listOf(0) }, deps::liveDetector,
                    onRecorded = { vm.onRecorded(); nav.popBackStack() }, onBack = { nav.popBackStack() },
                )
            }
            composable(Routes.ANALYSIS) {
                val vm = setupVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                AnalysisScreen(ui, onStart = vm::analyze, onCancel = vm::cancelAnalysis, onSlots = { nav.navigate(Routes.SLOTS) },
                    onRedo = { nav.navigate(Routes.VIDEO) }, onBack = { nav.popBackStack() })
            }
            composable(Routes.SLOTS) {
                val vm = setupVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                val faces = rememberCardFaces()
                SlotsScreen(
                    ui.slots,
                    (ui.analysis as? com.vals34.magic.ui.receiver.AnalysisUi.Done)?.summary,
                    bitsOrNull(deps),
                    faces,
                    vm::updateSlot,
                    onBack = { nav.popBackStack() },
                    onSolo = { nav.navigate(Routes.MANUAL) },
                )
            }
            composable(Routes.SHOW) { entry ->
                ShowRoute(deps, nav, entry, onManualTest = { nav.navigate(Routes.MANUAL) }) { if (!nav.popBackStack()) nav.goHome(Role.RECEIVER) }
            }
            composable(Routes.PREFLIGHT) { entry -> PreflightRoute(deps, nav, entry) }
            composable(Routes.SETTINGS) {
                val ctx = LocalContext.current
                val setup = setupVm(deps)
                SettingsScreen(
                    settings, OemBackgroundHelper.isAggressiveOem(),
                    onRole = { role -> deps.settings.update { it.copy(role = role) }; nav.goHome(role) },
                    onDim = { v -> deps.settings.update { it.copy(dimEmitter = v) } },
                    onAllowlist = { v -> deps.settings.update { it.copy(smsAllowlist = v) } },
                    onBattery = { OemBackgroundHelper.openBatterySettings(ctx) },
                    onResetProject = { deps.engine.reset(); deps.store.resetAll(); setup.refresh() },
                    onManualTest = if (settings.role == com.vals34.magic.data.Role.RECEIVER) ({ nav.navigate(Routes.MANUAL) }) else null,
                    onBack = { nav.popBackStack() },
                    onSettings = { t -> deps.settings.update(t) },
                    remoteIconVisible = remember { mutableStateOf(LauncherIcons.remoteVisible(ctx)) }.let { st ->
                        st.value to { v: Boolean -> LauncherIcons.setRemoteVisible(ctx, v); st.value = v }
                    },
                )
            }
            composable(Routes.MANUAL) {
                val vm = setupVm(deps)
                val ui by vm.ui.collectAsStateWithLifecycle()
                val initial = remember(ui.slots) {
                    ui.slots.filter { it.enabled && it.defaultValue.isNotBlank() }
                        .associate { it.slot to SlotContent(it.slot, it.type, it.defaultValue) }
                }
                ManualTestScreen(
                    onApply = { p ->
                        deps.engine.submit(p)
                        nav.navigate(Routes.SHOW) { popUpTo(Routes.RECEIVER) }
                    },
                    // Retour robuste : si la pile ne contient rien à dépiler (mode solo depuis
                    // l'émetteur, ou SHOW atteint directement), on retombe sur l'accueil du rôle.
                    onBack = { if (!nav.popBackStack()) nav.goHome(settings.role ?: Role.RECEIVER) },
                    hasBaseVideo = ui.hasBaseVideo,
                    hasAnalysis = ui.analysis is com.vals34.magic.ui.receiver.AnalysisUi.Done,
                    initialContents = initial,
                    onPreview = { p -> withContext(Dispatchers.Default) { SoloPreview.renderPreview(deps.store, deps.overlays, p) } },
                    onApplyForGallery = { p ->
                        deps.engine.submit(p)
                        nav.navigate(Routes.GALLERY) { popUpTo(Routes.RECEIVER) }
                    },
                    onPickVideo = { nav.navigate(Routes.VIDEO) },
                    onAnalyze = {
                        vm.analyze()
                        nav.navigate(Routes.ANALYSIS)
                    },
                )
            }
            composable(Routes.EMITTER) {
                EmitterRoute(
                    deps, dim,
                    onSettings = { nav.navigate(Routes.SETTINGS) },
                    onSolo = {
                        // Pile : RECEIVER puis MANUAL — le retour de MANUAL retombe sur l'accueil
                        // Récepteur au lieu d'un écran blanc (pile vide avec popUpTo(0) seul).
                        deps.settings.update { it.copy(role = Role.RECEIVER) }
                        nav.navigate(Routes.RECEIVER) { popUpTo(0) { inclusive = true } }
                        nav.navigate(Routes.MANUAL)
                    },
                )
            }
        }
    }
}

/**
 * Mode show partagé par la galerie et l'écran opérateur (portée : activité) : l'écoute de
 * l'émetteur et le rendu continuent pendant qu'on navigue dans la galerie.
 */
@Composable
private fun showVm(deps: MagicDeps): ShowViewModel {
    val owner = LocalActivity.current as ComponentActivity
    return viewModel<ShowViewModel>(viewModelStoreOwner = owner, factory = viewModelFactory { initializer { ShowViewModel(deps) } })
}

private fun NavHostController.goHome(role: Role) {
    navigate(Routes.home(role)) { popUpTo(0) { inclusive = true } }
}

@Composable
private fun entryShowVm(deps: MagicDeps, entry: androidx.navigation.NavBackStackEntry): ShowViewModel =
    viewModel<ShowViewModel>(viewModelStoreOwner = entry, factory = viewModelFactory { initializer { ShowViewModel(deps) } })

/** VM de préparation partagé par les écrans du récepteur (portée : activité). */
@Composable
private fun setupVm(deps: MagicDeps): SetupViewModel {
    val owner = LocalActivity.current as ComponentActivity
    return viewModel<SetupViewModel>(viewModelStoreOwner = owner, factory = viewModelFactory { initializer { SetupViewModel(deps) } })
}

private fun bitsOrNull(deps: MagicDeps): (Int) -> Array<BooleanArray>? = { id -> runCatching { deps.markerBits(id) }.getOrNull() }

@Composable
private fun rememberCardFaces(): (String) -> ImageBitmap? {
    val ctx = LocalContext.current
    val cache = remember { HashMap<String, ImageBitmap?>() }
    return { code ->
        cache.getOrPut(code) {
            runCatching { ctx.assets.open(com.vals34.magic.render.CardCodes.assetPath(code) ?: error("carte inconnue")).use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }
    }
}

@Composable
private fun ReceiverHomeRoute(deps: MagicDeps, nav: NavHostController) {
    val vm = setupVm(deps)
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    ReceiverHomeScreen(
        ui,
        onSheet = { nav.navigate(Routes.SHEET) },
        onVideo = { nav.navigate(Routes.VIDEO) },
        onAnalysis = { nav.navigate(Routes.ANALYSIS) },
        onSlots = { nav.navigate(Routes.SLOTS) },
        onShow = { nav.navigate(Routes.PREFLIGHT) },
        onSettings = { nav.navigate(Routes.SETTINGS) },
        onSolo = { nav.navigate(Routes.MANUAL) },
        onGallery = {
            if (!nav.popBackStack(Routes.GALLERY, inclusive = false)) nav.navigate(Routes.GALLERY) { popUpTo(Routes.RECEIVER) { inclusive = true } }
        },
    )
}

@Composable
private fun PreflightRoute(deps: MagicDeps, nav: NavHostController, entry: androidx.navigation.NavBackStackEntry) {
    // UN SEUL ShowViewModel pour la vérification et le mode show, rattaché à l'entrée PREFLIGHT :
    // il démarre l'écoute, collecte les prédictions et publie l'état ; onCleared() la libère.
    val showVm = entryShowVm(deps, entry)
    val showUi by showVm.ui.collectAsStateWithLifecycle()
    val setup = setupVm(deps)
    val ui by setup.ui.collectAsStateWithLifecycle()
    val settings by deps.settings.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var resumeTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) { setup.refresh() }
    // Au retour sur l'écran (réglages, chargeur branché…), tout est relu.
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                setup.refresh()
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Batterie suivie en direct tant que l'écran est affiché.
    var battery by remember { mutableStateOf(com.vals34.magic.device.DeviceChecks.battery(ctx)) }
    DisposableEffect(ctx) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: android.content.Intent?) {
                battery = com.vals34.magic.device.DeviceChecks.batteryFrom(intent)
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                ctx, receiver,
                android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    val summary = (ui.analysis as? AnalysisUi.Done)?.summary
    val worst = summary?.let { s ->
        ui.enabledSlots.map { s.forMarker(it.markerId).grade }.maxByOrNull { it.ordinal }
    } ?: com.vals34.magic.data.Grade.GREEN
    // Lu à chaque recomposition (dont ON_RESUME) : espace libre et optimisation batterie à jour.
    val freeBytes = resumeTick.let { deps.store.dir.usableSpace }
    val ignores = resumeTick.let { com.vals34.magic.device.DeviceChecks.ignoresBatteryOptimizations(ctx) }
    val input = com.vals34.magic.show.PreflightInput(
        videoReady = ui.hasBaseVideo,
        trackReady = ui.analysis is AnalysisUi.Done,
        trackGrade = worst,
        freeBytes = freeBytes,
        batteryPercent = battery.first,
        charging = battery.second,
        ignoresBatteryOptimizations = ignores,
        pinEnabled = settings.askCode,
        pinIsDefault = settings.codeMatches(com.vals34.magic.data.CodeHash.DEFAULT_CODE),
        linkPaired = showUi.link is com.vals34.magic.link.LinkState.Connected,
    )
    val checks = com.vals34.magic.show.PreflightRules.evaluate(input)
    com.vals34.magic.ui.receiver.PreflightScreen(
        checks = checks,
        onFix = { c ->
            when (val target = com.vals34.magic.ui.receiver.preflightFixTarget(c.id)) {
                "storage_settings" -> runCatching {
                    ctx.startActivity(Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                "battery_settings" -> OemBackgroundHelper.openBatterySettings(ctx)
                null -> Unit // « link » reste sur cet écran (QR et code d'appairage affichés)
                else -> nav.navigate(target)
            }
        },
        onStart = { nav.navigate(Routes.SHOW) },
        onBack = { nav.popBackStack() },
        pairing = showUi.pairing.takeIf { showUi.link !is com.vals34.magic.link.LinkState.Connected },
        qr = { p -> runCatching { BarcodeEncoder().encodeBitmap(p.toQrPayload(), BarcodeFormat.QR_CODE, 512, 512) }.getOrNull() },
    )
}

@Composable
private fun SheetRoute(deps: MagicDeps, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val pdf = remember { MarkerSheetPdf(deps::markerBits) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            message = runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { pdf.write(it) }; "PDF enregistré" }
                .getOrElse { "PDF impossible : ${it.message ?: "module :vision pas encore intégré"}" }
        }
    }
    SheetScreen(
        bits = bitsOrNull(deps), message = message,
        onExport = { save.launch(MarkerSheetPdf.FILE_NAME) },
        onShare = { message = sharePdf(ctx, pdf) },
        onBack = onBack,
    )
}

private fun sharePdf(ctx: Context, pdf: MarkerSheetPdf): String? = runCatching {
    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
    val file = File(dir, MarkerSheetPdf.FILE_NAME)
    file.outputStream().use { pdf.write(it) }
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Partager ou imprimer les marqueurs"))
    null
}.getOrElse { "PDF impossible : ${it.message ?: "module :vision pas encore intégré"}" }

@Composable
private fun ShowRoute(
    deps: MagicDeps,
    nav: NavHostController,
    entry: androidx.navigation.NavBackStackEntry,
    onManualTest: () -> Unit,
    onExit: () -> Unit,
) {
    // Reprend le ShowViewModel de l'entrée PREFLIGHT si elle est dans la pile (même écoute, même
    // rendu, pas de second collecteur) ; sinon crée le sien comme avant.
    val preflight = remember(nav, entry) {
        runCatching { nav.getBackStackEntry(Routes.PREFLIGHT) }.getOrNull()
    }
    val vm = if (preflight != null) entryShowVm(deps, preflight) else showVm(deps)
    val ui by vm.ui.collectAsStateWithLifecycle()
    val view = LocalView.current
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) }
    DisposableEffect(view) {
        view.keepScreenOn = true
        val window = (view.context as? ComponentActivity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            view.keepScreenOn = false
            ctl?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    ShowScreen(
        ui,
        qr = { pairing -> runCatching { BarcodeEncoder().encodeBitmap(pairing.toQrPayload(), BarcodeFormat.QR_CODE, 512, 512) }.getOrNull() },
        onReset = vm::reset, onRetry = vm::retry, onExit = onExit,
        onManualTest = onManualTest,
        player = { file -> VlcLikePlayer(android.net.Uri.fromFile(file), file.nameWithoutExtension, onBack = vm::reset, onFirstPlay = vm::onPlaying) },
    )
}

@Composable
private fun EmitterRoute(deps: MagicDeps, dim: Boolean, onSettings: () -> Unit, onSolo: (() -> Unit)? = null) {
    val vm: EmitterViewModel = viewModel(
        viewModelStoreOwner = LocalActivity.current as ComponentActivity,
        factory = viewModelFactory { initializer { EmitterViewModel(deps) } },
    )
    val ui by vm.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) vm.onStop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.onStop()
        }
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(vm::connectQr) }
    LaunchedEffect(ui.receiver) { if (ui.receiver == ReceiverStatus.Ready) vibrate(ctx) }
    if (!ui.connected) {
        EmitterConnectScreen(
            ui,
            onScan = {
                scan.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("QR du récepteur")
                        .setBeepEnabled(false).setOrientationLocked(false),
                )
            },
            onCode = vm::connectCode, onSettings = onSettings, onSolo = onSolo,
        )
    } else {
        EmitterInputScreen(
            ui, onSlot = vm::selectSlot, onCard = vm::pickCard, onText = vm::setText, onNumber = vm::setNumber,
            onSend = vm::send, onReplay = vm::replay, onReset = vm::reset, onSettings = onSettings, dim = dim,
            onCancelAutoSend = vm::cancelAutoSend,
        )
    }
}

@Suppress("DEPRECATION")
private fun vibrate(ctx: Context) {
    val v = ctx.getSystemService(Vibrator::class.java) ?: return
    runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 80, 80), -1)) }
}
