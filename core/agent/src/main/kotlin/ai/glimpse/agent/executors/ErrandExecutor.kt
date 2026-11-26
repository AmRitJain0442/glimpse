package ai.glimpse.agent.executors

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.PrepareResult
import ai.glimpse.agent.ProviderInfo
import ai.glimpse.agent.Receipt
import ai.glimpse.agent.SubmitResult
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.policy.TaskSpec

/**
 * One way of doing an errand at one provider (API/MCP, on-phone agent, BBPS...).
 *
 * Contract:
 * - [prepareCheckout] may build a cart but must never pay.
 * - [readLiveCheckout] re-reads the merchant's truth (screen or API) every call.
 * - [submitPayment] requires a [ConfirmationToken] and must refuse unless the live total
 *   and merchant still equal the token's. It stops at the user's own UPI PIN entry.
 */
interface ErrandExecutor {
    val provider: ProviderInfo
    val path: ActionPath

    suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit = {}): PrepareResult
    suspend fun readLiveCheckout(): LiveCheckout?
    suspend fun removeCharge(charge: ChargeLine): Boolean
    suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult
    suspend fun awaitReceipt(timeoutMs: Long): Receipt?
    suspend fun cancel() {}
}

fun interface ExecutorFactory {
    fun create(provider: ProviderInfo, path: ActionPath): ErrandExecutor?
}
