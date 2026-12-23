package com.meetingnotes.app.ui

import com.meetingnotes.app.data.SegmentSearchHit
import com.meetingnotes.app.util.Exporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class FormatAndSearchTest {
    @Test
    fun durationAndClockFormatBoundaryValues() {
        assertEquals("—", Format.duration(-1L))
        assertEquals("—", Format.duration(0L))
        assertEquals("0:00", Format.duration(500L))
        assertEquals("0:09", Format.duration(9_000L))
        assertEquals("1:05", Format.duration(65_000L))
        assertEquals("1:01:01", Format.duration(3_661_000L))

        assertEquals("0:00", Format.clock(0L))
        assertEquals("0:59", Format.clock(59_999L))
        assertEquals("10:00", Format.clock(600_000L))
        assertEquals("2:05:09", Format.clock((2 * 3600 + 5 * 60 + 9) * 1_000L))
        assertEquals(Format.clock(3_661_000L), Exporter.formatClock(3_661_000L))
    }

    @Test
    fun agoFormatsRelativeAndFallbackDates() {
        val now = 1_700_000_000_000L
        assertEquals("just now", Format.ago(now + 1_000L, nowMs = now))
        assertEquals("just now", Format.ago(now - 59_000L, nowMs = now))
        assertEquals("1 min ago", Format.ago(now - 60_000L, nowMs = now))
        assertEquals("3 hr ago", Format.ago(now - 3 * 3_600_000L, nowMs = now))
        assertEquals("2 days ago", Format.ago(now - 2 * 86_400_000L, nowMs = now))

        val older = Format.ago(now - 10 * 86_400_000L, nowMs = now)
        assertTrue(older.isNotBlank() && !older.endsWith("ago"))
    }

    @Test
    fun dateTimeAndFormatDayAreConsistentAndThreadSafe() {
        val epochs = listOf(
            1_700_000_000_000L,
            1_710_500_000_000L,
            1_725_000_000_000L,
            1_735_000_000_000L,
        )
        val expected = epochs.associateWith { epoch ->
            val formatted = Format.dateTime(epoch)
            assertEquals(formatted, Format.formatDay(epoch))
            formatted
        }

        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (0 until 200).map { i ->
                val epoch = epochs[i % epochs.size]
                Callable {
                    val actualDateTime = Format.dateTime(epoch)
                    val actualDay = Format.formatDay(epoch)
                    assertEquals(expected[epoch], actualDateTime)
                    assertEquals(expected[epoch], actualDay)
                    actualDateTime
                }
            }
            val futures = pool.invokeAll(tasks)
            for (future in futures) {
                assertTrue(future.get().isNotBlank())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun searchHitSortingAndExcerptLabelFormatting() {
        val hits = listOf(
            SegmentSearchHit(1L, 10L, 12_000L, "Earlier meeting late segment", "Alpha", null, 1_000L),
            SegmentSearchHit(2L, 20L, 30_000L, "Newer meeting second hit", null, "AI Beta", 2_000L),
            SegmentSearchHit(3L, 20L, 5_000L, "Newer meeting first hit", null, "AI Beta", 2_000L),
        )
        val ordered = hits.sortedWith(
            compareByDescending<SegmentSearchHit> { it.meetingCreatedAt }
                .thenBy { it.startMs }
        )
        assertEquals(listOf(3L, 2L, 1L), ordered.map { it.segmentId })

        val excerpts = ordered.joinToString("\n") { hit ->
            val label = hit.meetingTitle ?: hit.meetingAiTitle ?: Format.dateTime(hit.meetingCreatedAt)
            "[$label \u00b7 ${Format.clock(hit.startMs)}] ${hit.text}"
        }
        assertTrue(excerpts.contains("[AI Beta \u00b7 0:05] Newer meeting first hit"))
        assertTrue(excerpts.contains("[Alpha \u00b7 0:12] Earlier meeting late segment"))
    }
}
