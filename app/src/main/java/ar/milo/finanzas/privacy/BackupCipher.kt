package ar.milo.finanzas.privacy

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupFailure(message: String) : IllegalArgumentException(message)

internal object BackupCipher {
    private val magic = "MILOBKP!".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT = 16
    private const val NONCE = 12
    private const val TAG = 16
    private const val HEADER = 8 + 1 + SALT + NONCE
    private const val ROUNDS = 600_000
    const val MAX_PLAINTEXT = 16 * 1024 * 1024
    const val MAX_FILE = MAX_PLAINTEXT + HEADER + TAG
    private val random = SecureRandom()

    fun encrypt(plain: ByteArray, password: CharArray): ByteArray {
        if (password.size !in 12..256) throw BackupFailure("Usá una contraseña de entre 12 y 256 caracteres.")
        if (plain.size > MAX_PLAINTEXT) throw BackupFailure("El respaldo supera el tamaño admitido.")
        val header = ByteArray(HEADER).also(random::nextBytes)
        magic.copyInto(header)
        header[magic.size] = VERSION
        return header + crypt(Cipher.ENCRYPT_MODE, header, password, plain, 0)
    }

    fun decrypt(file: ByteArray, password: CharArray): ByteArray {
        if (file.size !in (HEADER + TAG)..MAX_FILE ||
            !magic.indices.all { file[it] == magic[it] }
        ) throw BackupFailure("El archivo no es un respaldo compatible de MILO.")
        if (file[magic.size] != VERSION) throw BackupFailure("La versión de este respaldo no es compatible.")
        if (password.isEmpty() || password.size > 256) throw BackupFailure("Revisá la contraseña del respaldo.")
        return try {
            crypt(Cipher.DECRYPT_MODE, file.copyOf(HEADER), password, file, HEADER)
        } catch (_: BadPaddingException) {
            throw BackupFailure("La contraseña es incorrecta o el archivo está dañado.")
        }
    }

    private fun crypt(mode: Int, header: ByteArray, password: CharArray, input: ByteArray, offset: Int): ByteArray {
        val start = magic.size + 1
        val salt = header.copyOfRange(start, start + SALT)
        val spec = PBEKeySpec(password, salt, ROUNDS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, header, start + SALT, NONCE))
            cipher.updateAAD(header)
            return cipher.doFinal(input, offset, input.size - offset)
        } finally {
            key.fill(0)
        }
    }
}

internal class BoundedBuffer(private val limit: Int) : ByteArrayOutputStream() {
    private fun reserve(size: Int) {
        if (size > limit - count) throw BackupFailure("El respaldo supera el tamaño admitido.")
    }

    override fun write(b: Int) {
        reserve(1)
        super.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        reserve(len)
        super.write(b, off, len)
    }

    fun wipe() {
        buf.fill(0)
        reset()
    }
}

internal fun InputStream.readBackup(): ByteArray {
    val outgoing = BoundedBuffer(BackupCipher.MAX_FILE)
    try {
        val chunk = ByteArray(32 * 1024)
        while (true) {
            val n = read(chunk)
            if (n < 0) return outgoing.toByteArray()
            if (n > 0) outgoing.write(chunk, 0, n)
        }
    } finally {
        outgoing.wipe()
    }
}
