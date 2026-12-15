package com.example.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [VaultEntryEntity::class, VaultMetaEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun vaultEntryDao(): VaultEntryDao
    abstract fun vaultMetaDao(): VaultMetaDao

    companion object {
        const val DATABASE_NAME = "vault_encrypted.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE vault_entries ADD COLUMN isLocked INTEGER NOT NULL DEFAULT 0",
                )
            }
        }
    }
}
