package org.rsmod.content.other.reportbooth

import com.github.michaelbull.logging.InlineLogger
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets.UTF_16BE
import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Custom feature (not OSRS): the report booth's files, all in [dir] (local files only, no
 * network):
 * - `inbox.tsv`: one row per report, written here: id, utc time, player, tile, quests, skills,
 *   text. Keep it whole (never truncate or rotate it): it maps each report id to its player.
 * - `outbox.tsv`: replies, written by whoever answers (never by the server): id, reply text. A
 *   reply goes to the player who filed report `id`; replies to unknown ids are skipped, and a row
 *   whose id is not a number is logged once. Each line must be written whole, ending in a
 *   newline; a last line with no newline yet is left for the next read. UTF-8 is expected; a
 *   UTF-16 file (with its byte order mark) and Windows-1252 text are read too. Tabs and other
 *   control characters inside a reply read as spaces. A long reply shows as several messages.
 * - `delivered.tsv`: the replies already shown (id, reply text), so each shows once; the same
 *   text sent twice to one id shows once.
 *
 * Rows are tab-separated and one line each, so report text has tabs, newlines and other control
 * characters replaced by spaces ([sanitize]). A file error is logged, never thrown: a report then
 * is not filed and replies wait for the next read, but logins and booth use go on.
 *
 * Not thread-safe: only the game thread calls it.
 */
class ReportStore(private val dir: Path) {
    private val logger = InlineLogger()
    private var lastId = -1
    private val loggedBadRows = HashSet<String>()

    /**
     * Appends a report and returns its id, or null when [text] is blank once sanitized or the file
     * could not be written.
     */
    fun file(
        player: String,
        tile: String,
        quests: String,
        skills: String,
        text: String,
        now: Instant = Instant.now(),
    ): Int? {
        val clean = sanitize(text)
        if (clean.isEmpty()) return null
        // The text goes in the error too, so a report that could not be saved is not lost.
        return guarded("file the report '$clean' from $player", null) {
            val id = nextId()
            val time = now.truncatedTo(ChronoUnit.SECONDS).toString()
            val row = listOf("$id", time, player, tile, quests, skills, clean)
            append(INBOX, INBOX_HEADER, listOf(row))
            id
        }
    }

    /**
     * The game messages for [player]'s replies not shown before, oldest first; a reply longer than
     * [MAX_MESSAGE] is split at spaces into several. The replies are recorded as delivered in one
     * write, and only if that write works, so a reply is never recorded without being returned.
     * Replies to other players' reports are left alone.
     */
    fun takeReplies(player: String): List<String> =
        guarded("read replies", emptyList()) {
            val outbox = completeRows(dir.resolve(OUTBOX))
            if (outbox.isEmpty()) return@guarded emptyList()
            val mine = completeRows(dir.resolve(INBOX)).filter { it.size > 2 && it[2] == player }
            // Ids compare as numbers, so an outbox "007" answers report 7.
            val ids = mine.mapNotNullTo(HashSet()) { canonical(it[0]) }
            val delivered =
                completeRows(dir.resolve(DELIVERED)).mapTo(HashSet()) {
                    key(canonical(it[0]) ?: it[0], it.getOrElse(1) { "" })
                }
            val fresh = ArrayList<List<String>>()
            for (row in outbox) {
                if (row.size < 2) continue
                val id = canonical(row[0])
                if (id == null) {
                    val raw = row[0].trim()
                    if (loggedBadRows.add(raw)) logger.warn { "Report booth: outbox id '$raw'?" }
                    continue
                }
                val reply = oneLine(row.drop(1).joinToString(" "))
                if (id !in ids || reply.isEmpty() || key(id, reply) in delivered) continue
                delivered += key(id, reply)
                fresh += listOf(id, reply)
            }
            if (fresh.isEmpty()) return@guarded emptyList()
            append(DELIVERED, DELIVERED_HEADER, fresh)
            fresh.flatMap { (id, reply) -> split("Reply to report $id: $reply") }
        }

    private inline fun <T> guarded(what: String, fallback: T, block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            logger.error(e) { "Report booth: could not $what in $dir." }
            fallback
        } catch (e: UncheckedIOException) {
            logger.error(e) { "Report booth: could not $what in $dir." }
            fallback
        } catch (e: RuntimeException) {
            // Anything else (a file changed under us): logins and booth use must still go on.
            logger.error(e) { "Report booth: could not $what in $dir." }
            fallback
        }

    /**
     * One past the highest id in any of the files, so ids never repeat once used. Ids above
     * [MAX_ID] (an outbox typo) are ignored so they cannot push every later id up.
     */
    private fun nextId(): Int {
        if (lastId < 0) {
            lastId =
                listOf(INBOX, OUTBOX, DELIVERED)
                    .flatMap { completeRows(dir.resolve(it)) }
                    .mapNotNull { it[0].trim().toIntOrNull()?.takeIf { id -> id in 1..MAX_ID } }
                    .maxOrNull() ?: 0
        }
        return ++lastId
    }

