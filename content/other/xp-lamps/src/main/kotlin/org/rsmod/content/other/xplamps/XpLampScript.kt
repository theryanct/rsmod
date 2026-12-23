package org.rsmod.content.other.xplamps

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * XP lamps and books: their "Rub" / "Read" op opens the real skill picker (`xpreward`, interface
 * 240). Its cs2 (`xpreward_select` / proc 3809) greys a skill out unless varp `if2` has its bit
 * (enum 81: stat -> bit 1..24) and the player's base level is at least varp `if1`; it tracks the
 * highlighted skill itself. So opening sets `if1` = the lamp's minimum level and `if2` = its
 * allowed-skill mask (Ryan: every skill showed "not available"); Confirm resumes the server's
 * pause-button wait with the picked skill.
 *
 * Lamp XP (OSRS Wiki): genie lamp 10 x the skill's level, book of knowledge 15 x level, X Marks the
 * Spot's antique lamp a flat 300. Add more lamps to [LAMPS]. The xp is rated like any other (Ryan
 * 12-09).
 */
class XpLampScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        for (lamp in LAMPS) {
            val type = lamp.obj
            val op =
                objTypes[type].iop.indexOfFirst {
                    it.equals("Rub", ignoreCase = true) || it.equals("Read", ignoreCase = true)
                } + 1
            val event =
                when (op) {
                    1 -> HeldObjEvents.Op1::class.java
                    2 -> HeldObjEvents.Op2::class.java
                    3 -> HeldObjEvents.Op3::class.java
                    4 -> HeldObjEvents.Op4::class.java
                    else -> continue
                }
            if (eventBus.isClaimed(event, type.id)) continue
            when (op) {
                1 -> onOpHeld1(type) { open(lamp) }
                2 -> onOpHeld2(type) { open(lamp) }
                3 -> onOpHeld3(type) { open(lamp) }
                else -> onOpHeld4(type) { open(lamp) }
            }
        }
    }

    /**
     * The skill buttons are client-side only (cs2 highlights the pick); Confirm sends
     * resume_pausebutton on `xpreward:universe` with sub = the skill's enum 681 key - 1 (live log:
     * Fishing, key 15, came as sub 14). So enable the pause button and wait for it.
     */
    private suspend fun ProtectedAccess.open(lamp: Lamp) {
        VarPlayerIntMapSetter.set(player, LampVarps.if1, lamp.minLevel)
        VarPlayerIntMapSetter.set(player, LampVarps.if2, lamp.mask)
        ifOpenMainModal(LampInterfaces.xpreward)
        ifSetEvents(LampComponents.universe, 0..SUB_MAX, IfEvent.PauseButton)
        val input = pauseButton()
        if (!LampComponents.universe.isType(input.component)) return
        grant(lamp, input.subcomponent + 1)
    }

    private fun ProtectedAccess.grant(lamp: Lamp, key: Int) {
        val skill = LampComponents.skills.firstOrNull { it.key == key }
        if (skill == null) {
            mes("You need to choose which skill you wish to be advanced.")
            return
        }
        val stat = skill.stat
        if (lamp.mask and (1 shl skill.key) == 0) { // enum 81 bit == enum 681 key
            mes("This skill is not available.")
            return
        }
        if (invTotal(inv, lamp.obj) == 0) return
        val level = statBase(stat)
        if (level < lamp.minLevel) {
            mes(
                "You need at least level ${lamp.minLevel} ${skill.label} to use this lamp."
            ) // Authored (not Wiki).
            return
        }
        val xp = lamp.xp(level)
        invDel(inv, lamp.obj)
        statAdvance(stat, xp) // rated like any xp (Ryan 12-09); the message keeps the stated amount
        val amount = if (xp % 1.0 == 0.0) "%,d".format(xp.toInt()) else "%,.1f".format(xp)
        mes("You gain $amount ${skill.label} experience.")
    }

    /**
     * A lamp / book: its obj, the minimum base level, the allowed skills (bits of enum 81, the mask
     * the client reads from `if2`) and xp for the chosen skill at base [level].
     */
    private class Lamp(
        val obj: ObjType,
        val minLevel: Int = 1,
        val mask: Int = ALL_SKILLS,
        val xp: (level: Int) -> Double,
    )

    private companion object {
        /** Bits 1..24 (enum 81): every skill. */
        const val ALL_SKILLS = 0x1FFFFFE
        /** Attack, Strength, Ranged, Magic, Defence, Hitpoints (enum 81 bits 1-6). */
        const val COMBAT_SKILLS = 0x7E
        /** Combat skills plus Prayer (enum 81 bits 1-7). */
        const val COMBAT_PRAYER = 0xFE
        /** Highest pause-button sub the picker sends (24 skills, keys 1..24). */
        const val SUB_MAX = 24

        val LAMPS =
            listOf(
                Lamp(LampObjs.genie_lamp) { level -> 10.0 * level },
                Lamp(LampObjs.book_of_knowledge) { level -> 15.0 * level },
                Lamp(LampObjs.cluequest_lamp) { 300.0 },
                // Mudfoot's Big Adventure: 500 XP each (OSRS limits it to combat skills).
                Lamp(LampObjs.mba_lamp, mask = COMBAT_SKILLS) { 500.0 },
                // The Ides of Milk (Gillie Groats): 1,000 XP (OSRS limits it to combat skills).
                Lamp(LampObjs.cowboss_lamp, mask = COMBAT_SKILLS) { 1_000.0 },
                // Client of Kourend (two from Veos): 500 XP each in any skill.
                Lamp(LampObjs.veos_lamp) { 500.0 },
                // One Small Favour (two from Yanni): 10,000 XP in a skill of level 30 or more.
                Lamp(LampObjs.osf_lamp, minLevel = 30) { 10_000.0 },
                // In Search of Knowledge (Logosia): 10,000 XP in a skill of level 40 or more.
                Lamp(LampObjs.isok_lamp, minLevel = 40) { 10_000.0 },
                // Recipe for Disaster's finale: 20,000 XP in a skill of level 50 or more.
                Lamp(LampObjs.hundred_rewardlamp, minLevel = 50) { 20_000.0 },
                // Desert Treasure II (three): 100,000 XP in a combat skill or Prayer of level 60+.
                Lamp(LampObjs.dt2_lamp, minLevel = 60, mask = COMBAT_PRAYER) { 100_000.0 },
                // Antique lamp (A Tail of Two Cats), also Fairytale II's: 2,500 XP, skill 30+.
                Lamp(LampObjs.twocats_lamp, minLevel = 30) { 2_500.0 },
                // Antique lamp (easy): every Achievement Diary's easy reward, 2,500 XP, skill 30+.
                Lamp(LampObjs.diary_easy_lamp, minLevel = 30) { 2_500.0 },
                // Antique lamp (medium): every diary's medium reward, 7,500 XP, skill 40+.
                Lamp(LampObjs.diary_med_lamp, minLevel = 40) { 7_500.0 },
                // Antique lamp (hard): every diary's hard reward, 15,000 XP, skill 50+.
                Lamp(LampObjs.diary_hard_lamp, minLevel = 50) { 15_000.0 },
                // Karamja Easy's own lamp (Wiki "Karamja Diary"): 1,000 XP in any skill.
                Lamp(LampObjs.atjun_easy_lamp) { 1_000.0 },
                // Karamja Medium's own lamp (Wiki "Karamja Diary"): 5,000 XP in a skill of level
                // 30+.
                Lamp(LampObjs.atjun_med_lamp, minLevel = 30) { 5_000.0 },
                // Karamja Hard's own lamp (Wiki "Karamja Diary"): 10,000 XP in a skill of level
                // 40+.
                Lamp(LampObjs.atjun_hard_lamp, minLevel = 40) { 10_000.0 },
                // Antique lamp (elite): every diary's elite reward, 50,000 XP, skill 70+ (Wiki).
                Lamp(LampObjs.diary_elite_lamp, minLevel = 70) { 50_000.0 },
                // Antique lamp (Varrock Museum): Historian Minas's for telling him about Shield of
                // Arrav, Merlin's Crystal or Making History, 1,000 XP in a skill of level 20+.
                Lamp(LampObjs.vm_reward_arrav, minLevel = 20) { 1_000.0 },
                Lamp(LampObjs.vm_reward_merlin, minLevel = 20) { 1_000.0 },
                Lamp(LampObjs.vm_reward_history, minLevel = 20) { 1_000.0 },
                // Antique lamp (Varrock Museum) from the cleaning area's storage crate (2/195):
                // 500 XP in a skill of level 10+ (Wiki Antique lamp (Varrock Museum)).
                Lamp(LampObjs.vm_reward_digsite, minLevel = 10) { 500.0 },
                // Quest rewards added 3 Nov 2026 (Wiki "Quest Month Kick Off, TFA Tweaks & More"):
                // Romeo & Juliet, Shield of Arrav, Ernest the Chicken: 500 XP in any skill.
                Lamp(LampObjs.randj_lamp) { 500.0 },
                Lamp(LampObjs.soa_lamp) { 500.0 },
                Lamp(LampObjs.ernest_chicken_lamp) { 500.0 },
                // Demon Slayer, Black Knights' Fortress (two each): 1,000 XP in any combat skill,
                // including Prayer.
                Lamp(LampObjs.demon_slayer_lamp, mask = COMBAT_PRAYER) { 1_000.0 },
                Lamp(LampObjs.bkf_lamp, mask = COMBAT_PRAYER) { 1_000.0 },
            )
    }
}

