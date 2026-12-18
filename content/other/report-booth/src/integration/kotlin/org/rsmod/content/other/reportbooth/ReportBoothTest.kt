package org.rsmod.content.other.reportbooth

import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.resumed.ResumePStringDialog
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.net.rsprot.handlers.ResumePStringDialogHandler
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.input.ResumePStringDialogInput
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.events.EventBus
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid

@Execution(ExecutionMode.SAME_THREAD)
class ReportBoothTest {
    class Deps
    @Inject
    constructor(
        val resumeString: ResumePStringDialogHandler,
        val resumePause: ResumePauseButtonHandler,
        val locTypes: LocTypeList,
        val statTypes: StatTypeList,
        val eventBus: EventBus,
    )

    @Test
    fun GameTestState.`every poll booth with Use is bound`() = withDir {
        runInjectedGameTest(Deps::class, null, ReportBooth::class) { deps ->
            val booth = ReportBooth(deps.locTypes, deps.statTypes)
            val ids = booth.booths().map { it.first.id }.toSet()
            // The poll booth "Use" locs the op-coverage report listed as unbound (102 map squares).
            assertTrue(ids.containsAll(BASELINE_BOOTHS)) { "missing ${BASELINE_BOOTHS - ids}" }
        }
    }

    @Test
    fun GameTestState.`a two-box report writes one row`() = withBooth { dir ->
        type("lamp\tbroken")
        more(yes = true)
        type("near the bank")
        more(yes = false)
        scope.advance(ticks = 2)
        val rows = inbox(dir)
        assertEquals(1, rows.size) { "rows: $rows" }
        val row = rows.single().split('\t')
        assertEquals("booth_tester", row[2])
        val at = scope.player.coords
        assertEquals("${at.x},${at.z},${at.level}", row[3])
        assertEquals("lamp broken near the bank", row[6])
    }

