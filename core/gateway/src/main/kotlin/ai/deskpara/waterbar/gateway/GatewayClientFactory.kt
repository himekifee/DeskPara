package ai.deskpara.waterbar.gateway

import ai.deskpara.waterbar.gateway.model.GatewaySchemas
import ai.deskpara.waterbar.gateway.model.ModelGateway
import ai.deskpara.waterbar.gateway.model.ModelGatewayConfig
import ai.deskpara.waterbar.gateway.model.OpenAiCompatibleModelGateway
import ai.deskpara.waterbar.gateway.tts.JsonToWavTtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsGatewayConfig
import java.net.Proxy
import okhttp3.OkHttpClient

object GatewayClientFactory {
    fun model(
        config: ModelGatewayConfig,
        schemas: GatewaySchemas,
        proxy: Proxy? = null,
        debugLog: (String) -> Unit = {},
    ): ModelGateway = OpenAiCompatibleModelGateway(client(proxy), config, schemas, debugLog = debugLog)

    fun tts(
        config: TtsGatewayConfig,
        proxy: Proxy? = null,
        debugLog: (String) -> Unit = {},
    ): TtsGateway = JsonToWavTtsGateway(client(proxy), config, debugLog)

    private fun client(proxy: Proxy?): OkHttpClient = OkHttpClient.Builder()
        .apply { proxy?.let { this.proxy(it) } }
        .build()
}
