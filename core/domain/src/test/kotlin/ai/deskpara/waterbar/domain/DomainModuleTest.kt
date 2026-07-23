package ai.deskpara.waterbar.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DomainModuleTest {
    @Test
    fun `domain consumes the pinned contract`() {
        assertEquals(1, DomainModule.contractVersion)
    }
}
