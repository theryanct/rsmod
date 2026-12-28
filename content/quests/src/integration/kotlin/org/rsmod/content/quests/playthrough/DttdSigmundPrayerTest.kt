package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Sigmund's prayer in the quest itself (sigmund.toml: prayer_switch in_a_row 1, locked on ranged once Zanik joins). His
 * page: "If the player targets Sigmund with a magic attack before Zanik, he switches prayers to protect magic", and once
 * Zanik joins he "will use Protect from Missiles rather than the protection prayer against whatever combat style you
 * use"; Quest Helper: "You need to use magic or melee to hurt him". Zanik joins as the third guard dies, and at once on a
 * return to the cellar with the guards already dead.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DttdSigmundPrayerTest {
    @Test
    fun GameTestState.`once the guards are dead melee and magic land and ranged is blocked`() =
        cellar {
            server("before Zanik: the first melee hit lands, the next is prayed against") {
                assertEquals(listOf(5, 0), listOf(hit(it, HitType.Melee), hit(it, HitType.Melee)), "melee before Zanik")
            }
            for (post in GUARD_POSTS) killSpawned("dttd_ham_guard_mill", near = post)
            expectVarbit("dttd_mill_guards_dead", 3)
            server("Zanik is at him: locked on ranged") {
                assertEquals(0, hit(it, HitType.Ranged), "ranged after Zanik")
                assertEquals(5, hit(it, HitType.Melee), "melee after Zanik, though he prayed against it before")
                assertEquals(5, hit(it, HitType.Magic), "magic after Zanik")
                assertEquals(listOf(5, 5, 0), listOf(hit(it, HitType.Magic), hit(it, HitType.Melee), hit(it, HitType.Ranged)), "he never switches again")
            }
        }

    @Test
    fun GameTestState.`back in the cellar with the guards dead the lock is there at once`() =
        cellar(guardsDead = true) {
            server("no guard to kill: Zanik is at him from the start") {
                assertEquals(0, hit(it, HitType.Ranged), "ranged")
                assertEquals(listOf(5, 5), listOf(hit(it, HitType.Melee), hit(it, HitType.Melee)), "melee, twice in a row")
                assertEquals(listOf(5, 5), listOf(hit(it, HitType.Magic), hit(it, HitType.Magic)), "magic, twice in a row")
            }
        }

    private fun GameTestState.cellar(guardsDead: Boolean = false, block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, FollowersScript::class, TempSpawnsScript::class, FightWorld::class, SigmundSight::class) {
                setLevel("hitpoints", 99)
                forceState(DeathToTheDorgeshuun.SIGMUND)
                if (guardsDead) setVarbit("dttd_mill_guards_dead", 3)
                locOp("dttd_mill_trapdoor_open", "Go-down", near = MILL_TRAPDOOR, expectDialogue = true)
                block()
            }
        )

    /** A player's hit of [type] on Sigmund, as the game makes it: what it does once his prayer has had its say. */
    private fun hit(player: Player, type: HitType): Int = SigmundSight.sigmund(player).queueHit(player, 1, type, 5, FightWorld.modifier).damage

    /** Finds the player's Sigmund in the world. */
    class SigmundSight @Inject constructor(npcList: NpcList) : PluginScript() {
        init {
            npcs = npcList
        }

        override fun ScriptContext.startup() {}

        companion object {
            private lateinit var npcs: NpcList

            fun sigmund(by: Player): Npc =
                checkNotNull(npcs.firstOrNull { it.type.internalName == "dttd_sigmund_melee" && it.coords.level == by.coords.level }) { "no live Sigmund" }
        }
    }

    private companion object {
        val MILL_TRAPDOOR = CoordGrid(3230, 3286, 0)

        /** DeathToTheDorgeshuun's MILL_GUARD_POSTS. */
        val GUARD_POSTS = listOf(CoordGrid(2003, 5086, 0), CoordGrid(2003, 5089, 0), CoordGrid(2005, 5088, 0))
    }
}
