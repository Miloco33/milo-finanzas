package ar.milo.finanzas

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.milo.finanzas.automation.*
import ar.milo.finanzas.privacy.LocalHideAmounts
import ar.milo.finanzas.privacy.REAUTHORIZATION_REQUIRED
import ar.milo.finanzas.privacy.displayArs
import ar.milo.finanzas.privacy.privateArs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class DetectionPage(val label: String) {
    APPS("Aplicaciones"), REVIEW("Revisión"), SIMULATOR("Simulador")
}

@Composable
internal fun AutomationScreen(model: MiloViewModel, accounts: List<Account>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val apps by model.installedApps.collectAsStateWithLifecycle()
    val bindings by model.bindings.collectAsStateWithLifecycle(emptyList())
    val pending by model.pendingDetections.collectAsStateWithLifecycle(emptyList())
    val last by model.lastDetection.collectAsStateWithLifecycle(null)
    val connected by NotificationAccess.connected.collectAsStateWithLifecycle()
    val accessError by NotificationAccessErrors.occurred.collectAsStateWithLifecycle()
    var granted by remember { mutableStateOf(NotificationAccess.granted(context)) }
    var settingsUnavailable by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(DetectionPage.APPS) }
    var query by rememberSaveable { mutableStateOf("") }
    var showOthers by rememberSaveable { mutableStateOf(false) }
    var selectedPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var unlinkPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewId by rememberSaveable { mutableStateOf<String?>(null) }
    var discardId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCatalog by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(context) {
        granted = NotificationAccess.granted(context)
        model.refreshInstalledApps()
        onPauseOrDispose {}
    }

    val bindingsByPackage = remember(bindings) { bindings.associateBy { it.packageName } }
    val knownApps = remember(apps, bindings) {
        val installedPackages = apps.map { it.packageName }.toSet()
        apps + bindings.filterNot { it.packageName in installedPackages }
            .map { InstalledApp(it.packageName, it.label, ProviderCatalog.profiles.find { p -> p.key == it.profile }) }
    }
    val visibleApps = remember(knownApps, bindingsByPackage, query, showOthers) {
        val match = normalized(query)
        knownApps.filter {
            (showOthers || match.isNotEmpty() || it.profile != null || it.packageName in bindingsByPackage) &&
                (normalized(it.label).contains(match) || it.packageName.contains(match, ignoreCase = true))
        }.sortedWith(compareBy<InstalledApp> { it.packageName !in bindingsByPackage }
            .thenBy { it.profile == null }.thenBy { normalized(it.label) })
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Detección financiera", style = MaterialTheme.typography.headlineMedium)
            Card(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(when {
                        !granted -> "Acceso a notificaciones desactivado"
                        connected -> "Servicio conectado"
                        else -> "Acceso concedido · esperando conexión"
                    }, style = MaterialTheme.typography.titleMedium)
                    val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", argentina)
                    Text(last?.let {
                        val detected = Instant.ofEpochMilli(it.detectedAt).atZone(ZoneId.systemDefault()).format(fmt)
                        "Última detección · $detected · ${it.appLabel} · ${it.status.label}"
                    } ?: "Última detección · sin registros", style = MaterialTheme.typography.bodySmall)
                    Text("MILO solo analiza notificaciones nuevas de las apps que vinculás.",
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        try {
                            context.startActivity(NotificationAccess.settingsIntent(context))
                            settingsUnavailable = false
                        } catch (_: ActivityNotFoundException) {
                            settingsUnavailable = true
                        } catch (_: SecurityException) {
                            settingsUnavailable = true
                        }
                    }) { Text(if (granted) "Administrar acceso" else "Abrir ajustes de acceso") }
                    if (settingsUnavailable) Text("Los ajustes de acceso no están disponibles en este dispositivo.")
                    if (accessError) Text("El servicio omitió una entrega o no pudo procesarla.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            SectionTabs(DetectionPage.entries, page, {
                if (it == DetectionPage.REVIEW && pending.isNotEmpty()) "Revisión (${pending.size})" else it.label
            }) { page = it }
        }
        when (page) {
            DetectionPage.APPS -> {
                item {
                    OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth(),
                        label = { Text("Buscar por nombre o paquete") }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = showOthers, onCheckedChange = { showOthers = it })
                        Text("Mostrar otras apps instaladas", Modifier.weight(1f))
                    }
                    TextButton(onClick = { showCatalog = true }) { Text("Ver catálogo experimental") }
                    if (accounts.isEmpty()) Text("Creá una cuenta en Cuentas para vincular una app.")
                    if (visibleApps.isEmpty()) Text("No hay aplicaciones visibles que coincidan.")
                }
                items(visibleApps, key = { it.packageName }) { application ->
                    val binding = bindingsByPackage[application.packageName]
                    val account = accounts.firstOrNull { it.id == binding?.accountId }
                    AppRow(application, binding, account, apps.any { it.packageName == application.packageName },
                        accounts.isNotEmpty(), { selectedPackage = application.packageName },
                        { unlinkPackage = application.packageName })
                }
            }
            DetectionPage.REVIEW -> {
                if (pending.isEmpty()) item { Text("No hay detecciones pendientes.") }
                items(pending, key = { it.fingerprint }) { detection ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(detection.signal?.label ?: "Movimiento ambiguo",
                                style = MaterialTheme.typography.titleMedium)
                            val account = accounts.firstOrNull { it.id == detection.accountId }?.name ?: "Cuenta no disponible"
                            Text("${detection.appLabel} · $account · ${LocalDate.ofEpochDay(detection.day).format(dateFormat)}")
                            detection.cents?.let { Text(displayArs(it)) }
                            Text(detection.reason, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(enabled = accounts.isNotEmpty(), onClick = { reviewId = detection.fingerprint }) {
                                    Text("Revisar y confirmar")
                                }
                                TextButton(onClick = { discardId = detection.fingerprint }) { Text("Descartar") }
                            }
                        }
                    }
                }
            }
            DetectionPage.SIMULATOR -> item { Simulator(bindings) }
        }
    }

    selectedPackage?.let { packageName ->
        apps.firstOrNull { it.packageName == packageName }?.let { application ->
            BindingEditor(application, bindingsByPackage[packageName], accounts, { selectedPackage = null }) { id, profile, rules ->
                model.bind(application, id, profile, rules) { selectedPackage = null }
            }
        }
    }
    unlinkPackage?.let { packageName ->
        ConfirmAutomation("¿Desvincular esta aplicación?", "Desvincular", { unlinkPackage = null }) {
            model.unbind(packageName)
            unlinkPackage = null
        }
    }
    reviewId?.let { id ->
        pending.firstOrNull { it.fingerprint == id }?.let { detection ->
            DetectionEditor(detection, accounts, { reviewId = null }) { account, day, kind, cents, description, category, other ->
                model.confirmDetection(detection, account, day, kind, cents, description, category, other) { reviewId = null }
            }
        }
    }
    discardId?.let { id ->
        ConfirmAutomation("¿Descartar esta detección?", "Descartar", { discardId = null }) {
            pending.firstOrNull { it.fingerprint == id }?.let(model::discardDetection)
            discardId = null
        }
    }
    if (showCatalog) AlertDialog(
        onDismissRequest = { showCatalog = false },
        title = { Text("Catálogo experimental") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Perfiles sin formatos bancarios verificados. Usan frases genéricas y reglas locales.")
                Text(ProviderCatalog.profiles.joinToString(" · ") { it.label })
            }
        },
        confirmButton = { TextButton(onClick = { showCatalog = false }) { Text("Cerrar") } }
    )
}

