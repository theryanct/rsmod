package org.rsmod.content.quests.belowicemountain

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseStrengthLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.region.RegionRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.SharedHeldUse
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.region.Region
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Below Ice Mountain (OSRS Wiki). Progress is in the cache varp `bim_main`: varbit `bim` (cache db
 * end state 120): 0, 10 Willow wants her crew, 30 the crew opened the ruins (the entrance multiloc
 * shows the door from 30) and the Ancient Guardian woke, 40 guardian killed, 120 complete (Willow's
 * bag: 2,000 coins, 1,200 Mining xp, 1 QP). Each recruit has a varbit in the same varp; 40 moves
 * them to the ruins entrance (cache multinpcs `bim_*_temple_outside`):
 * - Checkal (Barbarian Village): 10 sent to Atlas, 20 trained (Flex emote unlocked), 40 flexed.
 * - Burntof (Rising Sun Inn): 10 wants a drink, 40 after the drink and rock-paper-scissors.
 * - Marley (Edgeville ruins): 10 wants a steak sandwich, 20 the Blue Moon cook told you the recipe
 *   (knife on bread with cooked meat), 40 fed.
 * Needs 16 QP when the QuestGates toggle is on.
 *
 * The break-in is a cutscene (cutscene framework) in an instance of the guardian room: the crew,
 * the guardian rising, the crew fleeing; then the real fight. Atlas's training goes straight to the
 * Flex unlock and Checkal sees you flex without the emote tab.
 *
 * The guardian room: the cache map only holds the post-quest ruins (the Big Door's
 * `bim_ruins_door_open_left/right` at 2951,5780 / 2954,5780, broken pillars, no multivar), so a
 * player walked from it to the barronite rocks before the quest was done. The Wiki has the doors
 * shut until Willow's bag is looted ("A sound of doors opening occurs", Transcript:Below Ice
 * Mountain, Finishing up; Ruins of Camdozaal: entered "after completion of the quest"), so from
 * 30 until complete the room is a per-player instance ([RUINS_TEMPLATE]) with the open pair
 * replaced by `bim_ruins_door_closed`; complete players enter the live map. Unsourced (no Wiki
 * text): the instancing itself, the closed door's tile/angle (the open pair's origin, the closed
 * loc is placed nowhere in the cache map), leaving the instance for the same tile of the live map
 * on completion, and logout / a stale stage-30..119 login inside Camdozaal going [OUTSIDE].
 *
 * Not done: mining the structural pillars to hurt the guardian, Charlie the Tramp's hint, Ramarno
 * and the rest of Camdozaal, extra paid Atlas sessions.
 */
