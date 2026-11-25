package ai.glimpse.llm

/**
 * In-memory fake [LlmClient] for deterministic unit tests with zero network calls.
 */
class FakeLlmClient(
    private val responder: suspend (LlmRequest) -> LlmResponse = { request ->
        LlmResponse(text = "{}", model = request.model)
    },
) : LlmClient {

    private val _requests = mutableListOf<LlmRequest>()
    val requests: List<LlmRequest> get() = _requests.toList()

    private val queuedOutcomes = ArrayDeque<Result<LlmResponse>>()

    fun enqueueResponse(text: String, model: String = "fake-model") {
        queuedOutcomes.addLast(Result.success(LlmResponse(text = text, model = model)))
    }

    fun enqueueFailure(error: Throwable) {
        queuedOutcomes.addLast(Result.failure(error))
    }

    override suspend fun generateContent(request: LlmRequest): LlmResponse {
        _requests.add(request)
        val queued = queuedOutcomes.removeFirstOrNull()
        return if (queued != null) {
            queued.getOrThrow()
        } else {
            responder(request)
        }
    }
}
