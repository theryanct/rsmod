package org.rsmod.content.skills.herblore

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mixes that don't fit the unf + secondary model (OSRS Wiki):
 * - Super combat potion (90, 150 xp): torstol + super attack(4) + super strength(4) + super
 *   defence(4) -> super combat(4).
 * - Stamina potion (77, 25.5 xp per dose): one amylase crystal per dose of a super energy.
 * - Anti-venom (87, 30 xp per dose): five Zulrah's scales per dose of an antidote++.
 * - Anti-venom+ (94, 125 xp): torstol (or unfinished torstol) + anti-venom(4).
 * - Extended anti-venom+ (94, 20 xp per dose): one araxyte venom sac per dose of anti-venom+.
 * - [HerbloreData.doseMixes]: extended antifires, Sanfew serum's three steps, divine potions.
 * Drinking: super combat and the anti-venoms in [HerbloreData.drinks]; stamina via [Stamina].
 */
class HerbloreMixes
@Inject
constructor(
    private val xpMods: XpModifiers,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (mix in HerbloreData.doseMixes) {
            val secondary = HerbloreObjs.byName.getValue(mix.secondary)
            for ((index, from) in mix.from.withIndex()) {
                onOpHeldU(secondary, HerbloreObjs.byName.getValue(from)) { doseMix(mix, index) }
            }
        }
        for (herb in listOf(MixObjs.torstol, MixObjs.torstol_unf)) {
            for (potion in listOf(MixObjs.super_attack4, MixObjs.super_strength4, MixObjs.super_defence4)) {
                onOpHeldU(herb, potion) { superCombat(herb) }
            }
        }
        for ((index, energy) in MixObjs.super_energy.withIndex()) {
            val doses = 4 - index
            onOpHeldU(MixObjs.amylase, energy) { stamina(doses, energy, MixObjs.stamina[index]) }
        }
        onPlayerSoftTimer(StaminaTimers.tick) { Stamina.tick(player) }
        for ((index, antidote) in MixObjs.antidote_pp.withIndex()) {
            val doses = 4 - index
            onOpHeldU(MixObjs.zulrah_scales, antidote) { antiVenom(doses, antidote, MixObjs.antivenom[index]) }
        }
        for (herb in listOf(MixObjs.torstol, MixObjs.torstol_unf)) {
            onOpHeldU(herb, MixObjs.antivenom[0]) { antiVenomPlus(herb) }
        }
        for ((index, plus) in MixObjs.antivenom_plus.withIndex()) {
            val doses = 4 - index
            onOpHeldU(MixObjs.venom_sac, plus) { extendedAntiVenom(doses, plus, MixObjs.extended[index]) }
        }
    }

    private fun ProtectedAccess.doseMix(mix: HerbloreData.DoseMix, index: Int) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        val zogreDone = player.vars[HerbloreVarBits.zogre] >= ZOGRE_COMPLETE
        if (mix.zogre && player.isFeatureOn(Feature.QuestGates) && !zogreDone) {
            mes("You need to complete Zogre Flesh Eaters to make this.") // Authored (not Wiki).
            return
        }
        if (player.herbloreLvl < mix.level) {
            mes("You need a Herblore level of ${mix.level} to make ${mix.name}.")
            return
        }
        val doses = 4 - index
        val count = if (mix.perDose) doses else 1
        val secondary = HerbloreObjs.byName.getValue(mix.secondary)
        if (invTotal(inv, secondary) < count) {
            val name = objTypes[secondary].name.lowercase()
            mes("You need $count x $name to make this.") // Authored (not Wiki).
            return
        }
        invDel(inv, secondary, count)
        invDel(inv, HerbloreObjs.byName.getValue(mix.from[index]))
        invAdd(inv, HerbloreObjs.byName.getValue(mix.to[index]))
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, mix.xp[index] * xpMods.get(player, stats.herblore))
        mes("You mix the ingredients to make ${mix.name}.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.antiVenom(doses: Int, antidote: ObjType, product: ObjType) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        if (player.herbloreLvl < ANTI_VENOM_LEVEL) {
            mes("You need a Herblore level of $ANTI_VENOM_LEVEL to make an anti-venom potion.")
            return
        }
        val scales = SCALES_PER_DOSE * doses
        if (invTotal(inv, MixObjs.zulrah_scales) < scales) {
            mes("You need $scales Zulrah's scales to make this.")
            return
        }
        invDel(inv, MixObjs.zulrah_scales, scales)
        invDel(inv, antidote)
        invAdd(inv, product)
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, ANTI_VENOM_XP_PER_DOSE * doses * xpMods.get(player, stats.herblore))
        mes("You mix the scales into the antidote and make an anti-venom potion.")
        // Karamja Elite: "Create an antivenom potion whilst standing in the horse shoe mine."
        if (inHorseshoeMine(player.coords)) diaries.complete(player, DiaryTask.KaramjaAntivenom)
    }

    /** Quest Helper KaramjaElite's horse-shoe-mine zone (2731,3222 - 2736,3227). */
    private fun inHorseshoeMine(c: CoordGrid): Boolean = c.level == 0 && c.x in 2731..2736 && c.z in 3222..3227

    private fun ProtectedAccess.antiVenomPlus(herb: ObjType) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        if (player.herbloreLvl < ANTI_VENOM_PLUS_LEVEL) {
            mes("You need a Herblore level of $ANTI_VENOM_PLUS_LEVEL to make an anti-venom+ potion.")
            return
        }
        invDel(inv, herb)
        invDel(inv, MixObjs.antivenom[0])
        invAdd(inv, MixObjs.antivenom_plus[0])
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, ANTI_VENOM_PLUS_XP * xpMods.get(player, stats.herblore))
        mes("You add the torstol to the anti-venom and make an anti-venom+ potion.")
    }

    private fun ProtectedAccess.extendedAntiVenom(doses: Int, plus: ObjType, product: ObjType) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        if (player.herbloreLvl < ANTI_VENOM_PLUS_LEVEL) {
            mes("You need a Herblore level of $ANTI_VENOM_PLUS_LEVEL to make an extended anti-venom+.")
            return
        }
        if (invTotal(inv, MixObjs.venom_sac) < doses) {
            mes("You need $doses araxyte venom sacs to make this.")
            return
        }
        invDel(inv, MixObjs.venom_sac, doses)
        invDel(inv, plus)
        invAdd(inv, product)
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, EXTENDED_XP_PER_DOSE * doses * xpMods.get(player, stats.herblore))
        mes("You mix the venom sac into the anti-venom+ and make an extended anti-venom+.")
    }

    private fun ProtectedAccess.superCombat(herb: ObjType) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        if (player.herbloreLvl < SUPER_COMBAT_LEVEL) {
            mes("You need a Herblore level of $SUPER_COMBAT_LEVEL to make a super combat potion.")
            return
        }
        val parts = listOf(herb, MixObjs.super_attack4, MixObjs.super_strength4, MixObjs.super_defence4)
        if (parts.any { it !in inv }) {
            mes("You need a torstol and four-dose super attack, super strength and super defence potions.")
            return
        }
        // Wiki Recipe: the four ingredients become one super combat(4), no vials returned.
        for (part in parts) invDel(inv, part)
        invAdd(inv, MixObjs.super_combat4)
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, SUPER_COMBAT_XP * xpMods.get(player, stats.herblore))
        mes("You mix the ingredients to make a super combat potion.")
        // Varrock Elite: "Create a super combat potion in Varrock west bank." (Quest Helper
        // VarrockElite's bank zone, 3179-3191 x 3432-3448).
        val c = player.coords
        if (c.level == 0 && c.x in 3179..3191 && c.z in 3432..3448) diaries.complete(player, DiaryTask.VarrockSuperCombat)
    }

    private fun ProtectedAccess.stamina(doses: Int, energy: ObjType, product: ObjType) {
        if (!with(HerbloreQuestGate) { passesQuestGate() }) return
        if (player.herbloreLvl < STAMINA_LEVEL) {
            mes("You need a Herblore level of $STAMINA_LEVEL to make a stamina potion.")
            return
        }
        if (invTotal(inv, MixObjs.amylase) < doses) {
            mes("You need $doses amylase crystals to make this.")
            return
        }
        invDel(inv, MixObjs.amylase, doses)
        invDel(inv, energy)
        invAdd(inv, product)
        anim(HerbloreSeqs.mix)
        statAdvance(stats.herblore, STAMINA_XP_PER_DOSE * doses * xpMods.get(player, stats.herblore))
        mes("You mix the amylase into the potion.")
    }

    private companion object {
        const val SUPER_COMBAT_LEVEL = 90
        const val SUPER_COMBAT_XP = 150.0
        const val STAMINA_LEVEL = 77
        const val STAMINA_XP_PER_DOSE = 25.5
        const val ANTI_VENOM_LEVEL = 87
        const val SCALES_PER_DOSE = 5
        const val ANTI_VENOM_XP_PER_DOSE = 30.0
        const val ANTI_VENOM_PLUS_LEVEL = 94
        const val ANTI_VENOM_PLUS_XP = 125.0
        const val EXTENDED_XP_PER_DOSE = 20.0
        const val ZOGRE_COMPLETE = 14
    }
}

