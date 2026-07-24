package ai.deskpara.waterbar.gateway

import ai.deskpara.waterbar.gateway.model.GatewaySchemas
import ai.deskpara.waterbar.gateway.model.ModelGateway
import ai.deskpara.waterbar.gateway.model.ModelGatewayConfig
import ai.deskpara.waterbar.gateway.model.OpenAiCompatibleModelGateway
import ai.deskpara.waterbar.gateway.tts.JsonToWavTtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsGatewayConfig
import okhttp3.OkHttpClient

object GatewayClientFactory {
    fun model(config: ModelGatewayConfig, schemas: GatewaySchemas): ModelGateway =
        OpenAiCompatibleModelGateway(OkHttpClient.Builder().build(), config, schemas)

    fun tts(config: TtsGatewayConfig): TtsGateway =
        JsonToWavTtsGateway(OkHttpClient.Builder().build(), config)
}
