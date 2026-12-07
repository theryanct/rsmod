package org.rsmod.content.skills.herblore

import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Decanting at Bob Barter (herbs) at the Grand Exchange and Zahur in Nardah (Wiki "Bob Barter
 * (herbs)", "Decanting", "Transcript:Bob Barter (herbs)").
 *
 * The player picks a dose (1-4); every potion family in the inventory (decant.tsv, generated from
 * the cache) is pooled and refilled into potions of that dose, with one smaller potion for any
 * remainder. Families that stop below the chosen dose (barbarian mixes, moth mixes: 2 doses) fill
 * to their largest dose. Spare containers come back empty; missing ones are bought for 5 coins each
 * (Wiki "Decanting": "will charge 5 coins per missing vial").
 *
 * Not built: noted potions (the Wiki says both accept them and return notes), Zahur's [cleaning: Zahur] /
 * unfinished-potion services and coconut milk, and the free-to-play refusal.
 */
class Decanting : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(DecantNpcs.bob) { bobTalk(it.npc) }
        onOpNpc4(DecantNpcs.bob) { chooseAndDecant(it.npc) }
        onOpNpc3(DecantNpcs.zahur) { chooseAndDecant(it.npc) }
    }

    private suspend fun ProtectedAccess.bobTalk(npc: Npc) {
        var target = 0
        startDialogue(npc) {
            chatNpc(happy, "Hello, chum, fancy buyin' some designer jewellery? They've come all the way from Ardougne! Most pukka!")
            chatPlayer(neutral, "Erm, no. I'm all set, thanks.")
            chatNpc(
                neutral,
                "Okay, chum, so what can I do for you? I can tell you the very latest herb & potion " +
                    "prices, or perhaps I could help you decant your potions.",
            )
            val choice =
                choice4(
                    "Who are you?",
                    1,
                    "Can you show me the prices for herbs and potions?",
                    2,
                    "Can you decant things for me?",
                    3,
                    "I'll leave you to it.",
                    4,
                )
            when (choice) {
                1 -> {
                    chatPlayer(quiz, "Who are you?")
                    chatNpc(happy, "Why, I'm Bob! Your friendly seller of smashin' goods!")
                    chatPlayer(quiz, "So what do you have to sell?")
                    chatNpc(neutral, "Oh, not much at the moment. Cuz, ya know, business being so well and cushie.")
                    chatPlayer(neutral, "You don't really look like you're being so successful.")
                    chatNpc(
                        angry,
                        "You plonka! It's all a show, innit! If I let people knows I'm in good business " +
                            "they'll want a share of the moolah!",
                    )
                    chatPlayer(neutral, "You conveniently have a response for everything.")
                    chatNpc(happy, "That's the Ardougne way, my friend.")
                }
                2 -> {
                    chatPlayer(quiz, "Can you show me the prices for herbs and potions?")
                    // Not built: the Grand Exchange guide-price interface.
                    chatNpc(neutral, "Sorry, chum, my price lists are all out of date.") // Authored (not Wiki).
                }
                3 -> {
                    chatPlayer(quiz, "Can you decant things for me?")
                    target = doseChoice()
                }
            }
        }
        if (target > 0) decantHeld(npc, target)
    }

    private suspend fun ProtectedAccess.chooseAndDecant(npc: Npc) {
        var target = 0
        startDialogue(npc) { target = doseChoice() }
        decantHeld(npc, target)
    }

    /** Wiki "Decanting interface": the dose to decant into. Option wording: Authored (not Wiki). */
    private suspend fun org.rsmod.api.player.dialogue.Dialogue.doseChoice(): Int =
        choice4("1-dose potions", 1, "2-dose potions", 2, "3-dose potions", 3, "4-dose potions", 4)

    private suspend fun ProtectedAccess.decantHeld(npc: Npc, target: Int) {
        val families = DecantData.families.filter { f -> f.doses.any { it != null && invTotal(inv, it) > 0 } }
        if (families.isEmpty()) {
            startDialogue(npc) { chatNpc(neutral, "I don't think you've got anything that I can decant.") }
            return
        }
        decant(npc, families, target)
    }

    private suspend fun ProtectedAccess.decant(npc: Npc, families: List<DecantData.Family>, target: Int) {
        class Plan(val family: DecantData.Family, val held: Map<ObjType, Int>, val made: Map<ObjType, Int>)

        val plans = ArrayList<Plan>()
        // Containers: those freed by the potions taken, minus those the new potions fill.
        val containerDelta = HashMap<ObjType, Int>()
        // Potions and containers don't stack: one slot each.
        var slotDelta = 0
        for (family in families) {
            val held = LinkedHashMap<ObjType, Int>()
            var doses = 0
            for ((index, obj) in family.doses.withIndex()) {
                if (obj == null) continue
                val count = invTotal(inv, obj)
                if (count > 0) {
                    held[obj] = count
                    doses += count * (index + 1)
                }
            }
            val size = minOf(target, family.maxDose)
            val made = LinkedHashMap<ObjType, Int>()
            val full = doses / size
            val rest = doses % size
            if (full > 0) made[family.dose(size)] = full
            if (rest > 0) made.merge(family.dose(rest), 1, Int::plus)
            val before = held.values.sum()
            val after = made.values.sum()
            containerDelta.merge(family.container, before - after, Int::plus)
            slotDelta += made.values.sum() - held.values.sum()
            plans += Plan(family, held, made)
        }
        val coinsNeeded =
            containerDelta.entries.sumOf { (container, delta) ->
                val missing = -delta - invTotal(inv, container)
                if (missing > 0) missing * CONTAINER_PRICE else 0
            }
        for ((container, delta) in containerDelta) {
            slotDelta += if (delta >= 0) delta else -minOf(-delta, invTotal(inv, container))
        }
        if (slotDelta > inv.freeSpace()) {
            startDialogue(npc) { chatNpc(neutral, "You're a bit short of inventory space.") }
            return
        }
        if (coinsNeeded > invTotal(inv, objs.coins)) {
            startDialogue(npc) {
                chatNpc(
                    neutral,
                    "You're a bit short of empty vessels or cash. Empty vials cost $CONTAINER_PRICE coins " +
                        "each and cups cost $CONTAINER_PRICE coins each.",
                )
            }
            return
        }
        if (coinsNeeded > 0) invDel(inv, objs.coins, coinsNeeded)
        for (plan in plans) {
            for ((obj, count) in plan.held) invDel(inv, obj, count)
        }
        for ((container, delta) in containerDelta) {
            if (delta < 0) {
                val fromInv = minOf(-delta, invTotal(inv, container))
                if (fromInv > 0) invDel(inv, container, fromInv)
            } else if (delta > 0) {
                invAdd(inv, container, delta)
            }
        }
        for (plan in plans) {
            for ((obj, count) in plan.made) invAdd(inv, obj, count)
        }
        startDialogue(npc) { chatNpc(happy, "There, all done.") }
    }

    private companion object {
        /** Wiki "Decanting": 5 coins per missing vial. */
        const val CONTAINER_PRICE = 5
    }
}

