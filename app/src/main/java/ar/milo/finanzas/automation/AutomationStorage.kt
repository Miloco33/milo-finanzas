package ar.milo.finanzas.automation

import androidx.room.*
import ar.milo.finanzas.Account
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "financial_bindings",
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"],
        childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId")]
)
data class FinancialBinding(
    @PrimaryKey val packageName: String,
    val label: String,
    val signer: String,
    val accountId: Long,
    val profile: String?,
    @Embedded(prefix = "rule_") val rules: RecognitionRules = RecognitionRules(),
    val authorizedAt: Long = 0
)

enum class DetectionStatus(val label: String) {
    PENDING("Para revisar"), IMPORTED("Registrado"), RECONCILED("Conciliado"), DISCARDED("Descartado")
}

@Entity(
    tableName = "financial_detections",
    indices = [
        Index(value = ["referenceKey"], unique = true),
        Index(value = ["salaryEntryId"], unique = true),
        Index(value = ["status", "transferKey"]),
        Index("detectedAt")
    ]
)
data class FinancialDetection(
    @PrimaryKey val fingerprint: String,
    val referenceKey: String?,
    val transferKey: String?,
    val appLabel: String,
    val accountId: Long,
    val detectedAt: Long,
    val day: Long,
    val signal: FinancialSignal?,
    val cents: Long?,
    val reason: String,
    val status: DetectionStatus = DetectionStatus.PENDING,
    val salaryEntryId: Long? = null
)

@Dao
interface AutomationDao {
    @Query("SELECT * FROM financial_bindings ORDER BY label COLLATE NOCASE")
    fun bindings(): Flow<List<FinancialBinding>>

    @Query("SELECT * FROM financial_bindings WHERE packageName = :packageName")
    suspend fun binding(packageName: String): FinancialBinding?

    @Upsert suspend fun bind(binding: FinancialBinding)

    @Query("DELETE FROM financial_bindings WHERE packageName = :packageName")
    suspend fun unbind(packageName: String)

    @Query("SELECT * FROM financial_detections WHERE status = 'PENDING' ORDER BY detectedAt DESC")
    fun pending(): Flow<List<FinancialDetection>>

    @Query("SELECT * FROM financial_detections ORDER BY detectedAt DESC LIMIT 1")
    fun lastDetection(): Flow<FinancialDetection?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: FinancialDetection): Long

    @Update suspend fun update(event: FinancialDetection)

    @Query("SELECT * FROM financial_detections WHERE fingerprint = :id AND status = 'PENDING'")
    suspend fun pendingById(id: String): FinancialDetection?

    @Query("""
        SELECT * FROM financial_detections
        WHERE transferKey = :key AND status = 'PENDING' AND fingerprint != :id
          AND accountId != :accountId AND cents = :cents AND detectedAt BETWEEN :start AND :end
    """)
    suspend fun possibleCounterparts(key: String, id: String, accountId: Long, cents: Long,
        start: Long, end: Long): List<FinancialDetection>

    @Query("""
        SELECT * FROM financial_detections
        WHERE transferKey = :key AND status = 'RECONCILED' AND cents = :cents
          AND detectedAt BETWEEN :start AND :end
    """)
    suspend fun settledTransfers(key: String, cents: Long, start: Long, end: Long): List<FinancialDetection>

    @Query("SELECT EXISTS(SELECT 1 FROM financial_detections WHERE salaryEntryId = :entryId)")
    suspend fun salaryClaimed(entryId: Long): Boolean
}