/**
 * Stamina effect (Wiki "Stamina potion"): 20% run energy and 70% less run drain for 2 minutes;
 * another dose resets the timer to 2 minutes (no stacking). Uses the cache varbits the client timer and PlayerRunUpdateProcessor read
 * (`stamina_active`, `stamina_duration`, counted in [UNIT_TICKS]-tick units).
 */
internal object Stamina {
    const val UNIT_TICKS = 10
    private const val UNITS_PER_DOSE = 20

    fun drink(player: Player) {
        VarPlayerIntMapSetter.set(player, varbits.stamina_duration, UNITS_PER_DOSE)
        VarPlayerIntMapSetter.set(player, varbits.stamina_active, 1)
        player.softTimer(StaminaTimers.tick, UNIT_TICKS)
    }

    fun tick(player: Player) {
        val left = player.vars[varbits.stamina_duration] - 1
        if (left <= 0) {
            VarPlayerIntMapSetter.set(player, varbits.stamina_duration, 0)
            VarPlayerIntMapSetter.set(player, varbits.stamina_active, 0)
            player.mes("<col=8f4808>Your stamina potion has expired.</col>")
            player.clearSoftTimer(StaminaTimers.tick)
            return
        }
        VarPlayerIntMapSetter.set(player, varbits.stamina_duration, left)
        if (left == 3) player.mes("<col=8f4808>Your stamina potion is about to expire.</col>")
    }
}

internal object MixObjs : ObjReferences() {
    val torstol = find("torstol")
    val torstol_unf = find("torstolvial")
    val super_attack4 = find("4dose2attack")
    val super_strength4 = find("4dose2strength")
    val super_defence4 = find("4dose2defense")
    val super_combat4 = find("4dose2combat")
    val amylase = find("amylase")
    val super_energy = (4 downTo 1).map { find("${it}dose2energy") }
    val stamina = (4 downTo 1).map { find("${it}dosestamina") }
    val zulrah_scales = find("snakeboss_scale")
    val venom_sac = find("araxyte_venom_sack")
    val antidote_pp = (4 downTo 1).map { find("antidote++$it") }
    val antivenom = (4 downTo 1).map { find("antivenom$it") }
    val antivenom_plus = (4 downTo 1).map { find("antivenom+$it") }
    val extended = (4 downTo 1).map { find("extended_antivenom+$it") }
}

internal object StaminaTimers : TimerReferences() {
    /** Custom timer (65503, skilling range). */
    val tick = find("stamina_tick")
}
