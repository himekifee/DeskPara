package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.ContractsModule

object DomainModule {
    const val MAX_TURNS: Int = 5
    const val MAX_CAMERA_CAPTURES: Int = 2
    const val SESSION_DURATION_MS: Long = 120_000
    const val COOLDOWN_DURATION_MS: Long = 15_000
    val contractVersion: Int = ContractsModule.SCHEMA_VERSION
}
