package ar.milo.finanzas.privacy

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi

internal class DeviceAuthentication(
    private val context: Context,
    private val legacyLaunch: (Intent) -> Unit,
    private val authenticated: () -> Unit,
    private val showError: (String) -> Unit
) {
    private val keyguard get() = context.getSystemService(KeyguardManager::class.java)
    private var pending: CancellationSignal? = null

    fun available(): Boolean = if (Build.VERSION.SDK_INT >= 30) {
        context.getSystemService(BiometricManager::class.java).canAuthenticate(authenticators()) ==
            BiometricManager.BIOMETRIC_SUCCESS
    } else keyguard.isDeviceSecure

    fun prompt() {
        if (!available()) {
            showError("Configurá el bloqueo de pantalla del dispositivo para desbloquear MILO.")
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                cancel()
                val signal = CancellationSignal().also { pending = it }
                BiometricPrompt.Builder(context).setTitle("Desbloquear MILO FINANZAS")
                    .setSubtitle("Usá tu biometría o la credencial del dispositivo.")
                    .setAllowedAuthenticators(authenticators()).build()
                    .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (pending === signal) {
                                pending = null
                                authenticated()
                            }
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (pending !== signal) return
                            pending = null
                            if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                                errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                            ) showError("No se pudo autenticar. Volvé a intentarlo.")
                        }
                    })
            } else {
                @Suppress("DEPRECATION")
                val intent = keyguard.createConfirmDeviceCredentialIntent(
                    "Desbloquear MILO FINANZAS", "Ingresá la credencial del dispositivo."
                )
                if (intent != null) legacyLaunch(intent) else showError("La credencial del dispositivo no está disponible.")
            }
        } catch (_: RuntimeException) {
            showError("Android no pudo iniciar la autenticación.")
        }
    }

    fun cancel() {
        val signal = pending
        pending = null
        signal?.cancel()
    }

    @RequiresApi(30)
    private fun authenticators(): Int =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
}
