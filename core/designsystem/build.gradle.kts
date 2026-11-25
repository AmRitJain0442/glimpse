import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/**
 * Generates Kotlin sources from the brand kit so the app can never drift from it:
 *
 * - `GeneratedDotFont.kt` from `brand/dotmatrix-5x7.json` (glyph table + eye mark)
 * - `GeneratedBrandTokens.kt` from `brand/tokens.json` (colours + motion)
 *
 * Every character is emitted as a `\uXXXX` escape so punctuation such as `'` or `\`
 * cannot break the generated file.
 */
abstract class GenerateBrandSources : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val dotFontJson: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val tokensJson: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkgDir = outputDir.get().asFile.resolve("ai/glimpse/designsystem")
        pkgDir.deleteRecursively()
        pkgDir.mkdirs()
        pkgDir.resolve("GeneratedDotFont.kt").writeText(dotFontSource())
        pkgDir.resolve("GeneratedBrandTokens.kt").writeText(tokensSource())
    }

    @Suppress("UNCHECKED_CAST")
    private fun readJson(file: RegularFileProperty): Map<String, Any?> =
        JsonSlurper().parse(file.get().asFile, "UTF-8") as Map<String, Any?>

    private fun charLiteral(key: String): String {
        require(key.length == 1) { "Glyph key '$key' must be exactly one character" }
        return "'\\u%04X'".format(key[0].code)
    }

    private fun quote(row: String): String {
        require(row.all { it == '#' || it == '.' || it == '*' }) { "Bad bitmap row '$row'" }
        return "\"$row\""
    }

    @Suppress("UNCHECKED_CAST")
    private fun dotFontSource(): String {
        val font = readJson(dotFontJson)
        val cols = (font["cols"] as Number).toInt()
        val rows = (font["rows"] as Number).toInt()
        val glyphs = font["glyphs"] as Map<String, List<String>>
        val mark = (font["mark"] as Map<String, Any?>)["rows"] as List<String>
        return buildString {
            appendLine(HEADER.format("brand/dotmatrix-5x7.json"))
            appendLine("internal object GeneratedDotFont {")
            appendLine("    const val NAME: String = \"${font["name"]}\"")
            appendLine("    const val COLS: Int = $cols")
            appendLine("    const val ROWS: Int = $rows")
            appendLine("    const val LETTER_SPACING: Int = ${(font["letterSpacing"] as Number).toInt()}")
            appendLine("    const val WORD_SPACING: Int = ${(font["wordSpacing"] as Number).toInt()}")
            appendLine()
            appendLine("    /** Glyph bitmaps, '#' = lit dot, '.' = unlit dot. */")
            appendLine("    val GLYPHS: Map<Char, List<String>> = mapOf(")
            for ((key, bitmap) in glyphs) {
                require(bitmap.size == rows && bitmap.all { it.length == cols }) {
                    "Glyph '$key' is not ${cols}x$rows"
                }
                appendLine("        ${charLiteral(key)} to listOf(${bitmap.joinToString { quote(it) }}), // ${if (key.isBlank()) "space" else key}")
            }
            appendLine("    )")
            appendLine()
            appendLine("    /** Eye mark, '#' = ink, '*' = glint (accent), '.' = unlit. */")
            appendLine("    val MARK: List<String> = listOf(")
            mark.forEach { appendLine("        ${quote(it)},") }
            appendLine("    )")
            appendLine("}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun tokensSource(): String {
        val tokens = readJson(tokensJson)
        val color = tokens["color"] as Map<String, Any?>
        val motion = tokens["motion"] as Map<String, Any?>
        val durations = motion["durationsMs"] as Map<String, Number>
        val easing = (motion["easingCubicBezier"] as List<Number>).map { it.toFloat() }
        require(easing.size == 4) { "easingCubicBezier needs 4 numbers" }

        fun argb(hex: Any?): String {
            val s = (hex as String).removePrefix("#")
            require(s.length == 6 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "Bad colour $hex" }
            return "0xFF${s.uppercase()}"
        }

        fun palette(name: String): String {
            val p = color[name] as Map<String, Any?>
            return buildString {
                appendLine("    val ${name.uppercase()}: BrandPalette = BrandPalette(")
                p.forEach { (k, v) -> appendLine("        $k = ${argb(v)},") }
                append("    )")
            }
        }

        return buildString {
            appendLine(HEADER.format("brand/tokens.json"))
            appendLine("internal object GeneratedBrandTokens {")
            appendLine("    const val FOREST: Long = ${argb(color["forest"])}")
            appendLine("    const val GREEN: Long = ${argb(color["green"])}")
            appendLine("    const val MINT: Long = ${argb(color["mint"])}")
            appendLine()
            appendLine(palette("light"))
            appendLine()
            appendLine(palette("dark"))
            appendLine()
            appendLine("    val MOTION: BrandMotion = BrandMotion(")
            appendLine("        easing = floatArrayOf(${easing.joinToString { "${it}f" }}),")
            appendLine("        microMs = ${durations.getValue("micro").toInt()},")
            appendLine("        shortMs = ${durations.getValue("short").toInt()},")
            appendLine("        mediumMs = ${durations.getValue("medium").toInt()},")
            appendLine("        longMs = ${durations.getValue("long").toInt()},")
            appendLine("        dotRevealMsPerColumn = ${(motion["dotRevealMsPerColumn"] as Number).toInt()},")
            appendLine("        dotRevealMaxMs = ${(motion["dotRevealMaxMs"] as Number).toInt()},")
            appendLine("    )")
            appendLine("}")
        }
    }

    private companion object {
        const val HEADER = "// GENERATED by :core:designsystem:generateBrandSources from %s. Do not edit.\n" +
            "package ai.glimpse.designsystem\n"
    }
}

val generateBrandSources = tasks.register<GenerateBrandSources>("generateBrandSources") {
    description = "Generates the Glimpse Dot glyph table and brand tokens from brand/*.json"
    dotFontJson.set(rootProject.layout.projectDirectory.file("brand/dotmatrix-5x7.json"))
    tokensJson.set(rootProject.layout.projectDirectory.file("brand/tokens.json"))
    outputDir.set(layout.buildDirectory.dir("generated/brand/kotlin"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    sourceSets.named("main") {
        kotlin.srcDir(generateBrandSources.map { it.outputDir })
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit5.api)
    testImplementation(libs.junit5.params)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}
