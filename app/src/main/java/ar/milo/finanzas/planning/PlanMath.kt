package ar.milo.finanzas.planning

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class Frequency(val label: String, val months: Int = 0, val days: Int = 0) {
    ONCE("Una vez"), WEEKLY("Semanal", days = 7), BIWEEKLY("Cada dos semanas", days = 14),
    MONTHLY("Mensual", months = 1), QUARTERLY("Trimestral", months = 3), YEARLY("Anual", months = 12)
}

enum class ObligationStatus(val label: String) {
    PENDING("Pendiente"), PAID("Pagada"), OVERDUE("Vencida")
}

fun obligationStatus(dueDay: Long, paid: Boolean, today: Long): ObligationStatus = when {
    paid -> ObligationStatus.PAID
    dueDay < today -> ObligationStatus.OVERDUE
    else -> ObligationStatus.PENDING
}

/** Calendar recurrences always use the original day, including after short months. */
fun occurrences(anchor: LocalDate, frequency: Frequency, start: LocalDate, end: LocalDate): List<LocalDate> {
    if (end < start || end < anchor) return emptyList()
    if (frequency == Frequency.ONCE) return listOf(anchor).filter { it >= start }
    val first = maxOf(anchor, start)
    val initialIndex = if (frequency.days > 0) {
        ChronoUnit.DAYS.between(anchor, first) / frequency.days
    } else {
        ChronoUnit.MONTHS.between(YearMonth.from(anchor), YearMonth.from(first)) / frequency.months
    }
    return generateSequence(initialIndex) { it + 1 }.map { index ->
        if (frequency.days > 0) anchor.plusDays(index * frequency.days)
        else anchor.plusMonths(index * frequency.months)
    }.takeWhile { it <= end }.filter { it >= first }.toList()
}

data class Projection(
    val balanceToday: Long,
    val scheduledNet: Long,
    val committed: Long,
    val savingsReserved: Long,
    val free: Long,
    val daysUntilPay: Long?,
    val daily: Long?
)

fun project(
    availableToday: Long,
    scheduledNet: Long,
    obligations: Iterable<Long>,
    saved: Iterable<Long>,
    today: LocalDate,
    nextPay: LocalDate?
): Projection {
    val committed = obligations.sum()
    val reserved = saved.sum()
    val free = availableToday + scheduledNet - committed - reserved
    val days = nextPay?.takeIf { it > today }?.let { ChronoUnit.DAYS.between(today, it) }
    return Projection(availableToday, scheduledNet, committed, reserved, free, days,
        days?.let { free.coerceAtLeast(0) / it })
}

fun budgetThreshold(spent: Long, limit: Long): Int = when {
    spent >= limit -> 100
    spent >= limit - limit / 5 -> 80
    else -> 0
}
