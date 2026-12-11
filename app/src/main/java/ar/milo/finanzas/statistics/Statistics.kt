package ar.milo.finanzas.statistics

import ar.milo.finanzas.Entry
import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerState
import ar.milo.finanzas.automation.normalized
import ar.milo.finanzas.planning.PlanningState
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class StatisticsFilter(val accountId: Long? = null, val institutionId: Long? = null, val categoryKey: String? = null)

data class CategoryOption(val key: String, val label: String, val color: Long?)

class StatisticsCategories(plan: PlanningState, entries: List<Entry>) {
    private val saved = plan.categories.associate { it.id to CategoryOption("id:${it.id}", it.name, it.color) }
    private val named = plan.categories.associate { normalized(it.name) to saved.getValue(it.id) }
    private val uncategorized = CategoryOption("none", "Sin categoría", null)

    val options: List<CategoryOption> = (saved.values.asSequence() +
        entries.asSequence().filterNot { it.kind.internalTransfer }.map(::of) + uncategorized)
        .distinctBy { it.key }.sortedBy { normalized(it.label) }.toList()

    fun of(entry: Entry): CategoryOption {
        entry.categoryId?.let(saved::get)?.let { return it }
        val name = entry.category.trim()
        val key = normalized(name)
        return named[key] ?:
            if (key.isEmpty()) uncategorized else CategoryOption("text:$key", name, null)
    }
}

data class CashFlow(val income: Long = 0, val expenses: Long = 0) {
    val balance: Long get() = income - expenses
    val savingsRate: Double? get() = if (income > 0) balance.toDouble() / income else null

    operator fun plus(other: CashFlow) = CashFlow(income + other.income, expenses + other.expenses)
}

data class TimeBand(val start: LocalDate, val end: LocalDate) {
    val days: Long get() = ChronoUnit.DAYS.between(start, end) + 1
}

data class MonthRecord(val month: YearMonth, val coverage: TimeBand?, val flow: CashFlow, val complete: Boolean)
data class FlowPoint(val start: LocalDate, val flow: CashFlow)
data class BalancePoint(val day: LocalDate, val cents: Long)
data class ExpenseShare(val category: CategoryOption, val cents: Long)

data class MonthComparison(
    val currentDays: TimeBand,
    val previousDays: TimeBand,
    val current: CashFlow,
    val previous: CashFlow,
    val matchedDays: Boolean
)

fun changeFraction(previous: Long, current: Long): Double? =
    if (previous == 0L) null else (current.toDouble() - previous) / kotlin.math.abs(previous.toDouble())

data class StatisticsReport(
    val coverage: TimeBand?,
    val flow: CashFlow,
    val expenseCount: Int,
    val averageDaily: Long?,
    val averageMonthly: Long?,
    val completeMonthCount: Int,
    val months: List<MonthRecord>,
    val trend: List<FlowPoint>,
    val balances: List<BalancePoint>,
    val shares: List<ExpenseShare>,
    val comparison: MonthComparison?
)

private fun <T> Sequence<T>.sumFlow(kind: (T) -> Kind, cents: (T) -> Long): CashFlow {
    var income = 0L
    var expenses = 0L
    for (entry in this) {
        when (kind(entry)) {
            Kind.INCOME, Kind.SALARY -> income += cents(entry)
            Kind.EXPENSE -> expenses += cents(entry)
            Kind.TRANSFER_IN, Kind.TRANSFER_OUT -> Unit
        }
    }
    return CashFlow(income, expenses)
}