@Composable
private fun AppRow(application: InstalledApp, binding: FinancialBinding?, account: Account?, installed: Boolean,
    canBind: Boolean, edit: () -> Unit, unlink: () -> Unit
) {
    val context = LocalContext.current
    val icon by produceState<Bitmap?>(null, application.packageName, installed) {
        value = if (installed) withContext(Dispatchers.IO) { appIcon(context, application.packageName) } else null
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Image(it.asImageBitmap(), null, Modifier.size(38.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(application.label, style = MaterialTheme.typography.titleMedium)
                    Text(application.packageName, style = MaterialTheme.typography.bodySmall)
                    val descriptor = if (binding == null) application.profile?.let { "Perfil experimental" } ?: "Genérico"
                        else if (binding.profile == null) "Genérico" else "Perfil experimental"
                    Text(listOfNotNull(descriptor, account?.name, "No instalada".takeUnless { installed },
                        "Requiere autorización".takeIf { binding?.authorizedAt == REAUTHORIZATION_REQUIRED }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (installed) TextButton(onClick = edit, enabled = canBind) {
                    Text(if (binding == null) "Vincular" else "Cuenta y reglas")
                }
                if (binding != null) TextButton(onClick = unlink) { Text("Desvincular") }
            }
        }
    }
}

@Composable
private fun BindingEditor(application: InstalledApp, binding: FinancialBinding?, accounts: List<Account>,
    close: () -> Unit, save: (Long, String?, RecognitionRules) -> Unit
) {
    var accountId by rememberSaveable { mutableStateOf(binding?.accountId) }
    var profile by rememberSaveable { mutableStateOf(if (binding == null) application.profile?.key else binding.profile) }
    var payments by rememberSaveable { mutableStateOf(binding?.rules?.payments.orEmpty()) }
    var income by rememberSaveable { mutableStateOf(binding?.rules?.income.orEmpty()) }
    var outgoing by rememberSaveable { mutableStateOf(binding?.rules?.outgoing.orEmpty()) }
    var incoming by rememberSaveable { mutableStateOf(binding?.rules?.incoming.orEmpty()) }
    var recharge by rememberSaveable { mutableStateOf(binding?.rules?.recharge.orEmpty()) }
    var salary by rememberSaveable { mutableStateOf(binding?.rules?.salary.orEmpty()) }
    val account = accounts.firstOrNull { it.id == accountId }
    val profiles = listOf(null) + ProviderCatalog.profiles
    Editor(application.label, close, account != null, {
        account?.let { save(it.id, profile, RecognitionRules(payments, income, outgoing, incoming, recharge, salary)) }
    }) {
        Text("Al guardar, autorizás el análisis local de las futuras notificaciones de ${application.packageName}.")
        Choice("Cuenta", account?.name ?: "Elegir", accounts, { it.name }) { accountId = it.id }
        Choice("Analizador", profiles.firstOrNull { it?.key == profile }?.label ?: "Genérico",
            profiles, { it?.let { p -> "${p.label} · experimental" } ?: "Genérico" }) { profile = it?.key }
        Text("Frases opcionales · una por línea, mínimo cuatro caracteres. Las coincidencias por reglas van a revisión.",
            style = MaterialTheme.typography.bodySmall)
        RuleField("Pagos", payments) { payments = it }
        RuleField("Ingresos", income) { income = it }
        RuleField("Transferencias enviadas", outgoing) { outgoing = it }
        RuleField("Transferencias recibidas", incoming) { incoming = it }
        RuleField("Recargas", recharge) { recharge = it }
        RuleField("Sueldo", salary) { salary = it }
    }
}

@Composable
private fun RuleField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(400)) }, Modifier.fillMaxWidth(), label = { Text(label) }, maxLines = 3)
}

