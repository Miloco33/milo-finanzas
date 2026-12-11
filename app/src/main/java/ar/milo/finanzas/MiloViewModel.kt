package ar.milo.finanzas

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ar.milo.finanzas.automation.*
import ar.milo.finanzas.planning.*
import ar.milo.finanzas.privacy.LocalVault
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Context.preferences by preferencesDataStore("milo")
private val selectedMonth = stringPreferencesKey("selected_month")

enum class VaultStatus { OPENING, READY, FAILED }

class MiloApplication : Application() {
    private val startup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault = MutableStateFlow(VaultStatus.OPENING)
    val vaultStatus = vault.asStateFlow()
    val database by lazy { LocalVault.open(this) }
    val automation by lazy { AutomationRepository(database) }
    val planning by lazy { PlanningRepository(database) }

    override fun onCreate() {
        super.onCreate()
        openVault()
    }

    fun openVault() {
        vault.value = VaultStatus.OPENING
        startup.launch {
            vault.value = try {
                database
                VaultStatus.READY
            } catch (_: Exception) {
                VaultStatus.FAILED
            } catch (_: LinkageError) {
                VaultStatus.FAILED
            }
        }
    }
}

data class LedgerState(
    val accounts: List<Account> = emptyList(),
    val institutions: List<Institution> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val month: YearMonth = YearMonth.now()
) {
    val monthEntries get() = entries.filter { it.periodKey == month.toString() }
}

class MiloViewModel(private val app: Application) : AndroidViewModel(app) {
    private val milo = app as MiloApplication
    private val dao = milo.database.ledger()
    private val automation = milo.automation
    private val planning = milo.planning
    val plan = planning.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanningState())
    private val currentDay = MutableStateFlow(LocalDate.now())
    val today = currentDay.asStateFlow()
    val bindings = automation.dao.bindings()
    val pendingDetections = automation.dao.pending()
    val lastDetection = automation.dao.lastDetection()
    private val installed = MutableStateFlow<List<InstalledApp>>(emptyList())
    val installedApps = installed.asStateFlow()
    private val messagesChannel = Channel<String>(Channel.BUFFERED)
    val messages = messagesChannel.receiveAsFlow()

    private val monthFlow = app.preferences.data.catch { error ->
        if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw error
    }.map { preferences ->
        preferences[selectedMonth]?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.now()
    }

    val state = combine(dao.accounts(), dao.institutions(), dao.entries(), monthFlow, ::LedgerState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LedgerState())

    fun select(month: YearMonth) = write { app.preferences.edit { it[selectedMonth] = month.toString() } }

    fun save(account: Account) = write { dao.saveAccount(account) }
    fun save(institution: Institution) = write { dao.saveInstitution(institution) }
    fun save(entry: Entry, onSaved: () -> Unit = {}) = write {
        automation.saveManual(entry)
        onSaved()
        scheduleAlertCheck()
    }

    fun delete(account: Account) = write("Esta cuenta tiene movimientos asociados.") { dao.deleteAccount(account) }
    fun delete(institution: Institution) = write("Esta entidad tiene cuentas asociadas.") { dao.deleteInstitution(institution) }
    fun delete(entry: Entry) = write {
        val group = entry.transferGroup
        if (group == null) dao.deleteEntry(entry) else dao.deleteTransfer(group)
        scheduleAlertCheck()
    }

    fun refreshPlan() = write {
        val date = LocalDate.now()
        planning.refresh(date)
        currentDay.value = date
        scheduleAlertCheck()
    }

    private suspend fun scheduleAlertCheck() {
        PlanAlertScheduler.update(app, planning.dao.currentPreferences()?.alertsEnabled == true, checkNow = true)
    }

    fun editPlan(change: suspend PlanningRepository.() -> Unit, saved: () -> Unit = {}) = write(
        "Hay datos relacionados. Revisá la cuenta o el movimiento vinculado."
    ) {
        planning.change()
        saved()
        scheduleAlertCheck()
    }

    fun refreshInstalledApps() = write {
        installed.value = withContext(Dispatchers.IO) { installedLaunchableApps(app) }
    }

    fun bind(application: InstalledApp, accountId: Long, profile: String?, rules: RecognitionRules,
        onSaved: () -> Unit
    ) = write {
        val signer = withContext(Dispatchers.IO) { packageSigner(app.packageManager, application.packageName) }
            ?: throw ReviewConflict("La aplicación ya no está disponible.")
        automation.dao.bind(FinancialBinding(application.packageName, application.label, signer, accountId, profile, rules,
            System.currentTimeMillis()))
        onSaved()
    }

    fun unbind(packageName: String) = write { automation.dao.unbind(packageName) }

    fun confirmDetection(event: FinancialDetection, accountId: Long, day: Long, kind: Kind, cents: Long,
        description: String, category: String, counterpart: Long?, onSaved: () -> Unit
    ) = write {
        automation.confirm(event.fingerprint, accountId, day, kind, cents, description, category, counterpart)
        onSaved()
        scheduleAlertCheck()
    }

    fun discardDetection(event: FinancialDetection) = write { automation.discard(event.fingerprint) }

    fun export(uri: Uri, snapshot: LedgerState) = write {
        withContext(Dispatchers.IO) {
            val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("\uFEFFFecha;Tipo;Cuenta;Categoría;Descripción;Importe ARS\r\n")
                val names = snapshot.accounts.associate { it.id to it.name }
                for (entry in snapshot.monthEntries) {
                    val fields = listOf(LocalDate.ofEpochDay(entry.day).toString(), entry.kind.label,
                        csvText(names[entry.accountId].orEmpty()), csvText(entry.category),
                        csvText(entry.description), centsInput(entry.cents))
                    writer.write(fields.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" } + "\r\n")
                }
            }
        }
        messagesChannel.send("CSV exportado.")
    }

    private fun csvText(value: String): String =
        if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@') ||
            value.firstOrNull() in listOf('\t', '\r', '\n')) "'$value" else value

    private fun write(conflict: String = "No se pudo guardar el cambio.", action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (_: SQLiteConstraintException) {
                messagesChannel.send(conflict)
            } catch (_: IOException) {
                messagesChannel.send("No se pudo acceder al almacenamiento.")
            } catch (_: SecurityException) {
                messagesChannel.send("El almacenamiento seleccionado no está disponible.")
            } catch (error: ReviewConflict) {
                messagesChannel.send(error.message.orEmpty())
            } catch (error: PlanningConflict) {
                messagesChannel.send(error.message.orEmpty())
            }
        }
    }
}
