package org.rsmod.content.other.reportbooth

import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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
        val bad = "Reply to report 1: caf" + Char(0xFFFD)
        assertEquals(listOf(bad, "Reply to report 1: one line"), store.takeReplies("bob"))
        assertEquals(2, ReportStore(dir).file("bob", "0,0,0", "", "", "next"))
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

    private fun outbox(text: String) {
        Files.writeString(dir.resolve(ReportStore.OUTBOX), text)
    }

    private fun lines(name: String): List<String> = Files.readAllLines(dir.resolve(name))

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-13T12:00:00.250Z")
    }
}
