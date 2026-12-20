package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/** SpecPlayer M1: plays a spec through the real runner and reports gaps (checker's format). */
@Execution(ExecutionMode.SAME_THREAD)
class SpecPlayerTest {
    /**
     * The first full spec play (manager 12-09): the four beads come from killing imps (the spec's
     * [item_sources], the real drop table, no placed stand-in), so there is no gap left. M5 item 4:
     * the journal shown matches the spec's pins at every checked point (state 1 with the beads =
     * step 2, then the complete page).
     */
    @Test
    fun GameTestState.`imp catcher plays to complete with no gaps and the journal its pins say`() {
        val report = playSpec("imp_catcher", IMP_CATCHER, ImpCatcher::class)
        val tsv = "${report.summary}\n${SpecPlayer.tsv(report).joinToString("\n")}"
        assertEquals(emptySet<String>(), report.rows.filter { it.isGap }.map { it.kind }.toSet(), tsv)
        assertTrue(" reached=2 " in report.summary && " walked=2 " in report.summary, report.summary)
        assertTrue(" verdict=FULL" in report.summary, report.summary)
        val journal = report.rows.filter { it.kind == "journal" }
        assertTrue(journal.isNotEmpty(), tsv)
        assertTrue(journal.none { it.trigger == "mismatch" }, tsv)
        assertTrue(journal.any { it.trigger == "ok" && "step 2" in it.detail }, tsv)
    }

    /** M5 item 4: the journal file parse (stage pins, current text) and SPECJOURNAL lines -> rows. */
    @Test
    fun `journal file steps and journal rows parse`() {
        val book = checkNotNull(SpecJournalCheck.JournalFile.load("quest_impcatcher"))
        assertEquals(listOf(1, 1), book.steps.map { it.stage })
        assertTrue("return them to Wizard Mizgog" in book.steps[1].current, book.steps[1].current)
        val rows = SpecPlayer.journalRows(listOf("SPECJOURNAL\t1->2\tok\tstate 1: step 2", "PLAYTHROUGH other"))
        assertEquals(listOf(SpecPlayer.Row("journal", "1->2", "ok", "state 1: step 2")), rows)
        assertFalse(rows.single().isGap)
    }

    /** M5 prep: a talk-wide option pairs only with rules whose transcript section offers it. */
    @Test
    fun `options pair only with sections that offer them`() {
        val spec = QuestSpecs.load("lunar_diplomacy")
        val d = org.rsmod.content.quests.framework.QuestDialogue.load(org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy::class.java, spec.dialogue)
        val offers: (String, String) -> Boolean = { sec, opt -> d.peek(sec) == null || SpecPlayer.optionPath(d, sec, opt) != null }
        val arrr = SpecPlan.edges(spec, offers).filter { (it.trigger as? SpecPlan.Trigger.Talk)?.option == "Arrr! Yar! Let's be on our way, yar!" }
        assertTrue(arrr.isNotEmpty(), "some rule still offers Arrr")
        assertTrue(arrr.none { "state=0" in it.guards }, "Arrr must not pair with Lokar's state-0 talk: ${arrr.map { it.guards }}")
        val path = SpecPlan.shortestPath(spec, SpecPlan.edges(spec, offers))
        assertTrue(path.isEmpty() || path.first().second.to != 30, "path no longer jumps 0->30: $path")
    }

    /** 12-09: a talk whose spec names no option walks the transcript's menus to the end (Lunar's suit menu). */
    @Test
    fun `exit path walks the suit menu out`() {
        val spec = QuestSpecs.load("lunar_diplomacy")
        val d = org.rsmod.content.quests.framework.QuestDialogue.load(org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy::class.java, spec.dialogue)
        assertEquals(listOf("Next", "Next", "Exit"), SpecPlayer.exitPath(d, "Talking to the Oneiromancer while holding the Lunar staff"))
        // The hand-in talk's menu sits under a condition.
        assertEquals(listOf("Next", "Next", "Exit"), SpecPlayer.exitPath(d, "Talking to Oneiromancer after obtaining some Lunar clothing"))
        assertEquals(emptyList<String>(), SpecPlayer.exitPath(d, "no such section"))
    }