    @Test
    fun GameTestState.`the third box is the last`() = withBooth { dir ->
        val box = "z".repeat(ReportStore.MAX_BOX)
        type(box)
        more(yes = true)
        type(box)
        more(yes = true)
        type(box)
        scope.advance(ticks = 2)
        val awaitingMenu = scope.player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class)
        assertTrue(awaitingMenu != true) { "a 4th \"Add more?\" opened" }
        val rows = inbox(dir)
        assertEquals(1, rows.size) { "rows: $rows" }
        assertEquals(List(3) { box }.joinToString(" "), rows.single().split('\t')[6])
    }

    @Test
    fun GameTestState.`a report that cannot be saved says so`() = withBooth { dir ->
        // A directory where the inbox should be: writing it fails.
        Files.createDirectory(dir.resolve(ReportStore.INBOX))
        type("lost?")
        more(yes = false)
        scope.advanceUntil(
            { sent("Your report could not be saved. Please try again.") },
            timeoutTicks = 4,
        )
    }

    @Test
    fun GameTestState.`a reply shows on the next booth use`() = withBooth { dir ->
        type("first")
        more(yes = false)
        scope.advance(ticks = 2)
        Files.writeString(dir.resolve(ReportStore.OUTBOX), "1\tthanks, fixed\n")
        // Just using the booth shows it: no second report is typed.
        use()
        scope.advanceUntil({ sent("Reply to report 1: thanks, fixed") }, timeoutTicks = 4)
    }

    @Test
    fun GameTestState.`a reply shows on login`() = withBooth { dir ->
        type("first")
        more(yes = false)
        scope.advance(ticks = 2)
        Files.writeString(dir.resolve(ReportStore.OUTBOX), "1\tseen at login\n")
        // advance() clears captured messages, so the login hook's message is read right away.
        deps.eventBus.publish(SessionStateEvent.Login(scope.player))
        assertTrue(sent("Reply to report 1: seen at login")) { "no reply on login" }
    }

    @Test
    fun GameTestState.`a long reply shows in pieces the client can take`() = withBooth { dir ->
        type("first")
        more(yes = false)
        scope.advance(ticks = 2)
        val words = List(120) { "word$it" }
        Files.writeString(dir.resolve(ReportStore.OUTBOX), "1\t${words.joinToString(" ")}\n")
        use()
        val messages = ArrayList<String>()
        scope.advanceUntil(
            {
                messages += scope.client.mapOf(MessageGame::message)
                messages.any { it.startsWith("Reply to report 1:") }
            },
            timeoutTicks = 4,
        )
        val pieces =
            messages.filter { it.startsWith("Reply to report 1:") || it.startsWith("word") }
        assertTrue(pieces.size > 1) { "one message: $pieces" }
        assertTrue(pieces.all { it.length <= ReportStore.MAX_MESSAGE }) { "too long: $pieces" }
        val text = pieces.joinToString(" ").removePrefix("Reply to report 1: ")
        assertEquals(words.joinToString(" "), text)
    }

    @Test
    fun GameTestState.`a multiloc booth opens the report box`() = withDir {
        runInjectedGameTest(Deps::class, null, ReportBooth::class) { deps ->
            val (type, slot) =
                ReportBooth(deps.locTypes, deps.statTypes).booths().first {
                    it.first.id == MULTILOC_BOOTH
                }
            assertTrue(type.multiLoc.isNotEmpty()) { "$MULTILOC_BOOTH is not a multiloc" }
            assertTrue(type.op.none { it.equals("Use", ignoreCase = true) }) { "Use on base" }
            val loc = place(type)
            Booth(this, deps, loc, slot).use()
            advanceUntil(
                { player.activeCoroutine?.isAwaiting(ResumePStringDialogInput::class) == true },
                timeoutTicks = 6,
            )
        }
    }

    /** Places [type] at [BOOTH] with the player beside it. */
    private fun GameTestScope.place(type: UnpackedLocType): BoundLocInfo {
        allocZoneCollision(BOOTH)
        val loc = placeMapLoc(BOOTH, type, LocShape.CentrepieceStraight, LocAngle.West)
        val stand = BOOTH.translateX(-1)
        allocZoneCollision(stand)
        player.teleport(stand)
        return loc
    }

    /** Drives the booth at [BOOTH] for one test: [use] (on its "Use" [slot]), [type], [more]. */
    private class Booth(
        val scope: GameTestScope,
        val deps: Deps,
        val loc: BoundLocInfo,
        val slot: Int,
    ) {
        fun use() =
            with(scope) {
                when (slot) {
                    1 -> player.opLoc1(loc)
                    2 -> player.opLoc2(loc)
                    3 -> player.opLoc3(loc)
                    4 -> player.opLoc4(loc)
                    else -> player.opLoc5(loc)
                }
            }

        fun await(input: KClass<*>) {
            var ticks = 0
            while (scope.player.activeCoroutine?.isAwaiting(input) != true) {
                check(++ticks < 6) { "no ${input.simpleName} opened" }
                scope.advance(ticks = 1)
            }
        }

        fun type(text: String) {
            await(ResumePStringDialogInput::class)
            scope.client.queue(deps.resumeString, ResumePStringDialog(text))
        }

        fun more(yes: Boolean) {
            await(ResumePauseButtonInput::class)
            val button = CombinedId(MENU.interfaceId, MENU.component)
            scope.client.queue(deps.resumePause, ResumePauseButton(button, if (yes) 1 else 2))
        }

        fun sent(text: String) = runCatching { scope.assertMessageSent(text) }.isSuccess

        fun inbox(dir: Path) = Files.readAllLines(dir.resolve(ReportStore.INBOX)).drop(1)
    }

    /** A booth placed and used once, its files in a fresh temp dir. */
    private fun GameTestState.withBooth(body: Booth.(Path) -> Unit) = withDir { dir ->
        runInjectedGameTest(Deps::class, null, ReportBooth::class) { deps ->
            player.username = "booth_tester"
            val (type, slot) =
                ReportBooth(deps.locTypes, deps.statTypes).booths().first {
                    it.first.internalName == "pollbooth_blue"
                }
            val booth = Booth(this, deps, place(type), slot)
            booth.use()
            booth.body(dir)
        }
    }

    /**
     * Runs [body] with the booth's files in a fresh temp dir (the `rsmod.reports.dir` property, as
     * the script reads it), deleted afterwards, so no test reads or writes `.data/reports`.
     */
    private fun withDir(body: (Path) -> Unit) {
        val dir = Files.createTempDirectory("report-booth")
        System.setProperty(DIR_PROPERTY, dir.toString())
        try {
            body(dir)
        } finally {
            System.clearProperty(DIR_PROPERTY)
            dir.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val DIR_PROPERTY = "rsmod.reports.dir"
        /** The Yes/No menu's options (sub 1 = Yes, 2 = No). */
        val MENU = components.chatmenu_pbutton
        val BOOTH = CoordGrid(3222, 3222, 0)
        /** A poll booth whose "Use" is on its forms only. */
        const val MULTILOC_BOOTH = 26813
        val BASELINE_BOOTHS =
            setOf(8720, 26797, 26809, 26813, 26814, 26815, 26816, 26817, 26818, 26819, 26820) +
                setOf(32138, 32649, 38101)
    }
}
