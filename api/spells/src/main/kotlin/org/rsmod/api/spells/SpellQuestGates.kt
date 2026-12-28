package org.rsmod.api.spells

import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player

/**
 * The one table of teleport spells a quest unlocks (Ryan 12-08: quest unlocks stay locked, no early
 * access), keyed by the spell's obj. Casting the spell (magic utility's TeleportQuestGate), breaking
 * its Arceuus tablet and adding it to or teleporting with the house portal nexus all ask this table
 * (rsmod-backlog#1035). Wiki "Portal nexus": "Directing a portal requires the same Magic level and
 * quest requirements (if any) as casting the teleport spell." Behind [Feature.QuestGates], as the
 * equip and transport gates are.
 *
 * Not here: Harmony Island Teleport (The Great Brain Robbery isn't built; held for Ryan), Teleport
 * to Boat (no such spell is cast here).
 */
public object SpellQuestGates {
    public class Gate(public val quest: String, public val progress: (Player) -> Int, public val complete: Int)

    /** The gate for [spellObj], whether or not the player has done it; null for an ungated spell. */
    public fun gate(spellObj: Int): Gate? = gates[spellObj]

    /** The quest [player] still needs for [spellObj], or null (also while quest gates are off). */
    public fun missingQuest(player: Player, spellObj: Int): String? {
        if (!player.isFeatureOn(Feature.QuestGates)) return null
        val gate = gates[spellObj] ?: return null
        return if (gate.progress(player) >= gate.complete) null else gate.quest
    }

    private val gates: Map<Int, Gate> by lazy {
        val v = SpellQuestVarps
        val b = SpellQuestVarBits
        val priestInPeril = Gate("Priest in Peril", { it.vars[v.priest_in_peril] }, PRIEST_IN_PERIL_COMPLETE)
        val desertTreasure = Gate("Desert Treasure I", { it.vars[b.desert_treasure] }, DESERT_TREASURE_COMPLETE)
        val lunarDiplomacy = Gate("Lunar Diplomacy", { it.vars[b.lunar_diplomacy] }, LUNAR_DIPLOMACY_COMPLETE)
        buildMap {
            // The values the spellbook itself checks (cache proc telenexus_passed_reqs): Eadgar's
            // Ruse complete 110; Ardougne and Watchtower once their scrolls are read (30, 14), one
            // past each quest's complete state, as OSRS teaches those spells by the scroll.
            put(objs.spell_trollheim_teleport.id, Gate("Eadgar's Ruse", { it.vars[v.eadgars_ruse] }, 110))
            put(objs.spell_ardougne_teleport.id, Gate("Plague City", { it.vars[v.plague_city] }, 30))
            put(objs.spell_watchtower_teleport.id, Gate("Watchtower", { it.vars[v.watchtower] }, 14))
            // Wiki: "Completion of Client of Kourend is required to cast the spell."
            put(
                objs.spell_kourendcastle_teleport.id,
                Gate("Client of Kourend", { it.vars[b.client_of_kourend] }, CLIENT_OF_KOUREND_COMPLETE),
            )
            // Wiki: the standard-book Ape Atoll Teleport is Recipe for Disaster's (Freeing King
            // Awowogei), not Monkey Madness I's. Freeing him sets hundred_ilm_quest (RfdAwowogei).
            put(
                objs.spell_apeatoll_teleport.id,
                Gate("Recipe for Disaster (Freeing King Awowogei)", { it.vars[b.rfd_awowogei] }, RFD_AWOWOGEI_COMPLETE),
            )
            // Wiki: "This spell can only be cast after completion of Twilight's Promise."
            put(
                objs.spell_civitas_fortis_teleport.id,
                Gate("Twilight's Promise", { it.vars[b.twilights_promise] }, TWILIGHTS_PROMISE_COMPLETE),
            )
            // Arceuus. Wiki "West Ardougne Teleport": "Completion of Biohazard is also required to
            // cast the spell."
            put(objs.spell_westardougne_teleport.id, Gate("Biohazard", { it.vars[v.biohazard] }, BIOHAZARD_COMPLETE))
            // Wiki (Salve Graveyard, Fenkenstrain's Castle, Barrows Teleport): "Completion of the
            // quest Priest in Peril and receiving Drezel's warning is required". Drezel's warning
            // isn't its own state here, so the quest's completion is what's checked.
            put(objs.spell_salvegrave_teleport.id, priestInPeril)
            put(objs.spell_fenkenstrainscastle_teleport.id, priestInPeril)
            put(objs.spell_barrows_teleport.id, priestInPeril)
            // Wiki "Ape Atoll Teleport (Arceuus)": "Completion of the Monkey Madness I quest is
            // required to cast this spell."
            put(
                objs.spell_arceuusapeatoll_teleport.id,
                Gate("Monkey Madness I", { it.vars[v.monkey_madness] }, MONKEY_MADNESS_COMPLETE),
            )
            // Wiki "Portal nexus" quest column: Arceuus Library Teleport, X Marks the Spot.
            put(
                objs.spell_arceuuslibrary_teleport.id,
                Gate("X Marks the Spot", { it.vars[b.x_marks_the_spot] }, X_MARKS_THE_SPOT_COMPLETE),
            )
            // Wiki "Portal nexus" quest column: the eight Ancient teleports, Desert Treasure I. Casting
            // already needs the Ancient book (its altars check the quest); the nexus needs no book,
            // so the spells carry the quest here too.
            for (spell in listOf(
                objs.spell_paddewwa_teleport, objs.spell_senntisten_teleport, objs.spell_kharyllyl_teleport,
                objs.spell_lassar_teleport, objs.spell_dareeyak_teleport, objs.spell_carrallagar_teleport,
                objs.spell_annakarl_teleport, objs.spell_ghorrock_teleport,
            )) put(spell.id, desertTreasure)
            // Wiki "Portal nexus" quest column: the Lunar teleports, Lunar Diplomacy (also the Lunar
            // book's own unlock, Ryan 12-08); their group forms need the same book. The Wiki's notes
            // let a few into the nexus partway through the quest; completion is checked here.
            for (spell in listOf(
                objs.spell_moonclan_teleport, objs.spell_moonclan_telegroup, objs.spell_zmi_teleport,
                objs.spell_waterbirth_teleport, objs.spell_waterbirth_telegroup, objs.spell_barboutpost_teleport,
                objs.spell_barboutpost_telegroup, objs.spell_portkhazard_teleport, objs.spell_portkhazard_telegroup,
                objs.spell_fishguild_teleport, objs.spell_fishguard_telegroup, objs.spell_catherby_teleport,
                objs.spell_catherby_telegroup, objs.spell_lunarghorrock_teleport, objs.spell_lunarghorrock_telegroup,
            )) put(spell.id, lunarDiplomacy)
        }
    }

