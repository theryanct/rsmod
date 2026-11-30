package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert, Morytania and Western Provinces Achievement Diaries, Easy tier (skilling): the kill
 * tasks. The others are hooked where their content is (Mining, Tanning, Slayer, Nature Spirit's
 * swamp gate, the Prayer altars, Pyramid Plunder, ...).
 *
 * - "Kill a Ghoul." (anywhere)
 * - "Kill a Banshee in the Slayer Tower." (the tower's banshees, 3405-3455 x 3530-3580)
 * - "Kill a werewolf in its human form using the Wolfbane Dagger." (Canifis' citizens, killed
 *   with the dagger wielded)
 * - "Kill a Terrorbird in the Terrorbird enclosure." (the Gnome Stronghold's, 2370-2390 x
 *   3425-3445)
 */
class SouthWestEasyScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    private fun killed(npc: Npc, hero: Player) {
        val id = npc.type.id
        val c = npc.coords
        when {
            id == SouthWestNpcs.ghoul.id -> diaries.complete(hero, DiaryTask.MorytaniaGhoul)
            id == SouthWestNpcs.banshee.id && c.x in 3405..3455 && c.z in 3530..3580 ->
                diaries.complete(hero, DiaryTask.MorytaniaBanshee)
            SouthWestNpcs.canifis_citizens.any { it.id == id } &&
                SouthWestObjs.wolfbane in hero.worn ->
                diaries.complete(hero, DiaryTask.MorytaniaWerewolf)
            SouthWestNpcs.terrorbirds.any { it.id == id } && c.x in 2368..2392 && c.z in 3424..3446 ->
                diaries.complete(hero, DiaryTask.WesternTerrorbird)
        }
    }
}

internal object SouthWestNpcs : NpcReferences() {
    val ghoul = find("ghoul")
    val banshee = find("slayer_banshee_1")
    /** Canifis' werewolves in human form (Wiki "Werewolf": the citizens of Canifis). */
    val canifis_citizens =
        (1..8).map { find("canafis_man$it") } + (1..12).map { find("canafis_woman$it") }
    val terrorbirds = listOf(find("terrorbird"), find("terrorbird2"), find("terrorbird3"))
}

internal object SouthWestObjs : ObjReferences() {
    val wolfbane = find("dagger_wolfbane")
}
