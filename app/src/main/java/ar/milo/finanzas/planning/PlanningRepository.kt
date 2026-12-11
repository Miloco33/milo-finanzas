package ar.milo.finanzas.planning

import androidx.room.withTransaction
import ar.milo.finanzas.Entry
import ar.milo.finanzas.EntrySource
import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerDatabase
import ar.milo.finanzas.automation.normalized
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class PlanningConflict(message: String) : IllegalStateException(message)

enum class ObligationRemoval(val label: String) {
    THIS("Eliminar solo este vencimiento"),
    FROM_THIS("Eliminar este vencimiento y todos los futuros"),
    SERIES("Eliminar toda la programación recurrente")
}

data class PlanningState(
    val categories: List<ExpenseCategory> = emptyList(),
    val rules: List<ClassificationRule> = emptyList(),
    val budgets: List<MonthlyBudget> = emptyList(),
    val schedules: List<RecurringExpense> = emptyList(),
    val obligations: List<Obligation> = emptyList(),
    val goals: List<SavingGoal> = emptyList(),
    val preferences: PlanPreferences = PlanPreferences()
)

class PlanningRepository(private val db: LedgerDatabase) {
    val dao = db.planning()
    private val ledger = db.ledger()
    val state: Flow<PlanningState> = combine(
        combine(dao.categories(), dao.rules(), dao.budgets(), dao.schedules(), dao.obligations()) {
                categories, rules, budgets, schedules, obligations ->
            PlanningState(categories, rules, budgets, schedules, obligations)
        }, dao.goals(), dao.preferences()
    ) { plan, goals, prefs -> plan.copy(goals = goals, preferences = prefs ?: PlanPreferences()) }

    suspend fun refresh(today: LocalDate = LocalDate.now()) = db.withTransaction { generate(today) }

    private suspend fun generate(today: LocalDate) {
        val pay = dao.currentPreferences()?.nextPayDay?.let(LocalDate::ofEpochDay)
        val end = maxOf(today.plusDays(35), pay ?: today).coerceAtMost(today.plusDays(366))
        for (schedule in dao.activeSchedules()) {
            val anchor = LocalDate.ofEpochDay(schedule.anchorDay)
            val start = schedule.generatedThrough?.let { LocalDate.ofEpochDay(it + 1) } ?: anchor
            val last = schedule.endsBeforeDay?.let { minOf(end, LocalDate.ofEpochDay(it - 1)) } ?: end
            if (start > last) continue
            val excluded = dao.excludedDays(schedule.id, start.toEpochDay(), last.toEpochDay()).toHashSet()
            val dueDates = occurrences(anchor, schedule.frequency, start, last).filter { it.toEpochDay() !in excluded }
            if (dueDates.isNotEmpty()) dao.insertObligations(dueDates.map { due ->
                Obligation(scheduleId = schedule.id, name = schedule.name, cents = schedule.cents,
                    dueDay = due.toEpochDay(), accountId = schedule.accountId)
            })
            dao.advanceSchedule(schedule.id, last.toEpochDay())
        }
    }

    suspend fun saveSchedule(schedule: RecurringExpense, today: LocalDate = LocalDate.now()) = db.withTransaction {
        val start = schedule.anchorDay
        val previous = if (schedule.id == 0L) null else dao.schedule(schedule.id)
        if (schedule.id != 0L && (previous == null || previous.retired)) {
            throw PlanningConflict("La programación ya no está disponible.")
        }
        if (schedule.name.isBlank() || schedule.cents <= 0 || !ledger.accountExists(schedule.accountId) ||
            (start != previous?.anchorDay && start !in today.minusDays(366).toEpochDay()..today.plusDays(366).toEpochDay())
        ) throw PlanningConflict("Revisá el nombre, la cuenta, el importe y el primer vencimiento.")
        val day = today.toEpochDay()
        val active = previous?.active ?: schedule.active
        if (previous != null && active) dao.clearFuture(schedule.id, day)
        dao.saveSchedule(schedule.copy(active = active, endsBeforeDay = previous?.endsBeforeDay,
            pausedFromDay = previous?.pausedFromDay,
            generatedThrough = previous?.let { if (active) day - 1 else it.generatedThrough }))
        generate(today)
    }

