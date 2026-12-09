package org.rsmod.content.skills.magic.utility

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.poison.curePoison
import org.rsmod.api.player.poison.isPoisoned
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.skills.magic.utility.DreamMentorSpellGate.dreamMentorLocked
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar skilling spells (unbound-ifbuttons audit): Humidify, Spin Flax, Superglass Make, Tan
 * Leather, String Jewellery, Bake Pie and Cure Me. Levels, runes and cast xp come from the cache
 * spell objs ([MagicSpellRegistry] / [MagicRuneManager]). Each cast converts what it can in one go
 * (Wiki batch sizes: Spin Flax 5, Tan Leather 5); String Jewellery and Bake Pie handle one item per
 * cast, repeating while the player has items and runes.
 *
 * Simplified: Superglass Make gives one glass per sand (no 1.3x giant seaweed bonus); the Crafting /
 * Cooking xp per item is the plain skill amount.
 */
class LunarUtilityScript
@Inject
constructor(
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val diaries: org.rsmod.api.diaries.AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(LunarComponents.humidify) { humidify() }
        bind(LunarComponents.spin_flax) { spinFlax() }
        bind(LunarComponents.superglass) { superglass() }
        bind(LunarComponents.tan_leather) { tanLeather() }
        bind(LunarComponents.string_jewel) { stringJewellery() }
        bind(LunarComponents.bake_pie) { bakePie() }
        bind(LunarComponents.cure_me) { cureMe() }
    }

    private fun ScriptContext.bind(button: ComponentType, cast: suspend ProtectedAccess.() -> Unit) {
        onIfOverlayButton(button) { protectedAccess.launch(player) { cast() } }
    }

    private fun ProtectedAccess.cast(spellObj: ObjType): Boolean {
        val spell = spells.getObjSpell(spellObj) ?: return false
        if (runes.attemptCast(player, spell) is CastResult.Failure) return false
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        return true
    }

    private fun ProtectedAccess.skillXp(stat: StatType, xp: Double) {
        statAdvance(stat, xp * xpMods.get(player, stat))
    }

    /** Slots holding [from] objs, up to [max]. */
    private fun ProtectedAccess.slotsOf(from: Collection<Int>, max: Int = Int.MAX_VALUE): List<Int> =
        inv.indices.filter { inv[it]?.id in from }.take(max)

    private suspend fun ProtectedAccess.humidify() {
        if (dreamMentorLocked()) return
        val slots = slotsOf(LunarObjs.empties.keys.map { it.id })
        if (slots.isEmpty()) {
            mes("You have nothing in your inventory that this spell can humidify.")
            return
        }
        if (!cast(LunarObjs.spell_humidify)) return
        anim(LunarSeqs.cast)
        val skins = slots.count { inv[it]?.id in LunarObjs.waterskins }
        for (slot in slots) {
            val empty = LunarObjs.empties.keys.first { it.id == inv[slot]?.id }
            inv[slot] = InvObj(LunarObjs.empties.getValue(empty))
        }
        // Desert Hard: "Refill your waterskins in the Desert using Lunar magic." (outside a
        // settlement, Wiki note).
        if (skins > 0 && inOpenDesert(player.coords)) {
            diaries.complete(player, org.rsmod.api.diaries.DiaryTask.DesertHumidify)
        }
    }

    /**
     * The Kharidian Desert south of the Shantay Pass, minus its settlements (authored bounds:
     * Pollnivneach, Nardah, the Bedabin Camp, Uzer, Sophanem and Menaphos).
     */
    private fun inOpenDesert(c: org.rsmod.map.CoordGrid): Boolean {
        if (c.level != 0 || c.x !in 3136..3519 || c.z !in 2688..3115) return false
        val towns =
            listOf(
                3329..3378 to 2940..3005,
                3395..3450 to 2880..2935,
                3160..3190 to 3020..3050,
                3460..3505 to 3070..3110,
                3270..3325 to 2745..2810,
                3190..3260 to 2688..2760,
            )
        return towns.none { (xs, zs) -> c.x in xs && c.z in zs }
    }

    private suspend fun ProtectedAccess.spinFlax() {
        val slots = slotsOf(listOf(LunarObjs.flax.id), max = 5)
        if (slots.isEmpty()) {
            mes("You don't have any flax to spin.")
            return
        }
        if (!cast(LunarObjs.spell_spin_flax)) return
        anim(LunarSeqs.cast)
        for (slot in slots) inv[slot] = InvObj(LunarObjs.bow_string)
        skillXp(stats.crafting, 15.0 * slots.size)
    }

    private suspend fun ProtectedAccess.superglass() {
        val sand = slotsOf(listOf(LunarObjs.bucket_sand.id))
        val ash = slotsOf(LunarObjs.glass_ash.map { it.id })
        val made = minOf(sand.size, ash.size)
        if (made == 0) {
            mes("You need buckets of sand and seaweed or soda ash to make molten glass.")
            return
        }
        if (!cast(LunarObjs.spell_superglass)) return
        anim(LunarSeqs.cast)
        for (i in 0 until made) {
            inv[sand[i]] = InvObj(LunarObjs.molten_glass)
            inv[ash[i]] = null
        }
        skillXp(stats.crafting, 10.0 * made)
    }

    private suspend fun ProtectedAccess.tanLeather() {
        val slots = slotsOf(LunarObjs.hides.keys.map { it.id }, max = 5)
        if (slots.isEmpty()) {
            mes("You don't have any hides to tan.")
            return
        }
        if (!cast(LunarObjs.spell_tan_leather)) return
        anim(LunarSeqs.cast)
        for (slot in slots) {
            val hide = LunarObjs.hides.keys.first { it.id == inv[slot]?.id }
            inv[slot] = InvObj(LunarObjs.hides.getValue(hide))
        }
    }

    private suspend fun ProtectedAccess.stringJewellery() {
        var done = 0
        while (true) {
            val slot = slotsOf(LunarObjs.amulets.keys.map { it.id }, max = 1).firstOrNull() ?: break
            if (!cast(LunarObjs.spell_string_jewelry)) break
            anim(LunarSeqs.cast)
            val unstrung = LunarObjs.amulets.keys.first { it.id == inv[slot]?.id }
            inv[slot] = InvObj(LunarObjs.amulets.getValue(unstrung))
            skillXp(stats.crafting, 4.0)
            done++
            weakDelay(CAST_DELAY)
        }
        if (done == 0) mes("You don't have any unstrung amulets to string.")
    }

    private suspend fun ProtectedAccess.bakePie() {
        var done = 0
        while (true) {
            val slot = slotsOf(LunarObjs.pies.keys.map { it.id }, max = 1).firstOrNull() ?: break
            if (!cast(LunarObjs.spell_bake_pie)) break
            anim(LunarSeqs.cast)
            val raw = LunarObjs.pies.keys.first { it.id == inv[slot]?.id }
            inv[slot] = InvObj(LunarObjs.pies.getValue(raw))
            skillXp(stats.cooking, PIE_XP)
            done++
            weakDelay(CAST_DELAY)
        }
        if (done == 0) mes("You don't have any uncooked pies to bake.")
    }

    private suspend fun ProtectedAccess.cureMe() {
        if (!player.isPoisoned) {
            mes("You are not poisoned.")
            return
        }
        if (!cast(LunarObjs.spell_cure_me)) return
        anim(LunarSeqs.cast)
        player.curePoison()
        mes("You are no longer poisoned.")
    }

    private companion object {
        const val CAST_DELAY = 3
        /** Authored (not Wiki): a flat Cooking xp per pie (the Wiki uses each pie's own xp). */
        const val PIE_XP = 80.0
    }
}