class BelowIceMountain
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val cutscenes: CutsceneRunner,
    private val regionRepo: RegionRepository,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(BelowIceMountain::class.java, "below_ice_mountain")
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Willow" to BimNpcs.willow,
            "Checkal" to BimNpcs.checkal,
            "Marley" to BimNpcs.marley,
            "Burntof" to BimNpcs.burntof,
            "Tina" to BimNpcs.tina,
            "Ramarno" to BimNpcs.ramarno,
        )
    }

    /** A player's guardian room instance and the guardian woken in it. */
    private class Ruins(val region: Region, var guardian: Npc?)

    // transient: the guardian room instance (a Region) and its temp guardian; progress is the Perm
    // quest state, and entering at 30..119 builds a fresh room (logout sends the player OUTSIDE).
    private val ruins = HashMap<Int, Ruins>()

    override fun ScriptContext.startup() {
        JournalStages.register(BELOW_ICE_MOUNTAIN) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(BELOW_ICE_MOUNTAIN) {
            invAddOrDrop(objRepo, BimObjs.coins, REWARD_COINS)
            statAdvance(stats.mining, MINING_XP * xpMods.get(player, stats.mining))
        }
        onNpcOpLabel(npcTypes, BimNpcs.willow, "Talk-to") { talkWillow(it) }
        onNpcOpLabel(npcTypes, BimNpcs.checkal, "Talk-to") { talkCheckal(it) }
        onNpcOpLabel(npcTypes, BimNpcs.atlas, "Talk-to") { talkAtlas(it) }
        for (burntof in BimNpcs.burntofs) {
            onNpcOpLabel(npcTypes, burntof, "Talk-to") { talkBurntof(it) }
            // Outside the temple Burntof stands boxed in (no walkable neighbour): every op runs
            // from 2 tiles with line of sight (npc_barriers.tsv, NpcReachSweepTest).
            for (drink in BimObjs.drinks) {
                onOpNpcU(burntof, drink) { talkBurntof(it.npc) }
            }
        }
        onNpcOpLabel(npcTypes, BimNpcs.marley, "Talk-to") { talkMarley(it) }
        onOpNpcU(BimNpcs.marley, BimObjs.sandwich) { talkMarley(it.npc) }
        onNpcOpLabel(npcTypes, BimNpcs.cook, "Talk-to") { talkCook(it) }
        // Shared with Recipe for Disaster's breadcrumbs: the sandwich is the pair's fallback.
        with(SharedHeldUse) { register(BimObjs.knife, BimObjs.bread) { makeSandwich() } }
        // Any order works in OSRS (skilling's runner: knife on the meat did nothing).
        onOpHeldU(BimObjs.knife, BimObjs.cooked_meat) { makeSandwich() }
        onOpHeldU(BimObjs.bread, BimObjs.cooked_meat) { makeSandwich() }
        onLocOpLabel(locTypes, BimLocs.door, "Enter") { enterRuins() }
        onLocOpLabel(locTypes, BimLocs.exit, "Exit") {
            leaveRuins(player)
            telejump(OUTSIDE)
        }
        onLocOpLabel(locTypes, BimLocs.bag, "Investigate") { investigateBag() }
        onEvent<NpcKilledEvent> { guardianKilled(this) }
        onPlayerLogout { loggedOut(player) }
        onPlayerLogin { loginCheck(player) }
    }

    /**
     * Stage [STARTED] is the whole recruiting run; the Wiki snapshots walk it Checkal, Marley,
     * Burntof, so the journal follows the first recruit (in that order) not yet at the ruins.
     * `null`: the pins.
     */
    private fun journalStep(player: Player): Int? {
        if (player.questState(BELOW_ICE_MOUNTAIN) !in STARTED until RUINS_OPEN) return null
        val checkal = player.vars[BimVarBits.checkal]
        val marley = player.vars[BimVarBits.marley]
        val burntof = player.vars[BimVarBits.burntof]
        return when {
            checkal == 0 -> 2
            checkal == SENT -> 3
            checkal < RECRUITED -> 4
            marley == 0 -> 5
            marley == SENT -> 6
            marley < RECRUITED -> if (BimObjs.sandwich in player.inv) 8 else 7
            burntof == 0 -> 9
            burntof < RECRUITED -> 10
            else -> 11
        }
    }

    // QH sync: Quest Helper's 10 is Checkal/Atlas, 15 Marley/Burntof, 20-25 Willow at the ruins: all
    // of it is our STARTED (the recruits are the cache varbits), the stored value follows them.
    private val ProtectedAccess.state: Int
        get() = player.questState(BELOW_ICE_MOUNTAIN).let { if (it in STARTED until RUINS_OPEN) STARTED else it }

    private fun ProtectedAccess.recruit(varbit: VarBitType): Int = player.vars[varbit]

    private fun ProtectedAccess.setRecruit(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
        val stored = player.questState(BELOW_ICE_MOUNTAIN)
        if (stored !in STARTED until RUINS_OPEN) return
        val next =
            when {
                recruited() == BimVarBits.recruits.size -> ALL_RECRUITED
                recruit(BimVarBits.checkal) >= RECRUITED -> CHECKAL_RECRUITED
                else -> STARTED
            }
        if (next > stored) player.setQuestState(BELOW_ICE_MOUNTAIN, next)
    }

    private fun ProtectedAccess.recruited(): Int =
        BimVarBits.recruits.count { recruit(it) >= RECRUITED }

    /** "If this was (not) the last member..." after the current recruit is set to 40. */
    private fun ProtectedAccess.lastMemberHooks(): Map<String, () -> Boolean> {
        val last = { recruited() == BimVarBits.recruits.size }
        return mapOf(
            "If this was not the last member the player needed to recruit:" to { !last() },
            "If this was the last member the player needed to recruit:" to last,
            "If this was not the last member the player needed to convince:" to { !last() },
            "If this was the last member the player needed to convince:" to last,
        )
    }

    /* Willow */

    private suspend fun ProtectedAccess.talkWillow(npc: Npc) {
        var breakIn = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes." to {
                            when {
                                state == 0 -> player.setQuestState(BELOW_ICE_MOUNTAIN, STARTED)
                                player.questState(BELOW_ICE_MOUNTAIN) == ALL_RECRUITED -> breakIn = true
                            }
                        },
                    ),
            )
        when {
            state == 0 -> {
                val gated = player.isFeatureOn(Feature.QuestGates)
                if (gated && player.questPoints < REQUIRED_QP) {
                    startDialogue(npc) {
                        // authored: the optional quest-point gate (not on the Wiki)
                        chatNpc(
                            neutral,
                            "Come back when you've made more of a name for yourself. You'll " +
                                "need at least $REQUIRED_QP quest points.",
                        )
                    }
                    return
                }
                runQuestSection(npc, dialogue, "Talking to Willow", hooks)
            }
            // QH 20 goToDungeon: the last recruit wrote 20, Willow takes the team in (-> 30).
            player.questState(BELOW_ICE_MOUNTAIN) == ALL_RECRUITED -> {
                runQuestSection(npc, dialogue, "Talking to Willow (2)", hooks, speakers)
                if (breakIn && breakInScene()) {
                    player.setQuestState(BELOW_ICE_MOUNTAIN, RUINS_OPEN)
                    enterRuins()
                }
            }
            state == STARTED -> runQuestSection(npc, dialogue, "Talking to Willow again", hooks)
            state < COMPLETE -> {
                startDialogue(npc) {
                    // authored: Willow while the golem is undealt with (not on the Wiki)
                    chatNpc(angry, "What are you still doing out here? Deal with that thing!")
                }
                // authored: she sends you back in (a logout leaves the room and its guardian;
                // the entrance does the same), so the fight restarts (not on the Wiki)
                if (state == RUINS_OPEN) enterRuins()
            }
            else -> runQuestSection(npc, dialogue, "Willow", speakers = speakers)
        }
    }

    /* Checkal and Atlas */

    private suspend fun ProtectedAccess.talkCheckal(npc: Npc) {
        val checkal = BimVarBits.checkal
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has 99 Strength:" to {
                            player.baseStrengthLvl >= MAX_LEVEL
                        },
                        "If the player doesn't have 99 Strength:" to {
                            player.baseStrengthLvl < MAX_LEVEL
                        },
                    ) + lastMemberHooks(),
                actions =
                    mapOf(
                        "Show your strength by flexing your muscles." to {
                            anim(BimSeqs.flex)
                            setRecruit(checkal, RECRUITED)
                        },
                    ),
            )
        when {
            player.isQuestComplete(BELOW_ICE_MOUNTAIN) ->
                runQuestSection(npc, dialogue, "Checkal", speakers = speakers)
            state == 0 ->
                startDialogue(npc) {
                    val sir =
                        if (player.appearance.bodyType == constants.bodytype_a) "sir" else "miss"
                    mesbox("Checkal stares at you intensely.")
                    chatNpc(neutral, "You best not be here to start any trouble $sir.")
                    chatPlayer(neutral, "Wouldn't dream of it.")
                }
            recruit(checkal) == 0 -> {
                runQuestSection(npc, dialogue, "Talking to Checkal", hooks)
                setRecruit(checkal, SENT)
            }
            recruit(checkal) == SENT -> runQuestSection(npc, dialogue, "Talking to Checkal again")
            recruit(checkal) == TRAINED ->
                runQuestSection(npc, dialogue, CHECKAL_TRAINED, hooks)
            else -> runQuestSection(npc, dialogue, "Talking to Checkal at Ice Mountain")
        }
    }

    private suspend fun ProtectedAccess.talkAtlas(npc: Npc) {
        val checkal = BimVarBits.checkal
        if (state == 0 || recruit(checkal) != SENT) {
            startDialogue(npc) {
                val man = if (player.appearance.bodyType == constants.bodytype_a) "man" else "woman"
                chatNpc(neutral, "What do you want, little $man?")
                chatPlayer(neutral, "Nothing. Just though I'd try to strike up a conversation.")
                chatNpc(neutral, "Not now little one, I'm busy.")
                chatPlayer(neutral, "Okay then.")
            }
            return
        }
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "You have unlocked the flex emote!" to {
                            VarPlayerIntMapSetter.set(player, BimVarBits.emote_flex, 1)
                            setRecruit(checkal, TRAINED)
                            mes("You have unlocked the flex emote!")
                        },
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Atlas", hooks)
    }

    /* Burntof */

    private fun ProtectedAccess.drink(): ObjType? = BimObjs.drinks.firstOrNull { carries(it) }

    private suspend fun ProtectedAccess.talkBurntof(npc: Npc) {
        val burntof = BimVarBits.burntof
        var gave = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't got an alcoholic drink:" to { drink() == null },
                        "If the player doesn't have an alcoholic drink:" to { drink() == null },
                        "If the player has an alcoholic drink:" to { drink() != null },
                    ) + lastMemberHooks(),
                actions =
                    mapOf(
                        "You give Burntof the drink." to {
                            drink()?.let { invDel(inv, it) }
                            gave = true
                        },
                        "Tina comes over." to { setRecruit(burntof, RECRUITED) },
                    ),
            )
        // The drink is gone once given: Burntof joins even if the chat is closed (closed mid-chat).
        commitOnClose({ if (gave) setRecruit(burntof, RECRUITED) }) {
            when {
                player.isQuestComplete(BELOW_ICE_MOUNTAIN) ->
                    runQuestSection(npc, dialogue, "Burntof", speakers = speakers)
                state == 0 -> startDialogue(npc) { chatNpc(neutral, "Buy ush a drink.") }
                recruit(burntof) >= RECRUITED ->
                    runQuestSection(npc, dialogue, "Talking to Burntof at Ice Mountain")
                recruit(burntof) == 0 -> {
                    runQuestSection(npc, dialogue, "Talking to Burntof", hooks)
                    if (!gave) setRecruit(burntof, SENT)
                }
                else -> runQuestSection(npc, dialogue, BURNTOF_AGAIN, hooks)
            }
            if (gave) {
                runQuestSection(npc, dialogue, "Rock, paper, scissors", rpsHooks(), speakers)
            }
        }
    }

    /**
     * Burntof's best of three: the transcript's "[chosen sign]", "[losing sign]" (what the
     * player's sign beats; Burntof claims it) and "[sign that gets beaten by Burntof's]".
     */
    private fun rpsHooks(): SimpleQuestHooks {
        var chosen = "rock"
        fun beats(sign: String) =
            when (sign) {
                "rock" -> "scissors"
                "scissors" -> "paper"
                else -> "rock"
            }
        return SimpleQuestHooks(
            options =
                mapOf(
                    "Rock." to { chosen = "rock" },
                    "Paper." to { chosen = "paper" },
                    "Scissors." to { chosen = "scissors" },
                ),
            rewrites = {
                it.replace("[chosen sign]", chosen)
                    .replace("[losing sign]", beats(chosen))
                    .replace("[sign that gets beaten by Burntof's]", beats(beats(chosen)))
                    .replace("[winning sign]", beats(chosen))
            },
        )
    }

    /* Marley and the Blue Moon Inn cook */

    private suspend fun ProtectedAccess.talkMarley(npc: Npc) {
        val marley = BimVarBits.marley
        val hooks =
            SimpleQuestHooks(
                conditions = lastMemberHooks(),
                actions =
                    mapOf(
                        "You give the steak sandwich to Marley." to {
                            invDel(inv, BimObjs.sandwich)
                            setRecruit(marley, RECRUITED)
                        },
                    ),
            )
        when {
            player.isQuestComplete(BELOW_ICE_MOUNTAIN) ->
                runQuestSection(npc, dialogue, "Marley", speakers = speakers)
            state == 0 ->
                startDialogue(npc) {
                    chatPlayer(neutral, "Hello there!")
                    mesbox("He doesn't seem too interested in talking to you.")
                }
            recruit(marley) >= RECRUITED ->
                runQuestSection(npc, dialogue, "Talking to Marley at Ice Mountain")
            carries(BimObjs.sandwich) ->
                runQuestSection(npc, dialogue, "Returning to Marley", hooks)
            recruit(marley) == 0 -> {
                runQuestSection(npc, dialogue, "Talking to Marley", hooks)
                setRecruit(marley, SENT)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Marley again", hooks)
        }
    }

    private suspend fun ProtectedAccess.talkCook(npc: Npc) {
        val marley = BimVarBits.marley
        val section =
            when {
                state == 0 || recruit(marley) == 0 || recruit(marley) >= RECRUITED -> null
                carries(BimObjs.sandwich) -> COOK_AFTER
                recruit(marley) == SENT -> "Talking to the Cook"
                else -> "Talking to the cook again"
            }
        if (section == null) {
            startDialogue(npc) { chatNpc(neutral, "What do you want? I'm busy!") }
            return
        }
        runQuestSection(npc, dialogue, section)
        if (recruit(marley) == SENT) {
            setRecruit(marley, RECIPE)
        }
    }

    /** Knife on bread with cooked meat, once the cook has told the recipe (or after the quest). */
    private fun ProtectedAccess.makeSandwich() {
        val known =
            recruit(BimVarBits.marley) >= RECIPE || player.isQuestComplete(BELOW_ICE_MOUNTAIN)
        if (!known) {
            mes("Nothing interesting happens.")
            return
        }
        if (!carries(BimObjs.cooked_meat)) {
            mes("You need some cooked meat to make a steak sandwich.")
            return
        }
        invDel(inv, BimObjs.bread)
        invDel(inv, BimObjs.cooked_meat)
        invAdd(inv, BimObjs.sandwich)
        mes("You cut the bread and make a steak sandwich.")
    }

    /* The ruins */

    /** The crew opens the ruins and the guardian wakes (an instance of the guardian room). */
    private suspend fun ProtectedAccess.breakInScene(): Boolean =
        // An aborted scene leaves the player outside (Willow replays it), never in the live ruins.
        cutscenes.play(this, RUINS_TEMPLATE, returnTo = OUTSIDE) {
            val crew =
                listOf(
                    spawn(BimNpcs.cutscene_willow, INSIDE.translate(-1, 1)),
                    spawn(BimNpcs.cutscene_marley, INSIDE.translate(1, 1)),
                    spawn(BimNpcs.cutscene_checkal, INSIDE.translate(-1, 2)),
                    spawn(BimNpcs.cutscene_burntof, INSIDE.translate(1, 2)),
                )
            teleport(INSIDE)
            camMoveTo(INSIDE.translate(0, -2), height = 700)
            camLookAt(GUARDIAN_SPAWN, height = 300)
            fadeIn()
            for (member in crew) member.walkTo(GUARDIAN_SPAWN.translate(0, -4))
            delay(4)
            val guardian = spawn(BimNpcs.guardian_cutscene, GUARDIAN_SPAWN)
            guardian.faceTile(INSIDE)
            camShake(axis = 1, random = 2, amplitude = 10, rate = 30)
            delay(3)
            for (member in crew) member.walkTo(INSIDE)
            delay(3)
            for (member in crew) despawn(member)
            despawn(guardian)
            fadeOut()
            delay(2)
        }

    private suspend fun ProtectedAccess.enterRuins() {
        if (state < RUINS_OPEN) {
            mes("The entrance is blocked by rocks.")
            return
        }
        if (state >= COMPLETE) {
            telejump(INSIDE)
            return
        }
        leaveRuins(player)
        val region = regionRepo.add(RUINS_TEMPLATE)
        if (region == null) {
            // authored: no free instance space (not on the Wiki)
            mes("The ruins are too unstable to enter right now. Try again in a few seconds.")
            return
        }
        sealDoor(region)
        val room = Ruins(region, guardian = null)
        ruins[player.uid.packed] = room
        telejump(region.at(INSIDE))
        delay(1)
        if (state == RUINS_OPEN) {
            room.guardian = wakeGuardian(player, region.at(GUARDIAN_SPAWN))
        }
    }

    /** The instance's Big Door stays shut: the map's open pair out, the closed door in. */
    private fun sealDoor(region: Region) {
        for ((door, real) in OPEN_DOORS) {
            val loc = locRepo.findExact(region.at(real), door()) ?: continue
            locRepo.del(loc, Int.MAX_VALUE)
        }
        locRepo.add(
            region.at(DOOR),
            BimLocs.door_closed,
            Int.MAX_VALUE,
            LocAngle.West,
            LocShape.CentrepieceStraight,
        )
    }

    /** Forgets [player]'s room (the region frees itself once empty) and its guardian. */
    private fun leaveRuins(player: Player): Ruins? {
        val room = ruins.remove(player.uid.packed) ?: return null
        room.guardian?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        return room
    }

    private fun wakeGuardian(player: Player, at: CoordGrid): Npc {
        val guardian = Npc(npcTypes[BimNpcs.guardian], at)
        npcRepo.add(guardian, GUARDIAN_TICKS)
        guardian.opPlayer2(player, aiInteractions)
        return guardian
    }

    private fun guardianKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != BimNpcs.guardian.id) return
        val player = event.hero
        if (player.questState(BELOW_ICE_MOUNTAIN) != RUINS_OPEN) return
        ruins[player.uid.packed]?.guardian = null
        player.setQuestState(BELOW_ICE_MOUNTAIN, GUARDIAN_DEAD)
        player.mes("The Ancient Guardian crumbles. Willow left her bag behind in the panic...")
    }

    private fun loggedOut(player: Player) {
        val room = leaveRuins(player) ?: return
        if (inRoom(room, player.coords)) player.coords = OUTSIDE
    }

    /**
     * A stage 30..119 save on the live Camdozaal map (the room used to be the live map) goes
     * [OUTSIDE]. One stranded in a dead instance is CutsceneRestore's.
     */
    private fun loginCheck(player: Player) {
        val state = player.questState(BELOW_ICE_MOUNTAIN)
        if (state < RUINS_OPEN || state >= COMPLETE) return
        val coords = player.coords
        if (coords.level != 0 || coords.x !in CAMDOZAAL_X || coords.z !in CAMDOZAAL_Z) return
        PathingEntityCommon.teleport(player, collision, OUTSIDE)
    }

    private fun inRoom(room: Ruins, coords: CoordGrid): Boolean {
        val sw = room.region.southWest
        val ne = room.region.northEast
        return RegionRegistry.inWorkingArea(coords) &&
            coords.x in sw.x..ne.x &&
            coords.z in sw.z..ne.z
    }

    private suspend fun ProtectedAccess.investigateBag() {
        if (state != GUARDIAN_DEAD) {
            mes("The bag is empty.")
            return
        }
        runQuestSection(null, dialogue, "Finishing up", speakers = speakers)
        VarPlayerIntMapSetter.set(player, BimVarBits.claimed_reward, 1)
        completeQuest(BELOW_ICE_MOUNTAIN) // Rewards come from the reward hook.
        // The doors open: the same tile of the live map (its doors are the open pair).
        val room = leaveRuins(player) ?: return
        if (inRoom(room, player.coords)) telejump(room.region.real(player.coords))
    }

    companion object {
        const val STARTED = 10
        /** QH 15 (Checkal recruited: Marley and Burntof next) and 20 (the whole team: Willow). */
        const val CHECKAL_RECRUITED = 15
        const val ALL_RECRUITED = 20
        const val RUINS_OPEN = 30
        const val GUARDIAN_DEAD = 40
        const val COMPLETE = 120

        /* Recruit varbit values. */
        private const val SENT = 10
        private const val TRAINED = 20
        private const val RECIPE = 20
        private const val RECRUITED = 40

        private const val REQUIRED_QP = 16
        private const val MAX_LEVEL = 99
        private const val REWARD_COINS = 2000
        private const val MINING_XP = 1200.0
        private const val GUARDIAN_TICKS = 500

        private const val CHECKAL_TRAINED = "Talking to Checkal after completing Atlas' training"
        private const val BURNTOF_AGAIN = "Talking to Burntof again before he gets a beer"
        private const val COOK_AFTER =
            "Talking to the cook after managing to make yourself a Steak sandwich"

        /** Inside the ruins by the exit (bim_exit at 2951,5761), and outside the entrance. */
        val INSIDE = CoordGrid(2952, 5763, 0)
        val OUTSIDE = CoordGrid(2998, 3493, 0)
        val GUARDIAN_SPAWN = CoordGrid(2952, 5774, 0)

        /** The Big Door: the map's open pair (cache map), the closed door on the pair's origin. */
        val DOOR = CoordGrid(2951, 5780, 0)
        private val OPEN_DOORS =
            listOf(
                { BimLocs.door_open_left } to DOOR,
                { BimLocs.door_open_right } to CoordGrid(2954, 5780, 0),
            )

        /** Camdozaal's map squares (45..46 x 90..91: the ruins, the mine, the vault). */
        val CAMDOZAAL_X = 2880..3007
        val CAMDOZAAL_Z = 5760..5887

        /** The guardian room of Camdozaal (zones 368-370 x 720-723). */
        private val RUINS_TEMPLATE =
            RegionTemplate.create {
                copy(RUINS_ZONE_X, RUINS_ZONE_Z, 0) {
                    zoneWidth = 3
                    zoneLength = 4
                }
            }
        private const val RUINS_ZONE_X = 368
        private const val RUINS_ZONE_Z = 720

        /** [real] (in the guardian room's copied zones) inside this instance. */
        private fun Region.at(real: CoordGrid): CoordGrid = normal[real]

        /** The live-map tile of [instance] (the room is copied unrotated, so a fixed offset). */
        private fun Region.real(instance: CoordGrid): CoordGrid {
            val origin = at(INSIDE)
            return CoordGrid(
                INSIDE.x + instance.x - origin.x,
                INSIDE.z + instance.z - origin.z,
                INSIDE.level,
            )
        }

        val BELOW_ICE_MOUNTAIN =
            QuestDef(
                name = "Below Ice Mountain",
                varbit = { BimVarBits.bim },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("2,000 coins", "1,200 Mining XP", "Flex emote"),
                scrollObj = { BimObjs.sandwich },
                completionVars =
                    listOf(
                        // The Flex emote (unlocked mid-quest, training with Atlas).
                        CompletionVar({ BimVarBits.emote_flex }, 1),
                    ),
            )
    }
}

