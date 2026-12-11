package ar.milo.finanzas.planning

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import ar.milo.finanzas.Entry
import ar.milo.finanzas.MiloApplication
import ar.milo.finanzas.ars
import ar.milo.finanzas.privacy.PrivacyStore
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PlanReminder(val key: String, val title: String, val text: String)

fun planReminders(today: LocalDate, entries: List<Entry>, plan: PlanningState): List<PlanReminder> {
    val day = today.toEpochDay()
    val byId = entries.associateBy { it.id }
    val obligations = plan.obligations.filter { item ->
        item.dueDay <= day + 3 && (item.paymentEntryId?.let { byId[it]?.day } ?: Long.MAX_VALUE) > day
    }.map {
        val overdue = it.dueDay < day
        PlanReminder("obligation:${it.scheduleId}:${it.dueDay}:$overdue",
            if (overdue) "Obligación vencida" else "Vencimiento próximo", "${it.name} · ${ars(it.cents)}")
    }
    val limits = budgetUsage(YearMonth.from(today), today, entries, plan).mapNotNull { usage ->
        val threshold = budgetThreshold(usage.spent, usage.budget.limitCents)
        if (threshold == 0) return@mapNotNull null
        val label = plan.categories.firstOrNull { it.id == usage.budget.categoryId }?.name ?: "Presupuesto general"
        PlanReminder("budget:${usage.budget.month}:${usage.budget.categoryId}:$threshold",
            if (threshold == 100) "Límite de presupuesto alcanzado" else "Presupuesto al 80 %",
            "$label · ${ars(usage.spent)} de ${ars(usage.budget.limitCents)}")
    }
    return obligations + limits
}

object PlanAlertScheduler {
    private const val PERIODIC = 30_300
    private const val SOON = 30_301
    private const val CHANNEL = "planning_reminders"
    private val deliveryMutex = Mutex()

    fun hasPermission(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun update(context: Context, enabled: Boolean, checkNow: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!enabled) {
            scheduler.cancel(PERIODIC)
            scheduler.cancel(SOON)
            return
        }
        val component = ComponentName(context, PlanAlertJob::class.java)
        if (scheduler.getPendingJob(PERIODIC) == null) {
            scheduler.schedule(JobInfo.Builder(PERIODIC, component)
                .setPeriodic(6L * 60 * 60 * 1000).setPersisted(true).build())
        }
        if (checkNow && scheduler.getPendingJob(SOON) == null) {
            scheduler.schedule(JobInfo.Builder(SOON, component).setMinimumLatency(1_000).build())
        }
    }

    internal suspend fun deliver(app: MiloApplication) = deliveryMutex.withLock {
        val repo = app.planning
        if (repo.dao.currentPreferences()?.alertsEnabled != true || !hasPermission(app)) return@withLock
        val manager = app.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return@withLock
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Vencimientos y presupuestos",
            NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return@withLock

        val today = LocalDate.now()
        repo.refresh(today)
        val plan = repo.state.first()
        if (!plan.preferences.alertsEnabled) return@withLock
        val entries = app.database.ledger().entries().first()
        for (alert in planReminders(today, entries, plan)) {
            if (repo.dao.alertSent(alert.key)) continue
            if (repo.dao.currentPreferences()?.alertsEnabled != true || !hasPermission(app)) break
            val open = android.app.PendingIntent.getActivity(app, 0,
                android.content.Intent(app, ar.milo.finanzas.MainActivity::class.java),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            val privateContent = PrivacyStore.read(app).privateNotifications
            val notification = Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (privateContent) "Aviso de MILO FINANZAS" else alert.title)
                .setContentText(if (privateContent) "Abrí MILO para ver el detalle." else alert.text)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open)
                .setAutoCancel(true).build()
            manager.notify(alert.key, 1, notification)
            repo.dao.recordAlert(PlanningAlert(alert.key))
        }
    }
}

class PlanAlertJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        active[params.jobId] = scope.launch {
            val retry = try {
                PlanAlertScheduler.deliver(application as MiloApplication)
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
            withContext(Dispatchers.Main) {
                active.remove(params.jobId)
                jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
