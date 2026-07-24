package ai.deskpara.waterbar.contracts

object LocalFallbacks {
    private val openingFallback = TurnResponseFactory.parse(
        "{\"reply\":\"网络开小差了，先告诉我今天怎么了？\",\"mood\":\"neutral\",\"end\":false,\"drink_name\":null,\"speak\":true,\"next_input\":{\"mic_seconds\":12,\"camera\":\"off\",\"camera_seconds\":0,\"prompt\":\"转写用户原话和必要意图，听不清时返回 unknown。\"}}",
    )
    private val terminalFallback = TurnResponseFactory.parse(
        "{\"reply\":\"网络开小差了，今天先慢一点。\",\"mood\":\"supportive\",\"end\":true,\"drink_name\":\"缓冲充电水\",\"speak\":true,\"next_input\":null}",
    )
    private val perceptionFailedFallback = PerceptionResultFactory.parse(
        "{\"status\":\"failed\",\"observation\":\"本次输入未能识别。\",\"confidence\":0}",
    )

    fun opening(): TurnResponse = openingFallback

    fun terminal(): TurnResponse = terminalFallback

    fun perceptionFailed(): PerceptionResult = perceptionFailedFallback
}
