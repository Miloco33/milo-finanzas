package ar.milo.finanzas

import ar.milo.finanzas.planning.*
import ar.milo.finanzas.statistics.*
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class StatisticsTest {
    private val firstAccount = Account(1, "Cuenta 1", AccountType.BANK, 1, 10_000)
    private val secondAccount = Account(2, "Cuenta 2", AccountType.WALLET, 2, 20_000)

    @Test fun categoryFiltersFlowsButBalanceUsesEveryMovementOfScopedAccounts() {
        val month = YearMonth.of(2026, 1)
        val today = month.atDay(10)
        val transactions = listOf(
            entry(1, month.atDay(1), Kind.SALARY, 20_000),
            entry(2, month.atDay(3), Kind.EXPENSE, 1_200, category = " Hógár "),
            entry(3, month.atDay(5), Kind.EXPENSE, 800, category = "Alimentos"),
            entry(4, today, Kind.TRANSFER_OUT, 4_000),
            entry(5, today, Kind.TRANSFER_IN, 4_000, account = 2),
            entry(6, month.atDay(4), Kind.EXPENSE, 500, account = 2, categoryId = 4),
            entry(7, today.plusDays(1), Kind.EXPENSE, 9_000, categoryId = 4)
        )
        val ledger = LedgerState(accounts = listOf(firstAccount, secondAccount), entries = transactions)
        val plan = PlanningState(categories = listOf(ExpenseCategory(4, "Hogar", "H", 0L)))
        val narrowed = statistics(ledger, plan, month, false, StatisticsFilter(1, 1, "id:4"), today)
        assertEquals(CashFlow(0, 1_200), narrowed.flow)
        assertEquals(24_000L, narrowed.balances.last().cents)
        assertEquals("Hogar", narrowed.shares.single().category.label)
        assertNull(narrowed.flow.savingsRate)
        val all = statistics(ledger, plan, month, false, StatisticsFilter(), today)
        assertEquals(CashFlow(20_000, 2_500), all.flow)
        assertEquals(47_500L, all.balances.last().cents)
        assertEquals(1_700L, all.shares.first().cents)
        assertEquals(500L, statistics(ledger, plan, month, false, StatisticsFilter(institutionId = 2), today).flow.expenses)
    }

    @Test fun currentMonthMatchesSameNumberOfCalendarDaysEvenWhenTodayIsTheLastDay() {
        val previous = YearMonth.of(2026, 2)
        val current = previous.plusMonths(1)
        val ledger = LedgerState(accounts = listOf(firstAccount), entries = listOf(
            entry(1, previous.atDay(1), Kind.EXPENSE, 1_000),
            entry(2, previous.atDay(28), Kind.EXPENSE, 200),
            entry(3, current.atDay(28), Kind.EXPENSE, 1_800),
            entry(4, current.atDay(30), Kind.EXPENSE, 10_000)
        ))
        val report = statistics(ledger, PlanningState(), current, false, StatisticsFilter(), current.atEndOfMonth())
        val comparison = checkNotNull(report.comparison)
        assertTrue(comparison.matchedDays)
        assertEquals(28L, comparison.currentDays.days)
        assertEquals(28L, comparison.previousDays.days)
        assertEquals(1_800L, comparison.current.expenses)
        assertEquals(1_200L, comparison.previous.expenses)
        assertEquals(11_800L, report.flow.expenses)
        assertEquals(0.5, changeFraction(comparison.previous.expenses, comparison.current.expenses)!!, 0.0001)
        assertNull(report.averageMonthly)
    }

    @Test fun closedMonthsUseCompleteTotalsAndZeroBaselineDoesNotProduceInfinity() {
        val previous = YearMonth.of(2026, 4)
        val current = previous.plusMonths(1)
        val today = current.plusMonths(1).atDay(1)
        val ledger = LedgerState(accounts = listOf(firstAccount), entries = listOf(
            entry(1, previous.atDay(1), Kind.INCOME, 10_000),
            entry(2, current.atDay(31), Kind.EXPENSE, 3_100)
        ))
        val report = statistics(ledger, PlanningState(), current, false, StatisticsFilter(), today)
        val comparison = checkNotNull(report.comparison)
        assertFalse(comparison.matchedDays)
        assertEquals(30L, comparison.previousDays.days)
        assertEquals(31L, comparison.currentDays.days)
        assertEquals(100L, report.averageDaily)
        assertEquals(3_100L, report.averageMonthly)
        assertNull(changeFraction(0, 3_100))
    }

    @Test fun annualHistoryDistinguishesUnobservedAndPartialMonthsFromZeroActivity() {
        val month = YearMonth.of(2026, 5)
        val ledger = LedgerState(accounts = listOf(firstAccount), entries = listOf(
            entry(1, LocalDate.of(2026, 3, 15), Kind.INCOME, 10_000),
            entry(2, LocalDate.of(2026, 4, 20), Kind.EXPENSE, 3_000),
            entry(3, month.atDay(2), Kind.EXPENSE, 1_000)
        ))
        val report = statistics(ledger, PlanningState(), month, true, StatisticsFilter(), month.atDay(15))
        assertEquals(12, report.months.size)
        assertNull(report.months[0].coverage)
        assertFalse(report.months[2].complete)
        assertTrue(report.months[3].complete)
        assertFalse(report.months[4].complete)
        assertNull(report.months[5].coverage)
        assertEquals(1, report.completeMonthCount)
        assertEquals(3_000L, report.averageMonthly)
        assertEquals(0.6, report.flow.savingsRate!!, 0.0001)
        assertNull(statistics(ledger, PlanningState(), month.minusMonths(1), false,
            StatisticsFilter(), month.atDay(15)).comparison)
    }

    @Test fun totalsWithoutAnyCoverageAreEmpty() {
        val date = LocalDate.of(2026, 1, 5)
        val report = statistics(LedgerState(accounts = listOf(firstAccount)), PlanningState(), YearMonth.from(date),
            false, StatisticsFilter(), date)
        assertNull(report.coverage)
        assertNull(report.averageDaily)
        assertTrue(report.balances.isEmpty())
        assertTrue(report.shares.isEmpty())
    }

    @Test fun forecastUsesHabitsWithoutDoubleCountingBookedOrPaidObligations() {
        val today = LocalDate.of(2026, 6, 10)
        val pay = today.plusDays(5)
        val ledger = LedgerState(accounts = listOf(firstAccount.copy(openingCents = 20_000)), entries = listOf(
            entry(1, today.minusDays(20), Kind.INCOME, 1_000),
            entry(2, today.minusDays(15), Kind.EXPENSE, 3_000),
            entry(3, today.minusDays(10), Kind.EXPENSE, 3_000),
            entry(4, today.minusDays(5), Kind.EXPENSE, 3_000),
            entry(5, today.minusDays(4), Kind.EXPENSE, 3_000),
            entry(6, today, Kind.EXPENSE, 100),
            entry(7, today.plusDays(1), Kind.EXPENSE, 300),
            entry(8, today.plusDays(2), Kind.EXPENSE, 1_000),
            entry(9, pay, Kind.SALARY, 50_000)
        ))
        val plan = PlanningState(
            obligations = listOf(
                Obligation(1, 1, "Pagada", 3_000, today.minusDays(4).toEpochDay(), 1, 5),
                Obligation(2, 2, "Registrada a futuro", 1_000, today.plusDays(2).toEpochDay(), 1, 8),
                Obligation(3, 3, "Pendiente", 2_000, pay.toEpochDay(), 1)
            ),
            goals = listOf(SavingGoal(1, "Reserva", 1_000, 500, true)),
            preferences = PlanPreferences(nextPayDay = pay.toEpochDay())
        )
        val result = salaryForecast(ledger, plan, today)
        assertEquals(20L, result.sampleDays)
        assertEquals(3, result.ordinaryDays)
        assertEquals(450L, result.ordinaryDaily)
        assertEquals(400L, result.alreadyBooked)
        assertEquals(3_000L, result.base.committed)
        assertEquals(5_100L, result.base.free)
        assertEquals(1_850L, result.additionalSpending)
        assertEquals(3_250L, result.estimatedBalance)
    }

    @Test fun forecastDisclosesInsufficientHistoryAndObservationsAreRuleBased() {
        val today = LocalDate.of(2026, 6, 10)
        val ledger = LedgerState(accounts = listOf(firstAccount), entries = listOf(
            entry(1, today, Kind.EXPENSE, 50_000, category = "Servicios")
        ))
        val plan = PlanningState(preferences = PlanPreferences(nextPayDay = today.plusDays(5).toEpochDay()))
        val result = salaryForecast(ledger, plan, today)
        assertNull(result.ordinaryDaily)
        assertNull(result.estimatedBalance)
        assertEquals(-40_000L, result.base.free)
        val report = statistics(ledger, plan, YearMonth.from(today), false, StatisticsFilter(), today)
        assertEquals(listOf(ObservationKind.NEGATIVE_BALANCE), observations(report, result).map { it.kind })
    }

    @Test fun observationsUseAlignedPeriodsAndTheActualCategoryShare() {
        val month = YearMonth.of(2026, 5)
        val last = month.minusMonths(1)
        val today = month.atDay(10)
        val ledger = LedgerState(accounts = listOf(firstAccount), entries = listOf(
            entry(1, last.atDay(1), Kind.EXPENSE, 10_000),
            entry(2, last.atDay(23), Kind.EXPENSE, 100_000),
            entry(3, month.atDay(1), Kind.SALARY, 50_000),
            entry(4, month.atDay(2), Kind.EXPENSE, 8_000, category = "Servicios"),
            entry(5, month.atDay(4), Kind.EXPENSE, 2_000, category = "Servicios"),
            entry(6, month.atDay(9), Kind.EXPENSE, 2_000, category = "Otros")
        ))
        val plan = PlanningState()
        val report = statistics(ledger, plan, month, false, StatisticsFilter(), today)
        val found = observations(report, salaryForecast(ledger, plan, today))
        assertEquals(listOf(ObservationKind.SPENDING_UP, ObservationKind.CONCENTRATION), found.map { it.kind })
        assertEquals(0.2, found.first().fraction!!, 0.0001)
        assertEquals("Servicios", found.last().label)
        assertEquals(10_000.0 / 12_000, found.last().fraction!!, 0.0001)
    }

    private fun entry(id: Long, date: LocalDate, kind: Kind, cents: Long, account: Long = 1,
        category: String = "", categoryId: Long? = null
    ) = Entry(id, account, YearMonth.from(date).toString(), date.toEpochDay(), kind, cents, "", category,
        categoryId = categoryId)
}
