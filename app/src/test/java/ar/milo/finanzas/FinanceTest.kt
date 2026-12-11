package ar.milo.finanzas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceTest {
    @Test
    fun salaryIsIncludedOnceAndExpensesReduceMonthlyBalance() {
        val result = monthlyTotals(YearMonth.of(2026, 12), listOf(
            entry("2026-12-01", Kind.SALARY, 100_000_00L),
            entry("2026-12-10", Kind.INCOME, 10_000_00L),
            entry("2026-12-31", Kind.EXPENSE, 25_000_00L),
            entry("2026-11-30", Kind.EXPENSE, 9_000_00L),
            entry("2027-01-01", Kind.SALARY, 50_000_00L)
        ))
        assertEquals(100_000_00L, result.salary)
        assertEquals(110_000_00L, result.totalIncome)
        assertEquals(25_000_00L, result.expenses)
        assertEquals(85_000_00L, result.balance)
    }

    @Test
    fun availableIncludesOpeningBalancesAndPastMonthsThroughToday() {
        val entries = listOf(entry("2026-11-20", Kind.INCOME, 600_00L),
            entry("2026-12-09", Kind.EXPENSE, 120_00L), entry("2026-12-10", Kind.EXPENSE, 900_00L))
        assertEquals(1_380_00L, availableAt(listOf(1_000_00L, -100_00L), entries, LocalDate.of(2026, 12, 9)))
    }

    @Test
    fun emptyMonthAndNegativeBalance() {
        val month = YearMonth.of(2026, 12)
        assertEquals(0L, monthlyTotals(month, emptyList()).balance)
        assertEquals(-1_01L, monthlyTotals(month, listOf(entry("2026-12-02", Kind.EXPENSE, 1_01L))).balance)
    }

    @Test
    fun argentineAmountsParseWithoutRounding() {
        assertEquals(1_234_56L, parseCents("1.234,56"))
        assertEquals(1_234_50L, parseCents("1234,5"))
        assertEquals(-100L, parseCents("-1"))
        assertEquals("1234,56", centsInput(1_234_56L))
        assertNull(parseCents("1234.56"))
        assertNull(parseCents("1,234"))
        assertNull(parseCents("10000000000"))
    }

    private fun entry(date: String, kind: Kind, cents: Long) =
        LedgerAmount(LocalDate.parse(date).toEpochDay(), kind, cents)
}
