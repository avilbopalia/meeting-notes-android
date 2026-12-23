package com.meetingnotes.app

import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.SegmentEntity
import com.meetingnotes.app.util.Exporter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExporterTest {
    private fun seg(
        id: Long,
        start: Long,
        end: Long,
        text: String,
        speaker: String? = null,
    ) = SegmentEntity(
        id = id,
        meetingId = 1,
        seq = id.toInt(),
        startMs = start,
        endMs = end,
        text = text,
        speaker = speaker,
    )

    private fun meeting(
        title: String? = null,
        aiTitle: String? = null,
        createdAt: Long = 1_700_000_000_000L,
        audioPath: String? = null,
    ) = MeetingEntity(
        id = 42L,
        title = title,
        aiTitle = aiTitle,
        createdAt = createdAt,
        endedAt = createdAt + 120_000L,
        durationMs = 120_000L,
        audioPath = audioPath,
        status = "DONE",
        source = "NATIVE",
        engine = "SHERPA",
    )

    @Test
    fun srtTextFormatsCues() {
        val srt = Exporter.srtText(
            listOf(
                seg(1, 0, 1_500, "Hello there"),
                seg(2, 61_250, 63_000, "Second line"),
            )
        )
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:01,500\nHello there"))
        assertTrue(srt.contains("2\n00:01:01,250 --> 00:01:03,000\nSecond line"))
        assertTrue(srt.endsWith("\n"))
    }

    @Test
    fun srtTextEmpty() {
        assertEquals("\n", Exporter.srtText(emptyList()))
    }

    @Test
    fun sanitizeFileNameStripsUnsafeCharsAndFallsBack() {
        val cases = listOf(
            "../Q4: Budget / Review? *2026*" to "Q4- Budget - Review- -2026",
            "  __..a\\b|c<d>e\"f..__  " to "a-b-c-d-e-f",
            "///:::***\n\t" to "meeting",
            "" to "meeting",
            "...." to "meeting",
        )
        for ((input, expected) in cases) {
            assertEquals("input='$input'", expected, Exporter.sanitizeFileName(input))
        }

        val longName = "A".repeat(120)
        assertEquals(80, Exporter.sanitizeFileName(longName).length)
        assertEquals("fallback-name", Exporter.sanitizeFileName("   ", fallback = "fallback-name"))
    }

    @Test
    fun transcriptMarkdownPrefersManualTitleThenAiTitleThenDate() {
        val segs = listOf(
            seg(1, 0L, 1_000L, "Opening remarks", speaker = "Speaker 1"),
            seg(2, 65_000L, 70_000L, "Budget approved", speaker = "Speaker 2"),
        )

        val manual = Exporter.transcriptMarkdown(
            meeting(title = "Manual Title", aiTitle = "AI Title"),
            segs,
        )
        assertTrue(manual.startsWith("# Manual Title\n\n"))
        assertTrue(manual.contains("Speaker 1: Opening remarks"))
        assertTrue(manual.contains("[1:05] Speaker 2: Budget approved"))

        val aiOnly = Exporter.transcriptMarkdown(
            meeting(title = null, aiTitle = "AI Fallback Title"),
            segs,
        )
        assertTrue(aiOnly.startsWith("# AI Fallback Title\n\n"))

        val dateOnly = Exporter.transcriptMarkdown(
            meeting(title = null, aiTitle = null, createdAt = 1_700_000_000_000L),
            segs,
        )
        val expectedDate = Exporter.meetingDisplayDate(1_700_000_000_000L)
        assertTrue(dateOnly.startsWith("# Meeting $expectedDate\n\n"))
    }

    @Test
    fun htmlTextEscapesQuotesAndXssPayloads() {
        val xssTitle = """<script>alert("xss")</script> & 'team'"""
        val xssBody = """<img src="x" onerror='alert(1)'> & done"""
        val html = Exporter.htmlText(
            meeting = meeting(title = xssTitle, audioPath = "/data/user/0/com.meetingnotes.app/files/meetings/a.m4a"),
            segments = listOf(seg(1, 5_000L, 6_000L, xssBody, speaker = "Speaker <1>")),
            minutesMarkdown = "## Summary\n- Check \"quotes\" & 'apostrophes' <tag>",
        )

        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<img "))
        assertTrue(html.contains("&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt; &amp; &#39;team&#39;"))
        assertTrue(html.contains("&lt;img src=&quot;x&quot; onerror=&#39;alert(1)&#39;&gt; &amp; done"))
        assertTrue(html.contains("Speaker &lt;1&gt;: "))
        assertTrue(html.contains("&quot;quotes&quot; &amp; &#39;apostrophes&#39; &lt;tag&gt;"))
        assertTrue(html.contains("Recorded audio is kept in the Meeting Notes app."))
    }

    @Test
    fun meetingJsonIncludesMetadataSegmentsAndMinutes() {
        val m = meeting(title = "Manual", aiTitle = "AI Heading")
        val segs = listOf(
            seg(1, 1_000L, 2_500L, "Hello world", speaker = "Speaker 1"),
            seg(2, 3_000L, 4_000L, "Next topic", speaker = null),
        )
        val minutesJson = """{"title":"AI Heading","summary":["Point A"],"decisions":["Go"]}"""

        val root = JSONObject(Exporter.meetingJson(m, segs, minutesMarkdown = "## Summary\n- Point A", minutesJson = minutesJson))
        assertEquals(42L, root.getLong("id"))
        assertEquals("Manual", root.getString("title"))
        assertEquals("Manual", root.getString("manualTitle"))
        assertEquals("AI Heading", root.getString("aiTitle"))
        assertEquals(120_000L, root.getLong("durationMs"))
        assertEquals("DONE", root.getString("status"))
        assertEquals("NATIVE", root.getString("source"))
        assertEquals("SHERPA", root.getString("engine"))

        val segArr = root.getJSONArray("segments")
        assertEquals(2, segArr.length())
        assertEquals("Speaker 1", segArr.getJSONObject(0).getString("speaker"))
        assertFalse(segArr.getJSONObject(1).has("speaker"))
        assertEquals("Next topic", segArr.getJSONObject(1).getString("text"))

        val parsedMinutes = root.getJSONObject("minutes")
        assertEquals("AI Heading", parsedMinutes.getString("title"))
        assertEquals("Point A", parsedMinutes.getJSONArray("summary").getString(0))
        assertFalse(root.has("minutesMarkdown"))

        val markdownFallback = JSONObject(
            Exporter.meetingJson(
                m.copy(title = null),
                segs,
                minutesMarkdown = "  ## Summary\n- Fallback  ",
                minutesJson = "{not-valid-json",
            )
        )
        assertEquals("AI Heading", markdownFallback.getString("title"))
        assertFalse(markdownFallback.has("manualTitle"))
        assertFalse(markdownFallback.has("minutes"))
        assertEquals("## Summary\n- Fallback", markdownFallback.getString("minutesMarkdown"))
    }

    @Test
    fun sanitizeFileNameWithExtensionPreservesExtensionAndCapsStemLength() {
        val longTitle = "Q4/Planning: " + "VeryLongMeetingTitle".repeat(6) // > 80 chars

        val mdResult = Exporter.sanitizeFileNameWithExtension("$longTitle.md")
        assertTrue(mdResult.endsWith(".md"))
        val mdStem = mdResult.removeSuffix(".md")
        assertTrue("stem length=${mdStem.length} should be <= 72", mdStem.length <= 72)
        assertFalse(mdStem.contains('/'))
        assertFalse(mdStem.contains(':'))

        val htmlResult = Exporter.sanitizeFileNameWithExtension("$longTitle.html")
        assertTrue(htmlResult.endsWith(".html"))
        val htmlStem = htmlResult.removeSuffix(".html")
        assertTrue("stem length=${htmlStem.length} should be <= 72", htmlStem.length <= 72)

        assertEquals("meeting.md", Exporter.sanitizeFileNameWithExtension("///..??.md"))
    }
}
