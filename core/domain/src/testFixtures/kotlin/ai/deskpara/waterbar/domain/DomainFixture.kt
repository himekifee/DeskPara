package ai.deskpara.waterbar.domain

object DomainFixture {
    val contractVersion: Int = DomainModule.contractVersion

    fun initialState(quietMode: Boolean = false): ConversationState =
        ConversationState.Idle(quietMode = quietMode)

    fun reduce(state: ConversationState, event: ConversationEvent): Transition =
        ConversationReducer.reduce(state, event)
}
