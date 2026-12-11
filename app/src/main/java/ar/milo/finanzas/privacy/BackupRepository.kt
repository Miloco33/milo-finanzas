package ar.milo.finanzas.privacy

import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import ar.milo.finanzas.AccountType
import ar.milo.finanzas.EntrySource
import ar.milo.finanzas.Kind
import ar.milo.finanzas.LedgerDatabase
import ar.milo.finanzas.MAX_AMOUNT_CENTS
import ar.milo.finanzas.automation.DetectionStatus
import ar.milo.finanzas.automation.FinancialSignal
import ar.milo.finanzas.planning.Frequency
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class ArchiveRows(val table: VaultTable, val rows: List<List<Any?>>)

data class RestoreSummary(val accounts: Int, val entries: Int, val obligations: Int, val currentEntries: Int)

class PreparedRestore internal constructor(
    val summary: RestoreSummary,
    internal val tables: List<ArchiveRows>,
    internal val destinationRevision: ByteArray
)

class BackupRepository(private val database: LedgerDatabase) {
    suspend fun export(password: CharArray, destination: () -> OutputStream) = withContext(Dispatchers.IO) {
        val plain = database.withTransaction {
            val buffer = BoundedBuffer(BackupCipher.MAX_PLAINTEXT)
            try {
                writeSnapshot(database.openHelper.readableDatabase, DataOutputStream(buffer))
                buffer.toByteArray()
            } finally {
                buffer.wipe()
            }
        }
        val encrypted = try {
            BackupCipher.encrypt(plain, password)
        } finally {
            plain.fill(0)
        }
        try {
            ensureActive()
            destination().use { it.write(encrypted) }
        } finally {
            encrypted.fill(0)
        }
    }

    suspend fun prepare(password: CharArray, source: () -> InputStream): PreparedRestore = withContext(Dispatchers.IO) {
        val encrypted = source().use(InputStream::readBackup)
        val plain = try {
            BackupCipher.decrypt(encrypted, password)
        } finally {
            encrypted.fill(0)
        }
        try {
            ensureActive()
            val target = database.withTransaction {
                val db = database.openHelper.readableDatabase
                Triple(VaultTables.readSchema(db), revision(db), count(db, "\"entries\""))
            }
            val tables = readSnapshot(plain, target.first)
            fun rows(name: String) = tables.first { it.table.name == name }.rows.size
            PreparedRestore(RestoreSummary(rows("accounts"), rows("entries"), rows("obligations"), target.third),
                tables, target.second)
        } finally {
            plain.fill(0)
        }
    }

    suspend fun restore(prepared: PreparedRestore) = database.withTransaction {
        val db = database.openHelper.writableDatabase
        if (!MessageDigest.isEqual(prepared.destinationRevision, revision(db))) {
            throw BackupFailure("Los datos locales cambiaron desde la revisión. Volvé a abrir el archivo para confirmar.")
        }
        if (prepared.tables.map { it.table } != VaultTables.readSchema(db)) {
            throw BackupFailure("El esquema del respaldo ya no coincide con esta instalación.")
        }
        prepared.tables.asReversed().forEach { db.execSQL("DELETE FROM ${it.table.quotedName}") }
        for ((table, rows) in prepared.tables) {
            if (table.name == "sqlite_sequence") db.execSQL("DELETE FROM sqlite_sequence")
            db.compileStatement(table.insertSql).use { insert ->
                val consent = if (table.name == "financial_bindings")
                    table.columns.indexOfFirst { it.name == "authorizedAt" } else -1
                for (row in rows) {
                    row.forEachIndexed { index, field ->
                        insert.bindCell(index + 1, if (index == consent) REAUTHORIZATION_REQUIRED else field)
                    }
                    insert.executeInsert()
                }
            }
        }
        VaultTables.checkIntegrity(db)
    }

