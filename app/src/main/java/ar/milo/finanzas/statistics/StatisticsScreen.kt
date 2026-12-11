package ar.milo.finanzas.statistics

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ar.milo.finanzas.Choice
import ar.milo.finanzas.LedgerState
import ar.milo.finanzas.MonthPicker
import ar.milo.finanzas.argentina
import ar.milo.finanzas.privacy.displayArs
import ar.milo.finanzas.dateFormat
import ar.milo.finanzas.planning.PlanningState
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class StatsSelection(val month: YearMonth, val yearly: Boolean, val filter: StatisticsFilter, val today: LocalDate)
private data class StatsContent(val selection: StatsSelection, val report: StatisticsReport)
private data class GlobalStats(val forecast: SalaryForecast, val categories: List<CategoryOption>)

@Composable
internal fun StatisticsScreen(ledger: LedgerState, plan: PlanningState, today: LocalDate,
    modifier: Modifier = Modifier, close: () -> Unit
) {
    var monthKey by rememberSaveable { mutableStateOf(ledger.month.toString()) }
    var yearly by rememberSaveable { mutableStateOf(false) }
    var institutionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var accountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var categoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val month = YearMonth.parse(monthKey)
    val selection = StatsSelection(month, yearly, StatisticsFilter(accountId, institutionId, categoryKey), today)
    val content by produceState<StatsContent?>(null, ledger.entries, ledger.accounts, plan.categories, selection) {
        value = withContext(Dispatchers.Default) {
            StatsContent(selection, statistics(ledger, plan, month, yearly, selection.filter, today))
        }
    }
    val global by produceState<GlobalStats?>(null, ledger.entries, ledger.accounts, plan, today) {
        value = withContext(Dispatchers.Default) {
            GlobalStats(salaryForecast(ledger, plan, today), StatisticsCategories(plan, ledger.entries).options)
        }
    }
    val ready = content?.takeIf { it.selection == selection }
    // Filter choices survive a change of period while the report is recalculated.
    val categories = global?.categories.orEmpty()
    val institutions = ledger.institutions
    val accounts = ledger.accounts.filter { institutionId == null || it.institutionId == institutionId }
    val account = accounts.firstOrNull { it.id == accountId }
    val institution = institutions.firstOrNull { it.id == institutionId }
    val category = categories.firstOrNull { it.key == categoryKey }
    val activeFilters = listOf(accountId, institutionId, categoryKey).count { it != null }

    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = close, contentPadding = PaddingValues(0.dp)) { Text("‹ Resumen") }
            Text("Estadísticas", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !yearly, onClick = { yearly = false }, label = { Text("Mes") })
                FilterChip(selected = yearly, onClick = { yearly = true }, label = { Text("Año") })
            }
            if (yearly) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { monthKey = month.minusYears(1).toString() }) { Text("‹ Anterior") }
                    Text(month.year.toString(), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { monthKey = month.plusYears(1).toString() }) { Text("Siguiente ›") }
                }
            } else {
                MonthPicker(month) { monthKey = it.toString() }
            }
            OutlinedButton(onClick = { filtersOpen = !filtersOpen }) {
                Text(if (activeFilters == 0) "Filtros" else "Filtros ($activeFilters)")
            }
            if (activeFilters > 0) Text(listOfNotNull(institution?.name, account?.name, category?.label)
                .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        }
        if (filtersOpen) item {
            StatsCard("Filtrar movimientos") {
                Choice("Entidad", institution?.name ?: "Todas", listOf(null) + institutions, { it?.name ?: "Todas" }) {
                    institutionId = it?.id
                    if (it != null && ledger.accounts.none { candidate ->
                        candidate.id == accountId && candidate.institutionId == it.id
                    }) accountId = null
                }
                Choice("Cuenta", account?.name ?: "Todas", listOf(null) + accounts, { it?.name ?: "Todas" }) {
                    accountId = it?.id
                }
                Choice("Categoría", category?.label ?: "Todas", listOf(null) + categories, { it?.label ?: "Todas" }) {
                    categoryKey = it?.key
                }
                if (activeFilters > 0) TextButton(onClick = {
                    institutionId = null; accountId = null; categoryKey = null
                }) { Text("Restablecer filtros") }
            }
        }
        if (ready == null) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        } else {
            val report = ready.report
            item { SummaryStats(report, yearly, today) }
            if (report.trend.isNotEmpty() && (report.flow.income > 0 || report.flow.expenses > 0)) item {
                StatsCard(if (yearly) "Ingresos y gastos por mes" else "Ingresos y gastos cada siete días") {
                    FlowChart(report.trend)
                }
            }
            if (report.balances.size >= 2) item {
                StatsCard("Evolución del saldo acumulado") {
                    if (categoryKey != null) Text("Saldo de las cuentas filtradas, con todas sus categorías.",
                        style = MaterialTheme.typography.bodySmall)
                    BalanceChart(report.balances)
                }
            }
            if (report.shares.isNotEmpty()) item { ExpenseBreakdown(report) }
            if (yearly) {
                item { Text("Historial mensual", style = MaterialTheme.typography.titleLarge) }
                items(report.months, key = { it.month.toString() }) { record ->
                    StatsCard(record.month.format(monthTitle)) {
                        if (record.coverage == null) Text("Sin datos para este mes.")
                        else {
                            Text("Ingresos ${displayArs(record.flow.income)} · Gastos ${displayArs(record.flow.expenses)}")
                            Text("Balance ${displayArs(record.flow.balance)}", style = MaterialTheme.typography.labelLarge)
                            if (!record.complete) Text("Período parcial", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                monthKey = record.month.toString()
                                yearly = false
                                scope.launch { listState.scrollToItem(0) }
                            }) {
                                Text("Ver mes")
                            }
                        }
                    }
                }
            } else item { ComparisonCard(report.comparison) }
            global?.let { observable ->
                item { ForecastCard(observable.forecast) }
                item {
                    ObservationsCard(observations(report, observable.forecast).filterNot {
                        categoryKey != null && it.kind == ObservationKind.CONCENTRATION
                    })
                }
            }
        }
    }
}

