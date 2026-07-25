package ai.deskpara.waterbar.contracts

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import java.nio.file.Path
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Test

class FixtureContractTest {
    @Test
    fun `synthetic fixture catalog has approved provenance and required coverage`() {
        val manifest = loadManifest()

        manifest.schemaVersion shouldBe ContractsModule.SCHEMA_VERSION
        manifest.contentClassification shouldBe "synthetic_non_user"
        manifest.provenance.isNotBlank() shouldBe true
        manifest.fixtures.map(FixtureEntry::case).toSet().shouldContainAll(
            "first",
            "middle",
            "terminal",
            "microphone",
            "image",
            "video",
            "audio_visual",
            "magic_audio",
            "ear_action",
            "illegal_ear_action",
            "magic_without_video",
            "unknown_field",
            "missing_field",
            "illegal_mood",
            "confidence_non_finite",
            "provider_hardware",
        )
    }

    @Test
    fun `all valid fixtures round trip through strict factories and canonical JCS`() {
        loadManifest().fixtures.filter { it.expected == "valid" }.forEach { fixture ->
            val json = loadFixture(fixture.path)
            when (fixture.contract) {
                "turn" -> {
                    val parsed = TurnResponseFactory.parse(json)
                    TurnResponseFactory.parse(ContractJson.canonicalize(parsed)) shouldBe parsed
                }
                "perception" -> {
                    val parsed = PerceptionResultFactory.parse(json)
                    PerceptionResultFactory.parse(ContractJson.canonicalize(parsed)) shouldBe parsed
                }
                else -> error("unknown fixture contract")
            }
        }
    }

    @Test
    fun `all invalid fixtures reject without partial salvage`() {
        loadManifest().fixtures.filter { it.expected == "invalid" }.forEach { fixture ->
            val json = loadFixture(fixture.path)
            shouldThrow<ContractViolationException> {
                when (fixture.contract) {
                    "turn" -> TurnResponseFactory.parse(json)
                    "perception" -> PerceptionResultFactory.parse(json)
                    else -> error("unknown fixture contract")
                }
            }
        }
    }

    @Test
    fun `fallback resources use the same factories as runtime fallbacks`() {
        TurnResponseFactory.parse(loadFixture("fallback/turn-opening.json")) shouldBe LocalFallbacks.opening()
        TurnResponseFactory.parse(loadFixture("fallback/turn-terminal.json")) shouldBe LocalFallbacks.terminal()
        PerceptionResultFactory.parse(loadFixture("fallback/perception-failed.json")) shouldBe
            LocalFallbacks.perceptionFailed()
    }

    @Test
    fun `Draft 2020-12 jq and Kotlin agree for every manifest fixture`() {
        val process = ProcessBuilder("bash", "../../scripts/qa/schema-validation.sh")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor() shouldBe 0
        output.startsWith("SCHEMA_VALIDATION=PASS") shouldBe true

        val reportPath = Path.of("build/reports/contracts/schema-parity-report.json")
        val report = ContractJson.strict.decodeFromString(
            SchemaParityReport.serializer(),
            reportPath.toFile().readText(),
        )
        val manifest = loadManifest()
        report.validator shouldBe "jsonschema-4.26.0-Draft202012Validator"
        report.fixtures.size shouldBe manifest.fixtures.size
        report.fixtures.forEach { parity ->
            val expectedValid = parity.expected == "valid"
            parity.draft202012Valid shouldBe expectedValid
            parity.jqValid shouldBe expectedValid
            kotlinAccepts(parity.contract, loadFixture(parity.path)) shouldBe expectedValid
        }
    }

    private fun kotlinAccepts(contract: String, json: String): Boolean {
        return try {
            when (contract) {
                "turn" -> TurnResponseFactory.parse(json)
                "perception" -> PerceptionResultFactory.parse(json)
                else -> error("unknown fixture contract")
            }
            true
        } catch (_: ContractViolationException) {
            false
        }
    }

    private fun loadManifest(): FixtureManifest {
        return ContractJson.strict.decodeFromString(FixtureManifest.serializer(), loadFixture("fixture-manifest.json"))
    }

    private fun loadFixture(path: String): String {
        return checkNotNull(javaClass.getResource("/contracts/$path")) { "missing fixture resource" }.readText()
    }

    @Serializable
    private data class FixtureManifest(
        val schemaVersion: Int,
        val provenance: String,
        val contentClassification: String,
        val fixtures: List<FixtureEntry>,
    )

    @Serializable
    private data class FixtureEntry(
        val path: String,
        val contract: String,
        val expected: String,
        val case: String,
    )

    @Serializable
    private data class SchemaParityReport(
        val schemaVersion: Int,
        val validator: String,
        val fixtures: List<SchemaParityEntry>,
    )

    @Serializable
    private data class SchemaParityEntry(
        val path: String,
        val contract: String,
        val expected: String,
        val draft202012Valid: Boolean,
        val jqValid: Boolean,
    )
}
