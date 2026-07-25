package ai.deskpara.waterbar.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Module
@InstallIn(SingletonComponent::class)
abstract class StorageBindings {
    @Binds
    @Singleton
    abstract fun bindOperatorSettings(repository: DataStoreOperatorSettingsRepository): OperatorSettingsRepository

    @Binds
    @Singleton
    abstract fun bindDiagnostics(repository: DataStoreDiagnosticsRepository): DiagnosticsRepository
}

@Module
@InstallIn(SingletonComponent::class)
object StorageProviders {
    @Provides
    @Singleton
    fun provideOperatorDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            migrations = listOf(OperatorSettingsMigration()),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { context.noBackupFilesDir.resolve("operator-settings.preferences_pb") },
        )

    @Provides
    @Singleton
    fun provideCredentialRepository(@ApplicationContext context: Context): CredentialRepository =
        FileCredentialRepository(context.noBackupFilesDir.resolve("service-credentials.v1"))
}
