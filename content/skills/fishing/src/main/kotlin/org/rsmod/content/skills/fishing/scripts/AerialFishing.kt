package org.rsmod.content.skills.fishing.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.hands
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.shops.ShopDirectory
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
 * Alry's dialogue is Transcript:Alry the Angler. Authored: one bait per cast (the Wiki's "1 offcut
 * per 3 or 4 catches" isn't modelled); frenzied spots fish like normal ones; the cast/catch game
 * messages; the pre-August-2026 fish sack refund isn't offered (no old purchases exist here); no
 * clue bottles; the heron comes from the Pets skilling roll on Fishing xp.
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
        onOpNpc4(AerialNpcs.alry) { giveBird(it.npc) }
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
            mes("You need 43 Fishing and 35 Hunter to go aerial fishing.")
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

    private fun ProtectedAccess.wearsGlove(): Boolean =
        player.righthand?.id == AerialObjs.glove.id || player.righthand?.id == AerialObjs.glove_bird.id

    private fun ProtectedAccess.hasLevels(): Boolean =
        player.fishingLvl >= Fish.Bluegill.fishing && player.hunterLvl >= Fish.Bluegill.hunter

    /** Transcript "Get bird" (also the "Could I have a go with your bird?" options). */
    private suspend fun ProtectedAccess.giveBird(npc: Npc, askLine: Boolean = true, checkLevels: Boolean = true) {
        if (wearsGlove()) return // Authored: he only lends one bird.
        var equip = false
        startDialogue(npc) {
            if (askLine) chatPlayer(quiz, "Could I have a go with your bird?")
            if (checkLevels && !hasLevels()) {
                chatNpc(neutral, "These birds can be a lot of work... I'm not sure you could handle them, let alone to catch a fish!")
                mes("You need 43 Fishing and 35 Hunter to go aerial fishing.")
                return@startDialogue
            }
            chatNpc(neutral, "I don't know, I doubt that your type's up to the task...")
            chatNpc(laugh, "But it would be quite the amusing sight. Go on!")
            if (player.righthand != null || player.hands != null) {
                chatNpc(neutral, "You're going to need to free up your hands first, though. Nothing in or on your hands.")
                return@startDialogue
            }
            chatNpc(neutral, "I'll keep an eye on you and make sure you don't have too much trouble with her!")
            equip = true
        }
        if (equip) {
            invDel(inv, AerialObjs.glove, invTotal(inv, AerialObjs.glove))
            invDel(inv, AerialObjs.glove_bird, invTotal(inv, AerialObjs.glove_bird))
            player.righthand = InvObj(AerialObjs.glove_bird)
        }
    }

    /** Transcript "Talking without / with the Cormorant's glove equipped". */
    private suspend fun ProtectedAccess.talkAlry(npc: Npc) {
        if (wearsGlove()) return talkGloved(npc)
        val tench = AerialObjs.golden_tench in inv
        var next = 0
        startDialogue(npc) {
            chatPlayer(happy, "Hello there.")
            chatNpc(quiz, "What brings you to these parts, stranger?")
            next =
                if (tench) {
                    choice5(
                        "What is this place?", 1,
                        "Could I have a go with your bird?", 2,
                        "What's in the sack?", 3,
                        "I found this big fish...", 4,
                        "About feeding the bird...", 5,
                    )
                } else {
                    choice4(
                        "What is this place?", 1,
                        "Could I have a go with your bird?", 2,
                        "What's in the sack?", 3,
                        "About feeding the bird...", 5,
                    )
                }
            if (next == 1) {
                chatPlayer(quiz, "What is this place?")
                chatNpc(neutral, "I suppose it is a little different to the places your type are used to...")
                chatNpc(happy, "This is my humble little hideaway! Plenty of fish around to sustain a man like me, with the help of my trusty cormorant.")
                chatPlayer(confused, "A bird helps you to fish?")
                chatNpc(happy, "Sure she does! I haven't used a rod in years, just send her out to the waters and she takes care of it for me!")
                if (choice2("Could I have a go with your bird?", true, "I don't think that's for me.", false)) {
                    next = 6
                } else {
                    chatPlayer(neutral, "I don't think that's for me... I'll leave that to you.")
                    chatNpc(laugh, "No surprises there! Your type never have been cut out for it.")
                    next = 0
                }
            }
        }
        when (next) {
            2 -> giveBird(npc, checkLevels = false) // The top-level option has no level check (Transcript).
            6 -> giveBird(npc)
            3 -> sack(npc)
            4 -> tradeTench(npc)
            5 -> feeding(npc)
        }
    }

    private suspend fun ProtectedAccess.talkGloved(npc: Npc) {
        val tench = AerialObjs.golden_tench in inv
        var next = 0
        startDialogue(npc) {
            chatPlayer(happy, "Hello again.")
            chatNpc(quiz, "Ah, it's you. How are you finding things?")
            chatPlayer(neutral, "It certainly is a challenge...")
            chatNpc(laugh, "Yes, your type do often seem to underestimate it! Are you finished?")
            next =
                if (tench) {
                    choice3("Not yet. I think I'll keep trying.", 1, "Yeah, I'll try again another time.", 2, "I found this big fish...", 3)
                } else {
                    choice2("Not yet. I think I'll keep trying.", 1, "Yeah, I'll try again another time.", 2)
                }
            when (next) {
                1 -> {
                    chatPlayer(neutral, "Not yet. I think I'll keep trying.")
                    chatNpc(neutral, "Just come back and let me know when you get tired!")
                }
                2 -> chatPlayer(neutral, "I'll try again another time.")
            }
        }
        when (next) {
            2 -> if (wearsGlove()) player.righthand = null
            3 -> tradeTench(npc)
        }
    }

    private suspend fun ProtectedAccess.sack(npc: Npc) {
        var open = false
        startDialogue(npc) {
            chatPlayer(quiz, "What's in the sack?")
            chatNpc(happy, "Oh, this? This is my trusty old fish sack!")
            chatPlayer(confused, "Fish sack?")
            chatNpc(happy, "Yeah, fish sack! I might sell you one if you've found any of those pearls around here.")
            open = choice2("Let's take a look.", true, "No thanks.", false)
            if (!open) chatPlayer(neutral, "No thanks.")
        }
        if (open) ShopDirectory.open(this, SHOP)
    }

    private suspend fun ProtectedAccess.tradeTench(npc: Npc) {
        var deal = false
        startDialogue(npc) {
            chatPlayer(neutral, "I found this big fish...")
            chatNpc(happy, "Now that is a biggun! How she managed to wrangle one like that I'll never know.")
            chatNpc(neutral, "If you don't want it, I could take it off your hands for a few of those pearls!")
            chatPlayer(quiz, "I'm interested... How many pearls are we talking?")
            chatNpc(happy, "I'll give you a hundred pearls for it. What do you say?")
            if (!choice2("It's a deal.", true, "No thanks.", false, title = "Trade in your golden tench for 100 molch pearls?")) {
                chatPlayer(neutral, "No thanks.")
                chatNpc(neutral, "Well, let me know if you change your mind.")
                return@startDialogue
            }
            if (!choice2("No, keep the tench.", false, "Yes, exchange the golden tench.", true, title = "Are you REALLY sure?")) {
                chatPlayer(neutral, "On seconds thoughts, I'd rather keep it.")
                chatNpc(neutral, "As you wish.")
                return@startDialogue
            }
            chatPlayer(happy, "It's a deal.")
            deal = true
        }
        if (!deal || AerialObjs.golden_tench !in inv) return
        invDel(inv, AerialObjs.golden_tench, 1)
        invAdd(inv, AerialObjs.pearl, TENCH_PEARLS)
        startDialogue(npc) { chatNpc(happy, "Pleasure doing business with you!") }
    }

    private suspend fun ProtectedAccess.feeding(npc: Npc) {
        val paid = vars[AerialVarBits.whole_fish_paid] == 1
        var pay = false
        var whole: Boolean? = null
        startDialogue(npc) {
            chatPlayer(quiz, "About feeding the bird... Do I have to cut up the fish for it?")
            chatNpc(neutral, "Yes, she likes her food chopped up.")
            chatPlayer(quiz, "But she could eat them whole in a pinch?")
            chatNpc(neutral, "I suppose, but you wouldn't want me to catch you feeding her that way.")
            if (!paid) {
                if (invTotal(inv, AerialObjs.pearl) < WHOLE_FISH_PEARLS) {
                    chatPlayer(neutral, "Of course, I'd never do such a thing.")
                    objbox(AerialObjs.pearl, "You could bargain better if you had some pearls.")
                    return@startDialogue
                }
                chatPlayer(neutral, "What if I were to... Sweeten the deal.")
                objbox(AerialObjs.pearl, "You flash a handful of pearls.")
                chatNpc(happy, "I do like pearls...")
                chatNpc(neutral, "I'll do it for 20 of them.")
                if (!choice2("Yes", true, "No", false, title = "Pay 20 pearls?")) {
                    chatPlayer(neutral, "I'm afraid that's a little too steep for me.")
                    chatNpc(angry, "Then get out of my sight!")
                    return@startDialogue
                }
                chatPlayer(happy, "Here you go.")
                pay = true
            }
            // Authored: once paid, the transcript's "Feed the cormorant whole fish?" toggle is offered here.
            whole = choice2("Yes", true, "No", false, title = "Feed the cormorant whole fish?")
        }
        if (pay) {
            if (invTotal(inv, AerialObjs.pearl) < WHOLE_FISH_PEARLS) return
            invDel(inv, AerialObjs.pearl, WHOLE_FISH_PEARLS)
            vars[AerialVarBits.whole_fish_paid] = 1
        }
        whole?.let { if (vars[AerialVarBits.whole_fish_paid] == 1) vars[AerialVarBits.whole_fish] = if (it) 1 else 0 }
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
        const val SHOP = "Alry the Angler"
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
