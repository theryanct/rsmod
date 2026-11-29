package org.rsmod.content.skills.cooking.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.cookingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.cooking.configs.Brew
import org.rsmod.content.skills.cooking.configs.BrewingData
import org.rsmod.content.skills.cooking.configs.BrewingLocs
import org.rsmod.content.skills.cooking.configs.BrewingNpcs
import org.rsmod.content.skills.cooking.configs.BrewingObjs
import org.rsmod.content.skills.cooking.configs.BrewingVarBits
import org.rsmod.content.skills.cooking.configs.BrewingVarps
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Brewing (OSRS Wiki "Brewing", "Fermenting vat"), part of Cooking, at the four breweries
 * (Keldagrim, Port Phasmatys, Aldarin, Burgh de Rott). Each vat, valve and barrel is per player:
 * the cache vat/barrel varbits (`brewing_vat_varbit_N` / `brewing_barrel_varbit_N`) pick the
 * multiloc child, and a saved server varp per vat ([BrewingVarps]) holds the counts and the start
 * minute.
 *
 * - Ales: 2 buckets of water, 2 barley malt, optionally the stuff, the main ingredient (the
 *   level is checked here), then ale yeast (pot back, Wiki xp). Cider: 4 apple mush, then yeast.
 * - Fermentation takes 3 GMT-aligned farming cycles of 640 minutes (also while logged out). The
 *   outcome is rolled with the yeast: 16/128 bad, 6/128 mature (82/128 with the stuff), else normal.
 * - Turn the valve: a finished brew drains into an empty barrel (8 pints); an unfinished one is
 *   lost. Beer glasses take a pint, calquat kegs 4; bad ale/cider is drained from the barrel.
 * - Kelda stout (Forgettable Tale...): 1 Kelda hops after the malt, Keldagrim's vat only, gated by
 *   [BrewingHooks.keldaAllowed]; 15-20 minutes; one pint.
 * - Blandebir (Keldagrim) explains brewing and fills a pot with ale yeast for 25 coins.
 *
 * Not yet: Metarialus/Lucrezia/Vasile (other yeast sellers), the brews' drink effects.
 */