internal object LunarComponents : ComponentReferences() {
    val humidify = find("magic_spellbook:humidify")
    val spin_flax = find("magic_spellbook:spin_flax")
    val superglass = find("magic_spellbook:superglass")
    val tan_leather = find("magic_spellbook:tan_leather")
    val string_jewel = find("magic_spellbook:string_jewel")
    val bake_pie = find("magic_spellbook:bake_pie")
    val cure_me = find("magic_spellbook:cure_me")
}

internal object LunarSeqs : SeqReferences() {
    /** The Lunar utility-spell cast (OSRS seq 4413). */
    val cast = find("lunar_human_magic_summon2")
}

internal object LunarObjs : ObjReferences() {
    private val skin0 = find("water_skin0")
    private val skin1 = find("water_skin1")
    private val skin2 = find("water_skin2")
    private val skin3 = find("water_skin3")
    private val skin4 = find("water_skin4")
    val spell_humidify = find("68_humidify")
    val spell_spin_flax = find("76_spin_flax")
    val spell_superglass = find("77_superglass")
    /** The cache really uses the leather obj (1741) as the Tan Leather spell obj. */
    val spell_tan_leather = find("leather")
    val spell_string_jewelry = find("80_string_jewelry")
    val spell_bake_pie = find("65_bake_pie")
    val spell_cure_me = find("71_cure_me")

    private val emptiesPairs =
        listOf(
            find("vial_empty") to find("vial_water"),
            find("bucket_empty") to find("bucket_water"),
            find("jug_empty") to find("jug_water"),
            find("bowl_empty") to find("bowl_water"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val empties by lazy { (emptiesPairs + waterskinFills()).toMap() }
    val waterskins: Set<Int> by lazy { waterskinFills().map { it.first.id }.toSet() }

    /** Wiki "Humidify": waterskins that aren't full are filled. Pairs, not a map: hashed keys. */
    private fun waterskinFills() = listOf(skin0, skin1, skin2, skin3).map { it to skin4 }
    val flax = find("flax")
    val bow_string = find("bow_string")
    val bucket_sand = find("bucket_sand")
    val glass_ash = listOf(find("seaweed"), find("soda_ash"), find("giant_seaweed"))
    val molten_glass = find("molten_glass")
    private val hidesPairs =
        listOf(
            find("cow_hide") to find("leather"),
            find("dragonhide_green") to find("dragon_leather"),
            find("dragonhide_blue") to find("dragon_leather_blue"),
            find("dragonhide_red") to find("dragon_leather_red"),
            find("dragonhide_black") to find("dragon_leather_black"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val hides by lazy { hidesPairs.toMap() }
    private val amuletsPairs =
        listOf(
            find("unstrung_gold_amulet") to find("strung_gold_amulet"),
            find("unstrung_sapphire_amulet") to find("strung_sapphire_amulet"),
            find("unstrung_emerald_amulet") to find("strung_emerald_amulet"),
            find("unstrung_ruby_amulet") to find("strung_ruby_amulet"),
            find("unstrung_diamond_amulet") to find("strung_diamond_amulet"),
            find("unstrung_dragonstone_amulet") to find("strung_dragonstone_amulet"),
            find("unstrung_onyx_amulet") to find("strung_onyx_amulet"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val amulets by lazy { amuletsPairs.toMap() }
    private val piePairs =
        listOf(
                "apple",
                "meat",
                "redberry",
                "mud",
                "garden",
                "fish",
                "admiral",
                "wild",
                "summer",
                "botanical",
                "mushroom",
                "dragonfruit",
            )
            .map { find("uncooked_${it}_pie") to find("${it}_pie") }

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val pies by lazy { piePairs.toMap() }
}