    /**
     * Appends [rows] in one write; a header first if the file is empty, a newline first if it
     * lacks one.
     */
    private fun append(name: String, header: String, rows: List<List<String>>) {
        Files.createDirectories(dir)
        val path = dir.resolve(name)
        val lines = rows.joinToString("") { it.joinToString("\t") + "\n" }
        val size = if (Files.exists(path)) Files.size(path) else 0L
        val text =
            when {
                size == 0L -> header + "\n" + lines
                endsInNewline(path) -> lines
                else -> "\n" + lines
            }
        Files.writeString(path, text, UTF_8, CREATE, APPEND)
    }

    private fun endsInNewline(path: Path): Boolean =
        Files.newByteChannel(path).use { channel ->
            val size = channel.size()
            if (size == 0L) return@use true
            val last = ByteBuffer.allocate(1)
            channel.position(size - 1).read(last)
            last.get(0) == '\n'.code.toByte()
        }

    /**
     * The data rows of [path]: no header or `#` lines, and no unfinished last line. Lines end at
     * `\n` only (a stray `\r` inside a reply stays in its row).
     */
    private fun completeRows(path: Path): List<List<String>> {
        if (!Files.exists(path)) return emptyList()
        val text = decode(Files.readAllBytes(path))
        val complete = text.substring(0, text.lastIndexOf('\n') + 1)
        return complete
            .split('\n')
            .map { it.removeSuffix("\r") }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
    }

    private fun key(id: String, reply: String) = "$id\t$reply"

    /** [id] as a plain number ("007" is "7"), or null when it is not one. */
    private fun canonical(id: String): String? = id.trim().toIntOrNull()?.toString()

    companion object {
        const val INBOX = "inbox.tsv"
        const val OUTBOX = "outbox.tsv"
        const val DELIVERED = "delivered.tsv"
        const val INBOX_HEADER = "# id\tutc\tplayer\ttile\tquests\tskills\ttext"
        const val DELIVERED_HEADER = "# id\treply"

        /** The client's string input holds 80 characters a box. */
        const val MAX_BOX = 80
        /** A report takes up to three boxes. */
        const val MAX_BOXES = 3
        /** The longest report text: three full boxes and the spaces joining them. */
        const val MAX_TEXT = MAX_BOX * MAX_BOXES + MAX_BOXES - 1
        /**
         * The longest game message sent: the message packet holds at most 255 bytes and drops a
         * longer one, so replies are split well under that.
         */
        const val MAX_MESSAGE = 200

        /** The highest id counted; larger ones are typos. */
        private const val MAX_ID = 999_999
        private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

        /**
         * One line of plain text: tabs, newlines and other control characters become spaces,
         * runs of spaces collapse, and the ends are trimmed. Capped at [MAX_TEXT].
         */
        fun sanitize(text: String): String = oneLine(text).take(MAX_TEXT)

        /** [sanitize] without the cap: also used on replies. */
        private fun oneLine(text: String): String =
            text
                .map { if (it.isISOControl()) ' ' else it }
                .joinToString("")
                .replace(Regex(" {2,}"), " ")
                .trim()

        /**
         * [text] in pieces of at most [MAX_MESSAGE] characters, broken at the last space before
         * the limit (or mid-word when a word is longer).
         */
        fun split(text: String): List<String> {
            val out = ArrayList<String>()
            var rest = text
            while (rest.length > MAX_MESSAGE) {
                val space = rest.lastIndexOf(' ', MAX_MESSAGE)
                val cut = if (space > 0) space else MAX_MESSAGE
                out += rest.substring(0, cut)
                rest = rest.substring(cut).trimStart()
            }
            if (rest.isNotEmpty()) out += rest
            return out
        }

        /**
         * The text of a file: UTF-16 when it starts with a UTF-16 byte order mark, else UTF-8 (a
         * UTF-8 byte order mark dropped), with each line that is not valid UTF-8 read as
         * Windows-1252. Line by line: a reply appended in Windows-1252 must not change how the
         * older ones read, or they would no longer match `delivered.tsv` and show again.
         */
        fun decode(bytes: ByteArray): String {
            fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
            return when {
                at(0) == 0xFF && at(1) == 0xFE -> String(bytes, 2, bytes.size - 2, UTF_16LE)
                at(0) == 0xFE && at(1) == 0xFF -> String(bytes, 2, bytes.size - 2, UTF_16BE)
                at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF ->
                    byLine(bytes.copyOfRange(3, bytes.size))
                else -> byLine(bytes)
            }
        }

        /** Splits at the newline byte, which is the same in UTF-8 and Windows-1252. */
        private fun byLine(bytes: ByteArray): String = buildString {
            var start = 0
            for (i in bytes.indices) {
                if (bytes[i] != '\n'.code.toByte()) continue
                append(strictUtf8(bytes.copyOfRange(start, i + 1)))
                start = i + 1
            }
            append(strictUtf8(bytes.copyOfRange(start, bytes.size)))
        }

        private fun strictUtf8(bytes: ByteArray): String =
            try {
                UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            } catch (_: CharacterCodingException) {
                String(bytes, WINDOWS_1252)
            }
    }
}
