package org.rsmod.api.player.worn

import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Equip requirements the cache doesn't carry (OSRS checks quest requirements server-side): an obj
 * internal name -> requirements, each with the message shown when it isn't met. Content registers
 * them at startup (content/quests `QuestEquipRequirements`: api can't see quest state), and
 * [HeldEquipOp] refuses the equip while the player's QuestGates toggle is on (Ryan 12-08: every
 * quest-unlocked feature is locked until the quest is complete).
 *
 * Keyed registrations ([key]) replace earlier ones, so a script that registers on every startup
 * (each test world) doesn't pile up duplicates.
 */
public object EquipRequirements {
    public class Requirement(
        /** Stable id ("quest:lost_city", "skill:agility:50"): a re-register with it replaces the old one. */
        public val key: String,
        public val message: String,
        public val met: (Player) -> Boolean,
    )

    private val byObj = HashMap<String, LinkedHashMap<String, Requirement>>()

    @Synchronized
    public fun register(obj: String, requirement: Requirement) {
        byObj.getOrPut(obj) { LinkedHashMap() }[requirement.key] = requirement
    }

    @Synchronized
    public fun unmet(player: Player, type: UnpackedObjType): List<Requirement> {
        val name = type.internalName ?: return emptyList()
        return byObj[name]?.values?.filter { !it.met(player) }.orEmpty()
    }

    /** Every registered obj -> its requirement keys (tests and the startup log). */
    @Synchronized
    public fun registered(): Map<String, List<String>> = byObj.mapValues { (_, v) -> v.keys.toList() }
}
