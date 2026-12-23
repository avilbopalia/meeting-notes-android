package com.meetingnotes.app.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.meetingnotes.app.audio.WavUtil
import com.meetingnotes.app.data.MeetingEntity
import com.meetingnotes.app.data.SegmentEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

object Exporter {
    private val DISPLAY_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun meetingDisplayDate(createdAt: Long): String =
        Instant.ofEpochMilli(createdAt)
            .atZone(ZoneId.systemDefault())
            .format(DISPLAY_DATE_FORMATTER)

    fun sanitizeFileName(raw: String, fallback: String = "meeting"): String {
        val cleaned = raw
            .replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]+"), "-")
            .replace(Regex("\\.{2,}"), ".")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("-{2,}"), "-")
            .trim(' ', '.', '-', '_')
            .take(80)
            .trim(' ', '.', '-', '_')
        return cleaned.ifBlank { fallback }
    }

    fun sanitizeFileNameWithExtension(fileName: String, fallback: String = "meeting"): String {
        val trimmed = fileName.trim()
        val dotIdx = trimmed.lastIndexOf('.')
        if (dotIdx > 0 && dotIdx < trimmed.length - 1) {
            val ext = trimmed.substring(dotIdx + 1)
            if (ext.length in 1..8 && ext.all { it.isLetterOrDigit() }) {
                val stem = sanitizeFileName(trimmed.substring(0, dotIdx), fallback = fallback)
                    .take(72)
                    .trim(' ', '.', '-', '_')
                    .ifBlank { fallback }
                return "$stem.$ext"
            }
        }
        return sanitizeFileName(trimmed, fallback = fallback)
    }

    fun isAllowedAudioFile(context: Context, file: File): Boolean = runCatching {
        if (!file.exists() || !file.isFile) return@runCatching false
        val canonical = file.canonicalFile
        val meetingsRoot = File(context.filesDir, "meetings").canonicalFile
        val cacheRoot = context.cacheDir.canonicalFile
        isUnderDirectory(canonical, meetingsRoot) || isUnderDirectory(canonical, cacheRoot)
    }.getOrDefault(false)

    private fun isUnderDirectory(file: File, dir: File): Boolean {
        val dirPath = dir.path.trimEnd(File.separatorChar) + File.separatorChar
        return file.path.startsWith(dirPath)
    }

    fun transcriptMarkdown(meeting: MeetingEntity, segments: List<SegmentEntity>): String {
        val title = meeting.title ?: meeting.aiTitle ?: ("Meeting " + meetingDisplayDate(meeting.createdAt))
        val body = segments.joinToString("\n\n") { segment ->
            val stamp = formatClock(segment.startMs)
            val speakerPrefix = segment.speaker?.let { "$it: " } ?: ""
            if (segment.startMs > 0) "[$stamp] $speakerPrefix${segment.text}" else "$speakerPrefix${segment.text}"
        }
        return "# $title\n\n$body\n"
    }

    fun fullMarkdown(
        meeting: MeetingEntity,
        segments: List<SegmentEntity>,
        minutesMarkdown: String?,
    ): String {
        val base = transcriptMarkdown(meeting, segments)
        return if (minutesMarkdown.isNullOrBlank()) base
        else base.trimEnd() + "\n\n---\n\n" + minutesMarkdown.trim() + "\n"
    }

    fun formatClock(ms: Long): String {
        val totalSeconds = ms / 1000
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        val h = m / 60
        return if (h > 0) "%d:%02d:%02d".format(h, m % 60, s) else "%d:%02d".format(m, s)
    }

    fun shareText(context: Context, subject: String, text: String) {
        // Large payloads can exceed Binder limits: share them as a file instead.
        if (text.length > 40_000) {
            val shared = runCatching {
                val dir = File(context.cacheDir, "shared").apply { mkdirs() }
                val uniqueName = "meeting-notes-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.md"
                val file = File(dir, uniqueName).apply { writeText(text) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TEXT, text.take(2_000))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Share"))
            }
            if (shared.isSuccess) return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share"))
    }

    fun shareAudio(context: Context, audioPath: String) {
        val file = File(audioPath)
        if (!isAllowedAudioFile(context, file)) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (file.extension.equals("wav", ignoreCase = true)) "audio/wav" else "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share recording"))
    }

    /** Writes bytes into Downloads/MeetingNotes/ via MediaStore (no storage permission needed). */
    fun saveBytesToDownloads(context: Context, fileName: String, mimeType: String, bytes: ByteArray): Result<Uri> = runCatching {
        val safeName = sanitizeFileNameWithExtension(fileName, fallback = "meeting-export")
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/MeetingNotes")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create file in Downloads")
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: error("Could not open output stream")
        uri
    }

    fun saveMarkdownToDownloads(context: Context, fileName: String, content: String): Result<Uri> =
        saveBytesToDownloads(context, fileName, "text/markdown", content.toByteArray())

    /** SubRip subtitles from the timestamped transcript. */
    fun srtText(segments: List<SegmentEntity>): String =
        segments.mapIndexed { index, seg ->
            "${index + 1}\n${srtTimestamp(seg.startMs)} --> ${srtTimestamp(seg.endMs)}\n${seg.text}"
        }.joinToString("\n\n").plus("\n")

    private fun srtTimestamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val h = t / 3_600_000; val m = (t % 3_600_000) / 60_000
        val s = (t % 60_000) / 1_000; val milli = t % 1_000
        return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
    }

    /** Paginated A4 PDF using [StaticLayout] for Unicode, CJK/RTL, and word/character wrapping. */
    fun pdfBytes(title: String, text: String): ByteArray {
        val doc = PdfDocument()
        val width = 595
        val height = 842
        val margin = 40f
        val contentWidth = (width - 2 * margin).toInt()
        val bodyPaint = TextPaint().apply {
            isAntiAlias = true
            typeface = Typeface.DEFAULT
            textSize = 11f
            color = Color.BLACK
        }
        val titlePaint = TextPaint().apply {
            isAntiAlias = true
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 16f
            color = Color.BLACK
        }

        var pageNumber = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
        var canvas = page.canvas
        var y = margin

        fun newPage() {
            doc.finishPage(page)
            pageNumber += 1
            page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
            canvas = page.canvas
            y = margin
        }

        fun drawLayout(block: String, paint: TextPaint, paragraphGap: Float) {
            val layout = StaticLayout.Builder.obtain(block, 0, block.length, paint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
            for (lineIdx in 0 until layout.lineCount) {
                val top = layout.getLineTop(lineIdx)
                val bottom = layout.getLineBottom(lineIdx)
                val lineHeight = (bottom - top).toFloat()
                if (y + lineHeight > height - margin) {
                    newPage()
                }
                canvas.save()
                canvas.translate(margin, y - top)
                canvas.clipRect(0f, top.toFloat(), contentWidth.toFloat(), bottom.toFloat())
                layout.draw(canvas)
                canvas.restore()
                y += lineHeight
            }
            y += paragraphGap
        }

        val cleanTitle = title.trim().take(120)
        if (cleanTitle.isNotEmpty()) {
            drawLayout(cleanTitle, titlePaint, paragraphGap = 12f)
        }
        for (rawLine in text.lines()) {
            if (rawLine.isBlank()) {
                y += 8f
                if (y > height - margin) newPage()
            } else {
                drawLayout(rawLine, bodyPaint, paragraphGap = 4f)
            }
        }
        doc.finishPage(page)
        val out = java.io.ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }

    /**
     * Extracts [startMs, endMs] of a meeting recording as standalone bytes.
     * WAV meetings are sliced byte-exactly (16 kHz mono s16 = 32 bytes/ms);
     * M4A meetings are copied via MediaExtractor/MediaMuxer to a temp file.
     * Bookmark clips are short (~30 s), so byte-array returns are fine.
     */
    fun clipBytes(context: Context, audioFile: File, startMs: Long, endMs: Long): ByteArray {
        require(audioFile.exists()) { "Audio file missing" }
        val start = startMs.coerceAtLeast(0)
        val end = endMs.coerceAtLeast(start + 1)
        return if (audioFile.extension.equals("wav", ignoreCase = true)) {
            val bytesPerMs = WavUtil.BYTES_PER_MS_16K_MONO_16BIT
            val dataStart = WavUtil.HEADER_BYTES.toLong()
            val from = (dataStart + start * bytesPerMs).coerceIn(0, audioFile.length())
            val to = (dataStart + end * bytesPerMs).coerceIn(from, audioFile.length())
            val slice = java.io.RandomAccessFile(audioFile, "r").use { raf ->
                raf.seek(from)
                val buf = ByteArray((to - from).toInt())
                raf.readFully(buf)
                buf
            }
            require(slice.isNotEmpty()) { "Clip range is outside the recording" }
            val out = java.io.ByteArrayOutputStream()
            out.write(WavUtil.wavHeaderBytes(slice.size.toLong()))
            out.write(slice)
            out.toByteArray()
        } else {
            clipMp4Bytes(context, audioFile, start, end)
        }
    }

    private fun clipMp4Bytes(context: Context, audioFile: File, startMs: Long, endMs: Long): ByteArray {
        val extractor = MediaExtractor()
        val tmpDir = File(context.cacheDir, "clips").apply { mkdirs() }
        val tmpFile = File(tmpDir, "clip-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}.m4a")
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(audioFile.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { trackIndex = i; format = f; break }
            }
            require(trackIndex >= 0 && format != null) { "No audio track in recording" }
            extractor.selectTrack(trackIndex)
            extractor.seekTo(startMs * 1_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true
            val info = MediaCodec.BufferInfo()
            val buffer = java.nio.ByteBuffer.allocate(1024 * 1024)
            var wroteAny = false
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val ptsUs = extractor.sampleTime
                if (ptsUs > endMs * 1_000L) break
                if (ptsUs >= startMs * 1_000L) {
                    buffer.position(0)
                    buffer.limit(size)
                    val sampleFlags = extractor.sampleFlags
                    var codecFlags = 0
                    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    }
                    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    }
                    info.set(0, size, ptsUs - startMs * 1_000L, codecFlags)
                    muxer.writeSampleData(outTrack, buffer, info)
                    wroteAny = true
                    buffer.clear()
                }
                extractor.advance()
            }
            require(wroteAny) { "Clip range is outside the recording" }
            muxer.stop()
            muxerStarted = false
            return tmpFile.readBytes()
        } finally {
            runCatching { extractor.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { tmpFile.delete() }
        }
    }

    /** Single-file HTML share page: title, minutes (when present), then transcript. */
    fun htmlText(meeting: MeetingEntity, segments: List<SegmentEntity>, minutesMarkdown: String?): String {
        fun esc(s: String) = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
        val title = meeting.title ?: meeting.aiTitle ?: ("Meeting " + meetingDisplayDate(meeting.createdAt))
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>")
            .append(esc(title)).append("</title><style>")
            .append("body{font-family:system-ui,sans-serif;margin:24px;line-height:1.5;color:#111}")
            .append("pre{white-space:pre-wrap;font-family:inherit}small{color:#666}</style></head><body>")
        sb.append("<h1>").append(esc(title)).append("</h1>")
        sb.append("<p><small>").append(esc(meetingDisplayDate(meeting.createdAt))).append("</small></p>")
        if (!minutesMarkdown.isNullOrBlank()) {
            sb.append("<h2>Minutes</h2><pre>").append(esc(minutesMarkdown.trim())).append("</pre>")
        }
        sb.append("<h2>Transcript</h2>")
        for (seg in segments) {
            val stamp = if (seg.startMs > 0) "[${formatClock(seg.startMs)}] " else ""
            val speaker = seg.speaker?.let { "$it: " } ?: ""
            sb.append("<p>").append(esc(stamp)).append(esc(speaker)).append(esc(seg.text)).append("</p>")
        }
        if (meeting.audioPath != null) {
            sb.append("<p><small>Recorded audio is kept in the Meeting Notes app.</small></p>")
        }
        sb.append("</body></html>\n")
        return sb.toString()
    }

    /** Structured JSON export of meeting metadata, transcript segments, and minutes. */
    fun meetingJson(
        meeting: MeetingEntity,
        segments: List<SegmentEntity>,
        minutesMarkdown: String? = null,
        minutesJson: String? = null,
    ): String {
        val root = JSONObject()
        root.put("id", meeting.id)
        root.put("title", meeting.title ?: meeting.aiTitle ?: ("Meeting " + meetingDisplayDate(meeting.createdAt)))
        meeting.title?.let { root.put("manualTitle", it) }
        meeting.aiTitle?.let { root.put("aiTitle", it) }
        root.put("createdAt", meeting.createdAt)
        root.put("createdAtFormatted", meetingDisplayDate(meeting.createdAt))
        meeting.endedAt?.let { root.put("endedAt", it) }
        root.put("durationMs", meeting.durationMs)
        root.put("status", meeting.status)
        root.put("source", meeting.source)
        meeting.engine?.let { root.put("engine", it) }
        root.put(
            "segments",
            JSONArray().apply {
                for (seg in segments) {
                    put(
                        JSONObject().apply {
                            put("seq", seg.seq)
                            put("startMs", seg.startMs)
                            put("endMs", seg.endMs)
                            seg.speaker?.let { put("speaker", it) }
                            put("text", seg.text)
                        }
                    )
                }
            },
        )
        val parsedMinutes = minutesJson?.takeIf { it.isNotBlank() }?.let {
            runCatching { JSONObject(it) }.getOrNull()
        }
        if (parsedMinutes != null) {
            root.put("minutes", parsedMinutes)
        } else if (!minutesMarkdown.isNullOrBlank()) {
            root.put("minutesMarkdown", minutesMarkdown.trim())
        }
        return root.toString(2)
    }
}
