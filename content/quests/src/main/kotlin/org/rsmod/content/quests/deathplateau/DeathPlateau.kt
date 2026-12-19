package org.rsmod.content.quests.deathplateau

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Death Plateau (OSRS Wiki). Cache quest varp `death_equiproom`, end state 80 (the real OSRS values
 * Quest Helper reads):
 * - 10 Denulth (Burthorpe) needs the equipment room's combination: ask Eohric; 20 Eohric points to
 *   Harold, last night's guard, in the Toad and Chicken; 30 Harold won't talk: back to Eohric; 40
 *   Eohric tells of his weakness: an Asgarnian ale gets him talking; 50 gambling (dice) until he's
 *   out of money wins his IOU; 55 read the IOU: it holds the combination; 60 the five stone balls on
 *   the castle's mechanism (blue bottom-left, yellow bottom-right, red middle-left, purple
 *   middle-right, green top-right) open the equipment room.
 * - 70 Saba (hermit cave) and Tenzing the Sherpa: his climbing boots; Dunstan spikes them (an iron
 *   bar) if his son can join the Imperial Guard (Denulth's certificate); Tenzing, given the spiked
 *   boots, 10 bread and 10 trout, hands over the map of the secret way; Denulth takes the map and
 *   the combination (80): 1 QP, 3,000 Attack xp, steel claws.
 * - Server varp `dp_progress` (65793): bits 0-4 the balls placed, 5 IOU read, 6 Harold drunk, 7
 *   Tenzing's boots given, 8-15 Harold's money lost (coins); at 70 (OSRS has no values in between)
 *   16 Saba talked to, 17 the boots spiked, 18 Tenzing's map given.
 *
 * Simplified: the dice are a coin flip (Harold drunk: you always win), and walking up the trail is
 * not required before Denulth.
 */
class DeathPlateau
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DeathPlateau::class.java, "death_plateau") }

    override fun ScriptContext.startup() {
        JournalStages.register(DEATH_PLATEAU) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(DEATH_PLATEAU) {
            statAdvance(stats.attack, 3000.0 * xpMods.get(player, stats.attack))
            invAddOrDrop(objRepo, DpObjs.steel_claws)
        }
        with(QuestTalk) {
            register(npcTypes, DpNpcs.denulth, DEATH_PLATEAU, wants = { state < COMPLETE }) { talkDenulth(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            for (handIn in listOf(DpObjs.combination, DpObjs.iou, DpObjs.map)) {
                onOpNpcU(DpNpcs.denulth, handIn) { questTalk(it.npc, DpNpcs.denulth) }
            }
            register(npcTypes, DpNpcs.eohric, DEATH_PLATEAU, wants = { state in STARTED until COMPLETE }) {
                talkEohric(it)
            }
            register(npcTypes, DpNpcs.harold, DEATH_PLATEAU, wants = { state in EOHRIC until COMPLETE }) {
                talkHarold(it)
            }
            // The archer locked in the equipment room (Wiki transcript), once its door is open.
            register(npcTypes, DpNpcs.trapped_archer, DEATH_PLATEAU, wants = { state >= EQUIPMENT }) {
                runQuestSection(it, dialogue, "Talking to Archer upstairs in the equipment room")
            }
            register(npcTypes, DpNpcs.saba, DEATH_PLATEAU, wants = { state >= EQUIPMENT }) {
                runQuestSection(it, dialogue, "Talking to Saba")
                if (state == EQUIPMENT) setFlag(SABA_TALKED) // QH 70: sub-progress (was our 40 -> 50).
            }
            register(npcTypes, DpNpcs.tenzing, DEATH_PLATEAU, wants = { state == EQUIPMENT && hasFlag(SABA_TALKED) }) {
                talkTenzing(it)
            }
            for (handIn in listOf(DpObjs.bread, DpObjs.spiked_boots, DpObjs.trout)) {
                onOpNpcU(DpNpcs.tenzing, handIn) { questTalk(it.npc, DpNpcs.tenzing) }
            }
            register(npcTypes, DpNpcs.dunstan, DEATH_PLATEAU, wants = { state == EQUIPMENT && hasFlag(SABA_TALKED) }) {
                talkDunstan(it)
            }
            for (handIn in listOf(DpObjs.climbing_boots, DpObjs.certificate, DpObjs.iron_bar)) {
                onOpNpcU(DpNpcs.dunstan, handIn) { questTalk(it.npc, DpNpcs.dunstan) }
            }
        }
        onOpNpcU(DpNpcs.harold, DpObjs.ale) { talkHarold(it.npc) }
        for (cocktail in DpObjs.blurberries) onOpNpcU(DpNpcs.harold, cocktail) { talkHarold(it.npc) }
        onLocOpLabel(locTypes, DpLocs.harold_door, "Open") { haroldDoor(it) }
        onHeldOpLabel(objTypes, DpObjs.iou, "Read") { readIou() }
        for ((index, ball) in DpObjs.balls.withIndex()) {
            for (stone in DpLocs.mechanism) onOpLocU(stone, ball) { placeBall(index, it.loc.coords) }
        }
        onLocOpLabel(locTypes, DpLocs.equipment_door, "Open") { equipmentDoor(it) }
    }

    /**
     * The journal snapshot within a stage, from `dp_progress` and what you carry: at [ALE] a won
     * bet; at [EQUIPMENT] Saba, Tenzing's boots, Denulth's certificate, the spiked boots and the
     * map. The cave and the trail leave no trace (earliest step). `null`: the pins.
     */
    private fun journalStep(player: Player): Int? {
        val flags = player.vars[DpVarps.progress]
        val flag = { bit: Int -> (flags and (1 shl bit)) != 0 }
        val carried = { obj: ObjType -> obj in player.inv }
        return when (player.questState(DEATH_PLATEAU)) {
            ALE -> if (((flags shr LOST_SHIFT) and LOST_MASK) > 0) 8 else 7
            EQUIPMENT ->
                when {
                    flag(MAP_GIVEN) -> 18
                    flag(BOOTS_SPIKED) -> 17
                    carried(DpObjs.certificate) -> 16
                    flag(BOOTS_GIVEN) || carried(DpObjs.climbing_boots) -> 14
                    flag(SABA_TALKED) -> 12
                    else -> 10
                }
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DEATH_PLATEAU)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(DEATH_PLATEAU, value)
    }

    private fun ProtectedAccess.flags(): Int = player.vars[DpVarps.progress]

    private fun ProtectedAccess.hasFlag(bit: Int): Boolean = (flags() and (1 shl bit)) != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, DpVarps.progress, flags() or (1 shl bit))
    }

    private fun ProtectedAccess.haroldLost(): Int = (flags() shr LOST_SHIFT) and LOST_MASK

    private fun ProtectedAccess.setHaroldLost(value: Int) {
        val cleared = flags() and (LOST_MASK shl LOST_SHIFT).inv()
        VarPlayerIntMapSetter.set(player, DpVarps.progress, cleared or (value.coerceIn(0, LOST_MASK) shl LOST_SHIFT))
    }

    /* Denulth and Eohric */

    private suspend fun ProtectedAccess.talkDenulth(npc: Npc) {
        when {
            state == 0 -> {
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { if (state == 0) setState(STARTED) }))
                runQuestSection(npc, dialogue, "Talking to Denulth", hooks)
            }
            state < EQUIPMENT -> runQuestSection(npc, dialogue, "Talking to Denulth again")
            !hasFlag(MAP_GIVEN) && hasFlag(SABA_TALKED) && carries(DpObjs.climbing_boots) && !carries(DpObjs.certificate) -> {
                val hooks =
                    SimpleQuestHooks(boxes = mapOf("Denulth has given you a certificate." to { give(DpObjs.certificate); false }))
                runQuestSection(npc, dialogue, "Talking to Denulth after talking to Dunstan", hooks)
            }
            hasFlag(MAP_GIVEN) -> {
                val hasMap = carries(DpObjs.map)
                val hasCombination = carries(DpObjs.iou) || carries(DpObjs.combination)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have the map:" to { !hasMap },
                                "If the player has the map:" to { hasMap },
                                "If the player doesn't have the combination:" to { !hasCombination },
                                "If the player has the combination:" to { hasCombination },
                                "If the player has not turned in all the items:" to { !(hasMap && hasCombination) },
                                "If the player has turned in all the items:" to { hasMap && hasCombination },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Denulth after opening the equipment room and exploring the path", hooks)
                if (hasMap && hasCombination) {
                    invDel(inv, DpObjs.map)
                    if (carries(DpObjs.iou)) invDel(inv, DpObjs.iou) else invDel(inv, DpObjs.combination)
                    completeQuest(DEATH_PLATEAU) // Rewards come from the reward hook.
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to Denulth after opening the equipment room")
        }
    }

    private suspend fun ProtectedAccess.talkEohric(npc: Npc) {
        when (state) {
            STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Eohric")
                setState(EOHRIC)
            }
            EOHRIC -> runQuestSection(npc, dialogue, "Talking to Eohric again")
            HAROLD -> {
                runQuestSection(npc, dialogue, "Talking to Eohric after talking to Harold")
                setState(WEAKNESS) // QH 30 -> 40 (was: no change at our 30).
            }
            in WEAKNESS until EQUIPMENT ->
                runQuestSection(npc, dialogue, "Talking to Eohric again after learning Harold's weakness")
            else -> runQuestSection(npc, dialogue, "Talking to Eohric after opening the equipment room")
        }
    }

    /* Harold */

    private suspend fun ProtectedAccess.haroldDoor(door: BoundLocInfo) {
        if (state < EOHRIC) {
            runQuestSection(null, dialogue, "Trying to enter Harold's room before talking to Eohric")
            return
        }
        runQuestSection(null, dialogue, "Entering Harold's room", speakers = mapOf("Harold" to DpNpcs.harold))
        passThroughWall(door)
    }

    private suspend fun ProtectedAccess.talkHarold(npc: Npc) {
        if (state == EOHRIC) {
            runQuestSection(npc, dialogue, "Talking to Harold")
            setState(HAROLD)
            return
        }
        // Wiki: "you can get a new IOU (or Combination, depending if you've completed the dialogue from
        // reading the IOU) from Harold if you've lost it"; Denulth asks for it at the very end.
        if (state in IOU until COMPLETE && !carries(DpObjs.iou) && !carries(DpObjs.combination)) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If Harold is not drunk:" to { !hasFlag(DRUNK) },
                            "If Harold is drunk:" to { hasFlag(DRUNK) },
                            "If the player has not yet read the IOU:" to { !hasFlag(IOU_READ) },
                            "If the player has read the IOU:" to { hasFlag(IOU_READ) },
                        ),
                    boxes =
                        mapOf(
                            "Harold has given you an IOU scribbled on some paper." to { give(DpObjs.iou); false },
                            "Harold has given you the IOU, which you know is the combination." to {
                                give(DpObjs.combination)
                                false
                            },
                        ),
                )
            runQuestSection(npc, dialogue, "Talking to Harold after losing the IOU", hooks)
            return
        }
        // 30: he won't talk until Eohric names his weakness (40); after the equipment room, likewise.
        if (state !in WEAKNESS until EQUIPMENT) {
            runQuestSection(npc, dialogue, "Talking to Harold again")
            return
        }
        var gamble = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have an Asgarnian ale:" to { !carries(DpObjs.ale) },
                        "If the player has an Asgarnian ale:" to { carries(DpObjs.ale) },
                        "If the player does not have a Blurberry special:" to {
                            DpObjs.blurberries.none { carries(it) }
                        },
                    ),
                options = mapOf("Would you like to gamble?" to { gamble = true }),
                boxes =
                    mapOf(
                        "You give Harold an Asgarnian Ale." to {
                            invDel(inv, DpObjs.ale)
                            if (state == WEAKNESS) setState(ALE) // QH 40 -> 50 (was: no change at our 30).
                            false
                        },
                        "You give Harold a Blurberry Special." to {
                            val drink = DpObjs.blurberries.first { carries(it) }
                            invDel(inv, drink)
                            setFlag(DRUNK)
                            false
                        },
                    ),
            )
        if (carries(DpObjs.iou) || carries(DpObjs.combination)) {
            runQuestSection(
                npc,
                dialogue,
                if (hasFlag(DRUNK)) "Talking to Harold while still holding the IOU if Harold is drunk"
                else "Talking to Harold while still holding the IOU if Harold is not drunk",
            )
            return
        }
        val section =
            if (hasFlag(DRUNK)) "Talking to Harold after giving him a Blurberry special"
            else "Talking to Harold after learning his weakness"
        runQuestSection(npc, dialogue, section, hooks)
        if (gamble) gambleWith(npc)
    }

    private suspend fun ProtectedAccess.gambleWith(npc: Npc) {
        val bet = countDialog("How much do you want to bet?")
        val coins = invTotal(inv, objs.coins)
        if (bet <= 0 || bet > coins || bet > MAX_BET) {
            mes("That's not a bet Harold will take.")
            return
        }
        val drunk = hasFlag(DRUNK)
        val win = drunk || random.of(1, 2) == 1
        val lostBefore = haroldLost()
        val outOfMoney = win && lostBefore + bet >= HAROLD_PURSE
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If Harold is not drunk and Harold wins:" to { !drunk && !win },
                        "If Harold is not drunk and the player wins:" to { !drunk && win },
                        "If Harold is drunk:" to { drunk },
                        "If Harold still has money:" to { !outOfMoney },
                        "If Harold is out of money:" to { outOfMoney },
                    ),
                boxes =
                    mapOf(
                        "You give Harold his winnings." to { invDel(inv, objs.coins, bet); false },
                        "Harold has given you your winnings!" to { invAdd(inv, objs.coins, bet); false },
                        "Harold has given you some of your winnings!" to {
                            invAdd(inv, objs.coins, (HAROLD_PURSE - lostBefore).coerceAtLeast(1))
                            false
                        },
                        "Harold has given you an IOU scribbled on some paper." to {
                            give(DpObjs.iou)
                            if (state == ALE) setState(IOU) // QH 50 -> 55 (was: no change at our 30).
                            false
                        },
                    ),
            )
        runQuestSection(npc, dialogue, "Finishing a gamble", hooks)
        if (win) setHaroldLost(lostBefore + bet)
    }

    private fun ProtectedAccess.give(obj: org.rsmod.game.type.obj.ObjType) {
        if (!carries(obj)) invAddOrDrop(objRepo, obj)
    }

    private suspend fun ProtectedAccess.readIou() {
        runQuestSection(null, dialogue, "Reading the IOU")
        setFlag(IOU_READ)
        if (state == IOU) {
            setState(COMBINATION) // QH 55 -> 60 (was: a flag at our 30).
            // Authored: OSRS makes you lift a ball placed before the IOU was read and set it
            // again; the mechanism has no take-back here, so reading it completes the combination.
            if (allBallsPlaced()) completeCombination()
        }
    }

    /* The stone balls and the equipment room */

    private fun ProtectedAccess.allBallsPlaced(): Boolean = DpObjs.balls.indices.all { hasFlag(it) }

    private suspend fun ProtectedAccess.placeBall(index: Int, stone: CoordGrid) {
        if (state !in HAROLD until EQUIPMENT || hasFlag(index)) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        val spot = BALL_SPOTS[index]
        if (stone != spot) {
            mes("That doesn't seem to be the right place for this ball.")
            return
        }
        invDel(inv, DpObjs.balls[index])
        setFlag(index)
        mes("You place the stone ball on the mechanism.")
        // Wiki "Completing the ball combination": the last ball (IOU read) unlocks the door.
        if (state == COMBINATION && allBallsPlaced() && hasFlag(IOU_READ)) completeCombination()
    }

    private suspend fun ProtectedAccess.completeCombination() {
        // Before the chat: closing it must not leave the balls placed with the door still locked.
        setState(EQUIPMENT) // QH 60 -> 70: the stone balls in place (was our 30 -> 40).
        runQuestSection(null, dialogue, "Completing the ball combination")
    }

    private suspend fun ProtectedAccess.equipmentDoor(door: BoundLocInfo) {
        if (state >= EQUIPMENT) {
            passThroughWall(door)
            return
        }
        mes("The door is locked.")
    }

    /* Tenzing and Dunstan */

    private suspend fun ProtectedAccess.talkTenzing(npc: Npc) {
        val boots = carries(DpObjs.spiked_boots)
        val bread = invTotal(inv, DpObjs.bread) >= SUPPLIES
        val trout = invTotal(inv, DpObjs.trout) >= SUPPLIES
        when {
            !hasFlag(MAP_GIVEN) && !carries(DpObjs.climbing_boots) && !boots && !hasFlag(BOOTS_GIVEN) -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "Tenzing has given you his climbing boots." to {
                                    give(DpObjs.climbing_boots)
                                    setFlag(BOOTS_GIVEN)
                                    false
                                }
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Tenzing", hooks)
            }
            !hasFlag(MAP_GIVEN) && !carries(DpObjs.climbing_boots) && !boots && !spikedBootsBanked() -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "Tenzing has given you some climbing boots." to { give(DpObjs.climbing_boots); false }
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Tenzing without climbing or spiked boots", hooks)
            }
            !hasFlag(MAP_GIVEN) && (hasFlag(BOOTS_SPIKED) || boots) -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player is missing spiked boots, bread, and trout:" to { !boots && !bread && !trout },
                                "If the player is missing spiked boots and bread:" to { !boots && !bread && trout },
                                "If the player is missing spiked boots and trout:" to { !boots && bread && !trout },
                                "If the player is missing bread and trout:" to { boots && !bread && !trout },
                                "If the player is missing spiked boots:" to { !boots && bread && trout },
                                "If the player is missing bread:" to { boots && !bread && trout },
                                "If the player is missing trout:" to { boots && bread && !trout },
                            ),
                        boxes =
                            mapOf(
                                // The hand-overs are taken with the map (one box), so a chat closed between
                                // the lines doesn't leave Tenzing without his boots and supplies.
                                "You give Tenzing the Spiked boots." to { false },
                                "You give Tenzing the loaves of bread and the cooked trout." to { false },
                                "Tenzing has given you a map of the secret way!" to {
                                    invDel(inv, DpObjs.spiked_boots)
                                    invDel(inv, DpObjs.bread, SUPPLIES)
                                    invDel(inv, DpObjs.trout, SUPPLIES)
                                    give(DpObjs.map)
                                    setFlag(MAP_GIVEN) // QH 70: sub-progress (was our 60 -> 70).
                                    false
                                },
                            ),
                    )
                runQuestSection(npc, dialogue, "Talking to Tenzing while holding climbing or spiked boots", hooks)
            }
            hasFlag(MAP_GIVEN) && !carries(DpObjs.map) -> {
                runQuestSection(npc, dialogue, "Talking to Tenzing after losing the map")
                give(DpObjs.map)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Tenzing before fixing the boots")
        }
    }

    /** Wiki: no new pair while one is in the bank (Dunstan "will also hint that you already own a pair"). */
    private fun ProtectedAccess.spikedBootsBanked(): Boolean =
        player.invMap[invs.bank]?.let { DpObjs.spiked_boots in it } == true

    /** Dunstan's swap: the boots and an iron bar (and the certificate, if you still have it). */
    private fun ProtectedAccess.takeSpikedBoots() {
        if (carries(DpObjs.certificate)) invDel(inv, DpObjs.certificate)
        invDel(inv, DpObjs.climbing_boots)
        invDel(inv, DpObjs.iron_bar)
        give(DpObjs.spiked_boots)
        setFlag(BOOTS_SPIKED) // QH 70: sub-progress (was our 50 -> 60).
    }

    private suspend fun ProtectedAccess.talkDunstan(npc: Npc) {
        when {
            carries(DpObjs.certificate) -> {
                val ready = carries(DpObjs.climbing_boots) && carries(DpObjs.iron_bar)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has the boots and an iron bar:" to { ready },
                                "If the player has neither climbing boots nor iron bar:" to {
                                    !carries(DpObjs.climbing_boots) && !carries(DpObjs.iron_bar)
                                },
                                "If the player does not have the climbing boots:" to { !carries(DpObjs.climbing_boots) },
                                "If the player does not have an iron bar:" to { !carries(DpObjs.iron_bar) },
                            ),
                        boxes =
                            mapOf(
                                // Wiki: the certificate is always taken here. With the boots and bar it goes
                                // with the swap box instead (one box), so a chat closed between the two
                                // lines doesn't leave Dunstan without his certificate.
                                "You give Dunstan the certificate." to {
                                    if (!ready) invDel(inv, DpObjs.certificate)
                                    false
                                },
                                "Dunstan has given you the spiked boots." to { takeSpikedBoots(); false },
                            ),
                    )
                runQuestSection(npc, dialogue, "Talking to Dunstan while holding the certificate", hooks)
            }
            // Lost after he spiked them: he has the certificate already, so only the boots and a bar.
            hasFlag(BOOTS_SPIKED) && !hasFlag(MAP_GIVEN) && !carries(DpObjs.spiked_boots) && !spikedBootsBanked() -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has neither climbing boots nor iron bar:" to {
                                    !carries(DpObjs.climbing_boots) && !carries(DpObjs.iron_bar)
                                },
                                "If the player does not have the climbing boots:" to { !carries(DpObjs.climbing_boots) },
                                "If the player does not have an iron bar:" to { !carries(DpObjs.iron_bar) },
                            ),
                        boxes = mapOf("Dunstan has given you the spiked boots." to { takeSpikedBoots(); false }),
                    )
                runQuestSection(npc, dialogue, "Talking to Dunstan before getting the spiked boots", hooks)
            }
            hasFlag(BOOTS_SPIKED) -> runQuestSection(npc, dialogue, "Talking to Dunstan after getting the spiked boots")
            else -> runQuestSection(npc, dialogue, "Talking to Dunstan")
        }
    }

    companion object {
        // Real OSRS values (Quest Helper DeathPlateau; endstate 80). Ryan unstarted: no migration.
        const val STARTED = 10 // Ask Eohric.
        const val EOHRIC = 20 // Talk to Harold.
        const val HAROLD = 30 // Talk to Eohric again.
        const val WEAKNESS = 40 // Harold, with an Asgarnian ale.
        const val ALE = 50 // Blurberry special and the gamble.
        const val IOU = 55 // Read the IOU.
        const val COMBINATION = 60 // Place the stone balls.
        const val EQUIPMENT = 70 // Saba, Tenzing, Dunstan, Denulth (sub-progress: dp_progress bits).
        const val COMPLETE = 80

        private const val IOU_READ = 5
        private const val DRUNK = 6
        private const val BOOTS_GIVEN = 7
        private const val LOST_SHIFT = 8
        private const val LOST_MASK = 0xFF
        private const val SABA_TALKED = 16
        private const val BOOTS_SPIKED = 17
        private const val MAP_GIVEN = 18
        private const val HAROLD_PURSE = 200
        private const val MAX_BET = 1000
        private const val SUPPLIES = 10

        /** Ball spots on the mechanism (2894-2895,3562-3564): red, blue, yellow, purple, green. */
        private val BALL_SPOTS =
            listOf(
                CoordGrid(2894, 3563, 0),
                CoordGrid(2894, 3562, 0),
                CoordGrid(2895, 3562, 0),
                CoordGrid(2895, 3563, 0),
                CoordGrid(2895, 3564, 0),
            )

        val DEATH_PLATEAU =
            QuestDef(
                name = "Death Plateau",
                varp = { DpVarps.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("3,000 Attack XP", "Steel claws", "The ability to make claws"),
                scrollObj = { DpObjs.steel_claws },
                listRow = "quest_deathplateau",
            )
    }
}

