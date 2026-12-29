package org.rsmod.content.quests.ruffsituation

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.HeldDropEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A Ruff Situation (OSRS Wiki). The quest varbit is the cache's `dogquest` (0-120); its multinpcs
 * put the stray dog, the guard, the goblins and the puppies where the stage needs them, and its
 * multilocs light up the den clues at 25. The den clues are `dogq_stray_den_1-3`.
 * - Talia (dog shelter south-west of Edgeville Monastery) starts it; Gertrude points you to the
 *   stray dog barking at a guard south of the west Varrock bank.
 * - The dog's den (west of Thessalia's): inspect the newspaper, box and bedding; she leads you
 *   north of the Cooks' Guild, where Picklenose drops a puppy (pick it up).
 * - The goblins (west of the Cooks' Guild) want a guard dog: grain on fur with a needle and thread
 *   makes a stuffed dog; they trade the second puppy for it.
 * - The dog finds the third puppy at the outlaw camp: kill both outlaws; pick it up; all three
 *   puppies to Talia. 1 QP, 1,000 Crafting xp.
 *
 * Simplified (Authored, not Wiki): the dog doesn't follow you; she waits at each next spot (the
 * cache's multinpcs) and you interact with her there. The spawn spots follow Quest
 * Helper's step tiles where it has them (Ryan-test for the rest).
 */
class RuffSituation
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val xpMods: XpModifiers,
    private val followers: Followers,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RuffSituation::class.java, "a_ruff_situation") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Stray dog" to npcTypes[RuffNpcs.dog],
            "Stray Dog" to npcTypes[RuffNpcs.dog],
            "Stray puppy" to npcTypes[RuffNpcs.puppies[0]],
            "Picklenose" to npcTypes[RuffNpcs.picklenose],
            "Toetaller" to npcTypes[RuffNpcs.toetaller],
            "Guard" to npcTypes[RuffNpcs.guard],
            "Varrock Guard" to npcTypes[RuffNpcs.guard],
            "Talia" to npcTypes[RuffNpcs.talia],
            "Chase" to npcTypes[RuffNpcs.chase],
            "Outlaw" to npcTypes[RuffNpcs.outlaws[0]],
            "Gertrude" to npcTypes[RuffNpcs.gertrude],
            "Banker" to npcTypes[RuffNpcs.banker],
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, RuffNpcs.talia, A_RUFF_SITUATION, wants = { true }) { talkTalia(it) }
            register(npcTypes, RuffNpcs.chase, A_RUFF_SITUATION, wants = { true }) { talkChase(it) }
            for (gertrude in listOf(RuffNpcs.gertrude, RuffNpcs.gertrude_post)) {
                register(npcTypes, gertrude, A_RUFF_SITUATION, wants = { stage in TALIA_AGAIN until DEN }) {
                    talkGertrude(it)
                }
            }
            register(npcTypes, RuffNpcs.guard, A_RUFF_SITUATION, wants = { true }) { talkGuard(it) }
            register(npcTypes, RuffNpcs.picklenose, A_RUFF_SITUATION, wants = { true }) { talkGoblins(it) }
            // The cache shows Toetaller (dogq_goblin_toetaller_multi) only at 45-66.
            register(npcTypes, RuffNpcs.toetaller, A_RUFF_SITUATION, wants = { stage in GOBLINS..TRADED }) {
                talkGoblins(it)
            }
        }
        onNpcOpLabel(npcTypes, RuffNpcs.dog, "Interact") { interactDog(it) }
        for ((i, puppy) in RuffNpcs.puppies.withIndex()) {
            onNpcOpLabel(npcTypes, puppy, "Pick-up") { pickUpPuppy(it, i) }
        }
        onEvent<HeldDropEvents.Release> { restoreLostPuppies(player) }
        onPlayerLogin { restoreLostPuppies(player) }
        for ((loc, varbit) in RuffLocs.den_clues.zip(RuffVarBits.den_clues)) {
            onLocOpLabel(locTypes, loc.first, "Inspect") { inspectDen(loc.second, varbit) }
        }
        for (fur in RuffObjs.furs) onOpHeldU(RuffObjs.grain, fur) { craftStuffedDog() }
        // QUEST BLOCK 4: every Talk-to hand-in also works as Use-item-on-npc.
        with(HandIns) {
            useOnTalk(RuffNpcs.picklenose, RuffObjs.stuffed_dog)
            useOnTalk(RuffNpcs.toetaller, RuffObjs.stuffed_dog)
            useOnTalk(RuffNpcs.talia, RuffObjs.puppies)
        }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(A_RUFF_SITUATION)

    private fun ProtectedAccess.advance(to: Int) {
        if (stage < to) player.setQuestState(A_RUFF_SITUATION, to)
    }

    private fun ProtectedAccess.flag(varbit: VarBitType): Int = player.vars[varbit]

    private fun ProtectedAccess.setFlag(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    private fun ProtectedAccess.puppyCount(): Int = RuffObjs.puppies.count { carries(it) }

    /* The shelter */

    private suspend fun ProtectedAccess.talkTalia(npc: Npc) {
        when {
            stage == 0 -> {
                val reqs = stat(stats.crafting) >= CRAFTING_REQUIRED
                var start = false
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not meet the quest's requirements:" to { !reqs },
                                "If the player meets the quest's requirements:" to { reqs },
                                "If the player hasn't completed Gertrude's Cat:" to {
                                    !player.isQuestComplete(GERTRUDES_CAT)
                                },
                                "If the player has completed Gertrude's Cat:" to {
                                    player.isQuestComplete(GERTRUDES_CAT)
                                },
                            ),
                        options = mapOf("Yes." to { start = reqs }),
                    )
                val title = if (flag(RuffVarBits.talia_intro) == 1) "Talking to Talia again" else "Talking to Talia"
                section(npc, title, hooks)
                setFlag(RuffVarBits.talia_intro, 1)
                if (start) advance(STARTED)
            }
            stage == STARTED -> {
                section(npc, "Talking to Talia after starting the quest")
                // QH 5 -> 10 ("Talk to Talia, twice").
                advance(TALIA_AGAIN)
            }
            stage >= COMPLETE -> section(npc, "Post-quest dialogue")
            stage == TO_TALIA && puppyCount() == RuffObjs.puppies.size -> {
                section(npc, "Back at the shelter")
                for (puppy in RuffObjs.puppies) invDel(inv, puppy)
                statAdvance(stats.crafting, REWARD_XP * xpMods.get(player, stats.crafting))
                completeQuest(A_RUFF_SITUATION)
            }
            stage >= PUPPY_TWO -> {
                restoreLostPuppies(player)
                section(npc, "Talking to Talia again with two puppies")
            }
            // The Wiki's mid-quest talks (rsmod-backlog#1495): "I met up with Gertrude." once she has
            // pointed you to Varrock, "I've got an update." once the den shows the puppies are gone.
            stage in STRAY until DEN_DONE -> section(npc, "Talking to Talia again (2)")
            stage >= DEN_DONE -> section(npc, "Talking to Talia again (3)")
            else -> section(npc, "Talking to Talia after starting the quest")
        }
    }

    private suspend fun ProtectedAccess.talkChase(npc: Npc) {
        section(npc, if (stage == 0) "Talking to Chase" else "Talking to Chase after starting the quest")
    }

    private suspend fun ProtectedAccess.talkGertrude(npc: Npc) {
        if (stage >= STRAY) {
            section(npc, "Talking to Gertrude again")
            return
        }
        val cat = player.isQuestComplete(GERTRUDES_CAT)
        var asked = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If Gertrude's Cat has been completed:" to { cat },
                        "If Gertrude's Cat hasn't been completed:" to { !cat },
                    ),
                options = mapOf("Ask about lost dogs." to { asked = true }),
            )
        section(npc, "Gertrude", hooks)
        if (asked) advance(STRAY)
    }

    /* The stray dog */

    private suspend fun ProtectedAccess.talkGuard(npc: Npc) {
        when {
            stage == STRAY -> {
                section(npc, "Talking to the guard or interacting with the stray dog")
                // QH 15 -> 25 (20 is the walk to the den: transient, the follower isn't modelled).
                advance(DEN)
            }
            stage in DEN..DEN_DONE -> section(npc, "Talking to the guard again")
            stage in GOBLINS until PUPPY_TWO -> section(npc, "Talking to the guard while the stray dog is with the goblins")
            else -> section(npc, "Talking to the guard")
        }
    }

    private suspend fun ProtectedAccess.interactDog(npc: Npc) {
        when {
            stage == STRAY -> {
                section(npc, "Talking to the guard or interacting with the stray dog")
                // QH 15 -> 25 (20 is the walk to the den: transient).
                advance(DEN)
            }
            stage == DEN -> section(npc, "Interacting with the dog (2)")
            stage == DEN_DONE -> {
                section(npc, "After inspecting all three objects")
                // QH 30 -> 40 (35 is following her to the Cooks' Guild: transient).
                advance(DOG_AT_GUILD)
            }
            stage == DOG_AT_GUILD -> {
                val full = inv.isFull()
                section(npc, "Cutscene", SimpleQuestHooks(conditions = mapOf("If the player has no inventory space:" to { full })))
                // QH 40 -> 45 (puppy one appears).
                advance(GOBLINS)
            }
            stage == GOBLINS || stage == PUPPY_ONE -> {
                // QUEST BLOCK 1: a real follower check (a pet, a cat or a quest follower out).
                val hasFollower = followers.has(player)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not have a follower:" to { !hasFollower },
                                "If the player currently has a follower:" to { hasFollower },
                            )
                    )
                section(npc, "After the cutscene", hooks)
                // QH 50 -> 55 (she follows you to the goblins; at 45 the puppy is still to pick up).
                if (stage == PUPPY_ONE && !hasFollower) advance(DOG_FOLLOWS)
            }
            stage == PUPPY_TWO -> {
                section(npc, "Looking for the third puppy")
                // QH 75 -> 85 (80 is following her to the wall: transient).
                advance(OUTLAWS)
            }
            stage == OUTLAWS -> {
                section(npc, "Cutscene (2)")
                // QH 85 -> 90.
                advance(FIGHTING)
            }
            stage == FIGHTING -> {
                section(npc, "Periodically, while fighting")
                // QH 90: talk to the dog to fight; respawns the outlaws after a relog.
                spawnOutlaws(player)
            }
            stage == BEATEN -> {
                // Authored line (not Wiki): QH 95/100 are the cutscene after the fight.
                mes("The stray dog sniffs out the last puppy nearby.")
                // QH 95 -> 100 (puppy three appears).
                advance(RESCUED)
            }
            stage == PUPPY_THREE -> {
                val full = inv.isFull()
                val all = puppyCount() == RuffObjs.puppies.size
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have inventory space:" to { full },
                                "If the player doesn't have all the puppies with them:" to { !all },
                                "If the player has all the puppies with them:" to { all },
                            )
                    )
                section(npc, "After killing the outlaws", hooks)
                // QH 105 -> 110: the puppies you aren't carrying wait at the den.
                markDenPuppies()
                advance(TO_DEN)
            }
            stage == TO_DEN -> {
                markDenPuppies()
                collectDenPuppies(npc)
                if (puppyCount() == RuffObjs.puppies.size) {
                    section(npc, "Talking to the stray dog with the puppies")
                    // QH 110 -> 115.
                    advance(TO_TALIA)
                }
            }
            else -> section(npc, "Interacting with the stray dog")
        }
    }

    /**
     * At 115 a puppy that is nowhere (not in the inventory, worn or the bank; Talia only takes them at
     * 120) waits at the den again, as one left behind at 110 does: its Release op deletes it, Talia
     * wants all three, and no dog stands at the den at 115 to send it back (an independent review found
     * the quest stuck at 115 without this). It reads the player's items, not the release, so a player
     * who released one before this existed gets it back at the next login. Run at login, after a
     * release and when Talia is short of puppies. Before 115 the dog does it ([markDenPuppies] at 105
     * and 110).
     */
    private fun restoreLostPuppies(player: Player) {
        if (player.questState(A_RUFF_SITUATION) != TO_TALIA) return
        val bank = player.invMap[invs.bank]
        for ((obj, den) in RuffObjs.puppies.zip(RuffVarBits.puppy_dens)) {
            val owned = obj in player.inv || obj in player.worn || bank?.let { obj in it } == true
            if (!owned && player.vars[den] == 0) VarPlayerIntMapSetter.set(player, den, 1)
        }
    }

    /** Shows each puppy you neither carry nor bank at the den (dogq_puppy_*_den = 1, the den multinpcs). */
    private fun ProtectedAccess.markDenPuppies() {
        for ((obj, den) in RuffObjs.puppies.zip(RuffVarBits.puppy_dens)) {
            if (!carries(obj) && player.invMap[invs.bank]?.let { obj in it } != true && flag(den) == 0) setFlag(den, 1)
        }
    }

    /**
     * Fallback (Authored, not Wiki): the den puppies (dogq_puppy_*_multi_den, spawned at Quest
     * Helper's den tiles) are picked up with their own Pick-up; only a waiting puppy whose den npc
     * isn't spawned around the den dog is handed over by her ("Labrador" / "Pug or spaniel"), so a
     * missing puppy can't block the quest.
     */
    private suspend fun ProtectedAccess.collectDenPuppies(npc: Npc) {
        // Den puppies spawned around her are left to their own Pick-up.
        val nearby = npcRepo.findAll(ZoneKey.from(npc.coords), 1).map { it.id }.toSet()
        for ((index, pair) in RuffObjs.puppies.zip(RuffVarBits.puppy_dens).withIndex()) {
            val (obj, den) = pair
            if (carries(obj) || flag(den) == 0) continue
            if (npcTypes[RuffNpcs.den_puppies[index]].id in nearby) continue
            if (inv.isFull()) {
                mes("You don't have enough inventory space to pick up the stray puppy.")
                return
            }
            section(npc, if (index == 0) "Labrador" else "Pug or spaniel")
            invAdd(inv, obj)
            setFlag(den, 0)
        }
    }

    private suspend fun ProtectedAccess.inspectDen(title: String, varbit: VarBitType) {
        section(null, title)
        if (stage == DEN) {
            setFlag(varbit, 1)
            // QH 25 -> 30 once all three are inspected.
            if (RuffVarBits.den_clues.all { flag(it) == 1 }) advance(DEN_DONE)
        }
    }

    /* The puppies and the goblins */

    private suspend fun ProtectedAccess.pickUpPuppy(npc: Npc, index: Int) {
        val obj = RuffObjs.puppies[index]
        if (carries(obj)) return
        if (index == 1 && stage < PUPPY_TWO_FREE) {
            talkGoblins(npc)
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space to pick up the stray puppy.")
            return
        }
        val den = RuffVarBits.puppy_dens[index]
        if (flag(den) == 1) {
            // From the den at 110 (dogq_puppy_*_multi_den): Wiki "Retrieving the puppies from the den".
            section(npc, if (index == 0) "Labrador" else "Pug or spaniel")
            invAdd(inv, obj)
            setFlag(den, 0)
        } else {
            invAdd(inv, obj)
            // Authored line (not Wiki).
            mes("You pick up the stray puppy.")
        }
        when (index) {
            // QH 45 -> 50.
            0 -> advance(PUPPY_ONE)
            // QH 70 -> 75.
            1 -> advance(PUPPY_TWO)
            // QH 100 -> 105.
            else -> advance(PUPPY_THREE)
        }
    }

    private suspend fun ProtectedAccess.talkGoblins(npc: Npc) {
        when {
            stage < DOG_FOLLOWS -> section(npc, "Interacting with the goblins without the stray dog")
            stage == DOG_FOLLOWS -> {
                section(npc, "Goblins")
                // QH 55 -> 60.
                advance(GOBLINS_MET)
            }
            stage in GOBLINS_MET..STUFFED && carries(RuffObjs.stuffed_dog) -> {
                val full = inv.isFull()
                val hooks =
                    SimpleQuestHooks(conditions = mapOf("If the player doesn't have inventory space:" to { full }))
                section(npc, "Talking to the goblins with the stray dog", hooks)
                invDel(inv, RuffObjs.stuffed_dog)
                // QH 65 -> 66.
                advance(TRADED)
                goblinsLeave(full)
            }
            stage in GOBLINS_MET..STUFFED -> {
                val grain = carries(RuffObjs.grain)
                val fur = RuffObjs.furs.any { carries(it) }
                val needle = carries(RuffObjs.needle) || carries(RuffObjs.costume_needle)
                val thread = carries(RuffObjs.thread) || carries(RuffObjs.costume_needle)
                val all = grain && fur && needle && thread
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "Human got grain:" to { grain },
                                "Human not got grain:" to { !grain },
                                "Human got fur:" to { fur },
                                "Human not got fur:" to { !fur },
                                "Human got needle or costume needle:" to { needle },
                                "Human not got needle or costume needle:" to { !needle },
                                "Human got thread or costume needle:" to { thread },
                                "Human not got thread or costume needle:" to { !thread },
                                "If the player is missing one or more of the items:" to { !all },
                                "If the player has all the items:" to { all },
                            )
                    )
                section(npc, "Talking to the goblins again or trying to pick up the stray puppy without the stuffed dog", hooks)
            }
            // A save left at 66 (the trade's end didn't run): it runs now, with no line of its own.
            stage == TRADED -> goblinsLeave(inv.isFull())
            else ->
                startDialogue(npc) {
                    // Authored (not Wiki): after the trade.
                    chatNpc(happy, "Big dog guard village now. Human did good.")
                }
        }
    }

    /**
     * The trade's end (Transcript, "Talking to the goblins with the stray dog"): "The goblins leave.",
     * then "The player picks up the stray puppy." unless the inventory is full (the section's own
     * condition). QH 66 -> 70 frees puppy two; picked up, 70 -> 75 as from the ground. With a full
     * inventory it stays at 70 and the puppy is picked up later.
     */
    private fun ProtectedAccess.goblinsLeave(full: Boolean) {
        advance(PUPPY_TWO_FREE)
        if (full || inv.isFull() || carries(RuffObjs.puppies[1])) return
        invAdd(inv, RuffObjs.puppies[1])
        // QH 70 -> 75.
        advance(PUPPY_TWO)
    }

    private suspend fun ProtectedAccess.craftStuffedDog() {
        val needle = carries(RuffObjs.needle) || carries(RuffObjs.costume_needle)
        val thread = carries(RuffObjs.thread) || carries(RuffObjs.costume_needle)
        when {
            owns(RuffObjs.stuffed_dog) || stage >= TRADED ->
                section(null, "Trying to craft another stuffed dog")
            !needle || !thread ->
                section(null, "Trying to make the stuffed dog with one or more items missing")
            else -> {
                var make = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { make = true }))
                section(null, "Crafting the stuffed dog", hooks)
                if (make) {
                    val fur = RuffObjs.furs.firstOrNull { carries(it) } ?: return
                    invDel(inv, RuffObjs.grain)
                    invDel(inv, fur)
                    if (!carries(RuffObjs.costume_needle)) invDel(inv, RuffObjs.thread)
                    invAdd(inv, RuffObjs.stuffed_dog)
                    // QH 60 -> 65 (only once the goblins asked for it).
                    if (stage == GOBLINS_MET) advance(STUFFED)
                }
            }
        }
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = carries(obj)

    /* The outlaws */

    // The outlaws are QUEST BLOCK 2 TempSpawns (per uid + key, owner-credited, gone on logout): a
    // relog mid-fight leaves no outlaw aggroed on the old session (a 10000 hit never landed on CI);
    // the Perm quest value 90 lets the dog's Talk-to spawn a fresh pair.
    private fun spawnOutlaws(player: Player) {
        if (OUTLAW_KEYS.any { spawns.active(player, it) != null }) {
            for (key in OUTLAW_KEYS) spawns.active(player, key)?.opPlayer2(player, aiInteractions)
            return
        }
        // A fresh pair: neither is beaten yet.
        VarPlayerIntMapSetter.set(player, RuffVarBits.hunt, 0)
        for ((i, pair) in RuffNpcs.outlaws.zip(OUTLAW_SPOTS).withIndex()) {
            spawns.spawn(player, OUTLAW_KEYS[i], pair.first, pair.second, OUTLAW_TICKS, attack = true, onKilled = ::outlawKilled)
        }
    }

    private fun outlawKilled(player: Player) {
        if (player.questState(A_RUFF_SITUATION) != FIGHTING) return
        // dogq_stray_dog_hunt is one bit: set on the first outlaw, so the second ends the fight.
        if (player.vars[RuffVarBits.hunt] == 0) {
            VarPlayerIntMapSetter.set(player, RuffVarBits.hunt, 1)
        } else {
            // QH 90 -> 95.
            player.setQuestState(A_RUFF_SITUATION, BEATEN)
            // Authored line (not Wiki): the fight is over.
            player.mes("The outlaws are beaten. Talk to the stray dog.")
        }
    }

    companion object {
        // Real OSRS values (Quest Helper ARuffSituation; endstate 120). Ryan unstarted: no migration.
        // 20, 35 and 80 (following the dog) are transient: the follower multinpcs aren't modelled.
        const val STARTED = 5
        const val TALIA_AGAIN = 10
        const val STRAY = 15
        const val DEN = 25
        const val DEN_DONE = 30
        const val DOG_AT_GUILD = 40
        const val GOBLINS = 45
        const val PUPPY_ONE = 50
        const val DOG_FOLLOWS = 55
        /** The goblins want a guard dog: make the stuffed dog. */
        const val GOBLINS_MET = 60
        const val STUFFED = 65
        const val TRADED = 66
        const val PUPPY_TWO_FREE = 70
        const val PUPPY_TWO = 75
        const val OUTLAWS = 85
        const val FIGHTING = 90
        const val BEATEN = 95
        const val RESCUED = 100
        const val PUPPY_THREE = 105
        const val TO_DEN = 110
        const val TO_TALIA = 115
        const val COMPLETE = 120

        private const val CRAFTING_REQUIRED = 15
        private const val REWARD_XP = 1000.0
        private const val OUTLAW_TICKS = 500
        private val OUTLAW_KEYS = listOf("ruff_outlaw1", "ruff_outlaw2")

        /**
         * The outlaw camp inside the wall gap north of the Cooks' Guild, either side of Quest
         * Helper's killOutlaws 3135,3475 (OSRS fights them in an instance of it).
         */
        private val OUTLAW_SPOTS = listOf(CoordGrid(3134, 3475, 0), CoordGrid(3136, 3475, 0))

        val A_RUFF_SITUATION =
            QuestDef(
                name = "A Ruff Situation",
                varbit = { RuffVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("1,000 Crafting XP", "The dog shelter"),
                scrollObj = { RuffObjs.stuffed_dog },
                listRow = "quest_ruffsituation",
            )
    }
}