/** `decant.tsv`: potion families by dose (null = the family has no such dose). */
internal object DecantData {
    class Family(val name: String, val container: ObjType, val doses: List<ObjType?>) {
        val maxDose: Int = doses.indexOfLast { it != null } + 1

        /** The obj holding [dose] doses, or the nearest smaller dose the family has. */
        fun dose(dose: Int): ObjType = (dose downTo 1).firstNotNullOf { doses[it - 1] }
    }

    class Row(val name: String, val container: String, val doses: List<String?>)

    val rows: List<Row> by lazy {
        val stream = checkNotNull(DecantData::class.java.getResourceAsStream("decant.tsv")) { "decant.tsv missing" }
        stream.bufferedReader().readLines().mapNotNull { line ->
            val cols = line.split('\t')
            if (line.startsWith("#") || cols.size < 7 || cols[0] != "family") return@mapNotNull null
            Row(cols[1], cols[2], cols.subList(3, 7).map { it.takeIf { n -> n != "-" } })
        }
    }

    val families: List<Family> by lazy {
        rows.map { row -> Family(row.name, DecantObjs.byName.getValue(row.container), row.doses.map { it?.let(DecantObjs.byName::getValue) }) }
    }
}

internal object DecantObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        DecantData.rows.flatMap { listOf(it.container) + it.doses.filterNotNull() }.distinct().associateWith { find(it) }
}

internal object DecantNpcs : NpcReferences() {
    val bob = find("ge_expert_herbs")
    val zahur = find("elid_herbalist")
}