fun statistics(
    ledger: LedgerState, plan: PlanningState, month: YearMonth, yearly: Boolean,
    filter: StatisticsFilter, today: LocalDate
): StatisticsReport {
    val periodStart = if (yearly) month.withMonth(1) else month
    val periodMonths = List(if (yearly) 12 else 1) { periodStart.plusMonths(it.toLong()) }
    val periodEnd = minOf(today, periodMonths.last().atEndOfMonth())
    val accountIds = ledger.accounts.asSequence().filter {
        (filter.accountId == null || it.id == filter.accountId) &&
            (filter.institutionId == null || it.institutionId == filter.institutionId)
    }.map { it.id }.toSet()
    val scope = ledger.entries.filter { it.accountId in accountIds && it.day <= today.toEpochDay() }
    val first = scope.minOfOrNull { it.day }?.let(LocalDate::ofEpochDay)
    val categories = StatisticsCategories(plan, emptyList())
    val startDay = periodStart.atDay(1).toEpochDay()
    val endDay = periodEnd.toEpochDay()
    val comparisonStart = if (yearly) startDay else month.minusMonths(1).atDay(1).toEpochDay()
    val filtered = scope.filter {
        it.day in comparisonStart..endDay && !it.kind.internalTransfer &&
            (filter.categoryKey == null || categories.of(it).key == filter.categoryKey)
    }
    val byMonth = filtered.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }

    val months = periodMonths.map { selected ->
        val start = maxOf(first ?: LocalDate.MAX, selected.atDay(1))
        val end = minOf(today, selected.atEndOfMonth())
        val band = if (start <= end) TimeBand(start, end) else null
        MonthRecord(selected, band, byMonth[selected].orEmpty().asSequence().sumFlow(Entry::kind, Entry::cents),
            band?.start == selected.atDay(1) && selected.atEndOfMonth() < today)
    }
    val coverage = months.firstNotNullOfOrNull { it.coverage }?.let {
        TimeBand(it.start, periodEnd)
    }
    val periodEntries = filtered.filter { it.day >= startDay }
    val total = months.fold(CashFlow()) { sum, row -> sum + row.flow }
    val complete = months.filter { it.complete }
    val expenses = periodEntries.filter { it.kind == Kind.EXPENSE }
    val shares = expenses.groupBy { categories.of(it).key }.map { (_, rows) ->
        ExpenseShare(categories.of(rows.first()), rows.sumOf { it.cents })
    }.sortedWith(compareByDescending<ExpenseShare> { it.cents }.thenBy { it.category.label })
    val trend = if (yearly) months.filter { it.coverage != null }
        .map { FlowPoint(it.month.atDay(1), it.flow) }
    else if (coverage == null) emptyList() else {
        val weekly = periodEntries.groupBy { (LocalDate.ofEpochDay(it.day).dayOfMonth - 1) / 7 }
        val startIndex = (coverage.start.dayOfMonth - 1) / 7
        val endIndex = (coverage.end.dayOfMonth - 1) / 7
        (startIndex..endIndex).map { week ->
            val start = maxOf(coverage.start, month.atDay(week * 7 + 1))
            FlowPoint(start, weekly[week].orEmpty().asSequence().sumFlow(Entry::kind, Entry::cents))
        }
    }
    val opening = ledger.accounts.filter { it.id in accountIds }.sumOf { it.openingCents }
    val balances = if (coverage == null) emptyList() else balanceHistory(scope, opening, coverage, yearly)
    val comparison = if (yearly || first == null) null else compareMonths(month, today, first, byMonth)
    return StatisticsReport(coverage, total, expenses.size, coverage?.let { total.expenses / it.days },
        complete.takeIf { it.isNotEmpty() }?.let { it.sumOf { row -> row.flow.expenses } / it.size },
        complete.size, months, trend, balances, shares, comparison)
}

private fun balanceHistory(entries: List<Entry>, opening: Long, band: TimeBand, yearly: Boolean): List<BalancePoint> {
    val startDay = band.start.toEpochDay()
    var balance = opening + entries.asSequence().filter { it.day < startDay }.sumOf { it.amount().signedCents }
    val byDay = entries.asSequence().filter { it.day in startDay..band.end.toEpochDay() }
        .groupingBy { it.day }.fold(0L) { sum, entry -> sum + entry.amount().signedCents }
    val points = mutableListOf(BalancePoint(band.start.minusDays(1), balance))
    var date = band.start
    while (date <= band.end) {
        balance += byDay[date.toEpochDay()] ?: 0L
        if (!yearly || date.dayOfMonth == date.lengthOfMonth() || date == band.end) {
            points += BalancePoint(date, balance)
        }
        date = date.plusDays(1)
    }
    return points
}

private fun compareMonths(
    month: YearMonth, today: LocalDate, first: LocalDate, byMonth: Map<YearMonth, List<Entry>>
): MonthComparison? {
    if (month.atDay(1) > today) return null
    val previous = month.minusMonths(1)
    // A first transaction in the middle of the baseline month cannot establish its earlier coverage.
    if (first > previous.atDay(1)) return null
    val partial = today <= month.atEndOfMonth()
    val pairedDays = minOf(today.dayOfMonth, previous.lengthOfMonth())
    val newer = TimeBand(month.atDay(1), if (partial) month.atDay(pairedDays) else month.atEndOfMonth())
    val older = TimeBand(previous.atDay(1), if (partial) previous.atDay(pairedDays) else previous.atEndOfMonth())

    fun total(selected: YearMonth, band: TimeBand): CashFlow = byMonth[selected].orEmpty().asSequence()
        .filter { it.day in band.start.toEpochDay()..band.end.toEpochDay() }
        .sumFlow(Entry::kind, Entry::cents)

    return MonthComparison(newer, older, total(month, newer), total(previous, older), partial)
}
