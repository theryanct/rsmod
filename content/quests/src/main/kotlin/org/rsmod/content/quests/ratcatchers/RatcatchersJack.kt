package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.KittenCare
import org.rsmod.content.other.pets.PetFormNpcs
import org.rsmod.content.other.pets.PetForms
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ratcatchers part 3: Hooknosed Jack (OSRS Wiki walkthrough, Transcript:Ratcatchers, "King rat",
 * "Cat" combat stats; Quest Helper RatCatchers stages 40-85).
 *
 * - Jack sets the warehouse job (50) and mixes rat poison from a vial, kwuarm and red spiders'
 *   eggs. Rat poison on cheese makes poisoned cheese (the poison isn't used up); one in each of the
 *   four rat holes in the warehouse loft (ratcatch_rathole_1-4) finishes it (55).
 * - Pox ate the poisoned rats (60): the Apothecary makes cat anti-poison from a bucket of milk,
 *   unicorn horn dust and marrentill (70); Jack takes it and sends you after the king rat (80).
 * - The king rat (10 hitpoints, Attack 4, Strength 4, Defence 1, max hit 1): use a cat on the hole
 *   in the wall and it fights alone, a round every 4 ticks with the OSRS accuracy roll and the
 *   Wiki's per-cat stats (any cat, overgrown ones too). "Be careful" makes it flee at 1 hitpoint;
 *   the other choice fights to the death, and a dead cat is gone. Fish used on the hole heals it 3
 *   (authored: the Wiki gives no amount). The fight shows no hitsplats (it's behind a wall).
 * - Jack opens the Varrock Rat Pits and sends you to Smokin' Joe (90).
 */
class RatcatchersJack
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ratcatchers::class.java, "ratcatchers") }

    private class Fight(val cat: ObjType, val stats: CatStats, val careful: Boolean) {
        var catHp = stats.hp
        var ratHp = KING_RAT_HP
        var result: Result? = null
    }

    private enum class Result {
        Won,
        Fled,
        Died,
    }

    private class CatStats(val hp: Int, val attack: Int, val strength: Int, val maxHit: Int, val defence: Int)

    // transient: a king rat fight in progress; it ends (the cat comes back) on logout.
    private val fights = WeakHashMap<Player, Fight>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, RjkNpcs.jack, RATCATCHERS, wants = { state in SENT_TO_JACK..KING_RAT_DEAD }) {
                talkJack(it)
            }
            register(npcTypes, RjkNpcs.apothecary, RATCATCHERS, wants = { state in POX_SICK until KING_RAT }) {
                talkApothecary(it)
            }
            register(npcTypes, RjkNpcs.pox, RATCATCHERS, wants = { state in RATS_POISONED until KING_RAT }) {
                runQuestSection(it, dialogue, "Talking to Pox while they are poisoned")
            }
        }
        // Handing over ingredients / the anti-poison: use-on opens the same conversation.
        for (obj in listOf(RjkObjs.vial, RjkObjs.kwuarm, RjkObjs.red_eggs, RjkObjs.antipoison)) {
            onOpNpcU(RjkNpcs.jack, obj) { questTalk(it.npc, RjkNpcs.jack) }
        }
        for (obj in listOf(RjkObjs.milk, RjkObjs.horn_dust, RjkObjs.marrentill)) {
            onOpNpcU(RjkNpcs.apothecary, obj) { questTalk(it.npc, RjkNpcs.apothecary) }
        }
        onOpHeldU(RjkObjs.rat_poison, RjkObjs.cheese) { poisonCheese() }
        onHeldEat(RjkObjs.poisoned_cheese)
        for ((index, hole) in RjkLocs.holes.withIndex()) onOpLocU(hole) { useOnRatHole(index, it.objType) }
        for (hole in RjkLocs.wall_holes) onOpLocU(hole) { useOnWall(it.objType) }
        onPlayerSoftTimer(RjkTimers.fight) { player.fightRound() }
        onPlayerQueue(RjkQueues.fight_end) { fightEnded() }
        onPlayerLogout { player.endFight() }
    }

    private fun ScriptContext.onHeldEat(obj: ObjType) {
        onOpHeld1(obj) { runQuestSection(null, dialogue, "Attempting to eat poisoned cheese") }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RATCATCHERS)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(RATCATCHERS, value)
    }

    /* Hooknosed Jack */

    private suspend fun ProtectedAccess.talkJack(npc: Npc) {
        when (state) {
            SENT_TO_JACK,
            TASK_TOLD -> {
                runQuestSection(npc, dialogue, "Receiving Jack's task", hooks())
                if (state < POISONING) setState(POISONING)
            }
            POISONING -> {
                var mix = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = poisonConditions(),
                        boxes =
                            mapOf(
                                "You hand Jack the ingredients and quick as a flash he hands you back a vial of the rat poison." to
                                    {
                                        mix = true
                                        false
                                    }
                            ),
                    )
                runQuestSection(npc, dialogue, "Before poisoning the rat holes", hooks)
                if (mix && hasPoisonIngredients()) {
                    invDel(inv, RjkObjs.vial, 1)
                    invDel(inv, RjkObjs.kwuarm, 1)
                    invDel(inv, RjkObjs.red_eggs, 1)
                    invAdd(inv, RjkObjs.rat_poison, 1)
                }
            }
            RATS_POISONED -> {
                commitOnClose({ if (state == RATS_POISONED) setState(POX_SICK) }) {
                    runQuestSection(npc, dialogue, "After poisoning the rat holes")
                }
            }
            POX_SICK,
            APOTHECARY_TOLD,
            ANTIPOISON_MADE -> {
                val carried = RjkObjs.antipoison in inv
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf("Without the cat antipoison:" to { !carried }, "With the cat antipoison:" to { carried })
                    )
                runQuestSection(npc, dialogue, "Returning to Jack", hooks)
                if (!carried || state != ANTIPOISON_MADE || RjkObjs.antipoison !in inv) return
                invDel(inv, RjkObjs.antipoison, 1)
                setState(KING_RAT)
            }
            KING_RAT -> runQuestSection(npc, dialogue, "Talking to Jack before killing the king rat")
            KING_RAT_DEAD -> {
                runQuestSection(npc, dialogue, "Returning to Jack (2)")
                if (state == KING_RAT_DEAD) setState(SENT_TO_JOE)
            }
        }
    }

    private fun ProtectedAccess.hooks(): SimpleQuestHooks {
        val poison = RjkObjs.rat_poison in inv
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has Rat poison in their inventory:" to { poison },
                    "If the player doesn't have Rat poison in their inventory:" to { !poison },
                )
        )
    }

    private fun ProtectedAccess.poisonConditions(): Map<String, () -> Boolean> {
        val all = hasPoisonIngredients()
        return mapOf(
            "If the player has a vial, kwuarm, and red spiders' eggs in their inventory:" to { all },
            "If the player does not have the above ingredients in their inventory:" to { !all },
        )
    }

    private fun ProtectedAccess.hasPoisonIngredients(): Boolean =
        RjkObjs.vial in inv && RjkObjs.kwuarm in inv && RjkObjs.red_eggs in inv

    /* The warehouse */

    private suspend fun ProtectedAccess.poisonCheese() {
        if (RjkObjs.cheese !in inv) return
        invDel(inv, RjkObjs.cheese, 1)
        invAdd(inv, RjkObjs.poisoned_cheese, 1)
        runQuestSection(null, dialogue, "Poisoning the cheese")
    }

    private suspend fun ProtectedAccess.useOnRatHole(index: Int, item: ObjType) {
        val varbit = RjkVarBits.holes[index]
        if (vars[varbit] == 1) {
            runQuestSection(null, dialogue, "Using any item on the poisoned rat holes")
            return
        }
        when (item.id) {
            objTypes[RjkObjs.poisoned_cheese].id -> {
                if (state != POISONING) return
                invDel(inv, RjkObjs.poisoned_cheese, 1)
                vars[varbit] = 1
                // The last hole counts when the cheese goes in, even if the chat is closed.
                commitOnClose({ if (RjkVarBits.holes.none { vars[it] == 0 }) setState(RATS_POISONED) }) {
                    runQuestSection(null, dialogue, "Poisoning the rat holes")
                    // The section's "First three holes" / "Final hole" lines (the runner shows a
                    // section's action children only for conditions).
                    val last = RjkVarBits.holes.none { vars[it] == 0 }
                    startDialogue {
                        if (last) {
                            chatPlayer(neutral, "Hmm, that should do the trick. Those rats should soon die off.")
                        } else {
                            chatPlayer(
                                neutral,
                                "Well that's one less rat hole. I had better finish the job off quick before they start to reproduce again.",
                            )
                        }
                    }
                }
            }
            objTypes[RjkObjs.cheese].id -> {
                invDel(inv, RjkObjs.cheese, 1)
                runQuestSection(null, dialogue, "Putting unpoisoned cheese in the rat hole")
            }
            else -> runQuestSection(null, dialogue, "Putting anything but cheese in the rat hole")
        }
    }

    /* The Apothecary */

    private suspend fun ProtectedAccess.talkApothecary(npc: Npc) {
        val milk = RjkObjs.milk in inv
        val dust = RjkObjs.horn_dust in inv
        val herb = RjkObjs.marrentill in inv
        val all = milk && dust && herb
        val lost = state >= ANTIPOISON_MADE && RjkObjs.antipoison !in inv
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has all the ingredients:" to { all },
                        "Missing all the ingredients:" to { !milk && !dust && !herb },
                        "With only Bucket of milk:" to { milk && !dust && !herb },
                        "With only Unicorn horn dust:" to { !milk && dust && !herb },
                        "With only Marrentil:" to { !milk && !dust && herb },
                        "Missing Unicorn horn dust:" to { milk && !dust && herb },
                        "Missing Marrentil:" to { milk && dust && !herb },
                        "Missing Bucket of milk:" to { !milk && dust && herb },
                        "If the player has the cat antipoison in their inventory:" to { RjkObjs.antipoison in inv },
                        "If the player doesn't have the cat antipoison:" to { RjkObjs.antipoison !in inv },
                        "If the player is missing ingredients:" to { !all },
                    ),
                visibility = mapOf("" to { false }),
            )
        val section =
            when {
                state == POX_SICK || ((state == APOTHECARY_TOLD || lost) && all) -> "To the Apothecary"
                state == APOTHECARY_TOLD -> "Talking to the Apothecary again without all the ingredients"
                else -> "Talking to the Apothecary after he has given the player cat antipoison"
            }
        runQuestSection(npc, dialogue, section, hooks)
        if (section != "To the Apothecary") return
        if (!all) {
            if (state == POX_SICK) setState(APOTHECARY_TOLD)
            return
        }
        invDel(inv, RjkObjs.milk, 1)
        invDel(inv, RjkObjs.horn_dust, 1)
        invDel(inv, RjkObjs.marrentill, 1)
        invAdd(inv, RjkObjs.bucket, 1)
        invAddOrDrop(objRepo, RjkObjs.antipoison)
        if (state < ANTIPOISON_MADE) setState(ANTIPOISON_MADE)
    }

    /* The king rat */

    private suspend fun ProtectedAccess.useOnWall(item: ObjType) {
        val fight = fights[player]
        if (fight != null && objTypes[item].category in KittenCare.FISH_CATEGORIES) {
            invDel(inv, item, 1)
            fight.catHp = (fight.catHp + FISH_HEAL).coerceAtMost(fight.stats.hp)
            runQuestSection(null, dialogue, "Using fish on the wall to heal the cat")
            return
        }
        val stats = catStats(item) ?: return
        if (state != KING_RAT || fight != null) return
        var go = false
        var careful = true
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes" to { go = true },
                        "Be careful in there, cat!" to { careful = true },
                        "Go get that nasty rat, don't back down!" to { careful = false },
                    )
            )
        val speakers = mapOf("Cat" to catNpcType(item), "King rat" to npcTypes[RjkNpcs.king_rat])
        runQuestSection(null, dialogue, "Using the cat on the hole in wall", hooks, speakers)
        if (!go || item !in inv || fights[player] != null) return
        fights[player] = Fight(item, stats, careful)
        player.softTimer(RjkTimers.fight, ROUND_TICKS)
    }

    private fun Player.fightRound() {
        val fight = fights[this] ?: return clearSoftTimer(RjkTimers.fight)
        if (fight.result != null) return
        if (!inWarehouseLoft(coords)) {
            endFight()
            return
        }
        val s = fight.stats
        if (hits(s.attack, KING_RAT_DEFENCE)) fight.ratHp -= random.of(s.maxHit + 1)
        if (fight.ratHp <= 0) return finish(fight, Result.Won)
        if (hits(KING_RAT_ATTACK, s.defence)) fight.catHp -= random.of(KING_RAT_MAX_HIT + 1)
        when {
            fight.catHp <= 0 -> finish(fight, Result.Died)
            fight.careful && fight.catHp <= 1 -> finish(fight, Result.Fled)
        }
    }

    private fun Player.finish(fight: Fight, result: Result) {
        fight.result = result
        clearSoftTimer(RjkTimers.fight)
        strongQueue(RjkQueues.fight_end, 1)
    }

    /** OSRS accuracy with no equipment: (A+8)*64 against (D+9)*64. */
    private fun hits(attack: Int, defence: Int): Boolean {
        val a = (attack + 8) * 64
        val d = (defence + 9) * 64
        val chance = if (a > d) 1.0 - (d + 2.0) / (2.0 * (a + 1)) else a / (2.0 * (d + 1))
        return random.of(10_000) < (chance * 10_000).toInt()
    }

    private fun Player.endFight() {
        fights.remove(this) ?: return
        clearSoftTimer(RjkTimers.fight)
    }

    private suspend fun ProtectedAccess.fightEnded() {
        val fight = fights.remove(player) ?: return
        val speakers = mapOf("Cat" to catNpcType(fight.cat))
        when (fight.result) {
            Result.Won -> {
                if (state == KING_RAT) setState(KING_RAT_DEAD)
                runQuestSection(null, dialogue, "After defeating the king rat", speakers = speakers)
            }
            Result.Fled -> runQuestSection(null, dialogue, "If your cat reaches 1 health during the fight after telling it to be careful")
            Result.Died -> {
                if (fight.cat in inv) invDel(inv, fight.cat, 1)
                runQuestSection(null, dialogue, "If your cat dies to the king rat")
            }
            null -> {}
        }
    }

    private fun catForm(item: ObjType): PetForms.Form? {
        val name = objTypes[item].internalName ?: return null
        return PetForms.forms.firstOrNull { it.item == name && PetForms.catKind(it) != null }
    }

    /** Wiki "Cat" combat stats (Mod Ash): kitten, cat, overgrown, lazy, wily. */
    private fun catStats(item: ObjType): CatStats? {
        val form = catForm(item) ?: return null
        return when {
            form.item.startsWith("kittenobject") -> CatStats(4, 1, 1, 1, 0)
            form.item.startsWith("growncatobject") -> CatStats(6, 4, 3, 1, 0)
            form.item.startsWith("overgrowncatobject") -> CatStats(10, 3, 5, 1, 0)
            form.item.startsWith("lazycatobject") -> CatStats(14, 6, 6, 1, 2)
            form.item.startsWith("wileycatobject") -> CatStats(12, 12, 8, 2, 2)
            else -> null
        }
    }

    private fun catNpcType(item: ObjType): NpcType {
        val form = catForm(item)
        return form?.let { npcTypes[PetFormNpcs.byName.getValue(it.npc)] }
            ?: npcTypes[RjkNpcs.king_rat]
    }

    companion object {
        const val SENT_TO_JACK = 40
        const val TASK_TOLD = 45
        const val POISONING = 50
        const val RATS_POISONED = 55
        const val POX_SICK = 60
        const val APOTHECARY_TOLD = 65
        const val ANTIPOISON_MADE = 70
        const val KING_RAT = 80
        const val KING_RAT_DEAD = 85
        const val SENT_TO_JOE = 90

        const val KING_RAT_HP = 10
        const val KING_RAT_ATTACK = 4
        const val KING_RAT_DEFENCE = 1
        const val KING_RAT_MAX_HIT = 1
        const val ROUND_TICKS = 4
        const val FISH_HEAL = 3

        /** Quest Helper's giantRatArea (the warehouse loft). */
        fun inWarehouseLoft(c: CoordGrid): Boolean = c.level in 1..2 && c.x in 3263..3274 && c.z in 3375..3386
    }
}

