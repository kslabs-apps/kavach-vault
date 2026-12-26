package com.ks.vault.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ks.vault.core.Migrations
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(entities = [Item::class, Attachment::class, PasswordHistory::class, Op::class], version = 2, exportSchema = true)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun dao(): VaultDao

    companion object {
        const val NAME = "vault.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = Migrations.V1_TO_2.forEach(db::execSQL)
        }

        init {
            System.loadLibrary("sqlcipher")
        }

        /** SQLCipher's raw key form, so that it does not run its own key derivation on top. */
        private fun passphrase(vaultKey: ByteArray) =
            vaultKey.joinToString("", prefix = "x'", postfix = "'") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)

        /**
         * Whether [vaultKey] opens the vault's data. Only looks: whatever the answer or the failure, no file is
         * changed or deleted. True when there is no database yet.
         */
        fun opensWith(context: Context, vaultKey: ByteArray, name: String = NAME): Boolean {
            val file = context.getDatabasePath(name)
            if (!file.exists()) return true
            return try {
                val keepTheFile = DatabaseErrorHandler { _, _ -> } // the default one deletes a file it cannot read
                SQLiteDatabase.openDatabase(file.path, passphrase(vaultKey), null, SQLiteDatabase.OPEN_READONLY, keepTheFile, null).use { db ->
                    db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
                }
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Opens the SQLCipher database with the 32-byte vault key, given as a raw key (`x'…'`), so
         * SQLCipher does not run its own key derivation on top. Throws when the key is wrong.
         */
        fun open(context: Context, vaultKey: ByteArray, name: String = NAME): VaultDatabase {
            val passphrase = passphrase(vaultKey)
            val db = Room.databaseBuilder(context, VaultDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(MIGRATION_1_2)
                .build()
            // Open it now, so a wrong key fails here and not on the first query.
            db.openHelper.writableDatabase
            // SQLCipher keeps [passphrase] to open further connections, so it is not wiped here; it
            // becomes unreachable when the vault locks and the database is closed.
            return db
        }
    }
}
