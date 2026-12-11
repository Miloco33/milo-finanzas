package ar.milo.finanzas.planning

import androidx.room.*
import ar.milo.finanzas.Account
import ar.milo.finanzas.Entry
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "expense_categories")
data class ExpenseCategory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String,
    val color: Long
)

@Entity(tableName = "classification_rules",
    foreignKeys = [ForeignKey(entity = ExpenseCategory::class, parentColumns = ["id"],
        childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("categoryId")])
data class ClassificationRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phrase: String,
    val categoryId: Long
)

@Entity(tableName = "monthly_budgets", primaryKeys = ["month", "categoryId"])
data class MonthlyBudget(val month: String, val categoryId: Long, val limitCents: Long)

@Entity(tableName = "recurring_expenses",
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"],
        onDelete = ForeignKey.RESTRICT)],
    indices = [Index("accountId")])
data class RecurringExpense(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val cents: Long,
    val anchorDay: Long,
    val frequency: Frequency,
    val accountId: Long,
    val autoMatch: Boolean,
    val active: Boolean = true,
    val generatedThrough: Long? = null,
    val endsBeforeDay: Long? = null,
    @ColumnInfo(defaultValue = "0") val retired: Boolean = false,
    val pausedFromDay: Long? = null
)

@Entity(tableName = "obligations",
    foreignKeys = [
        ForeignKey(entity = RecurringExpense::class, parentColumns = ["id"], childColumns = ["scheduleId"],
            onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"],
            onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["paymentEntryId"],
            onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index(value = ["scheduleId", "dueDay"], unique = true), Index("accountId"),
        Index(value = ["paymentEntryId"], unique = true), Index("dueDay")])
data class Obligation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scheduleId: Long,
    val name: String,
    val cents: Long,
    val dueDay: Long,
    val accountId: Long,
    val paymentEntryId: Long? = null,
    @ColumnInfo(defaultValue = "0") val customized: Boolean = false
)

@Entity(tableName = "obligation_exclusions", primaryKeys = ["scheduleId", "dueDay"],
    foreignKeys = [ForeignKey(entity = RecurringExpense::class, parentColumns = ["id"],
        childColumns = ["scheduleId"], onDelete = ForeignKey.CASCADE)])
data class ObligationExclusion(val scheduleId: Long, val dueDay: Long)

@Entity(tableName = "saving_goals")
data class SavingGoal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetCents: Long,
    val reservedCents: Long,
    val reserveInProjection: Boolean
)

@Entity(tableName = "plan_preferences")
data class PlanPreferences(
    @PrimaryKey val id: Int = 1,
    val nextPayDay: Long? = null,
    val alertsEnabled: Boolean = false
)

@Entity(tableName = "planning_alerts")
data class PlanningAlert(@PrimaryKey val key: String)

@Dao
interface PlanDao {
    @Query("SELECT * FROM expense_categories ORDER BY name COLLATE NOCASE") fun categories(): Flow<List<ExpenseCategory>>
    @Query("SELECT * FROM expense_categories WHERE id = :id") suspend fun category(id: Long): ExpenseCategory?
    @Query("SELECT * FROM classification_rules ORDER BY id") fun rules(): Flow<List<ClassificationRule>>
    @Query("SELECT * FROM classification_rules ORDER BY id") suspend fun listRules(): List<ClassificationRule>
    @Query("SELECT * FROM monthly_budgets ORDER BY month DESC, categoryId") fun budgets(): Flow<List<MonthlyBudget>>
    @Query("SELECT * FROM recurring_expenses WHERE retired = 0 ORDER BY active DESC, name COLLATE NOCASE")
    fun schedules(): Flow<List<RecurringExpense>>
    @Query("SELECT * FROM recurring_expenses WHERE active = 1 AND retired = 0") suspend fun activeSchedules(): List<RecurringExpense>
    @Query("SELECT o.* FROM obligations o JOIN recurring_expenses r ON r.id = o.scheduleId WHERE " +
        VISIBLE + " ORDER BY o.dueDay, o.id") fun obligations(): Flow<List<Obligation>>
    @Query("SELECT o.* FROM obligations o JOIN recurring_expenses r ON r.id = o.scheduleId WHERE " +
        VISIBLE + " AND o.id = :id") suspend fun obligation(id: Long): Obligation?
    @Query("SELECT * FROM obligations WHERE scheduleId = :scheduleId AND dueDay = :day")
    suspend fun onDate(scheduleId: Long, day: Long): Obligation?
    @Query("SELECT * FROM obligations WHERE paymentEntryId = :entryId") suspend fun linked(entryId: Long): Obligation?
    @Query("SELECT o.* FROM obligations o JOIN recurring_expenses r ON r.id = o.scheduleId WHERE " + VISIBLE +
        " AND o.accountId = :account AND o.cents = :cents AND o.paymentEntryId IS NULL AND o.dueDay BETWEEN :start AND :end")
    suspend fun matching(account: Long, cents: Long, start: Long, end: Long): List<Obligation>
    @Query("SELECT * FROM saving_goals ORDER BY name COLLATE NOCASE") fun goals(): Flow<List<SavingGoal>>
    @Query("SELECT * FROM plan_preferences WHERE id = 1") fun preferences(): Flow<PlanPreferences?>
    @Query("SELECT * FROM plan_preferences WHERE id = 1") suspend fun currentPreferences(): PlanPreferences?

