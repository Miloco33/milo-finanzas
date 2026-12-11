package ar.milo.finanzas

import android.os.Bundle
import android.app.Activity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ar.milo.finanzas.planning.*
import ar.milo.finanzas.statistics.StatisticsScreen
import ar.milo.finanzas.privacy.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val ink = Color(0xFF122D26)
private val mint = Color(0xFFD8F4E3)
private val scheme = lightColorScheme(
    primary = Color(0xFF17624C), onPrimary = Color.White, primaryContainer = mint,
    onPrimaryContainer = ink, secondaryContainer = mint, onSecondaryContainer = ink,
    background = Color(0xFFF4F7F4), surface = Color(0xFFFCFEFB),
    onBackground = ink, onSurface = ink, surfaceVariant = Color(0xFFE5EDE7),
    onSurfaceVariant = Color(0xFF42574D), surfaceContainer = Color(0xFFEFF4EF),
    surfaceContainerHigh = Color(0xFFEAF0EA), surfaceContainerHighest = Color(0xFFE5EDE7),
    outline = Color(0xFF65786D), outlineVariant = Color(0xFFC5D4CB), error = Color(0xFFAE382F)
)

class MainActivity : ComponentActivity() {
    private val privacy by viewModels<PrivacyViewModel>()
    private lateinit var authentication: DeviceAuthentication
    private var resumed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val legacy = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) privacy.authenticated()
        }
        authentication = DeviceAuthentication(this, { legacy.launch(it) }, privacy::authenticated, privacy::showMessage)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(
            android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        val app = application as MiloApplication
        setContent {
            MaterialTheme(colorScheme = scheme) {
                val locked by privacy.locked.collectAsStateWithLifecycle()
                val settings by privacy.settings.collectAsStateWithLifecycle()
                val message by privacy.feedback.collectAsStateWithLifecycle()
                val backup by privacy.backup.collectAsStateWithLifecycle()
                val vault by app.vaultStatus.collectAsStateWithLifecycle()
                val blocked = locked || privacy.locked.value || (settings.lockEnabled && !resumed)
                val saveable = rememberSaveableStateHolder()
                val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
                    privacy.selectFile(it, BackupMode.EXPORT)
                }
                val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                    privacy.selectFile(it, BackupMode.RESTORE)
                }
                SideEffect { applyWindowPrivacy(settings, locked, backup != BackupUi.Idle) }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        blocked -> PrivacyGate("MILO está bloqueado",
                            message ?: "Autenticate con Android para ver tus datos.",
                            "Desbloquear", authentication::prompt)
                        vault == VaultStatus.FAILED -> PrivacyGate("Almacenamiento no disponible",
                            "No se pudo abrir la base cifrada.", "Reintentar", app::openVault)
                        vault == VaultStatus.OPENING -> PrivacyGate("Abriendo MILO FINANZAS",
                            "Preparando el almacenamiento protegido.")
                        else -> CompositionLocalProvider(LocalHideAmounts provides settings.hideAmounts) {
                            saveable.SaveableStateProvider("milo-interface") {
                                MiloScreen(privacy, authentication::available,
                                    { export.launch("milo-${LocalDate.now()}.milo") },
                                    { restore.launch(arrayOf("*/*")) })
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        privacy.onForeground()
        resumed = true
        applyWindowPrivacy(privacy.settings.value, privacy.locked.value, privacy.backup.value != BackupUi.Idle)
    }

    override fun onPause() {
        resumed = false
        if (!isChangingConfigurations) privacy.onBackground()
        applyWindowPrivacy(privacy.settings.value, privacy.locked.value, privacy.backup.value != BackupUi.Idle)
        super.onPause()
    }

    override fun onDestroy() {
        authentication.cancel()
        super.onDestroy()
    }

    private fun applyWindowPrivacy(settings: PrivacySettings, locked: Boolean, backup: Boolean) {
        val secure = settings.blockCaptures || locked || backup || (!resumed && settings.lockEnabled)
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
private fun PrivacyGate(title: String, message: String, action: String? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(message, textAlign = TextAlign.Center)
            if (action != null) Button(onClick = onAction) { Text(action) }
            else CircularProgressIndicator()
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Inicio", Icons.Default.Home), ENTRIES("Movimientos", Icons.AutoMirrored.Filled.List),
    ACCOUNTS("Cuentas", Icons.Default.AccountBox), AUTOMATION("Detección", Icons.Default.Notifications)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MiloScreen(privacy: PrivacyViewModel, authAvailable: () -> Boolean,
    chooseExport: () -> Unit, chooseRestore: () -> Unit, model: MiloViewModel = viewModel()
) {
    val state by model.state.collectAsStateWithLifecycle()
    val plan by model.plan.collectAsStateWithLifecycle()
    val today by model.today.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var planningOpen by rememberSaveable { mutableStateOf(false) }
    var statisticsOpen by rememberSaveable { mutableStateOf(false) }
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var entryForm by rememberSaveable { mutableStateOf<Long?>(null) }
    var accountForm by rememberSaveable { mutableStateOf<Long?>(null) }
    var institutionForm by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val snackbar = remember { SnackbarHostState() }
    var exportSnapshot by remember { mutableStateOf<LedgerState?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        exportSnapshot?.let { if (uri != null) model.export(uri, it) }
        exportSnapshot = null
    }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.refreshPlan()
            while (true) {
                delay(60_000)
                if (LocalDate.now() != model.today.value) model.refreshPlan()
            }
        }
    }
    BackHandler(planningOpen || statisticsOpen || privacyOpen) {
        if (privacyOpen) privacy.cancelBackup()
        privacyOpen = false
        planningOpen = false
        statisticsOpen = false
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            BoxWithConstraints {
                val fontScale = LocalDensity.current.fontScale
                val compact = maxWidth < 370.dp * fontScale
                val showLabels = maxWidth >= 300.dp * fontScale
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(selected = tab == item, onClick = {
                            if (privacyOpen) privacy.cancelBackup()
                            tab = item; planningOpen = false; statisticsOpen = false; privacyOpen = false
                        },
                            icon = { Icon(item.icon, contentDescription = if (showLabels) null else item.label) },
                            label = if (showLabels) ({
                                if (compact) Text(item.label,
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                else Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }) else null)
                    }
                }
            }
        },
        floatingActionButton = {
            if (!planningOpen && !statisticsOpen && !privacyOpen &&
                (tab == Tab.HOME || tab == Tab.ENTRIES) && state.accounts.isNotEmpty()) {
                val compact = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale > 1.2f
                val openEntry = { entryForm = 0L }
                val actionLabel = Modifier.semantics { contentDescription = "Nuevo movimiento" }
                if (compact) {
                    FloatingActionButton(onClick = openEntry, modifier = actionLabel) {
                        Icon(Icons.Default.Add, contentDescription = null)
                    }
                } else {
                    ExtendedFloatingActionButton(onClick = openEntry, modifier = actionLabel,
                        text = { Text("Nuevo movimiento", Modifier.clearAndSetSemantics {}) },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) })
                }
            }
        }
    ) { inset ->
        if (privacyOpen) {
            PrivacyScreen(privacy, Modifier.padding(inset), authAvailable, chooseExport, chooseRestore) { privacyOpen = false }
        } else if (statisticsOpen) {
            StatisticsScreen(state, plan, today, Modifier.padding(inset)) { statisticsOpen = false }
        } else if (planningOpen) {
            PlanningScreen(model, state, plan, today, Modifier.padding(inset)) { planningOpen = false }
        } else if (tab == Tab.AUTOMATION) {
            AutomationScreen(model, state.accounts, Modifier.padding(inset))
        } else LazyColumn(
            Modifier.fillMaxSize().padding(inset),
            contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 94.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("MILO FINANZAS", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (tab == Tab.HOME) "Resumen" else tab.label,
                        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    if (tab == Tab.HOME) OutlinedButton(onClick = { planningOpen = true }) { Text("Planificar") }
                }
                if (tab == Tab.HOME) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { statisticsOpen = true }) { Text("Ver estadísticas") }
                    TextButton(onClick = { privacyOpen = true }) { Text("Privacidad") }
                }
            }
            if (tab != Tab.ACCOUNTS) {
                item { MonthPicker(state.month, model::select) }
                if (state.accounts.isEmpty()) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("Creá una cuenta para registrar tu primer movimiento.")
                                TextButton(onClick = { tab = Tab.ACCOUNTS; accountForm = 0L }) { Text("Crear cuenta") }
                            }
                        }
                    }
                }
            }
            when (tab) {
                Tab.HOME -> {
                    item { Summary(state, plan, today) }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Últimos movimientos", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { tab = Tab.ENTRIES }) { Text("Ver todos") }
                        }
                    }
                    if (state.monthEntries.isEmpty()) item { Text("Todavía no hay movimientos en este mes.") }
                    items(state.monthEntries.take(4), key = { it.id }) { entry ->
                        EntryCard(entry, state.accounts, onEdit = if (entry.transferGroup == null) {
                            { entryForm = entry.id }
                        } else null)
                    }
                }
                Tab.ENTRIES -> {
                    item {
                        OutlinedButton(enabled = state.monthEntries.isNotEmpty(), onClick = {
                            exportSnapshot = state
                            exporter.launch("milo-${state.month}.csv")
                        }) { Text("Exportar CSV del mes") }
                    }
                    if (state.monthEntries.isEmpty()) item { Text("Todavía no hay movimientos en este mes.") }
                    items(state.monthEntries, key = { it.id }) { entry ->
                        EntryCard(entry, state.accounts, onEdit = if (entry.transferGroup == null) {
                            { entryForm = entry.id }
                        } else null, onDelete = {
                            val title = if (entry.transferGroup == null) "¿Eliminar este movimiento?"
                                else "¿Eliminar ambos movimientos de esta transferencia?"
                            confirm = title to { model.delete(entry) }
                        })
                    }
                }
                Tab.ACCOUNTS -> {
                    item { SectionHeading("Mis cuentas", "Agregar cuenta") { accountForm = 0L } }
                    if (state.accounts.isEmpty()) item { Text("Agregá una cuenta bancaria, billetera o efectivo.") }
                    items(state.accounts, key = { "a-${it.id}" }) { account ->
                        val institution = state.institutions.firstOrNull { it.id == account.institutionId }
                        val balance = availableAt(listOf(account.openingCents),
                            state.entries.filter { it.accountId == account.id }.map(Entry::amount), LocalDate.now())
                        ManagementCard(account.name,
                            listOfNotNull(account.type.label, institution?.name, displayArs(balance)).joinToString(" · "),
                            { accountForm = account.id }, {
                                confirm = "¿Eliminar la cuenta ${account.name}?" to { model.delete(account) }
                            })
                    }
                    item { SectionHeading("Entidades", "Agregar entidad") { institutionForm = 0L } }
                    if (state.institutions.isEmpty()) item { Text("Podés registrar bancos y proveedores de billeteras.") }
                    items(state.institutions, key = { "i-${it.id}" }) { institution ->
                        ManagementCard(institution.name, null, { institutionForm = institution.id }, {
                            confirm = "¿Eliminar la entidad ${institution.name}?" to { model.delete(institution) }
                        })
                    }
                }
                Tab.AUTOMATION -> Unit
            }
        }
    }

    entryForm?.let { id ->
        val existing = state.entries.firstOrNull { it.id == id }
        if ((id == 0L || existing != null) && state.accounts.isNotEmpty()) {
            EntryEditor(existing, state.accounts, state.month, plan.categories, { entryForm = null }) {
                model.save(it) { entryForm = null }
            }
        }
    }
    accountForm?.let { id ->
        val existing = state.accounts.firstOrNull { it.id == id }
        if (id == 0L || existing != null) AccountEditor(existing, state.institutions, { accountForm = null }) {
            model.save(it)
            accountForm = null
        }
    }
    institutionForm?.let { id ->
        val existing = state.institutions.firstOrNull { it.id == id }
        if (id == 0L || existing != null) InstitutionEditor(existing, { institutionForm = null }) {
            model.save(it)
            institutionForm = null
        }
    }
    confirm?.let { (title, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) },
            confirmButton = { TextButton(onClick = { action(); confirm = null }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } })
    }
}