internal object LampInterfaces : InterfaceReferences() {
    val xpreward = find("xpreward")
}

internal object LampComponents : ComponentReferences() {
    /** Confirm resumes a pause button on the root layer (sub = skill key - 1). */
    val universe = find("xpreward:universe")

    /** Each skill button, its stat and its enum 681 key (the value cs2 reads from `if1`). */
    val skills =
        listOf(
            LampSkill(find("xpreward:attack"), stats.attack, 1, "Attack"),
            LampSkill(find("xpreward:strength"), stats.strength, 2, "Strength"),
            LampSkill(find("xpreward:ranged"), stats.ranged, 3, "Ranged"),
            LampSkill(find("xpreward:magic"), stats.magic, 4, "Magic"),
            LampSkill(find("xpreward:defence"), stats.defence, 5, "Defence"),
            LampSkill(find("xpreward:hitpoints"), stats.hitpoints, 6, "Hitpoints"),
            LampSkill(find("xpreward:prayer"), stats.prayer, 7, "Prayer"),
            LampSkill(find("xpreward:agility"), stats.agility, 8, "Agility"),
            LampSkill(find("xpreward:herblore"), stats.herblore, 9, "Herblore"),
            LampSkill(find("xpreward:thieving"), stats.thieving, 10, "Thieving"),
            LampSkill(find("xpreward:crafting"), stats.crafting, 11, "Crafting"),
            LampSkill(find("xpreward:runecraft"), stats.runecrafting, 12, "Runecraft"),
            LampSkill(find("xpreward:slayer"), stats.slayer, 20, "Slayer"),
            LampSkill(find("xpreward:farming"), stats.farming, 21, "Farming"),
            LampSkill(find("xpreward:mining"), stats.mining, 13, "Mining"),
            LampSkill(find("xpreward:smithing"), stats.smithing, 14, "Smithing"),
            LampSkill(find("xpreward:fishing"), stats.fishing, 15, "Fishing"),
            LampSkill(find("xpreward:cooking"), stats.cooking, 16, "Cooking"),
            LampSkill(find("xpreward:firemaking"), stats.firemaking, 17, "Firemaking"),
            LampSkill(find("xpreward:woodcutting"), stats.woodcutting, 18, "Woodcutting"),
            LampSkill(find("xpreward:fletching"), stats.fletching, 19, "Fletching"),
            LampSkill(find("xpreward:construction"), stats.construction, 22, "Construction"),
            LampSkill(find("xpreward:hunter"), stats.hunter, 23, "Hunter"),
        )
}