@Composable
private fun DetectionEditor(detection: FinancialDetection, accounts: List<Account>, close: () -> Unit,
    save: (Long, Long, Kind, Long, String, String, Long?) -> Unit
) {
    var accountId by rememberSaveable { mutableLongStateOf(detection.accountId) }
    var kind by rememberSaveable { mutableStateOf(detection.signal?.ledgerKind()) }
    var date by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(detection.day).format(dateFormat)) }
    var amount by rememberSaveable { mutableStateOf(detection.cents?.let(::centsInput).orEmpty()) }
    var description by rememberSaveable { mutableStateOf(detection.signal?.label.orEmpty()) }
    var category by rememberSaveable { mutableStateOf("") }
    var otherId by rememberSaveable { mutableStateOf<Long?>(null) }
    val account = accounts.firstOrNull { it.id == accountId }
    val other = accounts.firstOrNull { it.id == otherId && it.id != accountId }
    val day = runCatching { LocalDate.parse(date, dateFormat).toEpochDay() }.getOrNull()
    val cents = parseCents(amount)?.takeIf { it > 0 }
    val selectedKind = kind
    Editor("Confirmar detección", close, account != null && day != null && cents != null && selectedKind != null, {
        if (account != null && day != null && cents != null && selectedKind != null) {
            save(account.id, day, selectedKind, cents, description.trim(), category.trim(), other?.id)
        }
    }) {
        Choice("Cuenta de la detección", account?.name ?: "Elegir", accounts, { it.name }) {
            accountId = it.id
            if (otherId == it.id) otherId = null
        }
        Choice("Tipo", kind?.label ?: "Elegir", Kind.manual, { it.label }) {
            kind = it
            if (it == Kind.SALARY) otherId = null
        }
        if (kind != Kind.SALARY && accounts.any { it.id != accountId }) {
            Choice("Otra cuenta propia", other?.name ?: "Ninguna",
                listOf(null) + accounts.filter { it.id != accountId }, { it?.name ?: "Ninguna" }) { otherId = it?.id }
            if (other != null) Text("Se registrarán dos movimientos vinculados. Gasto indica salida de la cuenta de detección.",
                style = MaterialTheme.typography.bodySmall)
        }
        Field("Importe en ARS", amount, { amount = it }, amount.isNotBlank() && cents == null, "Ej. 1.250,50")
        Field("Fecha", date, { date = it }, day == null, "DD/MM/AAAA")
        Field("Descripción", description, { description = it })
        Field("Categoría", category, { category = it })
    }
}

