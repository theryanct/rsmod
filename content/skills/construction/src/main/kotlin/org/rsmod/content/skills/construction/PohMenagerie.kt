package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.other.pets.PetsObtained
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Menagerie (Construction P2a, Ryan likes pets; OSRS Wiki "Menagerie"): in a menagerie with a pet
 * house built, the pets the player has obtained roam the room while they're home (spread over every
 * such menagerie, [PETS_PER_ROOM] each). Simplified: OSRS keeps the pets you store in the pet
 * house; here every obtained pet shows (QoL), and the feeder / scratching post / arena are cosmetic.
 */
class PohMenagerie
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
) : PluginScript() {
    /** The roaming pets in each player's house, by player uid. */
    private val roaming = HashMap<Int, MutableList<Npc>>()

    override fun ScriptContext.startup() {
        PohHouseApi.onEnter += { player, _ -> spawn(player) }
        PohHouseApi.onLeave += { player -> clear(player) }
        // Wiki "Pet rock" / Fremennik Medium ("use your pet rock on a pet house, then retrieve it off
        // the ground. You cannot be in building mode."): the rock is set down by the pet house.
        for (house in MenagerieLocs.pet_houses) onOpLocU(house, MenagerieObjs.pet_rock) { petRockOnHouse() }
    }

    private fun ProtectedAccess.petRockOnHouse() {
        if (!PohHouseApi.inHouse(player) || PohHouseApi.inBuildMode(player)) {
            mes("You can't do that in building mode.") // Authored (not Wiki).
            return
        }
        if (invDel(inv, MenagerieObjs.pet_rock, 1).failure) return
        objRepo.add(MenagerieObjs.pet_rock, player.coords, PET_ROCK_TICKS, receiver = player)
        mes("You put your pet rock down to play by its house.") // Authored (not Wiki).
    }

    private fun spawn(player: Player) {
        clear(player)
        val rooms = PohHouseApi.menageries(player)
        if (rooms.isEmpty()) return
        val pets = PetsObtained.npcs(player)
        if (pets.isEmpty()) return
        val out = ArrayList<Npc>()
        for ((index, type) in pets.withIndex()) {
            val room = rooms.getOrNull(index / PETS_PER_ROOM) ?: break
            val at = room.translate(index % 3 - 1, (index / 3) % 3 - 1)
            NpcWanderRules.setWanderRange(type.id, WANDER)
            val npc = Npc(npcTypes[type], at)
            npcRepo.add(npc, Int.MAX_VALUE)
            out += npc
        }
        roaming[player.uid.packed] = out
    }

    private fun clear(player: Player) {
        val pets = roaming.remove(player.uid.packed) ?: return
        for (npc in pets) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private companion object {
        const val PETS_PER_ROOM = 9
        /** How long the set-down pet rock waits to be picked up (authored). */
        const val PET_ROCK_TICKS = 500
        const val WANDER = 3
    }
}

internal object MenagerieLocs : LocReferences() {
    /** poh_rooms.tsv menagerie group 0 (oak to desecrated house). */
    val pet_houses = (1..5).map { find("poh_menagerie_pethouse_$it") }
}

internal object MenagerieObjs : ObjReferences() {
    val pet_rock = find("vt_useless_rock")
}
