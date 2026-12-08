package org.rsmod.content.skills.fishing.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.lefthand
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.skills.fishing.configs.fishing_objs
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Aerial fishing on Lake Molch (OSRS Wiki "Aerial fishing", "Alry the Angler"; 35 Hunter, 43
 * Fishing).
 *
 * Alry gives a cormorant and its glove free ("Get bird", or Talk-to). With the bird on the glove
 * (both hands otherwise empty) and bait carried (king worms or fish offcuts), "Catch"
 * on a fishing spot sends the bird: it returns 1 tick later within 2 tiles, 2 within 4, else 3, and
 * a catch is guaranteed. The fish: X = (Fishing x 2 + Hunter) / 3, a roll 0..X-1 of 82+ greater
 * siren (91/87), 67+ mottled eel (73/68), 52+ common tench (56/51), else bluegill (43/35), each
 * only with its levels (Mod Ash). Fishing / Hunter xp 11.5/16.5, 40/45, 65/90, 100/130. A golden
 * tench (1/20,000) replaces a fish; each catch also rolls a molch pearl at 1/(67 - (X - 40) x 25 /
 * 59), raised ~50% by the August 2026 update (divided by 1.5). A knife cuts a fish into fish offcuts
 * (Cooking 3.5 / 10 / 20 / 25 xp). With a full inventory the fish is discarded; pearls and golden
 * tench go to the floor. Alry trades a golden tench for 100 pearls and, for 20 pearls once, lets
 * the bird eat whole fish (no bait needed).
 *
 * Authored: one bait per cast (the Wiki's "1 offcut per 3 or 4 catches" applies to the 2026 bait
 * change, not modelled); frenzied spots fish like normal ones; Alry's lines are authored (the Wiki
 * has no transcript); no clue bottles; the heron comes from the Pets skilling roll on Fishing xp.
 */
