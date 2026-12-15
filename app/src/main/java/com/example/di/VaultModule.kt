package com.example.di

import android.content.Context
import androidx.room.Room
import com.example.core.crypto.AndroidKeyStoreProvider
import com.example.core.crypto.KeystoreKeyProvider
import com.example.data.local.VaultDatabase
import com.example.data.local.VaultEntryDao
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VaultMetaDao
import com.example.data.local.VaultMetaEntity
import com.example.data.preferences.DataStoreSecurityPreferences
import com.example.data.preferences.SecurityPreferences
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CryptoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Module
@InstallIn(SingletonComponent::class)
object VaultProvidesModule {

    @Provides
    @Singleton
    fun provideVaultDatabase(@ApplicationContext context: Context): VaultDatabase {
        return Room.databaseBuilder(
            context,
            VaultDatabase::class.java,
            VaultDatabase.DATABASE_NAME,
        )
            .addMigrations(VaultDatabase.MIGRATION_1_2)
            .build()
    }

    @Provides
    @Singleton
    fun provideVaultEntryDao(database: Lazy<VaultDatabase>): VaultEntryDao =
        object : VaultEntryDao {
            override fun observeAllEntries(): Flow<List<VaultEntryEntity>> =
                flow { emitAll(database.get().vaultEntryDao().observeAllEntries()) }
                    .flowOn(Dispatchers.IO)

            override suspend fun getEntryById(id: String): VaultEntryEntity? =
                withContext(Dispatchers.IO) { database.get().vaultEntryDao().getEntryById(id) }

            override suspend fun upsertEntry(entry: VaultEntryEntity) =
                withContext(Dispatchers.IO) { database.get().vaultEntryDao().upsertEntry(entry) }

            override suspend fun updateFavourite(id: String, favourite: Boolean, updatedAt: Long) =
                withContext(Dispatchers.IO) {
                    database.get().vaultEntryDao().updateFavourite(id, favourite, updatedAt)
                }

            override suspend fun updateLocked(id: String, isLocked: Boolean, updatedAt: Long) =
                withContext(Dispatchers.IO) {
                    database.get().vaultEntryDao().updateLocked(id, isLocked, updatedAt)
                }

            override suspend fun deleteEntryById(id: String) =
                withContext(Dispatchers.IO) { database.get().vaultEntryDao().deleteEntryById(id) }
        }

    @Provides
    @Singleton
    fun provideVaultMetaDao(database: Lazy<VaultDatabase>): VaultMetaDao =
        object : VaultMetaDao {
            override fun observeMeta(): Flow<VaultMetaEntity?> =
                flow { emitAll(database.get().vaultMetaDao().observeMeta()) }
                    .flowOn(Dispatchers.IO)

            override suspend fun getMeta(): VaultMetaEntity? =
                withContext(Dispatchers.IO) { database.get().vaultMetaDao().getMeta() }

            override suspend fun upsertMeta(meta: VaultMetaEntity) =
                withContext(Dispatchers.IO) { database.get().vaultMetaDao().upsertMeta(meta) }
        }

    @Provides
    @Singleton
    fun provideAppCoroutineScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Provides
    @CryptoDispatcher
    fun provideCryptoDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}

@Module
@InstallIn(SingletonComponent::class)
abstract class VaultBindsModule {

    @Binds
    @Singleton
    abstract fun bindKeystoreKeyProvider(impl: AndroidKeyStoreProvider): KeystoreKeyProvider

    @Binds
    @Singleton
    abstract fun bindSecurityPreferences(impl: DataStoreSecurityPreferences): SecurityPreferences
}
