package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.account.TestCharacterDatabase
import org.rsmod.content.quests.betweenarock.BetweenARock
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.BETWEEN_A_ROCK
import org.rsmod.content.quests.betweenarock.RockMine
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Arzinian avatar's forms (arzinian_avatar_*.toml, forms_chosen_by = "quest"), the quest's own summon. Wiki "Arzinian
 * Avatar of Magic": "can only be harmed if the player has at least six gold ore in their inventory. With six gold ores,
 * its combat level will be 125, and can be lowered as far as level 75 with 15", and with fewer than six it will
 * "instantly regenerate all its hitpoints every time the player attacks it". The gold goes up one ore at a time, from 0
 * to 27 (the assembled schematics take the 28th slot); one hit at each count. Then down to 5 in the fight: the yellow
 * form gives way to the invincible one, which heals full.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArzinianAvatarFormsTest {
    @Test
    fun GameTestState.`the carried gold picks the avatar's form at each hit`() {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val realCollision = realCollision()
        val playthrough =
            playthrough(BETWEEN_A_ROCK, BetweenARock::class, RockMine::class, FightWorld::class, AvatarSight::class) {
                forceState(BetweenARock.ASSEMBLED)
                // Assembling sets it (BetweenARock.kt:567); Dondakan's "You may fire when ready!" asks for it (:277).
                setVarbit("dwarfrock_schematics_solved", 1)
                give("dwarf_rock_schematic_assembled")
                give("dwarf_goldrock_helmet")
                wear("dwarf_goldrock_helmet")
                talk("dwarfrock_multi_dondakan", at = DONDAKAN, options = listOf("You may fire when ready!"))
                locOp("dwarf_firewall_straight", "Jump-through", near = OUTER_FLAMES, radius = 6)
                // Even stats: the mage avatar (the 1-in-10 random form pinned off), as BetweenARockPlaythroughTest.
                pinRandom(1, 1, 1, 1)
                locOp("dwarf_firewall_centre_straight", "Talk-to", near = CENTRE_FLAMES, radius = 16, expectDialogue = true)
                // The runner's relog after the summon is above (step 9). Each form after it is a new npc, and a relog
                // for it redoes the Talk-to, which rolls the 1-in-10 random form again (CI 52236489075: the archer at 6
                // gold). This test is about the gold, so its hits run without those.
                timedRun("each form is a new npc; the summon's relog is above") {
                    for (gold in 0..MAX_GOLD) {
                        if (gold > 0) give("gold_ore")
                        server("$gold gold ore") { player -> oneHit(player, gold) }
                    }
                    server("the gold falls to $FEW_GOLD in the fight") { player ->
                        dropGold(player, MAX_GOLD - FEW_GOLD)
                        oneHit(player, FEW_GOLD)
                        oneHit(player, FEW_GOLD)
                    }
                }
            }
        val scripts = ((playthrough.scripts + INV_U_BRIDGES) + strictLocScripts()).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, strictChildModule(), *scripts) { deps ->
            // A login sets the name (CharacterAccountApplier); a test player has none, and the runner's relog loads
            // DEFAULT_LOGIN. RockMine.loginOutside drops the old login's fight by name: with "" against "playthrough" the
            // fight and its avatar stayed on the old Player (CI 52233472187, 6 gold: no form change).
            player.username = TestCharacterDatabase.DEFAULT_LOGIN
            player.setQuestState(DWARF_CANNON, DWARF_CANNON.complete)
            player.setQuestState(FISHING_CONTEST, FISHING_CONTEST.complete)
            PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
        }
    }

    /** One melee hit of 3 at [gold] ore: the form it finds, what it does, and the form after it. */
    private fun oneHit(player: Player, gold: Int) {
        val want = MAGE_FORMS[tier(gold)]
        val before = AvatarSight.avatar(player)
        val form = before.type.internalName
        if (form == MAGE_FORMS[0]) before.hitpoints = before.type.hitpoints - 50
        val dealt = before.queueHit(player, 1, HitType.Melee, 3, FightWorld.modifier).damage
        val after = AvatarSight.avatar(player)
        assertEquals(want, after.type.internalName, "$gold gold: the form after the hit")
        when {
            form != want -> {
                assertEquals(0, dealt, "$gold gold: the hit that finds $form")
                assertEquals(after.type.hitpoints, after.hitpoints, "$gold gold: $want comes at full hitpoints")
            }
            tier(gold) == 0 -> {
                assertEquals(0, dealt, "$gold gold: the invincible form takes nothing")
                assertEquals(before.type.hitpoints, before.hitpoints, "$gold gold: the invincible form heals full")
            }
            else -> assertEquals(3, dealt, "$gold gold: $want takes the hit")
        }
    }

    /** Takes [count] gold ore from the pack: the object it holds most of (the rest is the assembled schematics). */
    private fun dropGold(player: Player, count: Int) {
        val gold = player.inv.objs.filterNotNull().groupingBy { it.id }.eachCount().maxBy { it.value }.key
        var left = count
        for (slot in 0 until player.inv.size) {
            if (left > 0 && player.inv[slot]?.id == gold) {
                player.inv[slot] = null
                left--
            }
        }
        check(left == 0) { "only ${count - left} gold ore to take" }
    }

    private fun tier(gold: Int): Int =
        when {
            gold < 6 -> 0
            gold < 15 -> 1
            else -> 2
        }

    /** Finds the player's live avatar in the world. */
    class AvatarSight @Inject constructor(npcList: NpcList) : PluginScript() {
        init {
            npcs = npcList
        }

        override fun ScriptContext.startup() {}

        companion object {
            private lateinit var npcs: NpcList

            fun avatar(by: Player): Npc =
                checkNotNull(npcs.firstOrNull { it.type.internalName in MAGE_FORMS && it.coords.level == by.coords.level }) { "no live mage avatar" }
        }
    }

    private companion object {
        const val MAX_GOLD = 27
        const val FEW_GOLD = 5
        val MAGE_FORMS = listOf("dwarf_rock_avatar_mage", "dwarf_rock_avatar_mage_green", "dwarf_rock_avatar_mage_yellow")

        /** BetweenARockPlaythroughTest's. */
        val DONDAKAN = coords("0_44_158_8_56")
        val OUTER_FLAMES = CoordGrid(2347, 4958, 0)
        val CENTRE_FLAMES = CoordGrid(2357, 4958, 0)
    }
}
