package ai.glimpse.intent

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import ai.glimpse.policy.Intent
import ai.glimpse.policy.TaskSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * User preference memory injected into [TaskCompiler] so requests like
 * "my usual milk" resolve deterministically to saved SKUs, addresses, and providers.
 */
data class PreferenceMemory(
    val usualItems: Map<String, String> = emptyMap(),
    val savedAddresses: List<String> = emptyList(),
    val preferredProvider: String? = null,
    val contacts: Map<String, String> = emptyMap(),
)

class TaskCompilationException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Compiles cleaned natural-language speech plus [PreferenceMemory] into a
 * validated [TaskSpec] using Gemini's strict JSON-schema structured output.
 *
 * Validation guarantees:
 * - Rejects malformed JSON, intents outside the closed [Intent] registry, non-positive quantities, or negative paise.
 * - Never lets the LLM set `tier`: any LLM-supplied `tier` field is always cleared to `null`,
 *   leaving tier classification exclusively to the deterministic `PolicyEngine`.
 */
class TaskCompiler(
    private val llmClient: LlmClient,
    private val modelConfig: ModelConfig = ModelConfig(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun compile(
        cleanedText: String,
        preferenceMemory: PreferenceMemory = PreferenceMemory(),
    ): TaskSpec {
        val text = cleanedText.trim()
        if (text.isEmpty()) {
            throw TaskCompilationException("Cannot compile blank utterance")
        }

        val prompt = buildPrompt(text, preferenceMemory)
        val response = try {
            llmClient.generateContent(
                LlmRequest(
                    model = modelConfig.flashLite,
                    systemInstruction = SYSTEM_INSTRUCTION,
                    messages = listOf(LlmMessage(parts = listOf(LlmPart.Text(prompt)))),
                    responseJsonSchema = TASK_SPEC_JSON_SCHEMA,
                    temperature = 0.0,
                ),
            )
        } catch (e: Exception) {
            throw TaskCompilationException(
                "LLM call failed during task compilation: ${e.message ?: e::class.simpleName}",
                e,
            )
        }

        return parseAndValidate(response.text)
    }

    internal fun parseAndValidate(rawJson: String): TaskSpec {
        val element = try {
            json.parseToJsonElement(rawJson)
        } catch (e: Exception) {
            throw TaskCompilationException("Malformed JSON from TaskCompiler LLM", e)
        }

        if (element !is JsonObject) {
            throw TaskCompilationException("TaskCompiler expected a JSON object")
        }

        val decoded = try {
            json.decodeFromJsonElement(TaskSpec.serializer(), element)
        } catch (e: Exception) {
            throw TaskCompilationException("Invalid TaskSpec JSON structure: ${e.message}", e)
        }

        val registeredIntent = Intent.fromWireName(decoded.intent)
            ?: throw TaskCompilationException("Unknown intent identifier: '${decoded.intent}'")

        for ((index, item) in decoded.items.withIndex()) {
            if (item.query.isBlank()) {
                throw TaskCompilationException("TaskItem[$index] has blank query")
            }
            if (item.qty <= 0) {
                throw TaskCompilationException("TaskItem[$index] has non-positive qty: ${item.qty}")
            }
            if (item.constraint?.isBlank() == true) {
                throw TaskCompilationException("TaskItem[$index] has blank constraint")
            }
        }

        // Security invariant: never allow the LLM to set or spoof the action tier.
        return decoded.copy(
            intent = registeredIntent.wireName,
            llmClaimedTier = null,
        )
    }

    internal fun buildPrompt(cleanedText: String, memory: PreferenceMemory): String = buildString {
        appendLine("User utterance:")
        appendLine(cleanedText)
        appendLine()
        if (!memory.preferredProvider.isNullOrBlank()) {
            appendLine("Default preferred provider: ${memory.preferredProvider}")
        }
        if (memory.usualItems.isNotEmpty()) {
            appendLine("Usual items memory:")
            memory.usualItems.forEach { (key, resolved) ->
                appendLine("- $key -> $resolved")
            }
        }
        if (memory.savedAddresses.isNotEmpty()) {
            appendLine("Saved address refs: ${memory.savedAddresses.joinToString(", ")}")
        }
        if (memory.contacts.isNotEmpty()) {
            appendLine("Known contacts:")
            memory.contacts.forEach { (name, relationOrHandle) ->
                appendLine("- $name: $relationOrHandle")
            }
        }
    }

    companion object {
        private val SYSTEM_INSTRUCTION = """
You compile a blind user's cleaned voice request and preference memory into a structured TaskSpec JSON object.
Rules:
1. Choose intent strictly from the schema enum: ${Intent.allWireNames.joinToString(", ")}.
2. Set payment.capPaise (100 paise = 1 INR) ONLY to the user's explicit spending ceiling if stated (e.g. "under ₹500" -> 50000); otherwise 0. Never place item prices or total amounts there.
3. Resolve "usual" items and addresses from preference memory when applicable and mark source="memory". Capture unit/attribute qualifiers (e.g. "kg", "unsweetened") in items[].constraint.
4. Put unresolved choices into ambiguities[].
5. Output ONLY JSON matching the provided schema.
""".trimIndent()

        val TASK_SPEC_JSON_SCHEMA = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("intent") {
                    put("type", "string")
                    put("minLength", 1)
                    putJsonArray("enum") {
                        Intent.allWireNames.forEach { add(JsonPrimitive(it)) }
                    }
                }
                putJsonObject("provider") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("preferred") {
                            putJsonArray("type") {
                                add(JsonPrimitive("string"))
                                add(JsonPrimitive("null"))
                            }
                        }
                        putJsonObject("userLocked") { put("type", "boolean") }
                    }
                    putJsonArray("required") {
                        add(JsonPrimitive("preferred"))
                        add(JsonPrimitive("userLocked"))
                    }
                    put("additionalProperties", false)
                }
                putJsonObject("items") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("query") {
                                put("type", "string")
                                put("minLength", 1)
                            }
                            putJsonObject("resolved") {
                                put("type", "string")
                                put("minLength", 1)
                            }
                            putJsonObject("qty") {
                                put("type", "integer")
                                put("minimum", 1)
                            }
                            putJsonObject("constraint") {
                                put("type", "string")
                                put("minLength", 1)
                            }
                            putJsonObject("source") {
                                put("type", "string")
                                put("minLength", 1)
                            }
                        }
                        putJsonArray("required") {
                            add(JsonPrimitive("query"))
                            add(JsonPrimitive("qty"))
                        }
                        put("additionalProperties", false)
                    }
                }
                putJsonObject("delivery") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("addressRef") {
                            put("type", "string")
                            put("minLength", 1)
                        }
                        putJsonObject("deadline") {
                            put("type", "string")
                            put("format", "offset-timestamp")
                            put(
                                "pattern",
                                "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2}(\\.[0-9]+)?)?(Z|[+-][0-9]{2}:[0-9]{2})$",
                            )
                        }
                    }
                    putJsonArray("required") {}
                    put("additionalProperties", false)
                }
                putJsonObject("payment") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("method") {
                            put("type", "string")
                            putJsonArray("enum") {
                                add(JsonPrimitive("upi_user_pin"))
                                add(JsonPrimitive("wallet"))
                                add(JsonPrimitive("cod"))
                                add(JsonPrimitive("none"))
                            }
                        }
                        putJsonObject("capPaise") {
                            put("type", "integer")
                            put("minimum", 0)
                        }
                    }
                    putJsonArray("required") {
                        add(JsonPrimitive("method"))
                        add(JsonPrimitive("capPaise"))
                    }
                    put("additionalProperties", false)
                }
                putJsonObject("ambiguities") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "string")
                        put("minLength", 1)
                    }
                }
                putJsonObject("tier") {
                    put("type", "string")
                    putJsonArray("enum") {
                        add(JsonPrimitive("T0"))
                        add(JsonPrimitive("T1"))
                        add(JsonPrimitive("T2"))
                        add(JsonPrimitive("T3"))
                        add(JsonPrimitive("T4"))
                    }
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("intent"))
                add(JsonPrimitive("provider"))
                add(JsonPrimitive("items"))
                add(JsonPrimitive("payment"))
                add(JsonPrimitive("ambiguities"))
            }
            put("additionalProperties", false)
        }
    }
}