private val monthTitle = DateTimeFormatter.ofPattern("MMMM yyyy", argentina)

@Composable
private fun SummaryStats(report: StatisticsReport, yearly: Boolean, today: LocalDate) {
    StatsCard(if (yearly) "Resumen anual · registrado" else "Resumen mensual · registrado") {
        val band = report.coverage
        if (band == null) {
            Text("No hay datos para este período y filtro.")
        } else {
            Text("${band.start.format(dateFormat)} — ${band.end.format(dateFormat)}",
                style = MaterialTheme.typography.bodySmall)
            if (report.months.any { it.coverage != null && !it.complete }) {
                Text(if (band.end == today) "Incluye un mes parcial hasta hoy." else "Incluye el mes parcial del primer registro.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (report.flow.income == 0L && report.flow.expenses == 0L) {
                Text("No hay ingresos ni gastos registrados para este filtro.")
            } else {
                StatLine("Ingresos", displayArs(report.flow.income))
                StatLine("Gastos", displayArs(report.flow.expenses))
                StatLine("Balance", displayArs(report.flow.balance))
                StatLine("Tasa de ahorro estimada", report.flow.savingsRate?.let(::percent) ?: "Sin ingresos")
            }
            StatLine("Gasto diario promedio", report.averageDaily?.let { displayArs(it) } ?: "Sin datos")
            StatLine("Gasto mensual promedio", report.averageMonthly?.let { displayArs(it) } ?: "Sin meses completos")
            if (report.completeMonthCount > 0) Text("Promedio mensual sobre ${report.completeMonthCount} mes(es) completo(s).",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ExpenseBreakdown(report: StatisticsReport) {
    StatsCard("Distribución de gastos") {
        val first = report.shares.take(6)
        val other = report.shares.drop(6).sumOf { it.cents }
        val shown = if (other == 0L) first else first + ExpenseShare(CategoryOption("other", "Otras categorías", null), other)
        val total = report.flow.expenses.toDouble()
        shown.forEach { share ->
            val ratio = share.cents / total
            StatLine(share.category.label, "${displayArs(share.cents)} · ${percent(ratio)}")
            LinearProgressIndicator(progress = { ratio.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = share.category.color?.let(::Color) ?: MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ComparisonCard(comparison: MonthComparison?) {
    StatsCard("Comparación mensual") {
        if (comparison == null) {
            Text("Hace falta historial del mes anterior desde su primer día para comparar.")
        } else {
            Text(if (comparison.matchedDays) "Mes parcial · se comparan los primeros ${comparison.currentDays.days} días de cada mes."
                else "Se comparan dos meses completos.", style = MaterialTheme.typography.bodySmall)
            Text("Anterior ${comparison.previousDays.start.format(dateFormat)} — ${comparison.previousDays.end.format(dateFormat)}",
                style = MaterialTheme.typography.bodySmall)
            Text("Actual ${comparison.currentDays.start.format(dateFormat)} — ${comparison.currentDays.end.format(dateFormat)}",
                style = MaterialTheme.typography.bodySmall)
            ComparisonLine("Ingresos", comparison.previous.income, comparison.current.income)
            ComparisonLine("Gastos", comparison.previous.expenses, comparison.current.expenses)
            ComparisonLine("Balance", comparison.previous.balance, comparison.current.balance)
        }
    }
}

@Composable
private fun ComparisonLine(label: String, previous: Long, current: Long) {
    val fractional = changeFraction(previous, current)
    val change = fractional?.let { (if (it > 0) "+" else "") + percent(it) } ?: "Sin base porcentual"
    Column {
        StatLine(label, change)
        Text("${displayArs(previous)} → ${displayArs(current)}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ForecastCard(forecast: SalaryForecast) {
    StatsCard("Estimación hasta el próximo sueldo") {
        Text("Todas las cuentas · cálculo independiente de los filtros.", style = MaterialTheme.typography.bodySmall)
        val payday = forecast.payday
        if (payday == null) {
            Text("Configurá el próximo cobro en Planificar para ver esta estimación.")
        } else {
            Text("Fecha de corte · ${payday.format(dateFormat)}", style = MaterialTheme.typography.bodySmall)
            StatLine("Saldo registrado hoy", displayArs(forecast.base.balanceToday))
            StatLine("Movimientos futuros registrados", displayArs(forecast.base.scheduledNet))
            StatLine("Obligaciones pendientes", displayArs(forecast.base.committed))
            StatLine("Ahorro reservado", displayArs(forecast.base.savingsReserved))
            val extra = forecast.additionalSpending
            if (extra == null) {
                Text("La estimación requiere 14 días observados y gastos habituales en tres fechas distintas. " +
                    "Muestra actual · ${forecast.sampleDays} días, ${forecast.ordinaryDays} con gastos.")
                StatLine("Proyección base", displayArs(forecast.base.free))
            } else {
                forecast.ordinaryDaily?.let { StatLine("Ritmo habitual estimado", "${displayArs(it)} por día") }
                StatLine("Gasto habitual adicional estimado", displayArs(extra))
                StatLine("Saldo libre estimado", displayArs(checkNotNull(forecast.estimatedBalance)))
                if (forecast.ordinaryDaily != null) Text(
                    "Muestra de ${forecast.sampleDays} días. Gastos habituales ya registrados para el tramo · ${displayArs(forecast.alreadyBooked)}.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ObservationsCard(items: List<FinancialObservation>) {
    StatsCard("Observaciones") {
        if (items.isEmpty()) Text("Por ahora no hay observaciones con los datos disponibles.")
        items.forEach { item ->
            val text = when (item.kind) {
                ObservationKind.SPENDING_UP -> "El gasto subió ${percent(checkNotNull(item.fraction))} en los tramos comparados."
                ObservationKind.SPENDING_DOWN -> "El gasto bajó ${percent(checkNotNull(item.fraction))} en los tramos comparados."
                ObservationKind.NEGATIVE_BALANCE -> "Los gastos registrados superan los ingresos del período filtrado."
                ObservationKind.CONCENTRATION -> "${item.label} concentra ${percent(checkNotNull(item.fraction))} del gasto filtrado."
                ObservationKind.FORECAST_DEFICIT -> "La estimación global indica un saldo libre negativo antes del próximo cobro."
            }
            Text("• $text")
        }
    }
}

@Composable
private fun StatsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

private fun percent(value: Double): String = NumberFormat.getPercentInstance(argentina).apply {
    maximumFractionDigits = 1
}.format(value)
