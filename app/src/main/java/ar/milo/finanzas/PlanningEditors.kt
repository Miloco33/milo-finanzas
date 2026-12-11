package ar.milo.finanzas

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ar.milo.finanzas.automation.normalized
import ar.milo.finanzas.planning.*
import java.time.LocalDate
import java.time.YearMonth

private val palette = linkedMapOf(
    "Verde" to 0xFF236D54, "Azul" to 0xFF285C9A, "Violeta" to 0xFF7047A4,
    "Terracota" to 0xFF9B4234, "Dorado" to 0xFF896217, "Pizarra" to 0xFF465762
)

private fun readDate(text: String): LocalDate? = runCatching { LocalDate.parse(text, dateFormat) }.getOrNull()

@Composable
internal fun PayDayEditor(existing: Long?, today: LocalDate, close: () -> Unit, save: (Long) -> Unit, clear: () -> Unit) {
    var date by rememberSaveable { mutableStateOf(existing?.let { LocalDate.ofEpochDay(it).format(dateFormat) }.orEmpty()) }
    val valid = readDate(date)?.takeIf { it in today..today.plusDays(366) }
    Editor("Próximo cobro", close, valid != null, { valid?.let { save(it.toEpochDay()) } }) {
        Field("Fecha de cobro", date, { date = it }, date.isNotBlank() && valid == null, "DD/MM/AAAA")
        if (existing != null) TextButton(onClick = clear) { Text("Quitar fecha") }
    }
}

@Composable
internal fun ScheduleEditor(existing: RecurringExpense?, accounts: List<Account>, today: LocalDate,
    close: () -> Unit, save: (RecurringExpense) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(existing?.let { centsInput(it.cents) }.orEmpty()) }
    var date by rememberSaveable {
        mutableStateOf((existing?.anchorDay?.let(LocalDate::ofEpochDay) ?: today).format(dateFormat))
    }
    var frequency by rememberSaveable { mutableStateOf(existing?.frequency ?: Frequency.MONTHLY) }
    var accountId by rememberSaveable { mutableStateOf(existing?.accountId ?: accounts.singleOrNull()?.id) }
    var autoMatch by rememberSaveable { mutableStateOf(existing?.autoMatch ?: true) }
    val account = accounts.firstOrNull { it.id == accountId }
    val day = readDate(date)?.takeIf {
        it.toEpochDay() == existing?.anchorDay || it in today.minusDays(366)..today.plusDays(366)
    }
    val cents = parseCents(amount)?.takeIf { it > 0 }
    Editor(if (existing == null) "Nuevo gasto recurrente" else "Editar gasto recurrente", close,
        name.isNotBlank() && day != null && cents != null && account != null, {
            if (day != null && cents != null && account != null) {
                save(RecurringExpense(existing?.id ?: 0, name.trim(), cents, day.toEpochDay(), frequency,
                    account.id, autoMatch))
            }
        }) {
        Field("Nombre del gasto", name, { name = it })
        Field("Importe en ARS", amount, { amount = it }, amount.isNotBlank() && cents == null)
        Field("Primer vencimiento", date, { date = it }, day == null, "DD/MM/AAAA")
        Choice("Frecuencia", frequency.label, Frequency.entries, { it.label }) { frequency = it }
        Choice("Cuenta", account?.name ?: "Elegir", accounts, { it.name }) { accountId = it.id }
        PlanSwitch("Conciliar automáticamente coincidencias únicas", autoMatch) { autoMatch = it }
    }
}

@Composable
internal fun ObligationEditor(item: Obligation, accounts: List<Account>, close: () -> Unit,
    save: (String, Long, Long, Long) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(item.name) }
    var amount by rememberSaveable { mutableStateOf(centsInput(item.cents)) }
    var date by rememberSaveable { mutableStateOf(LocalDate.ofEpochDay(item.dueDay).format(dateFormat)) }
    var accountId by rememberSaveable { mutableLongStateOf(item.accountId) }
    val account = accounts.firstOrNull { it.id == accountId }
    val cents = parseCents(amount)?.takeIf { it > 0 }
    val day = readDate(date)
    Editor("Editar vencimiento", close, name.isNotBlank() && cents != null && day != null && account != null, {
        if (cents != null && day != null && account != null) save(name, cents, day.toEpochDay(), account.id)
    }) {
        Field("Nombre del gasto", name, { name = it })
        Field("Fecha de vencimiento", date, { date = it }, day == null, "DD/MM/AAAA")
        if (item.paymentEntryId == null) {
            Field("Importe en ARS", amount, { amount = it }, cents == null)
            Choice("Cuenta", account?.name ?: "Elegir", accounts, { it.name }) { accountId = it.id }
        } else Text("Desvinculá el pago para editar el importe o la cuenta.")
    }
}

