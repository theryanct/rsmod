package org.rsmod.content.skills.magic.teleports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.spells.SpellQuestGates
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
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
 * the fruit. Not yet: the enchant / Telekinetic grab tablets (they need a target). The house
 * portal teletabs (Rimmington, Taverley, ...) are Construction's (PohRedirect); teleport scrolls
 * are [TeleportScrollScript].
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
        // Wiki "Wilderness": no tablet above level 20; refused before the tablet is used up.
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        if (with(TeletabQuestGate) { tabletQuestLocked(tablet) }) return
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

public object TeletabQuestGate {
    // The quests' QuestDef `complete` (PlagueCity 29, Watchtower 13, MonkeyMadnessI 9).
    public const val PLAGUE_CITY_COMPLETE = 29
    public const val WATCHTOWER_COMPLETE = 13
    public const val MM1_COMPLETE = 9

    /**
     * Wiki (each tablet's page): the Ardougne and Watchtower tablets need Plague City and Watchtower
     * completed (Ryan 12-08: quest unlocks gated). Their own values, not the spells': the spells open
     * a step later, once the quest's scroll is read.
     *
     * The Arceuus tablets ask the spell's own gate ([SpellQuestGates], one table with the spell and
     * the portal nexus): West Ardougne "Completion of Biohazard is required to use this tablet.";
     * Salve Graveyard, Fenkenstrain's Castle and Barrows need Priest in Peril; Ape Atoll Monkey
     * Madness I (rsmod-backlog#1035). Not Harmony Island (held for Ryan, as its spell). The same goes
     * for the Kourend Castle tablet ("Using the tablet requires completion of the quest Client of
     * Kourend."), the Civitas illa Fortis tablet ("Using the tablet requires completion of
     * Twilight's Promise.") and the eight Ancient tablets ("...providing that they have completed
     * Desert Treasure I").
     *
     * Refused before the tablet is used up, behind [Feature.QuestGates]. Trollheim's tablet has no
     * use gate (its creation is gated in PohRedirect).
     */
    public fun ProtectedAccess.tabletQuestLocked(tablet: ObjType): Boolean {
        if (!player.isFeatureOn(Feature.QuestGates)) return false
        val quest =
            when (tablet.id) {
                TeletabObjs.ardougne.id ->
                    "Plague City".takeIf { player.vars[TeletabQuestVarps.plague_city] < PLAGUE_CITY_COMPLETE }
                TeletabObjs.watchtower.id ->
                    "Watchtower".takeIf { player.vars[TeletabQuestVarps.watchtower] < WATCHTOWER_COMPLETE }
                else -> {
                    val spell = spellOf[tablet.id] ?: return false
                    SpellQuestGates.missingQuest(player, spell)
                }
            } ?: return false
        if (tablet.id == TeletabObjs.salve.id) {
            // Wiki "Salve graveyard teleport (tablet)".
            mes("You must have completed Priest in Peril and received Drezel's warning to cast this spell.")
        } else {
            mes("You need to complete $quest to use this tablet.") // Authored (not Wiki).
        }
        return true
    }

    /** Tablet -> the spell whose gate it shares. */
    private val spellOf: Map<Int, Int> by lazy {
        val t = TeletabObjs
        mapOf(
            t.west_ardougne.id to objs.spell_westardougne_teleport.id,
            t.salve.id to objs.spell_salvegrave_teleport.id,
            t.fenk.id to objs.spell_fenkenstrainscastle_teleport.id,
            t.barrows.id to objs.spell_barrows_teleport.id,
            t.ape_atoll.id to objs.spell_arceuusapeatoll_teleport.id,
            t.kourend_castle.id to objs.spell_kourendcastle_teleport.id,
            t.civitas.id to objs.spell_civitas_fortis_teleport.id,
            t.paddewwa.id to objs.spell_paddewwa_teleport.id,
            t.senntisten.id to objs.spell_senntisten_teleport.id,
            t.kharyrll.id to objs.spell_kharyllyl_teleport.id,
            t.lassar.id to objs.spell_lassar_teleport.id,
            t.dareeyak.id to objs.spell_dareeyak_teleport.id,
            t.carrallanger.id to objs.spell_carrallagar_teleport.id,
            t.annakarl.id to objs.spell_annakarl_teleport.id,
            t.ghorrock.id to objs.spell_ghorrock_teleport.id,
        )
    }
}

internal object TeletabObjs : ObjReferences() {
    val bones_to_bananas = find("poh_tablet_bonestobananas")
    val bones_to_peaches = find("poh_tablet_bonestopeaches")
    val bones = find("bones")
    val big_bones = find("big_bones")
    val banana = find("banana")
    val peach = find("peach")
    val ardougne = find("poh_tablet_ardougneteleport")
    val watchtower = find("poh_tablet_watchtowerteleport")
    val ape_atoll = find("teletab_ape")
    val kourend_castle = find("poh_tablet_kourendteleport")
    val civitas = find("poh_tablet_fortisteleport")
    val paddewwa = find("tablet_paddewa")
    val senntisten = find("tablet_senntisten")
    val kharyrll = find("tablet_kharyll")
    val lassar = find("tablet_lassar")
    val dareeyak = find("tablet_dareeyak")
    val carrallanger = find("tablet_carrallangar")
    val annakarl = find("tablet_annakarl")
    val ghorrock = find("tablet_ghorrock")
    val west_ardougne = find("teletab_westardy")
    val salve = find("teletab_salve")
    val fenk = find("teletab_fenk")
    val barrows = find("teletab_barrows")
}

public object TeletabQuestVarps : VarpReferences() {
    public val plague_city = find("elenaquest")
    public val watchtower = find("itwatchtower")
    public val monkey_madness = find("mm_main")
}

internal object TeletabSeqs : SeqReferences() {
    val smash = find("poh_smash_magic_tablet")
}
