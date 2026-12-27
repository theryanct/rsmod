package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons chapter 6, the talismans (12 -> 17), strict, on the real map: Jessamine's inscription and the two
 * talismans (13 heard, 15 handed over, 14 without room), Nahta's enchanting (16) and the blacksmith's infusing (17),
 * each at its option, Attala's first talk after (pmoon_talisman_return_dialogue). Lost enchanted or infused talismans
 * come back from whoever made them, only the ones the player has nowhere (a banked one counts) and never twice. A
 * chat closed part-way and a relog keep the stage reached; outside these stages Nahta and the blacksmith give nothing.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsTalismansPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the talismans from jessamine to nahta, the blacksmith and back to attala`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                campsBuilt()
                talk(JESS_VIS, at = JESS, options = INSCRIPTION)
                expectState(PerilousMoons.NAHTA)
                expectCarrying("earth_talisman")
                expectCarrying("water_talisman")
                talk(ATTALA_VIS, at = ATTALA)
                talk(ZUMA_VIS, at = ZUMA, options = listOf("Goodbye."))
                talk(JESS_VIS, at = JESS, options = listOf("Goodbye."))
                expectState(PerilousMoons.NAHTA)
                // Nahta: the swap at "sent by Attala"; a relog keeps it.
                standAt(NAHTA.translate(1, 0), teleport = true)
                talk(NAHTA_NPC, at = NAHTA, options = NAHTA_OPTIONS)
                expectState(PerilousMoons.BLACKSMITH)
                for (obj in ENCHANTED) expectCarrying(obj)
                expectNotCarrying("earth_talisman")
                expectNotCarrying("water_talisman")
                relogHere()
                expectState(PerilousMoons.BLACKSMITH)
                // "Talking to Nahta again": nothing handed while both are held.
                talkAndClose(NAHTA_NPC, closeAfter = 1, at = NAHTA)
                server("still one of each") { counts(it, ENCHANTED, inv = 1, bank = 0) }
                // Lost one: Nahta hands back that one.
                server("the enchanted earth talisman lost") { drop(it, "enchanted_earth_talisman") }
                talk(NAHTA_NPC, at = NAHTA)
                server("one of each again") { counts(it, ENCHANTED, inv = 1, bank = 0) }
                // One banked: it counts, so nothing more.
                server("the enchanted water talisman banked") { bank(it, "enchanted_water_talisman") }
                talkAndClose(NAHTA_NPC, closeAfter = 1, at = NAHTA)
                server("none handed for the banked one") { counts(it, listOf("enchanted_water_talisman"), inv = 0, bank = 1) }
                server("the banked one back") { unbank(it, "enchanted_water_talisman") }
                // The blacksmith: the swap at "Can you help?".
                standAt(SMITH.translate(0, -1), teleport = true)
                talk(SMITH_NPC, at = SMITH, options = SMITH_OPTIONS)
                expectState(PerilousMoons.SEARCH)
                for (obj in INFUSED) expectCarrying(obj)
                for (obj in ENCHANTED) expectNotCarrying(obj)
                // Lost both: both come back, once.
                server("both infused talismans lost") { for (obj in INFUSED) drop(it, obj) }
                talk(SMITH_NPC, at = SMITH)
                server("one of each infused") { counts(it, INFUSED, inv = 1, bank = 0) }
                talk(SMITH_NPC, at = SMITH, options = listOf("I need your help with these talismans.", "Okay, thanks."))
                server("still one of each infused") { counts(it, INFUSED, inv = 1, bank = 0) }
                // Back to Attala: her first talk sets the flag at its end, then the others move on.
                standAt(ATTALA.translate(0, -2), teleport = true)
                talk(JESS_VIS, at = JESS, options = listOf("Goodbye."))
                talk(ZUMA_VIS, at = ZUMA, options = listOf("Goodbye."))
                expectVarbit(RETURN_VAR, 0)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Goodbye."))
                expectVarbit(RETURN_VAR, 1)
                talk(ATTALA_VIS, at = ATTALA, options = listOf("Goodbye."))
                talk(JESS_VIS, at = JESS, options = listOf("Goodbye."))
                talk(ZUMA_VIS, at = ZUMA, options = listOf("Goodbye."))
                expectState(PerilousMoons.SEARCH)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons without room jessamine keeps the talismans until there is room`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                campsBuilt()
                server("a full inventory") { fill(it, leave = 0) }
                talk(JESS_VIS, at = JESS, options = INSCRIPTION)
                expectState(PerilousMoons.TALISMANS_2)
                expectNotCarrying("earth_talisman")
                talk(ATTALA_VIS, at = ATTALA)
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.TALISMANS_2)
                // One space is not enough for two.
                server("one free space") { fill(it, leave = 1) }
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.TALISMANS_2)
                server("two free spaces") { fill(it, leave = 2) }
                relogHere()
                talk(JESS_VIS, at = JESS)
                expectState(PerilousMoons.NAHTA)
                expectCarrying("earth_talisman")
                expectCarrying("water_talisman")
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons a closed chat keeps what was reached and nahta wants both talismans`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                campsBuilt()
                // Closed on her "Thanks." line, before the menu: nothing changes.
                talkAndClose(JESS_VIS, closeAfter = 2, at = JESS)
                expectState(PerilousMoons.CAMPS_BUILT)
                expectNotCarrying("earth_talisman")
                // Every mural, then Goodbye: the menu comes back after each, and leaving it changes nothing.
                talk(JESS_VIS, at = JESS, options = MURALS)
                expectState(PerilousMoons.CAMPS_BUILT)
                expectNotCarrying("earth_talisman")
                talk(JESS_VIS, at = JESS, options = INSCRIPTION)
                expectState(PerilousMoons.NAHTA)
                // Without the water talisman, Nahta's "misplaced them": still 15, the earth one kept.
                server("the water talisman lost") { drop(it, "water_talisman") }
                standAt(NAHTA.translate(1, 0), teleport = true)
                talk(NAHTA_NPC, at = NAHTA, options = listOf("Actually, I've been sent by Attala."))
                expectState(PerilousMoons.NAHTA)
                expectCarrying("earth_talisman")
                give("water_talisman")
                // Closed right after the option: the swap stands.
                talkAndClose(NAHTA_NPC, closeAfter = 2, options = listOf("Actually, I've been sent by Attala."), at = NAHTA)
                expectState(PerilousMoons.BLACKSMITH)
                for (obj in ENCHANTED) expectCarrying(obj)
                relogHere()
                expectState(PerilousMoons.BLACKSMITH)
                // The blacksmith without them: "Er... I seem to have lost them.", still 16.
                server("the enchanted talismans banked") { for (obj in ENCHANTED) bank(it, obj) }
                standAt(SMITH.translate(0, -1), teleport = true)
                talk(SMITH_NPC, at = SMITH, options = SMITH_OPTIONS)
                expectState(PerilousMoons.BLACKSMITH)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons a swap closed at any page is whole, never half`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                campsBuilt()
                // Nahta's talk has 12 pages up to its last menu; the swap is all or nothing at each.
                standAt(NAHTA.translate(1, 0), teleport = true)
                for (page in 1..NAHTA_PAGES) {
                    forceState(PerilousMoons.NAHTA)
                    server("plain talismans only, before page $page") { holdOnly(it, PLAIN) }
                    talkAndClose(NAHTA_NPC, closeAfter = page, options = listOf("Actually, I've been sent by Attala."), at = NAHTA)
                    server("Nahta closed at page $page") {
                        whole(it, PerilousMoons.NAHTA, PLAIN, PerilousMoons.BLACKSMITH, ENCHANTED)
                    }
                    relogHere()
                    server("Nahta closed at page $page, after a relog") {
                        whole(it, PerilousMoons.NAHTA, PLAIN, PerilousMoons.BLACKSMITH, ENCHANTED)
                    }
                }
                expectState(PerilousMoons.BLACKSMITH)
                // The blacksmith's talk has 14 pages.
                standAt(SMITH.translate(0, -1), teleport = true)
                for (page in 1..SMITH_PAGES) {
                    forceState(PerilousMoons.BLACKSMITH)
                    server("enchanted talismans only, before page $page") { holdOnly(it, ENCHANTED) }
                    talkAndClose(SMITH_NPC, closeAfter = page, options = SMITH_OPTIONS, at = SMITH)
                    server("the blacksmith closed at page $page") {
                        whole(it, PerilousMoons.BLACKSMITH, ENCHANTED, PerilousMoons.SEARCH, INFUSED)
                    }
                    relogHere()
                    server("the blacksmith closed at page $page, after a relog") {
                        whole(it, PerilousMoons.BLACKSMITH, ENCHANTED, PerilousMoons.SEARCH, INFUSED)
                    }
                }
                expectState(PerilousMoons.SEARCH)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons nahta and the blacksmith give nothing outside the talismans' stages`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                give("earth_talisman")
                give("water_talisman")
                standAt(NAHTA.translate(1, 0), teleport = true)
                npcOp(NAHTA_NPC, "Talk-to", at = NAHTA, expectDialogue = false)
                // As before the quest: the engine's answer to an op nothing handles.
                expectMessage("Nothing interesting happens.")
                expectState(0)
                for (obj in ENCHANTED) expectNotCarrying(obj)
                standAt(SMITH.translate(0, -1), teleport = true)
                npcOp(SMITH_NPC, "Talk-to", at = SMITH, expectDialogue = false)
                expectMessage("Nothing interesting happens.")
                expectState(0)
                for (obj in INFUSED) expectNotCarrying(obj)
                expectCarrying("earth_talisman")
            }
        )
    }

    private fun PlaythroughBuilder.campsBuilt() {
        forceState(PerilousMoons.CAMPS_BUILT)
        for (camp in listOf("pmoon_camp_1", "pmoon_camp_2", "pmoon_camp_3")) setVarbit(camp, 1)
        worldNpc("pmoon_jessica_dungeon", JESS)
        worldNpc("pmoon_attala_dungeon", ATTALA)
        worldNpc("pmoon_zuma_dungeon", ZUMA)
        standAt(JESS.translate(0, -2), teleport = true)
    }

    private fun GameTestState.objType(name: String) = cacheTypes.objs.getValue(PlaythroughNames.obj(name))

    private fun GameTestState.bankOf(player: Player) = player.invMap.getOrPut(cacheTypes.invs[invs.bank])

    private fun GameTestState.drop(player: Player, name: String) {
        val id = objType(name).id
        val slot = player.inv.objs.indexOfFirst { it?.id == id }
        check(slot >= 0) { "no $name to lose" }
        player.inv[slot] = null
    }

    private fun GameTestState.bank(player: Player, name: String) {
        drop(player, name)
        val bank = bankOf(player)
        bank[bank.objs.indexOfFirst { it == null }] = InvObj(objType(name), 1)
    }

    private fun GameTestState.unbank(player: Player, name: String) {
        val bank = bankOf(player)
        val id = objType(name).id
        bank[bank.objs.indexOfFirst { it?.id == id }] = null
        player.inv[player.inv.objs.indexOfFirst { it == null }] = InvObj(objType(name), 1)
    }

    /** Fills the inventory with knives, or empties knives, until exactly [leave] slots are free. */
    private fun GameTestState.fill(player: Player, leave: Int) {
        val knife = objType("knife")
        val slots = player.inv.objs.indices
        for (slot in slots) if (player.inv.objs[slot]?.id == knife.id) player.inv[slot] = null
        var free = slots.count { player.inv.objs[it] == null }
        for (slot in slots) {
            if (free <= leave) break
            if (player.inv.objs[slot] == null) {
                player.inv[slot] = InvObj(knife, 1)
                free--
            }
        }
        check(free == leave) { "free $free, want $leave" }
    }

    /** All six talismans out of the inventory and bank, then one of each of [names] in the inventory. */
    private fun GameTestState.holdOnly(player: Player, names: List<String>) {
        val all = (PLAIN + ENCHANTED + INFUSED).map { objType(it).id }.toSet()
        for (inv in listOf(player.inv, bankOf(player))) {
            for (slot in inv.objs.indices) if (inv.objs[slot]?.id in all) inv[slot] = null
        }
        for (name in names) player.inv[player.inv.objs.indexOfFirst { it == null }] = InvObj(objType(name), 1)
    }

    /** Either still [before] with one of each of [had] and none of [got], or [after] with the reverse: never a half. */
    private fun GameTestState.whole(player: Player, before: Int, had: List<String>, after: Int, got: List<String>) {
        val state = player.questState(PERILOUS_MOONS)
        fun held(names: List<String>) = names.map { player.inv.count(objType(it)) }
        val ok =
            (state == before && held(had).all { it == 1 } && held(got).all { it == 0 }) ||
                (state == after && held(had).all { it == 0 } && held(got).all { it == 1 })
        check(ok) { "state $state, $had ${held(had)}, $got ${held(got)}" }
    }

    private fun GameTestState.counts(player: Player, names: List<String>, inv: Int, bank: Int) {
        for (name in names) {
            val type = objType(name)
            val carried = player.inv.count(type)
            val banked = bankOf(player).count(type)
            check(carried == inv && banked == bank) { "$name carried $carried (want $inv), banked $banked (want $bank)" }
        }
    }

    private companion object {
        const val JESS_VIS = "pmoon_jessica_vis"
        const val ATTALA_VIS = "pmoon_attala_vis"
        const val ZUMA_VIS = "pmoon_zuma_vis"
        const val NAHTA_NPC = "cam_torum_shop_magic"
        const val SMITH_NPC = "cam_torum_shop_blacksmith"
        const val RETURN_VAR = "pmoon_talisman_return_dialogue"

        val INSCRIPTION = listOf("What does the inscription say?", "What do we do now?")
        /** The camps-built menu's other options in order (the eastern one has its own menu), then Goodbye. */
        val MURALS =
            listOf(
                "What does the western mural depict?",
                "What does the eastern mural depict?",
                "Maybe we should focus on something else.",
                "What does the northern mural depict?",
                "Goodbye.",
            )
        val NAHTA_OPTIONS = listOf("Actually, I've been sent by Attala.", "Okay, thanks for the help.")
        val SMITH_OPTIONS = listOf("I need your help with these talismans.", "Can you help?")
        /** "Talking to Nahta" up to its last menu, and "Talking to the blacksmith" up to "Now, get out!". */
        const val NAHTA_PAGES = 12
        const val SMITH_PAGES = 14
        val PLAIN = listOf("earth_talisman", "water_talisman")
        val ENCHANTED = listOf("enchanted_earth_talisman", "enchanted_water_talisman")
        val INFUSED = listOf("infused_earth_talisman", "infused_water_talisman")

        /** The quests' npcs.toml spawns (dungeon forms). */
        val JESS = CoordGrid(1440, 9639, 1)
        val ATTALA = CoordGrid(1433, 9632, 1)
        val ZUMA = CoordGrid(1447, 9632, 1)

        /** The shops' npcs.toml spawns (Quest Helper 1424,9568,1 and 1448,9584,1). */
        val NAHTA = CoordGrid(1424, 9568, 1)
        val SMITH = CoordGrid(1448, 9585, 1)
    }
}
