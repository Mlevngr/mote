package com.mlevngr.mote.plugin.ai

import com.mlevngr.mote.plugin.api.PluginRequest
import com.mlevngr.mote.plugin.api.PluginSelectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPromptPlanTest {
    @Test fun `custom instructions accept both colon styles and skip invalid lines`() {
        val parsed = AiTextProtocol.parseCustomInstructions(
            "会议纪要：整理成会议纪要\nEmail: rewrite as a polite email\n没有冒号\n：缺名称\n空指令：\n会议纪要：重复"
        )
        assertEquals(
            listOf(
                CustomInstruction("会议纪要", "整理成会议纪要"),
                CustomInstruction("Email", "rewrite as a polite email")
            ),
            parsed
        )
    }

    @Test fun `custom actions work on a selection when present`() {
        val actions = AiTextProtocol.actions(listOf(CustomInstruction("纪要", "整理")))
        assertEquals(PluginSelectionMode.OPTIONAL, actions.last().selectionMode)
        assertEquals("custom:纪要", actions.last().id)
    }

    @Test fun `fragment actions replace only the selection`() {
        val request = request("# T\nteh cat sat\nend", "polish", 4, 15)
        val plan = AiTextProtocol.plan(request, emptyList())!!

        assertTrue("teh cat sat" in plan.user)
        assertEquals("# T\nThe cat sat.\nend", plan.buildResult("The cat sat."))
    }

    @Test fun `continue appends after the selection with a joiner for latin text`() {
        val request = request("Once upon a time.", "continue", 0, 17)
        val plan = AiTextProtocol.plan(request, emptyList())!!
        assertEquals("Once upon a time. There was a cat.", plan.buildResult("There was a cat."))

        val chinese = request("从前有座山。", "continue", 0, 6)
        assertEquals("从前有座山。山里有座庙。", AiTextProtocol.plan(chinese, emptyList())!!.buildResult("山里有座庙。"))
    }

    @Test fun `selection actions without a selection are rejected`() {
        assertNull(AiTextProtocol.plan(request("abc", "polish", -1, -1), emptyList()))
        assertNull(AiTextProtocol.plan(request("abc", "unknown", -1, -1), emptyList()))
    }

    @Test fun `whole note custom instruction returns the full reply`() {
        val custom = listOf(CustomInstruction("纪要", "整理成会议纪要"))
        val plan = AiTextProtocol.plan(request("raw notes", "custom:纪要", -1, -1), custom)!!
        assertTrue("整理成会议纪要" in plan.system)
        assertEquals("# 纪要", plan.buildResult("# 纪要"))
    }

    private fun request(markdown: String, action: String, start: Int, end: Int) = PluginRequest(
        sessionId = "s",
        requestId = "r",
        actionId = action,
        baseRevision = "rev",
        noteTitle = "Note",
        markdown = markdown,
        selectionStart = start,
        selectionEnd = end
    )
}
