package org.rsmod.content.quests.legends

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocT
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.RoomBeside
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestLocU
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.QuestDrops
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Legends' Quest (OSRS Wiki "Legends' Quest", its Quick guide and Transcript; Quest Helper
 * LegendsQuest for the state values, zones and tiles). Built in parts on feat/world-quest-legends;
 * it ships to players only when every part is in (manager 2026-12-07).
 *
 * Part A (states 0-5): a Legends' Guard checks the requirements (107 quest points; Family Crest,
 * Heroes' Quest, Shilo Village, Underground Pass, Waterfall Quest) and lets you through the gate;
 * Radimus Erkle starts the quest (1) with his notes; a machete from his cupboard; the three Kharazi
 * Jungle sections are mapped with the notes' "Complete" (papyrus, charcoal, 50 Crafting, boostable)
 * to the finished notes (2); a jungle forester swaps his bullroarer for a copy of the map (3);
 * swinging it in the jungle brings Gujuo (4), who sends you after Ungadulu (5).
 *
 * Server varp `legends_progress` (world 65830): the bits in the companion.
 */
class LegendsQuest
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
    private val spawns: TempSpawns,
    private val locRepo: LocRepository,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val drops: QuestDrops,
    private val xpMods: XpModifiers,
    private val fight: QuestBossFight,
    private val room: RoomBeside,
    private val random: GameRandom,
) : PluginScript() {
    private val logger = InlineLogger()
    private val dialogue by lazy { QuestDialogue.load(LegendsQuest::class.java, "legends_quest") }

    /** Each player's summoned Gujuo, by player uid (a temp npc; the quest state is the record). */
    private val gujuos = HashMap<Int, Npc>() // transient: Gujuo is a temp npc; a relog loses him and the bullroarer calls him again

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Legends' Guard" to LegendsNpcs.guard1,
            "Radimus Erkle" to LegendsNpcs.radimus,
            "Jungle forester" to LegendsNpcs.forester_m,
            "Gujuo" to LegendsNpcs.gujuo,
            "Ungadulu" to LegendsNpcs.ungadulu_good,
            "Ungadulu (possessed)" to LegendsNpcs.ungadulu_bad,
            "Nezikchened" to LegendsNpcs.nezikchened,
            "Echned Zekin" to LegendsNpcs.echned,
            "Viyeldi" to LegendsNpcs.viyeldi,
            "Ranalph Devere" to LegendsNpcs.ranalph,
            "Irvig Senay" to LegendsNpcs.irvig,
            "San Tojalon" to LegendsNpcs.san,
        )
    }

    override fun ScriptContext.startup() {
        onPlayerLogin { outOfTheRock(player) }
        // Too slow, and he goes: the fight starts over (the quest's page).
        fight.start(this, "nezikchened", leaves = true)
        for (guard in LegendsNpcs.guards) {
            bindTalk(guard) { talkGuard(it, viaGate = false) }
        }
        for (gate in listOf(LegendsLocs.gate_left, LegendsLocs.gate_right)) {
            if (!onLocOpLabel(locTypes, gate, "Open") { openGate(it) }) {
                logger.warn { "Legends' Quest: ${gate.internalName} has no Open." }
            }
        }
        for (door in LegendsLocs.doors) {
            if (!onLocOpLabel(locTypes, door, "Open") { openGuildDoor(it) }) {
                logger.warn { "Legends' Quest: ${door.internalName} has no Open." }
            }
        }
        with(QuestTalk) {
            register(npcTypes, LegendsNpcs.radimus, LEGENDS_QUEST, wants = { state <= COMPLETE }) { talkRadimus(it) }
            for (forester in LegendsNpcs.foresters) {
                default(npcTypes, forester, LEGENDS_QUEST, wants = { state in STARTED until COMPLETE }) {
                    // The diary option is the diary scripts' own conversation, not this one.
                    val hooks = SimpleQuestHooks(visibility = mapOf("I have a question about my Achievement Diary." to { false }))
                    talk(it, "Talking to a jungle forester", hooks)
                }
            }
        }
        for (forester in LegendsNpcs.foresters) {
            onOpNpcU(forester, LegendsObjs.notes_complete) { showMap(it.npc) }
            onOpNpcU(forester, LegendsObjs.notes) { talk(it.npc, "Using an item on a jungle forester") }
        }
        // Radimus's cupboard opens here rather than through the generic container fallback, so the
        // machete search never depends on which interceptor claims it (b175 48013270751).
        if (!onLocOpLabel(locTypes, LegendsLocs.cupboard, "Open") { openCupboard(it) }) {
            logger.warn { "Legends' Quest: the cupboard has no Open." }
        }
        if (!onLocOpLabel(locTypes, LegendsLocs.cupboard_open, "Search") { searchCupboard() }) {
            logger.warn { "Legends' Quest: the open cupboard has no Search." }
        }
        bindHeld(LegendsObjs.notes, "Read") { readNotes() }
        bindHeld(LegendsObjs.notes, "Complete") { completeMap() }
        bindHeld(LegendsObjs.notes_complete, "Read") { talk(null, "Reading the complete Radimus notes") }
        bindHeld(LegendsObjs.bullroarer, "Swing") { swing() }
        bindTalk(LegendsNpcs.gujuo) { talkGujuo(it) }
        for (rock in LegendsLocs.mossy_rocks) bindLoc(rock, "Search") { searchMossyRocks() }
        for (exit in LegendsLocs.cave_exits) bindLoc(exit, "Walk through") { telejump(collision.nearestWalkable(MOSSY_ROCK_OUTSIDE, 2)) }
        bindLoc(LegendsLocs.table, "Search") {
            searchFurniture(LegendsObjs.scrawled_note, "Searching the table", "Searching the table or bed again")
        }
        bindLoc(LegendsLocs.bed, "Search") {
            searchFurniture(LegendsObjs.scribbled_note, "Searching the bed", "Searching the table or bed again")
        }
        bindLoc(LegendsLocs.crate, "Search") {
            searchFurniture(LegendsObjs.scrumpled_note, "Searching the crate", "Searching the crate again")
        }
        bindHeld(LegendsObjs.scrawled_note, "Read") { talk(null, "Reading the scrawled note") }
        bindHeld(LegendsObjs.scribbled_note, "Read") { talk(null, "Reading the scribbled note") }
        bindHeld(LegendsObjs.scrumpled_note, "Read") { talk(null, "Reading the scrumpled note") }
        bindHeld(LegendsObjs.sketch, "Look") { talk(null, "Looking at the sketch") }
        for (wall in LegendsLocs.fire_walls) {
            bindLoc(wall, "Touch") { touchFireWall(it) }
            bindLoc(wall, "Investigate") { investigateFireWall(it) }
            onOpLocU(wall, LegendsObjs.bowl_pure) { pureWaterOnFire(it.loc) }
            onOpLocU(wall, LegendsObjs.bucket_water) { talk(null, "Using a bucket of water on the fire wall") }
        }
        for (anvil in locTypes.values.filter { it.name == "Anvil" }) {
            // Shared with Between a Rock's gold helmet (one handler per loc+obj key).
            with(QuestLocU) { register(anvil, LegendsObjs.gold_bar, wants = { state in PURE_WATER until COMPLETE }) { makeBowl() } }
        }
        bindLoc(LegendsLocs.reeds, "Take") { takeReeds() }
        onOpLocU(LegendsLocs.reeds, LegendsObjs.machete) { takeReeds() }
        bindLoc(LegendsLocs.pool, "Look") {
            talk(null, if (poolPolluted()) "Looking at the polluted pool" else "Looking at the water pool")
        }
        bindLoc(LegendsLocs.pool, "Investigate") {
            talk(null, if (poolPolluted()) "Investigating the polluted pool" else "Investigating the water pool")
        }
        onOpHeldU(LegendsObjs.bowl_pure, LegendsObjs.yommi_seeds) { germinateSeeds() }
        bindHeld(LegendsObjs.yommi_seeds, "Look") { talk(null, "Looking at the Yommi tree seeds") }
        bindHeld(LegendsObjs.yommi_seeds_germ, "Look") { talk(null, "Looking at the germinated seeds") }
        onOpLocU(LegendsLocs.pool, LegendsObjs.reed) { reedOnPool() }
        onOpNpcU(LegendsNpcs.gujuo, LegendsObjs.bowl) { blessBowl(it.npc) }
        bindTalk(LegendsNpcs.ungadulu_good) { talkUngadulu(it) }
        onOpNpcU(LegendsNpcs.ungadulu_good, LegendsObjs.binding_book) { bindingBook(it.npc) }
        bindLoc(LegendsLocs.bookcase, "Search") { searchBookcase() }
        onOpHeldU(LegendsObjs.vial_water, LegendsObjs.ardrigal) { mixBravery(LegendsObjs.vial_water, LegendsObjs.ardrigal, LegendsObjs.ardrigal_mix) }
        onOpHeldU(LegendsObjs.vial_water, LegendsObjs.snake_weed) { mixBravery(LegendsObjs.vial_water, LegendsObjs.snake_weed, LegendsObjs.snake_weed_mix) }
        onOpHeldU(LegendsObjs.ardrigal_mix, LegendsObjs.snake_weed) { mixBravery(LegendsObjs.ardrigal_mix, LegendsObjs.snake_weed, LegendsObjs.bravery_potion) }
        onOpHeldU(LegendsObjs.snake_weed_mix, LegendsObjs.ardrigal) { mixBravery(LegendsObjs.snake_weed_mix, LegendsObjs.ardrigal, LegendsObjs.bravery_potion) }
        bindHeld(LegendsObjs.bravery_potion, "Drink") { drinkBravery() }
        bindLoc(LegendsLocs.magic_gate, "Open") { openMagicGate(it) }
        bindLoc(LegendsLocs.magic_gate, "Search") { searchMagicGate(it) }
        for (spell in CHARGE_SPELLS) onOpLocT(LegendsLocs.magic_gate, spell.first) { chargeMagicGate(it.loc, spell.second) }
        bindLoc(LegendsLocs.winch, "Search") { searchWinch(it) }
        onOpLocU(LegendsLocs.winch, LegendsObjs.rope) { ropeOnWinch(it.loc) }
        bindLoc(LegendsLocs.winch_rope, "Climb-down") { climbDownWinch() }
        bindLoc(LegendsLocs.climbing_rope, "Climb") { telejump(collision.nearestWalkable(WINCH_ROOM, 2)) }
        for (ledge in LegendsLocs.ledges) bindLoc(ledge, "Climb-over") { crossPath(it, "Crossing the rocky ledges") }
        for (rock in LegendsLocs.rocks) bindLoc(rock, "Climb-over") { crossPath(it, "Crossing the rocks") }
        for ((npc, piece) in WARRIORS) {
            bindTalk(npc) { talkWarrior(it, npc, piece) }
            drops.register(listOf(npc), piece, eligible = { it.needsPiece(piece) })
        }
        bindLoc(LegendsLocs.furnace, "Search") { talk(null, "Searching the furnace") }
        for (piece in PIECES) onOpLocU(LegendsLocs.furnace, piece) { pieceInFurnace(piece) }
        bindHeld(LegendsObjs.heart, "Look-at") { talk(null, "Looking at the heart crystal") }
        bindHeld(LegendsObjs.heart_glow, "Look-at") { talk(null, "Looking at the activated heart crystal") }
        bindLoc(LegendsLocs.eye_rock, "Search") { talk(null, "Searching the mossy rock") }
        onOpLocU(LegendsLocs.eye_rock, LegendsObjs.heart) {
            talk(null, "Using the heart crystal on the mossy rock")
            invReplace(inv, LegendsObjs.heart, 1, LegendsObjs.heart_glow)
        }
        bindLoc(LegendsLocs.recess, "Search") { talk(null, "Searching the recess") }
        onOpLocU(LegendsLocs.recess, LegendsObjs.heart) { talk(null, "Placing the inactive heart crystal in the recess") }
        onOpLocU(LegendsLocs.recess, LegendsObjs.heart_glow) { glowInRecess(it.loc) }
        bindLoc(LegendsLocs.barrier, "Walk-through") { walkBarrier(it) }
        onNpcOpLabel(npcTypes, LegendsNpcs.boulder, "Push") { pushBoulder(it) }
        bindTalk(LegendsNpcs.echned) { echnedTalk(it) }
        onOpNpcU(LegendsNpcs.echned, LegendsObjs.dark_dagger) { talk(it.npc, "Using the dark dagger on Echned", darkDaggerBack()) }
        onOpNpcU(LegendsNpcs.echned, LegendsObjs.glowing_dagger) { echnedTalk(it.npc) }
        bindHeld(LegendsObjs.dark_dagger, "Investigate") { talk(null, "Investigating the dark dagger") }
        bindHeld(LegendsObjs.glowing_dagger, "Investigate") { talk(null, "Investigating the dark dagger") }
        bindHeld(LegendsObjs.holy_force, "Cast Spell") { castHolyForce() }
        onOpNpcU(LegendsNpcs.ungadulu_good, LegendsObjs.dark_dagger) { daggerToUngadulu(it.npc) }
        onOpNpcU(LegendsNpcs.radimus, LegendsObjs.gilded_totem) { talkRadimus(it.npc) }
        onOpObj3(LegendsObjs.blue_hat) { takeBlueHat(it.obj) }
        bindTalk(LegendsNpcs.viyeldi) { talk(it, "Picking up the blue hat", SimpleQuestHooks(boxes = mapOf(HAT_TOUCH to { true }))) }
        onOpNpcU(LegendsNpcs.viyeldi, LegendsObjs.dark_dagger) { stabViyeldi(it.npc) }
        bindLoc(LegendsLocs.source_pool, "Look") { talk(null, "Looking at the sacred water") }
        onOpLocU(LegendsLocs.source_pool, LegendsObjs.bowl_blessed) { scoopSource() }
        onOpLocU(LegendsLocs.soil, LegendsObjs.yommi_seeds_germ) { plantYommi(it.loc) }
        onOpLocU(LegendsLocs.tree_sapling, LegendsObjs.bowl_pure) { waterYommi(it.loc) }
        for (axe in LegendsObjs.axes) {
            onOpLocU(LegendsLocs.tree_adult, axe) { carveYommi(it.loc, LegendsLocs.tree_felled, 0) }
            onOpLocU(LegendsLocs.tree_felled, axe) { carveYommi(it.loc, LegendsLocs.tree_trimmed, 2) }
            onOpLocU(LegendsLocs.tree_trimmed, axe) { carveYommi(it.loc, LegendsLocs.tree_totem, 4) }
        }
        bindLoc(LegendsLocs.tree_totem, "Lift") { liftTotem() }
        for (totem in listOf(LegendsLocs.totem_old, LegendsLocs.totem_evil)) {
            onOpLocU(totem, LegendsObjs.yommi_totem) { useYommiTotem(it.loc) }
        }
        bindLoc(LegendsLocs.crevice, "Search") { backThroughCrevice() }
        bindLoc(LegendsLocs.crevice, "Look-at") { mes("It looks like a crevice, you could possibly squeeze through.") }
        for (gate in LegendsLocs.lockpick_gates) {
            bindLoc(gate, "Open") { openLockpickGate(it, pick = false) }
            bindLoc(gate, "Search") { openLockpickGate(it, pick = true) }
        }
        for (boulder in LegendsLocs.boulders) bindLoc(boulder, "Smash-to-bits") { smashBoulder(it) }
        for (gate in LegendsLocs.strength_gates) bindLoc(gate, "Open") { forceStrengthGate(it) }
        bindLoc(LegendsLocs.jagged_wall, "Jump-over") { jumpJaggedWall(it) }
        bindLoc(LegendsLocs.marked_wall, "Use") { useMarkedWall(it) }
        bindLoc(LegendsLocs.marked_wall, "Search") { searchMarkedWall(it) }
        for (rune in RUNE_ORDER.distinctBy { it.id }) {
            onOpLocU(LegendsLocs.marked_wall, rune) { runeOnWall(it.loc, rune) }
        }
        bindLoc(LegendsLocs.gem_rock, "Look") { talk(null, "Looking at the carved rocks") }
        bindLoc(LegendsLocs.gem_rock, "Search") { talk(null, "Searching the carved rocks") }
        for (gem in LegendsObjs.gems) onOpLocU(LegendsLocs.gem_rock, gem) { gemOnRock(it.loc, gem) }
        bindLoc(LegendsLocs.skeleton, "Search") { talk(null, "Searching the buried skeleton") }
    }

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        if (!onNpcOpLabel(npcTypes, npc, "Talk-to", action)) {
            logger.warn { "Legends' Quest: ${npc.internalName} has no Talk-to." }
        }
    }

    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (!onLocOpLabel(locTypes, loc, label, action)) {
            logger.warn { "Legends' Quest: ${loc.internalName} has no $label." }
        }
    }

    private fun ScriptContext.bindHeld(
        obj: ObjType,
        label: String,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        if (!onHeldOpLabel(objTypes, obj, label) { action() }) {
            logger.warn { "Legends' Quest: ${obj.internalName} has no $label." }
        }
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.questState(LEGENDS_QUEST)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(LEGENDS_QUEST, value)

    private fun ProtectedAccess.flag(bit: Int): Boolean = (player.vars[LegendsVarps.progress] and bit) != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, LegendsVarps.progress, player.vars[LegendsVarps.progress] or bit)
    }

    private fun ProtectedAccess.carries(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private fun missingQuests(player: Player): List<String> =
        listOf(HEROES_QUEST, FAMILY_CREST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST)
            .filter { !player.isQuestComplete(it) }
            .map { it.name }

    private fun eligible(player: Player): Boolean =
        missingQuests(player).isEmpty() && player.questPoints >= QUEST_POINTS

    /* Dialogue */

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) = runNodes(npc, dialogue.section(section), hooks)

    private suspend fun ProtectedAccess.runNodes(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks) {
        val conversation: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = conversation) else startDialogue(conversation)
    }

    /* The Legends' Guild gate */

    /** The main building opens once Radimus has welcomed the player in (state 50). */
    private suspend fun ProtectedAccess.openGuildDoor(door: BoundLocInfo) {
        if (state < IN_GUILD) {
            mes("The door is locked. Only members of the Legends' Guild may enter.") // Authored.
            return
        }
        passThroughWall(door)
    }

    private suspend fun ProtectedAccess.openGate(gate: BoundLocInfo) {
        when {
            player.isQuestComplete(LEGENDS_QUEST) -> passThroughWall(gate)
            state >= STARTED -> {
                talk(null, "Talking to a guard or entering/exiting the guild after starting the quest", guardNod())
                passThroughWall(gate)
            }
            else -> {
                var admitted = false
                talkGuard(null, viaGate = true) { admitted = true }
                if (admitted) passThroughWall(gate)
            }
        }
    }

    private suspend fun ProtectedAccess.talkGuard(npc: Npc?, viaGate: Boolean, onAdmit: () -> Unit = {}) {
        if (state >= STARTED || player.isQuestComplete(LEGENDS_QUEST)) {
            talk(npc, "Talking to a guard or entering/exiting the guild after starting the quest", guardNod())
            return
        }
        val missing = missingQuests(player)
        val pointsShort = (QUEST_POINTS - player.questPoints).coerceAtLeast(0)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If interacting with the gate:" to { viaGate },
                        "If interacting with a guard:" to { !viaGate },
                        "If the player has not met all the requirements to start:" to { !eligible(player) },
                        "If the player has met all the requirements to start:" to { eligible(player) },
                    ),
                boxes =
                    mapOf(
                        "The guard unlocks the gate and pushes it open for you." to {
                            if (eligible(player)) onAdmit()
                            false
                        }
                    ),
                // The transcript's "What is this place?" path gives the eligible answer without a
                // condition: an ineligible player gets the not-eligible line and no way in there.
                visibility =
                    mapOf(
                        "Who is Grand Vizier Erkle?" to { eligible(player) },
                        "Yes, I'd like to talk to Grand Vizier Erkle." to { eligible(player) },
                    ),
                rewrites = { text ->
                    val shown =
                        if (text.startsWith("Well, it looks as if you are eligible") && !eligible(player)) {
                            INELIGIBLE_LINE
                        } else {
                            text
                        }
                    shown
                        .replace("[#]", "$pointsShort")
                        .replace(
                            "[Heroes' Quest], [Family Crest], [Shilo Village], [Underground Pass] and [Waterfall Quest]",
                            missing.ifEmpty { listOf("none") }.joinToString(", "),
                        )
                },
            )
        talk(npc, "Starting off", hooks)
    }

    private fun ProtectedAccess.guardNod(): QuestDialogueHooks =
        SimpleQuestHooks(
            rewrites = { it.replace("[well, sir!/well, madam!/well!]", "well!") }
        )

    /* Radimus Erkle */

    private suspend fun ProtectedAccess.talkRadimus(npc: Npc) {
        when {
            state >= COMPLETE ->
                startDialogue(npc) { chatNpc(neutral, "Welcome back, legend. Do feel free to explore the rest of the building.") } // Authored.
            state >= TRAINED -> completeQuest(LEGENDS_QUEST)
            state >= IN_GUILD -> guildTraining(npc)
            state >= GILDED && carries(LegendsObjs.gilded_totem) && carries(LegendsObjs.notes_complete) -> returnTotem(npc)
            else -> talkRadimusQuest(npc)
        }
    }

    private suspend fun ProtectedAccess.talkRadimusQuest(npc: Npc) {
        if (state == 0) {
            val hooks =
                SimpleQuestHooks(
                    boxes =
                        mapOf(
                            "Radimus Erkle gives you some notes and a map." to {
                                setState(STARTED)
                                invAddOrDrop(objRepo, LegendsObjs.notes)
                                false
                            }
                        )
                )
            talk(npc, "Talking to Radimus Erkle", hooks)
            return
        }
        val hasNotes = carries(LegendsObjs.notes) || carries(LegendsObjs.notes_complete)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player doesn't have 30 coins:" to { invTotal(inv, LegendsObjs.coins) < NOTES_FEE }),
                options =
                    mapOf(
                        "Yes, I'll pay for it." to {
                            if (invDel(inv, LegendsObjs.coins, NOTES_FEE).success) {
                                invAddOrDrop(objRepo, if (allMapped()) LegendsObjs.notes_complete else LegendsObjs.notes)
                            }
                        }
                    ),
                visibility = mapOf("Terrible, I lost my map of the Kharazi jungle." to { !hasNotes }),
            )
        talk(npc, "Talking to Radimus again", hooks)
    }

    private suspend fun ProtectedAccess.searchCupboard() {
        when {
            carries(LegendsObjs.machete) -> talk(null, "With a machete")
            inv.isFull() -> talk(null, "Full inventory without a machete")
            else -> {
                invAdd(inv, LegendsObjs.machete)
                talk(null, "Without a machete")
            }
        }
    }

    /* Radimus' notes: the Kharazi map */

    private suspend fun ProtectedAccess.readNotes() {
        val inJungle = sectionAt(player.coords) != null
        var mapNow = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Start Mapping Kharazi Jungle." to { if (inJungle) mapNow = true }),
                // In the jungle "Start Mapping" maps instead of the not-there-yet box.
                boxes =
                    mapOf(
                        "You're not even in the Kharazi Jungle yet. You need to get to the Southern end of Karamja before you can start mapping." to {
                            inJungle
                        }
                    ),
            )
        talk(null, "Reading the Radimus notes", hooks)
        if (mapNow) completeMap()
    }

    private suspend fun ProtectedAccess.completeMap() {
        val section = sectionAt(player.coords)
        if (section == null) {
            mes("You're not even in the Kharazi Jungle yet. You need to get to the Southern end of Karamja before you can start mapping.")
            return
        }
        if (flag(section)) {
            mes("You have already completed this part of the map.")
            mes(mapSummary())
            return
        }
        if (!carries(LegendsObjs.papyrus) || !carries(LegendsObjs.charcoal)) {
            mes("You need some papyrus and charcoal to add to the map.") // Authored (not Wiki).
            return
        }
        if (player.craftingLvl < CRAFTING_LEVEL) {
            mes("You need a Crafting level of $CRAFTING_LEVEL to map the jungle.") // Authored (not Wiki).
            return
        }
        mes("You prepare to start mapping this area...")
        delay(MAP_TICKS)
        // Authored odds (the Wiki only says you can fail): 1 in 4; the papyrus is reused.
        if (random.of(MAP_FAIL_ODDS) == 0) {
            mes("You make a mess of the map, but you think you can reuse this papyrus.")
            return
        }
        invDel(inv, LegendsObjs.papyrus, 1)
        // Quick guide: 1-3 charcoal for three sections, so a stick sometimes lasts.
        if (random.of(2) == 0) invDel(inv, LegendsObjs.charcoal, 1)
        setFlag(section)
        mes("You use your Crafting skill to neatly add a new section to your map.")
        if (!allMapped()) {
            mes("You still have some sections of the map to complete.")
            mes(mapSummary())
            return
        }
        invReplace(inv, LegendsObjs.notes, 1, LegendsObjs.notes_complete)
        if (state < MAPPED) setState(MAPPED)
        mes("Well done! You have finished mapping the Kharazi Jungle. Radimus Erkle will be pleased.")
    }

    private fun ProtectedAccess.allMapped(): Boolean = flag(MAP_WEST) && flag(MAP_MIDDLE) && flag(MAP_EAST)

    private fun ProtectedAccess.mapSummary(): String {
        fun done(bit: Int) = if (flag(bit)) "Complete" else "Incomplete"
        return "*** Mapping the Kharazi Jungle *** Eastern Kharazi Jungle - *** ${done(MAP_EAST)} *** " +
            "Middle Kharazi Jungle- *** ${done(MAP_MIDDLE)} *** Western Kharazi Jungle- *** ${done(MAP_WEST)} ***"
    }

    /** The map section ([MAP_WEST], [MAP_MIDDLE], [MAP_EAST]) the player stands in, if any. */
    private fun sectionAt(c: CoordGrid): Int? {
        if (c.level != 0 || c.z !in SECTION_Z) return null
        return when (c.x) {
            in WEST_X -> MAP_WEST
            in MIDDLE_X -> MAP_MIDDLE
            in EAST_X -> MAP_EAST
            else -> null
        }
    }

    /* Jungle foresters and the bullroarer */

    private suspend fun ProtectedAccess.showMap(npc: Npc) {
        if (carries(LegendsObjs.bullroarer) || state >= BULLROARER) {
            talk(npc, "Using the completed notes on a jungle forester again")
            if (!carries(LegendsObjs.bullroarer)) invAddOrDrop(objRepo, LegendsObjs.bullroarer)
            return
        }
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "He takes out a strange looking object and hands it to you." to {
                            invAddOrDrop(objRepo, LegendsObjs.bullroarer)
                            if (state < BULLROARER) setState(BULLROARER)
                            false
                        }
                    ),
                rewrites = { it.replace("[He/She]", if (npc.type.id == LegendsNpcs.forester_f.id) "She" else "He") },
            )
        talk(npc, "Using the completed notes on a jungle forester", hooks)
    }

    private suspend fun ProtectedAccess.swing() {
        if (isInCombat()) {
            mes("You're a bit too busy to do that at the moment.")
            return
        }
        anim(LegendsSeqs.swing)
        val here = player.coords
        val forester = LegendsNpcs.foresters.firstNotNullOfOrNull { nearby(it, here, FORESTER_RANGE) }
        when {
            sectionAt(here) != null || inKharazi(here) -> summonGujuo()
            forester != null -> talk(forester, "Swinging the bullroarer near a jungle forester")
            else -> talk(null, "Swinging the bullroarer anywhere else outside of the Kharazi Jungle")
        }
    }

    private fun nearby(type: NpcType, here: CoordGrid, range: Int): Npc? {
        for (dx in -range..range) for (dz in -range..range) {
            val npc = npcRepo.findAll(here.translate(dx, dz)).firstOrNull { it.type.id == type.id }
            if (npc != null) return npc
        }
        return null
    }

    private suspend fun ProtectedAccess.summonGujuo() {
        if (state < BULLROARER) {
            talk(null, "Swinging the bullroarer anywhere else outside of the Kharazi Jungle")
            return
        }
        val gujuo = spawnGujuo()
        gujuoTalk(gujuo, swung = true)
    }

    private fun ProtectedAccess.spawnGujuo(): Npc {
        gujuos[player.uid.packed]?.takeIf { it.isSlotAssigned }?.let { return it }
        val spot = player.coords.translate(1, 0)
        val npc = Npc(npcTypes[LegendsNpcs.gujuo], spot)
        npcRepo.add(npc, GUJUO_TICKS)
        gujuos[player.uid.packed] = npc
        return npc
    }

    private suspend fun ProtectedAccess.talkGujuo(npc: Npc) = gujuoTalk(npc, swung = false)

    private suspend fun ProtectedAccess.gujuoTalk(npc: Npc, swung: Boolean) {
        when {
            state < BULLROARER -> talk(npc, "Talking to Gujuo after agreeing to help find Ungadulu")
            state < SEEK_UNGADULU -> {
                if (state < MET_GUJUO) setState(MET_GUJUO)
                var leave = false
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("I'll go find Ungadulu." to { if (state < SEEK_UNGADULU) setState(SEEK_UNGADULU) }),
                        boxes =
                            mapOf(
                                "Gujuo takes you out of the jungle..." to {
                                    leave = true
                                    false
                                },
                                "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared..." to {
                                    dismissGujuo()
                                    false
                                },
                            ),
                    )
                val section = "Swinging the bullroarer inside the Kharazi Jungle"
                val nodes = dialogue.section(section)
                // Talk-to on Gujuo skips the swing boxes: the conversation starts at "Hello there".
                runNodes(npc, if (swung) nodes else nodes.dropWhile { it is Node.Box }, hooks)
                if (leave) {
                    dismissGujuo()
                    telejump(JUNGLE_EDGE)
                }
            }
            else -> {
                if (swung) swingBoxes()
                when {
                    state < FIRE_WALL -> talk(npc, "Talking to Gujuo after agreeing to help find Ungadulu", gujuoLeaves())
                    state >= GILDED -> if (!ds2TempleHint(npc)) talk(npc, "Talking to Gujuo again", lostTotem())
                    carries(LegendsObjs.yommi_totem) -> talk(npc, "Talking to Gujuo after making a new totem pole", gujuoLeaves())
                    state >= POOL_RESTORED -> talk(npc, "Talking to Gujuo (2)", gujuoLeaves())
                    state >= AT_SOURCE -> talk(npc, "Talking to Gujou after reaching the source", gujuoLeaves())
                    state >= BRAVERY -> talk(npc, "Talking to Gujou again after learning how to make a bravery potion", gujuoLeaves())
                    state >= POOL_DRIED -> poolDriedTalk(npc)
                    state >= GERMINATED -> talk(npc, "Talking to Gujuo after germinating the seeds", gujuoLeaves())
                    state >= FREED -> talk(npc, "Talking to Gujou (2)", gujuoLeaves())
                    state >= PURE_WATER && carries(LegendsObjs.bowl) -> blessBowl(npc)
                    else -> metalOfTheSun(npc)
                }
            }
        }
    }

    private suspend fun ProtectedAccess.swingBoxes() {
        mes("You swing the bullroarer above your head.")
        mes("You see some movement in the trees...")
    }

    private fun ProtectedAccess.lostTotem(): SimpleQuestHooks {
        val lost = !carries(LegendsObjs.gilded_totem) && state < IN_GUILD
        return SimpleQuestHooks(
            visibility = mapOf("I've lost the totem pole you gave me." to { lost }),
            boxes =
                mapOf(
                    "Gujuo hands over another totem pole." to {
                        invAddOrDrop(objRepo, LegendsObjs.gilded_totem)
                        false
                    },
                    "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared." to {
                        dismissGujuo()
                        false
                    },
                ),
        )
    }

    private fun ProtectedAccess.gujuoLeaves(): SimpleQuestHooks =
        SimpleQuestHooks(
            boxes =
                mapOf(
                    "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared..." to {
                        dismissGujuo()
                        false
                    },
                    "Gujou disappears in the Kharazi Jungle as swiftly as he appeared..." to {
                        dismissGujuo()
                        false
                    },
                )
        )

    /** State 7+: the pure water, the metal of the sun and the sketch of the vessel (state 8). */
    private suspend fun ProtectedAccess.metalOfTheSun(npc: Npc) {
        val hadSketch = carries(LegendsObjs.sketch)
        val leaves = gujuoLeaves()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the sketch:" to { !hadSketch },
                        "If the player has the sketch:" to { hadSketch },
                    ),
                boxes =
                    mapOf(
                        "Gujuo takes out a small scroll and some charcoal and draws a rough sketch. When he has finished, he gives the sketch to you." to {
                            invAddOrDrop(objRepo, LegendsObjs.sketch)
                            false
                        },
                        "Gujou disappears in the Kharazi Jungle as swiftly as he appeared..." to {
                            dismissGujuo()
                            false
                        },
                    ),
                options = mapOf("What kind of vessel?" to { if (state < PURE_WATER) setState(PURE_WATER) }),
                rewrites = { it.replace("Ungadulu called me a 'Vacu'", "Ungadulu called me 'Vacu'. What does that mean?") },
            )
        talk(npc, "Metal of the Sun", hooks)
    }

    /** Gujuo blesses the golden bowl: 42 Prayer points; a failed meditation drains some (authored odds). */
    private suspend fun ProtectedAccess.blessBowl(npc: Npc) {
        val faithful = player.prayerLvl >= BLESS_PRAYER
        var blessed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With less than 42 prayer:" to { !faithful },
                        "With at least 42 prayer:" to { faithful },
                    ),
                boxes =
                    mapOf(
                        "The bowl is blessed!" to {
                            blessed = true
                            false
                        }
                    ),
                options = mapOf("No thanks, I need help with something else." to {}),
            )
        talk(npc, "Talking to Gujou with a golden bowl", hooks)
        if (!blessed || !carries(LegendsObjs.bowl)) return
        // The Quick guide: "you can fail this" and lose prayer points. Authored: 1 in 4.
        if (random.of(BLESS_FAIL_ODDS) == 0) {
            statSub(stats.prayer, constant = BLESS_FAIL_DRAIN, percent = 0)
            mes("Your concentration slips and the blessing fails.") // Authored (not Wiki).
            return
        }
        invReplace(inv, LegendsObjs.bowl, 1, LegendsObjs.bowl_blessed)
    }

    /* The Shaman Caves (part B1): the mossy rocks, the notes, the fire wall */

    private suspend fun ProtectedAccess.searchMossyRocks() {
        if (state < SEEK_UNGADULU) {
            mes("You search the rocks but see nothing significant.")
            return
        }
        var crawl = false
        var picked = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before agreeing to help Ungadulu or the first time after agreeing to:" to { false },
                        "If this is the first time searching the rocks after agreeing to free Ungadulu:" to { true },
                        "If successful:" to { crawl },
                        "If unsuccessful:" to { !crawl },
                    ),
                options =
                    mapOf(
                        "Yes, I'll crawl through. I'm very athletic." to {
                            // 50 Agility, boostable (Quick guide). Authored: a level-scaled fail chance.
                            picked = true
                            crawl = player.agilityLvl >= CRAWL_AGILITY && random.of(1, 100) <= crawlChance()
                        }
                    ),
            )
        talk(null, "Searching rocks or mossy rocks", hooks)
        if (!picked) return
        if (player.agilityLvl < CRAWL_AGILITY) {
            mes("You need an Agility level of $CRAWL_AGILITY to squeeze through the crevice.") // Authored.
            return
        }
        if (!crawl) {
            player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(CRAWL_FAIL_DAMAGE, player.hitpoints - 1).coerceAtLeast(0))
            return
        }
        telejump(collision.nearestWalkable(CAVE_ARRIVAL, 2))
        if (state < IN_CAVES) setState(IN_CAVES)
    }

    private fun ProtectedAccess.crawlChance(): Int = skillChance(player.agilityLvl, CRAWL_AGILITY)

    private suspend fun ProtectedAccess.searchFurniture(note: ObjType, first: String, again: String) {
        if (state < IN_CAVES || carries(note)) {
            talk(null, again)
            return
        }
        talk(null, first)
        invAddOrDrop(objRepo, note)
    }

    private fun inOctagram(c: CoordGrid): Boolean = c.level == 0 && c.x in OCTAGRAM_X && c.z in OCTAGRAM_Z

    /** Steps from one side of the flames to the other (into or out of the octagram). */
    private fun ProtectedAccess.crossFlames(wall: BoundLocInfo) {
        val dest = if (inOctagram(player.coords)) outside(wall.coords) else collision.nearestWalkable(OCTAGRAM_INSIDE, 1)
        telejump(dest)
    }

    private suspend fun ProtectedAccess.touchFireWall(wall: BoundLocInfo) {
        if (state >= FREED) {
            talk(null, "Touching or investigating the flames")
            crossFlames(wall)
            return
        }
        if (inOctagram(player.coords)) {
            investigateFireWall(wall)
            return
        }
        val burnt = random.of(2) == 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player gets burnt:" to { burnt },
                        "If the player avoids getting burnt:" to { !burnt },
                    )
            )
        talk(null, "Touching the fire wall", hooks)
        if (burnt) player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(FIRE_DAMAGE, player.hitpoints - 1).coerceAtLeast(0))
    }

    private suspend fun ProtectedAccess.investigateFireWall(wall: BoundLocInfo) {
        if (state >= FREED) {
            talk(null, "Touching or investigating the flames")
            crossFlames(wall)
            return
        }
        if (inOctagram(player.coords)) {
            var leap = false
            val hooks = SimpleQuestHooks(options = mapOf("Leap out of the flaming octagram." to { leap = true }))
            talk(null, "Investigating the fire wall from the inside", hooks)
            if (leap) crossFlames(wall)
            return
        }
        if (state < IN_CAVES) setState(IN_CAVES)
        talk(null, "Investigating the fire wall")
        if (state < FIRE_WALL) setState(FIRE_WALL)
    }

    /* Freeing Ungadulu (part C) */

    private suspend fun ProtectedAccess.pureWaterOnFire(wall: BoundLocInfo) {
        if (inOctagram(player.coords)) {
            mes("Nothing interesting happens.")
            return
        }
        talk(null, "Using the golden bowl on the fire wall")
        invReplace(inv, LegendsObjs.bowl_pure, 1, LegendsObjs.bowl_blessed)
        crossFlames(wall)
    }

    private suspend fun ProtectedAccess.talkUngadulu(npc: Npc) {
        if (state < FREED) {
            talk(npc, "Talking to Ungadulu")
            return
        }
        when {
            state >= GILDED -> return talk(npc, "Talking to Ungadulu (4)")
            carries(LegendsObjs.yommi_totem) -> return talk(npc, "Talking to Ungadulu after making a new totem pole")
            state >= SOURCE_FREED -> return talk(npc, "Talking to Ungadulu (3)", moreSeeds())
            state >= AT_SOURCE -> return talk(npc, "Talking to Ungadulu after reaching the source")
        }
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "The Shaman holds out his gnarled old hand and reveals three largish green seeds." to {
                            if (!carries(LegendsObjs.yommi_seeds) && !carries(LegendsObjs.yommi_seeds_germ)) {
                                invAddOrDrop(objRepo, LegendsObjs.yommi_seeds, YOMMI_SEEDS)
                            }
                            false
                        }
                    )
            )
        talk(npc, "Growing a Yommi Tree", hooks)
    }

    private fun ProtectedAccess.moreSeeds(): SimpleQuestHooks =
        SimpleQuestHooks(
            options =
                mapOf(
                    "I need more Yommi tree seeds." to {
                        if (!carries(LegendsObjs.yommi_seeds) && !carries(LegendsObjs.yommi_seeds_germ)) {
                            invAddOrDrop(objRepo, LegendsObjs.yommi_seeds, YOMMI_SEEDS)
                        }
                    }
                )
        )

    /* The Yommi tree seeds and the dried-up pool (part D1) */

    private suspend fun ProtectedAccess.germinateSeeds() {
        val seeds = invTotal(inv, LegendsObjs.yommi_seeds)
        if (seeds == 0 || !carries(LegendsObjs.bowl_pure)) return
        talk(null, "Germinating the seeds")
        invReplace(inv, LegendsObjs.bowl_pure, 1, LegendsObjs.bowl_blessed)
        invReplace(inv, LegendsObjs.yommi_seeds, seeds, LegendsObjs.yommi_seeds_germ)
        if (state in FREED until GERMINATED) setState(GERMINATED)
    }

    private fun ProtectedAccess.poolPolluted(): Boolean = state in GERMINATED until POOL_RESTORED

    private suspend fun ProtectedAccess.poolDriedTalk(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options = mapOf("If I looked for the source, could you help me?" to { if (state < BRAVERY) setState(BRAVERY) })
            )
        talk(npc, "Talking to Gujuo", hooks)
    }

    /** The binding book draws Nezikchened out of Ungadulu: a personal fight in the octagram. */
    private suspend fun ProtectedAccess.bindingBook(npc: Npc) {
        if (state < PURE_WATER || state >= FREED || !inOctagram(player.coords)) {
            mes("Nothing interesting happens.")
            return
        }
        if (spawns.active(player, NEZIKCHENED_KEY) != null) return
        talk(npc, "Using the binding book on Ungadulu", SimpleQuestHooks(conditions = mapOf("If the player soaked Ungadulu with holy water before using the binding book:" to { false })))
        val demon = rise(player, NEZIKCHENED_KEY, LegendsNpcs.nezikchened, NEZIKCHENED_TICKS, onKilled = ::nezikchenedKilled)
        // "A sense of hopelessness".
        fight.scene(demon, player, "drain")
    }

    /** Where he, or a hero, has room next to the player. */
    private fun beside(player: Player, npc: NpcType = LegendsNpcs.nezikchened): CoordGrid =
        room.find(player.coords, npcTypes[npc].size) ?: collision.nearestWalkable(player.coords.translate(1, 1), 2)

    /** A foe of [player]'s own, beside them. Poison can kill him after the player has left: [onKilled] gets him too, to check. */
    private fun rise(player: Player, key: String, type: NpcType, ticks: Int, attack: Boolean = true, onKilled: (Player, Npc) -> Unit): Npc {
        lateinit var foe: Npc
        foe = spawns.spawn(player, key, type, beside(player, type), ticks, attack, onKilled = { onKilled(it, foe) })
        return foe
    }

    private fun nezikchenedKilled(player: Player, demon: Npc) {
        if (player.questState(LEGENDS_QUEST) !in PURE_WATER until FREED) return
        player.setQuestState(LEGENDS_QUEST, FREED)
        if (!fight.isNear(demon, player)) return
        // The quest's page: a last Fire Blast, also through Protect from Magic. It can kill there; ours leaves 1 health.
        player.mes("Nezikchened: Ha ha ha... I shall return for thee when the time is right.")
        player.mes("As he finishes the incantation, a powerful bolt of energy strikes you.")
        val hp = player.hitpoints
        if (hp > 1) player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(random.of(0, NEZIKCHENED_BOLT), hp - 1))
        player.mes("The demon vanishes, leaving nothing but a pile of ashes where he stood.")
    }

    /* To the source (part D2): the bravery potion, the third gate, the winch, the rocky path */

    private suspend fun ProtectedAccess.mixBravery(base: ObjType, herb: ObjType, into: ObjType) {
        if (state < BRAVERY) {
            mes("Nothing interesting happens.")
            return
        }
        if (!invDel(inv, herb, 1).success) return
        invReplace(inv, base, 1, into)
        if (into.id != LegendsObjs.bravery_potion.id) {
            mes("You mix the ${objTypes[herb].name} into the ${objTypes[base].name}.")
            return
        }
        val first = "You mix the Ardigal into the Vial of Water."
        talk(null, "Making a bravery potion", SimpleQuestHooks(boxes = mapOf(first to { true })))
    }

    private suspend fun ProtectedAccess.drinkBravery() {
        var drink = false
        talk(null, "Drinking the bravery potion", SimpleQuestHooks(options = mapOf("Yes, I'll bravely drink the Bravery Potion." to { drink = true })))
        if (!drink) return
        invReplace(inv, LegendsObjs.bravery_potion, 1, LegendsObjs.vial_empty)
        setFlag(BRAVE)
    }

    /** The gate's south face leads on (QH caveRoom5P3 -> caveRoom6); its north face pulls you back. */
    private fun northOfMagicGate(gate: BoundLocInfo): Boolean = gate.coords.z > MAGIC_GATE_Z

    private suspend fun ProtectedAccess.openMagicGate(gate: BoundLocInfo) {
        if (northOfMagicGate(gate)) {
            talk(null, "Opening the third gate from the other side")
            telejump(collision.nearestWalkable(MAGIC_GATE_SOUTH, 2))
            return
        }
        talk(null, "Opening the third ancient gate")
    }

    private suspend fun ProtectedAccess.searchMagicGate(gate: BoundLocInfo) {
        if (northOfMagicGate(gate)) {
            openMagicGate(gate)
            return
        }
        talk(null, "Searching the third ancient gate")
    }

    /** Any Charge Orb spell with an unpowered orb (consumed): "give me a taste of your power". */
    private suspend fun ProtectedAccess.chargeMagicGate(gate: BoundLocInfo, spellObj: ObjType) {
        if (northOfMagicGate(gate)) {
            openMagicGate(gate)
            return
        }
        if (!carries(LegendsObjs.unpowered_orb)) {
            mes("You need an unpowered orb to charge.")
            return
        }
        val spell = spells.getObjSpell(spellObj) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        invDel(inv, LegendsObjs.unpowered_orb, 1)
        talk(null, "Casting charge orb on the third gate")
        telejump(collision.nearestWalkable(MAGIC_GATE_NORTH, 2))
    }

    private fun ProtectedAccess.openCupboard(cupboard: BoundLocInfo) {
        locRepo.change(cupboard, LegendsLocs.cupboard_open, CUPBOARD_OPEN_TICKS)
        mes("You open the cupboard.")
    }

    private suspend fun ProtectedAccess.searchWinch(winch: BoundLocInfo) {
        if (!flag(WINCH_ROPE)) {
            talk(null, "Searching the winch")
            return
        }
        talk(null, "Searching the winch after placing a rope on it")
        locRepo.change(winch, LegendsLocs.winch_rope, WINCH_ROPE_TICKS)
    }

    private suspend fun ProtectedAccess.ropeOnWinch(winch: BoundLocInfo) {
        if (!invDel(inv, LegendsObjs.rope, 1).success) return
        talk(null, "Using a rope on the winch")
        setFlag(WINCH_ROPE)
        locRepo.change(winch, LegendsLocs.winch_rope, WINCH_ROPE_TICKS)
    }

    private suspend fun ProtectedAccess.climbDownWinch() {
        if (!flag(BRAVE)) {
            talk(null, "Attempting to climb down the winch")
            return
        }
        var go = false
        // The Quick guide: you may lose your grip and fall (15+ damage). Authored: 1 in 5.
        val slip = random.of(WINCH_SLIP_ODDS) == 0
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If successful:" to { !slip }, "If unsuccessful:" to { slip }),
                options = mapOf("I'm not scared. Let's go!" to { go = true }),
            )
        talk(null, "Bravely climbing down the winch", hooks)
        if (!go) return
        telejump(collision.nearestWalkable(VIYELDI_LANDING, 2))
        if (state in BRAVERY until IN_VIYELDI) setState(IN_VIYELDI)
        if (slip) hurt(WINCH_FALL_DAMAGE)
    }

    private fun ProtectedAccess.hurt(damage: Int) {
        val hp = player.hitpoints
        if (hp > 1 && damage > 0) player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(damage, hp - 1))
    }

    /**
     * The rocky path down from the winch (Agility 50; Wiki success 30/256 at 1 to 253/256 at 99).
     * A slip either catches a handhold (a little damage, some Agility drained) or falls to the
     * cavern floor (no, light 10% or major 50% damage, at most 49).
     */
    private suspend fun ProtectedAccess.crossPath(obstacle: BoundLocInfo, section: String) {
        if (player.agilityLvl < PATH_AGILITY) {
            mes("You need an Agility level of $PATH_AGILITY to climb over these rocks.") // Authored.
            return
        }
        val success = random.of(0, 255) < pathChance(player.agilityLvl)
        // Authored split of the four Wiki outcomes.
        val outcome = if (success) -1 else random.of(0, 3)
        var go = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If successful:" to { success },
                        "If unsuccessful:" to { !success },
                        "If you hold onto the ledge:" to { outcome == 0 },
                        "If you fall down and don't take damage:" to { outcome == 1 },
                        "If you fall down and take light damage:" to { outcome == 2 },
                        "If you fall down and take major damage:" to { outcome == 3 },
                    ),
                options =
                    mapOf(
                        "Yes, I can think of nothing more exciting!" to { go = true },
                        "Yes, I want to climb over the rocks." to { go = true },
                    ),
                boxes =
                    mapOf(
                        "You step confidently onto the rocky ledge." to { !go },
                        "You climb confidently over the rocks and hold your balance well." to { !go },
                        "You easily climb over the rocks..." to { true },
                        "You easily climb over the rocks." to { true },
                    ),
            )
        talk(null, section, hooks)
        if (!go) return
        when (outcome) {
            -1 -> telejump(farSide(obstacle.coords, player.coords))
            0 -> {
                statSub(stats.agility, constant = PATH_AGILITY_DRAIN, percent = 0)
                hurt(PATH_GRIP_DAMAGE)
            }
            else -> {
                telejump(collision.nearestWalkable(VIYELDI_FLOOR, 2))
                val max = player.baseHitpointsLvl
                hurt(
                    when (outcome) {
                        2 -> max / 10
                        3 -> minOf(max / 2, PATH_MAJOR_CAP)
                        else -> 0
                    }
                )
            }
        }
    }

    /**
     * The crossing's other side: the loc's [PATH_SIDES] tile the player isn't on. It was the player mirrored across the
     * loc (then the nearest walkable tile), so where the player stood set the landing: rocky_ledge1 and climbrock1 sit
     * at a corner, where a mirror lands in rock. A loc not in the table keeps the mirror.
     */
    private fun ProtectedAccess.farSide(loc: CoordGrid, from: CoordGrid): CoordGrid {
        val (a, b) =
            PATH_SIDES[loc] ?: return collision.nearestWalkable(CoordGrid(2 * loc.x - from.x, 2 * loc.z - from.z, loc.level), 1)
        return if (from.chebyshevDistance(a) <= from.chebyshevDistance(b)) b else a
    }

    /* The source cavern (part D3): three warriors, the heart crystal, the shimmering field */

    private fun Player.carriesObj(obj: ObjType): Boolean = inv.count(objTypes[obj]) > 0

    private fun Player.needsPiece(piece: ObjType): Boolean {
        if (questState(LEGENDS_QUEST) !in BRAVERY until POOL_RESTORED) return false
        if (carriesObj(piece) || carriesObj(LegendsObjs.heart) || carriesObj(LegendsObjs.heart_glow)) return false
        if (flagOf(BARRIER_OPEN)) return false
        return (vars[LegendsVarps.progress] and furnaceBit(piece)) == 0
    }

    private fun Player.flagOf(bit: Int): Boolean = (vars[LegendsVarps.progress] and bit) != 0

    private fun furnaceBit(piece: ObjType): Int = 1 shl (FURNACE_SHIFT + PIECES.indexOfFirst { it.id == piece.id })

    private suspend fun ProtectedAccess.talkWarrior(npc: Npc, type: NpcType, piece: ObjType) {
        val has = carries(piece)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Without having the lump of crystal:" to { !has }, "While having the lump of crystal:" to { has })
            )
        talk(npc, "Talking to ${npcTypes[type].name}", hooks)
    }

    private suspend fun ProtectedAccess.pieceInFurnace(piece: ObjType) {
        val bit = furnaceBit(piece)
        if (flag(bit)) return
        val placed = PIECES.count { flag(furnaceBit(it)) }
        if (placed == PIECES.size - 1 && player.craftingLvl < FURNACE_CRAFTING) {
            mes("You need a Crafting level of $FURNACE_CRAFTING to control the furnace.") // Authored.
            return
        }
        if (!invDel(inv, piece, 1).success) return
        setFlag(bit)
        talk(null, FURNACE_SECTIONS[placed])
        if (placed + 1 < PIECES.size) return
        val cleared = player.vars[LegendsVarps.progress] and (FURNACE_MASK shl FURNACE_SHIFT).inv()
        VarPlayerIntMapSetter.set(player, LegendsVarps.progress, cleared)
        invAddOrDrop(objRepo, LegendsObjs.heart)
        if (state in BRAVERY until HEART) setState(HEART)
    }

    private suspend fun ProtectedAccess.glowInRecess(recess: BoundLocInfo) {
        if (!invDel(inv, LegendsObjs.heart_glow, 1).success) return
        talk(null, "Placing the activated heart crystal in the recess")
        setFlag(BARRIER_OPEN)
        if (state in BRAVERY until AT_SOURCE) setState(AT_SOURCE)
        locRepo.change(recess, LegendsLocs.recess_full, RECESS_TICKS)
    }

    /** The shimmering field (2420-2421,4690): the source lies south once the heart is in place. */
    private suspend fun ProtectedAccess.walkBarrier(barrier: BoundLocInfo) {
        if (!flag(BARRIER_OPEN) && player.coords.z > barrier.coords.z) {
            talk(null, "Attempting to pass through the shimmering field")
            return
        }
        passThroughWall(barrier)
    }

    /* The Yommi tree, the totem and the last battle (part E) */

    private suspend fun ProtectedAccess.plantYommi(soil: BoundLocInfo) {
        if (state < POOL_RESTORED) {
            mes("Nothing interesting happens.")
            return
        }
        if (random.of(1, 100) > skillChance(player.herbloreLvl, PLANT_HERBLORE)) {
            mes("You fail to plant the seed correctly. You'll have to try again.") // Authored (the Wiki: "planted the seeds incorrectly").
            return
        }
        invDel(inv, LegendsObjs.yommi_seeds_germ, 1)
        runNodes(null, dialogue.section("Planting the Yommi tree").take(PLANT_BOXES), SimpleQuestHooks())
        locRepo.change(soil, LegendsLocs.tree_sapling, SAPLING_TICKS)
    }

    private suspend fun ProtectedAccess.waterYommi(sapling: BoundLocInfo) {
        runNodes(null, dialogue.section("Planting the Yommi tree").drop(PLANT_BOXES), SimpleQuestHooks())
        invReplace(inv, LegendsObjs.bowl_pure, 1, LegendsObjs.bowl_blessed)
        // "Only a brief window" (the Wiki) before the adult tree rots back into the soil.
        locRepo.change(sapling, LegendsLocs.tree_adult, ADULT_TICKS)
    }

    private suspend fun ProtectedAccess.carveYommi(tree: BoundLocInfo, into: LocType, box: Int) {
        if (player.woodcuttingLvl < CARVE_WOODCUTTING) {
            mes("You need a Woodcutting level of $CARVE_WOODCUTTING to cut the Yommi tree.") // Authored.
            return
        }
        runNodes(null, dialogue.section("Carving the tree").drop(box).take(2), SimpleQuestHooks())
        locRepo.change(tree, into, CARVED_TICKS)
    }

    private suspend fun ProtectedAccess.liftTotem() {
        if (carries(LegendsObjs.yommi_totem) || state >= GILDED) {
            mes("You already have a totem pole.") // Authored.
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough room to carry the totem pole.") // Authored.
            return
        }
        runNodes(null, dialogue.section("Carving the tree").drop(CARVE_LIFT_BOX), SimpleQuestHooks())
        invAdd(inv, LegendsObjs.yommi_totem)
    }

    private suspend fun ProtectedAccess.useYommiTotem(totem: BoundLocInfo) {
        when {
            state < POOL_RESTORED || state >= GILDED -> mes("Nothing interesting happens.")
            state >= DEMON_SLAIN -> finishTotem(totem)
            listOf(FINAL_KEY, SPEECH_KEY).any { spawns.active(player, it) != null } || HEROES.any { spawns.active(player, it.key) != null } ->
                mes("The demon is still here!") // Authored.
            else -> {
                if (state < FINAL_FIGHT) setState(FINAL_FIGHT)
                talk(null, "Using the Yommi totem on a totem pole")
                speech(player)
            }
        }
    }

    /**
     * He speaks, and hits four times while the player can't move. Then comes the next hero, if Viyeldi was slain and one of
     * them is left, or else his own fight, which starts with the drained prayer.
     */
    private fun speech(player: Player) {
        val done = player.vars[LegendsVarps.progress]
        val hero = HEROES.firstOrNull { done and VIYELDI_SLAIN != 0 && done and it.bit == 0 }
        val section = if (hero != null) "If Viyeldi was slain" else "After defeating all the heroes, or if Viyeldi wasn't slain, continued from above"
        for (node in dialogue.section(section)) if (node is Node.Box) player.mes(node.text.replace("[Hero]", hero?.section ?: ""))
        val key = if (hero != null) SPEECH_KEY else FINAL_KEY
        // Who teleported away, or died, keeps the prayer, and meets the hero on coming back.
        val next: (Player, Npc) -> Unit = { who, foe -> if (hero != null && fight.isNear(foe, who)) raiseHero(who, hero) }
        val demon =
            rise(player, key, LegendsNpcs.nezikchened, FINAL_TICKS, attack = false) { who, foe ->
                if (hero != null) next(who, foe) else finalDemonSlain(who)
            }
        fight.scene(demon, player, "free_hits") {
            if (hero != null) {
                spawns.despawn(player, key)
                next(player, demon)
            } else if (fight.isNear(demon, player)) {
                fight.scene(demon, player, "drain")
            }
        }
    }

    private fun raiseHero(player: Player, hero: Hero) {
        rise(player, hero.key, hero.npc, FINAL_TICKS) { who, foe -> heroSlain(who, hero, foe) }
    }

    private fun heroSlain(player: Player, hero: Hero, foe: Npc) {
        VarPlayerIntMapSetter.set(player, LegendsVarps.progress, player.vars[LegendsVarps.progress] or hero.bit)
        for (node in dialogue.section(hero.section)) if (node is Node.Box) player.mes(node.text)
        if (fight.isNear(foe, player)) speech(player)
    }

    private fun finalDemonSlain(player: Player) {
        if (player.questState(LEGENDS_QUEST) !in POOL_RESTORED until DEMON_SLAIN) return
        player.setQuestState(LEGENDS_QUEST, DEMON_SLAIN)
        for (node in dialogue.section("Defeating Nezikchened one last time")) if (node is Node.Box) player.mes(node.text)
    }

    private suspend fun ProtectedAccess.finishTotem(totem: BoundLocInfo) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "Gujuo offers you an awe inspiring totem pole." to {
                            invReplace(inv, LegendsObjs.yommi_totem, 1, LegendsObjs.gilded_totem)
                            false
                        }
                    )
            )
        locRepo.change(totem, LegendsLocs.totem_good, GOOD_TOTEM_TICKS)
        talk(null, "Finishing up", hooks)
        setState(GILDED)
    }

    /* Back at the guild: Radimus' training and the quest's end */

    private suspend fun ProtectedAccess.returnTotem(npc: Npc) {
        talk(npc, "Returning to Radimus Erkle")
        invDel(inv, LegendsObjs.gilded_totem, 1)
        setState(IN_GUILD)
    }

    private suspend fun ProtectedAccess.guildTraining(npc: Npc) {
        val intro = dialogue.section("Talking to Radimus inside the guild").takeWhile { it !is Node.Select }
        runNodes(npc, intro, SimpleQuestHooks())
        startDialogue(npc) {
            val train = choice2("Yes, I'll train now.", true, "No, I've got something else to do at the moment.", false)
            if (!train) {
                chatPlayer(neutral, "No, I've got something else to do at the moment.")
                chatNpc(neutral, "Very well. Return when you are able, but don't leave it too long. You'll benefit considerably from this training.")
                chatNpc(neutral, "Now, please excuse me for a while. I have other matters to attend to. Do feel free to explore the rest of the building.")
                return@startDialogue
            }
            chatPlayer(neutral, "Yes, I'll train now.")
            while (state < TRAINED) {
                val left = (TRAINED - state) / TRAINING_STEP
                chatNpc(neutral, "You can choose ${COUNT_WORDS[left]} skill${if (left == 1) "" else "s"} to increase your abilities in.")
                var page = 0
                var pick: Int
                do {
                    val skills = TRAINING_MENU[page]
                    pick =
                        choice4(
                            "* ${skills[0]} *", 0, "* ${skills[1]} *", 1, "* ${skills[2]} *", 2,
                            "--- Go to Skill Menu ${(page + 1) % TRAINING_MENU.size + 1} ----", -1,
                        )
                    if (pick < 0) page = (page + 1) % TRAINING_MENU.size
                } while (pick < 0)
                val name = TRAINING_MENU[page][pick]
                val stat = trainingStat(name)
                statAdvance(stat, TRAINING_XP * xpMods.get(player, stat))
                mesbox("The training increases your $name experience.")
                setState(
                    when (state) {
                        IN_GUILD -> TRAINED_ONCE
                        TRAINED_ONCE -> TRAINED_TWICE
                        TRAINED_TWICE -> TRAINED_THRICE
                        else -> TRAINED
                    }
                )
            }
            chatNpc(neutral, "Right, that's all the training I can offer you. I hope you're happy with your new skills. Do feel free to explore the rest of the building.")
        }
        // Transcript: "Congratulations! Quest complete!" follows the last training line at once.
        if (state >= TRAINED && state < COMPLETE) completeQuest(LEGENDS_QUEST)
    }

    private fun ProtectedAccess.trainingStat(name: String) =
        when (name) {
            "Attack" -> stats.attack
            "Defence" -> stats.defence
            "Strength" -> stats.strength
            "Hitpoints" -> stats.hitpoints
            "Prayer" -> stats.prayer
            "Magic" -> stats.magic
            "Woodcutting" -> stats.woodcutting
            "Crafting" -> stats.crafting
            "Smithing" -> stats.smithing
            "Herblore" -> stats.herblore
            "Agility" -> stats.agility
            else -> stats.thieving
        }

    /* The source (part D4): Echned Zekin, the dark dagger, Nezikchened again */

    private suspend fun ProtectedAccess.pushBoulder(boulder: Npc) {
        when {
            state < AT_SOURCE -> talk(null, "Trying to push the boulder")
            state < SOURCE_FREED -> echnedTalk(summonEchned(boulder))
            else -> {
                val pushed = flag(WATER_FLOWS)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "From the wrong angle:" to { false },
                                "From the correct angle:" to { !pushed },
                                "After it has already been pushed:" to { pushed },
                            )
                    )
                talk(null, "Pushing a boulder", hooks)
                setFlag(WATER_FLOWS)
                val pool = collision.nearestWalkable(boulder.coords.translate(0, -1), 2)
                locRepo.add(pool, LegendsLocs.source_pool, SOURCE_POOL_TICKS, LocAngle.West, LocShape.GroundDecor)
            }
        }
    }

    private fun ProtectedAccess.summonEchned(near: Npc): Npc {
        spawns.active(player, ECHNED_KEY)?.let { return it }
        val spot = collision.nearestWalkable(near.coords.translate(-1, 1), 2)
        return spawns.spawn(player, ECHNED_KEY, LegendsNpcs.echned, spot, ECHNED_TICKS)
    }

    private suspend fun ProtectedAccess.echnedTalk(echned: Npc) {
        when {
            // Authored (not Wiki): the dagger/spell was spent on him before a logout despawned
            // Nezikchened; he takes his true form again instead of a dead-end chat.
            flag(NEZIK_REVEALED) -> {
                if (spawns.active(player, NEZIKCHENED_SOURCE_KEY) != null) {
                    spawns.despawn(player, ECHNED_KEY)
                    return
                }
                mesbox("The spirit's form twists and darkens... Nezikchened stands before you once more!") // Authored (not Wiki).
                revealNezikchened()
            }
            state < BARGAINED -> {
                val hadDagger = carries(LegendsObjs.dark_dagger) || carries(LegendsObjs.glowing_dagger)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have the dark dagger:" to { !hadDagger },
                                "If the player has the dark dagger:" to { hadDagger },
                            ),
                        boxes =
                            mapOf(
                                "The spirit waves an arm and in front of you appears a dark dagger hewn from pure obsidian." to {
                                    invAddOrDrop(objRepo, LegendsObjs.dark_dagger)
                                    false
                                }
                            ),
                        options = mapOf("Ok, I'll do it." to { if (state < BARGAINED) setState(BARGAINED) }),
                    )
                talk(echned, "The Source of the Spring", hooks)
            }
            carries(LegendsObjs.glowing_dagger) -> {
                val section =
                    if (flag(VIYELDI_SLAIN)) "Talking to Echned with the glowing dagger (Dark Path)"
                    else "Talking to Echned after giving him the glowing dagger (Dark Path)"
                talk(echned, section)
                invDel(inv, LegendsObjs.glowing_dagger, 1)
                revealNezikchened()
            }
            carries(LegendsObjs.holy_force) -> {
                val hooks = SimpleQuestHooks(boxes = mapOf("The spirit extends a wraithlike finger towards you. You feel a searing pain jolt through your body..." to { hurt(ECHNED_WRATH); false }))
                talk(echned, "Talking to Echned with the Holy Force spell (Light Path)", hooks)
            }
            else -> talk(echned, "Talking to Echned again after agreeing to kill Viyeldi", SimpleQuestHooks(boxes = mapOf("The spirit slowly fades and then disappears." to { spawns.despawn(player, ECHNED_KEY); false })))
        }
    }

    private fun ProtectedAccess.darkDaggerBack(): SimpleQuestHooks =
        SimpleQuestHooks(
            options =
                mapOf(
                    "Yes, take the dagger back." to {
                        invDel(inv, LegendsObjs.dark_dagger, 1)
                        if (state == BARGAINED) setState(AT_SOURCE)
                    }
                )
        )

    /** The Light Path: Ungadulu turns the dark dagger into the Holy Force spell. */
    private suspend fun ProtectedAccess.daggerToUngadulu(npc: Npc) {
        if (state < BARGAINED || inv.isFull()) {
            mes("Nothing interesting happens.")
            return
        }
        talk(npc, "Using the dark dagger on Ungadulu (Light Path)")
        invReplace(inv, LegendsObjs.dark_dagger, 1, LegendsObjs.holy_force)
    }

    private suspend fun ProtectedAccess.castHolyForce() {
        val echned = spawns.active(player, ECHNED_KEY)
        if (echned == null || echned.coords.chebyshevDistance(player.coords) > HOLY_FORCE_RANGE) {
            mes("Nothing interesting happens.")
            return
        }
        talk(echned, "Using the Holy Force spell on Echned (Light Path)")
        invDel(inv, LegendsObjs.holy_force, 1)
        revealNezikchened()
    }

    /** Echned's true form: Nezikchened, fought at the source. The prayer is halved after the Holy Force spell (the quest's page). */
    private fun ProtectedAccess.revealNezikchened() {
        spawns.despawn(player, ECHNED_KEY)
        setFlag(NEZIK_REVEALED)
        val demon =
            spawns.spawn(player, NEZIKCHENED_SOURCE_KEY, LegendsNpcs.nezikchened, beside(player), NEZIKCHENED_TICKS, attack = true, onKilled = ::nezikchenedSourceKilled)
        // Viyeldi slain: he got his dagger back, and there was no spell.
        fight.scene(demon, player, if (flag(VIYELDI_SLAIN)) "drain" else "drain_half")
    }

    private fun nezikchenedSourceKilled(player: Player) {
        if (player.questState(LEGENDS_QUEST) !in AT_SOURCE until SOURCE_FREED) return
        player.setQuestState(LEGENDS_QUEST, SOURCE_FREED)
        player.mes("Nezikchened: This isn't over, Vacu.")
        player.mes("Nezikchened's unearthly frame crumbles into dust.")
    }

    /** The Dark Path: the blue hat raises Viyeldi's spirit, which the dark dagger can slay. */
    private suspend fun ProtectedAccess.takeBlueHat(hat: Obj) {
        if (flag(VIYELDI_SLAIN)) {
            talk(null, "Trying to take the wizard hat after killing Viyeldi")
            return
        }
        spawns.active(player, VIYELDI_KEY)?.let {
            talk(null, "Trying to take the hat while Viyeldi is walking around")
            return
        }
        val first = !flag(VIYELDI_MET)
        val spirit = spawns.spawn(player, VIYELDI_KEY, LegendsNpcs.viyeldi, collision.nearestWalkable(hat.coords, 1), VIYELDI_TICKS)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("First interaction:" to { first }, "Subsequent interactions:" to { !first })
            )
        // The spirit lingers a while: the Quick guide's stab is made while it's still about.
        talk(spirit, "Picking up the blue hat", hooks)
        setFlag(VIYELDI_MET)
    }

    private suspend fun ProtectedAccess.stabViyeldi(spirit: Npc) {
        if (state != BARGAINED) {
            mes("Nothing interesting happens.")
            return
        }
        talk(spirit, "Killing Viyeldi (Dark Path)")
        invReplace(inv, LegendsObjs.dark_dagger, 1, LegendsObjs.glowing_dagger)
        setFlag(VIYELDI_SLAIN)
        spawns.despawn(player, VIYELDI_KEY)
    }

    /**
     * Dragon Slayer II's Karamjan piece: Gujuo's temple hint takes his after-quest talk until it is found. Whether it
     * ran. (Named in full: this file's lines above stay where the stage-invisible notes cite them.)
     */
    private suspend fun ProtectedAccess.ds2TempleHint(npc: Npc): Boolean {
        val hint = org.rsmod.content.quests.dragonslayer2.Ds2Gujuo
        if (!hint.wants(player)) return false
        with(hint) { talkGujuo(npc) { dismissGujuo() } }
        return true
    }

    private suspend fun ProtectedAccess.scoopSource() {
        if (state < SOURCE_FREED || !flag(WATER_FLOWS)) {
            mes("Nothing interesting happens.")
            return
        }
        talk(null, "Scooping up some sacred water")
        invReplace(inv, LegendsObjs.bowl_blessed, 1, LegendsObjs.bowl_pure)
        if (state < POOL_RESTORED) setState(POOL_RESTORED)
    }

    /* Deeper into the caves (part B2): the bookcase crevice to the binding book */

    private suspend fun ProtectedAccess.searchBookcase() {
        var squeeze = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes please, I love crevices!" to { squeeze = true }))
        if (player.agilityLvl < CRAWL_AGILITY) {
            // The Quick guide: 50 Agility to squeeze behind the bookcase.
            mes("You need an Agility level of $CRAWL_AGILITY to squeeze into the crevice.") // Authored.
            return
        }
        talk(null, "Searching the bookcase", hooks)
        if (squeeze) telejump(collision.nearestWalkable(TUNNEL, 2))
    }

    private suspend fun ProtectedAccess.backThroughCrevice() {
        var squeeze = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Yes please!" to { squeeze = true }),
                boxes = mapOf("It looks like a crevice, you could possibly squeeze through." to { true }),
            )
        talk(null, "Going back through the crevice", hooks)
        if (squeeze) telejump(collision.nearestWalkable(BEHIND_BOOKCASE, 2))
    }

    /** The first ancient gate: picked from the north (50 Thieving, a lockpick); a lever opens it from the south. */
    private suspend fun ProtectedAccess.openLockpickGate(gate: BoundLocInfo, pick: Boolean) {
        if (player.coords.z < gate.coords.z) {
            talk(null, "Opening the gate from the other side")
            passThroughWall(gate)
            return
        }
        if (!pick) {
            talk(null, "Opening the first ancient gate")
            return
        }
        if (!carries(LegendsObjs.lockpick)) {
            mes("You need a lockpick to pick this lock.") // Authored (not Wiki).
            return
        }
        if (player.thievingLvl < LOCKPICK_THIEVING) {
            mes("You need a Thieving level of $LOCKPICK_THIEVING to pick this lock.") // Authored.
            return
        }
        // The Quick guide: a failed pick costs the lockpick. Authored: a level-scaled chance.
        if (random.of(1, 100) > skillChance(player.thievingLvl, LOCKPICK_THIEVING)) {
            invDel(inv, LegendsObjs.lockpick, 1)
            mes("You fail to pick the lock and your lockpick snaps.") // Authored (not Wiki).
            return
        }
        talk(null, "Lockpicking the ancient gate")
        passThroughWall(gate)
    }

    /** Three boulders (52 Mining, a pickaxe); a failed swing drains a Mining level. */
    private suspend fun ProtectedAccess.smashBoulder(boulder: BoundLocInfo) {
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to smash this boulder.") // Authored (not Wiki).
            return
        }
        if (player.miningLvl < BOULDER_MINING) {
            mes("You need a Mining level of $BOULDER_MINING to smash this boulder.") // Authored.
            return
        }
        // Rolled as the swing starts (the outcome shows after it lands).
        val failed = random.of(1, 100) > skillChance(player.miningLvl, BOULDER_MINING)
        anim(objTypes[pickaxe].pickaxeAnim)
        delay(BOULDER_TICKS)
        if (failed) {
            talk(null, "Failing to mine a boulder")
            statSub(stats.mining, constant = 1, percent = 0)
            return
        }
        // The boulder is 2x2: land just past it. Moved before the message, so closing the
        // dialogue early can't leave the player behind a smashed boulder.
        val north = player.coords.z > boulder.coords.z
        val dest = CoordGrid(player.coords.x, if (north) boulder.coords.z - 1 else boulder.coords.z + 2, 0)
        telejump(collision.nearestWalkable(dest, 1))
        talk(null, "Smashing the boulders to bits")
    }

    /** The second ancient gate: brute strength (50 Strength); a failure drains Strength. */
    private suspend fun ProtectedAccess.forceStrengthGate(gate: BoundLocInfo) {
        val deeper = player.coords.z > gate.coords.z - 1
        var force = false
        var success = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If going further into the cave:" to { deeper },
                        "If successful:" to { success },
                        "If unsuccessful:" to { !success },
                    ),
                options =
                    mapOf(
                        "Yes, I'm very strong, I'll force them open." to {
                            force = true
                            success =
                                player.strengthLvl >= STRENGTH_GATE &&
                                    random.of(1, 100) <= skillChance(player.strengthLvl, STRENGTH_GATE)
                        }
                    ),
            )
        talk(null, "Opening the second ancient gate", hooks)
        if (!force) return
        if (!success) {
            statSub(stats.strength, constant = STRENGTH_FAIL_DRAIN, percent = 0)
            return
        }
        passThroughWall(gate)
    }

    private suspend fun ProtectedAccess.jumpJaggedWall(wall: BoundLocInfo) {
        val jumped = random.of(1, 100) <= skillChance(player.agilityLvl, 1).coerceAtMost(JAGGED_MAX_CHANCE)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If successful:" to { jumped }, "If unsuccessful:" to { !jumped })
            )
        talk(null, "Crossing the jagged wall", hooks)
        if (!jumped) {
            player.queueHit(delay = 1, type = HitType.Typeless, damage = minOf(JAGGED_DAMAGE, player.hitpoints - 1).coerceAtLeast(0))
            return
        }
        telejump(if (northWestOfJaggedWalls(player.coords)) JAGGED_SOUTH_EAST else JAGGED_NORTH_WEST)
    }

    /** The two jagged walls stand on one diagonal line, 2789,9295 to 2790,9296. */
    private fun northWestOfJaggedWalls(at: CoordGrid): Boolean = at.z - at.x > JAGGED_WALL.z - JAGGED_WALL.x

    /** The marked wall's two faces are two objects, each in reach from its own side only. */
    private fun ProtectedAccess.throughMarkedWall(wall: BoundLocInfo) {
        telejump(if (wall.coords == MARKED_WALL_OUTSIDE) MARKED_WALL_INNER_LANDING else MARKED_WALL_OUTER_LANDING)
    }

    /**
     * Until rsmod-backlog#1303 the walls could put a player on one of three tiles inside the solid rock. Whoever was
     * saved there comes out on the side they were going to (at the jagged wall, reached from both sides: further in).
     * Nobody can walk to these tiles.
     */
    private fun outOfTheRock(player: Player) {
        val out = ROCK_EXITS[player.coords] ?: return
        if (player.questState(LEGENDS_QUEST) >= STARTED) player.coords = out
    }

    /**
     * A walkable tile outside the octagram beyond flame wall [loc]: outward from the octagram's middle, not from
     * the player's tile (rsmod-backlog#1304: from 4 inside tile and wall pairs the old step, and its nearest
     * walkable tile, came out inside). The diagonal step first, then straight out along either axis, one tile
     * then two.
     */
    private fun outside(loc: CoordGrid): CoordGrid {
        val dx = if (loc.x * 2 > OCTAGRAM_X.first + OCTAGRAM_X.last) 1 else -1
        val dz = if (loc.z * 2 > OCTAGRAM_Z.first + OCTAGRAM_Z.last) 1 else -1
        for (r in 1..2) {
            for (step in listOf(loc.translate(dx * r, dz * r), loc.translate(dx * r, 0), loc.translate(0, dz * r))) {
                if (!inOctagram(step) && (collision[step.x, step.z, step.level] and STAND_BLOCKED) == 0) return step
            }
        }
        return collision.nearestWalkable(loc.translate(dx, dz), 1)
    }

    private val ProtectedAccess.runesPlaced: Int
        get() = (player.vars[LegendsVarps.progress] shr RUNES_SHIFT) and RUNES_MASK

    private fun ProtectedAccess.setRunesPlaced(count: Int) {
        val v = player.vars[LegendsVarps.progress] and (RUNES_MASK shl RUNES_SHIFT).inv()
        VarPlayerIntMapSetter.set(player, LegendsVarps.progress, v or (count shl RUNES_SHIFT))
    }

    private suspend fun ProtectedAccess.useMarkedWall(wall: BoundLocInfo) {
        if (runesPlaced < RUNE_ORDER.size) {
            talk(null, "Using the marked wall")
            return
        }
        talk(null, "Using the marked wall after inserting all the runes")
        throughMarkedWall(wall)
    }

    private suspend fun ProtectedAccess.searchMarkedWall(wall: BoundLocInfo) {
        if (runesPlaced < RUNE_ORDER.size) {
            talk(null, "Searching the marked wall")
            return
        }
        var go = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Investigate the outline of the door." to { go = true })
            )
        talk(null, "Searching the marked wall after inserting all the runes", hooks)
        if (go) useMarkedWall(wall)
    }

    /** "SMELL": soul, mind, earth, law, law. A wrong rune burns and starts the sequence over. */
    private suspend fun ProtectedAccess.runeOnWall(wall: BoundLocInfo, rune: ObjType) {
        val placed = runesPlaced
        if (placed >= RUNE_ORDER.size) {
            talk(null, "Using the marked wall after inserting all the runes")
            throughMarkedWall(wall)
            return
        }
        if (rune.id != RUNE_ORDER[placed].id) {
            val name = objTypes[rune].name
            val hooks = SimpleQuestHooks(rewrites = { it.replace("[rune name]", name) })
            talk(null, "Using the wrong rune on the marked wall", hooks)
            if (invDel(inv, rune, 1).success) objRepo.add(rune, player.coords, DROP_TICKS, player)
            setRunesPlaced(0)
            return
        }
        if (!invDel(inv, rune, 1).success) return
        setRunesPlaced(placed + 1)
        if (placed + 1 < RUNE_ORDER.size) {
            talk(null, RUNE_SECTIONS[placed])
            return
        }
        var go = false
        // "Yes, I'll go through!" answers with a bare "below" (the next section): claimed here, or
        // the dialogue runner repeats the menu forever (run 47984343758).
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Yes, I'll go through!" to { go = true }),
                actions = mapOf("below" to { go = true }),
            )
        talk(null, RUNE_SECTIONS[placed], hooks)
        if (go) throughMarkedWall(wall)
    }

    /** Each carved rock takes one gem, in order of Crafting level (Quest Helper's rock tiles). */
    private suspend fun ProtectedAccess.gemOnRock(rock: BoundLocInfo, gem: ObjType) {
        val index = LegendsObjs.gems.indexOfFirst { it.id == gem.id }
        val bit = 1 shl (GEMS_SHIFT + index)
        if (GEM_ROCKS[index] != rock.coords || flag(bit)) {
            talk(null, "Inserting the wrong gem onto a carved rock")
            return
        }
        if (!invDel(inv, gem, 1).success) return
        val name = objTypes[gem].name.lowercase()
        talk(null, "Inserting the right gem onto the right carved rock", SimpleQuestHooks(rewrites = { it.replace("[gem name]", name) }))
        setFlag(bit)
        if (LegendsObjs.gems.indices.all { flag(1 shl (GEMS_SHIFT + it)) }) {
            talk(null, "After placing the last gem")
            // The binding book can be lost and earned again: the gems go back in each time.
            val cleared = player.vars[LegendsVarps.progress] and (GEMS_MASK shl GEMS_SHIFT).inv()
            VarPlayerIntMapSetter.set(player, LegendsVarps.progress, cleared)
            objRepo.add(LegendsObjs.binding_book, collision.nearestWalkable(GEM_ROOM_MIDDLE, 2), BOOK_TICKS, player)
        }
    }

    /* The golden bowl, the reeds and the sacred pool */

    private suspend fun ProtectedAccess.makeBowl() {
        if (state < PURE_WATER) {
            mes("Nothing interesting happens.")
            return
        }
        if (!player.hasTool(LegendsObjs.hammer)) {
            mes("You need a hammer to work the metal with.")
            return
        }
        val bars = invTotal(inv, LegendsObjs.gold_bar)
        var make = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With only 1 gold bar:" to { bars < 2 },
                        "With 2 gold bars:" to { bars >= 2 },
                    ),
                options = mapOf("Yes." to { make = bars >= 2 }),
                rewrites = { it.replace("solid gowl", "solid gold") },
                boxes = mapOf("You forge a beautiful bowl from solid gowl." to { true }),
            )
        talk(null, "Making the golden bowl", hooks)
        if (!make) return
        anim(LegendsSeqs.smith)
        delay(SMITH_TICKS)
        // The Quick guide: "You can fail this." Authored odds: 50 Smithing always succeeds, else 3 in 4.
        if (player.smithingLvl < BOWL_SMITHING && random.of(BOWL_FAIL_ODDS) == 0) {
            mes("You fail to shape the gold into a bowl.") // Authored (not Wiki).
            return
        }
        if (!invDel(inv, LegendsObjs.gold_bar, 2).success) return
        invAdd(inv, LegendsObjs.bowl)
        mes("You forge a beautiful bowl from solid gold.")
    }

    private suspend fun ProtectedAccess.takeReeds() {
        if (!carries(LegendsObjs.machete)) {
            mes("You need a machete to cut the reeds.") // Authored (Quick guide: machete on the reeds).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough room in your inventory.")
            return
        }
        invAdd(inv, LegendsObjs.reed)
        mes("You cut a hollow reed.") // Authored.
    }

    private suspend fun ProtectedAccess.reedOnPool() {
        if (poolPolluted()) {
            talk(null, "Attempting to take more holy water")
            if (state < POOL_DRIED) setState(POOL_DRIED)
            return
        }
        when {
            carries(LegendsObjs.bowl_blessed) -> {
                val hooks = SimpleQuestHooks(rewrites = { it.replace("enchanted vial", "blessed golden bowl") })
                talk(null, "Using a hollow reed on the pool with an enchanted vial", hooks)
                invReplace(inv, LegendsObjs.bowl_blessed, 1, LegendsObjs.bowl_pure)
                invDel(inv, LegendsObjs.reed, 1)
            }
            carries(LegendsObjs.bowl) -> {
                val hooks = SimpleQuestHooks(rewrites = { it.replace("your vial", "your golden bowl") })
                talk(null, "Using a hollow reed on the pool with an empty gold bowl", hooks)
                invReplace(inv, LegendsObjs.bowl, 1, LegendsObjs.bowl_water)
                invDel(inv, LegendsObjs.reed, 1)
            }
            else -> talk(null, "Investigating the water pool")
        }
    }

    private fun ProtectedAccess.dismissGujuo() {
        gujuos.remove(player.uid.packed)?.takeIf { it.isSlotAssigned }?.let { npcRepo.del(it, Int.MAX_VALUE) }
    }

    private fun inKharazi(c: CoordGrid): Boolean =
        c.level == 0 && ((c.x in 2941..2985 && c.z in 2875..2948) || (c.x in 2753..2940 && c.z in 2873..2938))

    companion object {
        const val INELIGIBLE_LINE =
            "I'm very sorry but you need to complete more quests before you can go on this quest. " +
                "Additionally you need to gain [#] more quest points. They don't call it the Legends Guild for nothing you know!"

        const val STARTED = 1
        const val MAPPED = 2
        const val BULLROARER = 3
        const val MET_GUJUO = 4
        const val SEEK_UNGADULU = 5
        /** In the Shaman Caves (QH 5-7 "investigating the cave"). */
        const val IN_CAVES = 6
        /** Investigated the fire wall: Ungadulu asked for pure water (QH talkedToUngadulu). */
        const val FIRE_WALL = 7
        /** Gujuo told of the sacred pool and the vessel (QH 8-11 "solving the caves"). */
        const val PURE_WATER = 8
        /** Nezikchened driven out of Ungadulu (QH 12 talkingToUngadulu). */
        const val FREED = 12
        /** The Yommi seeds soaked in pure water (QH 13 plantSeedAttempt). */
        const val GERMINATED = 13
        /** The sacred pool found fouled with sludge (QH 14 learnAboutThePool). */
        const val POOL_DRIED = 14
        /** Gujuo's bravery potion for the journey to the source (QH 15 reachingTheDeeperCaves). */
        const val BRAVERY = 15
        /** Down the winch into the Viyeldi caves (QH 16 solvingViyeldiCaves). */
        const val IN_VIYELDI = 16
        /** The heart crystal fused (QH 17 useHeart). */
        const val HEART = 17
        /** Through the shimmering field to the source (QH 18 attemptToPushBoulder). */
        const val AT_SOURCE = 18
        /** Echned's bargain struck: the dark dagger in hand (QH 20). */
        const val BARGAINED = 20
        /** Nezikchened beaten at the source (QH 22 saveTheSource). */
        const val SOURCE_FREED = 22
        /** The old totem's demon woken (QH 30-34 placingTheTotem). */
        const val FINAL_FIGHT = 30
        /** Nezikchened slain for good (QH 35 useTotemOnTotemAgain). */
        const val DEMON_SLAIN = 35
        /** The new totem in place; Gujuo's gilded totem in hand (QH 45 returnWithTotem). */
        const val GILDED = 45
        /** In the guild; each training pick +5 (QH 50-65 talkToRadimusInGuild). */
        const val IN_GUILD = 50
        const val TRAINING_STEP = 5
        const val TRAINED_ONCE = 55
        const val TRAINED_TWICE = 60
        const val TRAINED_THRICE = 65
        /** All four trainings taken (QH 70 talkToRadimusInGuildAgain). */
        const val TRAINED = 70
        /** The source cleansed: the pool runs pure again (QH 22 saveTheSource done). */
        const val POOL_RESTORED = 25
        const val COMPLETE = 75

        const val QUEST_POINTS = 107
        const val CRAFTING_LEVEL = 50
        const val NOTES_FEE = 30
        const val MAP_TICKS = 3
        const val MAP_FAIL_ODDS = 4
        const val FORESTER_RANGE = 6
        const val GUJUO_TICKS = 200

        /* legends_progress bits */
        const val MAP_WEST = 1 shl 0
        const val MAP_MIDDLE = 1 shl 1
        const val MAP_EAST = 1 shl 2
        /** Bits 3-5: SMELL runes placed (0-5). */
        const val RUNES_SHIFT = 3
        const val RUNES_MASK = 7
        /** Bits 6-12: gems standing on their carved rocks (reset when the book appears). */
        const val GEMS_SHIFT = 6
        const val GEMS_MASK = 0x7F
        /** Bit 13: drank the bravery potion (the winch's fear is gone for good). */
        const val BRAVE = 1 shl 13
        /** Bit 14: a rope tied to the winch (searching it brings the rope back). */
        const val WINCH_ROPE = 1 shl 14
        /** Bits 15-17: crystal pieces in the furnace (reset when the heart is fused). */
        const val FURNACE_SHIFT = 15
        const val FURNACE_MASK = 7
        /** Bit 18: the glowing heart in the recess; the shimmering field lets you through. */
        const val BARRIER_OPEN = 1 shl 18
        /** Bit 19: Viyeldi slain with the dark dagger (his heroes rise again at the totem). */
        const val VIYELDI_SLAIN = 1 shl 19
        /** Bit 20: a boulder pushed off the source. */
        const val WATER_FLOWS = 1 shl 20
        /** Bit 21: Viyeldi's spirit already met once. */
        const val VIYELDI_MET = 1 shl 21
        /**
         * Bit 25: Echned has shown his true face at the source (the glowing dagger or Holy Force is
         * spent). A logout despawns Nezikchened; pushing the boulder again brings him back.
         */
        const val NEZIK_REVEALED = 1 shl 25
        /** Bits 22-24: each corrupted hero slain at the totem (they don't rise again). */
        private val HEROES =
            listOf(
                Hero(LegendsNpcs.san, "legends_hero_san", 1 shl 22, "San Tojalon"),
                Hero(LegendsNpcs.irvig, "legends_hero_irvig", 1 shl 23, "Irvig Senay"),
                Hero(LegendsNpcs.ranalph, "legends_hero_ranalph", 1 shl 24, "Ranalph Devere"),
            )

        /** Quest Helper's map zones (westKharazi, middleKharazi, eastKharazi). */
        val WEST_X = 2753..2815
        val MIDDLE_X = 2816..2879
        val EAST_X = 2880..2985
        val SECTION_Z = 2880..2940

        /** Where Gujuo leaves you: by the foresters south of Shilo (QH useNotes 2867,2942). */
        val JUNGLE_EDGE = CoordGrid(2867, 2944, 0)

        /** Inside the Shaman Caves' entrance (QH caveRoom1P2, by the cave entrance 2772-2773,9342). */
        val CAVE_ARRIVAL = CoordGrid(2774, 9340, 0)
        /** Outside the mossy rocks (2780-2782,2935-2936). */
        val MOSSY_ROCK_OUTSIDE = CoordGrid(2782, 2938, 0)

        const val CRAWL_AGILITY = 50
        const val CRAWL_BASE_CHANCE = 70
        const val CRAWL_FAIL_DAMAGE = 3
        const val FIRE_DAMAGE = 5
        const val BLESS_PRAYER = 42
        const val BLESS_FAIL_ODDS = 4
        const val BLESS_FAIL_DRAIN = 5
        const val BOWL_SMITHING = 50
        const val BOWL_FAIL_ODDS = 4
        const val SMITH_TICKS = 3
        const val LOCKPICK_THIEVING = 50
        const val BOULDER_MINING = 52
        const val BOULDER_TICKS = 3
        const val STRENGTH_GATE = 50
        const val STRENGTH_FAIL_DRAIN = 1
        const val JAGGED_MAX_CHANCE = 90
        const val JAGGED_DAMAGE = 2
        const val DROP_TICKS = 200
        const val BOOK_TICKS = 300
        const val YOMMI_SEEDS = 3
        const val MAGIC_GATE_Z = 9315
        const val FURNACE_CRAFTING = 50
        const val ECHNED_KEY = "legends_echned"
        const val ECHNED_TICKS = 300
        const val ECHNED_WRATH = 5
        const val HOLY_FORCE_RANGE = 6
        const val NEZIKCHENED_SOURCE_KEY = "legends_nezikchened_source"
        const val VIYELDI_KEY = "legends_viyeldi"
        const val VIYELDI_TICKS = 100
        const val SOURCE_POOL_TICKS = 300
        const val PLANT_HERBLORE = 45
        const val PLANT_BOXES = 3
        const val CARVE_WOODCUTTING = 50
        const val CARVE_LIFT_BOX = 6
        const val SAPLING_TICKS = 100
        const val ADULT_TICKS = 50
        const val CARVED_TICKS = 200
        const val GOOD_TOTEM_TICKS = 500
        const val FINAL_KEY = "legends_nezikchened_final"
        const val FINAL_TICKS = 500
        const val SPEECH_KEY = "legends_nezikchened_speech"
        const val TRAINING_XP = 30_000.0
        val COUNT_WORDS = listOf("no", "one", "two", "three", "four")
        val TRAINING_MENU =
            listOf(
                listOf("Attack", "Defence", "Strength"),
                listOf("Hitpoints", "Prayer", "Magic"),
                listOf("Woodcutting", "Crafting", "Smithing"),
                listOf("Herblore", "Agility", "Thieving"),
            )
        const val HAT_TOUCH =
            "Your hand passes through the hat as though it wasn't there at all. Instantly, the other clothes begin to animate and walk towards you!"
        const val RECESS_TICKS = 200

        val PIECES
            get() = listOf(LegendsObjs.chunk, LegendsObjs.hunk, LegendsObjs.lump)
        val WARRIORS
            get() =
                listOf(
                    LegendsNpcs.san to LegendsObjs.chunk,
                    LegendsNpcs.irvig to LegendsObjs.hunk,
                    LegendsNpcs.ranalph to LegendsObjs.lump,
                )
        /** By how many pieces are already in (the Wiki's chunk/hunk/lump order of messages). */
        val FURNACE_SECTIONS =
            listOf("Placing in the chunk of crystal", "Placing in the hunk of crystal", "Placing in the lump of crystal")
        const val WINCH_ROPE_TICKS = 500
        const val CUPBOARD_OPEN_TICKS = 300
        const val WINCH_SLIP_ODDS = 5
        const val WINCH_FALL_DAMAGE = 15
        const val PATH_AGILITY = 50
        const val PATH_AGILITY_DRAIN = 3
        const val PATH_GRIP_DAMAGE = 3
        const val PATH_MAJOR_CAP = 49

        /** The third ancient gate (2762,9313 south face, 2762,9317 north face) and the winch room. */
        val MAGIC_GATE_SOUTH = CoordGrid(2763, 9311, 0)
        val MAGIC_GATE_NORTH = CoordGrid(2763, 9319, 0)
        val WINCH_ROOM = CoordGrid(2760, 9327, 0)
        /** The tall ledge by the climbing rope (2377,4711) and the blue hat (2379,4712). */
        val VIYELDI_LANDING = CoordGrid(2378, 4712, 0)
        /** The cavern floor below the path, among San Tojalon's spawns (Wiki 2393,4713). */
        val VIYELDI_FLOOR = CoordGrid(2392, 4711, 0)

        /**
         * The six crossings down from the rope (Wiki "Viyeldi caves": "Climb-over several rocky ledges"), each a map loc
         * (cache map square 37,73) between two walled areas, and the walkable tile beside it on each side: the landing,
         * the pockets between them, then the cavern floor past viycaves_climbrock3.
         */
        val PATH_SIDES: Map<CoordGrid, Pair<CoordGrid, CoordGrid>> =
            mapOf(
                CoordGrid(2377, 4717, 0) to (CoordGrid(2378, 4717, 0) to CoordGrid(2376, 4717, 0)), // rocky_ledge
                CoordGrid(2377, 4728, 0) to (CoordGrid(2377, 4727, 0) to CoordGrid(2378, 4728, 0)), // rocky_ledge1
                CoordGrid(2382, 4729, 0) to (CoordGrid(2382, 4730, 0) to CoordGrid(2382, 4728, 0)), // rocky_ledge2
                CoordGrid(2387, 4728, 0) to (CoordGrid(2387, 4727, 0) to CoordGrid(2388, 4728, 0)), // viycaves_climbrock1
                CoordGrid(2390, 4724, 0) to (CoordGrid(2390, 4725, 0) to CoordGrid(2390, 4723, 0)), // viycaves_climbrock2
                CoordGrid(2390, 4718, 0) to (CoordGrid(2390, 4719, 0) to CoordGrid(2390, 4717, 0)), // viycaves_climbrock3
            )

        /** Wiki skilling chance: 30/256 at level 1 to 253/256 at 99. */
        fun pathChance(level: Int): Int = 30 + (253 - 30) * (level.coerceIn(1, 99) - 1) / 98

        val CHARGE_SPELLS
            get() =
                listOf(
                    LegendsComponents.charge_water to LegendsObjs.spell_water,
                    LegendsComponents.charge_earth to LegendsObjs.spell_earth,
                    LegendsComponents.charge_fire to LegendsObjs.spell_fire,
                    LegendsComponents.charge_air to LegendsObjs.spell_air,
                )
        const val NEZIKCHENED_KEY = "legends_nezikchened"
        const val NEZIKCHENED_TICKS = 500
        const val NEZIKCHENED_BOLT = 20

        /** Quest Helper's fire1 zone: the flaming octagram, Ungadulu at its middle (2792,9328). */
        val OCTAGRAM_X = 2789..2796
        val OCTAGRAM_Z = 9325..9332
        val OCTAGRAM_INSIDE = CoordGrid(2791, 9328, 0)
        /** A tile nobody can stand on (as nearestWalkable's test). */
        const val STAND_BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        /** In the octagram, where he fights. */
        val NEZIKCHENED_SPOT = CoordGrid(2793, 9330, 0)

        /** Behind the easternmost bookcase (QH caveRoom1P2) and the tunnel past it (caveRoom2P2). */
        val BEHIND_BOOKCASE = CoordGrid(2795, 9338, 0)
        val TUNNEL = CoordGrid(2800, 9340, 0)
        /** The marked wall's face in the cave, and the open tile right by each of its two faces (from the game's map). */
        val MARKED_WALL_OUTSIDE = CoordGrid(2779, 9305, 0)
        val MARKED_WALL_OUTER_LANDING = CoordGrid(2780, 9305, 0)
        val MARKED_WALL_INNER_LANDING = CoordGrid(2775, 9303, 0)
        /** One of the two jagged walls, and the open tile on each side of them. */
        val JAGGED_WALL = CoordGrid(2789, 9295, 0)
        val JAGGED_NORTH_WEST = CoordGrid(2789, 9296, 0)
        val JAGGED_SOUTH_EAST = CoordGrid(2790, 9295, 0)
        /** Solid tiles the walls used to land on, and where a player saved there comes out. */
        val ROCK_EXITS =
            mapOf(
                CoordGrid(2778, 9304, 0) to MARKED_WALL_INNER_LANDING,
                CoordGrid(2777, 9304, 0) to MARKED_WALL_OUTER_LANDING,
                CoordGrid(2791, 9297, 0) to JAGGED_NORTH_WEST,
            )

        /** The middle of the carved-rock cavern, where the binding book appears. */
        val GEM_ROOM_MIDDLE = CoordGrid(2769, 9297, 0)

        val RUNE_ORDER =
            listOf(LegendsObjs.soul_rune, LegendsObjs.mind_rune, LegendsObjs.earth_rune, LegendsObjs.law_rune, LegendsObjs.law_rune)
        val RUNE_SECTIONS =
            listOf(
                "Using a soul rune on the marked wall",
                "Using a mind rune on the marked wall",
                "Using a earth rune on the marked wall",
                "Using a law rune on the marked wall",
                "Using another law rune on the marked wall",
            )

        /** Quest Helper's gem tiles, in [LegendsObjs.gems] order (opal, jade, red topaz, ...). */
        val GEM_ROCKS =
            listOf(
                CoordGrid(2764, 9309, 0),
                CoordGrid(2771, 9303, 0),
                CoordGrid(2772, 9295, 0),
                CoordGrid(2781, 9291, 0),
                CoordGrid(2757, 9297, 0),
                CoordGrid(2767, 9289, 0),
                CoordGrid(2774, 9287, 0),
            )

        /** Authored success odds: 70% at the requirement, +2% a level, at most 95%. */
        fun skillChance(level: Int, required: Int): Int = (CRAWL_BASE_CHANCE + (level - required) * 2).coerceIn(0, 95)

        val LEGENDS_QUEST =
            QuestDef(
                name = "Legends' Quest",
                varp = { LegendsVarps.quest },
                complete = COMPLETE,
                questPoints = 4,
                rewards =
                    listOf(
                        "4 x 30,000 experience in skills of your choice",
                        "Access to the Legends' Guild",
                    ),
                scrollObj = { LegendsObjs.notes_complete },
                listRow = "quest_legends", // the cache dbrow (not quest_legendsquest)
            )
    }
}

/** A corrupted hero Nezikchened raises at the totem when Viyeldi was slain. */
internal data class Hero(val npc: NpcType, val key: String, val bit: Int, val section: String)

