package ai.deskpara.waterbar.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class DiagnosticOutcome { NONE, SUCCEEDED, FALLBACK, FAILED, TIMEOUT, UNAVAILABLE }
enum class DiagnosticDockState { UNKNOWN, READY, DISCONNECTED, PROTOCOL_ERROR, FAULT, UNAVAILABLE }

data class DiagnosticSnapshot(
    val buildHash: String = "",
    val apkHash: String = "",
    val assetHash: String = "",
    val modelHash: String = "",
    val protocolHash: String = "",
    val runtimeMode: StoredRuntimeMode = StoredRuntimeMode.OFFLINE,
    val endpointHost: String = "",
    val stateCategory: String = "idle",
    val lastDurationMs: Long = 0,
    val outcome: DiagnosticOutcome = DiagnosticOutcome.NONE,
    val fallbackCount: Long = 0,
    val earState: DiagnosticDockState = DiagnosticDockState.UNKNOWN,
    val directionState: DiagnosticDockState = DiagnosticDockState.UNKNOWN,
    val aggregateSessionCount: Long = 0,
) {
    init {
        listOf(buildHash, apkHash, assetHash, modelHash, protocolHash).forEach { hash ->
            require(hash.isEmpty() || HASH.matches(hash))
        }
        require(endpointHost.isEmpty() || endpointHost == URI("https://$endpointHost").host)
        require(STATE.matches(stateCategory))
        require(lastDurationMs >= 0 && fallbackCount >= 0 && aggregateSessionCount >= 0)
        DiagnosticAllowlist.requireContentFree(javaClass)
    }

    private companion object {
        val HASH = Regex("^[a-f0-9]{64}$")
        val STATE = Regex("^[a-z_]{1,40}$")
    }
}

object DiagnosticAllowlist {
    private val allowedFields = setOf(
        "buildHash",
        "apkHash",
        "assetHash",
        "modelHash",
        "protocolHash",
        "runtimeMode",
        "endpointHost",
        "stateCategory",
        "lastDurationMs",
        "outcome",
        "fallbackCount",
        "earState",
        "directionState",
        "aggregateSessionCount",
    )
    private val forbiddenFragments = setOf(
        "credential",
        "authorization",
        "body",
        "history",
        "media",
        "transcript",
        "prompt",
        "reply",
        "water",
        "deviceid",
        "serial",
    )

    fun requireContentFree(type: Class<*>) {
        val fields = type.declaredFields
            .filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()
        require(fields == allowedFields)
        require(fields.none { field -> forbiddenFragments.any { it in field.lowercase() } })
    }
}

interface DiagnosticsRepository {
    val snapshot: Flow<DiagnosticSnapshot>

    suspend fun recordSession(
        runtimeMode: StoredRuntimeMode,
        endpointHost: String,
        stateCategory: String,
        durationMs: Long,
        outcome: DiagnosticOutcome,
        fallbackDelta: Long = 0,
        earState: DiagnosticDockState = DiagnosticDockState.UNKNOWN,
        directionState: DiagnosticDockState = DiagnosticDockState.UNKNOWN,
    )

    suspend fun clear()
}

@Singleton
class DataStoreDiagnosticsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : DiagnosticsRepository {
    override val snapshot: Flow<DiagnosticSnapshot> = dataStore.data.map { preferences ->
        DiagnosticSnapshot(
            runtimeMode = preferences[DiagnosticKeys.MODE]?.let(StoredRuntimeMode::valueOf) ?: StoredRuntimeMode.OFFLINE,
            endpointHost = preferences[DiagnosticKeys.ENDPOINT_HOST].orEmpty(),
            stateCategory = preferences[DiagnosticKeys.STATE_CATEGORY] ?: "idle",
            lastDurationMs = preferences[DiagnosticKeys.LAST_DURATION_MS] ?: 0,
            outcome = preferences[DiagnosticKeys.OUTCOME]?.let(DiagnosticOutcome::valueOf) ?: DiagnosticOutcome.NONE,
            fallbackCount = preferences[DiagnosticKeys.FALLBACK_COUNT] ?: 0,
            earState = preferences[DiagnosticKeys.EAR_STATE]?.let(DiagnosticDockState::valueOf)
                ?: DiagnosticDockState.UNKNOWN,
            directionState = preferences[DiagnosticKeys.DIRECTION_STATE]?.let(DiagnosticDockState::valueOf)
                ?: DiagnosticDockState.UNKNOWN,
            aggregateSessionCount = preferences[DiagnosticKeys.SESSION_COUNT] ?: 0,
        )
    }

    override suspend fun recordSession(
        runtimeMode: StoredRuntimeMode,
        endpointHost: String,
        stateCategory: String,
        durationMs: Long,
        outcome: DiagnosticOutcome,
        fallbackDelta: Long,
        earState: DiagnosticDockState,
        directionState: DiagnosticDockState,
    ) {
        DiagnosticSnapshot(
            runtimeMode = runtimeMode,
            endpointHost = endpointHost,
            stateCategory = stateCategory,
            lastDurationMs = durationMs,
            outcome = outcome,
            fallbackCount = fallbackDelta,
            earState = earState,
            directionState = directionState,
        )
        dataStore.edit { preferences ->
            preferences[DiagnosticKeys.MODE] = runtimeMode.name
            preferences[DiagnosticKeys.ENDPOINT_HOST] = endpointHost
            preferences[DiagnosticKeys.STATE_CATEGORY] = stateCategory
            preferences[DiagnosticKeys.LAST_DURATION_MS] = durationMs
            preferences[DiagnosticKeys.OUTCOME] = outcome.name
            preferences[DiagnosticKeys.FALLBACK_COUNT] =
                (preferences[DiagnosticKeys.FALLBACK_COUNT] ?: 0) + fallbackDelta
            preferences[DiagnosticKeys.EAR_STATE] = earState.name
            preferences[DiagnosticKeys.DIRECTION_STATE] = directionState.name
            preferences[DiagnosticKeys.SESSION_COUNT] = (preferences[DiagnosticKeys.SESSION_COUNT] ?: 0) + 1
        }
    }

    override suspend fun clear() {
        dataStore.edit { preferences ->
            preferences.remove(DiagnosticKeys.MODE)
            preferences.remove(DiagnosticKeys.ENDPOINT_HOST)
            preferences.remove(DiagnosticKeys.STATE_CATEGORY)
            preferences.remove(DiagnosticKeys.LAST_DURATION_MS)
            preferences.remove(DiagnosticKeys.OUTCOME)
            preferences.remove(DiagnosticKeys.FALLBACK_COUNT)
            preferences.remove(DiagnosticKeys.EAR_STATE)
            preferences.remove(DiagnosticKeys.DIRECTION_STATE)
            preferences.remove(DiagnosticKeys.SESSION_COUNT)
        }
    }
}

private object DiagnosticKeys {
    val MODE = stringPreferencesKey("diagnostic_runtime_mode")
    val ENDPOINT_HOST = stringPreferencesKey("diagnostic_endpoint_host")
    val STATE_CATEGORY = stringPreferencesKey("diagnostic_state_category")
    val LAST_DURATION_MS = longPreferencesKey("diagnostic_last_duration_ms")
    val OUTCOME = stringPreferencesKey("diagnostic_outcome")
    val FALLBACK_COUNT = longPreferencesKey("diagnostic_fallback_count")
    val EAR_STATE = stringPreferencesKey("diagnostic_ear_state")
    val DIRECTION_STATE = stringPreferencesKey("diagnostic_direction_state")
    val SESSION_COUNT = longPreferencesKey("diagnostic_session_count")
}
