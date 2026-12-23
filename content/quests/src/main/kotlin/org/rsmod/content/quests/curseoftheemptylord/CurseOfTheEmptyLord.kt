package org.rsmod.content.quests.curseoftheemptylord

import jakarta.inject.Inject
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Curse of the Empty Lord (OSRS Wiki miniquest). The spec content/quests/specs/curse_of_the_empty_lord.toml holds
 * the six ghosts' talks and the robes; this anchor holds the QuestDef and the hooks.
 *
 * The ghosts are the world spawns of the cache multinpcs secret_ghost1..16 (content/quests npcs.toml): each shows
 * its ghost only while `shadow_realm_visibility` is set, which KandarinHardScript keeps in step with a worn ring
 * of visibility. Valdez stands at Glarial's Tomb; the other five each stand at all three of their Wiki places.
 *
 * `secret_ghost_randomiser` (1-3, Quest Helper's "sequence") is rolled when Valdez tells his story and picks,
 * for every ghost, the one place of the three where he talks about the curse ([Ghost.places], Wiki sequences
 * 1/2/3); elsewhere he gives a "wrong location" line. Progress `curseofzaros`: 1 Valdez ... 5 Dhalak, complete
 * (6) Viggora; each story also sets the ghost's `secret_ghostN_backstory` bit (Quest Helper reads those).
 */
class CurseOfTheEmptyLord @Inject constructor(private val spec: QuestSpecRunner, private val random: GameRandom) :
    PluginScript() {
    override fun ScriptContext.startup() {
        with(spec) { bind(CURSE_OF_THE_EMPTY_LORD, SPEC, CurseOfTheEmptyLord::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("cotel_roll") { if (player.vars[CotelVarBits.randomiser] !in SEQUENCES) VarPlayerIntMapSetter.set(player, CotelVarBits.randomiser, random.of(1, SEQUENCES.last)) }
            predicate("cotel_ghostspeak") { ghostspeak(it) }
            predicate("cotel_at_rennard") { atPlace(it, Ghost.Rennard) }
            predicate("cotel_at_kharrim") { atPlace(it, Ghost.Kharrim) }
            predicate("cotel_at_lennissa") { atPlace(it, Ghost.Lennissa) }
            predicate("cotel_at_dhalak") { atPlace(it, Ghost.Dhalak) }
            predicate("cotel_at_viggora") { atPlace(it, Ghost.Viggora) }
        }

    /** The five ghosts after Valdez and their places for sequences 1, 2 and 3 (Quest Helper's tiles). */
    enum class Ghost(val places: List<CoordGrid>) {
        Rennard(listOf(CoordGrid(3019, 3946, 0), CoordGrid(3031, 3703, 0), CoordGrid(3163, 2981, 0))),
        Kharrim(listOf(CoordGrid(2954, 3821, 0), CoordGrid(3160, 3670, 0), CoordGrid(3076, 3861, 0))),
        Lennissa(listOf(CoordGrid(2846, 3349, 0), CoordGrid(3041, 3203, 0), CoordGrid(2396, 3476, 0))),
        Dhalak(listOf(CoordGrid(3109, 3163, 0), CoordGrid(3052, 3497, 1), CoordGrid(3052, 3378, 1))),
        // Sequence 1 from the cache (dbrow cluehelper_target_npc_viggora_1); Quest Helper has 3295,3934.
        Viggora(listOf(CoordGrid(3293, 3933, 1), CoordGrid(3447, 3547, 1), CoordGrid(3121, 9995, 0))),
    }

    private fun atPlace(player: Player, ghost: Ghost): Boolean {
        val sequence = player.vars[CotelVarBits.randomiser]
        if (sequence !in SEQUENCES) return false
        val place = ghost.places[sequence - 1]
        return player.coords.level == place.level && player.coords.chebyshevDistance(place) <= PLACE_RADIUS
    }

    /** Wiki: a ghostspeak amulet, or Morytania legs 2 or higher anywhere but Entrana (Lennissa's sequence 1). */
    private fun ghostspeak(player: Player): Boolean {
        val neck = player.worn[Wearpos.Front.slot]
        if (neck.isType(CotelObjs.ghostspeak) || neck.isType(CotelObjs.ghostspeak_enchanted)) return true
        val legs = player.worn[Wearpos.Legs.slot]
        val legsSpeak = legs.isType(CotelObjs.legs_2) || legs.isType(CotelObjs.legs_3) || legs.isType(CotelObjs.legs_4)
        return legsSpeak && !onEntrana(player.coords)
    }

    private fun onEntrana(c: CoordGrid): Boolean = c.level == 0 && c.x in ENTRANA_X && c.z in ENTRANA_Z

    companion object {
        const val SPEC = "curse_of_the_empty_lord"
        private val SEQUENCES = 1..3
        /** How close to a ghost's tile counts as his place: the Wilderness Bandit Camp and the bars are small. */
        private const val PLACE_RADIUS = 10
        // Entrana island (Authored box from the Wiki map: the island and its church, not the dungeon).
        private val ENTRANA_X = 2795..2880
        private val ENTRANA_Z = 3315..3400

        val CURSE_OF_THE_EMPTY_LORD: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { CotelVarBits.progress },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { CotelObjs.cloak },
                    listRow = "miniquest_curseoftheemptylord",
                )
            }
    }
}

internal object CotelObjs : ObjReferences() {
    val cloak = find("secret_ghost_cloak")
    val ghostspeak = find("amulet_of_ghostspeak")
    val ghostspeak_enchanted = find("amulet_of_ghostspeak_enchanted")
    val legs_2 = find("morytania_legs_medium")
    val legs_3 = find("morytania_legs_hard")
    val legs_4 = find("morytania_legs_elite")
}

internal object CotelVarBits : VarBitReferences() {
    val progress = find("curseofzaros")
    val randomiser = find("secret_ghost_randomiser")
}