    private fun revision(db: SupportSQLiteDatabase): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val discard = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        writeSnapshot(db, DataOutputStream(DigestOutputStream(discard, digest)))
        return digest.digest()
    }

    private fun writeSnapshot(db: SupportSQLiteDatabase, out: DataOutputStream) {
        val tables = VaultTables.readSchema(db)
        out.writeInt(VAULT_SCHEMA)
        out.writeInt(tables.size)
        var remaining = MAX_ROWS
        for (table in tables) {
            out.writeUTF(table.name)
            out.writeInt(table.columns.size)
            table.columns.forEach { out.writeUTF(it.name) }
            val rows = count(db, table.rowsFrom)
            if (rows > remaining) throw BackupFailure("El respaldo supera la cantidad de registros admitida.")
            remaining -= rows
            out.writeInt(rows)
            db.query("SELECT ${table.columnList} FROM ${table.rowsFrom} ORDER BY ${table.order}").use { cursor ->
                while (cursor.moveToNext()) {
                    table.columns.forEachIndexed { index, column ->
                        val value = cursor.cell(index, column)
                        out.writeBoolean(value != null)
                        when (value) {
                            is Long -> out.writeLong(value)
                            is String -> {
                                val bytes = value.toByteArray(Charsets.UTF_8)
                                try {
                                    if (bytes.size > MAX_TEXT) throw BackupFailure("Hay un campo demasiado grande.")
                                    out.writeInt(bytes.size)
                                    out.write(bytes)
                                } finally {
                                    bytes.fill(0)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun readSnapshot(bytes: ByteArray, schema: List<VaultTable>): List<ArchiveRows> {
        try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            val version = input.readInt()
            val storedSchema = when (version) {
                VAULT_SCHEMA -> schema
                3 -> schema.filterNot { it.name == "obligation_exclusions" }.map { table ->
                    val added = when (table.name) {
                        "recurring_expenses" -> setOf("endsBeforeDay", "retired", "pausedFromDay")
                        "obligations" -> setOf("customized")
                        else -> emptySet()
                    }
                    table.copy(columns = table.columns.filterNot { it.name in added })
                }
                else -> incompatible()
            }
            if (input.readInt() != storedSchema.size) incompatible()
            var remaining = MAX_ROWS
            val tables = storedSchema.map { table ->
                if (input.readUTF() != table.name || input.readInt() != table.columns.size) incompatible()
                table.columns.forEach { if (input.readUTF() != it.name) incompatible() }
                val rows = input.readInt()
                if (rows !in 0..remaining) incompatible()
                remaining -= rows
                ArchiveRows(table, List(rows) {
                    table.columns.map { column ->
                        when (input.readUnsignedByte()) {
                            0 -> if (column.required || column.pkOrder > 0) incompatible() else null
                            1 -> readCell(input, column).also { validate(table.name, column.name, it) }
                            else -> incompatible()
                        }
                    }
                })
            }
            if (input.read() != -1) incompatible()
            if (version == VAULT_SCHEMA) return tables
            val archived = tables.associateBy { it.table.name }
            return schema.map { current ->
                val old = archived[current.name]
                val positions = old?.table?.columns.orEmpty().mapIndexed { index, col -> col.name to index }.toMap()
                ArchiveRows(current, old?.rows.orEmpty().map { row ->
                    current.columns.map { col ->
                        val position = positions[col.name]
                        if (position != null) row[position] else if (col.required) 0L else null
                    }
                })
            }
        } catch (_: IOException) {
            incompatible()
        } catch (_: DateTimeException) {
            incompatible()
        }
    }

    private fun readCell(input: DataInputStream, column: VaultColumn): Any {
        if (column.integer) return input.readLong()
        val size = input.readInt()
        if (size !in 0..MAX_TEXT || size > input.available()) incompatible()
        val encoded = ByteArray(size)
        return try {
            input.readFully(encoded)
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(encoded)).toString()
        } catch (_: CharacterCodingException) {
            incompatible()
        } finally {
            encoded.fill(0)
        }
    }

    private fun validate(table: String, column: String, value: Any) {
        when {
            table == "sqlite_sequence" && column == "name" ->
                if (value !in VaultTables.autoTables) incompatible()
            table == "sqlite_sequence" && column == "seq" -> if ((value as Long) < 0) incompatible()
            column in dayColumns -> LocalDate.ofEpochDay(value as Long)
            column == "periodKey" || column == "month" || (table == "monthly_periods" && column == "key") ->
                YearMonth.parse(value as String)
            column in positiveAmounts -> if ((value as Long) !in 1..MAX_AMOUNT_CENTS) incompatible()
            column == "reservedCents" -> if ((value as Long) !in 0..MAX_AMOUNT_CENTS) incompatible()
            column == "openingCents" -> if ((value as Long) !in -MAX_AMOUNT_CENTS..MAX_AMOUNT_CENTS) incompatible()
            column in boolColumns -> if (value != 0L && value != 1L) incompatible()
            column == "id" -> if ((value as Long) <= 0 || (table == "plan_preferences" && value != 1L)) incompatible()
            else -> validEnums[table to column]?.let { if (value !in it) incompatible() }
        }
    }

    private fun count(db: SupportSQLiteDatabase, name: String): Int =
        db.query("SELECT COUNT(*) FROM $name").use {
            check(it.moveToFirst())
            it.getLong(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

    private fun incompatible(): Nothing = throw BackupFailure("El contenido del respaldo no es compatible con esta versión.")

    private companion object {
        const val MAX_TEXT = 64 * 1024
        const val MAX_ROWS = 100_000
        val dayColumns = setOf("day", "anchorDay", "dueDay", "nextPayDay", "generatedThrough", "endsBeforeDay", "pausedFromDay")
        val positiveAmounts = setOf("cents", "limitCents", "targetCents")
        val boolColumns = setOf("autoMatch", "active", "reserveInProjection", "alertsEnabled", "retired", "customized")
        val validEnums = mapOf(
            ("accounts" to "type") to AccountType.entries.map { it.name },
            ("entries" to "kind") to Kind.entries.map { it.name },
            ("entries" to "source") to EntrySource.entries.map { it.name },
            ("financial_detections" to "signal") to FinancialSignal.entries.map { it.name },
            ("financial_detections" to "status") to DetectionStatus.entries.map { it.name },
            ("recurring_expenses" to "frequency") to Frequency.entries.map { it.name }
        )
    }
}
