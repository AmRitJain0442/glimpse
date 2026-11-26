package ai.glimpse.perception

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class ExtractedTable(
    val title: String = "",
    val headers: List<String>,
    val rows: List<List<String>>,
) {
    init {
        require(headers.isNotEmpty()) { "Table needs headers" }
        require(rows.all { it.size == headers.size }) { "Every row must have ${headers.size} cells" }
    }
}

/**
 * Chart-to-table navigator (PRD §7 Phase 2). Turns chart images and scanned tables into a
 * real table the user can arrow through; every cell is spoken with its row and column header.
 */
class TableNavigator(private val table: ExtractedTable) {
    var row = 0
        private set
    var col = 0
        private set

    fun overview(): String {
        val title = table.title.ifBlank { "Table" }
        return "$title: ${table.rows.size} rows, ${table.headers.size} columns. Columns: ${table.headers.joinToString(", ")}."
    }

    fun current(): String {
        if (table.rows.isEmpty()) return "The table is empty."
        val rowLabel = table.rows[row][0]
        val header = table.headers[col]
        val value = table.rows[row][col]
        return if (col == 0) "$header: $value." else "$rowLabel, $header: $value."
    }

    fun next(): String = move(0, 1)
    fun previous(): String = move(0, -1)
    fun down(): String = move(1, 0)
    fun up(): String = move(-1, 0)

    fun readRow(): String {
        if (table.rows.isEmpty()) return "The table is empty."
        return table.headers.zip(table.rows[row]).joinToString("; ") { (h, v) -> "$h $v" } + "."
    }

    fun whereAmI(): String = "Row ${row + 1} of ${table.rows.size}, column ${col + 1} of ${table.headers.size}, ${table.headers[col]}."

    private fun move(dr: Int, dc: Int): String {
        if (table.rows.isEmpty()) return "The table is empty."
        val nr = row + dr
        val nc = col + dc
        if (nr !in table.rows.indices || nc !in table.headers.indices) return "Edge of table. ${current()}"
        row = nr
        col = nc
        return current()
    }
}

/** Uses Gemini Flash (documents tier) with a strict schema to extract a table from an image. */
class ChartTableExtractor(
    private val llm: LlmClient,
    private val models: ModelConfig = ModelConfig(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun extract(snapshot: Snapshot): ExtractedTable? {
        val response = llm.generateContent(
            LlmRequest(
                model = models.flash,
                systemInstruction = "Extract the chart or table in the image as a table. For charts, one row per category and one column per series, values as printed. Never invent values; leave a cell empty if unreadable. The first column is the row label.",
                messages = listOf(LlmMessage(parts = listOf(LlmPart.Image("image/jpeg", java.util.Base64.getEncoder().encodeToString(snapshot.jpeg)), LlmPart.Text("Extract the table.")))),
                responseJsonSchema = SCHEMA,
                temperature = 0.0,
            ),
        )
        return runCatching { json.decodeFromString(ExtractedTable.serializer(), response.text) }.getOrNull()
    }

    private companion object {
        val SCHEMA = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("title") { put("type", "string") }
                putJsonObject("headers") { put("type", "array"); putJsonObject("items") { put("type", "string") } }
                putJsonObject("rows") {
                    put("type", "array")
                    putJsonObject("items") { put("type", "array"); putJsonObject("items") { put("type", "string") } }
                }
            }
            putJsonArray("required") { add(JsonPrimitive("headers")); add(JsonPrimitive("rows")) }
        }
    }
}