internal object RjkNpcs : NpcReferences() {
    val jack = find("vc_hooknosed_jack")
    val pox = find("vc_pox")
    val apothecary = find("apothecary")
    val king_rat = find("vc_kingrat")
}

internal object RjkObjs : ObjReferences() {
    val rat_poison = find("rat_poison")
    val cheese = find("cheese")
    val poisoned_cheese = find("ratcatchers_poisonedcheese")
    val vial = find("vial_empty")
    val kwuarm = find("kwuarm")
    val red_eggs = find("red_spiders_eggs")
    val milk = find("bucket_milk")
    val bucket = find("bucket_empty")
    val horn_dust = find("unicorn_horn_dust")
    val marrentill = find("marentill")
    val antipoison = find("ratcatchers_cat_antipoison")
}

internal object RjkLocs : LocReferences() {
    /** The warehouse loft's four rat holes (QH 3265,3378 / 3273,3377 / 3273,3381 / 3271,3384). */
    val holes = (1..4).map { find("ratcatchers_rathole$it") }
    /** The hole in the wall to the king rat's room (3270,3379 and 3271,3380). */
    val wall_holes = listOf(find("vc_blank_walldecor"))
}

internal object RjkVarBits : VarBitReferences() {
    val holes = (1..4).map { find("ratcatch_rathole_$it") }
}

internal object RjkTimers : TimerReferences() {
    /** Custom (skilling range 65641): a king rat fight round. */
    val fight = find("ratcatch_kingrat_tick")
}

internal object RjkQueues : QueueReferences() {
    /** Custom (skilling range 65541): the king rat fight's end (won, fled or died). */
    val fight_end = find("ratcatch_kingrat_end")
}
