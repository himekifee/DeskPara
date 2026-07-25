package ai.deskpara.waterbar.storage

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

interface OperatorSettingsRepository {
    val settings: Flow<OperatorSettings>
    suspend fun save(settings: OperatorSettings)
    suspend fun clearAll()
}

@Singleton
class DataStoreOperatorSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : OperatorSettingsRepository {
    override val settings: Flow<OperatorSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::decodeOrDefault)

    override suspend fun save(settings: OperatorSettings) {
        dataStore.edit { preferences ->
            preferences[Keys.SCHEMA_VERSION] = settings.schemaVersion
            preferences[Keys.MODE] = settings.mode.name
            preferences[Keys.MODEL_BASE_URL] = settings.modelBaseUrl
            preferences[Keys.MODEL_ID] = settings.modelId
            preferences[Keys.PERCEPTION_MODEL_ID] = settings.perceptionModelId
            preferences[Keys.TTS_URL] = settings.ttsUrl
            preferences[Keys.EAR_DEVICE] = settings.earDevice
            preferences[Keys.DIRECTION_DEVICE] = settings.directionDevice
            preferences[Keys.HOTWORD_THRESHOLD] = settings.hotwordThreshold
        }
    }

    override suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }
}

class OperatorSettingsMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        (currentData[Keys.SCHEMA_VERSION] ?: 0) < CURRENT_SCHEMA_VERSION

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        this[Keys.SCHEMA_VERSION] = CURRENT_SCHEMA_VERSION
    }

    override suspend fun cleanUp() = Unit
}

private fun decodeOrDefault(preferences: Preferences): OperatorSettings = runCatching {
    val version = preferences[Keys.SCHEMA_VERSION] ?: CURRENT_SCHEMA_VERSION
    require(version <= CURRENT_SCHEMA_VERSION)
    OperatorSettings(
        mode = preferences[Keys.MODE]?.let(StoredRuntimeMode::valueOf) ?: StoredRuntimeMode.LIVE,
        modelBaseUrl = preferences[Keys.MODEL_BASE_URL] ?: DEFAULT_MODEL_BASE_URL,
        modelId = preferences[Keys.MODEL_ID] ?: DEFAULT_MODEL_ID,
        perceptionModelId = preferences[Keys.PERCEPTION_MODEL_ID] ?: DEFAULT_PERCEPTION_MODEL_ID,
        ttsUrl = preferences[Keys.TTS_URL] ?: DEFAULT_TTS_URL,
        earDevice = preferences[Keys.EAR_DEVICE] ?: DEFAULT_EAR_DEVICE,
        directionDevice = preferences[Keys.DIRECTION_DEVICE].orEmpty(),
        hotwordThreshold = preferences[Keys.HOTWORD_THRESHOLD] ?: DEFAULT_HOTWORD_THRESHOLD,
    )
}.getOrDefault(OperatorSettings())

internal object Keys {
    val SCHEMA_VERSION = intPreferencesKey("schema_version")
    val MODE = stringPreferencesKey("runtime_mode")
    val MODEL_BASE_URL = stringPreferencesKey("model_base_url")
    val MODEL_ID = stringPreferencesKey("model_id")
    val PERCEPTION_MODEL_ID = stringPreferencesKey("perception_model_id")
    val TTS_URL = stringPreferencesKey("tts_url")
    val EAR_DEVICE = stringPreferencesKey("ear_device")
    val DIRECTION_DEVICE = stringPreferencesKey("direction_device")
    val HOTWORD_THRESHOLD = floatPreferencesKey("hotword_threshold")
}