// Every cache ref Death Plateau uses (re-check after cache updates).

internal object DpNpcs : NpcReferences() {
    val denulth = find("death_ig_commander")
    val eohric = find("death_headservant")
    val harold = find("death_guard_equiproom")
    val trapped_archer = find("death_archer_trapped")
    val saba = find("death_hermit")
    val tenzing = find("death_sherpa")
    val dunstan = find("death_smithy")
}

internal object DpLocs : LocReferences() {
    val harold_door = find("death_harold_door")
    val equipment_door = find("death_castledoor")
    val mechanism = listOf(find("death_stone_mechanism_corner"), find("death_stone_mechanism_side"))
}

internal object DpObjs : ObjReferences() {
    val ale = find("asgarnian_ale")
    val blurberries = listOf(find("blurberry_special"), find("premade_blurberry_special"))
    val iou = find("death_iou")
    val combination = find("death_combination")
    val map = find("death_secretwaymap")
    val climbing_boots = find("death_climbingboots")
    val spiked_boots = find("death_spikedboots")
    val certificate = find("death_entrancecert")
    val iron_bar = find("iron_bar")
    val bread = find("bread")
    val trout = find("trout")
    val steel_claws = find("steel_claws")

    /** red, blue, yellow, purple, green. */
    val balls =
        listOf(
            find("death_cannonball_red"),
            find("death_cannonball_blue"),
            find("death_cannonball_yellow"),
            find("death_cannonball_purple"),
            find("death_cannonball_green"),
        )
}

internal object DpVarps : VarpReferences() {
    val quest = find("death_equiproom")

    /** Server varp (65793): see [DeathPlateau]. */
    val progress = find("dp_progress")
}

internal object DpVarpBuilds : VarpBuilder() {
    init {
        build("dp_progress")
    }
}
