package ar.milo.finanzas

import ar.milo.finanzas.planning.*
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class PlanningTest {
    private val today = LocalDate.of(2026, 12, 9)

    @Test fun monthlyAndAnnualRecurrencesReturnToTheOriginalDay() {
        assertEquals(listOf("2028-01-31", "2028-02-29", "2028-03-31", "2028-04-30"),
            occurrences(LocalDate.parse("2028-01-31"), Frequency.MONTHLY, LocalDate.parse("2028-01-01"),
                LocalDate.parse("2028-04-30")).map(LocalDate::toString))
        assertEquals(listOf("2029-02-28", "2030-02-28", "2031-02-28", "2032-02-29"),
            occurrences(LocalDate.parse("2028-02-29"), Frequency.YEARLY, LocalDate.parse("2029-01-01"),
                LocalDate.parse("2032-03-01")).map(LocalDate::toString))
    }

    @Test fun dateWindowsAndStatuses() {
        assertEquals(listOf(today.plusDays(7)), occurrences(today, Frequency.WEEKLY, today.plusDays(2), today.plusDays(10)))
        assertTrue(occurrences(today, Frequency.ONCE, today.plusDays(1), today.plusDays(35)).isEmpty())
        assertEquals(ObligationStatus.PENDING, obligationStatus(today.toEpochDay(), false, today.toEpochDay()))
        assertEquals(ObligationStatus.OVERDUE, obligationStatus(today.minusDays(1).toEpochDay(), false, today.toEpochDay()))
        assertEquals(ObligationStatus.PAID, obligationStatus(today.minusDays(1).toEpochDay(), true, today.toEpochDay()))
    }

    @Test fun projectionsDoNotCountBookedObligationsTwiceOrImputeTheNextSalary() {
        val pay = today.plusDays(4)
        val ledger = LedgerState(
            accounts = listOf(Account(1, "Cuenta", AccountType.CASH, null, 10_000)),
            entries = listOf(entry(1, today, Kind.EXPENSE, 500), entry(2, today.plusDays(1), Kind.EXPENSE, 900),
                entry(3, today.plusDays(2), Kind.EXPENSE, 100), entry(4, pay, Kind.SALARY, 20_000))
        )
        val plan = PlanningState(
            obligations = listOf(obligation(1, today, 500, 1), obligation(2, today.plusDays(2), 900, 2),
                obligation(3, today.minusDays(2), 300), obligation(4, pay, 200),
                obligation(5, pay.plusDays(1), 9_000)),
            goals = listOf(SavingGoal(1, "Reserva", 5_000, 400, true), SavingGoal(2, "Meta", 3_000, 200, false)),
            preferences = PlanPreferences(nextPayDay = pay.toEpochDay())
        )
        val projection = projectionFor(ledger, plan, today)
        assertEquals(9_500L, projection.balanceToday)
        assertEquals(-100L, projection.scheduledNet)
        assertEquals(1_400L, projection.committed)
        assertEquals(400L, projection.savingsReserved)
        assertEquals(7_600L, projection.free)
        assertEquals(1_900L, projection.daily)
    }

    @Test fun absentPayDateOrDebtDoesNotRecommendSpending() {
        assertNull(project(100, 0, emptyList(), emptyList(), today, null).daily)
        assertNull(project(100, 0, emptyList(), emptyList(), today, today).daily)
        val deficit = project(100, 0, listOf(500), emptyList(), today, today.plusDays(2))
        assertEquals(-400L, deficit.free)
        assertEquals(0L, deficit.daily)
    }

    @Test fun budgetCountsOnlyRealizedExpensesAndUsesLegacyCategoryNames() {
        val month = YearMonth.from(today)
        val entries = listOf(
            entry(1, today, Kind.EXPENSE, 800).copy(category = " Hogár "),
            entry(2, today, Kind.TRANSFER_OUT, 4_000),
            entry(3, today.plusDays(1), Kind.EXPENSE, 1_200),
            entry(4, today, Kind.EXPENSE, 200).copy(categoryId = 8)
        )
        val plan = PlanningState(
            categories = listOf(ExpenseCategory(7, "Hogar", "H", 0L), ExpenseCategory(8, "Otros", "O", 0L)),
            budgets = listOf(MonthlyBudget(month.toString(), 0, 1_000), MonthlyBudget(month.toString(), 7, 1_000))
        )
        assertEquals(listOf(1_000L, 800L), budgetUsage(month, today, entries, plan).map { it.spent })
        assertEquals(0, budgetThreshold(799, 1_000))
        assertEquals(80, budgetThreshold(800, 1_000))
        assertEquals(100, budgetThreshold(1_000, 1_000))
    }

    @Test fun remindersHaveStableDistinctKeysAndExcludePaid() {
        val entries = listOf(entry(7, today, Kind.EXPENSE, 800))
        val plan = PlanningState(
            obligations = listOf(obligation(1, today, 800, 7), obligation(2, today.plusDays(2), 200),
                obligation(3, today.minusDays(1), 200), obligation(4, today.plusDays(4), 200)),
            budgets = listOf(MonthlyBudget(YearMonth.from(today).toString(), 0, 1_000))
        )
        val alerts = planReminders(today, entries, plan)
        assertEquals(3, alerts.size)
        assertEquals(3, alerts.map { it.key }.distinct().size)
        assertTrue(alerts.any { it.key.endsWith(":80") })
        assertTrue(alerts.any { it.title == "Obligación vencida" })
    }

    private fun entry(id: Long, day: LocalDate, kind: Kind, cents: Long) =
        Entry(id, 1, YearMonth.from(day).toString(), day.toEpochDay(), kind, cents, "", "")

    private fun obligation(id: Long, due: LocalDate, cents: Long, paymentId: Long? = null) =
        Obligation(id, id, "Cuota", cents, due.toEpochDay(), 1, paymentId)
}
