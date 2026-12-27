package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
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
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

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
        FearFinderScript.liveHunt?.let { NpcHuntRules.clearHunt(it) }
        FearFinderScript.liveHunt = null
    }

    @Test
    fun GameTestState.`no hit lands in the dream's opening scene and the inadequacy attacks once it ends`() {
        val during = ArrayList<String>()
        val after = ArrayList<String>()
        val firstHp = intArrayOf(-1)
        val specials = ArrayList<String>()
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, TempSpawnsScript::class, NpcHitScript::class, PlayerHitScript::class, NpcDeathScript::class, FearFinderScript::class) {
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

    /**
     * The scene cut short: the dialogue is closed mid-scene (the client's close, the same cancel a walk click makes:
     * MoveGameClickHandler -> clearPendingAction -> ifClose -> cancelActiveCoroutine). The script ends with a
     * CancellationException; enterDream's `finally` must still give his own hunt range back and start his attack
     * (probe 52167564551: before the attack moved into the finally, a cut scene left him standing).
     */
    @Test
    fun GameTestState.`a scene cut short gives the inadequacy his hunt back and he attacks`() {
        val during = ArrayList<String>()
        val after = ArrayList<String>()
        runPlaythrough(
            playthrough(
                DREAM_MENTOR,
                DreamMentor::class,
                TempSpawnsScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                FearFinderScript::class,
            ) {
                combat = true
                completeOtherQuest(LUNAR_DIPLOMACY)
                give("lunar_seal_of_passage")
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                setVarp("option_nodef", 1)
                forceState(DreamMentorHooks.POTION)
                give("dream_vial_full")
                give("tinderbox")
                standAt(BY_BRAZIER_TILE, teleport = true)
                relog()
                // As in the test above: the runner's mid-sequence relog puts the brazier out after the first light.
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
                expectVarbit("lunar_brazier_lit", 1)
                server("record every hit queued on the player, and whether a line of the scene is open") { player ->
                    previous = CombatHooks.listener
                    val listener =
                        hitsOn(player, previous) { line, waiting -> if (waiting) during += line else after += line }
                    installed = listener
                    CombatHooks.listener = listener
                }
                // About 5 pages come before the scene (two lines, the warning box, the choice and its line) and the scene
                // has 20, so the close at page CUT_AT falls inside it with room either side. Too early: "not in the dream"
                // below; too late: the runner fails the step (the dialogue ended before the close).
                talkAndClose("dream_cyrisus_outsidebraziermulti", closeAfter = CUT_AT, at = DreamMentorHooks.BY_BRAZIER, scripted = true, options = listOf("Yes, let's go!"))
                expectVarbit("dream_cutscene_seen", 1)
                server("the scene was cut short in the dream, and his own hunt range is back") { player ->
                    check(player.coords.level == DreamMentorHooks.ARENA_ENTRY.level && player.coords.chebyshevDistance(DreamMentorHooks.ARENA_ENTRY) <= 2) {
                        "not in the dream: ${player.coords}"
                    }
                    check(player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) != true) { "a line of the scene is still open" }
                    check(during.isEmpty()) { "hits queued during the scene: $during" }
                    val fear = FearFinderScript.find(DreamMentorHooks.FEAR_POST)
                    val own = NpcHuntRules.huntRange(fear.type.id, fear.type.huntRange)
                    check(own > 0) { "dream_inadequacy has no hunt range of his own ($own): this test proves nothing" }
                    check(fear.huntRange == own) { "his hunt range is ${fear.huntRange}, not his own $own: the scene's hold was never given back" }
                }
                idle(AFTER_TICKS)
                server("he attacks after the cut") { _ ->
                    check(during.isEmpty()) { "hits queued during the scene: $during" }
                    check(after.isNotEmpty()) { "no hit queued on the player in $AFTER_TICKS ticks after the cut: a cut scene leaves him standing" }
                }
            }
        )
    }

    /**
     * Test-only. Gives him his live hunt: WikiAggression (world-spawns, loaded on live and in strict, not in focused)
     * applies his aggressive_npcs.tsv row, here through its own code for his type only; [restore] clears it, as
     * NpcHuntRules is one table for the JVM. And finds the player's Inadequacy (a TempSpawns npc) in the npc list.
     */
    class FearFinderScript @Inject constructor(private val npcList: NpcList, private val npcTypes: NpcTypeList) : PluginScript() {
        override fun ScriptContext.startup() {
            val type = npcTypes.values.first { it.internalName == FEAR }
            val (applied, _) = WikiAggression.apply(listOf(type))
            check(applied == 1) { "$FEAR got no live hunt from WikiAggression" }
            liveHunt = type.id
            finder = { near -> npcList.firstOrNull { it.type.internalName == FEAR && it.coords.chebyshevDistance(near) <= FEAR_RADIUS } }
        }

        companion object {
            @Volatile private var finder: ((CoordGrid) -> Npc?)? = null
            @Volatile var liveHunt: Int? = null

            fun find(near: CoordGrid): Npc =
                (finder ?: error("FearFinderScript not loaded"))(near) ?: error("no $FEAR within $FEAR_RADIUS of $near")
        }
    }

    private fun hitsOn(player: Player, previous: CombatListener?, record: (String, Boolean) -> Unit): CombatListener =
        object : CombatListener {
            override fun hitQueued(target: PathingEntity, hit: org.rsmod.game.hit.Hit, delay: Int) {
                previous?.hitQueued(target, hit, delay)
                if (target !== player) return
                val waiting = player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true
                record("damage ${hit.damage} delay $delay type ${hit.type} tick ${player.currentMapClock} line waiting $waiting", waiting)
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
            }
        }

    private companion object {
        const val FEAR = "dream_inadequacy"
        const val FEAR_RADIUS = 16

        /** The page the cut-short test closes the dialogue at: inside the 20-line scene (see the test). */
        const val CUT_AT = 12

        val BRAZIER = CoordGrid(2072, 3911, 0)
        val BY_BRAZIER_TILE = CoordGrid(2072, 3909, 0)

        /** Ticks after the scene to see his first attack (his attack speed is 4 ticks, Wiki). */
        const val AFTER_TICKS = 12
    }
}
