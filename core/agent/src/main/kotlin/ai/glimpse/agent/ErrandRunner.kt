package ai.glimpse.agent

import ai.glimpse.agent.checkout.CartChecker
import ai.glimpse.agent.checkout.FinePrintFinding
import ai.glimpse.agent.checkout.FinePrintShield
import ai.glimpse.agent.executors.ErrandExecutor
import ai.glimpse.agent.executors.ExecutorFactory
import ai.glimpse.agent.trust.ConfirmationGate
import ai.glimpse.agent.trust.GateResult
import ai.glimpse.agent.trust.SpendLedger
import ai.glimpse.agent.trust.SpendingCaps
import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.policy.ActionTier
import ai.glimpse.policy.EvaluationPhase
import ai.glimpse.policy.Intent
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyContext
import ai.glimpse.policy.PolicyDecision
import ai.glimpse.policy.PolicyEngine
import ai.glimpse.policy.ReadbackData
import ai.glimpse.policy.ReadbackItem
import ai.glimpse.policy.ReadbackTemplate
import ai.glimpse.policy.SpeechReadback
import ai.glimpse.policy.TaskSpec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class AgentEarcon { WORKING, AGENT_DRIVING, SURE, PROBABLY, CANT_TELL, ERROR, DONE }

/** The voice channel the errand talks through. Implemented by the accessibility service. */
interface ErrandConversation {
    suspend fun say(text: String)
    suspend fun earcon(earcon: AgentEarcon)

    /** Speak [prompt] and return what the user said next, or null on timeout / hush. */
    suspend fun ask(prompt: String, timeoutMs: Long = 30_000): String?

    /** PRD §9.3: say who is asking for the PIN, then go silent. The PIN field is never watched. */
    suspend fun enterPinSilence(announcement: String)
    suspend fun exitPinSilence()

    /** Open a `upi://pay` link in the user's UPI app. */
    suspend fun launchUpiIntent(uri: String): Boolean
}

sealed class ErrandOutcome {
    abstract val spoken: String

    data class Completed(val receipt: Receipt, val spec: TaskSpec, val lines: List<CartLine>, override val spoken: String) : ErrandOutcome()
    data class Cancelled(override val spoken: String) : ErrandOutcome()
    data class Refused(val reason: String, override val spoken: String) : ErrandOutcome()
    data class NeedsUser(override val spoken: String) : ErrandOutcome()
    data class NeedsHuman(override val spoken: String) : ErrandOutcome()
    data class Failed(override val spoken: String, val resumable: Boolean) : ErrandOutcome()

    /** Payment was handed off but no receipt came back. Never retried automatically. */
    data class Unconfirmed(override val spoken: String) : ErrandOutcome()
}

data class ErrandSettings(
    val caps: SpendingCaps = SpendingCaps(),
    val language: ReadbackTemplate.Language = ReadbackTemplate.Language.ENGLISH,
    val autoRemovePreselectedTip: Boolean = true,
    val autoRemovePreselectedAddOns: Boolean = true,
    val trustedContactEnabled: Boolean = false,
    val receiptTimeoutMs: Long = 120_000,
    val confirmTimeoutMs: Long = 30_000,
)

/**
 * The Do pipeline (PRD §5.2, §8.3, §9). Order of operations is the safety argument:
 *
 * 1. Deterministic policy, PLAN phase. 2. ≤2 clarifying questions. 3. Route (API > on-phone >
 * human, user lock honoured). 4. Build cart (never pay). 5. Fine Print shield. 6. Separate cart
 * checker. 7. Policy, PAYMENT phase, with the LIVE total and merchant. 8. Fixed-template
 * read-back from the live screen. 9. Explicit "confirm" (+cooling for T3). 10. Re-read; abort
 * if anything changed. 11. Press pay with a confirmation token; the user enters the UPI PIN.
 * 12. Receipt, ledger, audit.
 */
