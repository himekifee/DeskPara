package ai.deskpara.waterbar.contracts

import java.nio.charset.StandardCharsets
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import org.erdtman.jcs.JsonCanonicalizer

object ContractJson {
    @OptIn(ExperimentalSerializationApi::class)
    val strict: Json = Json {
        ignoreUnknownKeys = false
        coerceInputValues = false
        isLenient = false
        allowSpecialFloatingPointValues = false
        explicitNulls = true
        encodeDefaults = true
        decodeEnumsCaseInsensitive = false
    }

    fun canonicalize(turnResponse: TurnResponse): String {
        return canonicalize(strict.encodeToString(TurnResponseDto.serializer(), turnResponse.toDto()))
    }

    fun canonicalize(perceptionResult: PerceptionResult): String {
        return canonicalize(strict.encodeToString(PerceptionResultDto.serializer(), perceptionResult.toDto()))
    }

    private fun canonicalize(json: String): String {
        val bytes = JsonCanonicalizer(json.toByteArray(StandardCharsets.UTF_8)).encodedUTF8
        return String(bytes, StandardCharsets.UTF_8)
    }
}
