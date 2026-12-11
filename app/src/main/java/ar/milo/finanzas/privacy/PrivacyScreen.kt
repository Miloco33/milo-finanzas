package ar.milo.finanzas.privacy

import android.app.ActivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.milo.finanzas.Choice

@Composable
internal fun PrivacyScreen(model: PrivacyViewModel, modifier: Modifier = Modifier,
    authAvailable: () -> Boolean, chooseExport: () -> Unit, chooseRestore: () -> Unit, close: () -> Unit
) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val backup by model.backup.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var deleteStep by remember { mutableIntStateOf(0) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = { model.cancelBackup(); close() }) { Text("‹ Resumen") }
            Text("Privacidad", style = MaterialTheme.typography.headlineLarge)
            if (feedback != null && backup !is BackupUi.Password) {
                Text(feedback.orEmpty(), modifier = Modifier.padding(top = 8.dp))
            }
        }
        item {
            PrivacyCard("Acceso a MILO") {
                Toggle("Bloqueo de la interfaz", settings.lockEnabled) { enable ->
                    if (enable && !authAvailable()) {
                        model.showMessage("Configurá primero una credencial segura en los ajustes de Android.")
                    } else model.update(settings.copy(lockEnabled = enable))
                }
                if (settings.lockEnabled) {
                    Choice("Bloquear al salir", settings.delay.label, LockDelay.entries, { it.label }) {
                        model.update(settings.copy(delay = it))
                    }
                    TextButton(onClick = model::lockNow) { Text("Bloquear ahora") }
                }
                Toggle("Ocultar importes", settings.hideAmounts) { model.update(settings.copy(hideAmounts = it)) }
                Toggle("Bloquear capturas", settings.blockCaptures) { model.update(settings.copy(blockCaptures = it)) }
            }
        }
        item {
            PrivacyCard("Respaldos cifrados") {
                Text("Elegí un archivo y una contraseña para guardar o trasladar tus datos.")
                Button(onClick = chooseExport, enabled = backup == BackupUi.Idle) { Text("Crear respaldo cifrado") }
                OutlinedButton(onClick = chooseRestore, enabled = backup == BackupUi.Idle) { Text("Abrir respaldo cifrado") }
            }
        }
        item {
            PrivacyCard("Eliminar datos") {
                Text("Borra los datos locales de MILO. Los archivos exportados siguen en su ubicación.")
                TextButton(onClick = { deleteStep = 1 }, enabled = backup == BackupUi.Idle,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Eliminar todos los datos")
                }
            }
        }
    }

    when (val current = backup) {
        is BackupUi.Password -> PasswordDialog(current.mode, feedback, model::cancelBackup, model::submitPassword)
        is BackupUi.Confirm -> RestoreDialog(current.summary, model::cancelBackup, model::confirmRestore)
        is BackupUi.Working -> AlertDialog(onDismissRequest = {}, title = { Text(
            if (current.mode == BackupMode.EXPORT) "Cifrando respaldo" else "Procesando respaldo"
        ) }, text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
        BackupUi.Idle -> Unit
    }

    if (deleteStep == 1) AlertDialog(onDismissRequest = { deleteStep = 0 },
        title = { Text("¿Eliminar todos los datos?") },
        text = { Text("Se borrarán movimientos, cuentas, vínculos, planificación, configuración y la clave local.") },
        confirmButton = { TextButton(onClick = { deleteStep = 2 }) { Text("Continuar") } },
        dismissButton = { TextButton(onClick = { deleteStep = 0 }) { Text("Cancelar") } })
    if (deleteStep == 2) DeleteFinalDialog({ deleteStep = 0 }) {
        deleteStep = 0
        try {
            if (!ctx.getSystemService(ActivityManager::class.java).clearApplicationUserData()) {
                model.showMessage("Android no pudo iniciar el borrado.")
            }
        } catch (_: RuntimeException) {
            model.showMessage("Android no pudo iniciar el borrado.")
        }
    }
}

@Composable
private fun PrivacyCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = update),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun PasswordDialog(mode: BackupMode, error: String?, close: () -> Unit, submit: (CharArray) -> Unit) {
    var first by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val creating = mode == BackupMode.EXPORT
    val valid = if (creating) first.length >= 12 && first == repeated else first.isNotEmpty()
    AlertDialog(onDismissRequest = close,
        title = { Text(if (creating) "Contraseña del respaldo" else "Desbloquear respaldo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (creating) Text("Elegí una contraseña de al menos 12 caracteres. Guardala aparte del archivo.")
                OutlinedTextField(first, { first = it.take(256) }, label = { Text("Contraseña") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (creating) OutlinedTextField(repeated, { repeated = it.take(256) },
                    label = { Text("Repetir contraseña") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = {
            val password = first.toCharArray()
            first = ""
            repeated = ""
            submit(password)
        }) { Text(if (creating) "Cifrar y guardar" else "Verificar archivo") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

@Composable
private fun RestoreDialog(summary: RestoreSummary, close: () -> Unit, restore: () -> Unit) {
    var accepted by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("Confirmar restauración") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("El respaldo contiene ${summary.accounts} cuenta(s), ${summary.entries} movimiento(s) y ${summary.obligations} obligación(es).")
                Text("La restauración reemplaza todos los datos locales. Hay ${summary.currentEntries} movimiento(s) en esta instalación.")
                if (summary.currentEntries > 0) Text("Podés cancelar y respaldar primero tus datos actuales.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                    Text("Reemplazar los datos locales")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = accepted, onClick = restore) { Text("Restaurar respaldo") }
        }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

@Composable
private fun DeleteFinalDialog(close: () -> Unit, erase: () -> Unit) {
    var word by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("Confirmación final") },
        text = {
            Column {
                Text("Escribí ELIMINAR para confirmar el borrado definitivo en este dispositivo.")
                OutlinedTextField(word, { word = it.take(16) }, label = { Text("Confirmación") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = word.trim() == "ELIMINAR", onClick = erase,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text("Eliminar definitivamente")
        } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}
