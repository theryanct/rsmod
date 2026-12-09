package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The skull sceptre (Wiki "Skull sceptre"):
 * - Pieces: each of the Stronghold of Security's four monster kinds drops one piece, "roughly 3%"
 *   (Mod Ash; 1/33 here): minotaurs the right skull half, flesh crawlers the bottom of the sceptre,
 *   catablepons the top, ankous the left skull half. Rolled here (not drop_tables.tsv) so a table
 *   regen keeps them; only the Stronghold's own npc ids.
 * - Assembly: skull halves -> strange skull, sceptre halves -> runed sceptre, the two -> skull
 *   sceptre with the most charges the Varrock Diary allows (10, +4 per completed tier).
 * - Invoke (held or worn): teleport to the Stronghold entrance in Barbarian Village (up to level 20
 *   Wilderness), one charge; the last charge destroys the sceptre. Divine: the charges left.
 *   Varrock Hard: "Teleport to Barbarian Village with a Skull sceptre."
 * Not built: imbuing and recharging (Skull sceptre (i)), Arceuus autocast. Messages are Authored
 * except the Wiki's.
 */
class SkullSceptreScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
    private val events: org.rsmod.events.EventBus,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onOpHeldU(SceptreObjs.skull_half_1, SceptreObjs.skull_half_2) {
            combine(it.firstSlot, it.secondSlot, SceptreObjs.skull, "You join the two halves of the skull together.")
        }
        onOpHeldU(SceptreObjs.sceptre_half_1, SceptreObjs.sceptre_half_2) {
            combine(it.firstSlot, it.secondSlot, SceptreObjs.sceptre, "You join the two halves of the sceptre together.")
        }
        onOpHeldU(SceptreObjs.skull, SceptreObjs.sceptre) { assemble(it.firstSlot, it.secondSlot) }
        if (!onOpHeldLabel(objTypes, SceptreObjs.skull_sceptre, "Invoke") { invokeHeld() }) {
            logger.warn { "Skull sceptre: no free \"Invoke\" op." }
        }
        if (!onOpHeldLabel(objTypes, SceptreObjs.skull_sceptre, "Divine") { divineHeld() }) {
            logger.warn { "Skull sceptre: no free \"Divine\" op." }
        }
        bindWorn("Invoke") { invokeWorn() }
        bindWorn("Divine") { divine(player.worn[Wearpos.RightHand.slot]?.vars ?: 0) }
    }

    private fun ScriptContext.bindWorn(label: String, action: suspend ProtectedAccess.() -> Unit) {
        val unpacked = objTypes[SceptreObjs.skull_sceptre]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(label, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(SceptreObjs.skull_sceptre) { action() }
            3 -> onOpWorn3(SceptreObjs.skull_sceptre) { action() }
            4 -> onOpWorn4(SceptreObjs.skull_sceptre) { action() }
            5 -> onOpWorn5(SceptreObjs.skull_sceptre) { action() }
            else -> logger.warn { "Skull sceptre: no worn \"$label\" op." }
        }
    }

    /* Pieces */

    private fun killed(npc: Npc, hero: Player) {
        val piece = PIECES[npc.type.internalName] ?: return
        if (random.of(1, PIECE_CHANCE) != 1) return
        objRepo.add(piece, npc.coords, constants.lootdrop_duration, hero, 1)
        // A drop outside the npc drop pipeline: logged here, as the drop table's are.
        events.publish(org.rsmod.api.player.events.CollectionLogObtained(hero, piece.id))
    }

    /* Assembly */

    private fun ProtectedAccess.combine(first: Int, second: Int, product: ObjType, message: String) {
        player.inv[second] = null
        player.inv[first] = InvObj(product)
        mes(message)
    }

    private fun ProtectedAccess.assemble(first: Int, second: Int) {
        player.inv[second] = null
        player.inv[first] = InvObj(SceptreObjs.skull_sceptre, vars = maxCharges(player))
        mes("You fix the skull to the top of the sceptre.")
    }

    /** Wiki: 10 charges, 14 / 18 / 22 / 26 after each completed Varrock Diary tier. */
    private fun maxCharges(player: Player): Int =
        BASE_CHARGES + CHARGES_PER_TIER * DiaryTier.entries.count { diaries.tierComplete(player, DiaryRegion.Varrock, it) }

    /* Invoke / Divine */

    private suspend fun ProtectedAccess.invokeHeld() {
        val slot = player.inv.objs.indexOfFirst { it?.id == SceptreObjs.skull_sceptre.id }
        if (slot < 0) return
        val charges = player.inv[slot]?.vars ?: return
        if (!teleport(charges)) return
        player.inv[slot] = if (charges <= 1) null else InvObj(SceptreObjs.skull_sceptre, vars = charges - 1)
        afterUse(charges - 1)
    }

    private suspend fun ProtectedAccess.invokeWorn() {
        val worn = player.worn[Wearpos.RightHand.slot] ?: return
        if (worn.id != SceptreObjs.skull_sceptre.id) return
        if (!teleport(worn.vars)) return
        player.worn[Wearpos.RightHand.slot] =
            if (worn.vars <= 1) null else InvObj(SceptreObjs.skull_sceptre, vars = worn.vars - 1)
        afterUse(worn.vars - 1)
    }

    private suspend fun ProtectedAccess.teleport(charges: Int): Boolean {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return false
        if (charges <= 0) {
            mes("Your sceptre has run out of charges.")
            return false
        }
        if (wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.")
            return false
        }
        anim(CloakSeqs.teleport)
        spotanim(CloakSpots.teleport, height = SPOT_HEIGHT)
        soundSynth(CloakSynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(STRONGHOLD_ENTRANCE, radius = 1)
        resetAnim()
        spotanim(null)
        diaries.complete(player, DiaryTask.VarrockSkullSceptre)
        return true
    }

    private fun ProtectedAccess.afterUse(left: Int) {
        if (left <= 0) mes("Your skull sceptre crumbles to dust.") else divine(left)
    }

    private suspend fun ProtectedAccess.divineHeld() {
        divine(player.inv.objs.firstOrNull { it?.id == SceptreObjs.skull_sceptre.id }?.vars ?: 0)
    }

    private fun ProtectedAccess.divine(charges: Int) {
        mes("Concentrating deeply, you divine that the sceptre has $charges charge${if (charges == 1) "" else "s"} left.")
    }

    private fun wildernessLevel(coords: CoordGrid): Int {
        if (coords.x !in 2944..3391) return 0
        return when (coords.z) {
            in 3520..3967 -> (coords.z - 3520) / 8 + 1
            in 9920..10367 -> (coords.z - 9920) / 8 + 1
            else -> 0
        }
    }

    private companion object {
        /** Mod Ash: "roughly 3%". */
        const val PIECE_CHANCE = 33
        const val BASE_CHARGES = 10
        const val CHARGES_PER_TIER = 4
        const val MAX_WILDERNESS = 20
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        /** The Stronghold of Security entrance in Barbarian Village (Quest Helper 3081,3420). */
        val STRONGHOLD_ENTRANCE = CoordGrid(3081, 3421, 0)
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)

        /** Stronghold npc internal name -> its piece. */
        val PIECES: Map<String, ObjType> by lazy {
            buildMap {
                for (n in listOf("sos_war_minotaur", "sos_war_minotaur2", "sos_war_minotaur3")) put(n, SceptreObjs.skull_half_1)
                for (n in listOf("sos_fam_fleshcrawler", "sos_fam_fleshcrawler2", "sos_fam_fleshcrawler3")) put(n, SceptreObjs.sceptre_half_2)
                for (n in listOf("sos_pest_catablepon", "sos_pest_catablepon2", "sos_pest_catablepon3")) put(n, SceptreObjs.sceptre_half_1)
                for (n in listOf("sos_death_ankou", "sos_death_ankou2", "sos_death_ankou3")) put(n, SceptreObjs.skull_half_2)
            }
        }
    }
}

internal object SceptreObjs : ObjReferences() {
    /** Right skull half (minotaurs). */
    val skull_half_1 = find("sos_half_skull1")
    /** Left skull half (ankous). */
    val skull_half_2 = find("sos_half_skull2")
    val skull = find("sos_skull")
    /** Top of sceptre (catablepons). */
    val sceptre_half_1 = find("sos_half_sceptre1")
    /** Bottom of sceptre (flesh crawlers). */
    val sceptre_half_2 = find("sos_half_sceptre2")
    val sceptre = find("sos_sceptre")
    val skull_sceptre = find("sos_skull_sceptre")
}
