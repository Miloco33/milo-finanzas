package ar.milo.finanzas.privacy

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement

internal const val VAULT_SCHEMA = 4
internal const val REAUTHORIZATION_REQUIRED = Long.MAX_VALUE

internal data class VaultColumn(val name: String, val integer: Boolean, val required: Boolean, val pkOrder: Int)
internal data class VaultTable(val name: String, val columns: List<VaultColumn>) {
    val quotedName = quoted(name)
    val columnList = columns.joinToString(",") { quoted(it.name) }
    val order = columns.filter { it.pkOrder > 0 }.sortedBy { it.pkOrder }.joinToString(",") { quoted(it.name) }
    val insertSql = "INSERT INTO $quotedName ($columnList) VALUES (${columns.joinToString(",") { "?" }})"
    val rowsFrom = if (name == "sqlite_sequence") {
        "$quotedName WHERE name IN (${VaultTables.autoTables.joinToString(",") { "'$it'" }})"
    } else quotedName
}

private fun quoted(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

internal object VaultTables {
    // Parent tables precede their dependents. This allowlist excludes Room internals, device settings and keys.
    private val names = listOf(
        "institutions", "expense_categories", "accounts", "monthly_periods", "entries", "financial_bindings",
        "financial_detections", "classification_rules", "monthly_budgets", "recurring_expenses", "obligations",
        "obligation_exclusions", "saving_goals", "plan_preferences", "planning_alerts"
    )
    val autoTables = listOf("institutions", "expense_categories", "accounts", "entries", "classification_rules",
        "recurring_expenses", "obligations", "saving_goals")
    private val sequence = VaultTable("sqlite_sequence", listOf(
        VaultColumn("name", false, true, 1), VaultColumn("seq", true, true, 0)
    ))

    fun readSchema(db: SupportSQLiteDatabase): List<VaultTable> = names.map { name ->
        val columns = db.query("PRAGMA table_info(${quoted(name)})").use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val type = rows.getString(2)
                    check(type == "INTEGER" || type == "TEXT")
                    add(VaultColumn(rows.getString(1), type == "INTEGER", rows.getInt(3) != 0, rows.getInt(5)))
                }
            }
        }
        check(columns.isNotEmpty() && columns.any { it.pkOrder > 0 })
        VaultTable(name, columns)
    } + sequence

    fun transfer(source: SupportSQLiteDatabase, destination: SupportSQLiteDatabase) {
        val schema = readSchema(source)
        check(schema == readSchema(destination))
        for (table in schema) {
            // Explicit primary keys populate SQLite's counters. Preserve the higher historical counters too.
            if (table.name == "sqlite_sequence") destination.execSQL("DELETE FROM sqlite_sequence")
            destination.compileStatement(table.insertSql).use { statement ->
                source.query("SELECT ${table.columnList} FROM ${table.rowsFrom}").use { cursor ->
                    while (cursor.moveToNext()) {
                        for (i in table.columns.indices) {
                            statement.bindCell(i + 1, cursor.cell(i, table.columns[i]))
                        }
                        statement.executeInsert()
                    }
                }
            }
        }
    }

    fun checkIntegrity(db: SupportSQLiteDatabase) {
        db.query("PRAGMA quick_check(1)").use { check(it.moveToFirst() && it.getString(0) == "ok") }
        db.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) }
        for (table in autoTables) {
            val maxId = db.query("SELECT COALESCE(MAX(id), 0) FROM ${quoted(table)}").use {
                check(it.moveToFirst())
                it.getLong(0)
            }
            db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", arrayOf(table)).use {
                if (it.moveToFirst()) check(it.getLong(0) >= maxId && !it.moveToNext())
                else check(maxId == 0L)
            }
        }
    }
}

internal fun Cursor.cell(index: Int, column: VaultColumn): Any? =
    if (isNull(index)) null else if (column.integer) getLong(index) else getString(index)

internal fun SupportSQLiteStatement.bindCell(index: Int, value: Any?) {
    when (value) {
        null -> bindNull(index)
        is Long -> bindLong(index, value)
        is String -> bindString(index, value)
        else -> error("Tipo de celda incompatible")
    }
}