    suspend fun setScheduleActive(id: Long, active: Boolean, today: LocalDate = LocalDate.now()) = db.withTransaction {
        val schedule = dao.schedule(id)?.takeUnless { it.retired }
            ?: throw PlanningConflict("La programación ya no está disponible.")
        if (schedule.active == active) return@withTransaction
        val day = today.toEpochDay()
        if (active && schedule.endsBeforeDay?.let { it <= day } == true) {
            throw PlanningConflict("Esta programación ya terminó.")
        }
        if (!active) dao.clearFuture(id, day + 1)
        dao.saveSchedule(schedule.copy(active = active, pausedFromDay = if (active) null else day + 1,
            generatedThrough = if (active) day - 1 else schedule.generatedThrough))
        if (active) generate(today)
    }

    suspend fun editObligation(id: Long, name: String, cents: Long, day: Long, accountId: Long) = db.withTransaction {
        val current = dao.obligation(id) ?: throw PlanningConflict("El vencimiento ya no está disponible.")
        val schedule = checkNotNull(dao.schedule(current.scheduleId))
        if (name.isBlank() || cents <= 0 || !ledger.accountExists(accountId)) {
            throw PlanningConflict("Revisá el nombre, el importe y la cuenta.")
        }
        if (current.paymentEntryId != null && (cents != current.cents || accountId != current.accountId)) {
            throw PlanningConflict("Desvinculá primero el pago para cambiar el importe o la cuenta.")
        }
        if (current.dueDay != day) {
            if (dao.onDate(current.scheduleId, day) != null ||
                dao.excludedDays(current.scheduleId, day, day).isNotEmpty() ||
                (schedule.retired || schedule.endsBeforeDay?.let { day >= it } == true ||
                    schedule.pausedFromDay?.let { day >= it } == true)) {
                throw PlanningConflict("La fecha ya está ocupada o queda fuera de la programación.")
            }
            dao.exclude(ObligationExclusion(current.scheduleId, current.dueDay))
        }
        dao.updateObligation(current.copy(name = name.trim(), cents = cents, dueDay = day,
            accountId = accountId, customized = true))
    }

    suspend fun removeObligation(id: Long, scope: ObligationRemoval) = db.withTransaction {
        val item = dao.obligation(id) ?: throw PlanningConflict("El vencimiento ya no está disponible.")
        val schedule = checkNotNull(dao.schedule(item.scheduleId))
        when (scope) {
            ObligationRemoval.THIS -> {
                dao.exclude(ObligationExclusion(item.scheduleId, item.dueDay))
                dao.deleteObligation(item)
            }
            ObligationRemoval.FROM_THIS -> {
                val cutoff = minOf(item.dueDay, schedule.endsBeforeDay ?: item.dueDay)
                dao.saveSchedule(schedule.copy(endsBeforeDay = cutoff))
                dao.removeUnpaidFrom(schedule.id, cutoff)
            }
            ObligationRemoval.SERIES -> retireSchedule(schedule)
        }
    }

    suspend fun removeSchedule(id: Long) = db.withTransaction {
        val schedule = dao.schedule(id)?.takeUnless { it.retired }
            ?: throw PlanningConflict("La programación ya no está disponible.")
        retireSchedule(schedule)
    }

    private suspend fun retireSchedule(schedule: RecurringExpense) {
        dao.removeUnpaidFrom(schedule.id, Long.MIN_VALUE)
        if (dao.hasObligations(schedule.id)) dao.saveSchedule(schedule.copy(active = false, retired = true))
        else dao.deleteSchedule(schedule)
    }

    suspend fun setPayDay(day: Long?, today: LocalDate = LocalDate.now()) = db.withTransaction {
        if (day != null && day !in today.toEpochDay()..today.plusDays(366).toEpochDay()) {
            throw PlanningConflict("Elegí una fecha de cobro dentro de los próximos 366 días.")
        }
        val prefs = dao.currentPreferences() ?: PlanPreferences()
        dao.savePreferences(prefs.copy(nextPayDay = day))
        generate(today)
    }

    suspend fun setAlerts(enabled: Boolean) = db.withTransaction {
        val prefs = dao.currentPreferences() ?: PlanPreferences()
        dao.savePreferences(prefs.copy(alertsEnabled = enabled))
    }

    suspend fun hasLinkedManualPayment(account: Long, day: Long, cents: Long): Boolean =
        ledger.hasLinkedManualExpense(account, day, cents)

