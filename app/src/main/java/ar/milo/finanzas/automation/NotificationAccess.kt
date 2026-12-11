package ar.milo.finanzas.automation

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import ar.milo.finanzas.MiloApplication
import ar.milo.finanzas.planning.PlanAlertScheduler
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object NotificationAccess {
    private val mutableConnected = MutableStateFlow(false)
    val connected = mutableConnected.asStateFlow()

    fun component(context: Context) = ComponentName(context, FinancialNotificationListener::class.java)

    fun granted(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 27) {
        context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(component(context))
    } else {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component(context) }
    }

    fun settingsIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= 30) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
            if (detail.resolveActivity(context.packageManager) != null) return detail
        }
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }

    internal fun setConnected(connected: Boolean) {
        mutableConnected.value = connected
    }
}

data class InstalledApp(val packageName: String, val label: String, val profile: ProviderProfile?)

@Suppress("DEPRECATION")
fun installedLaunchableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .asSequence().mapNotNull { it.activityInfo?.applicationInfo }.distinctBy { it.packageName }
        .filter { it.packageName != context.packageName && it.enabled }
        .map {
            val label = pm.getApplicationLabel(it).toString()
            InstalledApp(it.packageName, label, ProviderCatalog.fromLabel(label))
        }.sortedBy { normalized(it.label) }.toList()
}

fun appIcon(context: Context, packageName: String): Bitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(80, 80) }.getOrNull()

@Suppress("DEPRECATION")
internal fun packageSigner(pm: PackageManager, packageName: String): String? {
    val signers = try {
        if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
    } catch (_: PackageManager.NameNotFoundException) {
        return null
    }
    return signers?.map { fingerprint(it.toCharsString()) }?.sorted()
        ?.takeIf { it.isNotEmpty() }?.let { fingerprint(*it.toTypedArray()) }
}

class FinancialNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Keep Android deliveries in memory only. A bounded queue prevents an unbounded text backlog.
    private val deliveries = Channel<StatusBarNotification>(capacity = 64)
    private val repository get() = (application as MiloApplication).automation

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            for (delivery in deliveries) {
                try {
                    process(delivery)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Do not log message contents, package references, or credentials.
                    NotificationAccessErrors.mark()
                }
            }
        }
    }

    override fun onListenerConnected() {
        NotificationAccess.setConnected(true)
    }

    override fun onListenerDisconnected() {
        NotificationAccess.setConnected(false)
        while (deliveries.tryReceive().isSuccess) Unit
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!NotificationAccess.connected.value || sbn.user != Process.myUserHandle() || sbn.packageName == packageName) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (deliveries.trySend(sbn).isFailure) NotificationAccessErrors.mark()
    }

    private suspend fun process(sbn: StatusBarNotification) {
        if (!NotificationAccess.connected.value || !NotificationAccess.granted(this)) return
        val binding = repository.dao.binding(sbn.packageName) ?: return
        if (sbn.postTime < binding.authorizedAt) return
        if (packageSigner(packageManager, sbn.packageName) != binding.signer) return
        val notification = sbn.notification
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty()
        val otherText = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT),
            extras.getCharSequence(Notification.EXTRA_INFO_TEXT)
        )
        val visible = listOf(title, text, bigText) + lines + otherText
        if (visible.sumOf { it.length } > 12_000 || visible.any { hasSensitiveContent(it.toString()) }) return
        val body = bigText.ifBlank { lines.joinToString("\n").ifBlank { text } }
        if (title.length > 2_048 || body.length > 4_096) return
        if (!NotificationAccess.granted(this)) return
        val result = repository.process(binding, AuthorizedFinancialMessage(
            sbn.packageName, title, body, Instant.ofEpochMilli(sbn.postTime)
        ), fingerprint(sbn.key, sbn.postTime.toString())) {
            NotificationAccess.connected.value && NotificationAccess.granted(this)
        }
        if (result == ProcessingResult.IMPORTED) {
            val enabled = (application as MiloApplication).planning.dao.currentPreferences()?.alertsEnabled == true
            if (enabled) PlanAlertScheduler.update(this, enabled, checkNow = true)
        }
    }

    override fun onDestroy() {
        NotificationAccess.setConnected(false)
        deliveries.close()
        scope.cancel()
        super.onDestroy()
    }
}

object NotificationAccessErrors {
    private val mutable = MutableStateFlow(false)
    val occurred = mutable.asStateFlow()
    internal fun mark() { mutable.value = true }
}