@Composable
internal fun CategoryEditor(existing: ExpenseCategory?, categories: List<ExpenseCategory>,
    close: () -> Unit, save: (ExpenseCategory) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(existing?.icon ?: "●") }
    var colorName by rememberSaveable {
        mutableStateOf(palette.entries.firstOrNull { it.value == existing?.color }?.key ?: "Verde")
    }
    val duplicate = categories.any { it.id != existing?.id && normalized(it.name) == normalized(name) }
    Editor(if (existing == null) "Nueva categoría" else "Editar categoría", close,
        name.isNotBlank() && icon.isNotBlank() && !duplicate, {
            save(ExpenseCategory(existing?.id ?: 0, name.trim(), icon.trim(), palette.getValue(colorName)))
        }) {
        Field("Nombre", name, { name = it }, duplicate, if (duplicate) "Ese nombre ya está en uso." else null)
        Field("Icono", icon, { if (it.codePointCount(0, it.length) <= 3) icon = it },
            hint = "Un símbolo o emoji")
        Choice("Color", colorName, palette.keys.toList(), { it }) { colorName = it }
    }
}

@Composable
internal fun BudgetEditor(existing: MonthlyBudget?, month: YearMonth, categories: List<ExpenseCategory>,
    close: () -> Unit, save: (MonthlyBudget) -> Unit, delete: () -> Unit
) {
    var amount by rememberSaveable { mutableStateOf(existing?.let { centsInput(it.limitCents) }.orEmpty()) }
    var categoryId by rememberSaveable { mutableLongStateOf(existing?.categoryId ?: 0) }
    val cents = parseCents(amount)?.takeIf { it > 0 }
    val label = categories.firstOrNull { it.id == categoryId }?.name ?: "General"
    Editor(if (existing == null) "Nuevo presupuesto" else "Editar presupuesto", close, cents != null, {
        cents?.let { save(MonthlyBudget(month.toString(), categoryId, it)) }
    }) {
        Text("${month.monthValue}/${month.year}")
        if (existing == null) {
            Choice("Alcance", label, listOf(null) + categories, { it?.name ?: "General" }) {
                categoryId = it?.id ?: 0
            }
        } else Text(label)
        Field("Límite en ARS", amount, { amount = it }, amount.isNotBlank() && cents == null)
        if (existing != null) TextButton(onClick = delete) { Text("Quitar presupuesto") }
    }
}

@Composable
internal fun RuleEditor(existing: ClassificationRule?, categories: List<ExpenseCategory>,
    close: () -> Unit, save: (ClassificationRule) -> Unit
) {
    var phrase by rememberSaveable { mutableStateOf(existing?.phrase.orEmpty()) }
    var categoryId by rememberSaveable { mutableStateOf(existing?.categoryId ?: categories.singleOrNull()?.id) }
    val category = categories.firstOrNull { it.id == categoryId }
    Editor(if (existing == null) "Nueva regla" else "Editar regla", close,
        phrase.trim().length >= 3 && category != null, {
            category?.let { save(ClassificationRule(existing?.id ?: 0, phrase.trim(), it.id)) }
        }) {
        Field("Frase del gasto", phrase, { phrase = it }, hint = "Mínimo tres caracteres")
        Choice("Categoría", category?.name ?: "Elegir", categories, { it.name }) { categoryId = it.id }
    }
}

@Composable
internal fun GoalEditor(existing: SavingGoal?, close: () -> Unit, save: (SavingGoal) -> Unit, delete: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(existing?.let { centsInput(it.targetCents) }.orEmpty()) }
    var saved by rememberSaveable { mutableStateOf(centsInput(existing?.reservedCents ?: 0)) }
    var reserve by rememberSaveable { mutableStateOf(existing?.reserveInProjection ?: false) }
    val goal = parseCents(target)?.takeIf { it > 0 }
    val actual = parseCents(saved)?.takeIf { it >= 0 && goal != null && it <= goal }
    Editor(if (existing == null) "Nuevo objetivo" else "Editar objetivo", close,
        name.isNotBlank() && goal != null && actual != null, {
            if (goal != null && actual != null) save(SavingGoal(existing?.id ?: 0, name.trim(), goal, actual, reserve))
        }) {
        Field("Nombre del objetivo", name, { name = it })
        Field("Meta en ARS", target, { target = it }, target.isNotBlank() && goal == null)
        Field("Ahorrado en ARS", saved, { saved = it }, goal != null && actual == null)
        PlanSwitch("Reservar lo ahorrado en la proyección", reserve) { reserve = it }
        if (existing != null) TextButton(onClick = delete) { Text("Quitar objetivo") }
    }
}

@Composable
internal fun LinkEditor(candidates: List<Entry>, close: () -> Unit, save: (Long) -> Unit) {
    var id by rememberSaveable { mutableStateOf(candidates.singleOrNull()?.id) }
    val entry = candidates.firstOrNull { it.id == id }
    fun label(option: Entry) =
        "${LocalDate.ofEpochDay(option.day).format(dateFormat)} · ${option.description.ifBlank { option.kind.label }}"
    Editor("Vincular gasto existente", close, entry != null, { entry?.let { save(it.id) } }) {
        if (candidates.isEmpty()) Text("No hay gastos libres del mismo importe y cuenta.")
        else Choice("Gasto", entry?.let(::label) ?: "Elegir", candidates, ::label) { id = it.id }
    }
}

@Composable
private fun PlanSwitch(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = value, onCheckedChange = change)
    }
}
