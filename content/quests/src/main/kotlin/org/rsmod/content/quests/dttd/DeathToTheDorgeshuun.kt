package org.rsmod.content.quests.dttd

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.config.refs.BaseInvs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocApLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.losttribe.LtVarBits
import org.rsmod.content.quests.tearsofguthix.TearsMinigame
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix.Companion.TEARS_OF_GUTHIX
import org.rsmod.content.quests.tearsofguthix.TogLocs
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Death to the Dorgeshuun (OSRS Wiki "Death to the Dorgeshuun", its quick guide and
 * Transcript:Death to the Dorgeshuun; Transcript:Mistag, Transcript:Kazgar). States are the real
 * `dttd_main` values (Quest Helper DeathToTheDorgeshuun: 0-12, 13 complete).
 *
 * Built so far (WIP, the quest does not ship until a start-to-finish playthrough):
 * - Mistag's and Kazgar's own talk once The Lost Tribe is done: Mistag buys unnoted iron (13.6
 *   each, rounded down) and silver ore (60), and both walk you through the tunnels ("Follow":
 *   between Kazgar by the Lumbridge cellar and Mistag in the mines).
 * - Mistag's favour starts the quest (1); Zanik waits in the castle cellar (`dttd_zanik_in_cellar`
 *   shows her): meeting her (2), then two full sets of H.A.M. robes (shirt, robe, hood, cloak,
 *   gloves, boots, badge): she takes one set and the tour starts (3).
 * - The tour of Lumbridge (3): Zanik follows you (persisted over a relog; a teleport or "I need to
 *   do something else" sends her back to the cellar, where "Yes." resumes it). The cache's tour
 *   flags: the Duke, Father Aereck and any man or woman (Talk-to while she is with you), the
 *   general store, and walking near goblins and out of the castle (a per-tick check while she
 *   follows). Once the Duke, a citizen, the priest, the goblins and the shop are seen she tells
 *   you about her mark (4).
 */
class DeathToTheDorgeshuun
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val followers: Followers,
    private val npcRepo: NpcRepository,
    private val shops: Shops,
    private val spawns: TempSpawns,
    private val collision: CollisionFlagMap,
    private val objTypes: ObjTypeList,
    private val tears: TearsMinigame,
    private val launcher: ProtectedAccessLauncher,
    private val xpMods: XpModifiers,
    private val hamGuards: HamStoreroomGuards,
    private val sigmundFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "dttd") }
    private val mistagTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "mistag") }
    private val kazgarTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "kazgar") }
    private val dartogTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "dartog") }
    private val johanhusTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "johanhus") }
    private val sigmundTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "sigmund") }
    private val hamGuardTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "ham_guard") }
    private val jimmyTalk by lazy { QuestDialogue.load(DeathToTheDorgeshuun::class.java, "jimmy_the_chisel") }

    override fun ScriptContext.startup() {
        // Wiki Rewards: 2,000 Thieving and 2,000 Ranged xp (the real ending and ::questcomplete).
        QuestRewards.register(DTTD) {
            statAdvance(stats.thieving, REWARD_XP * xpMods.get(player, stats.thieving))
            statAdvance(stats.ranged, REWARD_XP * xpMods.get(player, stats.ranged))
        }
        with(QuestTalk) {
            for (mistag in DttdNpcs.mistags) {
                register(npcTypes, mistag, DTTD, wants = { state == 0 && player.isQuestComplete(LOST_TRIBE) }) {
                    offerFavour(it)
                }
                default(npcTypes, mistag) { mistagStandard(it) }
            }
            for (kazgar in DttdNpcs.kazgars) default(npcTypes, kazgar) { kazgarStandard(it) }
            default(npcTypes, DttdNpcs.dartog) { dartogStandard(it) }
            default(npcTypes, DttdNpcs.zanik_marked) { zanikCellar(it) }
            default(npcTypes, DttdNpcs.zanik_follower) { zanikTour(it) }
            register(npcTypes, DttdNpcs.duke, DTTD, wants = { zanikNear(player) }) { tourDuke(it) }
            register(npcTypes, DttdNpcs.aereck, DTTD, wants = { zanikNear(player) }) { tourAereck(it) }
        }
        // Men, women and the general store already have their own Talk-to scripts: claim it only
        // while Zanik is with you on the tour (as clue steps do).
        OpInterceptors.register(TourTalk())
        with(QuestTalk) {
            for (guard in DttdNpcs.ham_guards) {
                register(npcTypes, guard, DTTD, wants = { zanikInHideout(player) || state == ZANIK_KILLED }) { hamGuard(it) }
                default(npcTypes, guard) { hamGuardStandard(it) }
            }
            register(npcTypes, DttdNpcs.johanhus, DTTD, wants = { zanikInHideout(player) || state == ZANIK_KILLED }) {
                hamJohanhus(it)
            }
            register(npcTypes, DttdNpcs.jimmy, DTTD, wants = { state == ZANIK_KILLED }) {
                runQuestSection(it, dialogue, "Talking to Jimmy the Chisel")
            }
            default(npcTypes, DttdNpcs.jimmy) { runQuestSection(it, jimmyTalk, "Standard dialogue") }
            register(npcTypes, DttdNpcs.sigmund_ham, DTTD, wants = { zanikInHideout(player) }) { hamSigmund(it) }
            default(npcTypes, DttdNpcs.zanik_follower_ham) { zanikTour(it) }
            // Their own Wiki transcripts when Zanik isn't with you (no other quest's default).
            default(npcTypes, DttdNpcs.johanhus) { runQuestSection(it, johanhusTalk, "Standard dialogue") }
            default(npcTypes, DttdNpcs.sigmund_ham) { runQuestSection(it, sigmundTalk, "After The Lost Tribe") }
        }
        onLocOpLabel(locTypes, DttdLocs.trapdoor_closed, "Pick-lock") { pickTrapdoor() }
        onLocOpLabel(locTypes, DttdLocs.trapdoor_open, "Climb-down") { enterStoreroom() }
        onLocOpLabel(locTypes, DttdLocs.storeroom_ladder, "Climb-up") { leaveStoreroom() }
        for (crack in listOf(DttdLocs.crack)) onLocOpLabel(locTypes, crack, "Squeeze-through") { squeeze(it) }
        for ((i, guard) in DttdNpcs.stealth_guards.withIndex()) {
            with(QuestTalk) { default(npcTypes, guard) { talkStealthGuard(i, it) } }
            // Wiki: they stand at their posts (the side you talk from matters). The third's patrol
            // and the fourth's chase are explicit walks, so none of them wanders. CI 48226508669:
            // guard 1 wandered off 2570,5189 and the talk came from the wrong side.
            org.rsmod.game.entity.npc.NpcWanderRules.setWanderRange(guard.id, 0)
        }
        OpInterceptors.register(ListenDoor())
        OpInterceptors.register(HamReturn())
        onLocOpLabel(locTypes, DttdLocs.trapdoor_closed, "Open") {
            mes("The trapdoor is locked.") // Authored (not Wiki).
        }
        // Stage 6-8: the cell, Zanik's body, Juna and the tears.
        onLocOpLabel(locTypes, DttdLocs.prison_door, "Pick-lock") { pickCell() }
        onLocOpLabel(locTypes, DttdLocs.prison_door, "Open") {
            mes("The door is locked.") // Authored (not Wiki).
        }
        onLocOpLabel(locTypes, DttdLocs.zanik_body, "Inspect") { inspectZanik() }
        for (label in listOf("Drop", "Destroy")) {
            if (objTypes[DttdObjs.dead_zanik].iop.any { it.equals(label, ignoreCase = true) }) {
                onHeldOpLabel(objTypes, DttdObjs.dead_zanik, label) { runQuestSection(null, dialogue, "Attempting to drop Zanik's body") }
            }
        }
        OpInterceptors.register(JunaTalk())
        // Stage 9-13: the water mill.
        onLocOpLabel(locTypes, DttdLocs.empty_crate, "Search") { searchEmptyCrate() }
        for (crate in DttdLocs.parts_crates) {
            onLocOpLabel(locTypes, crate, "Search") { searchPartsCrate() }
            // Crates stacked against the storeroom wall (2004,5081) fail the walk reach: search from beside.
            onLocApLabel(locTypes, crate, "Search") { searchPartsCrate() }
        }
        onLocOpLabel(locTypes, DttdLocs.mill_trapdoor_closed, "Open") {
            mes("The trapdoor won't budge.") // Authored (not Wiki): it opens once the parts arrive (7).
        }
        onLocOpLabel(locTypes, DttdLocs.mill_trapdoor_open, "Go-down") { enterMill() }
        onLocOpLabel(locTypes, DttdLocs.mill_ladder, "Climb-up") { leaveMill() }
        onLocOpLabel(locTypes, DttdLocs.drill, "Smash") { smashDrill() }
        onLocOpLabel(locTypes, DttdLocs.tunnel_blocked, "Unblock") { unblockTunnel() }
        onLocOpLabel(locTypes, DttdLocs.tunnel_mill_open, "Squeeze-through") { telejump(TUNNEL_MINE_SIDE) }
        onLocOpLabel(locTypes, DttdLocs.tunnel_mine_open, "Squeeze-through") { telejump(TUNNEL_MILL_SIDE) }
        with(QuestTalk) {
            default(npcTypes, DttdNpcs.delivery_dwarf) { talkDwarf(it) }
            default(npcTypes, DttdNpcs.zanik_showdown) { zanikShowdown(it) }
        }
        // His prayer is the spec's prayer_switch (in_a_row 1, his line per style); [zanikJoins] locks it on ranged.
        sigmundFight.start(this, "sigmund")
        followers.persist(ZANIK_KEY, DttdNpcs.zanik_follower) { wantsZanik(it) }
        onPlayerLogin {
            syncLostTribeAfter(player)
            if (inStoreroom(player.coords)) hamGuards.spawn(player)
            // A logout despawns the guards (temp spawns), and a login inside the storeroom doesn't come
            // through the trapdoor: put back the ones not yet killed (diag c65524376: after a relog guard
            // 4 was gone for good). At login, not per tick: a later respawn churned them at their posts.
            if (player.questState(DTTD) == STOREROOM && inStoreroom(player.coords)) {
                spawnGuards(player)
                loginGrace[player] = player.currentMapClock + LOGIN_GRACE_TICKS
            }
            if (wantsZanik(player)) player.timer(DttdTimers.tour, 1)
            // Wiki: "If you for some reason die with Zanik, she will spawn again at the H.A.M hideout."
            if (
                player.questState(DTTD) == ZANIK_KILLED &&
                    player.vars[DttdVarbits.zanik_corpse] == 0 &&
                    invTotalOf(player, DttdObjs.dead_zanik) == 0
            ) {
                VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_corpse, 1)
            }
        }
        onPlayerTimer(DttdTimers.tour) { tourTick() }
        // Using a robe piece on Zanik runs the same conversation as Talk-to (the hand-in).
        onOpNpcU(DttdNpcs.zanik_marked) { zanikCellar(it.npc) }
        for (mistag in DttdNpcs.mistags) onNpcOpLabel(npcTypes, mistag, "Follow") { toKazgar() }
        for (mistag in DttdNpcs.mistags) onNpcOpLabel(npcTypes, mistag, "Cellar") { toKazgar() }
        for (kazgar in DttdNpcs.kazgars) onNpcOpLabel(npcTypes, kazgar, "Follow") { toMistag() }
        for (kazgar in DttdNpcs.kazgars) onNpcOpLabel(npcTypes, kazgar, "Mines") { toMistag() }
        // The water wheel tunnel opens with the quest's end (Wiki rewards: Dartog guards it).
        for (guide in DttdNpcs.mistags + DttdNpcs.kazgars) onNpcOpLabel(npcTypes, guide, "Watermill") { toWatermill() }
        onNpcOpLabel(npcTypes, DttdNpcs.dartog, "Mines") { telejump(DARTOG_TO_MISTAG) }
        onNpcOpLabel(npcTypes, DttdNpcs.dartog, "Cellar") { telejump(DARTOG_TO_CELLAR) }
        // Dorgesh-Kaan's door in the mines opens with the quest's end (Wiki rewards). The city side
        // (the bone door) is a plain data transport back here.
        for (door in DttdLocs.city_doors) onLocOpLabel(locTypes, door, "Open") { enterCity() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DTTD)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DTTD, value)

    // ------------------------------------------------------------------ Mistag and Kazgar

    private suspend fun ProtectedAccess.offerFavour(npc: Npc) {
        var lead: CoordGrid? = null
        // The favour's menu also lists Mistag's own questions (no branch in the quest transcript):
        // they run his Transcript:Mistag replies. "Yes." starts the quest at once: the transcript
        // returns to the menu afterwards, so closing it there must not lose the start.
        val hooks =
            WithBranches(
                base = SimpleQuestHooks(options = mapOf("Yes." to { acceptFavour() })),
                other = mistagTalk,
                section = "Standard dialogue",
                labels = STANDARD_MISTAG.toSet(),
                otherHooks = mistagHooks { lead = it },
            )
        runQuestSection(npc, dialogue, "Talking to Mistag", hooks)
        lead?.let { telejump(it) }
    }

    private fun ProtectedAccess.acceptFavour() {
        if (state != 0) return
        setState(STARTED)
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 1)
    }

    private suspend fun ProtectedAccess.mistagStandard(npc: Npc) {
        var lead: CoordGrid? = null
        runQuestSection(npc, mistagTalk, "Standard dialogue", mistagHooks { lead = it })
        lead?.let { telejump(it) }
    }

    private fun ProtectedAccess.mistagHooks(lead: (CoordGrid) -> Unit): SimpleQuestHooks {
        val ore = sellableOre()
        val price = orePrice(ore)
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has no unnoted iron or silver ore in their inventory:" to { ore.isEmpty() },
                    "If the player has unnoted iron or silver ore in their inventory:" to { ore.isNotEmpty() },
                ),
            options =
                mapOf(
                    "Okay" to { sellOre(ore, price) },
                    "Can you show me the way out of the mines?" to { lead(MISTAG_TO_KAZGAR) },
                    "Can you show me the way to the water mill cellar?" to { lead(WATERMILL_TUNNEL) },
                ),
            rewrites = { it.replace("[X]", price.toString()) },
            // Dartog's water wheel tunnel comes with the quest's end.
            visibility = mapOf("Can you show me the way to the water mill cellar?" to { player.isQuestComplete(DTTD) }),
        )
    }

    private fun ProtectedAccess.sellableOre(): List<Pair<ObjType, Int>> =
        listOf(DttdObjs.iron_ore, DttdObjs.silver_ore).map { it to invTotal(inv, it) }.filter { it.second > 0 }

    /** Wiki (Mistag): 13.6 coins per iron ore, 60 per silver ore (80% of value). */
    private fun orePrice(ore: List<Pair<ObjType, Int>>): Int =
        ore.sumOf { (obj, count) -> if (obj == DttdObjs.iron_ore) count * 136 / 10 else count * 60 }

    private fun ProtectedAccess.sellOre(ore: List<Pair<ObjType, Int>>, price: Int) {
        for ((obj, count) in ore) invDel(inv, obj, count)
        // Wiki: the coins drop to the ground when there is no room.
        invAddOrDrop(objRepo, DttdObjs.coins, price)
    }

    private suspend fun ProtectedAccess.kazgarStandard(npc: Npc) {
        var lead: CoordGrid? = null
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Can you show me the way to the mines?" to { lead = KAZGAR_TO_MISTAG },
                        "Can you show me the way to the water mill cellar?" to { lead = WATERMILL_TUNNEL },
                    ),
                visibility = mapOf("Can you show me the way to the water mill cellar?" to { player.isQuestComplete(DTTD) }),
            )
        runQuestSection(npc, kazgarTalk, "Standard dialogue", hooks)
        lead?.let { telejump(it) }
    }

    private fun ProtectedAccess.toMistag() = telejump(KAZGAR_TO_MISTAG)

    private fun ProtectedAccess.toKazgar() = telejump(MISTAG_TO_KAZGAR)

    private suspend fun ProtectedAccess.enterCity() {
        if (!player.isQuestComplete(DTTD)) {
            // Transcript "Trying to enter Dorgesh-Kaan": with Zanik along, the door's guard turns you away.
            if (zanik(player) != null) {
                val guard = npcRepo.findAll(ZoneKey.from(player.coords), 1).firstOrNull { it.type.id == DttdNpcs.city_guard.id }
                val speakers = zanikSpeaker + ("Cave goblin guard" to DttdNpcs.city_guard)
                runQuestSection(guard, dialogue, "Trying to enter Dorgesh-Kaan", speakers = speakers)
                return
            }
            mes("The door is locked.") // Authored (not Wiki).
            return
        }
        telejump(CITY_ENTRANCE)
    }

    private fun ProtectedAccess.toWatermill() {
        if (!player.isQuestComplete(DTTD)) {
            mes("The way to the water mill is still blocked.") // Authored (not Wiki).
            return
        }
        telejump(WATERMILL_TUNNEL)
    }

    /** Dartog, by the water wheel tunnel once the quest is done (Transcript:Dartog). */
    private suspend fun ProtectedAccess.dartogStandard(npc: Npc) {
        var lead: CoordGrid? = null
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Can you show me the way to the mines?" to { lead = DARTOG_TO_MISTAG },
                        "Can you show me the way to Lumbridge Castle cellar?" to { lead = DARTOG_TO_CELLAR },
                    ),
            )
        runQuestSection(npc, dartogTalk, "Standard dialogue", hooks)
        lead?.let { telejump(it) }
    }

    // ------------------------------------------------------------------ Zanik in the cellar

    private fun ProtectedAccess.hasTwoSets(): Boolean = DttdObjs.ham_set.all { invTotal(inv, it) >= 2 }

    private suspend fun ProtectedAccess.zanikCellar(npc: Npc) {
        when {
            state == STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Zanik")
                setState(MET_ZANIK)
            }
            state == MET_ZANIK && !hasTwoSets() -> runQuestSection(npc, dialogue, "Talking to Zanik without two sets of HAM robes")
            state == MET_ZANIK -> {
                var took = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("If the player has a follower with them" to { followers.has(player) }),
                        actions =
                            mapOf(
                                "Zanik takes a set of H.A.M. robes from you." to {
                                    if (hasTwoSets()) {
                                        for (piece in DttdObjs.ham_set) invDel(inv, piece, 1)
                                        took = true
                                    }
                                }
                            ),
                    )
                runQuestSection(npc, dialogue, "Talking to Zanik with two sets of HAM robes", hooks)
                if (took) {
                    setState(TOUR)
                    VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 0)
                    resumeTour()
                }
            }
            state == ZANIK_STORY || state == MILL -> {
                var go = false
                val hooks = SimpleQuestHooks(options = mapOf("Let's go!" to { go = true }))
                // The transcript's later "Talking to Zanik" headings (after her revival; the tour is (2)).
                val section = if (state == ZANIK_STORY) "Talking to Zanik (3)" else "Talking to Zanik after dismissing her (2)"
                runQuestSection(npc, dialogue, section, hooks)
                if (go) {
                    if (state == ZANIK_STORY) setState(MILL)
                    resumeTour()
                }
            }
            else -> {
                var resume = false
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { resume = true }))
                val section =
                    if (state == TOLD_MARK) "Talking to Zanik in the Lumbridge cellar" else "Talking to Zanik after dismissing her"
                runQuestSection(npc, dialogue, section, hooks)
                if (resume) resumeTour()
            }
        }
    }

    // ------------------------------------------------------------------ The tour of Lumbridge

    private fun Player.flag(varbit: org.rsmod.game.type.varbit.VarBitType): Boolean = vars[varbit] != 0

    private fun Player.setFlag(varbit: org.rsmod.game.type.varbit.VarBitType) =
        VarPlayerIntMapSetter.set(this, varbit, 1)

    /** Zanik should be following [player] (the tour and the walk to the H.A.M. lair). */
    private fun wantsZanik(player: Player): Boolean =
        ((player.questState(DTTD) in TOUR..STOREROOM || player.questState(DTTD) == MILL) &&
            player.vars[DttdVarbits.zanik_in_cellar] == 0 && !hasCrate(player))

    private fun zanik(player: Player): Npc? = followers.active(player, ZANIK_KEY)

    /** On the tour with Zanik next to you (she joins the conversation). */
    private fun zanikNear(player: Player): Boolean {
        if (player.questState(DTTD) != TOUR) return false
        val zanik = zanik(player) ?: return false
        return zanik.coords.level == player.coords.level && zanik.coords.chebyshevDistance(player.coords) <= NEAR
    }

    private fun tourDone(player: Player): Boolean =
        DttdVarbits.required.all { player.flag(it) }

    private fun ProtectedAccess.resumeTour() {
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 0)
        followers.start(player, ZANIK_KEY, DttdNpcs.zanik_follower)
        lastSeen.remove(player)
        timer(DttdTimers.tour, 1)
    }

    /** Zanik goes back to the castle cellar (dismissed, or a teleport: Wiki walkthrough). */
    private fun ProtectedAccess.sendZanikToCellar() {
        followers.stop(player, ZANIK_KEY)
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 1)
        lastSeen.remove(player)
        clearTimer(DttdTimers.tour)
    }

    private val zanikSpeaker: Map<String, NpcType>
        get() = mapOf("Zanik" to DttdNpcs.zanik_follower, "Juna" to DttdNpcs.juna)

    private suspend fun ProtectedAccess.tourDuke(npc: Npc) {
        val first = !player.flag(DttdVarbits.tour_duke)
        player.setFlag(DttdVarbits.tour_duke)
        val section = if (first) "Duke Horacio" else "Talking to Duke Horacio a second time"
        runQuestSection(npc, dialogue, section, speakers = zanikSpeaker)
    }

    private suspend fun ProtectedAccess.tourAereck(npc: Npc) {
        player.setFlag(DttdVarbits.tour_priest)
        runQuestSection(npc, dialogue, "Father Aereck", speakers = zanikSpeaker)
    }

    private suspend fun ProtectedAccess.tourCitizen(npc: Npc) {
        val first = !player.flag(DttdVarbits.tour_citizens)
        player.setFlag(DttdVarbits.tour_citizens)
        val section = if (first) "Talking to a man or woman around Lumbridge" else "Talking to a man or woman again"
        runQuestSection(npc, dialogue, section, speakers = zanikSpeaker)
    }

    private suspend fun ProtectedAccess.tourShop(npc: Npc) {
        val first = !player.flag(DttdVarbits.tour_shop)
        player.setFlag(DttdVarbits.tour_shop)
        var trade = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes please. What are you selling?" to { trade = true }))
        val section = if (first) "Shop keeper/assistant" else "Talking to the shop keeper or assistant again"
        runQuestSection(npc, dialogue, section, hooks, speakers = zanikSpeaker)
        // The same store GeneralStore's Trade opens.
        if (trade) shops.open(player, npc, "Lumbridge General Store", BaseInvs.generalshop1)
    }

    private inner class TourTalk : OpInterceptors.NpcOp {
        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean =
            op == InteractionOp.Op1 && (isCitizen(npc) || isShop(npc)) && zanikNear(player)

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            if (isShop(npc)) tourShop(npc) else tourCitizen(npc)
        }
    }

    private fun isCitizen(npc: Npc): Boolean = npc.name == "Man" || npc.name == "Woman"

    private fun isShop(npc: Npc): Boolean =
        npc.type.isType(DttdNpcs.shop_keeper) || npc.type.isType(DttdNpcs.shop_assistant)

    /** Where the player stood when the tour last ticked, and on which tick, for the teleport check. */
    // transient: only compares consecutive samples; a relog starts a fresh comparison.
    private val lastSeen = WeakHashMap<Player, Pair<CoordGrid, Int>>()

    private suspend fun ProtectedAccess.tourTick() {
        if (!wantsZanik(player) || zanik(player) == null) {
            lastSeen.remove(player)
            return
        }
        timer(DttdTimers.tour, 1)
        val here = player.coords
        val before = lastSeen.put(player, here to mapClock)
        // Timers don't fire while the player is busy (a dialogue, a shortcut), so a sample can be
        // many ticks old: allow the ground a runner covers in that time (CI 48209147878: the
        // goblin-watch chat held the timer while the player crossed to the shop, 38 tiles).
        if (before != null && teleported(before.first, here, mapClock - before.second)) {
            // Wiki walkthrough: "any teleports will make her return to the basement below the cook".
            sendZanikToCellar()
            mes("Zanik has gone back to the Lumbridge Castle cellar.") // Authored (not Wiki).
            return
        }
        if (player.questState(DTTD) == TOLD_MARK) {
            hideoutTick(here)
            return
        }
        if (player.questState(DTTD) >= ZANIK_STORY) return
        if (player.questState(DTTD) == STOREROOM) {
            if (inStoreroom(here)) storeroomTick(here) else hideoutTick(here)
            return
        }
        if (player.questState(DTTD) != TOUR || here.z >= UNDERGROUND_Z) return
        if (!inLumbridge(here)) {
            if (!player.flag(DttdVarbits.edge_warned)) {
                player.setFlag(DttdVarbits.edge_warned)
                var leave = false
                val hooks = SimpleQuestHooks(options = mapOf("I'm going anyway." to { leave = true }))
                runQuestSection(zanik(player), dialogue, "Walking too far from Lumbridge", hooks)
                if (leave) sendZanikToCellar()
            }
            return
        }
        if (player.flag(DttdVarbits.edge_warned)) VarPlayerIntMapSetter.set(player, DttdVarbits.edge_warned, 0)
        if (!player.flag(DttdVarbits.tour_sun) && here.level == 0 && !inCastleKeep(here)) {
            player.setFlag(DttdVarbits.tour_sun)
            runQuestSection(zanik(player), dialogue, "Walking outside the castle")
            return
        }
        if (!player.flag(DttdVarbits.tour_goblins)) {
            val goblin =
                npcRepo.findAll(ZoneKey.from(here), 1).firstOrNull {
                    it.name == "Goblin" && it.coords.level == here.level && it.coords.chebyshevDistance(here) <= GOBLIN_RANGE
                }
            if (goblin != null) {
                player.setFlag(DttdVarbits.tour_goblins)
                runQuestSection(goblin, dialogue, "Walking near the goblins in the forest", speakers = zanikSpeaker)
            }
        }
    }

    /** A jump no walk or run makes in a tick, except the castle cellar ladder (same x, z +-6400). */
    private fun teleported(from: CoordGrid, to: CoordGrid, ticks: Int): Boolean {
        if (from.level == to.level && from.chebyshevDistance(to) <= MAX_STEP + RUN_TILES * (ticks - 1).coerceAtLeast(0)) return false
        if (from.chebyshevDistance(to) <= MAX_STEP) return false
        // Ladders and trapdoors move a level's worth of z (6400) and a little x: the H.A.M.
        // hideout's trapdoor lands 17 tiles west of it (3166,3251 -> 3149,9652).
        val ladder = kotlin.math.abs(from.x - to.x) <= LADDER_DX && kotlin.math.abs(kotlin.math.abs(from.z - to.z) - 6400) <= MAX_STEP
        return !ladder
    }

    // Authored bounds (the Wiki gives none): Lumbridge town with the goblins east of the river,
    // the church, the general store and the castle.
    private fun inLumbridge(c: CoordGrid): Boolean = c.x in 3136..3271 && c.z in 3168..3311

    private fun inCastleKeep(c: CoordGrid): Boolean = c.x in 3200..3216 && c.z in 3201..3237

    private suspend fun ProtectedAccess.zanikTour(npc: Npc) {
        if (player.questState(DTTD) == TOLD_MARK || (player.questState(DTTD) == STOREROOM && !inStoreroom(player.coords))) {
            zanikHam(npc)
            return
        }
        if (player.questState(DTTD) == STOREROOM) {
            zanikStoreroom(npc)
            return
        }
        if (player.questState(DTTD) == MILL) {
            var leave = false
            val hooks = SimpleQuestHooks(options = mapOf("I need to do something else for a bit." to { leave = true }))
            runQuestSection(npc, dialogue, "Talking to Zanik (3)", hooks) // at the mill, after her revival
            if (leave) sendZanikToCellar()
            return
        }
        if (player.questState(DTTD) != TOUR) {
            // Before the robes she isn't out; from the storeroom on her own sections take over.
            runQuestSection(npc, dialogue, "Talking to Zanik while in disguise")
            return
        }
        val underground = player.coords.z >= UNDERGROUND_Z
        val label =
            if (underground) {
                "Dialogue 11; if you took her underground"
            } else {
                random.ambient().pick(TOUR_CHATTER.map { (flag, before, after) -> if (player.flag(flag())) after else before })
            }
        // The tour's heading is the transcript's second "Talking to Zanik" (the first is the cellar meeting).
        val section = dialogue.section(TOUR_SECTION)
        val chatter = dialogue.branch(TOUR_SECTION, label).filterNot { it is Node.Action && it.tag.equals("continues", true) }
        val menu = section.subList(section.indexOfFirst { it is Node.Select }, section.size)
        var story = false
        var dismiss = false
        val done = tourDone(player)
        val inTown = inLumbridge(player.coords) && !underground
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before talking to the Duke:" to { !player.flag(DttdVarbits.tour_duke) },
                        "Before talking to a common man/woman:" to { !player.flag(DttdVarbits.tour_citizens) },
                        "Before talking to Father Aereck:" to { !player.flag(DttdVarbits.tour_priest) },
                        "Before talking to goblins:" to { !player.flag(DttdVarbits.tour_goblins) },
                        "Before talking to the shopkeeper:" to { !player.flag(DttdVarbits.tour_shop) },
                        "After showing her everything she wanted to see:" to { done },
                        "If you're not done touring yet" to { !done },
                        "If you are done touring and in Lumbridge" to { done && inTown },
                        "If you are done touring, but outside Lumbridge" to { done && !inTown },
                    ),
                options =
                    mapOf(
                        "Yes please!" to { advanceToMark(player) },
                        "Will you tell me about the mark on your forehead?" to { story = done && inTown },
                        "I need to do something else for a bit." to { dismiss = true },
                    ),
            )
        val dismissLines = dialogue.branch("Talking to Zanik after giving her the disguise", "I need to do something else for a bit.")
        startDialogue(npc) {
            val runner = QuestDialogueRunner(hooks, zanikSpeaker)
            runner.run(this, chatter + menu)
            if (dismiss) QuestDialogueRunner(hooks).run(this, dismissLines)
            if (story) {
                advanceToMark(player)
                // The story itself: "Yes please!"'s answer without the player's line.
                QuestDialogueRunner(hooks, zanikSpeaker).run(this, dialogue.branch(TOUR_SECTION, "Yes please!").drop(1))
            }
        }
        if (dismiss) sendZanikToCellar()
    }

    private fun advanceToMark(player: Player) {
        if (player.questState(DTTD) == TOUR && tourDone(player)) player.setQuestState(DTTD, TOLD_MARK)
    }

    // ------------------------------------------------------------------ The H.A.M. hideout (4)

    private fun inHideout(c: CoordGrid): Boolean = c.level == 0 && c.x in 3137..3199 && c.z in 9600..9663

    private fun wearsHam(player: Player): Boolean = DttdObjs.ham_set.all { it in player.worn }

    /** In the hideout at stage 4 with Zanik next to you. */
    private fun zanikInHideout(player: Player): Boolean {
        if (player.questState(DTTD) != TOLD_MARK || !inHideout(player.coords)) return false
        val zanik = zanik(player) ?: return false
        return zanik.coords.level == player.coords.level && zanik.coords.chebyshevDistance(player.coords) <= NEAR
    }

    /** Wiki: Zanik wears her own H.A.M. robes in the hideout. */
    private fun ProtectedAccess.dressZanik(inside: Boolean) {
        val want = if (inside) DttdNpcs.zanik_follower_ham else DttdNpcs.zanik_follower
        val now = zanik(player) ?: return
        if (now.type.isType(want)) return
        val at = now.coords
        followers.stop(player, ZANIK_KEY)
        followers.start(player, ZANIK_KEY, want, at)
    }

    private suspend fun ProtectedAccess.hideoutTick(here: CoordGrid) {
        val inside = inHideout(here)
        dressZanik(inside)
        if (!inside) return
        if (!player.flag(DttdVarbits.ham_deacon) && here.chebyshevDistance(DEACON) <= DEACON_RANGE) {
            player.setFlag(DttdVarbits.ham_deacon)
            runQuestSection(zanik(player), dialogue, "Walking near the HAM Deacon")
            return
        }
        val found = player.vars[DttdVarbits.trapdoor_state] != 0
        if (!found && trapdoorClues() && here.chebyshevDistance(TRAPDOOR) <= RUBBLE_RANGE) {
            VarPlayerIntMapSetter.set(player, DttdVarbits.trapdoor_state, 1)
            runQuestSection(zanik(player), dialogue, "Walking near the rubble")
        }
    }

    /** Quest Helper's stage-4 steps: the speaker (deacon) and Johanhus, then the rubble. */
    private fun ProtectedAccess.trapdoorClues(): Boolean =
        player.flag(DttdVarbits.ham_deacon) && player.flag(DttdVarbits.ham_johanhus)

    private suspend fun ProtectedAccess.hamGuard(npc: Npc) {
        if (state == ZANIK_KILLED) {
            val robed = wearsHam(player)
            val hooks = SimpleQuestHooks(conditions = mapOf("If the player is in a HAM outfit:" to { robed }))
            runQuestSection(npc, dialogue, "Talking to a HAM guard or member", hooks)
            return
        }
        player.setFlag(DttdVarbits.ham_civilians)
        runQuestSection(npc, dialogue, "Talking to HAM guard near the door", speakers = zanikHamSpeaker)
    }

    /** Transcript:H.A.M. Guard, the guards' own talk when Zanik isn't with you. */
    private suspend fun ProtectedAccess.hamGuardStandard(npc: Npc) {
        val robed = wearsHam(player)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is wearing full H.A.M. robes:" to { robed },
                        "If the player is not wearing full H.A.M. robes:" to { !robed },
                    )
            )
        runQuestSection(npc, hamGuardTalk, "Standard dialogue", hooks)
    }

    private suspend fun ProtectedAccess.hamJohanhus(npc: Npc) {
        if (state == ZANIK_KILLED) {
            // The transcript's second "Talking to Johanhus Ulsbrecht" heading (after the cell).
            runQuestSection(npc, dialogue, "Talking to Johanhus Ulsbrecht (2)")
            return
        }
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf("Are you planning to do anything about the cave goblins?" to { player.setFlag(DttdVarbits.ham_johanhus) })
            )
        runQuestSection(npc, dialogue, "Talking to Johanhus Ulsbrecht", hooks, speakers = zanikHamSpeaker)
    }

    private suspend fun ProtectedAccess.hamSigmund(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to Sigmund", speakers = zanikHamSpeaker)
    }

    private val zanikHamSpeaker: Map<String, NpcType>
        get() = mapOf("Zanik" to DttdNpcs.zanik_follower_ham)

    private suspend fun ProtectedAccess.zanikHam(npc: Npc) {
        val here = player.coords
        val section =
            when {
                !inHideout(here) && !wearsHam(player) -> "Talking to Zanik without the HAM disguise"
                !inHideout(here) -> "Talking to Zanik while in disguise"
                player.vars[DttdVarbits.trapdoor_state] != 0 -> "Talking to Zanik after finding the trapdoor"
                player.flag(DttdVarbits.ham_johanhus) -> "After talking to HAMs"
                player.flag(DttdVarbits.ham_civilians) || player.flag(DttdVarbits.ham_deacon) ->
                    "Talking to Zanik after talking to some of the HAMs"
                else -> "Talking to Zanik without talking to all the HAMs"
            }
        var dismiss = false
        val hooks = SimpleQuestHooks(options = mapOf("I need to do something else for a bit." to { dismiss = true }))
        runQuestSection(npc, dialogue, section, hooks)
        if (dismiss) sendZanikToCellar()
    }

    private suspend fun ProtectedAccess.pickTrapdoor() {
        if (player.questState(DTTD) < TOLD_MARK) return
        if (player.thievingLvl < THIEVING_LEVEL) {
            runQuestSection(zanik(player), dialogue, "Trying to pick the lock without 23 Thieving", speakers = zanikHamSpeaker)
            return
        }
        mes("You attempt to pick the lock on the trapdoor.") // Authored (not Wiki).
        delay(PICK_TICKS)
        // Authored: the Wiki only says it "may take some time"; with 23 Thieving it always opens.
        VarPlayerIntMapSetter.set(player, DttdVarbits.trapdoor_state, 2)
        if (player.questState(DTTD) == TOLD_MARK) player.setQuestState(DTTD, STOREROOM)
        mes("You pick the lock on the trapdoor.") // Authored (not Wiki).
    }

    // ------------------------------------------------------------------ The storeroom (5)

    private fun inStoreroom(c: CoordGrid): Boolean = c.level == 0 && c.x in 2560..2582 && c.z in 5184..5212

    private fun Player.guardDead(i: Int): Boolean = vars[DttdVarbits.guard_dead[i]] != 0

    private fun Player.deadCount(): Int = DttdVarbits.guard_dead.indices.count { guardDead(it) }

    private fun guardKey(i: Int) = "dttd_guard_$i"

    private fun guard(player: Player, i: Int): Npc? = spawns.active(player, guardKey(i))

    /** The guards stand per player (the storeroom guards have no shared spawn). */
    private fun ProtectedAccess.spawnGuards() = spawnGuards(player)

    /** The guards not yet killed, at their posts ([TempSpawns.spawn] keeps any that are live). */
    private fun spawnGuards(player: Player) {
        for (i in STEALTH_POSTS.indices) {
            if (player.guardDead(i)) continue
            spawns.spawn(player, guardKey(i), DttdNpcs.stealth_guards[i], STEALTH_POSTS[i], GUARD_LIFETIME)
        }
    }

    private fun ProtectedAccess.despawnGuards() {
        for (i in STEALTH_POSTS.indices) spawns.despawn(player, guardKey(i))
    }

    private suspend fun ProtectedAccess.enterStoreroom() {
        if (player.questState(DTTD) < STOREROOM) return
        telejump(collision.nearestWalkable(STOREROOM_LANDING, 2))
        lastSeen.remove(player)
        hamGuards.spawn(player) // After the quest: the pickpocketable guards (HamStorerooms).
        if (player.questState(DTTD) != STOREROOM) return
        spawnGuards()
        zanik(player)?.let { it.teleport(collision, STOREROOM_LANDING) }
        timer(DttdTimers.tour, 1)
    }

    private fun ProtectedAccess.leaveStoreroom() {
        despawnGuards()
        hamGuards.despawn(player)
        telejump(TRAPDOOR.translate(0, 1))
        lastSeen.remove(player)
        zanik(player)?.let { it.teleport(collision, TRAPDOOR.translate(0, 1)) }
        waiting.remove(player)
    }

    /** Wiki: 23 Agility to squeeze through the cracks; you come out the other side. */
    private suspend fun ProtectedAccess.squeeze(crack: org.rsmod.game.loc.BoundLocInfo) {
        if (player.agilityLvl < AGILITY_LEVEL) {
            runQuestSection(zanik(player), dialogue, "Trying to squeeze through a crack without 23 Agility", speakers = zanikHamSpeaker)
            return
        }
        // A wall (shape 0) on one edge of its tile, by angle: 0 west, 1 north, 2 east, 3 south (the
        // two storeroom cracks are a south and a north edge: QH's route 2569,5189 -> 2569,5195).
        val (dx, dz) =
            when (crack.entity.angle) {
                0 -> -1 to 0
                1 -> 0 to 1
                2 -> 1 to 0
                else -> 0 to -1
            }
        // Out on whichever side you aren't: the edge splits the crack's tile from the one beyond it.
        // CI 48230824303: the approach left the player a tile short (2569,5193), not on the crack.
        val beyond = crack.coords.translate(dx, dz)
        val onBeyondSide = player.coords.chebyshevDistance(beyond) < player.coords.chebyshevDistance(crack.coords)
        val dest = if (onBeyondSide) crack.coords else beyond
        telejump(dest)
        // Zanik squeezes through with you: a follower paths and can't cross the wall, so she was left
        // on the far side and the tour's next check sent her home (diag 8fbb8f5fd: Zanik 2566,5193
        // after the north crack, you 2569,5195).
        zanik(player)?.teleport(collision, collision.nearestWalkable(dest, 1))
    }

    /** Zanik told to wait (Wiki: the last guard needs her waiting in the other passage). */
    private val waiting = WeakHashMap<Player, Boolean>() // transient: a relog resets the storeroom anyway.

    private suspend fun ProtectedAccess.zanikStoreroom(npc: Npc) {
        val dead = player.deadCount()
        val section =
            when {
                dead >= 5 -> "Before listening at the door"
                dead == 4 -> "Deciding the plan for the final guard"
                dead == 3 && guard(player, 3)?.coords?.chebyshevDistance(player.coords)?.let { it <= 8 } == true -> "Near the eastern guard"
                dead == 3 -> "Three down, two more to go"
                dead >= 1 -> "Talking to Zanik after seeing her snipe the guard"
                spotted.contains(player) -> "Talking to Zanik after getting spotted"
                else -> "Talking to Zanik inside the trapdoor"
            }
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Wait here." to { holdZanik(true) },
                        "Follow me!" to { holdZanik(false) },
                        "Okay." to { holdZanik(false) },
                    )
            )
        runQuestSection(npc, dialogue, section, hooks, speakers = zanikHamSpeaker)
    }

    private fun ProtectedAccess.holdZanik(hold: Boolean) {
        val zanik = zanik(player) ?: return
        if (hold) {
            waiting[player] = true
            zanik.resetMovement()
            zanik.noneMode()
        } else {
            waiting.remove(player)
            zanik.mode = NpcMode.PlayerFollow
        }
    }

    private val spotted = java.util.Collections.newSetFromMap(WeakHashMap<Player, Boolean>()) // transient: the first guard's warning.

    private val loginGrace = WeakHashMap<Player, Int>() // transient: no spotting until this map clock.

    /** [g] spots [here]: within [range] with a clear line of sight (walls block). */
    private fun ProtectedAccess.sees(g: Npc, here: CoordGrid, range: Int): Boolean =
        g.coords.level == here.level && g.coords.chebyshevDistance(here) <= range && lineOfSight(g.coords, here)

    private val lastGuard3 = WeakHashMap<Player, Int>() // transient: the patrol's last distance (the "Now!" timing).

    private suspend fun ProtectedAccess.talkStealthGuard(i: Int, npc: Npc) {
        if (player.questState(DTTD) != STOREROOM) {
            runQuestSection(npc, dialogue, "Talking to the guard")
            return
        }
        when (i) {
            0 -> {
                // Wiki: walk past him, then talk: he turns his back on Zanik. Quest Helper's
                // "behind the guard" tile is 2569,5189, west of his post.
                if (player.coords.x < npc.coords.x) {
                    runQuestSection(npc, dialogue, "Walking past the first guard", speakers = zanikHamSpeaker)
                    killGuard(0)
                } else {
                    runQuestSection(npc, dialogue, "Talking to the guard")
                }
            }
            1 -> {
                var now = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("If the player gets the timing wrong" to { !patrolWalkingAway() }),
                        options = mapOf("Now!" to { now = true }),
                        actions = mapOf("The player is caught by the guards and sent back to the jail." to { }),
                    )
                killGuard(1)
                runQuestSection(npc, dialogue, "Dealing with the second & third guard", hooks, speakers = zanikHamSpeaker)
                if (now) {
                    if (patrolWalkingAway()) killGuard(2) else caught()
                }
            }
            2 -> runQuestSection(null, dialogue, "Trying to talk to the patrolling guard")
            else -> runQuestSection(npc, dialogue, "Talking to the guard")
        }
    }

    /** The patrolling guard (3) is walking away from you: his distance grew since last tick. */
    private fun ProtectedAccess.patrolWalkingAway(): Boolean {
        if (DttdTesting.patrolAway) return true
        val g = guard(player, 2) ?: return true
        val before = lastGuard3[player] ?: return false
        return g.coords.chebyshevDistance(player.coords) > before
    }

    private fun ProtectedAccess.killGuard(i: Int) {
        VarPlayerIntMapSetter.set(player, DttdVarbits.guard_dead[i], 1)
        spawns.despawn(player, guardKey(i))
    }

    private suspend fun ProtectedAccess.storeroomTick(here: CoordGrid) {
        dressZanik(true)
        guard(player, 2)?.let { g ->
            // The patrol walks the central corridor end to end.
            if (DttdTesting.patrolAway) {
                if (g.coords != PATROL[1]) g.walk(PATROL[1])
            } else if (g.coords == PATROL[0]) {
                g.walk(PATROL[1])
            } else if (g.coords == PATROL[1] || g.routeDestination.isEmpty()) {
                g.walk(PATROL[0])
            }
        }
        // Just logged in: the guards were put back at their posts around you; give the player a moment to
        // act before anyone can spot them (a relog must not jail you on the spot).
        if ((loginGrace[player] ?: 0) > mapClock) return
        val g1 = guard(player, 0)
        if (g1 != null && !spotted.contains(player) && sees(g1, here, 3)) {
            spotted += player
            runQuestSection(g1, dialogue, "Getting spotted by the first guard", speakers = zanikHamSpeaker)
            return
        }
        // Authored sight ranges (the Wiki describes the puzzle, not the tiles), through open ground only:
        // the Wiki has you wait behind the crack for the patrol to walk away (diag 1279b89a1: he
        // "saw" you through the wall from his post).
        val g3 = guard(player, 2)
        if (g3 != null) {
            val d = g3.coords.chebyshevDistance(here)
            if (sees(g3, here, 2)) {
                runQuestSection(g3, dialogue, "Getting spotted by the patrolling guard")
                caught()
                return
            }
            lastGuard3[player] = d
        }
        // Emergent guard AI, parked 2026-12-09 per Ryan; scripted set-path skeleton below.
        // (Guards 4 and 5 sight/chase; kept for a later revisit, off via EMERGENT_GUARD_AI.)
        if (EMERGENT_GUARD_AI) {
            val g4 = guard(player, 3)
            if (g4 != null && player.deadCount() >= 3) {
                val zanik = zanik(player)
                // Wiki: "run east and south down the room at least 2 steps, making the north-east guard follow
                // you. Zanik will shoot him as he passes the central corridor again." He chases once he sees
                // you (authored: 5 tiles), whether Zanik follows you (the Wiki's way) or waits in ambush (QH's,
                // by 2576,5195).
                if (sees(g4, here, 5)) g4.walk(here)
                // Authored range: she takes the shot once he has left his post (lured) and is within 3 tiles of
                // her (CI 48269897490: a 1-tile ambush missed by 2, as a player easily could).
                val lured = g4.coords.chebyshevDistance(STEALTH_POSTS[3]) >= 2
                if (zanik != null && lured && g4.coords.chebyshevDistance(zanik.coords) <= 3) {
                    killGuard(3)
                    runQuestSection(zanik, dialogue, "Luring the fourth guard towards you")
                    return
                }
                if (sees(g4, here, 1)) {
                    caught()
                    return
                }
            }
            val g5 = guard(player, 4)
            if (g5 != null && player.deadCount() >= 4 && sees(g5, here, 4)) {
                val zanik = zanik(player)
                // QH: Zanik waits in the north-east (2577,5200) and you come at him from the west.
                val flanked = zanik != null && waiting[player] == true && zanik.coords.chebyshevDistance(g5.coords) <= 9 &&
                    here.x < g5.coords.x
                if (flanked) {
                    killGuard(4)
                    runQuestSection(g5, dialogue, "Dealing with the final guard", speakers = zanikHamSpeaker)
                } else {
                    runQuestSection(g5, dialogue, "Getting spotted by the guard at the door")
                    caught()
                }
            }
            return
        }
        // Guards 4 and 5 are scripted on the Wiki's set path (Ryan 12-09: a few minutes of play, not a
        // stealth sim), fired by where you stand rather than sight/chase logic.
        val g4 = guard(player, 3)
        if (g4 != null && player.deadCount() >= 3 && inLure4Zone(here)) {
            // Wiki: "run east and south down the room at least 2 steps, making the north-east guard follow
            // you. Zanik will shoot him as he passes the central corridor again."
            killGuard(3)
            runQuestSection(zanik(player), dialogue, "Luring the fourth guard towards you")
            return
        }
        val g5 = guard(player, 4)
        if (g5 != null && player.deadCount() >= 4 && inGuard5Zone(here)) {
            // Wiki: "go to the end of either the left or right passages, and talk to Zanik again, tell her
            // to wait there; then, go to the other passage, and distract the guard."
            if (waiting[player] == true) {
                killGuard(4)
                runQuestSection(g5, dialogue, "Dealing with the final guard", speakers = zanikHamSpeaker)
            } else {
                runQuestSection(g5, dialogue, "Getting spotted by the guard at the door")
                caught()
            }
        }
    }

    /** Caught: the guards jail you, Zanik lets you out, and the storeroom starts over (Wiki). */
    private suspend fun ProtectedAccess.caught() {
        despawnGuards()
        for (v in DttdVarbits.guard_dead) VarPlayerIntMapSetter.set(player, v, 0)
        spotted -= player
        waiting.remove(player)
        lastGuard3.remove(player)
        telejump(collision.nearestWalkable(JAIL, 1))
        lastSeen.remove(player)
        zanik(player)?.let { it.teleport(collision, JAIL_OUTSIDE); it.mode = NpcMode.PlayerFollow }
        runQuestSection(zanik(player), dialogue, "Getting caught by the guards", speakers = zanikHamSpeaker)
        telejump(JAIL_OUTSIDE)
        lastSeen.remove(player)
    }

    /** The meeting-room doors: listening once every guard is down (Quest Helper 2571,5204). */
    private inner class ListenDoor : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp): Boolean =
            op == InteractionOp.Op1 && loc.coords in MEETING_DOORS && player.questState(DTTD) == STOREROOM

        override suspend fun ProtectedAccess.run(loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp) {
            if (player.deadCount() < 5) {
                runQuestSection(guard(player, 4), dialogue, "Getting spotted by the guard at the door")
                caught()
                return
            }
            runQuestSection(zanik(player), dialogue, "Listening at the door", speakers = zanikHamSpeaker)
            overheard()
        }
    }

    /**
     * Back to the H.A.M. hideout's trapdoor with Zanik in tow on the way to the mill (9): she
     * objects, and waits in the castle if you go anyway (Transcript: "Attempting to go back into
     * HAM hideout").
     */
    private inner class HamReturn : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp): Boolean =
            loc.id in HAM_TRAPDOOR_IDS && player.questState(DTTD) == MILL && zanik(player) != null && !hasCrate(player)

        override suspend fun ProtectedAccess.run(loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp) {
            var anyway = false
            val hooks = SimpleQuestHooks(options = mapOf("I'm going down anyway." to { anyway = true }))
            runQuestSection(zanik(player), dialogue, "Attempting to go back into HAM hideout", hooks, zanikSpeaker)
            if (!anyway) return
            sendZanikToCellar()
            mes("You climb down through the trapdoor.")
            telejump(collision.nearestWalkable(HAM_HIDEOUT, 3))
        }
    }

    private val HAM_TRAPDOOR_IDS by lazy { org.rsmod.content.quests.onesmallfavour.OsfLocs.ham_trapdoors.map { it.id }.toSet() }

    /**
     * Caught listening: jailed, and Zanik (killed by Sigmund, Wiki) lies outside the hideout. The
     * next stage (6) picks up in the cell with Jimmy the Chisel.
     */
    private suspend fun ProtectedAccess.overheard() {
        despawnGuards()
        followers.stop(player, ZANIK_KEY)
        waiting.remove(player)
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_corpse, 1)
        player.setQuestState(DTTD, ZANIK_KILLED)
        telejump(collision.nearestWalkable(JAIL, 1))
        lastSeen.remove(player)
        delay(2)
        runQuestSection(null, dialogue, "A rude awakening")
    }

    // ------------------------------------------------------------------ Zanik's body, Juna (6-8)

    /** Wiki: "Pick the lock to escape." Either side of the cell door (prison door 3183,9611). */
    private fun ProtectedAccess.pickCell() {
        val inside = player.coords.x >= CELL_DOOR.x
        mes("You pick the lock on the door.") // Authored (not Wiki).
        telejump(if (inside) CELL_DOOR.translate(-1, 0) else CELL_DOOR)
    }

    private suspend fun ProtectedAccess.inspectZanik() {
        if (state != ZANIK_KILLED || player.vars[DttdVarbits.zanik_corpse] == 0) return
        val full = inv.isFull()
        val hooks = SimpleQuestHooks(conditions = mapOf("If the player doesn't have free space" to { full }))
        runQuestSection(null, dialogue, "Inspecting Zanik", hooks)
        if (full || inv.isFull()) return
        invAdd(inv, DttdObjs.dead_zanik, 1)
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_corpse, 0)
    }

    private fun carriesZanik(player: Player): Boolean = player.inv.objs.any { it?.id == DttdObjs.dead_zanik.id }

    // The map holds the multiloc parent `tog_juna`; the interceptor sees its id, not the child's
    // (diag 2bca29633: loc=3193, so Juna never took Zanik's body).
    private fun isJuna(loc: org.rsmod.game.loc.BoundLocInfo): Boolean =
        loc.id == DttdLocs.juna.id || loc.id == TogLocs.juna_1op.id || loc.id == TogLocs.juna_2ops.id

    /** Juna's Talk-to while Zanik's body (6) or the tears (7) are with her. */
    private inner class JunaTalk : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp): Boolean {
            if (op != InteractionOp.Op1 || !isJuna(loc)) return false
            val state = player.questState(DTTD)
            return (state == ZANIK_KILLED && carriesZanik(player)) || state == JUNA_TEARS
        }

        override suspend fun ProtectedAccess.run(loc: org.rsmod.game.loc.BoundLocInfo, op: InteractionOp) {
            if (tears.isQuestRun(player)) {
                var leave = false
                val hooks = SimpleQuestHooks(options = mapOf("I want to get out now!" to { leave = true }))
                runQuestSection(null, dialogue, "Trying to exit Tears of Guthix before collecting all the tears", hooks, speakers = junaSpeaker)
                if (leave) tears.leaveEarly(this)
                return
            }
            var ready = false
            val handsFree = !tears.handsBusy(player)
            val togDone = player.isQuestComplete(TEARS_OF_GUTHIX)
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the Tears of Guthix quest hasn't been completed:" to { !togDone },
                            "If the Tears of Guthix quest has been completed:" to { togDone },
                            "If the player is wielding something in their hands:" to { !handsFree },
                            "If the player's hands are free:" to { handsFree },
                        ),
                    options = mapOf("Yes." to { ready = true }),
                )
            if (state == ZANIK_KILLED) {
                runQuestSection(null, dialogue, "Talking to Juna about Zanik's fate", hooks, speakers = junaSpeaker)
                // The section always shows "You lay Zanik's corpse in front of Juna." (a box, so no
                // action hook fires on it: CI 48326110336 kept the body at state 6).
                if (invTotal(inv, DttdObjs.dead_zanik) > 0) {
                    invDel(inv, DttdObjs.dead_zanik, 1)
                    setState(JUNA_TEARS)
                }
            } else {
                runQuestSection(null, dialogue, "Talking to Juna before collecting the tears", hooks, speakers = junaSpeaker)
                // The section ends on "Are you ready?" and a bare "above": her Yes/No menu.
                val yes = choice2("Yes.", true, "No.", false)
                // choice2 answers her menu itself, so the "Yes." option hook never runs: without this a
                // second talk never started the run (diag/skilling-dttd-tears: run=false at the wall).
                ready = yes
                runQuestBranch(null, dialogue, "Talking to Juna about Zanik's fate", if (yes) "Yes." else "No.", hooks, junaSpeaker)
            }
            if (ready && handsFree && state == JUNA_TEARS) tears.startQuestRun(this, TEARS_GOAL) { reviveZanik() }
        }
    }

    private suspend fun ProtectedAccess.reviveZanik() {
        if (state != JUNA_TEARS) return
        // Progress first: closing the scene early can't undo the revival.
        setState(ZANIK_STORY)
        // Quest Helper (stage 8): "Talk to Zanik under the Lumbridge Castle."
        VarPlayerIntMapSetter.set(player, DttdVarbits.zanik_in_cellar, 1)
        runQuestSection(null, dialogue, "Upon collecting twenty tears", speakers = revivalSpeakers)
    }

    private val junaSpeaker: Map<String, NpcType>
        get() = mapOf("Juna" to DttdNpcs.juna)

    private val revivalSpeakers: Map<String, NpcType>
        get() =
            mapOf(
                "Juna" to DttdNpcs.juna,
                "Zanik" to DttdNpcs.zanik_follower,
                "Sigmund" to DttdNpcs.sigmund_ham,
                "Johanhus Ulsbrecht" to DttdNpcs.johanhus,
                "HAM member" to DttdNpcs.ham_member,
                "H.A.M. Deacon" to DttdNpcs.deacon,
                "All" to DttdNpcs.deacon,
            )

    // ------------------------------------------------------------------ The water mill (9-13)

    private fun invTotalOf(player: Player, obj: ObjType): Int =
        player.inv.objs.sumOf { if (it?.id == obj.id) it.count else 0 }

    /** The crate may be worn (Quest Helper lists it as equipped): count both. */
    private fun hasCrate(player: Player): Boolean =
        invTotalOf(player, DttdObjs.zanik_crate) > 0 || player.worn.objs.any { it?.id == DttdObjs.zanik_crate.id }

    private fun ProtectedAccess.removeCrate() {
        if (invTotal(inv, DttdObjs.zanik_crate) > 0) invDel(inv, DttdObjs.zanik_crate, 1) else invDel(player.worn, DttdObjs.zanik_crate, 1)
    }

    private fun inMillRoom(c: CoordGrid): Boolean = c.level == 0 && c.x in 1988..2030 && c.z in 5056..5100

    private suspend fun ProtectedAccess.searchEmptyCrate() {
        if (state != MILL || zanik(player) == null || inMillRoom(player.coords)) {
            runQuestSection(null, dialogue, "Without Zanik with you (2)")
            return
        }
        var good = false
        val busy = tears.handsBusy(player)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player is wielding something" to { busy }),
                options = mapOf("Good idea." to { good = true }),
            )
        runQuestSection(zanik(player), dialogue, "Searching an empty crate", hooks)
        if (!good || busy || inv.isFull()) return
        // Wiki: "pick her up, and go down the trapdoor. You must have free hands."
        followers.stop(player, ZANIK_KEY)
        invAdd(inv, DttdObjs.zanik_crate, 1)
        mes("You pick up the crate with Zanik inside.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.searchPartsCrate() {
        val zanik = zanik(player)
        if (state != MILL || zanik == null) {
            runQuestSection(null, dialogue, "Without Zanik with you")
            return
        }
        runQuestSection(zanik, dialogue, "Searching the crates with parts")
    }

    private suspend fun ProtectedAccess.talkDwarf(npc: Npc) {
        val section = if (wearsHam(player)) "Talking to dwarf while in disguise" else "Talking to the dwarf at the mill without a disguise"
        runQuestSection(npc, dialogue, section)
    }

    private suspend fun ProtectedAccess.dwarfSays(section: String) {
        val dwarf = npcRepo.findAll(ZoneKey.from(player.coords), 1).firstOrNull { it.type.id == DttdNpcs.delivery_dwarf_base.id }
        runQuestSection(dwarf, dialogue, section, speakers = mapOf("Dwarf" to DttdNpcs.delivery_dwarf_there))
    }

    private suspend fun ProtectedAccess.enterMill() {
        when {
            state >= COMPLETE -> telejump(collision.nearestWalkable(MILL_CELLAR_REAL, 2))
            state in SIGMUND..SMASH -> enterRoom()
            // The machine is smashed: back down by the tunnel (the copy room has none).
            state == EXIT -> {
                telejump(collision.nearestWalkable(TUNNEL_MILL_SIDE.translate(0, 2), 2))
                lastSeen.remove(player)
                followers.start(player, ZANIK_KEY, DttdNpcs.zanik_showdown)
                runQuestSection(zanik(player), dialogue, "Leaving and returning to the water mill cellar", speakers = showdownSpeakers)
            }
            state == MILL && hasCrate(player) && wearsHam(player) -> {
                removeCrate()
                setState(SIGMUND)
                enterRoom()
            }
            zanik(player) != null -> dwarfSays("Trying to enter the trapdoor while Zanik is following you")
            !wearsHam(player) -> dwarfSays("Trying to enter the trapdoor without a disguise")
            else -> dwarfSays("Trying to enter the trapdoor while disguised without Zanik")
        }
    }

    /** The machine room (the cache's own copy of the mill cellar, 1991-2030,5056-5097). */
    private suspend fun ProtectedAccess.enterRoom() {
        val first = !roomVisited.contains(player)
        telejump(collision.nearestWalkable(MILL_ROOM_LANDING, 2))
        lastSeen.remove(player)
        followers.start(player, ZANIK_KEY, DttdNpcs.zanik_showdown)
        roomVisited += player
        when (state) {
            SIGMUND -> {
                spawnFight()
                if (player.vars[DttdVarbits.mill_guards_dead] == 0 && first && !confronted.contains(player)) {
                    confronted += player
                    runQuestSection(zanik(player), dialogue, "Arriving in the water mill cellar", speakers = showdownSpeakers)
                    runQuestSection(sigmund(player), dialogue, "Confronting Sigmund", speakers = showdownSpeakers)
                } else {
                    runQuestSection(zanik(player), dialogue, "Re-entering the water mill cellar", speakers = showdownSpeakers)
                }
            }
            SMASH -> runQuestSection(zanik(player), dialogue, "Leaving and returning to the water mill cellar before smashing the machine", speakers = showdownSpeakers)
        }
    }

    private val roomVisited = java.util.Collections.newSetFromMap(WeakHashMap<Player, Boolean>()) // transient: only picks a greeting.
    private val confronted = java.util.Collections.newSetFromMap(WeakHashMap<Player, Boolean>()) // transient: Sigmund's greeting.

    private fun sigmund(player: Player): Npc? = spawns.active(player, SIGMUND_KEY)

    /** Sigmund and his three guards (Wiki: level 50 and three level 22 H.A.M. guards). */
    private fun ProtectedAccess.spawnFight() {
        for (i in 0 until MILL_GUARDS) {
            if (i < player.vars[DttdVarbits.mill_guards_dead]) continue
            spawns.spawn(player, "dttd_mill_guard_$i", DttdNpcs.mill_guard, collision.nearestWalkable(MILL_GUARD_POSTS[i], 2), GUARD_LIFETIME, attack = true, onKilled = { p ->
                val dead = (p.vars[DttdVarbits.mill_guards_dead] + 1).coerceAtMost(MILL_GUARDS)
                VarPlayerIntMapSetter.set(p, DttdVarbits.mill_guards_dead, dead)
                if (dead == MILL_GUARDS) zanikJoins(p)
            })
        }
        spawns.spawn(player, SIGMUND_KEY, DttdNpcs.sigmund, SIGMUND_POST, GUARD_LIFETIME, attack = true, onKilled = { p -> sigmundBeaten(p) })
        // Back in the cellar with the guards already dead (a return, a relog): Zanik is at him from the start.
        if (player.vars[DttdVarbits.mill_guards_dead] >= MILL_GUARDS) zanikJoins(player)
    }

    private fun despawnFight(player: Player) {
        for (i in 0 until MILL_GUARDS) spawns.despawn(player, "dttd_mill_guard_$i")
        spawns.despawn(player, SIGMUND_KEY)
    }

    /**
     * Wiki: "Once the henchmen are dead, Zanik will attack Sigmund with her crossbow", and his page: he "will use
     * Protect from Missiles rather than the protection prayer against whatever combat style you use". Her attack is
     * the third guard's death (her bolts aren't hits of their own): his prayer is locked on ranged from then on, so
     * melee and magic always land (sigmund.toml).
     */
    private fun zanikJoins(player: Player) {
        val sigmund = sigmund(player) ?: return
        val line = dialogue.section("When Zanik attacks Sigmund").filterIsInstance<QuestDialogue.Node.Line>().firstOrNull()
        sigmundFight.prayer?.lock(sigmund, HitType.Ranged, line?.text)
    }

    /** Sigmund "escapes with a ring of life" (Wiki): his death is the escape. */
    private fun sigmundBeaten(player: Player) {
        if (player.questState(DTTD) != SIGMUND) return
        despawnFight(player)
        player.setQuestState(DTTD, SMASH)
        launcher.launchWinScene(player) {
            runQuestSection(null, dialogue, "Defeating Sigmund", speakers = showdownSpeakers)
        }
    }

    private suspend fun ProtectedAccess.zanikShowdown(npc: Npc) {
        val section =
            when (state) {
                SIGMUND -> "Talking to Zanik during the fight"
                SMASH -> "Talking to Zanik before destroying the machine"
                else -> "Talking to Zanik after destroying the machine"
            }
        runQuestSection(npc, dialogue, section)
    }

    private suspend fun ProtectedAccess.leaveMill() {
        if (inMillRoom(player.coords) && state in SIGMUND..EXIT) {
            var leave = false
            val hooks = SimpleQuestHooks(options = mapOf("Don't worry, I'll be back!" to { leave = true }))
            if (state == SIGMUND) {
                runQuestSection(zanik(player), dialogue, "Trying to leave the cellar whilst Zanik is still fighting", hooks, speakers = showdownSpeakers)
            } else {
                runQuestSection(zanik(player), dialogue, "Trying to leave via the ladder", speakers = showdownSpeakers)
                // Its options are a bare "above": the fight's own Okay/Don't worry menu.
                leave = choice2("Okay, I'll stay!", false, "Don't worry, I'll be back!", true)
                runQuestBranch(zanik(player), dialogue, "Trying to leave the cellar whilst Zanik is still fighting",
                    if (leave) "Don't worry, I'll be back!" else "Okay, I'll stay!", speakers = showdownSpeakers)
            }
            if (!leave) return
            followers.stop(player, ZANIK_KEY)
            despawnFight(player)
        }
        telejump(MILL_TRAPDOOR_TOP)
        lastSeen.remove(player)
    }

    private suspend fun ProtectedAccess.smashDrill() {
        when (state) {
            SIGMUND -> runQuestSection(null, dialogue, "Trying to smash the machine while Sigmund is undefeated")
            SMASH -> {
                anim(DttdSeqs.smash)
                delay(2)
                setState(EXIT)
                runQuestSection(zanik(player), dialogue, "Smashing the machine", speakers = showdownSpeakers)
                // The cache's machine room has no tunnel of its own (the real cellar's, 3245,9661,
                // is in the next map square): Sigmund's tunnel takes you both to it. Authored.
                telejump(collision.nearestWalkable(TUNNEL_MILL_SIDE.translate(0, 2), 2))
                lastSeen.remove(player)
                zanik(player)?.teleport(collision, collision.nearestWalkable(TUNNEL_MILL_SIDE.translate(0, 3), 2))
            }
            else -> mes("The machine is smashed beyond repair.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.unblockTunnel() {
        when {
            state == EXIT -> finish()
            state == SMASH -> runQuestSection(zanik(player), dialogue, "Trying to unlock the tunnel before destroying the machine", speakers = showdownSpeakers)
            else -> runQuestSection(zanik(player), dialogue, "Trying to unlock the water mill tunnel", speakers = showdownSpeakers)
        }
    }

    private suspend fun ProtectedAccess.finish() {
        val dark = !hasLight()
        val hooks = SimpleQuestHooks(conditions = mapOf("If the player left the water mill cellar without a light source:" to { dark }))
        runQuestSection(zanik(player), dialogue, "Leaving through the tunnel", hooks, speakers = showdownSpeakers)
        if (state != EXIT) return
        followers.stop(player, ZANIK_KEY)
        roomVisited -= player
        confronted -= player
        telejump(collision.nearestWalkable(MINE_ARRIVAL, 2))
        lastSeen.remove(player)
        // Wiki trivia: "If you complete the quest with no light source, a lit torch will be given to you."
        // inline-rewards: allow the no-light-source torch (Wiki trivia), not a quest reward
        if (dark) invAddOrDrop(objRepo, DttdObjs.lit_torch, 1)
        completeQuest(DTTD)
        syncLostTribeAfter(player)
    }

    /**
     * Mistag's and Kazgar's Watermill op (`lost_tribe_mistag_3ops` / `lost_tribe_guide_3ops`) show
     * at `lost_tribe_quest` 12, one past Lost Tribe's end (11): the cache's post-DttD stage, so
     * the water wheel tunnel reward is clickable. Also at login, for saves that finished first.
     */
    private fun syncLostTribeAfter(player: Player) {
        if (player.questState(DTTD) >= COMPLETE && player.vars[LtVarBits.quest] == LT_COMPLETE) {
            VarPlayerIntMapSetter.set(player, LtVarBits.quest, LT_AFTER_DTTD)
        }
    }

    private fun ProtectedAccess.hasLight(): Boolean =
        (player.inv.objs.asSequence() + player.worn.objs.asSequence()).filterNotNull().any { obj ->
            val name = objTypes[obj].internalName.orEmpty()
            LIGHT_HINTS.any { it in name }
        }

    private val showdownSpeakers: Map<String, NpcType>
        get() = mapOf("Zanik" to DttdNpcs.zanik_showdown, "Sigmund" to DttdNpcs.sigmund, "Ur-tag" to DttdNpcs.urtag)

    companion object {
        const val REWARD_XP = 2000.0
        const val STARTED = 1
        const val MET_ZANIK = 2
        const val TOUR = 3
        const val TOLD_MARK = 4
        const val STOREROOM = 5
        const val ZANIK_KILLED = 6
        const val JUNA_TEARS = 7
        const val ZANIK_STORY = 8
        const val MILL = 9
        const val SIGMUND = 10
        const val SMASH = 11
        const val EXIT = 12
        const val MILL_GUARDS = 3
        const val SIGMUND_KEY = "dttd_sigmund"
        /** Lit light sources by internal-name hint (lit torch, candles, lanterns, bullseye...). */
        val LIGHT_HINTS = listOf("_lit", "lit_", "lantern_lit", "sapphire_lantern_lit", "bullseye_lantern_lit")
        /** Dwarf map (Wiki 3224,3286); the trapdoor (QH 3230,3286); the cellar ladder (2024,5087). */
        val MILL_TRAPDOOR_TOP = CoordGrid(3230, 3287, 0)
        val MILL_ROOM_LANDING = CoordGrid(2023, 5087, 0)
        val MILL_CELLAR_REAL = CoordGrid(3239, 9695, 0)
        /** QH: "Kill the guards to the west." (2000,5087); the drill at 1997,5087. */
        val SIGMUND_POST = CoordGrid(2001, 5088, 0)
        val MILL_GUARD_POSTS = listOf(CoordGrid(2003, 5086, 0), CoordGrid(2003, 5089, 0), CoordGrid(2005, 5088, 0))
        /** The tunnel ends (dttd_tunnel_millside 3245,9661 / mineside 3245,9649). */
        val TUNNEL_MILL_SIDE = CoordGrid(3245, 9662, 0)
        val TUNNEL_MINE_SIDE = CoordGrid(3245, 9648, 0)
        /** "~ return victorious to the Dorgeshuun mine ~": by Ur-tag (Lost Tribe's mine). */
        val MINE_ARRIVAL = CoordGrid(3318, 9615, 0)
        const val TEARS_GOAL = 20
        /** Jimmy the Chisel's cell door (favour_prisondoor, a west-edge wall at 3183,9611). */
        val CELL_DOOR = CoordGrid(3183, 9611, 0)
        const val AGILITY_LEVEL = 23
        const val GUARD_LIFETIME = Int.MAX_VALUE - 1

        /** The storeroom ladder (map: dttd_ladder_up_out_of_ham_storerooms 2567,5185). */
        val STOREROOM_LANDING = CoordGrid(2568, 5186, 0)

        /** Quest Helper's guard steps: 1 2570,5189; 2 2566,5192; the patrol, the north-east and door guards. */
        val STEALTH_POSTS =
            listOf(
                CoordGrid(2570, 5189, 0),
                CoordGrid(2566, 5192, 0),
                CoordGrid(2568, 5195, 0),
                // Authored from the Wiki/QH steps (no Wiki map): guard 4 is "the north-east guard" in the
                // x=2577 passage north of the central corridor's mouth, so he follows you south past it;
                // guard 5 by the meeting-room doors facing east. (2578,5196 was a wall niche: wall faces
                // along x=2578 meant he could neither see nor walk into the passage; diag bc5d3bd23.)
                CoordGrid(2577, 5198, 0),
                CoordGrid(2569, 5202, 0),
            )
        /** The central corridor's ends (authored from the map's walls). */
        const val LOGIN_GRACE_TICKS = 3
        /** Emergent guard AI, parked 2026-12-09 per Ryan: off; the scripted set path runs. */
        const val EMERGENT_GUARD_AI = false
        /** Guard 4's trigger: the passage 2+ steps south of the central corridor's mouth (2577,5195). */
        fun inLure4Zone(c: CoordGrid): Boolean = c.level == 0 && c.x == 2577 && c.z in 5190..5193
        /** Guard 5's trigger: the west passage end (the other passage from Zanik's in the north-east). */
        fun inGuard5Zone(c: CoordGrid): Boolean = c.level == 0 && c.x in 2565..2567 && c.z in 5197..5201
        val PATROL = listOf(CoordGrid(2568, 5195, 0), CoordGrid(2575, 5195, 0))
        val MEETING_DOORS = setOf(CoordGrid(2571, 5204, 0), CoordGrid(2572, 5204, 0))

        /** Jimmy the Chisel's cell (Wiki map 3184,9610; prison door 3183,9611) and just outside it. */
        val JAIL = CoordGrid(3185, 9610, 0)
        val JAIL_OUTSIDE = CoordGrid(3181, 9611, 0)
        const val THIEVING_LEVEL = 23
        const val PICK_TICKS = 3

        /** Wiki maps: the H.A.M. Deacon on the stage; the hidden trapdoor (Quest Helper 3166,9622). */
        val DEACON = CoordGrid(3166, 9628, 0)
        val TRAPDOOR = CoordGrid(3166, 9622, 0)
        const val DEACON_RANGE = 4
        const val RUBBLE_RANGE = 2
        const val COMPLETE = 13
        private const val LT_COMPLETE = 11
        private const val LT_AFTER_DTTD = 12

        const val ZANIK_KEY = "dttd_zanik"

        /** Tiles: Zanik within this of you joins a conversation (authored). */
        const val NEAR = 8
        const val GOBLIN_RANGE = 6
        const val MAX_STEP = 12
        /** Tiles a running player covers a tick (the busy-gap allowance in the teleport check). */
        const val RUN_TILES = 2
        const val LADDER_DX = 24
        const val UNDERGROUND_Z = 6400

        /** The tour's Transcript heading (the second "Talking to Zanik"). */
        const val TOUR_SECTION = "Talking to Zanik (2)"

        /** Zanik's random chatter: (flag, before it, after it), from [TOUR_SECTION]. */
        val TOUR_CHATTER: List<Triple<() -> org.rsmod.game.type.varbit.VarBitType, String, String>> =
            listOf(
                Triple({ DttdVarbits.tour_duke }, "Dialogue 1", "Dialogue 2; after talking to the Duke"),
                Triple({ DttdVarbits.tour_citizens }, "Dialogue 3", "Dialogue 4; after introducing her to a common man or woman"),
                Triple({ DttdVarbits.tour_shop }, "Dialogue 5", "Dialogue 6; after taking her to a shop"),
                Triple({ DttdVarbits.tour_goblins }, "Dialogue 7", "Dialogue 8; after introducing her to a goblin"),
                Triple({ DttdVarbits.tour_priest }, "Dialogue 9", "Dialogue 10; after introducing her to Father Aereck"),
            )

        /** Wiki maps: Kazgar 3230,9611 (by the cellar hole); Mistag 3319,9615 (the mines). */
        val KAZGAR_TO_MISTAG = CoordGrid(3318, 9615, 0)
        val MISTAG_TO_KAZGAR = CoordGrid(3231, 9611, 0)

        /** The H.A.M. hideout's ladder foot (One Small Favour's HAM_INSIDE). */
        val HAM_HIDEOUT = CoordGrid(3149, 9652, 0)

        /** Dartog (3246,9648) by the water wheel tunnel; his ops' targets (shortest-path transports). */
        val WATERMILL_TUNNEL = CoordGrid(3246, 9646, 0)
        val DARTOG_TO_MISTAG = CoordGrid(3313, 9613, 0)
        val DARTOG_TO_CELLAR = CoordGrid(3232, 9610, 0)

        /** Inside Dorgesh-Kaan's bone door (shortest-path transports: door 6919 -> 2747,5374). */
        val CITY_ENTRANCE = CoordGrid(2747, 5374, 0)

        val STANDARD_MISTAG =
            listOf(
                "Can I sell you some ore?",
                "Why do the Dorgeshuun live underground?",
                "What happened to your arm?",
                "Can you show me the way out of the mines?",
            )

        val DTTD =
            QuestDef(
                name = "Death to the Dorgeshuun",
                varbit = { DttdVarbits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "2,000 Thieving XP",
                        "2,000 Ranged XP",
                        "Access to Dorgesh-Kaan",
                        "Access to the H.A.M. store room",
                        "Dartog's water wheel tunnel",
                    ),
                scrollObj = { DttdObjs.bone_dagger },
                listRow = "quest_deathtothedorgeshuun",
            )
    }
}

internal object DttdNpcs : NpcReferences() {
    val mistags =
        listOf(find("lost_tribe_mistag_1op"), find("lost_tribe_mistag_2ops"), find("lost_tribe_mistag_3ops"))
    val kazgars = listOf(find("lost_tribe_guide_2ops"), find("lost_tribe_guide_3ops"))
    /** Dartog: `dttd_maze_guide`'s child at `dttd_main` 13. */
    val dartog = find("dttd_maze_guide_there")
    val zanik_marked = find("dttd_zanik_marked")
    val zanik_follower = find("dttd_zanik_follower")
    val duke = find("duke_of_lumbridge")
    val aereck = find("father_aereck")
    val shop_keeper = find("generalshopkeeper1")
    val shop_assistant = find("generalassistant1")
    /** Juna is a loc; her chathead in Zanik's story uses the cache's npc stand-in. */
    val juna = find("tog_juna_dummy")
    val zanik_follower_ham = find("dttd_zanik_follower_ham")
    val ham_guards = listOf(find("favour_guard_male_no_beard"), find("favour_guard_male_bearded"), find("favour_guard_long_beard"))
    val johanhus = find("favour_johanhus_ulsbrecht")
    val sigmund_ham = find("lost_tribe_sigmund_ham_there")
    val jimmy = find("favour_jimmy")
    val delivery_dwarf = find("dttd_delivery_dwarf_there")
    val delivery_dwarf_there = find("dttd_delivery_dwarf_there")
    val delivery_dwarf_base = find("dttd_delivery_dwarf")
    val zanik_showdown = find("dttd_zanik_follower_showdown")
    val sigmund = find("dttd_sigmund_melee")
    val mill_guard = find("dttd_ham_guard_mill")
    val urtag = find("dorgesh_urtaq")
    /** The guard by Dorgesh-Kaan's double door in the mines (spawn 3318,9602; cache op1 Talk-to). */
    val city_guard = find("cave_goblin_guard2")
    val deacon = find("favour_deacon")
    val ham_member = find("favour_male_ham_civilian")
    val stealth_guards =
        listOf(
            find("dttd_ham_guard_1"),
            find("dttd_ham_guard_2"),
            find("dttd_ham_guard_3"),
            find("dttd_ham_guard_4"),
            find("dttd_ham_guard_5"),
        )
}

internal object DttdLocs : LocReferences() {
    val trapdoor_closed = find("dttd_ham_trapdoor_closed")
    val trapdoor_open = find("dttd_ham_trapdoor_open")
    val storeroom_ladder = find("dttd_ladder_up_out_of_ham_storerooms")
    /** Dorgesh-Kaan's double door in the Dorgeshuun mines (3317-3318,9601). */
    val city_doors = listOf(find("cave_goblin_city_doorr"), find("cave_goblin_city_doorl"))
    val crack = find("dttd_cave_walls_cracked")
    val prison_door = find("favour_prisondoor")
    /** `dttd_zanik_corpse` (3161,3245) shows this on `dttd_zanik_corpse` = 1. */
    val zanik_body = find("dttd_zanik_dead_body")
    val juna = find("tog_juna") // Juna's multiloc parent (children tog_juna_1op/2ops)
    val empty_crate = find("dttd_machine_crate_open_with_lid")
    val parts_crates = listOf(find("dttd_machine_parts_crate_small_full"), find("dttd_machine_parts_crate_big_full"))
    val mill_trapdoor_closed = find("dttd_mill_trapdoor_closed")
    val mill_trapdoor_open = find("dttd_mill_trapdoor_open")
    val mill_ladder = find("dttd_ladder_up_out_of_mill_basement")
    val drill = find("dttd_drilling_machine")
    val tunnel_blocked = find("dttd_cave_entrance_millside_blocked")
    val tunnel_mill_open = find("dttd_cave_entrance_millside_open")
    val tunnel_mine_open = find("dttd_cave_entrance_hamside_open")
}

internal object DttdObjs : ObjReferences() {
    val iron_ore = find("iron_ore")
    val silver_ore = find("silver_ore")
    val coins = find("coins")
    val bone_dagger = find("dttd_bone_dagger")
    val dead_zanik = find("dttd_dead_zanik")
    val zanik_crate = find("dttd_zanik_crate")
    val lit_torch = find("torch_lit")
    val ham_set: List<ObjType> =
        listOf(
            find("ham_shirt"),
            find("ham_robe"),
            find("ham_hood"),
            find("ham_cloak"),
            find("ham_badge"),
            find("ham_gloves"),
            find("ham_boots"),
        )
}

internal object DttdVarbits : VarBitReferences() {
    val main = find("dttd_main")
    val zanik_in_cellar = find("dttd_zanik_in_cellar")
    val tour_duke = find("dttd_tour_duke")
    val tour_priest = find("dttd_tour_priest")
    val tour_goblins = find("dttd_tour_goblins")
    val tour_citizens = find("dttd_tour_citizens")
    val tour_sun = find("dttd_tour_sun")
    val tour_shop = find("dttd_tour_shop")
    val edge_warned = find("dttd_tour_edge_warned")
    val ham_civilians = find("dttd_tour_ham_civilians")
    val ham_deacon = find("dttd_tour_ham_deacon")
    val ham_johanhus = find("dttd_tour_ham_johanhus")
    val trapdoor_state = find("dttd_ham_trapdoor_state")
    val zanik_corpse = find("dttd_zanik_corpse")
    val mill_guards_dead = find("dttd_mill_guards_dead")
    val guard_dead =
        listOf(
            find("dttd_guard_1_dead"),
            find("dttd_guard_2_dead"),
            find("dttd_guard_3_dead"),
            find("dttd_guard_4_dead"),
            find("dttd_guard_5_dead"),
        )

    /** "Have you seen enough of Lumbridge yet?": the five things Zanik asks to see. */
    val required: List<org.rsmod.game.type.varbit.VarBitType>
        get() = listOf(tour_duke, tour_citizens, tour_priest, tour_goblins, tour_shop)
}

/**
 * Test-only: the storeroom's patrolling guard stays at the corridor's far (east) end, always
 * "walking away" (the "Now!" timing can't be steered in a playthrough). False outside tests.
 */
public object DttdTesting {
    @Volatile public var patrolAway: Boolean = false
}

internal object DttdSeqs : SeqReferences() {
    /** Authored: the human punch for smashing the drill (the Wiki gives no animation). */
    val smash = find("human_unarmedpunch")
}

internal object DttdTimers : TimerReferences() {
    /** Custom timer (65734): the tour's per-tick checks while Zanik follows. */
    val tour = find("dttd_tour")
}

/**
 * [base]'s hooks, plus: picking one of [labels] runs that option's branch of [other]'s
 * [section] with [otherHooks] (a menu that lists another npc transcript's questions).
 */
internal class WithBranches(
    private val base: QuestDialogueHooks,
    private val other: QuestDialogue,
    private val section: String,
    private val labels: Set<String>,
    private val otherHooks: QuestDialogueHooks,
) : QuestDialogueHooks by base {
    override suspend fun Dialogue.onOption(label: String) {
        with(base) { onOption(label) }
        if (label in labels) QuestDialogueRunner(otherHooks).run(this, other.branch(section, label))
    }
}