// Every cache ref Below Ice Mountain uses (re-check after the rev 243 cutover).

internal object BimNpcs : NpcReferences() {
    val willow = find("bim_willow")
    val checkal = find("bim_checkal")
    val atlas = find("bim_atlas")
    val burntof = find("bim_burntof")
    val burntofs = listOf(burntof, find("bim_burntof_nodrink"))
    val marley = find("bim_marley")
    val cook = find("fai_varrock_bluemoon_chef")
    val tina = find("bim_cutscene_tina")
    val ramarno = find("camzodaal_ramarno")
    val guardian = find("bim_golem_boss")
    val guardian_cutscene = find("bim_golem_guardian_cutscene")
    val cutscene_willow = find("bim_cutscene_willow")
    val cutscene_marley = find("bim_cutscene_marley")
    val cutscene_checkal = find("bim_cutscene_checkal")
    val cutscene_burntof = find("bim_cutscene_burntof")
}

internal object BimLocs : LocReferences() {
    /** The entrance multiloc (`bim_entrance`) shows this door from bim 30. */
    val door = find("bim_door")
    val exit = find("bim_exit")
    val door_closed = find("bim_ruins_door_closed")
    val door_open_left = find("bim_ruins_door_open_left")
    val door_open_right = find("bim_ruins_door_open_right")
    val bag = find("bim_willows_bag")
}

internal object BimObjs : ObjReferences() {
    val sandwich = find("bim_steak_sandwich")
    val knife = find("knife")
    val bread = find("bread")
    val cooked_meat = find("cooked_meat")
    val coins = find("coins")
    val drinks =
        listOf(
            find("beer"),
            find("asgarnian_ale"),
            find("dwarven_stout"),
            find("wizards_mind_bomb"),
        )
}

internal object BimSeqs : SeqReferences() {
    val flex = find("emote_flex")
}

internal object BimVarBits : VarBitReferences() {
    val bim = find("bim")
    val marley = find("bim_marley")
    val checkal = find("bim_checkal")
    val burntof = find("bim_burntof")
    val claimed_reward = find("bim_claimed_reward")
    val emote_flex = find("emote_flex")

    val recruits = listOf(marley, checkal, burntof)
}
