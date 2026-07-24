package ai.deskpara.waterbar.contracts

class ContractViolationException(
    val contract: String,
    val rule: String,
    cause: Throwable? = null,
) : IllegalArgumentException("$contract rejected: $rule", cause)
