package ar.milo.finanzas.privacy

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ar.milo.finanzas.MiloApplication
import ar.milo.finanzas.ars
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LockDelay(val label: String, val millis: Long) {
    IMMEDIATE("Inmediatamente", 0), SHORT("30 segundos", 30_000),
    MINUTE("1 minuto", 60_000), LONG("5 minutos", 300_000)
}

data class PrivacySettings(
    val lockEnabled: Boolean = false,
    val delay: LockDelay = LockDelay.IMMEDIATE,
    val hideAmounts: Boolean = false,
    val blockCaptures: Boolean = false
) {
    val privateNotifications: Boolean get() = hideAmounts || lockEnabled
}

object PrivacyStore {
    private fun prefs(context: Context) = context.getSharedPreferences("privacy", Context.MODE_PRIVATE)

    fun read(context: Context): PrivacySettings {
        val prefs = prefs(context)
        val delay = LockDelay.entries.firstOrNull { it.name == prefs.getString("delay", null) }
        return PrivacySettings(prefs.getBoolean("lock", false), delay ?: LockDelay.IMMEDIATE,
            prefs.getBoolean("amounts", false), prefs.getBoolean("captures", false))
    }

    // SharedPreferences.edit de KTX devuelve Unit. La interfaz necesita saber si commit falló.
    @Suppress("UseKtx")
    fun write(context: Context, value: PrivacySettings): Boolean =
        prefs(context).edit().putBoolean("lock", value.lockEnabled)
            .putString("delay", value.delay.name).putBoolean("amounts", value.hideAmounts)
            .putBoolean("captures", value.blockCaptures).commit()
}

val LocalHideAmounts = staticCompositionLocalOf { false }

@Composable
fun displayArs(cents: Long): String = privateArs(cents, LocalHideAmounts.current)

internal fun privateArs(cents: Long, hidden: Boolean): String = if (hidden) "••••" else ars(cents)

internal fun locksAfter(delay: LockDelay, backgroundAt: Long, now: Long): Boolean =
    now < backgroundAt || now - backgroundAt >= delay.millis

enum class BackupMode { EXPORT, RESTORE }

sealed interface BackupUi {
    data object Idle : BackupUi
    data class Password(val uri: Uri, val mode: BackupMode) : BackupUi
    data class Working(val mode: BackupMode) : BackupUi
    data class Confirm(val summary: RestoreSummary) : BackupUi
}

class PrivacyViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MiloApplication
    private val settingsMutable = MutableStateFlow(PrivacyStore.read(app))
    val settings = settingsMutable.asStateFlow()
    private val lockedMutable = MutableStateFlow(settingsMutable.value.lockEnabled)
    val locked = lockedMutable.asStateFlow()
    private var backgroundAt: Long? = null
    private val backupMutable = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val backup = backupMutable.asStateFlow()
    private val feedbackMutable = MutableStateFlow<String?>(null)
    val feedback = feedbackMutable.asStateFlow()
    private var prepared: PreparedRestore? = null
    private var operation: Job? = null
    private var applying = false

    fun showMessage(message: String?) { feedbackMutable.value = message }

    fun update(next: PrivacySettings) {
        if (lockedMutable.value) return
        val old = settingsMutable.value
        if (!PrivacyStore.write(app, next)) {
            showMessage("No se pudieron guardar los ajustes de privacidad.")
            return
        }
        settingsMutable.value = next
        if (!old.privateNotifications && next.privateNotifications) {
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.activeNotifications.filter { it.notification.channelId == "planning_reminders" }
                .forEach { manager.cancel(it.tag, it.id) }
        }
        if (!old.lockEnabled && next.lockEnabled) lock()
    }

    fun onBackground(now: Long = SystemClock.elapsedRealtime()) {
        if (!settingsMutable.value.lockEnabled) return
        backgroundAt = now
        if (settingsMutable.value.delay == LockDelay.IMMEDIATE) lock()
    }

    fun onForeground(now: Long = SystemClock.elapsedRealtime()) {
        val stopped = backgroundAt
        backgroundAt = null
        if (settingsMutable.value.lockEnabled && stopped != null && locksAfter(settingsMutable.value.delay, stopped, now)) lock()
    }

    private fun lock() {
        lockedMutable.value = true
        feedbackMutable.value = null
        if (!applying && backupMutable.value !is BackupUi.Password) cancelBackup()
    }

    fun lockNow() {
        if (settingsMutable.value.lockEnabled) lock()
    }

    fun authenticated() {
        backgroundAt = null
        lockedMutable.value = false
        feedbackMutable.value = null
    }

    fun selectFile(uri: Uri?, mode: BackupMode) {
        if (uri != null && !applying) {
            cancelBackup()
            showMessage(null)
            backupMutable.value = BackupUi.Password(uri, mode)
        }
    }

    fun cancelBackup() {
        if (applying) return
        operation?.cancel()
        operation = null
        prepared = null
        backupMutable.value = BackupUi.Idle
    }

    fun submitPassword(password: CharArray) {
        val request = backupMutable.value as? BackupUi.Password
        if (lockedMutable.value || request == null || operation?.isActive == true) {
            password.fill('\u0000')
            return
        }
        feedbackMutable.value = null
        backupMutable.value = BackupUi.Working(request.mode)
        operation = viewModelScope.launch {
            try {
                val repo = BackupRepository(app.database)
                if (request.mode == BackupMode.EXPORT) {
                    repo.export(password) {
                        app.contentResolver.openOutputStream(request.uri, "wt") ?: throw IOException()
                    }
                    backupMutable.value = BackupUi.Idle
                    showMessage("Respaldo cifrado guardado.")
                } else {
                    val preview = repo.prepare(password) {
                        app.contentResolver.openInputStream(request.uri) ?: throw IOException()
                    }
                    prepared = preview
                    backupMutable.value = BackupUi.Confirm(preview.summary)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: BackupFailure) {
                backupMutable.value = request
                showMessage(error.message)
            } catch (_: Exception) {
                backupMutable.value = request
                showMessage("No se pudo acceder al archivo o completar la operación.")
            }
        }.also { job -> job.invokeOnCompletion { password.fill('\u0000') } }
    }

    fun confirmRestore() {
        val restore = prepared ?: return
        if (lockedMutable.value || applying) return
        applying = true
        prepared = null
        backupMutable.value = BackupUi.Working(BackupMode.RESTORE)
        operation = viewModelScope.launch {
            try {
                BackupRepository(app.database).restore(restore)
                showMessage("Respaldo restaurado. Volvé a autorizar las aplicaciones vinculadas.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: BackupFailure) {
                showMessage(error.message)
            } catch (_: Exception) {
                showMessage("El respaldo no se pudo restaurar. Los datos locales se conservaron.")
            } finally {
                applying = false
                backupMutable.value = BackupUi.Idle
            }
        }
    }
}
