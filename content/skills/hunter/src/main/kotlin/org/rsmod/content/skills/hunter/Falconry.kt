package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Falconry at the Piscatoris falconry area (OSRS Wiki "Falconry", kebbit pages, Matthias
 * transcript):
 * - Matthias rents a gyr falcon on a falconer's glove for 500 coins (Hunter 43, weapon, shield and
 *   glove slots empty), or for free once the player has invested 500,000 coins. "Talk-to" follows
 *   the Wiki transcript; "Quick-falcon" rents (or hands the glove back) without the chat.
 * - "Catch" a spotted (43), dark (57) or dashing (69) kebbit while wearing the falcon: the falcon
 *   flies off and rolls the Wiki catch chart. On a catch the kebbit is replaced by the falcon on its
 *   prey; "Retrieve" it for xp and the Wiki "Always" loot. Left too long, the falcon flies back to
 *   Matthias, who will fetch it for you again.
 *
 * Authored: the miss message, the falcon's flight time (2 ticks) and how long it waits on its prey
 * ([FALCON_WAIT]); the glove is not taken away when leaving the area; Hunters' Rumour drops are left
 * out.
 */
class Falconry
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class Out(val falcon: Npc, val prey: Kebbit, val leavesAt: Int)

    /** Player uid -> their falcon sitting on a caught kebbit. */
    private val out = HashMap<Int, Out>()

    override fun ScriptContext.startup() {
        for (matthias in listOf(FalconryNpcs.matthias, FalconryNpcs.matthias_nobird)) {
            if (!isNpcOpBound(matthias, 1)) onOpNpc1(matthias) { talk(it.npc) }
            if (!isNpcOpBound(matthias, 3)) onOpNpc3(matthias) { quickFalcon() }
        }
        for (kebbit in Kebbit.entries) {
            val npc = kebbit.npc()
            if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { catch(it.npc, kebbit) }
            val falcon = kebbit.falcon()
            if (!isNpcOpBound(falcon, 1)) onOpNpc1(falcon) { retrieve(it.npc) }
        }
    }

    private fun ProtectedAccess.hasFalcon(): Boolean = invTotal(worn, FalconryObjs.falcon) > 0

    private fun ProtectedAccess.hasEmptyGlove(): Boolean = invTotal(worn, FalconryObjs.glove) > 0

    /** The player's falcon still waiting on its prey, dropping it once it has flown off. */
    private fun ProtectedAccess.falconOut(): Out? {
        val current = out[player.uid.packed] ?: return null
        if (mapClock >= current.leavesAt || !current.falcon.isSlotAssigned) {
            out.remove(player.uid.packed)
            return null
        }
        return current
    }

    private suspend fun ProtectedAccess.catch(kebbit: Npc, prey: Kebbit) {
        if (player.hunterLvl < prey.level) {
            mes("You need a Hunter level of ${prey.level} to catch a ${prey.title}.")
            return
        }
        if (!hasFalcon()) {
            when {
                !hasEmptyGlove() -> mes("You need a trained falcon to hunt this kebbit.")
                falconOut() != null -> mes("You need to retrieve your falcon first.")
                else ->
                    mes("Your falcon has left its prey. You see it heading back toward the falconer.")
            }
            return
        }
        anim(FalconrySeqs.send)
        invReplace(worn, FalconryObjs.falcon, 1, FalconryObjs.glove)
        delay(2)
        if (!kebbit.isSlotAssigned || kebbit.lifecycleRespawnCycle >= mapClock) {
            invReplace(worn, FalconryObjs.glove, 1, FalconryObjs.falcon)
            return
        }
        if (!statRandom(stats.hunter, prey.low, prey.high, 0)) {
            invReplace(worn, FalconryObjs.glove, 1, FalconryObjs.falcon)
            mes("The falcon swoops down on the kebbit, but just misses catching it.")
            return
        }
        val coords = kebbit.coords
        npcRepo.despawn(kebbit, KEBBIT_RESPAWN)
        val falcon = Npc(npcTypes[prey.falcon()], coords).apply { mode = NpcMode.None }
        npcRepo.add(falcon, FALCON_WAIT)
        out[player.uid.packed] = Out(falcon, prey, mapClock + FALCON_WAIT)
        mes("The falcon successfully swoops down and captures the kebbit.")
    }

    private suspend fun ProtectedAccess.retrieve(falcon: Npc) {
        val current = falconOut()
        if (current == null || current.falcon !== falcon) {
            mes("This isn't your falcon.")
            return
        }
        if (!hasEmptyGlove()) {
            mes("You need your falconer's glove to retrieve the falcon.")
            return
        }
        anim(HunterSeqs.pick_up)
        delay(1)
        out.remove(player.uid.packed)
        npcRepo.del(falcon, Int.MAX_VALUE)
        invReplace(worn, FalconryObjs.glove, 1, FalconryObjs.falcon)
        for (obj in current.prey.loot()) {
            invAddOrDrop(objRepo, obj)
        }
        statAdvance(stats.hunter, current.prey.xp * xpMods.get(player, stats.hunter))
        mes("You retrieve the falcon as well as the fur of the dead kebbit.")
        // Western Hard: "Catch a Dashing Kebbit." (retrieving the falcon from it)
        if (current.prey == Kebbit.Dashing) diaries.complete(player, DiaryTask.WesternDashingKebbit)
    }

    private suspend fun ProtectedAccess.quickFalcon() {
        if (hasFalcon() || hasEmptyGlove()) {
            returnFalcon()
            mes("You give the falcon and glove back to Matthias.")
            return
        }
        val problem = rentProblem()
        if (problem != null) {
            mes(problem)
            return
        }
        giveFalcon()
        mes("The falconer gives you a large leather glove and brings one of the smaller birds over to land on it.")
    }

    /** Why the player cannot rent a falcon right now, or null. */
    private fun ProtectedAccess.rentProblem(): String? =
        when {
            player.hunterLvl < LEVEL -> "You need a Hunter level of $LEVEL to hunt with a falcon."
            !invested() && invTotal(inv, FalconryObjs.coins) < FEE -> "You need $FEE coins to rent a falcon."
            !handsFree() -> "You need both hands free. Put away your weapons and gloves first."
            !inv.hasFreeSpace() -> "You need a free inventory space to take the falcon."
            else -> null
        }

    private fun ProtectedAccess.invested(): Boolean = vars[FalconryVarps.invested] != 0

    private fun ProtectedAccess.handsFree(): Boolean =
        listOf(Wearpos.RightHand, Wearpos.LeftHand, Wearpos.Hands).all { player.worn[it.slot] == null }

    /** Charges the fee (unless invested) and puts the falcon on the player's glove. */
    private fun ProtectedAccess.giveFalcon() {
        if (!invested() && invDel(inv, FalconryObjs.coins, FEE).failure) {
            return
        }
        if (invAdd(inv, FalconryObjs.falcon, 1).failure) {
            return
        }
        val slot = inv.objs.indexOfFirst { it?.id == FalconryObjs.falcon.id }
        if (slot >= 0) {
            invEquip(slot)
        }
    }

    /** Takes the glove (with or without the falcon) back and calls off a falcon left on its prey. */
    private fun ProtectedAccess.returnFalcon() {
        for (obj in listOf(FalconryObjs.falcon, FalconryObjs.glove)) {
            val wornCount = invTotal(worn, obj)
            if (wornCount > 0) invDel(worn, obj, wornCount)
            val heldCount = invTotal(inv, obj)
            if (heldCount > 0) invDel(inv, obj, heldCount)
        }
        val current = out.remove(player.uid.packed) ?: return
        if (current.falcon.isSlotAssigned) {
            npcRepo.del(current.falcon, Int.MAX_VALUE)
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            when {
                access.hasFalcon() -> gloveDialogue()
                access.hasEmptyGlove() && access.falconOut() != null -> holdingKebbitDialogue()
                access.hasEmptyGlove() -> lostFalconDialogue()
                else -> standardDialogue()
            }
        }
    }

    private suspend fun Dialogue.standardDialogue() {
        chatPlayer(neutral, "Hello there.")
        chatNpc(neutral, "Greetings. Can I help you at all?")
        when (
            choice4(
                "Do you have any quests I could do?", 1,
                "What is this place?", 2,
                "Could I have a go with your bird?", 3,
                "Could I invest in your setup here?", 4,
            )
        ) {
            1 -> quests()
            2 -> whatIsThisPlace()
            3 -> {
                chatPlayer(quiz, "Could I have a go with your bird?")
                haveAGo()
            }
            else -> invest()
        }
    }

    private suspend fun Dialogue.quests() {
        chatPlayer(quiz, "Do you have any quests I could do?")
        chatNpc(
            confused,
            "A quest? What a strange notion. Do you normally go around asking complete strangers for quests?",
        )
        chatPlayer(neutral, "Er, yes, now you come to mention it.")
        chatNpc(neutral, "Oh, ok then. Well, no, I don't; sorry.")
    }

    private suspend fun Dialogue.whatIsThisPlace() {
        chatPlayer(quiz, "What is this place?")
        chatNpc(neutral, "A good question; straight and to the point.")
        chatNpc(neutral, "My name is Matthias, I am a falconer, and this is where I train my birds.")
        placeOptions()
    }

    private suspend fun Dialogue.placeOptions() {
        when (
            choice4(
                "Do you have any quests I could do?", 1,
                "That sounds like fun; could I have a go?", 2,
                "That doesn't sound like my sort of thing.", 3,
                "What's this falconry thing all about then?", 4,
            )
        ) {
            1 -> quests()
            2 -> {
                chatPlayer(happy, "That sounds like fun; could I have a go?")
                haveAGo()
            }
            3 -> {
                chatPlayer(neutral, "That doesn't sound like my sort of thing.")
                chatNpc(
                    neutral,
                    "Fair enough; it does require a great deal of patience and skill, so I can " +
                        "understand if you might feel intimidated.",
                )
            }
            else -> {
                chatPlayer(quiz, "What's this falconry thing all about then?")
                chatNpc(
                    neutral,
                    "Well, some people see it as a sport, although such a term does not really " +
                        "convey the amount of patience and dedication required to be proficient at the task.",
                )
                chatNpc(neutral, "Putting it simply, it is the training and use of birds of prey in hunting quarry.")
                chatPlayer(quiz, "So it's like keeping a pet then?")
                chatNpc(
                    neutral,
                    "Not exactly, no. Such a bird can never really be considered tame in the same way that a dog can.",
                )
                chatNpc(
                    neutral,
                    "They can be trained to associate people or places with food though, and, as " +
                        "such, a good falconer can get a trained bird to do as he wishes.",
                )
                placeOptions()
            }
        }
    }

    private suspend fun Dialogue.haveAGo() {
        if (player.hunterLvl < LEVEL) {
            chatNpc(neutral, "I'm sorry, but training falcons is a lot of work and I doubt you're up to the task.")
            chatNpc(
                neutral,
                "I might occasionally lend some of my better trained birds to professionals to hunt " +
                    "with, that being what the birds are trained for after all, but I can't really " +
                    "lend them to anyone else.",
            )
            return
        }
        if (access.invested()) {
            chatNpc(happy, "Absolutely, are you ready?")
            chatPlayer(happy, "I am!")
            handOver()
            return
        }
        chatNpc(
            neutral,
            "Training falcons is a lot of work and I doubt you're up to the task. However, I " +
                "suppose I could let you try hunting with one.",
        )
        chatNpc(
            neutral,
            "I have some tamer birds that I occasionally lend to rich noblemen who consider it a " +
                "sufficiently refined sport for their tastes, and you look like the kind who might " +
                "appreciate a good hunt.",
        )
        chatNpc(neutral, "I'd have to request a small fee, mind you; how does 500 gold pieces sound?")
        if (access.invTotal(access.inv, FalconryObjs.coins) < FEE) {
            chatPlayer(sad, "I'm afraid I don't have that much with me.")
            return
        }
        if (!choice2("Ok, that seems reasonable.", true, "I'm not interested then, thanks.", false)) {
            chatPlayer(neutral, "I'm not interested then, thanks.")
            chatNpc(neutral, "Well, you're welcome to come back if you change your mind.")
            return
        }
        chatPlayer(happy, "Ok, that seems reasonable.")
        handOver()
    }

    private suspend fun Dialogue.handOver() {
        if (!access.handsFree()) {
            chatNpc(
                neutral,
                "Good, however you really need both hands free. I'd suggest that you put away your " +
                    "weapons and gloves before we start.",
            )
            return
        }
        if (!access.inv.hasFreeSpace()) {
            mesbox("You need a free inventory space to take the falcon.")
            return
        }
        access.giveFalcon()
        mesbox("The falconer gives you a large leather glove and brings one of the smaller birds over to land on it.")
        chatNpc(neutral, "Don't worry; I'll keep an eye on you to make sure you don't upset it too much.")
    }

    private suspend fun Dialogue.invest() {
        chatPlayer(quiz, "Could I invest in your setup here?")
        if (access.invested()) {
            chatNpc(neutral, "I appreciate that you want to invest more, but I really don't need it right now!")
            return
        }
        chatNpc(happy, "If you'd like to put money forward for training more falcons, be my guest!")
        chatPlayer(quiz, "Would I get any benefit from this?")
        chatNpc(
            neutral,
            "I suppose I could let you use my falcons for free if you stump up enough cash. How " +
                "does 500,000 coins sound?",
        )
        if (access.invTotal(access.inv, FalconryObjs.coins) < INVESTMENT) {
            chatPlayer(sad, "Ah, I don't have that much on me right now.")
            return
        }
        val yes = choice2("Yes", true, "No", false, title = "Unlock permanent access for 500,000 coins?")
        if (!yes) {
            chatPlayer(neutral, "Hmm, that seems a little steep. I'll think on it.")
            return
        }
        if (access.invDel(access.inv, FalconryObjs.coins, INVESTMENT).success) {
            VarPlayerIntMapSetter.set(player, FalconryVarps.invested, 1)
        }
    }

    private suspend fun Dialogue.gloveDialogue() {
        chatPlayer(neutral, "Hello again.")
        chatNpc(quiz, "Ah, you're back. How are you getting along with her then?")
        chatPlayer(neutral, "It's certainly harder than it looks.")
        chatNpc(neutral, "Sorry, but I was talking to the falcon, not you. But yes it is; have you had enough yet?")
        val keepGoing =
            choice2("Actually, I'd like to keep trying a little longer.", true, "I think I'll leave it for now.", false)
        if (keepGoing) {
            chatPlayer(neutral, "Actually, I'd like to keep trying a little longer.")
            chatNpc(neutral, "Ok then, just come talk to me when you're done.")
            return
        }
        chatPlayer(neutral, "I think I'll leave it for now.")
        access.returnFalcon()
        mesbox("You give the falcon and glove back to Matthias.")
    }

    private suspend fun Dialogue.holdingKebbitDialogue() {
        chatPlayer(neutral, "Hello again.")
        chatNpc(
            neutral,
            "Hmm, well it looks like you've got the hang of setting falcons on creatures. However, I " +
                "suggest you keep track of it; left to its own devices it'll be more than happy to fly " +
                "off on its own to find food.",
        )
    }

    private suspend fun Dialogue.lostFalconDialogue() {
        chatPlayer(sad, "Hi, er, your falcon ran away.")
        chatNpc(
            neutral,
            "Falcons aren't domesticated you know. You can't expect them to just automatically " +
                "return to you. Fortunately for you, they can learn to associate areas with food. " +
                "He'll probably be back on his post.",
        )
        chatNpc(quiz, "Do you want me to fetch him for you?")
        if (!choice2("Yes, please.", true, "Actually, I think I'll leave it for now.", false, title = "Select an option")) {
            chatPlayer(neutral, "Actually, I think I'll leave it for now.")
            access.returnFalcon()
            mesbox("You give the falcon glove back to Matthias.")
            return
        }
        chatPlayer(happy, "Yes, please.")
        access.invReplace(access.worn, FalconryObjs.glove, 1, FalconryObjs.falcon)
        mesbox("The falconer brings a bird over to land on your glove.")
        chatNpc(
            neutral,
            "Right, try to be a bit more careful this time; these birds take a long time to raise. " +
                "I'd rather not lose one.",
        )
    }

    /** Wiki level, xp, Skilling success chart and "Always" drops. */
    private enum class Kebbit(
        val title: String,
        val level: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val npc: () -> NpcType,
        val falcon: () -> NpcType,
        val loot: () -> List<ObjType>,
    ) {
        Spotted("spotted kebbit", 43, 104.0, 26, 310, { FalconryNpcs.spotted }, { FalconryNpcs.falcon_spotted },
            { listOf(FalconryObjs.bones, FalconryObjs.spotted_fur) }),
        Dark("dark kebbit", 57, 132.0, 0, 253, { FalconryNpcs.dark }, { FalconryNpcs.falcon_dark },
            { listOf(FalconryObjs.bones, FalconryObjs.dark_fur) }),
        Dashing("dashing kebbit", 69, 156.0, 0, 205, { FalconryNpcs.dashing }, { FalconryNpcs.falcon_dashing },
            { listOf(FalconryObjs.bones, FalconryObjs.dashing_fur, FalconryObjs.raw_dashing) }),
    }

    private companion object {
        const val LEVEL = 43
        const val FEE = 500
        const val INVESTMENT = 500_000
        const val KEBBIT_RESPAWN = 25
        const val FALCON_WAIT = 100
    }
}