    /** Twilight's Promise: cache varbit `vmq2` end state 50 (quest_end_states.tsv). */
    public const val TWILIGHTS_PROMISE_COMPLETE: Int = 50

    /** Biohazard: cache varp `biohazard` end state 16 (content/quests Biohazard.COMPLETE). */
    public const val BIOHAZARD_COMPLETE: Int = 16

    /** Priest in Peril on varp `priestperil` (content/quests PriestInPeril.COMPLETE). */
    public const val PRIEST_IN_PERIL_COMPLETE: Int = 60

    /** Monkey Madness I on varp `mm_main` (content/quests MonkeyMadnessI.COMPLETE). */
    public const val MONKEY_MADNESS_COMPLETE: Int = 9

    /** "Saved Awowogei" (cache proc telenexus_passed_reqs; content/quests MONKEY_FREED). */
    public const val RFD_AWOWOGEI_COMPLETE: Int = 50

    /** `veos_progress` at Client of Kourend's completion (content/quests ClientOfKourend.COMPLETE). */
    public const val CLIENT_OF_KOUREND_COMPLETE: Int = 7

    /** X Marks the Spot on varbit `cluequest` (content/quests XMarksTheSpot, complete = 8). */
    public const val X_MARKS_THE_SPOT_COMPLETE: Int = 8

    /** Desert Treasure I on varbit `deserttreasure` (content/quests DesertTreasure.COMPLETE). */
    public const val DESERT_TREASURE_COMPLETE: Int = 15

    /** Lunar Diplomacy on varbit `lunar_quest_main` (cache end state 190, as SpellbookBrowseScript). */
    public const val LUNAR_DIPLOMACY_COMPLETE: Int = 190
}

public object SpellQuestVarBits : VarBitReferences() {
    public val rfd_awowogei = find("hundred_ilm_quest")
    public val client_of_kourend = find("veos_progress")
    public val twilights_promise = find("vmq2")
    public val x_marks_the_spot = find("cluequest")
    public val desert_treasure = find("deserttreasure")
    public val lunar_diplomacy = find("lunar_quest_main")
}

public object SpellQuestVarps : VarpReferences() {
    public val eadgars_ruse = find("eadgar_quest")
    public val plague_city = find("elenaquest")
    public val watchtower = find("itwatchtower")
    public val monkey_madness = find("mm_main")
    public val biohazard = find("biohazard")
    public val priest_in_peril = find("priestperil")
}