class Brewing
@Inject
constructor(
    private val xpMods: XpModifiers,
    private val random: GameRandom,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (vat in BrewingLocs.vats.indices) {
            val loc = BrewingLocs.vats[vat]
            onOpLocU(loc, BrewingObjs.bucket_water) { addWater(vat) }
            onOpLocU(loc, BrewingObjs.barley_malt) { addMalt(vat) }
            onOpLocU(loc, BrewingObjs.the_stuff) { addStuff(vat) }
            onOpLocU(loc, BrewingObjs.ale_yeast) { addYeast(vat) }
            onOpLocU(loc, BrewingObjs.kelda_hops) { addKeldaHops(vat) }
            val ingredients = BrewingData.brews.groupBy { it.ingredient }
            for ((name, brews) in ingredients) {
                onOpLocU(loc, BrewingObjs.byName.getValue(name)) { addIngredient(vat, brews.single()) }
            }
            onOpLoc1(BrewingLocs.valves[vat]) { turnValve(vat) }
            val barrel = BrewingLocs.barrels[vat]
            onOpLoc1(barrel) { checkBarrel(vat) }
            onOpLocU(barrel, BrewingObjs.beer_glass) { fill(vat, keg = false) }
            onOpLocU(barrel, BrewingObjs.calquat_keg) { fill(vat, keg = true) }
        }
        if (!eventBus.isClaimed(NpcEvents.Op1::class.java, BrewingNpcs.blandebir.id)) {
            onOpNpc1(BrewingNpcs.blandebir) { talkBlandebir(it.npc) }
        }
        onPlayerLogin { for (vat in BrewingLocs.vats.indices) BrewingVats.update(player, vat) }
    }

    /* Filling the vat */

    private fun ProtectedAccess.vat(vat: Int): Int = BrewingVats.update(player, vat).let { player.vars[BrewingVarBits.vats[vat]] }

    private fun ProtectedAccess.data(vat: Int): Int = player.vars[BrewingVarps.vats[vat]]

    private fun ProtectedAccess.setVat(vat: Int, value: Int, data: Int) {
        VarPlayerIntMapSetter.set(player, BrewingVarBits.vats[vat], value)
        VarPlayerIntMapSetter.set(player, BrewingVarps.vats[vat], data)
    }

    private fun ProtectedAccess.addWater(vat: Int) {
        val value = vat(vat)
        val data = data(vat)
        val water = data and WATER_MASK
        if (value != BrewingData.VAT_EMPTY || water >= 2 || mush(data) > 0) {
            mes("The vat is already full of water.") // authored
            return
        }
        invReplace(inv, BrewingObjs.bucket_water, 1, BrewingObjs.bucket)
        val next = water + 1
        setVat(vat, if (next >= 2) BrewingData.VAT_WATER else BrewingData.VAT_EMPTY, (data and WATER_MASK.inv()) or next)
        mes(if (next >= 2) "You add the water to the vat. It is now full of water." else "You add the water to the vat.") // authored
    }

    private fun ProtectedAccess.addMalt(vat: Int) {
        val value = vat(vat)
        val data = data(vat)
        if (value != BrewingData.VAT_WATER || mush(data) > 0) {
            mes(if (value == BrewingData.VAT_EMPTY) "You should fill the vat with water first." else "There's no room for any more barley malt.") // authored
            return
        }
        invDel(inv, BrewingObjs.barley_malt, 1)
        val malt = malt(data) + 1
        val next = (data and (MALT_MASK shl MALT_SHIFT).inv()) or (malt shl MALT_SHIFT)
        setVat(vat, if (malt >= 2) BrewingData.VAT_BARLEY else BrewingData.VAT_WATER, next)
        mes("You add the barley malt to the vat.") // authored
    }

    private fun ProtectedAccess.addStuff(vat: Int) {
        val value = vat(vat)
        val data = data(vat)
        if (value != BrewingData.VAT_BARLEY || ingredientCount(data) > 0 || data and STUFF_BIT != 0) {
            mes("You can only add the stuff right after the barley malt.") // authored
            return
        }
        invDel(inv, BrewingObjs.the_stuff, 1)
        setVat(vat, value, data or STUFF_BIT)
        mes("You add the stuff to the vat.") // authored
    }

    private fun ProtectedAccess.addIngredient(vat: Int, brew: Brew) {
        val value = vat(vat)
        val data = data(vat)
        val name = brew.ingredientName()
        if (brew.cider) {
            val started = mush(data) > 0 && value == BrewingData.VAT_WATER
            if (!started && (value != BrewingData.VAT_EMPTY || data and WATER_MASK != 0)) {
                mes("The vat needs to be empty to make cider.") // authored
                return
            }
        } else if (value != BrewingData.VAT_BARLEY) {
            mes("You need to add water and barley malt to the vat first.") // authored
            return
        }
        if (player.cookingLvl < brew.level) {
            mes("You need a Cooking level of ${brew.level} to brew ${brew.name}.") // authored
            return
        }
        val have = if (brew.cider) mush(data) else ingredientCount(data)
        if (have > 0 && (data ushr BREW_SHIFT and BREW_MASK) != brew.index) {
            mes("You've already started a different brew in this vat.") // authored
            return
        }
        if (brew.cider) invReplace(inv, BrewingObjs.byName.getValue(brew.ingredient), 1, BrewingObjs.bucket)
        else invDel(inv, BrewingObjs.byName.getValue(brew.ingredient), 1)
        val count = have + 1
        val base = data and ((INGREDIENT_MASK shl INGREDIENT_SHIFT) or (BREW_MASK shl BREW_SHIFT) or WATER_MASK).inv()
        val packed =
            if (brew.cider) base or count or (brew.index shl BREW_SHIFT)
            else (base or (data and WATER_MASK)) or (count shl INGREDIENT_SHIFT) or (brew.index shl BREW_SHIFT)
        val done = count >= brew.count
        val shown =
            when {
                done -> BrewingData.vatHops(brew)
                brew.cider -> BrewingData.VAT_WATER
                else -> value
            }
        setVat(vat, shown, packed)
        mes("You add the $name to the vat.") // authored
    }

    private suspend fun ProtectedAccess.addKeldaHops(vat: Int) {
        val value = vat(vat)
        if (vat != KELDAGRIM) {
            mesbox("These special hops need to be brewed in the Keldagrim brewery. Oh well...")
            return
        }
        if (!BrewingHooks.keldaAllowed(player)) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.cookingLvl < BrewingData.KELDA_LEVEL) {
            mes("You need a Cooking level of ${BrewingData.KELDA_LEVEL} to brew Kelda Stout.") // authored
            return
        }
        val data = data(vat)
        if (value != BrewingData.VAT_BARLEY || ingredientCount(data) > 0) {
            mesbox("This isn't the right time to be adding Kelda hops.")
            return
        }
        invDel(inv, BrewingObjs.kelda_hops, 1)
        setVat(vat, BrewingData.VAT_KELDA_HOPS, data and STUFF_BIT.inv())
        mesbox("You add some Kelda hops to the vat.")
    }

    private fun ProtectedAccess.addYeast(vat: Int) {
        val value = vat(vat)
        val data = data(vat)
        val brew = BrewingData.brews.firstOrNull { BrewingData.vatHops(it) == value }
        val kelda = value == BrewingData.VAT_KELDA_HOPS
        if (brew == null && !kelda) {
            mes("You should add the other ingredients before the ale yeast.") // authored
            return
        }
        invReplace(inv, BrewingObjs.ale_yeast, 1, BrewingObjs.pot_empty)
        val now = BrewingVats.nowMinutes()
        if (kelda) {
            setVat(vat, BrewingData.VAT_KELDA_BREWING_1, now)
            statAdvance(stats.cooking, BrewingData.KELDA_XP * xpMods.get(player, stats.cooking))
            mes("You add the ale yeast to the vat. The Kelda stout begins to ferment.") // authored
            BrewingHooks.onKeldaFermenting(player)
            return
        }
        checkNotNull(brew)
        val roll = random.of(128)
        val stuff = data and STUFF_BIT != 0 && !brew.cider
        val outcome =
            when {
                roll < BrewingData.BAD_ROLL -> OUTCOME_BAD
                roll < BrewingData.BAD_ROLL + (if (stuff) BrewingData.MATURE_ROLL_STUFF else BrewingData.MATURE_ROLL) -> OUTCOME_MATURE
                else -> OUTCOME_NORMAL
            }
        setVat(vat, value + 1, now or (outcome shl OUTCOME_SHIFT))
        statAdvance(stats.cooking, brew.xp * xpMods.get(player, stats.cooking))
        mes("You add the ale yeast to the vat. The mixture begins to ferment.") // authored
    }

    /* Valve and barrel */

    private suspend fun ProtectedAccess.turnValve(vat: Int) {
        val value = vat(vat)
        val barrelVar = BrewingVarBits.barrels[vat]
        val finished = BrewingVats.finishedBarrel(value)
        if (value == BrewingData.VAT_EMPTY) {
            mes("The vat is empty.") // authored
            return
        }
        if (finished == null) {
            setVat(vat, BrewingData.VAT_EMPTY, 0)
            mes("You turn the valve and drain the unfinished mixture out of the vat.") // authored
            return
        }
        if (player.vars[barrelVar] != BrewingData.BARREL_EMPTY) {
            mes("The barrel needs to be empty before you can drain the vat into it.") // authored
            return
        }
        setVat(vat, BrewingData.VAT_EMPTY, 0)
        VarPlayerIntMapSetter.set(player, barrelVar, finished)
        if (finished == BrewingData.BARREL_KELDA_STOUT) {
            mesbox("You turn the valve.")
            mesbox("The barrel now contains 1 pint of Kelda Stout.")
            return
        }
        mes("You turn the valve and the brew drains into the barrel.") // authored
    }

    private suspend fun ProtectedAccess.checkBarrel(vat: Int) {
        val barrelVar = BrewingVarBits.barrels[vat]
        val value = player.vars[barrelVar]
        when {
            value == BrewingData.BARREL_KELDA_STOUT -> mesbox("There is 1 pint of Kelda Stout in the barrel.")
            value == BrewingData.BARREL_BAD_ALE ||
                value == BrewingData.BARREL_BAD_CIDER ||
                value == BrewingData.BARREL_UNFINISHED -> {
                VarPlayerIntMapSetter.set(player, barrelVar, BrewingData.BARREL_EMPTY)
                mes("You drain the barrel.") // authored
            }
            else -> {
                val (brew, mature, pints) = BrewingVats.barrelContents(value) ?: return
                val name = if (mature) "Mature ${brew.name}" else brew.name
                val s = if (pints == 1) "is 1 pint" else "are $pints pints"
                mes("There $s of $name in the barrel.") // authored
            }
        }
    }

    private suspend fun ProtectedAccess.fill(vat: Int, keg: Boolean) {
        val barrelVar = BrewingVarBits.barrels[vat]
        val value = player.vars[barrelVar]
        if (value == BrewingData.BARREL_KELDA_STOUT) {
            if (keg) {
                mes("There isn't enough Kelda Stout to fill a keg.") // authored
                return
            }
            invReplace(inv, BrewingObjs.beer_glass, 1, BrewingObjs.kelda_stout)
            VarPlayerIntMapSetter.set(player, barrelVar, BrewingData.BARREL_EMPTY)
            mesbox("You pour a glass of Kelda Stout.")
            mesbox("The barrel is now empty.")
            BrewingHooks.onKeldaPoured(player)
            return
        }
        val (brew, mature, pints) =
            BrewingVats.barrelContents(value)
                ?: run {
                    mes("The barrel is empty.") // authored
                    return
                }
        val take = if (keg) 4 else 1
        if (pints < take) {
            mes("There isn't enough left in the barrel to fill a keg.") // authored
            return
        }
        val product =
            BrewingObjs.byName.getValue(
                when {
                    keg && mature -> brew.matureKeg
                    keg -> brew.keg
                    mature -> brew.matureGlass
                    else -> brew.glass
                }
            )
        invReplace(inv, if (keg) BrewingObjs.calquat_keg else BrewingObjs.beer_glass, 1, product)
        val left = pints - take
        val base = if (mature) BrewingData.BARREL_MATURE else BrewingData.BARREL_NORMAL
        VarPlayerIntMapSetter.set(
            player,
            barrelVar,
            if (left <= 0) BrewingData.BARREL_EMPTY else base + BrewingData.PINTS * brew.index + left - 1,
        )
        mes(if (keg) "You fill the keg from the barrel." else "You fill the glass from the barrel.") // authored
        if (left <= 0) mes("The barrel is now empty.")
    }

    /* Blandebir (OSRS Wiki Transcript:Blandebir) */

    private suspend fun ProtectedAccess.talkBlandebir(npc: Npc) {
        val hasPot = { invTotal(inv, BrewingObjs.pot_empty) > 0 }
        val hasCoins = { invTotal(inv, BrewingObjs.coins) >= BrewingData.YEAST_PRICE }
        val buyYeast = {
            val ok = hasPot() && hasCoins()
            if (ok) {
                invDel(inv, BrewingObjs.coins, BrewingData.YEAST_PRICE)
                invReplace(inv, BrewingObjs.pot_empty, 1, BrewingObjs.ale_yeast)
            }
            ok
        }
        startDialogue(npc) {
            chatPlayer(neutral, "Hello, I wonder if you could help me on this whole brewing thing...")
            chatNpc(neutral, "I might be able to - what do you need to know?")
            while (true) {
                val pick =
                    choice5(
                        "How do I brew ales?", 1,
                        "How do I brew cider?", 2,
                        "What do I do once my ale has matured?", 3,
                        "Do you have any spare ale yeast?", 4,
                        "That's all I need to know, thanks.", 5,
                    )
                when (pick) {
                    1 -> {
                        chatPlayer(neutral, "How do I brew ales?")
                        chatNpc(neutral, "Well first off you need to fill the vat with water - two bucketfuls should do the trick. Then you'll need to put in two handfuls of barley malt - that's roasted barley by the way.")
                        chatNpc(neutral, "After that you'll be putting your main ingredient in - this will decide which ale it is you're brewing. There should be some good guides around with recipes in.")
                        chatNpc(neutral, "Lastly you pour a pot full of ale yeast in, which'll start it off fermenting. Then all you have to do is wait for the good stuff.")
                    }
                    2 -> {
                        chatPlayer(neutral, "How do I brew cider?")
                        chatNpc(neutral, "First you'll need some apples. You'll need to crush them using this cider-press - four apples should make a full bucket of apple-mush. Take four buckets of mush and fill up the vat.")
                        chatNpc(neutral, "After that you pour a pot full of ale yeast in, which'll start it off fermenting. Then all you have to do is wait for the good stuff.")
                    }
                    3 -> {
                        chatPlayer(neutral, "What do I do once my ale has matured?")
                        chatNpc(neutral, "Well, once you've got a full vat of the good stuff, just turn the valve and your barrel will fill up with eight pints of whatever your chosen tipple is. Mind it's an empty barrel, though.")
                    }
                    4 -> {
                        chatPlayer(neutral, "Do you have any spare ale yeast?")
                        chatNpc(neutral, "Well, as a matter of fact I do, although I wouldn't describe it as spare. This ale yeast I've got is the best money can buy, but if you've got a pot I'll fill it for you for 25GP - very cheap as it happens.")
                        val pot = hasPot()
                        val coins = hasCoins()
                        when {
                            !pot && !coins -> chatPlayer(neutral, "I don't have an empty pot, or enough money I'm afraid.")
                            !pot -> chatPlayer(neutral, "I don't have an empty pot I'm afraid.")
                            !coins -> chatPlayer(neutral, "I don't have enough money I'm afraid.")
                            else -> {
                                val buy =
                                    choice2(
                                        "That's a good deal - please fill my pot with ale yeast for 25GP.", true,
                                        "No, that's too much I'm afraid.", false,
                                    )
                                if (buy) {
                                    chatPlayer(neutral, "That's a good deal - please fill my pot with ale yeast for 25GP.")
                                    if (buyYeast()) {
                                        objbox(BrewingObjs.ale_yeast, "Blandebir fills your pot with ale yeast.") // authored
                                    }
                                } else {
                                    chatPlayer(neutral, "No, that's too much I'm afraid.")
                                }
                            }
                        }
                    }
                    else -> {
                        chatPlayer(neutral, "That's all I need to know, thanks.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    private fun Brew.ingredientName(): String =
        when (ingredient) {
            "apple_mush" -> "apple mush"
            "oak_roots" -> "oak roots"
            "bittercap_mushroom" -> "mushroom"
            "chocolate_dust" -> "chocolate dust"
            "harralander" -> "harralander"
            else -> "hops"
        }

    internal companion object {
        const val KELDAGRIM = 0

        const val WATER_MASK = 0x7
        const val MALT_SHIFT = 3
        const val MALT_MASK = 0x3
        const val INGREDIENT_SHIFT = 5
        const val INGREDIENT_MASK = 0x7
        const val BREW_SHIFT = 8
        const val BREW_MASK = 0xF
        const val STUFF_BIT = 1 shl 30

        /** While fermenting: bits 0-25 the start minute, 26-27 the outcome. */
        const val MINUTE_MASK = (1 shl 26) - 1
        const val OUTCOME_SHIFT = 26
        const val OUTCOME_NORMAL = 0
        const val OUTCOME_MATURE = 1
        const val OUTCOME_BAD = 2

        fun malt(data: Int): Int = (data ushr MALT_SHIFT) and MALT_MASK

        fun ingredientCount(data: Int): Int = (data ushr INGREDIENT_SHIFT) and INGREDIENT_MASK

        fun mush(data: Int): Int = if ((data ushr BREW_SHIFT and BREW_MASK) == 9) data and WATER_MASK else 0
    }
}

/** Hooks for quest brews (set from a quest script's startup; read at runtime). */
public object BrewingHooks {
    /** Whether [Player] may add Kelda hops to Keldagrim's vat (Forgettable Tale...). */
    public var keldaAllowed: (Player) -> Boolean = { false }

    /** Called when the yeast starts a Kelda stout. */
    public var onKeldaFermenting: (Player) -> Unit = {}

    /** Called when the glass of Kelda stout is poured from the barrel. */
    public var onKeldaPoured: (Player) -> Unit = {}
}

/** Vat state outside an interaction (login, a quest's periodic check). */
public object BrewingVats {
    public fun nowMinutes(): Int = (System.currentTimeMillis() / 60_000L).toInt()

    /** The Keldagrim vat's current multiloc value (after [update]). */
    public fun keldagrimVat(player: Player): Int {
        update(player, Brewing.KELDAGRIM)
        return player.vars[BrewingVarBits.vats[Brewing.KELDAGRIM]]
    }

    /** The Keldagrim barrel's multiloc value (3: one pint of Kelda stout). */
    public fun keldagrimBarrel(player: Player): Int = player.vars[BrewingVarBits.barrels[Brewing.KELDAGRIM]]

    /** True if the Keldagrim vat holds finished Kelda stout. */
    public fun keldaStoutReady(player: Player): Boolean = keldagrimVat(player) == BrewingData.VAT_KELDA_STOUT

    /** True while Kelda stout ferments in (or sits finished in) the Keldagrim vat or barrel. */
    public fun keldaStoutInBrewery(player: Player): Boolean {
        val vat = keldagrimVat(player)
        return vat in BrewingData.VAT_KELDA_HOPS..BrewingData.VAT_KELDA_STOUT ||
            keldagrimBarrel(player) == BrewingData.BARREL_KELDA_STOUT
    }

    /**
     * Advances [vat]'s fermentation from its start minute. Returns true if it just finished.
     */
    public fun update(player: Player, vat: Int): Boolean {
        val varbit = BrewingVarBits.vats[vat]
        val value = player.vars[varbit]
        val data = player.vars[BrewingVarps.vats[vat]]
        val start = data and Brewing.MINUTE_MASK
        val now = nowMinutes()
        if (value == BrewingData.VAT_KELDA_BREWING_1 || value == BrewingData.VAT_KELDA_BREWING_2) {
            val total = BrewingData.KELDA_MINUTES + start % BrewingData.KELDA_SPREAD
            val elapsed = now - start
            val next =
                when {
                    elapsed >= total -> BrewingData.VAT_KELDA_STOUT
                    elapsed * 2 >= total -> BrewingData.VAT_KELDA_BREWING_2
                    else -> value
                }
            if (next != value) VarPlayerIntMapSetter.set(player, varbit, next)
            return next == BrewingData.VAT_KELDA_STOUT
        }
        if (value !in 5..62) return false
        val stage = (value - 4) % 6
        if (stage != 1 && stage != 2) return false
        val base = value - stage
        val cycles = now / BrewingData.CYCLE_MINUTES - start / BrewingData.CYCLE_MINUTES
        val next =
            when {
                cycles >= BrewingData.CYCLES ->
                    when ((data ushr Brewing.OUTCOME_SHIFT) and 3) {
                        Brewing.OUTCOME_BAD -> if (base == 58) BrewingData.VAT_BAD_CIDER else BrewingData.VAT_BAD_ALE
                        Brewing.OUTCOME_MATURE -> base + 4
                        else -> base + 3
                    }
                cycles >= 1 -> base + 2
                else -> value
            }
        if (next != value) VarPlayerIntMapSetter.set(player, varbit, next)
        return cycles >= BrewingData.CYCLES
    }

    /** The barrel value a finished vat drains into, or null while it isn't finished. */
    internal fun finishedBarrel(value: Int): Int? =
        when {
            value == BrewingData.VAT_KELDA_STOUT -> BrewingData.BARREL_KELDA_STOUT
            value == BrewingData.VAT_BAD_ALE -> BrewingData.BARREL_BAD_ALE
            value == BrewingData.VAT_BAD_CIDER -> BrewingData.BARREL_BAD_CIDER
            value in 4..62 && (value - 4) % 6 == 3 ->
                BrewingData.BARREL_NORMAL + BrewingData.PINTS * ((value - 4) / 6) + BrewingData.PINTS - 1
            value in 4..62 && (value - 4) % 6 == 4 ->
                BrewingData.BARREL_MATURE + BrewingData.PINTS * ((value - 4) / 6) + BrewingData.PINTS - 1
            else -> null
        }

    /** (brew, mature, pints) in a barrel of ale, or null. */
    internal fun barrelContents(value: Int): Triple<Brew, Boolean, Int>? {
        val mature = value >= BrewingData.BARREL_MATURE
        val offset = value - if (mature) BrewingData.BARREL_MATURE else BrewingData.BARREL_NORMAL
        if (offset < 0) return null
        val brew = BrewingData.brews.getOrNull(offset / BrewingData.PINTS) ?: return null
        return Triple(brew, mature, offset % BrewingData.PINTS + 1)
    }
}