    suspend fun saveEntry(entry: Entry, classificationText: String = entry.description,
        today: LocalDate = LocalDate.now()): Long = db.withTransaction {
        val existing = if (entry.id == 0L) null else {
            ledger.entry(entry.id) ?: throw PlanningConflict("El movimiento ya no está disponible.")
        }
        val linked = existing?.let { dao.linked(it.id) }
        val keepsPayment = linked != null && canPay(linked, entry)
        if (linked != null && !keepsPayment) dao.unlink(linked.id)

        val changedPayment = existing == null || existing.kind != entry.kind ||
            existing.accountId != entry.accountId || existing.cents != entry.cents || existing.day != entry.day
        val id = ledger.saveEntry(classified(entry, classificationText))
        if (entry.kind == Kind.EXPENSE && changedPayment && !keepsPayment) {
            generate(today)
            findAutomaticMatch(entry, id)?.let { dao.link(it.id, id) }
        }
        id
    }

    private suspend fun classified(entry: Entry, classificationText: String): Entry {
        val explicit = entry.categoryId?.let { dao.category(it) }
        val assigned = if (entry.kind == Kind.EXPENSE && explicit == null && entry.category.isBlank()) {
            val text = normalized(classificationText)
            dao.listRules().firstOrNull { rule ->
                val phrase = normalized(rule.phrase)
                phrase.isNotBlank() && phrase in text
            }?.let { dao.category(it.categoryId) }
        } else null
        val category = explicit ?: assigned
        return entry.copy(category = category?.name ?: entry.category, categoryId = category?.id)
    }

    private suspend fun findAutomaticMatch(entry: Entry, id: Long): Obligation? {
        val obligation = dao.matching(entry.accountId, entry.cents, entry.day - MATCH_DAYS,
            entry.day + MATCH_DAYS).singleOrNull() ?: return null
        if (dao.schedule(obligation.scheduleId)?.autoMatch != true) return null
        val other = ledger.paymentCandidates(obligation.accountId, obligation.cents,
            obligation.dueDay - MATCH_DAYS, obligation.dueDay + MATCH_DAYS).any { it.id != id }
        return obligation.takeUnless { other }
    }

    suspend fun linkPayment(obligationId: Long, entryId: Long) = db.withTransaction {
        val obligation = requireUnpaid(obligationId)
        val entry = ledger.entry(entryId)
        if (entry == null || !canPay(obligation, entry) || dao.linked(entryId) != null) {
            throw PlanningConflict("Elegí un gasto del mismo importe y cuenta que todavía esté libre.")
        }
        dao.link(obligationId, entryId)
    }

    suspend fun recordPayment(obligationId: Long, day: LocalDate = LocalDate.now()) = db.withTransaction {
        val obligation = requireUnpaid(obligationId)
        val date = day.toEpochDay()
        val possibleDuplicate = listOf(date, obligation.dueDay).distinct().any { center ->
            ledger.paymentCandidates(obligation.accountId, obligation.cents, center - MATCH_DAYS,
                center + MATCH_DAYS).isNotEmpty()
        }
        if (possibleDuplicate) {
            throw PlanningConflict("Hay un gasto coincidente. Usá Vincular gasto existente para evitar duplicarlo.")
        }
        val payment = Entry(accountId = obligation.accountId, periodKey = YearMonth.from(day).toString(),
            day = date, kind = Kind.EXPENSE, cents = obligation.cents, description = obligation.name, category = "",
            source = EntrySource.MANUAL)
        val id = ledger.saveEntry(classified(payment, payment.description))
        check(dao.link(obligationId, id) == 1)
    }

    suspend fun unlinkPayment(obligationId: Long) = db.withTransaction {
        dao.unlink(obligationId)
    }

    private suspend fun requireUnpaid(id: Long): Obligation = dao.obligation(id)?.takeIf { it.paymentEntryId == null }
        ?: throw PlanningConflict("La obligación ya está vinculada o dejó de estar disponible.")

    companion object {
        const val MATCH_DAYS = 3L
        fun canPay(obligation: Obligation, entry: Entry): Boolean =
            entry.kind == Kind.EXPENSE && entry.accountId == obligation.accountId && entry.cents == obligation.cents
    }
}