internal object FalconryNpcs : NpcReferences() {
    val matthias = find("hunting_npc_falconer")
    val matthias_nobird = find("hunting_npc_falconer_nobird")
    val spotted = find("huntingbeast_speedy")
    val dark = find("huntingbeast_silent")
    val dashing = find("huntingbeast_speedy2")
    val falcon_spotted = find("hunting_falcon_onspeedy")
    val falcon_dark = find("hunting_falcon_onsilent")
    val falcon_dashing = find("hunting_falcon_onspeedy2")
}

internal object FalconryObjs : ObjReferences() {
    val coins = find("coins")
    val glove = find("falcon_gloves")
    val falcon = find("falcon_on_gloves")
    val bones = find("bones")
    val spotted_fur = find("huntingbeast_speedy_fur")
    val dark_fur = find("huntingbeast_silent_fur")
    val dashing_fur = find("huntingbeast_speedy2_fur")
    val raw_dashing = find("huntingbeast_speedy2_meat")
}

internal object FalconrySeqs : SeqReferences() {
    val send = find("human_falconer_attack")
}

internal object FalconryVarps : VarpReferences() {
    /** Custom (65680): Matthias' 500,000-coin investment, free falcons from then on. Perm. */
    val invested = find("falconry_invested")
}

internal object FalconryVarpBuilder : VarpBuilder() {
    init {
        build("falconry_invested")
    }
}
