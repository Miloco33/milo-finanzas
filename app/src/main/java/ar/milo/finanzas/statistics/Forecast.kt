package ar.milo.finanzas.statistics

import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerState
import ar.milo.finanzas.planning.PlanningState
import ar.milo.finanzas.planning.Projection
import ar.milo.finanzas.planning.nextPayFor
import ar.milo.finanzas.planning.projectionFor
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class SalaryForecast(
    val payday: LocalDate?,
    val base: Projection,
    val sampleDays: Long,
    val ordinaryDays: Int,
    val ordinaryDaily: Long?,
    val alreadyBooked: Long,
    val additionalSpending: Long?
) {
    val estimatedBalance: Long? get() = additionalSpending?.let { base.free - it }
}

fun salaryForecast(ledger: LedgerState, plan: PlanningState, today: LocalDate): SalaryForecast {
    val pay = nextPayFor(plan, today)
    val base = projectionFor(ledger, plan, today)
    val linked = plan.obligations.mapNotNull { it.paymentEntryId }.toHashSet()
    val day = today.toEpochDay()
    val first = ledger.entries.asSequence().map { it.day }.filter { it < day }.minOrNull()
    val start = first?.let { maxOf(day - 60, it) } ?: day
    val sampleDays = day - start
    val variable = ledger.entries.filter { it.kind == Kind.EXPENSE && it.id !in linked }
    val sample = variable.filter { it.day in start until day }
    val ordinaryDays = sample.map { it.day }.distinct().size
    val daily = if (sampleDays >= 14 && ordinaryDays >= 3) sample.sumOf { it.cents } / sampleDays else null
    val booked = pay?.let {
        variable.asSequence().filter { entry -> entry.day in day until it.toEpochDay() }.sumOf { entry -> entry.cents }
    } ?: 0L
    val untilPay = pay?.let { ChronoUnit.DAYS.between(today, it) }
    val additional = when {
        untilPay == null -> null
        untilPay == 0L -> 0L
        daily == null -> null
        else -> (daily * untilPay - booked).coerceAtLeast(0L)
    }
    return SalaryForecast(pay, base, sampleDays, ordinaryDays, daily, booked, additional)
}

enum class ObservationKind { SPENDING_UP, SPENDING_DOWN, NEGATIVE_BALANCE, CONCENTRATION, FORECAST_DEFICIT }

data class FinancialObservation(val kind: ObservationKind, val fraction: Double? = null, val label: String? = null)

fun observations(report: StatisticsReport, forecast: SalaryForecast): List<FinancialObservation> = buildList {
    report.comparison?.let {
        val change = changeFraction(it.previous.expenses, it.current.expenses)
        if (change != null && change >= 0.15) add(FinancialObservation(ObservationKind.SPENDING_UP, change))
        if (change != null && change <= -0.15) add(FinancialObservation(ObservationKind.SPENDING_DOWN, -change))
    }
    if (report.expenseCount > 0 && report.flow.balance < 0) {
        add(FinancialObservation(ObservationKind.NEGATIVE_BALANCE))
    }
    val top = report.shares.firstOrNull()
    if (top != null && top.category.key != "none" && report.expenseCount >= 3 && report.flow.expenses > 0) {
        val ratio = top.cents.toDouble() / report.flow.expenses
        if (ratio >= 0.5) add(FinancialObservation(ObservationKind.CONCENTRATION, ratio, top.category.label))
    }
    val estimate = forecast.estimatedBalance
    if (estimate != null && estimate < 0) add(FinancialObservation(ObservationKind.FORECAST_DEFICIT))
}