    @Upsert suspend fun saveCategory(category: ExpenseCategory)
    @Upsert suspend fun saveRule(rule: ClassificationRule)
    @Delete suspend fun deleteRule(rule: ClassificationRule)
    @Upsert suspend fun saveBudget(budget: MonthlyBudget)
    @Delete suspend fun deleteBudget(budget: MonthlyBudget)
    @Upsert suspend fun saveGoal(goal: SavingGoal)
    @Delete suspend fun deleteGoal(goal: SavingGoal)
    @Upsert suspend fun savePreferences(preferences: PlanPreferences)
    @Upsert suspend fun saveSchedule(schedule: RecurringExpense)
    @Delete suspend fun deleteSchedule(schedule: RecurringExpense)
    @Query("SELECT * FROM recurring_expenses WHERE id = :id") suspend fun schedule(id: Long): RecurringExpense?
    @Query("SELECT EXISTS(SELECT 1 FROM obligations WHERE scheduleId = :id)")
    suspend fun hasObligations(id: Long): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertObligations(obligations: List<Obligation>)
    @Query("UPDATE recurring_expenses SET generatedThrough = :day WHERE id = :id")
    suspend fun advanceSchedule(id: Long, day: Long)
    @Query("DELETE FROM obligations WHERE scheduleId = :scheduleId AND dueDay >= :day AND paymentEntryId IS NULL AND customized = 0")
    suspend fun clearFuture(scheduleId: Long, day: Long)
    @Query("DELETE FROM obligations WHERE scheduleId = :scheduleId AND dueDay >= :day AND paymentEntryId IS NULL")
    suspend fun removeUnpaidFrom(scheduleId: Long, day: Long)
    @Delete suspend fun deleteObligation(obligation: Obligation)
    @Update suspend fun updateObligation(obligation: Obligation)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun exclude(exclusion: ObligationExclusion)
    @Query("SELECT dueDay FROM obligation_exclusions WHERE scheduleId = :scheduleId AND dueDay BETWEEN :start AND :end")
    suspend fun excludedDays(scheduleId: Long, start: Long, end: Long): List<Long>
    @Query("UPDATE obligations SET paymentEntryId = :entryId WHERE id = :id AND paymentEntryId IS NULL")
    suspend fun link(id: Long, entryId: Long): Int
    @Query("UPDATE obligations SET paymentEntryId = NULL WHERE id = :id") suspend fun unlink(id: Long)
    @Query("SELECT EXISTS(SELECT 1 FROM planning_alerts WHERE `key` = :key)") suspend fun alertSent(key: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun recordAlert(alert: PlanningAlert)

    companion object {
        private const val VISIBLE = """(o.paymentEntryId IS NOT NULL OR
            (r.retired = 0 AND (r.endsBeforeDay IS NULL OR o.dueDay < r.endsBeforeDay)
            AND (r.pausedFromDay IS NULL OR o.dueDay < r.pausedFromDay)))"""
    }
}