internal class LampSkill(
    val button: ComponentType,
    val stat: StatType,
    val key: Int,
    val label: String,
)

internal object LampObjs : ObjReferences() {
    val genie_lamp = find("macro_genilamp")
    val book_of_knowledge = find("pattern_reward")
    val cluequest_lamp = find("cluequest_lamp")
    val mba_lamp = find("mba_lamp")
    val cowboss_lamp = find("cowboss_reward_lamp")
    val veos_lamp = find("veos_lamp")
    val osf_lamp = find("thosf_reward_lamp")
    val isok_lamp = find("hosdun_miniquest_reward")
    val hundred_rewardlamp = find("hundred_rewardlamp")
    val dt2_lamp = find("dt2_reward_lamp")
    val twocats_lamp = find("twocats_rewardlamp")
    val diary_easy_lamp = find("diary_easy_lamp")
    val diary_med_lamp = find("diary_med_lamp")
    val diary_hard_lamp = find("diary_hard_lamp")
    val atjun_easy_lamp = find("atjun_easy_lamp")
    val atjun_med_lamp = find("atjun_med_lamp")
    val atjun_hard_lamp = find("atjun_hard_lamp")
    val diary_elite_lamp = find("diary_elite_lamp")
    val vm_reward_arrav = find("vm_reward_arrav")
    val vm_reward_merlin = find("vm_reward_merlin")
    val vm_reward_history = find("vm_reward_history")
    val vm_reward_digsite = find("vm_reward_digsite")
    val randj_lamp = find("randj_lamp")
    val soa_lamp = find("soa_lamp")
    val ernest_chicken_lamp = find("ernest_chicken_lamp")
    val demon_slayer_lamp = find("demon_slayer_lamp")
    val bkf_lamp = find("bkf_lamp")
}

internal object LampVarps : VarpReferences() {
    /**
     * Generic interface varps: `xpreward` reads the minimum level from if1, the skill mask from
     * if2.
     */
    val if1 = find("if1")
    val if2 = find("if2")
}
