package com.meetingnotes.app

import com.meetingnotes.app.data.MinutesTemplate
import com.meetingnotes.app.llm.AskPrompt
import com.meetingnotes.app.llm.ChapterPrompt
import com.meetingnotes.app.llm.MinutesData
import com.meetingnotes.app.llm.MinutesPrompt
import com.meetingnotes.app.llm.ParticipantContribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MinutesParseTest {
    @Test
    fun parsesTitleAndActions() {
        val raw = """{"title":"Pricing review","summary":["Agreed pricing tiers"],
            "decisions":["Launch in March"],
            "action_items":[{"task":"Send quote","owner":"Ana","due":"Friday"}],
            "open_questions":[],"follow_ups":[]}"""
        val data = MinutesData.fromModelText(raw)
        assertEquals("Pricing review", data.title)
        assertEquals(1, data.actionItems.size)
        assertEquals("Send quote", data.actionItems[0].task)
        assertEquals("Ana", data.actionItems[0].owner)
        assertEquals("Friday", data.actionItems[0].due)
    }

    @Test
    fun toleratesMissingTitleAndFences() {
        val raw = "```json\n{\"summary\":[\"One point\"]}\n```"
        val data = MinutesData.fromModelText(raw)
        assertNull(data.title)
        assertEquals(listOf("One point"), data.summary)
    }

    @Test
    fun templateSystemPrompt() {
        assertEquals(MinutesPrompt.SYSTEM, MinutesPrompt.systemFor(MinutesTemplate.GENERAL))
        val standup = MinutesPrompt.systemFor(MinutesTemplate.STANDUP)
        assertTrue(standup.startsWith(MinutesPrompt.SYSTEM))
        assertTrue("standup" in standup.lowercase())
    }

    @Test
    fun roundTripJsonKeepsTitle() {
        val data = MinutesData(title = "T", summary = listOf("s"))
        assertTrue(data.toJson().contains("\"title\""))
    }

    @Test
    fun systemForAppendsAndNormalizesCustomInstruction() {
        val blankCustom = MinutesPrompt.systemFor(MinutesTemplate.GENERAL, "   \n\t  ")
        assertEquals(MinutesPrompt.SYSTEM, blankCustom)

        val withCustom = MinutesPrompt.systemFor(
            MinutesTemplate.DECISION_LOG,
            "  Keep   bullets\nshort\tand  clear  ",
        )
        assertTrue(withCustom.contains("Template: ${MinutesTemplate.DECISION_LOG.instruction}"))
        assertTrue(withCustom.endsWith("Custom instruction: Keep bullets short and clear"))

        val oversized = "x".repeat(650)
        val truncated = MinutesPrompt.systemFor(MinutesTemplate.GENERAL, oversized)
        val expectedSuffix = "Custom instruction: " + "x".repeat(500)
        assertTrue(truncated.endsWith(expectedSuffix))
    }

    @Test
    fun chapterAndAskPromptsFormatExpectedFields() {
        assertTrue(ChapterPrompt.SYSTEM.contains("\"chapters\""))
        assertTrue(ChapterPrompt.SYSTEM.contains("\"startMs\""))

        val longTranscript = "a".repeat(65_000)
        val chapterUser = ChapterPrompt.userPrompt(longTranscript)
        assertTrue(chapterUser.startsWith("Transcript with [startMs] prefixes:\n"))
        assertEquals("Transcript with [startMs] prefixes:\n".length + 60_000, chapterUser.length)

        assertTrue(AskPrompt.SYSTEM.contains("[12:34]"))
        assertTrue(AskPrompt.GLOBAL_SYSTEM.contains("12:34"))

        val noHistory = AskPrompt.userPrompt("Who owns launch?", "[0:10] Ana owns launch", "   ")
        assertEquals("Question: Who owns launch?\n\nTranscript excerpts:\n[0:10] Ana owns launch", noHistory)

        val withHistory = AskPrompt.userPrompt("When?", "[0:20] Friday", "Q: Who?\nA: Ana")
        assertTrue(withHistory.startsWith("Previous conversation:\nQ: Who?\nA: Ana\n\n"))
        assertTrue(withHistory.contains("Question: When?"))
    }

    @Test
    fun participantContributionParsesAndNormalizesEvents() {
        val raw = """
            Here is the response:
            ```json
            {
              "events": [
                {"kind": "question", "title": "  Latency ", "body": "What is p99?", "answer": "  About 120ms  "},
                {"kind": "unknown_type", "title": "", "body": "Key point noted", "answer": "   "},
                {"kind": "ACTION", "title": "Follow up", "body": "   "},
                {"kind": "suggestion", "body": "Add retries"}
              ]
            }
            ```
        """.trimIndent()

        val list = ParticipantContribution.listFromModelText(raw)
        assertEquals(3, list.size)

        assertEquals("QUESTION", list[0].kind)
        assertEquals("Latency", list[0].title)
        assertEquals("What is p99?", list[0].body)
        assertEquals("About 120ms", list[0].answer)

        assertEquals("POINT", list[1].kind)
        assertNull(list[1].title)
        assertEquals("Key point noted", list[1].body)
        assertNull(list[1].answer)

        assertEquals("SUGGESTION", list[2].kind)

        assertEquals(emptyList<ParticipantContribution>(), ParticipantContribution.listFromModelText("{}"))
        assertThrows(IllegalArgumentException::class.java) {
            ParticipantContribution.listFromModelText("no json here")
        }
    }

    @Test
    fun malformedAndPartialMinutesJsonEdgeCases() {
        assertThrows(IllegalArgumentException::class.java) {
            MinutesData.fromModelText("plain prose without braces")
        }

        val partial = """
            Sure, here you go:
            {
              "title": "${"T".repeat(100)}",
              "summary": ["  First point  ", "", "   "],
              "action_items": [
                {"task": "   ", "owner": "Bob"},
                {"task": "Prepare deck", "owner": "  ", "due": "Monday"},
                "Simple string task",
                ""
              ]
            }
            Hope that helps!
        """.trimIndent()

        val parsed = MinutesData.fromModelText(partial)
        assertEquals(80, parsed.title?.length)
        assertEquals(listOf("First point"), parsed.summary)
        assertEquals(emptyList<String>(), parsed.decisions)
        assertEquals(2, parsed.actionItems.size)
        assertEquals("Prepare deck", parsed.actionItems[0].task)
        assertNull(parsed.actionItems[0].owner)
        assertEquals("Monday", parsed.actionItems[0].due)
        assertEquals("Simple string task", parsed.actionItems[1].task)

        val md = parsed.toMarkdown()
        assertTrue(md.contains("## Summary"))
        assertTrue(md.contains("- First point"))
        assertTrue(md.contains("- [ ] Prepare deck (due: Monday)"))
        assertTrue(md.contains("- [ ] Simple string task"))
    }
}
