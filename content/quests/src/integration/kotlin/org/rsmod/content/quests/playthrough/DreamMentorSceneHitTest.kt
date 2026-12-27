package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.map.CoordGrid

/**
 * The first entry's scene ("Cyrisus' Courage", 20 lines) is safe, exactly: with the real hit scripts loaded, no hit is
 * queued on the player while any of its lines is open, and hitpoints stay full until the last one closes; then the
 * Inadequacy does attack (dd818b4c6: before it he attacked through the scene and killed a 99, strict run 52148031609
 * step 104). The playthrough's own check allows one shot in the 2 ticks its talk settles; this one has no tolerance.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class DreamMentorSceneHitTest {
    private var previous: CombatListener? = null
    private var installed: CombatListener? = null

    @AfterEach
    fun restore() {
        if (installed != null && CombatHooks.listener === installed) CombatHooks.listener = previous
        installed = null
    }

    @Test
    fun GameTestState.`no hit lands in the dream's opening scene and the inadequacy attacks once it ends`() {
        val during = ArrayList<String>()
        val after = ArrayList<String>()
        val firstHp = intArrayOf(-1)
        val specials = ArrayList<String>()
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, TempSpawnsScript::class, NpcHitScript::class, PlayerHitScript::class, NpcDeathScript::class) {
                // The npc combat scripts: his attack is the engine's npc combat (as in the live server).
                combat = true
                completeOtherQuest(LUNAR_DIPLOMACY)
                give("lunar_seal_of_passage")
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                // Auto Retaliate off, so the talk settles when the scene closes (as in the playthrough).
                setVarp("option_nodef", 1)
                forceState(DreamMentorHooks.POTION)
                give("dream_vial_full")
                give("tinderbox")
                standAt(BY_BRAZIER_TILE, teleport = true)
                // Cyrisus by the brazier is shown at login for this stage (DreamMentorHooks onPlayerLogin).
                relog()
                // The runner's automatic mid-sequence relog (once per quest npc: Cyrisus) follows this first action and
                // puts the brazier out (focused 52159939035: no scene at all), so it is lit again after it.
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
                expectVarbit("lunar_brazier_lit", 1)
                server("record every hit queued on the player, and whether a line of the scene is open") { player ->
                    previous = CombatHooks.listener
                    val listener =
                        object : CombatListener {
                            override fun hitQueued(target: PathingEntity, hit: org.rsmod.game.hit.Hit, delay: Int) {
                                previous?.hitQueued(target, hit, delay)
                                if (target !== player) return
                                val waiting = player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true
                                val line =
                                    "damage ${hit.damage} delay $delay hp ${player.hitpoints} type ${hit.type} from npc ${hit.isFromNpc} " +
                                        "tick ${player.currentMapClock} line waiting $waiting specials ${specials.toList()}"
                                // A line is open while the player's script waits for its continue click. Not "a modal
                                // is registered": the chatbox stays registered after the last click, while the script
                                // goes on in that same tick (focused 52162735310 counted the first hit that way).
                                if (waiting) {
                                    during += line
                                } else {
                                    if (after.isEmpty()) firstHp[0] = player.hitpoints
                                    after += line
                                }
                            }

                            override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
                                previous?.accuracy(source, target, style, success)
                            }

                            override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
                                previous?.maxHit(source, target, style, max)
                            }

                            override fun attackDelay(player: Player, cycles: Int) {
                                previous?.attackDelay(player, cycles)
                            }

                            override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
                                previous?.special(source, name, trigger)
                                // Who ran which special, when: the spec's "shot" hook (his ranged attack) shows here.
                                val by = (source as? org.rsmod.game.entity.Npc)?.type?.internalName ?: source.toString()
                                specials += "$name by $by at tick ${player.currentMapClock}"
                            }
                        }
                    installed = listener
                    CombatHooks.listener = listener
                }
                talk("dream_cyrisus_outsidebraziermulti", at = DreamMentorHooks.BY_BRAZIER, scripted = true, options = listOf("Yes, let's go!"))
                expectNear(DreamMentorHooks.ARENA_ENTRY, 2)
                expectVarbit("dream_cutscene_seen", 1)
                server("nothing was queued on the player while the scene was open") { player ->
                    // The scene must have played, or "nothing during it" proves nothing.
                    check(player.coords.level == DreamMentorHooks.ARENA_ENTRY.level && player.coords.chebyshevDistance(DreamMentorHooks.ARENA_ENTRY) <= 2) {
                        "not in the dream: ${player.coords}"
                    }
                    check(during.isEmpty()) { "hits queued during the scene: $during" }
                    check(after.isNotEmpty() || player.hitpoints == player.baseHitpointsLvl) { "hurt with no hit queued: ${player.hitpoints}/${player.baseHitpointsLvl}" }
                }
                idle(AFTER_TICKS)
                server("the inadequacy attacks once the scene is over") { player ->
                    check(during.isEmpty()) { "hits queued during the scene: $during" }
                    check(after.isNotEmpty()) { "no hit queued on the player in $AFTER_TICKS ticks after the scene" }
                    // Full when the first one came: nothing touched him while a line was open.
                    check(firstHp[0] == player.baseHitpointsLvl) { "hitpoints ${firstHp[0]} at his first hit, not full: $after" }
                }
                expectNpc("dream_inadequacy", DreamMentorHooks.FEAR_POST, radius = 16)
            }
        )
    }

    private companion object {
        val BRAZIER = CoordGrid(2072, 3911, 0)
        val BY_BRAZIER_TILE = CoordGrid(2072, 3909, 0)

        /** Ticks after the scene to see his first attack (his attack speed is 4 ticks, Wiki). */
        const val AFTER_TICKS = 12
    }
}
