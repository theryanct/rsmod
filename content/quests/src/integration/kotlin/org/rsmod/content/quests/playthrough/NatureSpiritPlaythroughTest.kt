package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.naturespirit.NatureSpirit
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Nature Spirit, one step per OSRS Wiki Quick guide step: Filliman's grotto, the mirror and the
 * journal, Bloom by a rotting log (the fungus and the used spell earned), the stones puzzle, the
 * nature spirit's blessing and three ghasts.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NatureSpiritPlaythroughTest {
    /*
     * BUG (cond order): "Subsequent dialogue with Filliman" runs its conds as one group, first true
     * wins (QuestDialogue.kt:276). ghostHooks() maps "If the player talks to him again after
     * speaking to him with a ghostspeak amulet:" to `wearing`, and it comes before the mirror and
     * journal conds, so useMirror (NatureSpirit.kt:405) and useJournal (NatureSpirit.kt:432) play
     * "Hello again!" instead. The journal's "How can I help?" menu is never shown: the journal is
     * taken, the state stays 20 with no bloom spell, and nothing offers it again (softlock).
     * Also: "Talking to Filliman" is all under "If the player attempts to enter the Grotto:",
     * which no hook maps (unknown conds are false), so the grotto greeting is silent
     * (NatureSpirit.kt:304). Fix: pass a use-specific hook set (without the "talks to him again"
     * conds) for mirror/journal uses, and map the grotto cond to true in enterGrotto.
     */
    @Test
    fun GameTestState.`nature spirit playthrough`() =
        runPlaythrough(
            playthrough(NATURE_SPIRIT, NatureSpirit::class) {
                give("amulet_of_ghostspeak")
                wear("amulet_of_ghostspeak")
                // Quick guide 1: Drezel and his pies. Requirements (other quests, prereqs only):
                // Priest in Peril and The Restless Ghost.
                completeOtherQuest(PRIEST_IN_PERIL)
                completeOtherQuest(RESTLESS_GHOST)
                talk(
                    "priestperiltrappedmonk2",
                    at = DREZEL,
                    options = listOf("Well, what is it, I may be able to help?", "Yes.", "I'd better get going."),
                )
                expectState(NatureSpirit.STARTED)
                expectCarrying("meat_pie", 3)
                expectCarrying("apple_pie", 3)
                // Quick guide 2: through Mort Myre to the grotto. TODO: the gate menu depends on
                // the side the runner stands on, and the bridge jump is an Agility roll (Wiki
                // "Bridge (Nature Grotto)"; NatureGrottoBridgeTest); not driven.
                // Quick guide 3: the grotto, and Filliman appears.
                locOp(
                    "grotto_door_druidicspirit",
                    "Enter",
                    near = OUTSIDE_GROTTO,
                    radius = 6,
                    options = listOf("How long have you been a ghost?"),
                    expectDialogue = true,
                )
                expectState(NatureSpirit.MET)
                // Quick guide 4: the washing bowl and the mirror under it, on the bench.
                pickUp("bowl_empty_filliman", near = BENCH, radius = 2)
                pickUp("mirror", near = BENCH, radius = 2)
                expectCarrying("mirror")
                // Quick guide 5: the mirror on Filliman. He stands north of the orange stone, so
                // the runner puts the player on it (needed for the puzzle step).
                useOnNpc("mirror", "filliman_tarlock_spirit", at = FILLIMAN, scripted = true)
                expectState(NatureSpirit.MIRROR)
                expectNotCarrying("mirror")
                // Quick guide 6: the journal from the grotto tree, then to Filliman.
                locOp("grotto_druidicspirit", "Search", near = OUTSIDE_GROTTO, radius = 8)
                expectCarrying("filliman_journal")
                useOnNpc(
                    "filliman_journal",
                    "filliman_tarlock_spirit",
                    options = listOf("How can I help?"),
                    scripted = true,
                )
                expectState(NatureSpirit.HELP)
                expectCarrying("bloom_spell")
                // Quick guide 7: Drezel's blessing.
                talk("priestperiltrappedmonk2", at = DREZEL)
                expectState(NatureSpirit.BLESSED)
                // Quick guide 8-9: Bloom by a rotting log (the real map locs loaded around it),
                // pick a fungus. Casting costs 1-6 Prayer (one random.of(1, 6) roll: pinned to 1)
                // and turns the spell into the used spell.
                preloadZone(ROTTING_LOG, radius = 2)
                standAt(BY_THE_LOG)
                expectNear(BY_THE_LOG, radius = 0, walkable = true)
                pinRandom(1)
                heldOp("bloom_spell", "Cast")
                expectCarrying("used_bloom_spell")
                expectNotCarrying("bloom_spell")
                locOp("log_druidicspirit2", "Pick", near = ROTTING_LOG, radius = 1)
                expectCarrying("mortmyremushroom")
                // Quick guide 10: show Filliman the fungus.
                talk("filliman_tarlock_spirit", options = listOf("Ok, thanks."), scripted = true)
                expectState(NatureSpirit.PUZZLE)
                // Quick guide 11-12: the fungus on the brown stone, the used spell on the grey.
                useOnLoc("mortmyremushroom", "stonedisc_ds_nature", near = FAITH_STONE, radius = 4)
                expectNotCarrying("mortmyremushroom")
                useOnLoc("used_bloom_spell", "stonedisc_ds_spirit", near = FAITH_STONE, radius = 4)
                expectNotCarrying("used_bloom_spell")
                // Quick guide 13: on the orange stone, tell Filliman. Clicked from the stone (he
                // stands next to it, so the Talk-to takes no step off it).
                talk("filliman_tarlock_spirit", from = FAITH_STONE, scripted = true)
                expectState(NatureSpirit.GROVE)
                // Quick guide 14: into the grotto, search the grotto.
                locOp("grotto_door_druidicspirit", "Enter", near = OUTSIDE_GROTTO, radius = 6)
                locOp(
                    "druidic_spirit_grotto",
                    "Search",
                    near = SPIRIT,
                    radius = 8,
                    options = listOf("Ok, thanks."),
                    expectDialogue = true,
                )
                expectState(NatureSpirit.TRANSFORMED)
                // Quick guide 15: the silver sickle to the nature spirit.
                give("silver_sickle")
                talk("filliman_tarlock_ns", at = SPIRIT)
                expectState(NatureSpirit.SICKLE)
                expectCarrying("silver_sickle_blessed")
                expectCarrying("druid_pouch_empty")
                // Quick guide 16-17: fill the pouch (bounty given), reveal a ghast, kill three.
                give("mortmyremushroom", 3)
                heldOp("druid_pouch_empty", "Fill")
                expectCarrying("druid_pouch")
                useOnNpc("druid_pouch", "ghast_invis", at = GHAST, expectDialogue = false)
                npcKilled("ghast_vis", at = GHAST)
                expectState(NatureSpirit.KILLED_1)
                npcKilled("ghast_vis", at = GHAST)
                expectState(NatureSpirit.KILLED_2)
                npcKilled("ghast_vis", at = GHAST)
                expectState(NatureSpirit.KILLED_ALL)
                // Quick guide 18: back to the grotto.
                locOp(
                    "druidic_spirit_grotto",
                    "Search",
                    near = SPIRIT,
                    radius = 8,
                    expectDialogue = true,
                )
                expectComplete()
            }
        )

    private companion object {
        val SPIRIT = coords("0_53_152_49_10")
        /** Drezel in the Paterdomus mausoleum after Priest in Peril (npcs.toml). */
        val DREZEL = coords("0_53_154_48_39")
        val GHAST = coords("0_54_53_1_19")
        /** NatureSpirit.FILLIMAN_SPOT: east of the orange (faith) stone at (3440, 3335). */
        val FILLIMAN = CoordGrid(3441, 3335, 0)
        val FAITH_STONE = CoordGrid(3440, 3335, 0)
        val OUTSIDE_GROTTO = CoordGrid(3440, 3336, 0)
        /** The bench's ground spawns (quests objs.toml). */
        val BENCH = coords("0_53_52_45_9")
        /**
         * A Mort Myre rotting log by the west river path to the grotto (`log_druidicspirit`,
         * 3441,3349,0 on the real map; Wiki: "look for any rotting log"). Not the earlier
         * 3510,3330: loc-reach-allowlist.tsv lists that one as one the reach sweep can't reach.
         * Bloom only reaches logs within one tile in the player's zone.
         */
        val ROTTING_LOG = CoordGrid(3441, 3349, 0)
        /** A walkable neighbour of the log, in its zone (real collision probe, focused CI run 49172035797). */
        val BY_THE_LOG = CoordGrid(3440, 3349, 0)
    }
}
