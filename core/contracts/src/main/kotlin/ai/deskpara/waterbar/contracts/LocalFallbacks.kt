package ai.deskpara.waterbar.contracts

object LocalFallbacks {
    private val openingFallback = TurnResponseFactory.parse(
        "{\"reply\":\"网络开小差了，告诉我今天感觉如何、选了什么饮料？\",\"mood\":\"neutral\",\"end\":false,\"speak\":true,\"ear_action\":\"mood_listen_a\",\"magic_audio\":null,\"next_input\":{\"mic_seconds\":5,\"camera\":\"off\",\"camera_seconds\":0,\"prompt\":\"转写用户的心情和已选饮料，听不清时返回 unknown。\"}}",
    )
    private val terminalFallback = TurnResponseFactory.parse(
        "{\"reply\":\"网络开小差了，今天先慢一点。\",\"mood\":\"supportive\",\"end\":true,\"speak\":true,\"ear_action\":\"mood_idle_a\",\"magic_audio\":null,\"next_input\":null}",
    )
    private val perceptionFailedFallback = PerceptionResultFactory.parse(
        "{\"status\":\"failed\",\"observation\":\"本次输入未能识别。\",\"confidence\":0}",
    )

    fun opening(): TurnResponse = openingFallback

    fun terminal(): TurnResponse = terminalFallback

    fun perceptionFailed(): PerceptionResult = perceptionFailedFallback
}
