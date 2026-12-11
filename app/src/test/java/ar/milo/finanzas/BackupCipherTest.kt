package ar.milo.finanzas

import ar.milo.finanzas.privacy.BackupCipher
import ar.milo.finanzas.privacy.BackupFailure
import ar.milo.finanzas.privacy.LockDelay
import ar.milo.finanzas.privacy.locksAfter
import org.junit.Assert.*
import org.junit.Test

class BackupCipherTest {
    private val password = "frase de prueba portátil QA".toCharArray()
    private val sample = "contenido sintético no exportable en claro".toByteArray()

    @Test fun portableRoundTripUsesFreshSaltAndNonce() {
        val first = BackupCipher.encrypt(sample, password)
        val second = BackupCipher.encrypt(sample, password)
        assertFalse(first.contentEquals(second))
        assertFalse(first.toString(Charsets.UTF_8).contains(sample.toString(Charsets.UTF_8)))
        assertArrayEquals(sample, BackupCipher.decrypt(first, password.copyOf()))
    }

    @Test fun wrongPasswordAndAuthenticatedCorruptionFail() {
        val sealed = BackupCipher.encrypt(sample, password)
        assertThrows(BackupFailure::class.java) {
            BackupCipher.decrypt(sealed, "contraseña diferente".toCharArray())
        }
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertThrows(BackupFailure::class.java) { BackupCipher.decrypt(tampered, password) }
        val editedHeader = sealed.copyOf().also { it[12] = (it[12].toInt() xor 1).toByte() }
        assertThrows(BackupFailure::class.java) { BackupCipher.decrypt(editedHeader, password) }
    }

    @Test fun invalidVersionTruncationAndWeakExportPasswordFail() {
        val sealed = BackupCipher.encrypt(sample, password)
        val future = sealed.copyOf().also { it[8] = 99 }
        assertThrows(BackupFailure::class.java) { BackupCipher.decrypt(future, password) }
        assertThrows(BackupFailure::class.java) { BackupCipher.decrypt(sealed.copyOf(20), password) }
        assertThrows(BackupFailure::class.java) { BackupCipher.encrypt(sample, "corta".toCharArray()) }
    }

    @Test fun backgroundTimeoutUsesElapsedTimeAndFailsClosedOnClockReset() {
        assertTrue(locksAfter(LockDelay.IMMEDIATE, 100, 100))
        assertFalse(locksAfter(LockDelay.SHORT, 1000, 30999))
        assertTrue(locksAfter(LockDelay.SHORT, 1000, 31000))
        assertTrue(locksAfter(LockDelay.LONG, 500, 400))
    }
}