// Every cache ref A Ruff Situation uses (re-check after cache updates).

internal object RuffNpcs : NpcReferences() {
    val talia = find("dogq_talia")
    /** Child of dogq_chase_multi before the quest's end. */
    val chase = find("dogq_chase")
    /** Gertrude's Cat's Gertrude (both forms). */
    val gertrude = find("gertrude_quest")
    val gertrude_post = find("gertrude_post")
    /** The child of the guard multinpcs. */
    val guard = find("dogq_varrock_guard")
    /** The child every stray dog multinpc shows. */
    val dog = find("dogq_dog_stray")
    val puppies = listOf(find("dogq_puppy_one"), find("dogq_puppy_two"), find("dogq_puppy_three"))
    /** The den spawns of [puppies] (shown while dogq_puppy_*_den = 1), same order. */
    val den_puppies =
        listOf(
            find("dogq_puppy_one_multi_den"),
            find("dogq_puppy_two_multi_den"),
            find("dogq_puppy_three_multi_den"),
        )
    val picklenose = find("dogq_goblin_picklenose")
    val toetaller = find("dogq_goblin_toetaller")
    val outlaws = listOf(find("dogq_outlaw1"), find("dogq_outlaw2"))
    val banker = find("dogq_banker")
}

internal object RuffLocs : LocReferences() {
    /** The den's clue locs (children of the dogq_den_*_multi at 25) with their sections. */
    val den_clues =
        listOf(
            find("dogq_den_scraps") to "Inspecting the torn newspaper",
            find("dogq_den_box") to "Inspecting the chewed box",
            find("dogq_den_bed") to "Inspecting the rough bedding",
        )
}

