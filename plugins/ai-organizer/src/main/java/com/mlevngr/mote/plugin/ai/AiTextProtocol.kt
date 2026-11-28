package com.mlevngr.mote.plugin.ai

import com.mlevngr.mote.plugin.api.PluginAction
import com.mlevngr.mote.plugin.api.PluginRequest
import com.mlevngr.mote.plugin.api.PluginSelectionMode
import com.mlevngr.mote.plugin.api.hasSelection
import com.mlevngr.mote.plugin.api.replaceSelection
import com.mlevngr.mote.plugin.api.selectedText

/** A user-written instruction from the plugin settings, e.g. "会议纪要：整理成会议纪要". */
data class CustomInstruction(val name: String, val prompt: String) {
    val actionId: String get() = "$CUSTOM_PREFIX$name"

    companion object {
        const val CUSTOM_PREFIX = "custom:"
    }
}

/** Chat messages for one request, plus how to turn the model's reply into the full note. */
internal data class AiPromptPlan(
    val system: String,
    val user: String,
    val buildResult: (String) -> String
)

internal object AiTextProtocol {
    const val MAX_CUSTOM_INSTRUCTIONS = 20
    private const val MAX_CUSTOM_NAME = 20
    private const val CONTEXT_CHARS = 1_500

    private val fragmentInstructions = mapOf(
        "polish" to "Polish the fragment: fix grammar, typos and awkward wording while keeping its meaning, tone and length.",
        "concise" to "Make the fragment more concise. Remove redundancy and keep every fact.",
        "translate" to "Translate the fragment. If it is mainly Chinese, translate into natural English; otherwise translate into natural Simplified Chinese.",
        "to_list" to "Restructure the fragment into a clear Markdown bullet or numbered list, whichever fits better.",
        "continue" to "Write the text that should directly follow the fragment, matching its language, style and formatting. Return ONLY the new text, not the fragment itself."
    )

    val builtInActions: List<PluginAction> = listOf(
        PluginAction("organize", "AI 整理整篇笔记", "建立多级标题、重点格式和列表结构"),
        PluginAction("summary", "生成摘要并整理", "在保留正文的同时添加摘要和结构"),
        PluginAction("tasks", "提取任务与行动项", "把可执行事项整理成 Markdown 任务列表"),
        PluginAction("polish", "润色", "修正语病和措辞，保持原意", PluginSelectionMode.REQUIRED),
        PluginAction("concise", "精简", "去掉冗余，保留全部信息", PluginSelectionMode.REQUIRED),
        PluginAction("translate", "翻译（中↔英）", "中文译为英文，其他语言译为中文", PluginSelectionMode.REQUIRED),
        PluginAction("to_list", "整理成列表", "改写为项目符号或编号列表", PluginSelectionMode.REQUIRED),
        PluginAction("continue", "续写", "在选中文字后接着写", PluginSelectionMode.REQUIRED)
    )

    fun actions(custom: List<CustomInstruction>): List<PluginAction> = builtInActions + custom.map {
        PluginAction(it.actionId, it.name, it.prompt.take(60), PluginSelectionMode.OPTIONAL)
    }

    fun completionsUrl(endpoint: String): String {
        val clean = endpoint.trim().trimEnd('/')
        return if (clean.endsWith("/v1/chat/completions")) clean else "$clean/v1/chat/completions"
    }

    fun stripMarkdownFence(content: String): String {
        val trimmed = content.trim()
        if (!trimmed.startsWith("```") || !trimmed.endsWith("```")) return trimmed
        return trimmed.substringAfter('\n').substringBeforeLast("```").trim()
    }

    /** One instruction per line as `名称：指令` (full-width or ASCII colon); invalid lines are skipped. */
    fun parseCustomInstructions(text: String): List<CustomInstruction> = text.lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOfFirst { it == '：' || it == ':' }
            if (separator <= 0) return@mapNotNull null
            val name = line.substring(0, separator).trim().take(MAX_CUSTOM_NAME)
            val prompt = line.substring(separator + 1).trim()
            if (name.isEmpty() || prompt.isEmpty()) null else CustomInstruction(name, prompt)
        }
        .distinctBy(CustomInstruction::name)
        .take(MAX_CUSTOM_INSTRUCTIONS)
        .toList()

    /** @return null when the action is unknown or needs a selection the request does not carry. */
    fun plan(request: PluginRequest, custom: List<CustomInstruction>): AiPromptPlan? {
        val customInstruction = custom.firstOrNull { it.actionId == request.actionId }
        val fragmentInstruction = fragmentInstructions[request.actionId]
        return when {
            fragmentInstruction != null ->
                if (request.hasSelection) fragmentPlan(request, fragmentInstruction) else null
            customInstruction != null ->
                if (request.hasSelection) fragmentPlan(request, customInstruction.prompt)
                else notePlan(request, customInstruction.prompt)
            request.actionId in setOf("organize", "summary", "tasks") ->
                notePlan(request, "Requested operation: ${request.actionId}.")
            else -> null
        }
    }

    private fun notePlan(request: PluginRequest, instruction: String) = AiPromptPlan(
        system = """
            You are a Markdown document editor embedded in Mote. Return only the complete revised
            Markdown document, without code fences or explanations. Preserve every line containing
            "assets/" and every line beginning with "<!-- mote:" exactly and in the same order.
            Never invent attachment paths. Keep the user's language. Use concise hierarchical headings,
            bold for key terms, italic only for emphasis, bullet lists for parallel points, numbered lists
            for sequences, and task lists for actionable work. Do not discard factual content.
        """.trimIndent() + "\n" + instruction,
        user = buildString {
            appendLine("Note title: ${request.noteTitle}")
            appendLine("--- DOCUMENT START ---")
            appendLine(request.markdown)
            append("--- DOCUMENT END ---")
        },
        buildResult = { reply -> reply }
    )

    private fun fragmentPlan(request: PluginRequest, instruction: String): AiPromptPlan {
        val fragment = request.selectedText
        val before = request.markdown.substring(0, request.selectionStart).takeLast(CONTEXT_CHARS)
        val after = request.markdown.substring(request.selectionEnd).take(CONTEXT_CHARS)
        val continuing = request.actionId == "continue"
        return AiPromptPlan(
            system = """
                You edit one fragment of a Markdown note in Mote. The surrounding context is for
                reference only and must not be repeated. Return only the resulting text, without code
                fences, quotes, labels or explanations. Keep inline Markdown valid. Keep the user's
                language unless the instruction asks for a translation. Never write attachment paths
                or lines starting with "<!-- mote:".
                Instruction: $instruction
            """.trimIndent(),
            user = buildString {
                appendLine("Note title: ${request.noteTitle}")
                appendLine("--- CONTEXT BEFORE ---")
                appendLine(before)
                appendLine("--- FRAGMENT ---")
                appendLine(fragment)
                appendLine("--- CONTEXT AFTER ---")
                append(after)
            },
            buildResult = { reply ->
                val replacement = if (continuing) fragment + continuationJoiner(fragment, reply) + reply
                else reply
                request.replaceSelection(replacement)
            }
        )
    }

    /** Latin text needs a space between sentences; CJK text and existing whitespace do not. */
    internal fun continuationJoiner(fragment: String, continuation: String): String {
        val last = fragment.lastOrNull() ?: return ""
        val first = continuation.firstOrNull() ?: return ""
        if (last.isWhitespace() || first.isWhitespace()) return ""
        return if (last.code < 0x2E80 && first.code < 0x2E80) " " else ""
    }
}
