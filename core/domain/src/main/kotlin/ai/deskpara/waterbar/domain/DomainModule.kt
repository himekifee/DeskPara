package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.ContractsModule

object DomainModule {
    const val MAX_TURNS: Int = 12
    const val MAX_CAMERA_CAPTURES: Int = 8
    const val SESSION_DURATION_MS: Long = 240_000
    const val COOLDOWN_DURATION_MS: Long = 0
    val contractVersion: Int = ContractsModule.SCHEMA_VERSION
}
