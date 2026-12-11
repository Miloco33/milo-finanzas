package ar.milo.finanzas

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ar.milo.finanzas.planning.*
import ar.milo.finanzas.privacy.displayArs
import java.time.LocalDate

private enum class PlanPage(val label: String) { DUES("Obligaciones"), BUDGETS("Presupuestos"), GOALS("Ahorro") }
private enum class PlanEdit {
    PAYDAY, SCHEDULE, OBLIGATION, DELETE_DUE, DELETE_SCHEDULE, BUDGET, CATEGORY, RULE, GOAL, LINK, PAY, UNLINK, ALERTS
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanningScreen(model: MiloViewModel, ledger: LedgerState, plan: PlanningState, today: LocalDate,
    modifier: Modifier = Modifier, close: () -> Unit
) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(PlanPage.DUES) }
    var edit by rememberSaveable { mutableStateOf<PlanEdit?>(null) }
    var id by rememberSaveable { mutableLongStateOf(0) }
    var showSchedules by rememberSaveable { mutableStateOf(false) }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    var statusFilter by rememberSaveable { mutableStateOf<ObligationStatus?>(null) }
    var notificationPermission by remember { mutableStateOf(PlanAlertScheduler.hasPermission(context)) }
    val requestAlerts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationPermission = granted
        if (granted) model.editPlan({ setAlerts(true) })
    }
    LifecycleResumeEffect(context) {
        notificationPermission = PlanAlertScheduler.hasPermission(context)
        onPauseOrDispose {}
    }

    val todayDay = today.toEpochDay()
    val entriesById = remember(ledger.entries) { ledger.entries.associateBy { it.id } }
    val linkedIds = remember(plan.obligations) { plan.obligations.mapNotNull { it.paymentEntryId }.toSet() }
    val obligations = remember(plan.obligations, entriesById, statusFilter, todayDay) {
        plan.obligations.map { item ->
            val paid = (item.paymentEntryId?.let { entriesById[it]?.day } ?: Long.MAX_VALUE) <= todayDay
            item to obligationStatus(item.dueDay, paid, todayDay)
        }.filter { (_, status) -> statusFilter?.let { status == it } ?: (status != ObligationStatus.PAID) }
    }

    fun open(editor: PlanEdit, entityId: Long = 0) { id = entityId; edit = editor }
    fun dismiss() { edit = null }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = close, contentPadding = PaddingValues(0.dp)) { Text("‹ Resumen") }
            Text("Planificación", style = MaterialTheme.typography.headlineLarge)
            val payDate = nextPayFor(plan, today)?.format(dateFormat) ?: "Configurar"
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { open(PlanEdit.PAYDAY) }) { Text("Próximo cobro · $payDate") }
                TextButton(onClick = { open(PlanEdit.ALERTS) }) { Text("Alertas") }
            }
            PlanTabs(page) { page = it }
        }
        when (page) {
            PlanPage.DUES -> {
                item {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Vencimientos", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { open(PlanEdit.SCHEDULE) }, enabled = ledger.accounts.isNotEmpty()) {
                            Text("Nuevo recurrente")
                        }
                    }
                    if (ledger.accounts.isEmpty()) Text("Agregá una cuenta para programar gastos.")
                    TextButton(onClick = { showSchedules = !showSchedules }) {
                        Text(if (showSchedules) "Ocultar programación" else "Ver programación")
                    }
                }
                if (showSchedules) {
                    items(plan.schedules, key = { "schedule-${it.id}" }) { schedule ->
                        val ended = schedule.endsBeforeDay?.let { it <= todayDay } == true
                        val status = when {
                            ended -> "Finalizado"
                            !schedule.active -> "Pausado"
                            else -> "Activo"
                        }
                        val menu = buildList {
                            add("Editar" to { open(PlanEdit.SCHEDULE, schedule.id) })
                            if (!ended) add((if (schedule.active) "Pausar" else "Reactivar") to {
                                model.editPlan({ setScheduleActive(schedule.id, !schedule.active, today) })
                            })
                            add("Eliminar" to { open(PlanEdit.DELETE_SCHEDULE, schedule.id) })
                        }
                        PlanCard(schedule.name, "${displayArs(schedule.cents)} · ${schedule.frequency.label} · $status",
                            menu = menu) {}
                    }
                }
                item {
                    Choice("Estado", statusFilter?.label ?: "Por pagar",
                        listOf(null) + ObligationStatus.entries, { it?.label ?: "Por pagar" }) { statusFilter = it }
                }
                if (obligations.isEmpty()) item { Text("No hay obligaciones en esta vista.") }
                items(obligations, key = { "obligation-${it.first.id}" }) { (obligation, status) ->
                    val account = ledger.accounts.firstOrNull { it.id == obligation.accountId }?.name.orEmpty()
                    PlanCard(obligation.name,
                        "${status.label} · ${LocalDate.ofEpochDay(obligation.dueDay).format(dateFormat)} · ${displayArs(obligation.cents)} · $account",
                        menuLabel = "Opciones de vencimiento: ${obligation.name}",
                        menu = listOf("Editar" to { open(PlanEdit.OBLIGATION, obligation.id) },
                            "Eliminar" to { open(PlanEdit.DELETE_DUE, obligation.id) })) {
                        if (obligation.paymentEntryId == null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { open(PlanEdit.LINK, obligation.id) },
                                    contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Vincular gasto") }
                                TextButton(onClick = { open(PlanEdit.PAY, obligation.id) },
                                    contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Registrar pago") }
                            }
                        } else {
                            if (status != ObligationStatus.PAID) Text("Pago fechado a futuro.",
                                style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { open(PlanEdit.UNLINK, obligation.id) }) { Text("Desvincular pago") }
                        }
                    }
                }
            }
            PlanPage.BUDGETS -> {
                item {
                    MonthPicker(ledger.month, model::select)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { open(PlanEdit.BUDGET, -1) }) { Text("Nuevo presupuesto") }
                        TextButton(onClick = { showCategories = !showCategories }) {
                            Text(if (showCategories) "Ocultar categorías" else "Categorías y reglas")
                        }
                    }
                }
                if (showCategories) {
                    item {
                        Text("Categorías", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { open(PlanEdit.CATEGORY) }) { Text("Nueva categoría") }
                    }
                    items(plan.categories, key = { "category-${it.id}" }) { category ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(36.dp).background(Color(category.color), CircleShape),
                                    contentAlignment = Alignment.Center) { Text(category.icon, color = Color.White) }
                                Text(category.name, Modifier.weight(1f))
                                TextButton(onClick = { open(PlanEdit.CATEGORY, category.id) }) { Text("Editar") }
                            }
                        }
                    }
                    item {
                        Text("Clasificación de gastos", style = MaterialTheme.typography.titleMedium)
                        Text("Se usa la primera regla coincidente cuando el gasto no tiene categoría.")
                        TextButton(enabled = plan.categories.isNotEmpty(), onClick = { open(PlanEdit.RULE) }) {
                            Text("Nueva regla")
                        }
                    }
                    items(plan.rules, key = { "rule-${it.id}" }) { rule ->
                        val category = plan.categories.firstOrNull { it.id == rule.categoryId }
                        PlanCard(rule.phrase, category?.name.orEmpty()) {
                            TextButton(onClick = { open(PlanEdit.RULE, rule.id) }) { Text("Editar") }
                            TextButton(onClick = { model.editPlan({ dao.deleteRule(rule) }) }) { Text("Eliminar regla") }
                        }
                    }
                }
                val usage = budgetUsage(ledger.month, today, ledger.entries, plan)
                if (usage.isEmpty()) item { Text("No hay presupuestos para este mes.") }
                items(usage, key = { "budget-${it.budget.categoryId}" }) { budget ->
                    val name = plan.categories.firstOrNull { it.id == budget.budget.categoryId }?.name ?: "Presupuesto general"
                    PlanCard(name, "${displayArs(budget.spent)} de ${displayArs(budget.budget.limitCents)}") {
                        Progress(budget.spent, budget.budget.limitCents)
                        TextButton(onClick = { open(PlanEdit.BUDGET, budget.budget.categoryId) }) { Text("Editar") }
                    }
                }
            }
            PlanPage.GOALS -> {
                item {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Objetivos de ahorro", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { open(PlanEdit.GOAL) }) { Text("Nuevo objetivo") }
                    }
                    if (plan.goals.isEmpty()) Text("Podés registrar una meta y reservar parte de tu saldo para alcanzarla.")
                }
                items(plan.goals, key = { "goal-${it.id}" }) { goal ->
                    PlanCard(goal.name, "${displayArs(goal.reservedCents)} de ${displayArs(goal.targetCents)}") {
                        Progress(goal.reservedCents, goal.targetCents)
                        if (goal.reserveInProjection) Text("Reserva incluida en la proyección")
                        TextButton(onClick = { open(PlanEdit.GOAL, goal.id) }) { Text("Editar") }
                    }
                }
            }
        }
    }

    when (edit) {
        PlanEdit.PAYDAY -> PayDayEditor(plan.preferences.nextPayDay, today, ::dismiss, {
            model.editPlan({ setPayDay(it, today) }, ::dismiss)
        }, { model.editPlan({ setPayDay(null, today) }, ::dismiss) })
        PlanEdit.ALERTS -> AlertDialog(onDismissRequest = ::dismiss, title = { Text("Alertas locales") },
            text = {
                Column {
                    Text("Avisos de vencimientos y presupuestos al 80 % y al 100 %.")
                    if (plan.preferences.alertsEnabled && !notificationPermission) Text("Android tiene las notificaciones desactivadas.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (plan.preferences.alertsEnabled) model.editPlan({ setAlerts(false) }, ::dismiss)
                    else if (notificationPermission) model.editPlan({ setAlerts(true) }, ::dismiss)
                    else if (Build.VERSION.SDK_INT >= 33) requestAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text(if (plan.preferences.alertsEnabled) "Desactivar" else "Activar") }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (plan.preferences.alertsEnabled && !notificationPermission) {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    } else dismiss()
                }) { Text(if (plan.preferences.alertsEnabled && !notificationPermission) "Ajustes de Android" else "Cerrar") }
            })
        PlanEdit.SCHEDULE -> ScheduleEditor(plan.schedules.firstOrNull { it.id == id }, ledger.accounts, today, ::dismiss) {
            model.editPlan({ saveSchedule(it, today) }, ::dismiss)
        }
        PlanEdit.OBLIGATION -> plan.obligations.firstOrNull { it.id == id }?.let { item ->
            ObligationEditor(item, ledger.accounts, ::dismiss) { name, cents, day, accountId ->
                model.editPlan({ editObligation(item.id, name, cents, day, accountId) }, ::dismiss)
            }
        }
        PlanEdit.DELETE_DUE -> plan.obligations.firstOrNull { it.id == id }?.let { item ->
            val recurring = plan.schedules.any { it.id == item.scheduleId && it.frequency != Frequency.ONCE }
            if (recurring) RemovalDialog(::dismiss) { scope ->
                model.editPlan({ removeObligation(item.id, scope) }, ::dismiss)
            } else PlanConfirm("¿Eliminar este vencimiento?",
                "Los movimientos financieros registrados se conservarán.", "Eliminar", ::dismiss) {
                model.editPlan({ removeObligation(item.id, ObligationRemoval.THIS) }, ::dismiss)
            }
        }
        PlanEdit.DELETE_SCHEDULE -> PlanConfirm("¿Eliminar toda la programación?",
            "Se quitarán los vencimientos sin pago. Se conservarán los pagos vinculados y los movimientos.",
            "Eliminar", ::dismiss) { model.editPlan({ removeSchedule(id) }, ::dismiss) }
        PlanEdit.CATEGORY -> CategoryEditor(plan.categories.firstOrNull { it.id == id }, plan.categories, ::dismiss) {
            model.editPlan({ dao.saveCategory(it) }, ::dismiss)
        }
        PlanEdit.BUDGET -> {
            val budget = plan.budgets.firstOrNull { it.month == ledger.month.toString() && it.categoryId == id }
            BudgetEditor(budget, ledger.month, plan.categories, ::dismiss,
                { model.editPlan({ dao.saveBudget(it) }, ::dismiss) },
                { budget?.let { model.editPlan({ dao.deleteBudget(it) }, ::dismiss) } })
        }
        PlanEdit.RULE -> RuleEditor(plan.rules.firstOrNull { it.id == id }, plan.categories, ::dismiss) {
            model.editPlan({ dao.saveRule(it) }, ::dismiss)
        }
        PlanEdit.GOAL -> {
            val goal = plan.goals.firstOrNull { it.id == id }
            GoalEditor(goal, ::dismiss, { model.editPlan({ dao.saveGoal(it) }, ::dismiss) },
                { goal?.let { model.editPlan({ dao.deleteGoal(it) }, ::dismiss) } })
        }
        PlanEdit.LINK -> plan.obligations.firstOrNull { it.id == id }?.let { obligation ->
            val candidates = ledger.entries.filter { it.id !in linkedIds && PlanningRepository.canPay(obligation, it) }
            LinkEditor(candidates, ::dismiss) { model.editPlan({ linkPayment(obligation.id, it) }, ::dismiss) }
        }
        PlanEdit.PAY -> PlanConfirm("¿Registrar este pago hoy?", "Se agrega un gasto en la cuenta de la obligación.",
            "Registrar pago", ::dismiss) { model.editPlan({ recordPayment(id, today) }, ::dismiss) }
        PlanEdit.UNLINK -> PlanConfirm("¿Desvincular este pago?", "El gasto seguirá en Movimientos.",
            "Desvincular", ::dismiss) { model.editPlan({ unlinkPayment(id) }, ::dismiss) }
        null -> Unit
    }
}

