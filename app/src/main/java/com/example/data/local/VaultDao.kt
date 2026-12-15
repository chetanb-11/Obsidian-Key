package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultEntryDao {
    @Query("SELECT * FROM vault_entries ORDER BY updatedAt DESC")
    fun observeAllEntries(): Flow<List<VaultEntryEntity>>

    @Query("SELECT * FROM vault_entries WHERE id = :id LIMIT 1")
    suspend fun getEntryById(id: String): VaultEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: VaultEntryEntity)

    @Query("UPDATE vault_entries SET favourite = :favourite, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateFavourite(id: String, favourite: Boolean, updatedAt: Long)

    @Query("UPDATE vault_entries SET isLocked = :isLocked, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateLocked(id: String, isLocked: Boolean, updatedAt: Long)

    @Query("DELETE FROM vault_entries WHERE id = :id")
    suspend fun deleteEntryById(id: String)
}

@Dao
interface VaultMetaDao {
    @Query("SELECT * FROM vault_meta WHERE id = ${VaultMetaEntity.SINGLETON_ID} LIMIT 1")
    fun observeMeta(): Flow<VaultMetaEntity?>

    @Query("SELECT * FROM vault_meta WHERE id = ${VaultMetaEntity.SINGLETON_ID} LIMIT 1")
    suspend fun getMeta(): VaultMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: VaultMetaEntity)
}
