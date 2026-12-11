package ar.milo.finanzas.planning

import ar.milo.finanzas.Entry
import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerState
import ar.milo.finanzas.automation.normalized
import ar.milo.finanzas.availableAt
import java.time.LocalDate
import java.time.YearMonth

data class BudgetUsage(val budget: MonthlyBudget, val spent: Long)

fun nextPayFor(plan: PlanningState, today: LocalDate): LocalDate? =
    plan.preferences.nextPayDay?.let(LocalDate::ofEpochDay)?.takeIf { it >= today }

fun projectionFor(ledger: LedgerState, plan: PlanningState, today: LocalDate): Projection {
    val day = today.toEpochDay()
    val pay = nextPayFor(plan, today)
    val cutoff = (pay ?: YearMonth.from(today).atEndOfMonth()).toEpochDay()
    val entriesById = ledger.entries.associateBy { it.id }
    val commitments = plan.obligations.filter { obligation ->
        obligation.dueDay <= cutoff &&
            (obligation.paymentEntryId?.let { entriesById[it]?.day } ?: Long.MAX_VALUE) > day
    }
    val bookedAgainstCommitments = commitments.mapNotNull { it.paymentEntryId }.toHashSet()
    val through = if (pay == null) cutoff else cutoff - 1
    val scheduled = ledger.entries.filter {
        it.day in (day + 1)..through && it.id !in bookedAgainstCommitments
    }.sumOf { it.amount().signedCents }
    return project(
        availableAt(ledger.accounts.map { it.openingCents }, ledger.entries.map(Entry::amount), today),
        scheduled, commitments.map { it.cents },
        plan.goals.filter { it.reserveInProjection }.map { it.reservedCents }, today, pay
    )
}

fun budgetUsage(month: YearMonth, today: LocalDate, entries: List<Entry>, plan: PlanningState): List<BudgetUsage> {
    val monthKey = month.toString()
    val expenses = entries.filter {
        it.periodKey == monthKey && it.kind == Kind.EXPENSE && it.day <= today.toEpochDay()
    }
    val categoryByName = plan.categories.associateBy { normalized(it.name) }
    val categorized = expenses.groupingBy {
        it.categoryId ?: categoryByName[normalized(it.category)]?.id
    }.fold(0L) { sum, entry -> sum + entry.cents }
    val total = expenses.sumOf { it.cents }
    return plan.budgets.filter { it.month == monthKey }.map {
        BudgetUsage(it, if (it.categoryId == 0L) total else categorized[it.categoryId] ?: 0L)
    }
}
