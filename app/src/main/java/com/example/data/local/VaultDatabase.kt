package com.example.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [VaultEntryEntity::class, VaultMetaEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun vaultEntryDao(): VaultEntryDao
    abstract fun vaultMetaDao(): VaultMetaDao

    companion object {
        const val DATABASE_NAME = "vault_encrypted.db"
    }
}
