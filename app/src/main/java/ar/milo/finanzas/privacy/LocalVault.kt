package ar.milo.finanzas.privacy

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import ar.milo.finanzas.LedgerDatabase
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper as CipherOpenHelper
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object LocalVault {
    const val DATABASE = "milo-secure.db"
    private const val LEGACY = "milo.db"
    private const val STAGING = "milo-encrypting.db"

    /** Opens on a worker. The old file is retired only after publishing and opening a verified encrypted copy. */
    fun open(context: Context): LedgerDatabase {
        System.loadLibrary("sqlcipher")
        val target = context.getDatabasePath(DATABASE)
        val legacy = context.getDatabasePath(LEGACY)
        val legacyFiles = listOf("", "-wal", "-shm", "-journal").map { File(legacy.path + it) }
        val passphrase = DeviceVaultKey.load(context, target.exists())
        try {
            if (!target.exists() && legacy.exists()) migrate(context, target, passphrase)
            val db = encrypted(context, DATABASE, passphrase, RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            try {
                db.openHelper.writableDatabase // Verify key and Room schema before retiring the original.
                if (legacyFiles.any(File::exists)) {
                    VaultTables.checkIntegrity(db.openHelper.readableDatabase)
                    SQLiteDatabase.deleteDatabase(legacy)
                    check(legacyFiles.none(File::exists))
                }
                return db
            } catch (error: Exception) {
                db.close()
                throw error
            }
        } finally {
            passphrase.fill(0)
        }
    }

    private fun migrate(context: Context, target: File, passphrase: ByteArray) {
        SQLiteDatabase.openDatabase(context.getDatabasePath(LEGACY).path, null, SQLiteDatabase.OPEN_READONLY) { }
            .use { plain ->
                plain.rawQuery("PRAGMA quick_check(1)", null).use {
                    check(it.moveToFirst() && it.getString(0) == "ok")
                }
            }
        val staging = context.getDatabasePath(STAGING)
        if (staging.exists()) check(SQLiteDatabase.deleteDatabase(staging))
        val plain = Room.databaseBuilder(context, LedgerDatabase::class.java, LEGACY)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).build()
        val staged = encrypted(context, STAGING, passphrase, RoomDatabase.JournalMode.TRUNCATE)
        try {
            plain.runInTransaction {
                staged.runInTransaction {
                    VaultTables.transfer(plain.openHelper.readableDatabase, staged.openHelper.writableDatabase)
                    VaultTables.checkIntegrity(staged.openHelper.readableDatabase)
                }
            }
        } finally {
            staged.close()
            plain.close()
        }
        Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        SQLiteDatabase.deleteDatabase(staging)
    }

    private fun encrypted(context: Context, name: String, passphrase: ByteArray, journal: RoomDatabase.JournalMode) =
        Room.databaseBuilder(context, LedgerDatabase::class.java, name)
            .openHelperFactory(localFactory(passphrase.copyOf()))
            .setJournalMode(journal)
            .build()

    internal fun localFactory(passphrase: ByteArray): SupportSQLiteOpenHelper.Factory =
        SupportSQLiteOpenHelper.Factory { configuration ->
            val callback = configuration.callback
            object : CipherOpenHelper(
                configuration.context, configuration.name, passphrase, null, callback.version, 0,
                DatabaseErrorHandler { _, _ -> }, null, false
            ) {
                override fun onConfigure(db: CipherDatabase) = callback.onConfigure(db)
                override fun onCreate(db: CipherDatabase) = callback.onCreate(db)
                override fun onUpgrade(db: CipherDatabase, oldVersion: Int, newVersion: Int) =
                    callback.onUpgrade(db, oldVersion, newVersion)
                override fun onDowngrade(db: CipherDatabase, oldVersion: Int, newVersion: Int) =
                    callback.onDowngrade(db, oldVersion, newVersion)
                override fun onOpen(db: CipherDatabase) = callback.onOpen(db)
            }
        }
}

private object DeviceVaultKey {
    private const val KEY_ALIAS = "milo-local-vault-v1"
    private val aad = "MILO local database v1".toByteArray(Charsets.UTF_8)

    fun load(context: Context, encryptedDatabaseExists: Boolean): ByteArray {
        val file = AtomicFile(File(context.noBackupFilesDir, "milo-vault-key"))
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val wrapped = try { file.readFully() } catch (_: java.io.FileNotFoundException) { null }
        if (wrapped != null) {
            check(wrapped.size == 12 + 32 + 16)
            val key = store.getKey(KEY_ALIAS, null) as? SecretKey ?: error("No existe la clave local.")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped, 0, 12))
            cipher.updateAAD(aad)
            return cipher.doFinal(wrapped, 12, wrapped.size - 12).also { check(it.size == 32) }
        }

        check(!encryptedDatabaseExists) { "No existe la clave local de la base cifrada." }
        val key = (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
        val passphrase = ByteArray(32).also(SecureRandom()::nextBytes)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(aad)
            check(cipher.iv.size == 12)
            val bytes = cipher.iv + cipher.doFinal(passphrase)
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
            return passphrase
        } catch (error: Exception) {
            passphrase.fill(0)
            throw error
        }
    }
}
