package ai.deskpara.waterbar.contracts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContractsModuleTest {
    @Test
    fun `schema version is pinned`() {
        assertEquals(1, ContractsModule.SCHEMA_VERSION)
    }
}