@Composable
internal fun MonthPicker(month: YearMonth, select: (YearMonth) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 340.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MonthArrow("Anterior", "‹", compact) { select(month.minusMonths(1)) }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", argentina))
                .replaceFirstChar { it.titlecase(argentina) }, style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            MonthArrow("Siguiente", "›", compact) { select(month.plusMonths(1)) }
        }
    }
}

@Composable
private fun MonthArrow(label: String, symbol: String, compact: Boolean, change: () -> Unit) {
    if (compact) {
        TextButton(onClick = change, modifier = Modifier.width(48.dp).semantics { contentDescription = label },
            contentPadding = PaddingValues(0.dp)) {
            Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        }
    } else {
        TextButton(onClick = change) { Text(if (symbol == "‹") "$symbol $label" else "$label $symbol") }
    }
}

@Composable
private fun Summary(state: LedgerState, plan: PlanningState, today: LocalDate) {
    val totals = remember(state.entries, state.month, today) {
        monthlyTotals(state.month, state.entries.asSequence().filter { it.day <= today.toEpochDay() }
            .map(Entry::amount).asIterable())
    }
    val forecast = remember(state.entries, state.accounts, plan.obligations, plan.goals, plan.preferences, today) {
        projectionFor(state, plan, today)
    }
    val pay = nextPayFor(plan, today)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().background(ink, RoundedCornerShape(24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Dinero libre proyectado", color = mint, style = MaterialTheme.typography.labelLarge)
            Text(displayArs(forecast.free), color = Color.White, style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold)
            Text(pay?.let { "Hasta el próximo cobro · ${it.format(dateFormat)}" } ?: "Hasta fin del mes actual",
                color = mint, style = MaterialTheme.typography.bodySmall)
            forecast.daily?.let {
                Text("${displayArs(it)} por día · ${forecast.daysUntilPay} días", color = Color.White,
                    style = MaterialTheme.typography.titleMedium)
            }
            if (forecast.savingsReserved > 0) Text("Ahorro reservado · ${displayArs(forecast.savingsReserved)}", color = mint)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric("Saldo acumulado hoy", forecast.balanceToday, Modifier.weight(1f))
            Metric("Obligaciones comprometidas", forecast.committed, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric("Ingresos", totals.totalIncome, Modifier.weight(1f))
            Metric("Gastos", totals.expenses, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric("Balance del mes", totals.balance, Modifier.weight(1f))
            Metric("Sueldo incluido", totals.salary, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Metric(label: String, amount: Long, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = scheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Text(displayArs(amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun EntryCard(entry: Entry, accounts: List<Account>, onEdit: (() -> Unit)?, onDelete: (() -> Unit)? = null) {
    val name = accounts.firstOrNull { it.id == entry.accountId }?.name.orEmpty()
    val date = LocalDate.ofEpochDay(entry.day).format(DateTimeFormatter.ofPattern("dd/MM", argentina))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = scheme.surface)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(entry.description.ifBlank { entry.kind.label }, fontWeight = FontWeight.SemiBold)
                    Text(listOf(date, name, entry.category.ifBlank { entry.kind.label }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                Text(displayArs(entry.amount().signedCents), color = if (entry.kind.outgoing) scheme.error else scheme.primary,
                    fontWeight = FontWeight.SemiBold)
            }
            Row(Modifier.align(Alignment.End)) {
                if (onEdit != null) TextButton(onClick = onEdit) { Text("Editar") }
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Eliminar") }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun ManagementCard(name: String, detail: String?, edit: () -> Unit, delete: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = scheme.surface)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(name, fontWeight = FontWeight.SemiBold)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = edit) { Text("Editar") }
                TextButton(onClick = delete) { Text("Eliminar") }
            }
        }
    }
}