internal object RuffObjs : ObjReferences() {
    val puppies =
        listOf(
            find("dogq_puppy_one_object"),
            find("dogq_puppy_two_object"),
            find("dogq_puppy_three_object"),
        )
    val stuffed_dog = find("dogq_stuffed_dog")
    val grain = find("grain")
    /**
     * Wiki "A Ruff Situation": "Fur you can use; Fur, bear fur, grey wolf fur, fox fur, or jaguar fur." (Cache names:
     * Fur is werewolve_fur; fur is Bear fur.) rsmod-backlog#1495.
     */
    val furs =
        listOf(
            find("werewolve_fur"),
            find("fur"),
            find("grey_wolf_fur"),
            find("hunting_fennecfox_fur"),
            find("varlamore_jaguar_fur"),
        )
    val needle = find("needle")
    val thread = find("thread")
    val costume_needle = find("costumeneedle")
}

internal object RuffVarBits : VarBitReferences() {
    val quest = find("dogquest")
    val talia_intro = find("dogq_talia_intro")
    /**
     * In [RuffLocs.den_clues] order (scraps, box, bed): bed = den_1, scraps = den_2, box = den_3
     * (Quest Helper ARuffSituation; dump.loc 62485/62488/62491).
     */
    val den_clues = listOf(find("dogq_stray_den_2"), find("dogq_stray_den_3"), find("dogq_stray_den_1"))
    /** 1 = that puppy waits at the den (dogq_puppy_*_multi_den), in [RuffObjs.puppies] order. */
    val puppy_dens =
        listOf(find("dogq_puppy_one_den"), find("dogq_puppy_two_den"), find("dogq_puppy_three_den"))
    /** One outlaw beaten. */
    val hunt = find("dogq_stray_dog_hunt")
}
