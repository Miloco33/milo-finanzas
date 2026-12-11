package ar.milo.finanzas

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import ar.milo.finanzas.planning.ExpenseCategory
import ar.milo.finanzas.privacy.LocalHideAmounts
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal val dateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu", argentina)
    .withResolverStyle(ResolverStyle.STRICT)

@Composable
fun EntryEditor(entry: Entry?, accounts: List<Account>, month: YearMonth, categories: List<ExpenseCategory>,
    close: () -> Unit, save: (Entry) -> Unit
) {
    val today = LocalDate.now()
    val defaultDate = if (YearMonth.from(today) == month) today else month.atDay(1)
    var accountId by rememberSaveable { mutableLongStateOf(entry?.accountId ?: accounts.first().id) }
    var kind by rememberSaveable { mutableStateOf(entry?.kind ?: Kind.EXPENSE) }
    var amount by rememberSaveable { mutableStateOf(entry?.let { centsInput(it.cents) }.orEmpty()) }
    var date by rememberSaveable { mutableStateOf((entry?.let { LocalDate.ofEpochDay(it.day) } ?: defaultDate).format(dateFormat)) }
    var description by rememberSaveable { mutableStateOf(entry?.description.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(entry?.category.orEmpty()) }
    var categoryId by rememberSaveable { mutableStateOf(entry?.categoryId) }
    val chosen = categories.firstOrNull { it.id == categoryId }
    val cents = parseCents(amount)?.takeIf { it > 0 }
    val day = runCatching { LocalDate.parse(date, dateFormat) }.getOrNull()
    val account = accounts.firstOrNull { it.id == accountId }
    Editor(if (entry == null) "Nuevo movimiento" else "Editar movimiento",
        close, cents != null && day != null && account != null, {
            if (cents != null && day != null && account != null) {
                save(Entry(entry?.id ?: 0, account.id, YearMonth.from(day).toString(), day.toEpochDay(),
                    kind, cents, description.trim(), category.trim(), entry?.source ?: EntrySource.MANUAL,
                    entry?.externalKey, categoryId = chosen?.id))
            }
        }) {
        Choice("Tipo", kind.label, Kind.manual, { it.label }) { kind = it }
        Choice("Cuenta", account?.name ?: "Elegir", accounts, { it.name }) { accountId = it.id }
        Field("Importe en ARS", amount, { amount = it }, invalid = amount.isNotBlank() && cents == null,
            hint = "Ej. 1.250,50")
        Field("Fecha", date, { date = it }, invalid = day == null, hint = "DD/MM/AAAA")
        if (categories.isNotEmpty()) {
            Choice("Categoría", chosen?.let { "${it.icon} ${it.name}" } ?: "Texto libre / automática",
                listOf(null) + categories, { it?.let { option -> "${option.icon} ${option.name}" } ?: "Texto libre / automática" }) {
                if (it == null && categoryId != null) category = ""
                categoryId = it?.id
                if (it != null) category = it.name
            }
        }
        if (chosen == null) Field("Categoría (opcional)", category, { category = it })
        Field("Descripción (opcional)", description, { description = it })
    }
}

@Composable
fun AccountEditor(account: Account?, institutions: List<Institution>, close: () -> Unit, save: (Account) -> Unit) {
    var name by rememberSaveable { mutableStateOf(account?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(account?.type ?: AccountType.CASH) }
    var institutionId by rememberSaveable { mutableStateOf(account?.institutionId) }
    var balance by rememberSaveable { mutableStateOf(centsInput(account?.openingCents ?: 0)) }
    val cents = parseCents(balance)
    val institution = institutions.firstOrNull { it.id == institutionId }
    Editor(if (account == null) "Nueva cuenta" else "Editar cuenta", close, name.isNotBlank() && cents != null, {
        if (cents != null) save(Account(account?.id ?: 0, name.trim(), type, institution?.id, cents))
    }) {
        Field("Nombre", name, { name = it })
        Choice("Tipo", type.label, AccountType.entries, { it.label }) {
            type = it
            if (it == AccountType.CASH) institutionId = null
        }
        if (type != AccountType.CASH) {
            Choice("Entidad", institution?.name ?: "Sin entidad", listOf(null) + institutions,
                { it?.name ?: "Sin entidad" }) { institutionId = it?.id }
        }
        Field("Saldo inicial en ARS", balance, { balance = it }, invalid = cents == null, hint = "Ej. 5.000,00")
    }
}

@Composable
fun InstitutionEditor(institution: Institution?, close: () -> Unit, save: (Institution) -> Unit) {
    var name by rememberSaveable { mutableStateOf(institution?.name.orEmpty()) }
    Editor(if (institution == null) "Nueva entidad" else "Editar entidad", close, name.isNotBlank(), {
        save(Institution(institution?.id ?: 0, name.trim()))
    }) {
        Field("Nombre", name, { name = it })
    }
}

@Composable
internal fun Editor(title: String, close: () -> Unit, valid: Boolean, save: () -> Unit, form: @Composable () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) { form() }
    }, confirmButton = { TextButton(onClick = save, enabled = valid) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

@Composable
internal fun Field(label: String, value: String, change: (String) -> Unit, invalid: Boolean = false, hint: String? = null) {
    OutlinedTextField(value = value, onValueChange = { if (it.length <= 160) change(it) },
        modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = invalid,
        visualTransformation = if (LocalHideAmounts.current && label.contains("en ARS"))
            PasswordVisualTransformation() else VisualTransformation.None,
        supportingText = if (hint == null) null else ({ Text(hint) }))
}

@Composable
internal fun <T> Choice(label: String, current: String, items: List<T>, name: (T) -> String, select: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label · $current  ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { item ->
                DropdownMenuItem(text = { Text(name(item)) }, onClick = { select(item); open = false })
            }
        }
    }
}
