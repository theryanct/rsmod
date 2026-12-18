package org.rsmod.content.other.reportbooth

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets.UTF_16BE
import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ReportStoreTest {
    @TempDir lateinit var dir: Path

    @Test
    fun `a report appends one row with every column`() {
        val store = ReportStore(dir)
        val id = store.file("bob", "3222,3218,0", "Cook's Assistant=1/2", "attack=1", "stuck", NOW)
        assertEquals(1, id)
        val row = "1\t2026-12-13T12:00:00Z\tbob\t3222,3218,0\tCook's Assistant=1/2\tattack=1\tstuck"
        assertEquals(listOf(ReportStore.INBOX_HEADER, row), lines(ReportStore.INBOX))
    }

    @Test
    fun `report text is one clean line, capped at the input length`() {
        assertEquals("a b c d", ReportStore.sanitize("  a\tb\r\nc\u0007 d  "))
        assertEquals(ReportStore.MAX_TEXT, ReportStore.sanitize("x".repeat(300)).length)
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "tab\there\nnewline")
        assertEquals("tab here newline", lines(ReportStore.INBOX).last().split('\t').last())
    }

    @Test
    fun `blank text writes nothing`() {
        assertNull(ReportStore(dir).file("bob", "0,0,0", "", "", " \t\n "))
        assertFalse(Files.exists(dir.resolve(ReportStore.INBOX)))
    }

    @Test
    fun `ids carry on after a restart`() {
        ReportStore(dir).file("bob", "0,0,0", "", "", "one")
        ReportStore(dir).file("bob", "0,0,0", "", "", "two")
        assertEquals(3, ReportStore(dir).file("bob", "0,0,0", "", "", "three"))
    }

    @Test
    fun `a reply shows once, to the reporter only`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        store.file("amy", "0,0,0", "", "", "hers")
        outbox("1\tgot it\n2\tnot for bob\n")
        assertEquals(listOf("Reply to report 1: got it"), store.takeReplies("bob"))
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
        // A fresh store (a restart) still knows it was shown.
        assertEquals(emptyList<String>(), ReportStore(dir).takeReplies("bob"))
        outbox("1\tgot it\n2\tnot for bob\n1\tdeployed\n")
        assertEquals(listOf("Reply to report 1: deployed"), store.takeReplies("bob"))
        assertEquals(listOf("Reply to report 2: not for bob"), store.takeReplies("amy"))
    }

    @Test
    fun `an unfinished last outbox line waits for its newline`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        outbox("1\thalf writ")
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
        outbox("1\thalf written\n")
        assertEquals(listOf("Reply to report 1: half written"), store.takeReplies("bob"))
    }

    @Test
    fun `three full boxes keep every character`() {
        val boxes = List(ReportStore.MAX_BOXES) { "y".repeat(ReportStore.MAX_BOX) }
        val joined = boxes.joinToString(" ")
        assertEquals(joined, ReportStore.sanitize(joined))
    }

    @Test
    fun `a byte order mark, a tab in a reply and an unknown id are handled`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        outbox(Char(0xFEFF) + "1\tfixed\tin b10\n99\tnobody\n")
        assertEquals(listOf("Reply to report 1: fixed in b10"), store.takeReplies("bob"))
    }

    @Test
    fun `a bad byte, a stray carriage return and a typo id do no harm`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        val bytes =
            "1\tcaf".toByteArray() +
                byteArrayOf(0xE9.toByte()) +
                "\n1\tone\rline\n999999999\tlost\n".toByteArray()
        Files.write(dir.resolve(ReportStore.OUTBOX), bytes)
        // Not valid UTF-8, so that line reads as Windows-1252: 0xE9 is an e with an acute accent.
        val cafe = "Reply to report 1: caf" + Char(0xE9)
        assertEquals(listOf(cafe, "Reply to report 1: one line"), store.takeReplies("bob"))
        assertEquals(2, ReportStore(dir).file("bob", "0,0,0", "", "", "next"))
    }

    @Test
    fun `a line appended in another encoding does not show old replies again`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        val accent = Char(0xE9)
        outbox("1\tcaf$accent\n")
        assertEquals(listOf("Reply to report 1: caf$accent"), store.takeReplies("bob"))
        val ansi = "1\tr${accent}sum$accent\n".toByteArray(Charset.forName("windows-1252"))
        Files.write(dir.resolve(ReportStore.OUTBOX), ansi, StandardOpenOption.APPEND)
        val next = "Reply to report 1: r${accent}sum$accent"
        assertEquals(listOf(next), store.takeReplies("bob"))
    }

    @Test
    fun `ids never repeat after the inbox loses rows`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "one")
        store.file("bob", "0,0,0", "", "", "two")
        outbox("2\tanswered\n")
        Files.delete(dir.resolve(ReportStore.INBOX))
        assertEquals(3, ReportStore(dir).file("amy", "0,0,0", "", "", "new"))
    }

    @Test
    fun `a row is never glued onto a line missing its newline`() {
        Files.writeString(dir.resolve(ReportStore.INBOX), ReportStore.INBOX_HEADER + "\n7\tbroken")
        val store = ReportStore(dir)
        assertEquals(1, store.file("bob", "0,0,0", "", "", "after"))
        assertEquals("1", lines(ReportStore.INBOX).last().split('\t').first())
    }

    @Test
    fun `a file error is logged, not thrown`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        // A directory where the outbox should be: reading it fails.
        Files.createDirectory(dir.resolve(ReportStore.OUTBOX))
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
        // A file where the directory should be: writing fails.
        val blocked = dir.resolve("blocked")
        Files.writeString(blocked, "")
        assertNull(ReportStore(blocked).file("bob", "0,0,0", "", "", "lost"))
    }

    @Test
    fun `a long reply is split at spaces and recorded once, whole`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        val words = List(100) { "word$it" }.joinToString(" ")
        outbox("1\t$words\n")
        val messages = store.takeReplies("bob")
        assertTrue(messages.size > 1) { "one message: $messages" }
        assertTrue(messages.all { it.length <= ReportStore.MAX_MESSAGE }) { "too long: $messages" }
        assertEquals("Reply to report 1: $words", messages.joinToString(" "))
        assertEquals(listOf("1\t$words"), lines(ReportStore.DELIVERED).drop(1))
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
    }

    @Test
    fun `a word longer than a message is cut, not lost`() {
        val word = "x".repeat(ReportStore.MAX_MESSAGE * 2 + 5)
        val pieces = ReportStore.split(word)
        assertEquals(listOf(200, 200, 5), pieces.map { it.length })
        assertEquals(word, pieces.joinToString(""))
    }

    @Test
    fun `a UTF-16 outbox and a Windows-1252 outbox both read`() {
        val text = "1\tcaf" + Char(0xE9) + "\n"
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(UTF_16LE)
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(UTF_16BE)
        val cp1252 = text.toByteArray(Charset.forName("windows-1252"))
        for (bytes in listOf(le, be, cp1252)) assertEquals(text, ReportStore.decode(bytes))
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()
        assertEquals(text, ReportStore.decode(utf8Bom))
    }

    @Test
    fun `a reply is not recorded when the delivered file cannot be written`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        val delivered = dir.resolve(ReportStore.DELIVERED)
        Files.writeString(delivered, ReportStore.DELIVERED_HEADER + "\n")
        outbox("1\tlater\n")
        // A read-only delivered file: the read works, the append fails, so nothing is shown and
        // nothing is recorded.
        assertTrue(delivered.toFile().setWritable(false))
        assertFalse(Files.isWritable(delivered)) { "delivered.tsv still writable (run as root?)" }
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
        assertTrue(delivered.toFile().setWritable(true))
        assertEquals(listOf(ReportStore.DELIVERED_HEADER), lines(ReportStore.DELIVERED))
        assertEquals(listOf("Reply to report 1: later"), store.takeReplies("bob"))
    }

    @Test
    fun `an outbox id with leading zeros answers that report`() {
        val store = ReportStore(dir)
        store.file("bob", "0,0,0", "", "", "mine")
        outbox("001\tpadded\n")
        assertEquals(listOf("Reply to report 1: padded"), store.takeReplies("bob"))
        // Recorded under its plain id: the same reply as "1" is not shown again.
        assertEquals(listOf("1\tpadded"), lines(ReportStore.DELIVERED).drop(1))
        outbox("001\tpadded\n1\tpadded\n")
        assertEquals(emptyList<String>(), store.takeReplies("bob"))
    }

    private fun outbox(text: String) {
        Files.writeString(dir.resolve(ReportStore.OUTBOX), text)
    }

    private fun lines(name: String): List<String> = Files.readAllLines(dir.resolve(name))

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-13T12:00:00.250Z")
    }
}
