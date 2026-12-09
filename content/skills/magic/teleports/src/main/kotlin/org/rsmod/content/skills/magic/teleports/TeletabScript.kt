package org.rsmod.content.skills.magic.teleports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Teleport tablets (OSRS Wiki "Teleport tablet"): every tablet whose "Break" names a teleport spell
 * (Varrock teleport .. the Ancient, Lunar and Arceuus tablets) takes the player to that spell's
 * cache destination (its obj's spell_telecoord), using up one tablet with the tablet-smash
 * animation. Matched by name, so new cache tablets work too; the house tablet is Construction's.
 * Bones to bananas / peaches tablets turn the inventory's bones (and big bones, for peaches) into
 * the fruit. Not yet: the enchant / Telekinetic grab tablets (they need a target) and the house
 * portal teletabs (Rimmington, Taverley, ...).
 */
class TeletabScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val spells = HashMap<String, CoordGrid>()
        for (type in objTypes.values) {
            val dest = type.paramOrNull(params.spell_telecoord) ?: continue
            if (dest.x == 0 && dest.z == 0) continue
            val name = type.paramOrNull(params.spell_name) ?: continue
            spells.putIfAbsent(key(name), dest)
        }
        var bound = 0
        for (type in objTypes.values) {
            if (type.iop.none { it.equals(BREAK, ignoreCase = true) }) continue
            if (type.isPlaceholder || type.isCert) continue
            val dest = spells[key(type.name)] ?: continue
            if (onOpHeldLabel(objTypes, type, BREAK) { breakTablet(type, dest) }) bound++
        }
        onOpHeldLabel(objTypes, TeletabObjs.bones_to_bananas, BREAK) { bonesTo(TeletabObjs.bones_to_bananas, TeletabObjs.banana, peaches = false) }
        onOpHeldLabel(objTypes, TeletabObjs.bones_to_peaches, BREAK) { bonesTo(TeletabObjs.bones_to_peaches, TeletabObjs.peach, peaches = true) }
        logger.info { "Teletabs: $bound teleport tablets bound." }
    }

    private suspend fun ProtectedAccess.breakTablet(tablet: ObjType, dest: CoordGrid) {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        if (!useTablet(tablet)) return
        anim(TeletabSeqs.smash)
        delay(TELEPORT_DELAY)
        resetAnim()
        telejump(dest)
    }

    private fun ProtectedAccess.useTablet(tablet: ObjType): Boolean {
        val slot = inv.indices.firstOrNull { inv[it]?.id == tablet.id } ?: return false
        return invDel(inv, tablet, count = 1, slot = slot).success
    }

    private suspend fun ProtectedAccess.bonesTo(tablet: ObjType, fruit: ObjType, peaches: Boolean) {
        val bones = if (peaches) listOf(TeletabObjs.bones, TeletabObjs.big_bones) else listOf(TeletabObjs.bones)
        val count = bones.sumOf { invTotal(inv, it) }
        if (count == 0) {
            mes("You aren't holding any bones!")
            return
        }
        if (!useTablet(tablet)) return
        anim(TeletabSeqs.smash)
        delay(1)
        for (bone in bones) {
            val held = invTotal(inv, bone)
            if (held > 0) {
                invDel(inv, bone, count = held, strict = false)
                invAdd(inv, fruit, count = held, strict = false)
            }
        }
    }

    private fun key(name: String): String = name.lowercase().replace(Regex("[^a-z]"), "")

    private companion object {
        const val BREAK = "Break"
        const val TELEPORT_DELAY = 3
    }
}

internal object TeletabObjs : ObjReferences() {
    val bones_to_bananas = find("poh_tablet_bonestobananas")
    val bones_to_peaches = find("poh_tablet_bonestopeaches")
    val bones = find("bones")
    val big_bones = find("big_bones")
    val banana = find("banana")
    val peach = find("peach")
}

internal object TeletabSeqs : SeqReferences() {
    val smash = find("poh_smash_magic_tablet")
}
