package ar.milo.finanzas

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.room.Room
import ar.milo.finanzas.automation.*
import ar.milo.finanzas.planning.*
import ar.milo.finanzas.statistics.*
import ar.milo.finanzas.privacy.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

class FinanceIntegrationRunner : Instrumentation() {
    private var mode: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("mode")
        start()
    }

    override fun onStart() {
        val log = StringBuilder()
        try {
            runBlocking {
                when (mode) {
                    "live" -> verifyLiveDelivery(log)
                    "audit-background" -> verifyBackgroundDelivery(log)
                    "planning-ui" -> verifyPlanningUi(log)
                    "statistics-ui" -> seedAndVerifyStatisticsUi(log)
                    "privacy-vault" -> verifyVaultAndArchive(log)
                    "privacy-restored" -> verifyRealRestore(log)
                    "maintenance-legacy-archive" -> verifyLegacyArchive(log)
                    "privacy-count" -> {
                        val db = (targetContext.applicationContext as MiloApplication).database
                        log.appendLine("PENDING_QA=${db.automation().pending().first().count { it.cents == 825L }}")
                    }
                    else -> {
                        verifyMigration()
                        verifyMigrationFromTwo()
                        verifyMigrationFromThree()
                        log.appendLine("PASS migraciones Room desde 1, 2 y 3 hasta 4 con datos de fases anteriores")
                        verifyAutomation(log)
                        verifyPlanning(log)
                        verifyObligationMaintenance(log)
                    }
                }
            }
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n${log}PASSED\n") })
        } catch (error: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", "\n${log}FAILED\n${error.stackTraceToString()}")
            })
        }
    }

    private suspend fun verifyMigration() {
        val ctx = targetContext
        val name = "integration-migration.db"
        ctx.deleteDatabase(name)
        try {
            val schema = context.assets.open("ar.milo.finanzas.LedgerDatabase/1.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            ctx.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (index in 0 until entities.length()) {
                    val entity = entities.getJSONObject(index)
                    val table = entity.getString("tableName")
                    old.execSQL(sql(entity, table))
                    val indices = entity.optJSONArray("indices")
                    if (indices != null) for (i in 0 until indices.length()) old.execSQL(sql(indices.getJSONObject(i), table))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                old.execSQL("INSERT INTO institutions(id,name) VALUES(4,'Entidad v1')")
                old.execSQL("INSERT INTO accounts(id,name,type,institutionId,openingCents) VALUES(9,'Cuenta v1','BANK',4,1250)")
                old.execSQL("INSERT INTO monthly_periods(`key`) VALUES('2026-12')")
                old.execSQL("""
                    INSERT INTO entries(id,accountId,periodKey,day,kind,cents,description,category,source,externalKey)
                    VALUES(19,9,'2026-12',20796,'SALARY',43210,'Sueldo v1','Trabajo','MANUAL',NULL)
                """.trimIndent())
                old.version = 1
            }
            withDatabase(name) { db ->
                val ledger = db.ledger()
                check(ledger.institutions().first().single() == Institution(4, "Entidad v1"))
                check(ledger.accounts().first().single() == Account(9, "Cuenta v1", AccountType.BANK, 4, 1250))
                val oldEntry = ledger.entries().first().single()
                check(oldEntry.id == 19L && oldEntry.description == "Sueldo v1" && oldEntry.cents == 43210L)
                check(oldEntry.category == "Trabajo" && oldEntry.source == EntrySource.MANUAL && oldEntry.transferGroup == null)
                check(db.automation().bindings().first().isEmpty())
                val repository = AutomationRepository(db)
                repository.saveManual(oldEntry.copy(description = "Editado v2"))
                check(ledger.entries().first().single().description == "Editado v2")
                ledger.deleteEntry(oldEntry)
                check(ledger.entries().first().isEmpty())
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    private fun sql(json: JSONObject, table: String): String =
        json.getString("createSql").replace("\${TABLE_NAME}", table)

    private suspend fun verifyMigrationFromTwo() {
        val ctx = targetContext
        val name = "integration-migration-v2.db"
        ctx.deleteDatabase(name)
        try {
            val schema = context.assets.open("ar.milo.finanzas.LedgerDatabase/2.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            ctx.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val tables = schema.getJSONArray("entities")
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    val nameInSchema = table.getString("tableName")
                    old.execSQL(sql(table, nameInSchema))
                    val indices = table.optJSONArray("indices")
                    if (indices != null) for (j in 0 until indices.length()) {
                        old.execSQL(sql(indices.getJSONObject(j), nameInSchema))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                old.execSQL("INSERT INTO accounts (id,name,type,openingCents) VALUES (51,'Cuenta v2','BANK',9000)")
                old.execSQL("INSERT INTO monthly_periods VALUES ('2026-12')")
                old.execSQL("""INSERT INTO entries
                    (id,accountId,periodKey,day,kind,cents,description,category,source,externalKey,transferGroup)
                    VALUES (52,51,'2026-12',20796,'EXPENSE',1000,'Pago notificado','Servicios','NOTIFICATION','v2-key',NULL)""")
                old.execSQL("""INSERT INTO financial_bindings
                    (packageName,label,signer,accountId,profile,rule_payments,rule_income,rule_outgoing,
                     rule_incoming,rule_recharge,rule_salary,authorizedAt)
                    VALUES ('fixture.v2','Emisor v2','firma',51,NULL,'ficticio','','','','','',0)""")
                old.execSQL("""INSERT INTO financial_detections
                    (fingerprint,appLabel,accountId,detectedAt,day,signal,cents,reason,status)
                    VALUES ('v2-key','Emisor v2',51,1,20796,'PAYMENT',1000,'Prueba v2','PENDING')""")
                old.version = 2
            }
            withDatabase(name) { db ->
                val entry = db.ledger().entries().first().single()
                check(entry.externalKey == "v2-key" && entry.category == "Servicios" && entry.categoryId == null)
                check(db.automation().binding("fixture.v2")?.rules?.payments == "ficticio")
                check(db.automation().pending().first().single().fingerprint == "v2-key")
                check(db.planning().obligations().first().isEmpty())
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    private suspend fun verifyMigrationFromThree() {
        val ctx = targetContext
        val name = "integration-migration-v3.db"
        ctx.deleteDatabase(name)
        try {
            val schema = context.assets.open("ar.milo.finanzas.LedgerDatabase/3.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            ctx.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val tables = schema.getJSONArray("entities")
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    val tableName = table.getString("tableName")
                    old.execSQL(sql(table, tableName))
                    val indices = table.optJSONArray("indices")
                    if (indices != null) for (j in 0 until indices.length()) {
                        old.execSQL(sql(indices.getJSONObject(j), tableName))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                old.execSQL("INSERT INTO accounts (id,name,type,openingCents) VALUES (1,'Cuenta v3','CASH',9000)")
                old.execSQL("INSERT INTO monthly_periods VALUES ('2026-12')")
                old.execSQL("""INSERT INTO entries
                    (id,accountId,periodKey,day,kind,cents,description,category,source)
                    VALUES (2,1,'2026-12',20796,'EXPENSE',1000,'Pago v3','','MANUAL')""")
                old.execSQL("""INSERT INTO recurring_expenses
                    (id,name,cents,anchorDay,frequency,accountId,autoMatch,active,generatedThrough)
                    VALUES (3,'Serie v3',1000,20796,'MONTHLY',1,1,1,20796)""")
                old.execSQL("""INSERT INTO obligations (id,scheduleId,name,cents,dueDay,accountId,paymentEntryId)
                    VALUES (4,3,'Vencimiento v3',1000,20796,1,2)""")
                old.version = 3
            }
            withDatabase(name) { db ->
                val plan = db.planning()
                val series = checkNotNull(plan.schedule(3))
                val obligation = checkNotNull(plan.obligation(4))
                check(series.active && !series.retired && series.endsBeforeDay == null && series.pausedFromDay == null)
                check(obligation.paymentEntryId == 2L && !obligation.customized)
                check(db.ledger().entry(2)?.cents == 1000L)
                check(plan.excludedDays(3, 20796, 20796).isEmpty())
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    private suspend fun verifyPlanning(log: StringBuilder) {
        val ctx = targetContext
        val name = "integration-planning.db"
        val today = LocalDate.now()
        val day = today.toEpochDay()
        val month = YearMonth.from(today).toString()
        val posted = today.atTime(12, 0).toInstant(ZoneOffset.UTC)
        ctx.deleteDatabase(name)
        try {
            withDatabase(name) { db ->
                val repo = PlanningRepository(db)
                val ledger = db.ledger()
                val incoming = AutomationRepository(db, ZoneOffset.UTC)
                val binding = FinancialBinding("fixture.plan", "Emisor", "firma", 1, null)
                ledger.saveAccount(Account(1, "Cuenta de prueba", AccountType.CASH, null, 100000))
                incoming.dao.bind(binding)
                repo.dao.saveCategory(ExpenseCategory(8, "Servicios", "S", 0xFF236D54))
                repo.dao.saveRule(ClassificationRule(9, "servicio", 8))
                repo.dao.saveRule(ClassificationRule(10, "pago realizado", 8))
                repo.dao.saveBudget(MonthlyBudget(month, 8, 10000))
                repo.setPayDay(today.plusDays(10).toEpochDay(), today)

                repo.dao.saveSchedule(RecurringExpense(11, "Servicio manual", 5000, day,
                    Frequency.MONTHLY, 1, true))
                repo.refresh(today)
                val open = repo.state.first()
                check(open.obligations.count { it.dueDay == day } == 1)
                check(projectionFor(LedgerState(accounts = ledger.accounts().first()), open, today).free == 95000L)
                val manual = Entry(accountId = 1, periodKey = month, day = day, kind = Kind.EXPENSE,
                    cents = 5000, description = "Servicio manual", category = "")
                incoming.saveManual(manual)
                val expense = ledger.entries().first().single()
                val firstDue = repo.dao.obligations().first().single { it.scheduleId == 11L && it.dueDay == day }
                check(firstDue.paymentEntryId == expense.id && expense.categoryId == 8L)
                check(incoming.process(binding, message(binding, "Pago realizado", "ARS 50,00",
                    "Referencia: plan-manual-01", posted), "manual-already") == ProcessingResult.PENDING)
                check(ledger.entries().first().size == 1)

                repo.dao.saveSchedule(RecurringExpense(12, "Servicio automático", 6000, day,
                    Frequency.ONCE, 1, true))
                val event = message(binding, "Pago realizado", "ARS 60,00", "Referencia: plan-auto-01", posted)
                check(incoming.process(binding, event, "auto") == ProcessingResult.IMPORTED)
                check(incoming.process(binding, event, "auto-retry") == ProcessingResult.DUPLICATE)
                val imported = ledger.entries().first().first { it.source == EntrySource.NOTIFICATION }
                val automatic = repo.dao.obligations().first().single { it.scheduleId == 12L }
                check(automatic.paymentEntryId == imported.id && imported.categoryId == 8L)
                check(budgetUsage(YearMonth.from(today), today, ledger.entries().first(), repo.state.first()).single().spent == 11000L)
                ledger.deleteEntry(imported)
                check(repo.dao.obligation(automatic.id)?.paymentEntryId == null)
                log.appendLine("PASS categoría, presupuesto, conciliación manual y automática, duda por duplicado y reapertura")

                repo.dao.saveSchedule(RecurringExpense(13, "Vincular", 7000, day, Frequency.ONCE, 1, false))
                repo.refresh(today)
                val link = repo.dao.obligations().first().single { it.scheduleId == 13L }
                val paidId = repo.saveEntry(manual.copy(cents = 7000), today = today)
                check(runCatching { repo.recordPayment(link.id, today) }.exceptionOrNull() is PlanningConflict)
                repo.linkPayment(link.id, paidId)
                check(repo.dao.obligation(link.id)?.paymentEntryId == paidId)

                val duplicate = message(binding, "Pago realizado", "ARS 70,00", "Referencia: plan-linked-qa", posted)
                check(incoming.process(binding, duplicate, "linked-manual-repeat") == ProcessingResult.PENDING)
                val review = incoming.dao.pending().first().single { it.cents == 7000L }
                check(runCatching {
                    incoming.confirm(review.fingerprint, 1, day, Kind.EXPENSE, 7000, "Repetido", "")
                }.exceptionOrNull() is ReviewConflict)
                check(ledger.entries().first().count { it.cents == 7000L } == 1)
                incoming.discard(review.fingerprint)

                repo.dao.saveSchedule(RecurringExpense(16, "Conciliación tras editar", 7750, day,
                    Frequency.ONCE, 1, true))
                repo.refresh(today)
                val editable = repo.saveEntry(manual.copy(cents = 7751), today = today)
                val edited = checkNotNull(ledger.entry(editable)).copy(cents = 7750)
                repo.saveEntry(edited, today = today)
                check(repo.dao.linked(editable)?.scheduleId == 16L)
                ledger.deleteEntry(edited)
                check(runCatching { repo.saveEntry(edited, today = today) }.exceptionOrNull() is PlanningConflict)
                check(ledger.entry(editable) == null)
                log.appendLine("PASS corrección de conciliación al editar, registro obsoleto y confirmación de pago duplicado")

                repo.dao.saveSchedule(RecurringExpense(14, "Pago único", 7250, day, Frequency.ONCE, 1, false))
                repo.refresh(today)
                val once = repo.dao.obligations().first().single { it.scheduleId == 14L }
                val success = coroutineScope {
                    val a = async { runCatching { repo.recordPayment(once.id, today) }.isSuccess }
                    val b = async { runCatching { repo.recordPayment(once.id, today) }.isSuccess }
                    listOf(a.await(), b.await()).count { it }
                }
                check(success == 1 && ledger.entries().first().count { it.cents == 7250L } == 1)
                repo.dao.saveGoal(SavingGoal(15, "Reserva", 9000, 8000, true))
                repo.setAlerts(true)
                repo.dao.recordAlert(PlanningAlert("test-reminder"))
            }
            withDatabase(name) { db ->
                val repo = PlanningRepository(db)
                repo.refresh(today)
                val persisted = repo.state.first()
                check(persisted.goals.single().reservedCents == 8000L)
                check(persisted.preferences.alertsEnabled && repo.dao.alertSent("test-reminder"))
                check(persisted.obligations.count { it.scheduleId == 14L } == 1)
                check(persisted.obligations.single { it.scheduleId == 14L }.paymentEntryId != null)
                log.appendLine("PASS vínculo sin duplicado, carrera de registro, recurrencia y persistencia de metas y alertas")
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    private suspend fun verifyPlanningUi(log: StringBuilder) {
        val app = targetContext.applicationContext as MiloApplication
        val plan = app.planning.state.first()
        val cue = plan.obligations.first { it.name == "Internet QA" && it.paymentEntryId != null }
        val entry = app.database.ledger().entry(checkNotNull(cue.paymentEntryId))
        check(entry?.cents == cue.cents && entry.kind == Kind.EXPENSE)
        check(plan.preferences.nextPayDay != null && plan.preferences.alertsEnabled)
        check(plan.budgets.any { it.categoryId == 0L })
        check(plan.categories.any { it.name == "Servicios QA" })
        log.appendLine("PASS persistencia de la planificación creada en la interfaz de Android 16")
    }

    private suspend fun verifyObligationMaintenance(log: StringBuilder) {
        val ctx = targetContext
        val file = "integration-obligation-maintenance.db"
        val today = LocalDate.of(2026, 12, 9)
        val first = today.toEpochDay()
        ctx.deleteDatabase(file)
        try {
            withDatabase(file) { db ->
                val repo = PlanningRepository(db)
                val ledger = db.ledger()
                val account = Account(71, "Cuenta", AccountType.CASH, null, 100000)
                ledger.saveAccount(account)
                val schedule = RecurringExpense(72, "Cuota", 5000, first, Frequency.WEEKLY, account.id, true)
                repo.dao.saveSchedule(schedule)
                repo.setPayDay(first + 28, today)
                fun due(offset: Long) = first + offset
                suspend fun find(offset: Long) =
                    repo.dao.obligations().first().single { it.dueDay == due(offset) && it.scheduleId == 72L }
                suspend fun committed(): Long = projectionFor(
                    LedgerState(accounts = listOf(account), entries = ledger.entries().first()), repo.state.first(), today
                ).committed
                repo.recordPayment(find(0).id, today)
                val initialPayment = ledger.entries().first().single()
                check(committed() == 20000L)
                repo.removeObligation(find(7).id, ObligationRemoval.THIS)
                check(committed() == 15000L)
                check(ledger.entries().first() == listOf(initialPayment))
                repo.editObligation(find(14).id, "Cuota corregida", 6000, due(16), account.id)
                repo.saveSchedule(schedule.copy(cents = 5500), today)
                repo.refresh(today)
                check(repo.dao.onDate(72, due(7)) == null && repo.dao.onDate(72, due(14)) == null)
                check(find(16).customized && find(16).cents == 6000L)
                repo.setScheduleActive(72, false, today)
                check(committed() == 0L)
                repo.setScheduleActive(72, true, today.plusDays(1))
                check(find(16).name == "Cuota corregida")
                check(repo.dao.onDate(72, due(7)) == null)
                repo.removeObligation(find(21).id, ObligationRemoval.FROM_THIS)
                repo.saveSchedule(schedule, today)
                repo.refresh(today.plusMonths(2))
                check(repo.dao.obligations().first().none { it.scheduleId == 72L && it.dueDay >= due(21) })
                check(committed() == 6000L)
                check(ledger.entries().first() == listOf(initialPayment))
                repo.removeObligation(find(16).id, ObligationRemoval.SERIES)
                check(committed() == 0L && repo.dao.schedules().first().isEmpty())
                check(find(0).paymentEntryId == initialPayment.id)
                check(ledger.entries().first() == listOf(initialPayment))
                check(runCatching { repo.saveSchedule(schedule, today) }.exceptionOrNull() is PlanningConflict)

                val one = schedule.copy(id = 73, cents = 6300, frequency = Frequency.ONCE)
                repo.dao.saveSchedule(one)
                repo.refresh(today)
                val item = repo.dao.obligations().first().single { it.scheduleId == 73L }
                repo.recordPayment(item.id, today)
                val withOneOffPayment = ledger.entries().first()
                repo.removeObligation(item.id, ObligationRemoval.THIS)
                repo.saveSchedule(one, today)
                check(repo.dao.obligations().first().none { it.scheduleId == 73L })
                check(ledger.entries().first() == withOneOffPayment)
                repo.removeSchedule(one.id)
                check(repo.dao.schedule(one.id) == null)

                val direct = schedule.copy(id = 74, cents = 7100)
                repo.dao.saveSchedule(direct)
                repo.refresh(today)
                val directDue = repo.dao.onDate(direct.id, first) ?: error("Falta el vencimiento de prueba")
                val prepaid = repo.dao.onDate(direct.id, due(14)) ?: error("Falta el vencimiento futuro")
                repo.recordPayment(directDue.id, today)
                repo.recordPayment(prepaid.id, today.plusDays(14))
                val beforeCutoff = ledger.entries().first()
                repo.removeObligation(checkNotNull(repo.dao.onDate(direct.id, due(7))).id, ObligationRemoval.FROM_THIS)
                check(repo.dao.onDate(direct.id, due(7)) == null)
                check(repo.dao.onDate(direct.id, due(14))?.paymentEntryId != null)
                check(ledger.entries().first() == beforeCutoff)
                repo.removeSchedule(direct.id)
                check(repo.dao.schedule(direct.id)?.retired == true)
                check(repo.dao.obligations().first().filter { it.scheduleId == direct.id }.map { it.id }.toSet() ==
                    setOf(directDue.id, prepaid.id))
                check(ledger.entries().first() == beforeCutoff)
            }
            withDatabase(file) { db ->
                val repo = PlanningRepository(db)
                repo.refresh(today.plusYears(1))
                val history = repo.dao.obligations().first()
                check(history.size == 3 && history.all { it.paymentEntryId != null })
                check(repo.dao.excludedDays(72, first, first + 30) == listOf(first + 7, first + 14))
                check(db.ledger().entries().first().size == 4)
                check(repo.dao.schedules().first().isEmpty())
            }
            log.appendLine("PASS tres alcances, exclusiones persistentes, edición, pausa, reactivación y proyección")
            log.appendLine("PASS historial exacto al quitar vencimientos, cortar una serie y borrar desde su tarjeta")
        } finally {
            ctx.deleteDatabase(file)
        }
    }

    private suspend fun verifyLegacyArchive(log: StringBuilder) {
        val path = targetContext.cacheDir.resolve("maintenance-schema3.milo")
        val db = Room.inMemoryDatabaseBuilder(targetContext, LedgerDatabase::class.java).build()
        try {
            val repo = BackupRepository(db)
            val password = "MiloPruebaLocal2026".toCharArray()
            val preview = try { repo.prepare(password) { path.inputStream() } }
                finally { password.fill('\u0000') }
            repo.restore(preview)
            check(db.ledger().entries().first().size == 9)
            check(db.planning().obligations().first().any { it.paymentEntryId != null && !it.customized })
            check(db.planning().schedules().first().all { !it.retired && it.endsBeforeDay == null })
            log.appendLine("PASS respaldo cifrado de v0.5.0 restaurado en esquema 4")
        } finally {
            db.close()
        }
    }

    private suspend fun seedAndVerifyStatisticsUi(log: StringBuilder) {
        verifyPlanningUi(log)
        val app = targetContext.applicationContext as MiloApplication
        val database = app.database
        val dao = database.ledger()
        val now = LocalDate.now()
        val month = YearMonth.from(now)
        val previous = month.minusMonths(1)
        dao.saveInstitution(Institution(90001, "Entidad Estadísticas QA"))
        dao.saveAccount(Account(90003, "Cuenta Estadísticas QA", AccountType.BANK, 90001, 0))
        dao.saveAccount(Account(90005, "Contraparte QA", AccountType.WALLET, null, 0))
        database.planning().saveCategory(ExpenseCategory(90004, "Transporte QA", "T", 0xFF285C9A))

        suspend fun seed(id: Long, date: LocalDate, kind: Kind, cents: Long, account: Long = 90003,
            category: Long? = null, pair: String? = null) {
            dao.saveEntry(Entry(id, account, YearMonth.from(date).toString(), date.toEpochDay(), kind,
                cents, "Datos de verificación", if (category == null) "" else "Transporte QA",
                transferGroup = pair, categoryId = category))
        }

        seed(90100, previous.atDay(1), Kind.SALARY, 320000)
        seed(90101, previous.atDay(1), Kind.EXPENSE, 60000, category = 90004)
        seed(90102, month.atDay(1), Kind.SALARY, 350000)
        seed(90103, month.atDay(1), Kind.EXPENSE, 70600, category = 90004)
        seed(90104, month.atDay(1), Kind.TRANSFER_OUT, 100000, pair = "stats-qa")
        seed(90105, month.atDay(1), Kind.TRANSFER_IN, 100000, 90005, pair = "stats-qa")
        val ledger = LedgerState(dao.accounts().first(), dao.institutions().first(), dao.entries().first(), month)
        val filter = StatisticsFilter(90003, 90001, "id:90004")
        val plan = app.planning.state.first()
        val report = statistics(ledger, plan, month, false, filter, now)
        check(report.flow == CashFlow(0, 70600L))
        check(report.balances.last().cents == 439400L)
        val comparison = checkNotNull(report.comparison)
        check(comparison.matchedDays && comparison.previous.expenses == 60000L)
        check(database.automation().pending().first().any { it.appLabel == "Emisor ficticio MILO" })
        log.appendLine("PASS actualización conserva planificación y detección. Room alimenta filtros, saldo y comparación.")
    }

    private suspend fun verifyVaultAndArchive(log: StringBuilder) {
        val app = targetContext.applicationContext as MiloApplication
        val db = app.database
        verifyPlanningUi(log)
        val path = app.getDatabasePath(LocalVault.DATABASE)
        val header = ByteArray(16)
        path.inputStream().use { check(it.read(header) == header.size) }
        check(!header.toString(Charsets.US_ASCII).startsWith("SQLite format 3"))
        check(!app.getDatabasePath("milo.db").exists())
        check(app.noBackupFilesDir.resolve("milo-vault-key").length() == 60L)
        check(db.ledger().entries().first().any { it.description == "Datos de verificación" })
        check(db.automation().pending().first().any { it.appLabel == "Emisor ficticio MILO" })
        log.appendLine("PASS conversión real de v0.4.0 a Room cifrado y retiro de la base en claro")

        val password = "Milo emulador prueba portátil".toCharArray()
        val removed = Institution(id = 9876541, name = "Contador de verificación")
        db.ledger().saveInstitution(removed)
        db.ledger().deleteInstitution(removed)
        val encrypted = ByteArrayOutputStream()
        BackupRepository(db).export(password) { encrypted }
        val bytes = encrypted.toByteArray()
        val fresh = "integration-portable-cipher.db"
        app.deleteDatabase(fresh)
        val independentPassphrase = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
        val target = Room.databaseBuilder(app, LedgerDatabase::class.java, fresh)
            .openHelperFactory(LocalVault.localFactory(independentPassphrase)).build()
        try {
            val repository = BackupRepository(target)
            check(runCatching {
                repository.prepare("contraseña errónea".toCharArray()) { ByteArrayInputStream(bytes) }
            }.exceptionOrNull() is BackupFailure)
            val corrupt = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            check(runCatching {
                repository.prepare(password) { ByteArrayInputStream(corrupt) }
            }.exceptionOrNull() is BackupFailure)
            val first = repository.prepare(password) { ByteArrayInputStream(bytes) }
            check(first.summary.currentEntries == 0)
            repository.restore(first)
            val oldEntries = db.ledger().entries().first()
            check(target.ledger().entries().first() == oldEntries)
            check(target.planning().obligations().first() == db.planning().obligations().first())
            target.openHelper.readableDatabase.query("SELECT seq FROM sqlite_sequence WHERE name = 'institutions'").use {
                check(it.moveToFirst() && it.getLong(0) >= removed.id)
            }
            val binding = target.automation().binding("ar.milo.finanzas.test")
            check(binding != null && binding.authorizedAt == REAUTHORIZATION_REQUIRED)
            check(target.automation().pending().first() == db.automation().pending().first())
            repository.restore(repository.prepare(password) { ByteArrayInputStream(bytes) })
            check(target.ledger().entries().first() == oldEntries)
            log.appendLine("PASS contraseña, corrupción, portabilidad con otra clave, reautorización y restauración sin duplicados")

            val beforeChange = repository.prepare(password) { ByteArrayInputStream(bytes) }
            target.ledger().saveInstitution(Institution(name = "Cambio posterior"))
            check(runCatching { repository.restore(beforeChange) }.exceptionOrNull() is BackupFailure)
            check(target.ledger().institutions().first().any { it.name == "Cambio posterior" })
            val current = repository.prepare(password) { ByteArrayInputStream(bytes) }
            val invalidRows = current.tables.map { table ->
                if (table.table.name != "entries") table else table.copy(rows = table.rows.map { row ->
                    row.mapIndexed { index, value ->
                        if (table.table.columns[index].name == "accountId") 987654321L else value
                    }
                })
            }
            check(runCatching {
                repository.restore(PreparedRestore(current.summary, invalidRows, current.destinationRevision))
            }.isFailure)
            check(target.ledger().institutions().first().any { it.name == "Cambio posterior" })
            check(target.ledger().entries().first() == oldEntries)
            log.appendLine("PASS revisión obsoleta y rollback total ante referencia inválida")

            val account = target.ledger().accounts().first().first()
            target.ledger().saveAccount(account.copy(openingCents = Long.MAX_VALUE))
            val extreme = ByteArrayOutputStream()
            repository.export(password) { extreme }
            check(runCatching {
                repository.prepare(password) { ByteArrayInputStream(extreme.toByteArray()) }
            }.exceptionOrNull() is BackupFailure)
            log.appendLine("PASS respaldo autenticado con un importe fuera de rango rechazado antes de escribir")
        } finally {
            target.close()
            independentPassphrase.fill(0)
            password.fill('\u0000')
            app.deleteDatabase(fresh)
        }
    }

    private suspend fun verifyRealRestore(log: StringBuilder) {
        val app = targetContext.applicationContext as MiloApplication
        verifyPlanningUi(log)
        val binding = checkNotNull(app.database.automation().binding("ar.milo.finanzas.test"))
        check(binding.authorizedAt == REAUTHORIZATION_REQUIRED)
        val installed = app.database.ledger().entries().first()
        check(installed.size >= 8)
        check(installed.map { it.id }.distinct().size == installed.size)
        check(installed.any { it.description == "Datos de verificación" })
        log.appendLine("PASS restauración vía archivo en una instalación recién creada")
    }

    private suspend fun withDatabase(name: String, verify: suspend (LedgerDatabase) -> Unit) {
        val db = Room.databaseBuilder(targetContext, LedgerDatabase::class.java, name).build()
        try {
            verify(db)
        } finally {
            db.close()
        }
    }

    private suspend fun verifyAutomation(log: StringBuilder) {
        val ctx = targetContext
        val dbName = "integration-automation.db"
        val whenPosted = Instant.parse("2026-12-09T18:00:00Z")
        val day = whenPosted.atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
        ctx.deleteDatabase(dbName)
        try {
            val first = FinancialBinding("fixture.first", "Primera", "firma", 41, "bna")
            val second = FinancialBinding("fixture.second", "Segunda", "firma", 42, null,
                RecognitionRules(income = "operación liquidada"))
            val retired = FinancialBinding("fixture.retired", "Retirada", "firma", 42, null)
            val payment = message(first, "Pago realizado", "ARS 1.000,00", "Referencia: ficticio-001", whenPosted)
            withDatabase(dbName) { db ->
                val repo = AutomationRepository(db, ZoneOffset.UTC)
                val ledger = db.ledger()
                ledger.saveAccount(Account(41, "Primera", AccountType.BANK, null, 200000))
                ledger.saveAccount(Account(42, "Segunda", AccountType.WALLET, null, 0))
                repo.dao.bind(first)
                repo.dao.bind(second)
                check(repo.process(retired, payment.copy(packageName = retired.packageName), "unauthorized") == ProcessingResult.IGNORED)
                check(repo.process(first, payment, "revoked") { false } == ProcessingResult.IGNORED)
                check(repo.process(first, payment.copy(body = "ARS 1.000,00\nCódigo de seguridad: 123456"), "secret") == ProcessingResult.IGNORED)
                check(repo.dao.lastDetection().first() == null)
                val results = coroutineScope {
                    val a = async { repo.process(first, payment, "delivery-1") }
                    val b = async { repo.process(first, payment, "delivery-1") }
                    listOf(a.await(), b.await()).toSet()
                }
                check(results == setOf(ProcessingResult.IMPORTED, ProcessingResult.DUPLICATE))
                check(ledger.entries().first().size == 1)
            }
            withDatabase(dbName) { db ->
                val repo = AutomationRepository(db, ZoneOffset.UTC)
                val ledger = db.ledger()
                check(repo.dao.binding(second.packageName) == second)
                check(repo.process(first, payment, "delivery-2") == ProcessingResult.DUPLICATE)
                check(repo.process(first, payment, "delivery-1") == ProcessingResult.DUPLICATE)
                log.appendLine("PASS autorización, filtro sensible, carrera, persistencia y deduplicación")

                val ref = "ID de transferencia: par-ficticio-001"
                val debit = message(first, "Transferencia enviada", "$ 500,00", ref, whenPosted)
                val credit = message(second, "Recarga acreditada", "$ 500,00", ref, whenPosted.plusSeconds(60))
                check(repo.process(first, debit, "transfer-1") == ProcessingResult.PENDING)
                check(repo.process(second, credit, "transfer-2") == ProcessingResult.RECONCILED)
                val entries = ledger.entries().first()
                check(entries.size == 3)
                val pair = entries.filter { it.transferGroup != null }
                check(pair.size == 2 && pair.map { it.transferGroup }.distinct().size == 1)
                check(pair.associate { it.accountId to it.kind } ==
                    mapOf(41L to Kind.TRANSFER_OUT, 42L to Kind.TRANSFER_IN))
                check(monthlyTotals(YearMonth.of(2026, 12), entries.map(Entry::amount)).expenses == 100000L)
                check(repo.dao.pending().first().isEmpty())
                check(repo.process(second, credit, "transfer-3") == ProcessingResult.DUPLICATE)

                val manualRef = "ID de transferencia: par-ficticio-002"
                val manualDebit = debit.copy(body = "$ 500,00\n$manualRef")
                check(repo.process(first, manualDebit, "manual-transfer") == ProcessingResult.PENDING)
                val review = repo.dao.pending().first().single()
                repo.confirm(review.fingerprint, 41, day, Kind.EXPENSE, 50000, "Propia", "", 42)
                check(repo.process(second, credit.copy(body = "$ 500,00\n$manualRef"), "manual-late") ==
                    ProcessingResult.RECONCILED)
                check(ledger.entries().first().count { it.transferGroup != null } == 4)
                log.appendLine("PASS pares internos, recarga, contraparte tardía y balance mensual")

                repo.saveManual(Entry(accountId = 41, periodKey = "2026-12", day = day,
                    kind = Kind.SALARY, cents = 123456, description = "Sueldo manual", category = "Trabajo"))
                check(repo.process(first, message(first, "Sueldo acreditado", "$ 1.234,56",
                    "Referencia: haberes-001", whenPosted), "salary") == ProcessingResult.RECONCILED)
                check(ledger.entries().first().count { it.kind == Kind.SALARY } == 1)

                val custom = message(second, "Operación liquidada", "ARS 5,00", "", whenPosted)
                check(repo.process(second, custom, "review-1") == ProcessingResult.PENDING)
                val toConfirm = repo.dao.pending().first().single()
                repo.confirm(toConfirm.fingerprint, 42, day, Kind.INCOME, 567, "Editado", "Otros")
                check(ledger.entries().first().any { it.description == "Editado" && it.cents == 567L })
                check(repo.process(second, custom, "review-2") == ProcessingResult.PENDING)
                val toDiscard = repo.dao.pending().first().single()
                repo.discard(toDiscard.fingerprint)
                check(repo.dao.pending().first().isEmpty())
                check(repo.process(second, custom, "review-2") == ProcessingResult.DUPLICATE)
                repo.dao.unbind(second.packageName)
                check(repo.process(second, custom, "after-unlink") == ProcessingResult.IGNORED)
                log.appendLine("PASS conciliación de sueldo, edición, confirmación, descarte y desvinculación")
            }
        } finally {
            ctx.deleteDatabase(dbName)
        }
    }

    private suspend fun verifyLiveDelivery(log: StringBuilder) {
        val database = (targetContext.applicationContext as MiloApplication).database
        val entries = database.ledger().entries().first()
        check(entries.count { it.source == EntrySource.NOTIFICATION && it.cents == 432109L } == 1)
        check(entries.any { it.source == EntrySource.MANUAL && it.kind == Kind.SALARY && it.cents == 100000L }) {
            "Debe conservarse el sueldo manual sembrado en Fase 1."
        }
        val pending = database.automation().pending().first()
        check(pending.count { it.cents == 825L && it.appLabel == "Emisor ficticio MILO" } == 1)
        check(pending.none { it.cents == 1000L })
        log.appendLine("PASS servicio Android con emisor sintético, duplicado, credencial descartada y sueldo manual conservado")
    }

    private suspend fun verifyBackgroundDelivery(log: StringBuilder) {
        val ctx = targetContext
        val app = ctx.applicationContext as MiloApplication
        val fixture = context.packageName
        val account = app.database.ledger().accounts().first().first()
        val automation = app.automation.dao
        val previous = automation.binding(fixture)
        val signer = checkNotNull(packageSigner(ctx.packageManager, fixture))
        check(NotificationAccess.granted(ctx))
        withTimeout(30_000) { NotificationAccess.connected.first { it } }
        val initial = automation.pending().first().map { it.fingerprint }.toSet()
        try {
            automation.bind(FinancialBinding(fixture, "Emisor de auditoría", signer, account.id, null,
                authorizedAt = System.currentTimeMillis()))
            ctx.startActivity(Intent().setComponent(ComponentName(fixture, NotificationFixtureActivity::class.java.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("scenario", "audit")
                .putExtra("sequence", (System.nanoTime() and Int.MAX_VALUE.toLong()).toInt()))
            val detected = withTimeout(30_000) {
                automation.pending().first { rows ->
                    rows.any { it.fingerprint !in initial && it.appLabel == "Emisor de auditoría" && it.cents == 987L }
                }
            }
            val event = detected.first {
                it.fingerprint !in initial && it.appLabel == "Emisor de auditoría" && it.cents == 987L
            }
            app.automation.discard(event.fingerprint)
            log.appendLine("PASS entrega Android sintética con el listener conectado y sin abrir la interfaz de MILO")
        } finally {
            if (previous == null) automation.unbind(fixture) else automation.bind(previous)
        }
    }

    private fun message(binding: FinancialBinding, title: String, amount: String, ref: String, posted: Instant) =
        AuthorizedFinancialMessage(binding.packageName, title, listOf(amount, ref).filter(String::isNotBlank).joinToString("\n"), posted)
}
