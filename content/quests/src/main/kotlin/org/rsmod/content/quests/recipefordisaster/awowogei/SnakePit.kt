package org.rsmod.content.quests.recipefordisaster.awowogei

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.blocks.QuestDrops
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.recipefordisaster.RfdVarBits
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The pit on Crash Island and its Big Snakes (OSRS Wiki, Recipe for Disaster/Freeing King Awowogei;
 * Transcript "Snake dungeon"). Anyone may climb in and out; the snake corpse only drops once the
 * three wise monkeys have named the dish ("If you kill a snake before talking to Awowogei and then
 * the three monkeys, you will get only bones").
 *
 * The Wiki gives no pins for the five snakes: their tiles (npcs_members_dungeons.toml) are authored.
 * Simplified: the scenery snakes along the walls don't bite.
 */
class SnakePit @Inject constructor(private val locTypes: LocTypeList, private val drops: QuestDrops) :
    PluginScript() {
    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, PitLocs.entrance, "Enter") { enter() }
        onLocOpLabel(locTypes, PitLocs.rope, "Climb") { leave() }
        drops.register(PitNpcs.big_snake, PitObjs.corpse, eligible = { it.vars[RfdVarBits.monkey] >= DISH_KNOWN })
    }

    private suspend fun ProtectedAccess.enter() {
        val sure =
            choice2(
                "No, I'm going to run away and cry",
                false,
                "Yes, I'm as hard as nails.",
                true,
                title = "It looks dangerous, are you sure you wish to enter?",
            )
        if (sure) telejump(PIT_FLOOR)
    }

    private suspend fun ProtectedAccess.leave() {
        telejump(PIT_MOUTH)
        mesbox("You climb up the rope and out of the pit.")
    }

    companion object {
        /** `hundred_ilm_quest` (Quest Helper): the wise monkeys have named the king's favourite dish. */
        const val DISH_KNOWN = 15

        /** Open tiles beside the rope and south of the hole (cache map). */
        val PIT_FLOOR = CoordGrid(3023, 5487, 0)
        val PIT_MOUTH = CoordGrid(2921, 2720, 0)
    }
}

internal object PitNpcs : NpcReferences() {
    val big_snake = find("hundred_ilm_snake")
}

internal object PitObjs : ObjReferences() {
    val corpse = find("hundred_ilm_snake_corpse")
}

internal object PitLocs : LocReferences() {
    val entrance = find("100_ilm_snakepit_entrance")
    val rope = find("100_ilm_light_streaming_with_rope")
}