class ErrandRunner(
    private val policy: PolicyEngine,
    private val router: ActionRouter,
    private val executors: ExecutorFactory,
    private val ledger: SpendLedger,
    private val audit: AuditLog?,
    private val checkpoints: CheckpointStore = InMemoryCheckpointStore(),
    private val cartChecker: CartChecker = CartChecker(),
    private val finePrint: () -> FinePrintShield = { FinePrintShield() },
    private val refiner: SpecRefiner = SpecRefiner.DEFAULT,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val settings: () -> ErrandSettings = { ErrandSettings() },
) {
    private val gate = ConfirmationGate(clockMs)

    suspend fun run(
        initialSpec: TaskSpec,
        env: RouteEnvironment,
        conversation: ErrandConversation,
        speech: SpeechReadback? = null,
    ): ErrandOutcome {
        val s = settings()
        var spec = initialSpec
        log(AuditKind.TASK_SPEC) { put("intent", spec.intent); put("items", spec.items.size); put("provider", spec.provider.preferred ?: "") }

        val intent = Intent.fromWireName(spec.intent)
        // 1. PLAN-phase policy.
        val plan = policy.evaluate(spec, PolicyContext(EvaluationPhase.PLAN, language = s.language, speechReadback = speech))
        if (plan is PolicyDecision.Refuse) {
            log(AuditKind.POLICY_DECISION) { put("decision", "refuse"); put("reason", plan.reasonCode.wireName); put("phase", "plan") }
            return ErrandOutcome.Refused(plan.reasonCode.wireName, SpokenRefusal.forDecision(plan, null))
        }
        if (intent == null || !intent.isMoneyMoving) {
            return ErrandOutcome.NeedsUser("That's not an errand I run end to end yet.")
        }

        // 2. Clarify (at most two questions).
        for ((question, ambiguity) in ClarificationPlanner.questions(spec).zip(spec.ambiguities)) {
            val nothing = if (intent == Intent.BILL_PAY || intent == Intent.PHONE_RECHARGE) "Nothing was paid." else "Nothing was ordered."
            val answer = conversation.ask(question, s.confirmTimeoutMs) ?: return ErrandOutcome.Cancelled("Okay, I've stopped. $nothing")
            // "cancel" or "stop" answers the question by ending the errand, never as a provider or item name.
            if (isCancelReply(answer)) return ErrandOutcome.Cancelled("Okay, cancelled. $nothing")
            spec = refiner.refine(spec, ambiguity, answer)
        }
        if (ClarificationPlanner.leftover(initialSpec) > 0) {
            conversation.say("For anything else unclear I'll pick your usual or the most popular. You'll hear the cart before paying.")
        }

        // 3. Route.
        val decision = router.route(spec, env)
        val (provider, path) = when (decision) {
            is RouteDecision.Human -> return ErrandOutcome.NeedsHuman(decision.spoken)
            is RouteDecision.LockedUnavailable -> return ErrandOutcome.NeedsUser(decision.spoken)
            is RouteDecision.Go -> decision.provider to decision.path
        }
        val executor = executors.create(provider, path)
            ?: return ErrandOutcome.NeedsUser("${provider.displayName} isn't connected yet. You can connect it in Glimpse settings.")
        conversation.say((decision as RouteDecision.Go).spoken)
        conversation.earcon(if (path == ActionPath.ON_PHONE) AgentEarcon.AGENT_DRIVING else AgentEarcon.WORKING)

        // 4. Build the cart. Never pays.
        val prepared = try {
            executor.prepareCheckout(spec) { /* progress is quiet by default: earcons only */ }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            PrepareResult.Failed("Something went wrong in ${provider.displayName}. Nothing was ordered.", resumable = true)
        }
        var checkout = when (prepared) {
            is PrepareResult.Ready -> prepared.checkout
            is PrepareResult.NeedsUser -> return ErrandOutcome.NeedsUser(prepared.spoken)
            is PrepareResult.Failed -> {
                if (prepared.resumable) checkpoints.save(ErrandCheckpoint(spec, provider.id, path, clockMs()))
                log(AuditKind.ERROR) { put("reason", "prepare_failed"); put("provider", provider.id) }
                val tail = if (prepared.networkLost) " Say resume when you're back online." else if (prepared.resumable) " Say resume to try again." else ""
                return ErrandOutcome.Failed(prepared.spoken + tail, prepared.resumable)
            }
        }

        // 5. Fine Print shield: remove what the app ticked for the user.
        val findings = finePrint().scan(checkout)
        var removedTip: Paise? = null
        val stillToMention = mutableListOf<FinePrintFinding>()
        for (f in findings) {
            val removable = f.removable
            val autoRemove = removable != null && when (f.kind) {
                ai.glimpse.agent.checkout.FinePrintKind.PRESELECTED_TIP -> s.autoRemovePreselectedTip
                ai.glimpse.agent.checkout.FinePrintKind.ADD_ON, ai.glimpse.agent.checkout.FinePrintKind.TRIAL_OR_MEMBERSHIP -> s.autoRemovePreselectedAddOns
                else -> false
            }
            if (autoRemove && executor.removeCharge(removable!!)) {
                if (f.kind == ai.glimpse.agent.checkout.FinePrintKind.PRESELECTED_TIP) removedTip = f.amount
                else stillToMention += f.copy(spoken = f.spoken.replace("was ticked for you", "was ticked for you and I removed it"))
            } else {
                stillToMention += f
            }
        }
        if (findings.any { it.removable != null }) {
            checkout = executor.readLiveCheckout() ?: return ErrandOutcome.Failed("I lost the checkout screen. Nothing was ordered.", resumable = true)
        }

        // 6. Separate cart checker (carts only: a bill's source of truth is the BBPS API).
        val check = if (intent == Intent.GROCERY_ORDER) cartChecker.check(spec, checkout)
        else ai.glimpse.agent.checkout.CartCheckResult(emptyList())
        if (check.blocking) {
            log(AuditKind.ERROR) { put("reason", "cart_unreadable"); put("provider", provider.id) }
            return ErrandOutcome.Failed(check.spoken, resumable = false)
        }

        // 7. PAYMENT-phase policy on the LIVE amount and merchant.
        val total = checkout.total ?: return ErrandOutcome.Refused("amount_unknown", "I can't read the total, so I won't order. Nothing was ordered.")
        val payCtx = ledger.paymentContext(total, checkout.merchant, s.caps, checkout.payeeSource, s.language, s.trustedContactEnabled, speech)
        val pay = policy.evaluate(spec, payCtx)
        log(AuditKind.POLICY_DECISION) {
            put("decision", pay::class.simpleName ?: "")
            put("reason", pay.reasonCode.wireName)
            put("phase", "payment")
            put("merchant", checkout.merchant)
            put("amount_paise", total.value)
        }
        val confirmDecision = when (pay) {
            is PolicyDecision.Refuse -> return ErrandOutcome.Refused(pay.reasonCode.wireName, SpokenRefusal.forDecision(pay, total))
            is PolicyDecision.RequireConfirmation -> pay
            else -> return ErrandOutcome.Refused("unexpected_gate", "Something's wrong with my safety check, so I stopped. Nothing was ordered.")
        }

        // 8. Read-back from the live screen.
        val readback = buildReadback(intent, executor, checkout, removedTip, stillToMention, check.spoken, s.language, speech)

        // 9. Explicit confirmation.
        val tier = if (confirmDecision.secondPhrase != null) ActionTier.T3 else ActionTier.T2
        val pending = gate.open(tier, total, checkout.merchant, confirmDecision.coolingPauseMs)
        var prompt = readback
        var token: ai.glimpse.agent.trust.ConfirmationToken? = null
        var attempts = 0
        while (token == null && attempts < 4) {
            attempts++
            val reply = conversation.ask(prompt, s.confirmTimeoutMs)
                ?: return cancelled(executor, "I didn't hear confirm, so nothing was ordered.")
            when (val r = pending.onUtterance(reply)) {
                is GateResult.Confirmed -> token = r.token
                is GateResult.NeedSecondPhrase -> prompt = r.prompt
                is GateResult.TooEarly -> prompt = r.prompt
                is GateResult.Unrecognized -> prompt = r.prompt
                GateResult.Rejected -> return cancelled(executor, "Cancelled. Nothing was ordered.")
                GateResult.Expired -> return cancelled(executor, "That took too long, so I didn't order. Ask again when you're ready.")
            }
        }
        val confirmed = token ?: return cancelled(executor, "I didn't get a clear confirm, so nothing was ordered.")
        log(AuditKind.CONFIRMATION) { put("phrase", "confirm"); put("merchant", checkout.merchant); put("amount_paise", total.value); put("tier", tier.name) }

        // 10. Re-read: abort if anything changed since the read-back.
        val recheck = executor.readLiveCheckout()
        if (recheck?.total != total || recheck.merchant != checkout.merchant) {
            log(AuditKind.ERROR) { put("reason", "total_changed_after_confirm") }
            val now = recheck?.total?.let { " It's now ${rupees(it)}." }.orEmpty()
            return ErrandOutcome.Cancelled("The total changed after you confirmed.$now Nothing was ordered. Ask again to hear the new total.")
        }

        // 11. Press pay; the user's own PIN on the native pad.
        val submit = executor.submitPayment(confirmed, clockMs())
        val handoff = when (submit) {
            is SubmitResult.HandedOff -> submit.handoff
            is SubmitResult.Refused -> return ErrandOutcome.Cancelled(submit.spoken)
            is SubmitResult.Failed -> return ErrandOutcome.Failed(submit.spoken, resumable = false)
        }
        log(AuditKind.ACTION) { put("action", "payment_handoff"); put("merchant", checkout.merchant); put("amount_paise", total.value) }
        when (handoff) {
            is PaymentHandoff.UpiIntent -> {
                if (!conversation.launchUpiIntent(handoff.uri)) return ErrandOutcome.Failed("I couldn't open your UPI app. Nothing was paid.", resumable = false)
                conversation.enterPinSilence("Your UPI app will ask for your PIN.")
            }
            is PaymentHandoff.NativePinPad -> conversation.enterPinSilence("${handoff.pspName} is asking for your PIN.")
            is PaymentHandoff.CashOnDelivery -> conversation.say("Cash on delivery. Nothing is paid now.")
        }

        // 12. Receipt.
        val receipt = try {
            executor.awaitReceipt(s.receiptTimeoutMs)
        } finally {
            if (handoff !is PaymentHandoff.CashOnDelivery) conversation.exitPinSilence()
        }
        checkpoints.clear()
        if (receipt == null) {
            // Count it toward today's caps anyway: if money moved, limits must still hold.
            ledger.record(checkout.merchant, total)
            log(AuditKind.ERROR) { put("reason", "no_receipt"); put("merchant", checkout.merchant); put("amount_paise", total.value) }
            return ErrandOutcome.Unconfirmed("I can't confirm it went through. Check ${checkout.merchant}'s orders before trying again.")
        }
        ledger.record(receipt.merchant, receipt.total)
        log(AuditKind.RECEIPT) {
            put("merchant", receipt.merchant)
            put("total_paise", receipt.total.value)
            receipt.orderRef?.let { put("order_ref", it) }
            put("summary", "${if (intent == Intent.BILL_PAY) "Paid" else "Ordered from"} ${receipt.merchant}, ${rupees(receipt.total)}")
        }
        conversation.earcon(AgentEarcon.DONE)
        val verb = if (intent == Intent.BILL_PAY) "Paid" else "Order placed with"
        val eta = receipt.etaMinutes?.let { ", arriving in $it minutes" }.orEmpty()
        return ErrandOutcome.Completed(receipt, spec, checkout.lines, "$verb ${receipt.merchant}. ${rupees(receipt.total)}$eta.")
    }

    /** Re-run the last errand that stopped before payment, with its provider locked. */
    suspend fun resume(env: RouteEnvironment, conversation: ErrandConversation): ErrandOutcome {
        val cp = checkpoints.latest() ?: return ErrandOutcome.NeedsUser("There's nothing to resume.")
        val locked = cp.spec.copy(provider = cp.spec.provider.copy(preferred = cp.providerId, userLocked = true))
        return run(locked, env, conversation)
    }

    private suspend fun buildReadback(
        intent: Intent,
        executor: ErrandExecutor,
        checkout: LiveCheckout,
        removedTip: Paise?,
        notes: List<FinePrintFinding>,
        checkerWarnings: String,
        language: ReadbackTemplate.Language,
        speech: SpeechReadback?,
    ): String {
        val warnings = listOf(checkerWarnings, notes.joinToString(" ") { it.spoken }).filter { it.isNotBlank() }.joinToString(" ")
        val prefix = if (warnings.isNotBlank()) "Before you confirm: $warnings " else ""
        if (intent == Intent.BILL_PAY || intent == Intent.PHONE_RECHARGE) {
            val summary = (executor as? ai.glimpse.agent.bbps.BbpsBillPayExecutor)?.lastSummary
                ?: "${checkout.merchant}, ${rupees(checkout.total!!)}"
            val heard = speech?.render(language)?.let { "$it " }.orEmpty()
            return "$heard${prefix}Ready to pay $summary. Say confirm to pay."
        }
        val data = ReadbackData(
            merchant = checkout.merchant,
            items = checkout.lines.map { ReadbackItem(it.name, it.qty) },
            itemsTotal = checkout.itemsTotal,
            handlingFee = checkout.handlingFee,
            deliveryFee = checkout.deliveryFee,
            preSelectedTipRemoved = removedTip,
            total = checkout.total!!,
            address = checkout.address,
            etaMinutes = checkout.etaMinutes,
        )
        return prefix + ReadbackTemplate.render(data, language, speech)
    }

    private suspend fun cancelled(executor: ErrandExecutor, spoken: String): ErrandOutcome {
        runCatching { executor.cancel() }
        log(AuditKind.CONFIRMATION) { put("phrase", "cancelled") }
        return ErrandOutcome.Cancelled(spoken)
    }

    private suspend fun log(kind: AuditKind, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        val log = audit ?: return
        runCatching { log.append(kind, buildJsonObject(build).toString()) }
    }

    private fun rupees(p: Paise) = "₹${IndianCurrencyFormatter.formatPaiseAsRupees(p.value)}"

    private fun isCancelReply(answer: String): Boolean =
        ai.glimpse.common.TextNormalizer.normalize(answer).trimEnd('.', ' ') in CANCEL_REPLIES

    private companion object {
        val CANCEL_REPLIES = setOf("cancel", "cancel it", "stop", "no", "never mind", "nevermind", "leave it", "rehne do", "mat karo", "band karo", "cancel karo", "रहने दो", "मत करो", "कैंसल")
    }
}