@Composable
private fun Simulator(bindings: List<FinancialBinding>) {
    val hidden = LocalHideAmounts.current
    var packageName by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    val binding = bindings.firstOrNull { it.packageName == packageName }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Probá frases ficticias y tus reglas. La simulación no solicita acceso ni escribe en tus cuentas.")
        Choice("Reglas", binding?.label ?: "Genéricas", listOf(null) + bindings,
            { it?.label ?: "Genéricas" }) { packageName = it?.packageName; result = "" }
        Field("Título ficticio", title, { title = it; result = "" })
        RuleField("Texto ficticio", body) { body = it; result = "" }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = {
                title = "Pago realizado"
                body = "ARS 1.250,50\nReferencia: ejemplo-001"
                result = ""
            }) { Text("Cargar ejemplo") }
            Button(enabled = title.isNotBlank() || body.isNotBlank(), onClick = {
                val parser = ProviderCatalog.parser(binding?.profile, binding?.rules ?: RecognitionRules())
                result = when (val parsed = parser.parse(AuthorizedFinancialMessage(
                    binding?.packageName ?: "milo.simulador", title, body, Instant.now()
                ))) {
                    ParseResult.Ignored -> "Ignorada"
                    is ParseResult.Recognized -> {
                        val candidate = parsed.candidate
                        val next = if (candidate.signal == FinancialSignal.PAYMENT || candidate.signal == FinancialSignal.CREDIT)
                            "Candidata a registro automático" else "Requiere conciliación o revisión"
                        "${candidate.signal.label} · ${privateArs(candidate.cents, hidden)}\n$next"
                    }
                    is ParseResult.Review -> listOfNotNull("Para revisar", parsed.candidate?.let {
                        "${it.signal.label} · ${privateArs(it.cents, hidden)}"
                    }, parsed.reason).joinToString("\n")
                }
            }) { Text("Simular") }
        }
        if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ConfirmAutomation(title: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) },
        confirmButton = { TextButton(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}
