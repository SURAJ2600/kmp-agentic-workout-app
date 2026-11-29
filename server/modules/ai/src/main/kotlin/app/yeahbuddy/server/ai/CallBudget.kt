// How big one call may get before it is sent: an upper-bound input-token guess (no tokenizer), the output cap
// (the caller's wish, never above the route's), and the most money one call may cost (route max, maybe lowered by
// the access policy). Every cost here includes OpenRouter's fee, so it compares directly with the spend limits.
package app.yeahbuddy.server.ai

internal data class CallBudget(
    val inputTokens: Int,
    val outputCap: Int,
    val maxCostMicros: Long,
    val feeBasisPoints: Int,
) {
    /** Priced cost of [input] + [output] tokens on [price], fee included. */
    fun costMicros(price: ModelPrice, input: Int, output: Int): Long = CostMath.withFee(
        CostMath.estimateMicros(input, output, price.inputMicrosPerMtok, price.outputMicrosPerMtok),
        feeBasisPoints,
    )

    /** The most output tokens whose worst case still fits [maxCostMicros]; 0 = not even one fits ("over_max"). */
    fun maxOutputTokens(price: ModelPrice): Int {
        var fits = 0
        var tooMany = outputCap + 1
        while (tooMany - fits > 1) { // binary search: cost only grows with the token count
            val middle = (fits + tooMany) ushr 1
            if (costMicros(price, inputTokens, middle) <= maxCostMicros) fits = middle else tooMany = middle
        }
        return fits
    }

    /** What the spend guard holds for one attempt: the worst case, never above the per-call maximum. */
    fun reserveMicros(price: ModelPrice, outputTokens: Int): Long =
        minOf(maxCostMicros, costMicros(price, inputTokens, outputTokens))

    fun cappedAt(maxCost: Long?): CallBudget = if (maxCost ==
        null
    ) {
        this
    } else {
        copy(maxCostMicros = minOf(maxCostMicros, maxCost))
    }

    companion object {
        fun of(request: AiRequest, route: AiRoute, feeBasisPoints: Int) = CallBudget(
            inputTokens = CostMath.inputTokenEstimate(request.promptTexts(), request.messages.size),
            outputCap = minOf(request.maxOutputTokens ?: route.maxOutputTokens, route.maxOutputTokens).coerceAtLeast(0),
            maxCostMicros = route.maxCostMicros,
            feeBasisPoints = feeBasisPoints,
        )
    }
}

/** Every text the provider will turn into input tokens: messages, tool definitions and the JSON schema. */
internal fun AiRequest.promptTexts(): List<CharSequence> = messages.flatMap { it.texts() } +
    tools.flatMap { listOf(it.name, it.description, it.parameters.toString()) } +
    listOfNotNull(jsonSchema?.toString())

private fun AiMessage.texts(): List<String> = when (this) {
    is AiMessage.System -> listOf(text)
    is AiMessage.User -> listOf(text)
    is AiMessage.Assistant -> listOfNotNull(text) + toolCalls.flatMap { listOf(it.name, it.argumentsJson) }
    is AiMessage.ToolResult -> listOf(toolCallId, text)
}