class AerialFishing
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(AerialNpcs.spot) { cast(it.npc) }
        onOpNpc1(AerialNpcs.frenzied_spot) { cast(it.npc) }
        onPlayerQueueWithArgs<Fish>(AerialQueues.catch) { land(it.args) }
        onOpNpc1(AerialNpcs.alry) { talkAlry(it.npc) }
        onOpNpc4(AerialNpcs.alry) { giveBird() }
        for (fish in Fish.entries) onOpHeldU(fishing_objs.knife, fish.obj()) { cutFish(fish) }
    }

    /* Casting */

    private fun ProtectedAccess.cast(spot: Npc) {
        if (player.righthand?.id != AerialObjs.glove_bird.id) {
            if (player.righthand?.id == AerialObjs.glove.id) {
                mes("Your cormorant is still out fishing.") // Authored (not Wiki).
            } else {
                mes("You need a cormorant on your glove to fish here; Alry the Angler can lend you one.") // Authored (not Wiki).
            }
            return
        }
        if (player.fishingLvl < Fish.Bluegill.fishing || player.hunterLvl < Fish.Bluegill.hunter) {
            mes("You need a Fishing level of 43 and a Hunter level of 35 to fish here.") // Authored (not Wiki).
            return
        }
        val bait = if (vars[AerialVarBits.whole_fish] == 1) null else AerialObjs.baits.firstOrNull { it in inv }
        if (bait == null && vars[AerialVarBits.whole_fish] != 1) {
            mes("You need some bait to send your cormorant out: king worms or fish offcuts.") // Authored (not Wiki).
            return
        }
        if (bait != null) invDel(inv, bait, 1)
        player.righthand = InvObj(AerialObjs.glove)
        val distance = player.coords.chebyshevDistance(spot.coords)
        val ticks = when {
            distance <= 2 -> 1
            distance <= 4 -> 2
            else -> 3
        }
        weakQueue(AerialQueues.catch, ticks, rollFish())
    }

    private fun ProtectedAccess.rollFish(): Fish {
        val x = (player.fishingLvl * 2 + player.hunterLvl) / 3
        val roll = random.of(maxOf(1, x))
        return Fish.entries.reversed().first { fish ->
            fish == Fish.Bluegill ||
                (roll >= fish.roll && player.fishingLvl >= fish.fishing && player.hunterLvl >= fish.hunter)
        }
    }

    private fun ProtectedAccess.land(fish: Fish) {
        if (player.righthand?.id == AerialObjs.glove.id) player.righthand = InvObj(AerialObjs.glove_bird)
        val x = (player.fishingLvl * 2 + player.hunterLvl) / 3
        if (random.of(GOLDEN_TENCH) == 0) {
            if (inv.isFull()) objRepo.add(AerialObjs.golden_tench, player.coords, DROP_TICKS, player)
            else invAddGathered(AerialObjs.golden_tench)
            mes("You catch a golden tench!") // Authored (not Wiki).
        } else if (inv.isFull()) {
            spam("Your inventory is too full to hold the fish, so it is discarded.") // Authored (not Wiki).
        } else {
            invAddGathered(fish.obj())
            spam("Your cormorant returns with its catch.") // Authored (not Wiki).
        }
        statAdvance(stats.fishing, fish.fishingXp * xpMods.get(player, stats.fishing))
        statAdvance(stats.hunter, fish.hunterXp * xpMods.get(player, stats.hunter))
        if (fish == Fish.Bluegill) diaries.complete(player, DiaryTask.KourendBluegill)
        val pearl = ((67.0 - (x - 40) * 25.0 / 59.0) / PEARL_BOOST).toInt().coerceAtLeast(1)
        if (random.of(pearl) == 0) {
            if (inv.isFull() && AerialObjs.pearl !in inv) objRepo.add(AerialObjs.pearl, player.coords, DROP_TICKS, player)
            else invAdd(inv, AerialObjs.pearl, 1)
            mes("You find a molch pearl!") // Authored (not Wiki).
        }
    }

    /* Cutting */

    private fun ProtectedAccess.cutFish(fish: Fish) {
        invDel(inv, fish.obj(), 1)
        invAdd(inv, AerialObjs.offcuts, 1)
        statAdvance(stats.cooking, fish.cookingXp * xpMods.get(player, stats.cooking))
        spam("You cut the fish into offcuts.") // Authored (not Wiki).
    }

    /* Alry the Angler */

    private fun ProtectedAccess.ownsBird(): Boolean =
        player.righthand?.id in setOf(AerialObjs.glove.id, AerialObjs.glove_bird.id) ||
            AerialObjs.glove in inv || AerialObjs.glove_bird in inv

    private fun ProtectedAccess.giveBird() {
        if (ownsBird()) {
            mes("You already have a cormorant.") // Authored (not Wiki).
            return
        }
        if (player.righthand != null || player.lefthand != null) {
            mes("You need both hands free to take the cormorant's glove.") // Authored (not Wiki).
            return
        }
        player.righthand = InvObj(AerialObjs.glove_bird)
        mes("Alry hands you a cormorant on its glove.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.talkAlry(npc: Npc) {
        // Authored (not Wiki): the Wiki has no Alry transcript.
        val paid = vars[AerialVarBits.whole_fish_paid] == 1
        var pick = 4
        startDialogue(npc) {
            chatNpc(neutral, "Ahoy there! Fancy trying your hand at aerial fishing? My cormorants do all the hard work.")
            pick =
                choice4(
                    "Can I borrow a cormorant?", 1,
                    "I have a golden tench for you.", 2,
                    if (paid) "Make my bird need bait again." else "Teach my bird to eat whole fish (20 pearls).", 3,
                    "Goodbye.", 4,
                )
            if (pick == 4) chatPlayer(neutral, "Goodbye.")
        }
        when (pick) {
            1 -> giveBird()
            2 -> tradeTench()
            3 -> wholeFish(paid)
        }
    }

    private fun ProtectedAccess.tradeTench() {
        if (AerialObjs.golden_tench !in inv) {
            mes("You don't have a golden tench.") // Authored (not Wiki).
            return
        }
        invDel(inv, AerialObjs.golden_tench, 1)
        invAdd(inv, AerialObjs.pearl, TENCH_PEARLS)
        mes("Alry gives you $TENCH_PEARLS molch pearls for the golden tench.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.wholeFish(paid: Boolean) {
        if (paid) {
            vars[AerialVarBits.whole_fish] = 1 - vars[AerialVarBits.whole_fish]
            mes(if (vars[AerialVarBits.whole_fish] == 1) "Your cormorant will eat whole fish." else "Your cormorant will need bait.") // Authored (not Wiki).
            return
        }
        if (invTotal(inv, AerialObjs.pearl) < WHOLE_FISH_PEARLS) {
            mes("You need $WHOLE_FISH_PEARLS molch pearls for that.") // Authored (not Wiki).
            return
        }
        invDel(inv, AerialObjs.pearl, WHOLE_FISH_PEARLS)
        vars[AerialVarBits.whole_fish_paid] = 1
        vars[AerialVarBits.whole_fish] = 1
        mes("Your cormorant will now eat whole fish.") // Authored (not Wiki).
    }

    enum class Fish(
        val obj: () -> ObjType,
        val fishing: Int,
        val hunter: Int,
        val roll: Int,
        val fishingXp: Double,
        val hunterXp: Double,
        val cookingXp: Double,
    ) {
        Bluegill({ AerialObjs.bluegill }, 43, 35, 0, 11.5, 16.5, 3.5),
        CommonTench({ AerialObjs.common_tench }, 56, 51, 52, 40.0, 45.0, 10.0),
        MottledEel({ AerialObjs.mottled_eel }, 73, 68, 67, 65.0, 90.0, 20.0),
        GreaterSiren({ AerialObjs.greater_siren }, 91, 87, 82, 100.0, 130.0, 25.0),
    }

    private companion object {
        const val GOLDEN_TENCH = 20_000
        const val PEARL_BOOST = 1.5
        const val TENCH_PEARLS = 100
        const val WHOLE_FISH_PEARLS = 20
        const val DROP_TICKS = 200
    }
}

internal object AerialNpcs : NpcReferences() {
    val spot = find("fishing_spot_aerial")
    val frenzied_spot = find("fishing_spot_aerial_large")
    val alry = find("fishing_npc_angler")
}

internal object AerialObjs : ObjReferences() {
    val glove = find("aerial_fishing_gloves_no_bird")
    val glove_bird = find("aerial_fishing_gloves_bird")
    val king_worm = find("king_worm")
    val offcuts = find("brut_fish_cuts")
    val pearl = find("aerial_fishing_pearl")
    val golden_tench = find("golden_tench")
    val bluegill = find("aerial_fishing_bluegill")
    val common_tench = find("aerial_fishing_common_tench")
    val mottled_eel = find("aerial_fishing_mottled_eel")
    val greater_siren = find("aerial_fishing_greater_siren")
    val baits by lazy { listOf(king_worm, offcuts) }
}

internal object AerialVarBits : VarBitReferences() {
    val whole_fish = find("aerial_fishing_whole_fish_toggle")
    val whole_fish_paid = find("aerial_fishing_whole_fish_toggle_paid")
}

internal object AerialQueues : QueueReferences() {
    /** Custom queue (65550): the cormorant returns with its catch. */
    val catch = find("aerial_fishing_catch")
}
