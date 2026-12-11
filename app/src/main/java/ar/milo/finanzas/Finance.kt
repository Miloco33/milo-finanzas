package ar.milo.finanzas

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Currency
import java.util.Locale

enum class Kind(val label: String) {
    INCOME("Ingreso"), SALARY("Sueldo"), EXPENSE("Gasto"),
    TRANSFER_IN("Transferencia propia recibida"), TRANSFER_OUT("Transferencia propia enviada");

    val outgoing get() = this == EXPENSE || this == TRANSFER_OUT
    val internalTransfer get() = this == TRANSFER_IN || this == TRANSFER_OUT
    companion object {
        val manual = listOf(INCOME, SALARY, EXPENSE)
    }
}

data class MonthlyTotals(val income: Long, val salary: Long, val expenses: Long) {
    val totalIncome get() = income + salary
    val balance get() = totalIncome - expenses
}

data class LedgerAmount(val day: Long, val kind: Kind, val cents: Long) {
    val signedCents get() = if (kind.outgoing) -cents else cents
}

fun monthlyTotals(month: YearMonth, entries: Iterable<LedgerAmount>): MonthlyTotals {
    var income = 0L
    var salary = 0L
    var expenses = 0L
    val start = month.atDay(1).toEpochDay()
    val end = month.plusMonths(1).atDay(1).toEpochDay()
    for (entry in entries) {
        if (entry.day !in start until end) continue
        when (entry.kind) {
            Kind.INCOME -> income += entry.cents
            Kind.SALARY -> salary += entry.cents
            Kind.EXPENSE -> expenses += entry.cents
            Kind.TRANSFER_IN, Kind.TRANSFER_OUT -> Unit
        }
    }
    return MonthlyTotals(income, salary, expenses)
}

fun availableAt(openingBalances: Iterable<Long>, entries: Iterable<LedgerAmount>, date: LocalDate): Long =
    openingBalances.sum() + entries.filter { it.day <= date.toEpochDay() }.sumOf { it.signedCents }

private val argentineAmount = Regex("""-?(?:[0-9]+|[0-9]{1,3}(?:\.[0-9]{3})+)(?:,[0-9]{1,2})?""")
internal const val MAX_AMOUNT_CENTS = 999_999_999_999L

fun parseCents(input: String): Long? {
    val value = input.trim()
    if (!argentineAmount.matches(value)) return null
    return runCatching {
        BigDecimal(value.replace(".", "").replace(',', '.')).movePointRight(2).longValueExact()
    }.getOrNull()?.takeIf { it in -MAX_AMOUNT_CENTS..MAX_AMOUNT_CENTS }
}

fun centsInput(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString().replace('.', ',')

val argentina: Locale = Locale.forLanguageTag("es-AR")
fun ars(cents: Long): String = NumberFormat.getCurrencyInstance(argentina).apply {
    currency = Currency.getInstance("ARS")
}.format(BigDecimal.valueOf(cents, 2))
