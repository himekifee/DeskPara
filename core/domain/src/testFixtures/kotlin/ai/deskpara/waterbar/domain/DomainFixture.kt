package ai.deskpara.waterbar.domain

object DomainFixture {
    val contractVersion: Int = DomainModule.contractVersion

    fun initialState(): ConversationState = ConversationState.Idle()

    fun reduce(state: ConversationState, event: ConversationEvent): Transition =
        ConversationReducer.reduce(state, event)
}
