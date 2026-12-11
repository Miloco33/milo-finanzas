package ar.milo.finanzas.automation

import androidx.room.withTransaction
import ar.milo.finanzas.Entry
import ar.milo.finanzas.EntrySource
import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerDatabase
import ar.milo.finanzas.MAX_AMOUNT_CENTS
import ar.milo.finanzas.planning.PlanningRepository
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

internal fun fingerprint(vararg fields: String): String = MessageDigest.getInstance("SHA-256")
    .digest(fields.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8))
    .let { digest ->
        val hex = "0123456789abcdef"
        buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
    }

enum class ProcessingResult { IGNORED, DUPLICATE, PENDING, IMPORTED, RECONCILED }

class ReviewConflict(message: String) : IllegalStateException(message)

class AutomationRepository(private val db: LedgerDatabase, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val ledger = db.ledger()
    private val planning = PlanningRepository(db)
    val dao = db.automation()

    /** The platform adapter obtains this binding before reading text from the notification. */
    suspend fun process(
        binding: FinancialBinding,
        message: AuthorizedFinancialMessage,
        deliveryKey: String,
        stillAllowed: () -> Boolean = { true }
    ): ProcessingResult {
        if (message.packageName != binding.packageName || message.receivedAt.toEpochMilli() < binding.authorizedAt) {
            return ProcessingResult.IGNORED
        }
        val parsed = ProviderCatalog.parser(binding.profile, binding.rules).parse(message)
        if (parsed == ParseResult.Ignored) return ProcessingResult.IGNORED
        val candidate = when (parsed) {
            is ParseResult.Recognized -> parsed.candidate
            is ParseResult.Review -> parsed.candidate
            ParseResult.Ignored -> null
        }

        return db.withTransaction {
            if (!stillAllowed() || dao.binding(binding.packageName) != binding) return@withTransaction ProcessingResult.IGNORED
            val day = message.receivedAt.atZone(zone).toLocalDate().toEpochDay()
            val event = FinancialDetection(
                fingerprint(binding.packageName, deliveryKey),
                candidate?.reference?.let { fingerprint(binding.packageName, binding.accountId.toString(), it) },
                candidate?.sharedTransferReference?.takeIf { candidate.exact }?.let { fingerprint("transfer", it) },
                binding.label, binding.accountId, message.receivedAt.toEpochMilli(), day,
                candidate?.signal, candidate?.cents, reason(parsed)
            )
            if (dao.insert(event) == -1L) return@withTransaction ProcessingResult.DUPLICATE

            if (candidate?.signal == FinancialSignal.SALARY && parsed is ParseResult.Recognized) {
                val matches = manualSalaryMatches(event.accountId, day, candidate.cents)
                if (matches.size == 1 && !dao.salaryClaimed(matches.single().id)) {
                    dao.update(event.copy(status = DetectionStatus.RECONCILED, salaryEntryId = matches.single().id))
                    return@withTransaction ProcessingResult.RECONCILED
                }
            }
            if (event.transferKey != null && candidate != null && reconcileTransfer(event, candidate)) {
                return@withTransaction ProcessingResult.RECONCILED
            }
            if (parsed is ParseResult.Recognized &&
                (candidate?.signal == FinancialSignal.PAYMENT || candidate?.signal == FinancialSignal.CREDIT)
            ) {
                if (candidate.signal == FinancialSignal.PAYMENT &&
                    planning.hasLinkedManualPayment(event.accountId, day, candidate.cents)
                ) {
                    dao.update(event.copy(reason = "Ya hay un pago manual vinculado con ese importe y cuenta."))
                    return@withTransaction ProcessingResult.PENDING
                }
                save(event, event.accountId, day, candidate.signal.ledgerKind(), candidate.cents, candidate.signal.label,
                    classificationText = "${message.title}\n${message.body}")
                dao.update(event.copy(status = DetectionStatus.IMPORTED))
                return@withTransaction ProcessingResult.IMPORTED
            }
            ProcessingResult.PENDING
        }
    }

    private fun reason(parsed: ParseResult): String = when (parsed) {
        is ParseResult.Review -> parsed.reason
        is ParseResult.Recognized -> when (parsed.candidate.signal) {
            FinancialSignal.SALARY -> "Revisá si este sueldo ya está registrado."
            FinancialSignal.TOP_UP -> "Revisá si la recarga proviene de otra cuenta propia."
            FinancialSignal.TRANSFER_IN, FinancialSignal.TRANSFER_OUT ->
                "A la espera de una contraparte inequívoca o de tu confirmación."
            else -> "Importe y tipo reconocidos."
        }
        ParseResult.Ignored -> ""
    }

    private suspend fun reconcileTransfer(event: FinancialDetection, candidate: FinancialCandidate): Boolean {
        val key = event.transferKey ?: return false
        val signal = candidate.signal
        if (!signal.isTransferSide()) return false
        val dayMs = 86_400_000L
        val start = event.detectedAt - dayMs
        val end = event.detectedAt + dayMs
        val groups = dao.settledTransfers(key, candidate.cents, start, end).mapNotNull {
            ledger.transferGroupFor(it.fingerprint)
        }.distinct()
        if (groups.size == 1 && ledger.transferLegs(groups.single()).any {
                it.accountId == event.accountId && it.kind.outgoing == (signal == FinancialSignal.TRANSFER_OUT) &&
                    it.cents == candidate.cents
            }) {
            dao.update(event.copy(status = DetectionStatus.RECONCILED))
            return true
        }
        if (groups.isNotEmpty()) return false
        val matches = dao.possibleCounterparts(key, event.fingerprint, event.accountId, candidate.cents, start, end).filter {
            it.signal?.isTransferSide() == true && (it.signal == FinancialSignal.TRANSFER_OUT) !=
                (signal == FinancialSignal.TRANSFER_OUT) && ledger.accountExists(it.accountId)
        }
        val other = matches.singleOrNull() ?: return false
        val group = fingerprint("pair", event.fingerprint, other.fingerprint)
        val outgoing = if (signal == FinancialSignal.TRANSFER_OUT) event else other
        val incoming = if (outgoing == event) other else event
        val day = maxOf(outgoing.day, incoming.day)
        save(outgoing, outgoing.accountId, day, Kind.TRANSFER_OUT, candidate.cents, "Transferencia propia", group)
        save(incoming, incoming.accountId, day, Kind.TRANSFER_IN, candidate.cents, "Transferencia propia", group)
        dao.update(event.copy(status = DetectionStatus.RECONCILED))
        dao.update(other.copy(status = DetectionStatus.RECONCILED))
        return true
    }

    suspend fun confirm(id: String, accountId: Long, day: Long, kind: Kind, cents: Long,
        description: String, category: String, ownCounterpart: Long? = null
    ) = db.withTransaction {
        val event = dao.pendingById(id) ?: return@withTransaction
        if (!ledger.accountExists(accountId)) throw ReviewConflict("Elegí una cuenta existente.")
        if (kind !in Kind.manual || cents !in 1..MAX_AMOUNT_CENTS) throw ReviewConflict("Revisá el tipo y el importe.")
        if (ownCounterpart != null) {
            if (kind == Kind.SALARY || ownCounterpart == accountId || !ledger.accountExists(ownCounterpart)) {
                throw ReviewConflict("Elegí dos cuentas distintas para la transferencia propia.")
            }
            val group = fingerprint("review-transfer", id)
            val outgoing = kind == Kind.EXPENSE
            save(event, accountId, day, if (outgoing) Kind.TRANSFER_OUT else Kind.TRANSFER_IN,
                cents, description, group, category)
            val paired = event.copy(fingerprint = fingerprint("review-counterpart", id))
            save(paired, ownCounterpart, day, if (outgoing) Kind.TRANSFER_IN else Kind.TRANSFER_OUT,
                cents, description, group, category)
            val preservesTransfer = accountId == event.accountId && cents == event.cents &&
                event.signal?.isTransferSide() == true && outgoing == (event.signal == FinancialSignal.TRANSFER_OUT)
            dao.update(event.copy(status = DetectionStatus.RECONCILED,
                transferKey = event.transferKey.takeIf { preservesTransfer }))
            if (preservesTransfer && event.transferKey != null) {
                val window = 86_400_000L
                val otherEvent = dao.possibleCounterparts(event.transferKey, id, accountId, cents,
                    event.detectedAt - window, event.detectedAt + window).filter {
                    it.accountId == ownCounterpart && it.signal?.isTransferSide() == true &&
                        (it.signal == FinancialSignal.TRANSFER_OUT) != outgoing
                }.singleOrNull()
                if (otherEvent != null) dao.update(otherEvent.copy(status = DetectionStatus.RECONCILED))
            }
            return@withTransaction
        }
        if (kind == Kind.SALARY) {
            val matches = ledger.salaries(accountId, cents, day - 3, day + 3, 0)
            if (matches.size > 1) throw ReviewConflict("Hay varios sueldos coincidentes. Revisalos en Movimientos.")
            if (matches.size == 1) {
                val match = matches.single()
                if (dao.salaryClaimed(match.id)) {
                    dao.update(event.copy(status = DetectionStatus.DISCARDED))
                } else dao.update(event.copy(status = DetectionStatus.RECONCILED, salaryEntryId = match.id))
                return@withTransaction
            }
        }
        if (event.signal == FinancialSignal.PAYMENT && kind == Kind.EXPENSE &&
            planning.hasLinkedManualPayment(accountId, day, cents)
        ) {
            throw ReviewConflict("Ese pago ya tiene un gasto manual vinculado. Revisá el movimiento antes de confirmarlo.")
        }
        save(event, accountId, day, kind, cents, description, category = category)
        dao.update(event.copy(status = DetectionStatus.IMPORTED))
    }

    suspend fun discard(id: String) = db.withTransaction {
        dao.pendingById(id)?.let { dao.update(it.copy(status = DetectionStatus.DISCARDED)) }
    }

    suspend fun saveManual(entry: Entry) = db.withTransaction {
        if (entry.transferGroup != null || entry.kind.internalTransfer) {
            throw ReviewConflict("Las transferencias propias se gestionan como un par.")
        }
        if (entry.kind == Kind.SALARY && entry.source == EntrySource.MANUAL) {
            val existing = ledger.salaries(entry.accountId, entry.cents, entry.day - 3, entry.day + 3, entry.id)
            if (existing.any { it.source == EntrySource.NOTIFICATION }) {
                throw ReviewConflict("Ya existe un sueldo de notificación con ese importe y una fecha cercana.")
            }
        }
        planning.saveEntry(entry.copy(periodKey = period(entry.day)))
    }

    private suspend fun manualSalaryMatches(accountId: Long, day: Long, cents: Long) =
        ledger.salaries(accountId, cents, day - 3, day + 3, 0).filter { it.source == EntrySource.MANUAL }

    private suspend fun save(event: FinancialDetection, accountId: Long, day: Long, kind: Kind,
        cents: Long, description: String, group: String? = null, category: String = "",
        classificationText: String = description
    ) {
        planning.saveEntry(Entry(accountId = accountId, periodKey = period(day), day = day, kind = kind,
            cents = cents, description = description, category = category,
            source = EntrySource.NOTIFICATION, externalKey = event.fingerprint, transferGroup = group),
            classificationText)
    }

    private fun period(day: Long) = YearMonth.from(LocalDate.ofEpochDay(day)).toString()
}

private fun FinancialSignal.isTransferSide(): Boolean =
    this == FinancialSignal.TRANSFER_OUT || this == FinancialSignal.TRANSFER_IN || this == FinancialSignal.TOP_UP

internal fun FinancialSignal.ledgerKind(): Kind = when (this) {
    FinancialSignal.PAYMENT, FinancialSignal.TRANSFER_OUT -> Kind.EXPENSE
    FinancialSignal.SALARY -> Kind.SALARY
    else -> Kind.INCOME
}