    /** M5 prep: a loc interact with no tile finds the nearest real loc around the player. */
    @Test
    fun GameTestState.`a loc near the player is located`() {
        PlaythroughMode.lines.clear()
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, org.rsmod.content.generic.locs.doors.DoorScript::class) {
                standAt(CoordGrid(2727, 3368, 0), teleport = true)
                locNearPlayer("poshdoor", op = "Open", radius = 8)
            }
        )
        assertTrue(PlaythroughMode.lines.any { "SPECLOCATE" in it && "poshdoor at" in it }, PlaythroughMode.lines.joinToString("\n"))
    }

    /** M4 (a): [requirements] prereq quests + skills are staged as setup rows, before the start snapshot. */
    @Test
    fun `requirements are staged as setup`() {
        val built = SpecPlayer.build(QuestSpecs.load("roving_elves"), registered = true)
        val setup = built.rows.filter { it.kind == "setup" }.map { it.detail }
        assertTrue(setup.any { it == "completeOtherQuest Regicide" }, setup.toString())
        assertTrue(setup.any { it == "setLevel agility 56" }, setup.toString())
        val firstSnapshot = built.steps.indexOfFirst { it is PlaythroughStep.Snapshot }
        val firstLevel = built.steps.indexOfFirst { it is PlaythroughStep.SetLevel }
        assertTrue(firstLevel in 0 until firstSnapshot, "setup before the start snapshot: ${built.steps.take(12).map { it.desc }}")
        assertTrue(built.edgeSteps.all { it.first > firstSnapshot }, "edge ranges shifted past setup")
    }

    /** M4 (b) + (c): a pin is a TSV row and is set; a driver setting the quest's own state is a stand_in gap. */
    @Test
    fun `pins are rows and own-state writes are stand_in`() {
        val text =
            """
            schema_version = 1
            [quest]
            key = "imp_pinned"
            name = "Imp pinned"
            wiki_page = "Imp Catcher"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [quest.hook_states]
            "kotlin:cheat" = ["1 -> complete"]
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["state=0"]
            section = "Talking to Wizard Mizgog"
            [talk.options]
            "Yes." = ["set_state:1"]
            [specplayer.pins]
            doricquest = { value = 1, reason = "proof: an unrelated quest's varp" }
            """.trimIndent()
        val spec = QuestSpecs.parseText("imp_pinned", text)
        assertEquals(QuestSpec.Pin(1, "proof: an unrelated quest's varp"), spec.pins["doricquest"])
        HookDrivers.register("imp_pinned", "cheat") { _ -> setVarp("imp", 2) }
        try {
            val built = SpecPlayer.build(spec, registered = true)
            assertTrue(built.rows.any { it.kind == "pin" && it.detail.startsWith("doricquest=1: proof") }, built.rows.toString())
            assertTrue(built.steps.any { it is PlaythroughStep.SetVarp && it.varp == "doricquest" && it.value == 1 })
            assertTrue(built.rows.any { it.kind == "stand_in" && "imp is the quest's own state" in it.detail }, built.rows.toString())
            assertFalse(SpecPlayer.report(built, failure = null, sha = "t", runnerSha = "t").full)
        } finally {
            HookDrivers.unregister("imp_pinned", "cheat")
        }
        val noReason = text.replace("reason = \"proof: an unrelated quest's varp\"", "reason = \"\"")
        assertThrows<org.rsmod.content.quests.framework.spec.QuestSpecException> { QuestSpecs.parseText("imp_pinned", noReason) }
        val own = text.replace("doricquest = {", "imp = {")
        assertThrows<org.rsmod.content.quests.framework.spec.QuestSpecException> { QuestSpecs.parseText("imp_pinned", own) }
    }

    /** M4 (c): the static write-form scan resolves find() fields to var names. */
    @Test
    fun `the stand_in scan finds main writes`(@org.junit.jupiter.api.io.TempDir dir: java.io.File) {
        val f = java.io.File(dir, "content/x/src/main/kotlin/X.kt")
        f.parentFile.mkdirs()
        f.writeText(
            """
            object V { val flag = find("x_flag"); val other = find("x_other"); val read = find("x_read"); val third = find("x_third") }
            fun a() { vars[V.flag] = 1; player.setVarbit(V.other, 2); val n = vars[V.read]; if (vars[V.read] == 1) {} }
            fun b() { VarPlayerIntMapSetter.set(player, V.third, 3) }
            """.trimIndent()
        )
        val w = StandIns.scan(dir)
        assertTrue("x_flag" in w && "x_other" in w && "x_third" in w, w.toString())
        assertFalse("x_read" in w, w.toString())
        assertTrue(StandIns.allowlisted("option_brightness"))
    }

    /** M3: a registered HookDriver plays a kotlin: edge for real (Imp Catcher's hand-in as the "scene"). */
    @Test
    fun GameTestState.`a kotlin edge with a HookDriver is walked`() {
        val spec =
            QuestSpecs.parseText(
                "imp_hooked",
                """
                schema_version = 1
                [quest]
                key = "imp_hooked"
                name = "Imp hooked"
                wiki_page = "Imp Catcher"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "imp_catcher"
                [quest.hook_states]
                "kotlin:beads" = ["1 -> complete"]
                [[talk]]
                npcs = ["wizard_mizgog_quest"]
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to Wizard Mizgog"
                [talk.options]
                "Yes." = ["set_state:1"]
                """.trimIndent(),
            )
        val built0 = SpecPlayer.build(spec, registered = true)
        assertTrue(built0.rows.any { it.kind == "no_driver" && it.edge == "1->2" }, "without a driver: ${built0.rows}")
        HookDrivers.register("imp_hooked", "beads") { _ ->
            for (bead in listOf("red_bead", "yellow_bead", "black_bead", "white_bead")) give(bead)
            talk("wizard_mizgog_quest")
        }
        try {
            val report = playSpec(spec, IMP_CATCHER, ImpCatcher::class)
            assertTrue(report.rows.none { it.kind == "no_driver" }, report.summary + "\n" + report.rows)
            assertTrue(report.rows.any { it.kind == "info" && "HookDriver beads" in it.detail }, report.rows.toString())
            assertTrue(" reached=2 " in report.summary, report.summary + "\n" + report.rows)
        } finally {
            HookDrivers.unregister("imp_hooked", "beads")
        }
    }

    /** M3: an [item_sources] shop:<npc>@tile is bought for real (coins are a SUPPLY setup row). */
    @Test
    fun GameTestState.`a shop source is walked and bought`() {
        PlaythroughMode.lines.clear()
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, GenericShopsScript::class, ShopScript::class) {
                give("coins", 100)
                buyFrom("generalassistant4", "bucket_empty", count = 2, at = CoordGrid(2958, 3388, 0))
                expectCarrying("bucket_empty", 2)
            }
        )
        assertTrue(PlaythroughMode.lines.any { "SPECBUY" in it && "bucket_empty x2" in it }, PlaythroughMode.lines.joinToString("\n"))
    }

    /** Proof test (design 8): a hook edge with no HookDriver must report no_driver and not pass. */
    @Test
    fun `a hook with no driver is a no_driver gap`() {
        val spec =
            QuestSpecs.parseText(
                "broken",
                """
                schema_version = 1
                [quest]
                key = "broken"
                name = "Broken"
                wiki_page = "Broken"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "imp_catcher"
                hooks = ["fight"]
                [quest.hook_states]
                fight = ["complete"]
                [[talk]]
                npcs = ["wizard_mizgog_quest"]
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to Wizard Mizgog"
                then = ["set_state:1"]
                [[talk.rules]]
                when = ["state=1"]
                section = "Speaking to Wizard Mizgog with no beads"
                then = ["hook:fight"]
                """.trimIndent(),
            )
        val built = SpecPlayer.build(spec, registered = true)
        assertTrue(built.rows.any { it.kind == "no_driver" && it.edge == "1->2" }, "rows: ${built.rows}")
        val report = SpecPlayer.report(built, failure = null, sha = "test", runnerSha = "test")
        assertFalse(report.full, report.summary)
        assertTrue(" verdict=GAPS" in report.summary, report.summary)
    }

    /** Proof test (design 8): a missing reward is a reward gap and the verdict is GAPS. */
    @Test
    fun `a missing reward is a reward gap`() {
        val spec = QuestSpecs.load("imp_catcher")
        val start = mapOf("xp:magic" to 0.0, "obj:amulet_of_accuracy" to 0.0)
        val ok = SpecPlayer.rewardRows(spec, start, mapOf("xp:magic" to 875.0, "obj:amulet_of_accuracy" to 1.0))
        assertEquals(emptyList<SpecPlayer.Row>(), ok)
        val missing = SpecPlayer.rewardRows(spec, start, mapOf("xp:magic" to 0.0, "obj:amulet_of_accuracy" to 1.0))
        assertEquals(listOf("reward"), missing.map { it.kind })
        assertTrue("875" in missing.single().detail, missing.single().detail)
    }

    /** Proof test (design 8): a granted quest item is a grant gap on the edge that needed it. */
    @Test
    fun `a runtime grant maps to its edge`() {
        val built = SpecPlayer.build(QuestSpecs.load("imp_catcher"), registered = true)
        val n = built.edgeSteps[1].first
        val lines = listOf("PLAYTHROUGH Imp Catcher step $n SPECGRANT: red_bead x1: no [item_sources] entry")
        val report = SpecPlayer.report(built, failure = null, sha = "t", runnerSha = "t", lines = lines)
        val grant = report.rows.single { it.kind == "grant" }
        assertEquals("1->2", grant.edge)
        assertFalse(report.full, report.summary)
    }

    @Test
    fun `can_hand_in needs every item of its hand-in list`() {
        val spec =
            QuestSpecs.parseText(
                "hand",
                """
                schema_version = 1
                [quest]
                key = "hand"
                name = "Hand"
                wiki_page = "Hand"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "imp_catcher"
                [[hand_ins]]
                key = "beads"
                items = [{ obj = "red_bead", mark = "imp=1" }, { obj = "white_bead", mark = "imp=1" }]
                then = ["complete"]
                [[talk]]
                npcs = ["wizard_mizgog_quest"]
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to Wizard Mizgog"
                then = ["set_state:1"]
                [[talk.rules]]
                when = ["state=1", "can_hand_in:beads"]
                section = "Giving the beads to Wizard Mizgog"
                then = ["hand_in:beads"]
                """.trimIndent(),
            )
        val path = SpecPlan.shortestPath(spec)
        assertEquals(listOf(1, 2), path.map { it.second.to }, "path: $path")
        assertEquals(listOf("red_bead", "white_bead"), SpecPlan.itemNeeds(path[1].second.guards, spec.items, spec.handIns))
    }

    @Test
    fun `unregistered quest defs are a gap`() {
        val built = SpecPlayer.build(QuestSpecs.load("imp_catcher"), registered = false)
        assertTrue(built.rows.any { it.kind == "unregistered" }, "rows: ${built.rows}")
    }

    @Test
    fun `failure text maps to step numbers and the TSV is escaped`() {
        val msg =
            "PLAYTHROUGH Imp Catcher step 3 talk wizard: options never offered\n  TRACE op: x|y\n" +
                "  - PLAYTHROUGH Imp Catcher step 2 expect state 1: found 0"
        assertEquals(setOf(2, 3), SpecPlayer.failedSteps(msg).keys)
        assertEquals("a\\tb\\nc\\|d", SpecPlayer.esc("a\tb\nc|d"))
    }
}