@Composable
private fun PlanCard(title: String, subtitle: String, menuLabel: String = "Opciones de programación: $title",
    menu: List<Pair<String, () -> Unit>> = emptyList(), actions: @Composable ColumnScope.() -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                if (menu.isNotEmpty()) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { expanded = true },
                            modifier = Modifier.semantics { contentDescription = menuLabel }) {
                            Icon(Icons.Default.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            menu.forEach { (label, action) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; action() })
                            }
                        }
                    }
                }
            }
            actions()
        }
    }
}

@Composable
private fun PlanTabs(page: PlanPage, select: (PlanPage) -> Unit) {
    SectionTabs(PlanPage.entries, page, { it.label }, select)
}

@Composable
private fun RemovalDialog(close: () -> Unit, confirm: (ObligationRemoval) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(ObligationRemoval.THIS) }
    AlertDialog(onDismissRequest = close, title = { Text("¿Qué querés eliminar?") },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                ObligationRemoval.entries.forEach { option ->
                    Row(Modifier.fillMaxWidth().selectable(selected == option, role = Role.RadioButton,
                        onClick = { selected = option }).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RadioButton(selected == option, onClick = null)
                        Text(option.label, Modifier.weight(1f))
                    }
                }
                Text("Los movimientos registrados se conservan. Al eliminar una serie, también se conserva su historial de pagos.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { confirm(selected) }) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

@Composable
internal fun <T> SectionTabs(tabs: List<T>, current: T, title: (T) -> String, select: (T) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val scheme = MaterialTheme.colorScheme
        val stack = maxWidth < 268.dp * LocalDensity.current.fontScale
        val tabContent: @Composable (T, Modifier) -> Unit = { tab, modifier ->
            val selected = tab == current
            Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .background(if (selected) scheme.primaryContainer else scheme.surface)
                .selectable(selected, role = Role.Tab, onClick = { select(tab) }).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(title(tab), style = MaterialTheme.typography.labelMedium,
                    maxLines = if (stack) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tabs.forEach { tabContent(it, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                tabs.forEach { tabContent(it, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Progress(value: Long, total: Long) {
    val progress = (value.toDouble() / total.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PlanConfirm(title: String, text: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}
