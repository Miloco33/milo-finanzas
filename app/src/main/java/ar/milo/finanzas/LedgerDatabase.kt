package ar.milo.finanzas

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import ar.milo.finanzas.automation.AutomationDao
import ar.milo.finanzas.automation.FinancialBinding
import ar.milo.finanzas.automation.FinancialDetection
import ar.milo.finanzas.planning.*

enum class AccountType(val label: String) {
    BANK("Cuenta bancaria"), WALLET("Billetera virtual"), CASH("Efectivo")
}

@Entity(tableName = "institutions")
data class Institution(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "accounts",
    foreignKeys = [ForeignKey(entity = Institution::class, parentColumns = ["id"],
        childColumns = ["institutionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("institutionId")]
)
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    val institutionId: Long?,
    val openingCents: Long
)

@Entity(tableName = "monthly_periods")
data class MonthlyPeriod(@PrimaryKey val key: String)

enum class EntrySource { MANUAL, NOTIFICATION }

@Entity(
    tableName = "entries",
    foreignKeys = [
        ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"],
            onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = MonthlyPeriod::class, parentColumns = ["key"], childColumns = ["periodKey"],
            onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = ExpenseCategory::class, parentColumns = ["id"], childColumns = ["categoryId"],
            onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index("accountId"), Index("periodKey"), Index(value = ["externalKey"], unique = true),
        Index("transferGroup"), Index("categoryId")]
)
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val periodKey: String,
    val day: Long,
    val kind: Kind,
    val cents: Long,
    val description: String,
    val category: String,
    val source: EntrySource = EntrySource.MANUAL,
    val externalKey: String? = null,
    val transferGroup: String? = null,
    val categoryId: Long? = null
) {
    fun amount() = LedgerAmount(day, kind, cents)
}

@Dao
interface LedgerDao {
    @Query("SELECT * FROM institutions ORDER BY name COLLATE NOCASE") fun institutions(): Flow<List<Institution>>
    @Query("SELECT * FROM accounts ORDER BY name COLLATE NOCASE") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM entries ORDER BY day DESC, id DESC") fun entries(): Flow<List<Entry>>

    @Upsert suspend fun saveInstitution(value: Institution)
    @Upsert suspend fun saveAccount(value: Account)
    @Delete suspend fun deleteInstitution(value: Institution)
    @Delete suspend fun deleteAccount(value: Account)
    @Delete suspend fun deleteEntry(value: Entry)
    @Query("DELETE FROM entries WHERE transferGroup = :group") suspend fun deleteTransfer(group: String)
    @Query("SELECT * FROM entries WHERE transferGroup = :group")
    suspend fun transferLegs(group: String): List<Entry>
    @Query("SELECT transferGroup FROM entries WHERE externalKey = :key")
    suspend fun transferGroupFor(key: String): String?
    @Query("SELECT EXISTS(SELECT 1 FROM accounts WHERE id = :id)") suspend fun accountExists(id: Long): Boolean
    @Query("SELECT * FROM entries WHERE id = :id") suspend fun entry(id: Long): Entry?
    @Query("""
        SELECT e.* FROM entries AS e LEFT JOIN obligations AS o ON o.paymentEntryId = e.id
        WHERE e.kind = 'EXPENSE' AND e.accountId = :account AND e.cents = :cents
          AND e.day BETWEEN :start AND :end AND o.id IS NULL
    """)
    suspend fun paymentCandidates(account: Long, cents: Long, start: Long, end: Long): List<Entry>
    @Query("""
        SELECT EXISTS(SELECT 1 FROM entries e JOIN obligations o ON o.paymentEntryId = e.id
        WHERE e.accountId = :account AND e.day = :day AND e.cents = :cents AND e.source = 'MANUAL')
    """)
    suspend fun hasLinkedManualExpense(account: Long, day: Long, cents: Long): Boolean
    @Query("""
        SELECT * FROM entries WHERE kind = 'SALARY' AND accountId = :accountId AND cents = :cents
        AND day BETWEEN :start AND :end AND id != :exceptId
    """)
    suspend fun salaries(accountId: Long, cents: Long, start: Long, end: Long, exceptId: Long): List<Entry>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun ensurePeriod(value: MonthlyPeriod)
    @Upsert suspend fun upsertEntry(value: Entry): Long

    @Transaction
    suspend fun saveEntry(value: Entry): Long {
        ensurePeriod(MonthlyPeriod(value.periodKey))
        val inserted = upsertEntry(value)
        return if (value.id == 0L) inserted else value.id
    }
}

@Database(
    entities = [Institution::class, Account::class, MonthlyPeriod::class, Entry::class,
        FinancialBinding::class, FinancialDetection::class, ExpenseCategory::class,
        ClassificationRule::class, MonthlyBudget::class, RecurringExpense::class, Obligation::class,
        SavingGoal::class, PlanPreferences::class, PlanningAlert::class, ObligationExclusion::class],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)]
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun automation(): AutomationDao
    abstract fun planning(): PlanDao
}
