package org.rsmod.content.quests.dragonslayer

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.generic.locs.doors.DoorTranslations
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.sameSideOfWall
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.stepThroughWall
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer I (OSRS Wiki). `dragonquest` varp (cache db end state 10; the cache multinpcs show
 * Elvarg for 1-8, Jenkins on the ship up to 7, Ned on the ship from 7 and on Crandor from 8):
 * 1 the Guildmaster sent you to Oziach, 2 Oziach's task (kill Elvarg), 3 the Guildmaster explained
 * the map / ship / shield, 7 Ned hired (map handed over), 8 shipwrecked on Crandor, 9 Elvarg slain,
 * 10 complete (Oziach or the Guildmaster: 18,650 Strength and Defence xp, 2 QP). 32 QP to start
 * when the QuestGates toggle is on.
 *
 * The map: Melzar's piece (maze key from the Guildmaster; red / orange / yellow / blue keys from
 * the zombie rat, ghost, skeleton and zombie key-carriers, magenta from Melzar, green from the
 * lesser demon; each colour door eats its key; the chest behind the green door), Thalzar's (silk,
 * wizard's mind bomb, unfired bowl and lobster pot on the Dwarven Mine magic door - cache varbits
 * `dragonslayer_used_*` - then the Oracle's chest), Lozar's (Wormbrain: 10,000 coins or kill him).
 * The Lady Lumbridge: 2,000 coins to Klarense, three planks + 30 steel nails each (hammer) on the
 * hull hole (`dragonslayer_ship_*_fixed`); Ned captains once he has the map. Duke Horacio gives
 * the anti-dragon shield. The voyage is a cutscene on an instance of the ship (dialogue, Elvarg,
 * the storm) ending on Crandor's beach; the volcano hole leads to Elvarg (dragonfire comes from the
 * combat module's dragonfire table). Server varp `ds1_progress`: ship bought, Wormbrain paid.
 *
 * Map-piece gates (OSRS Wiki, Dragon Slayer I): "If you didn't ask the Guildmaster about Thalzar's
 * map piece, you won't have the option to ask the Oracle about the map" and "If you didn't ask the
 * Guildmaster about Lozar's map piece, you will not be able to attack Wormbrain" (paying him is
 * gated the same way here). The two chests need the Guildmaster's briefing (state 3) but not its
 * topic: reaching them (the maze, the opened magic door) is the proof. Before the briefing they
 * hint at the missing step instead of saying "empty". Attacks can't be vetoed (no can-attack hook
 * in PvN combat), so a gated Wormbrain kill gives the hint and drops nothing; he respawns (a map
 * spawn) for a re-kill. Items and trades happen inside the dialogue hooks, so closing the chat
 * after a "hands you" / "You buy" box keeps what the box said.
 *
 * Approximate: the maze monsters' spawn tiles, the gangplank / beach / lair landing tiles.
 * The Karamja secret passage (the hidden wall) opens after the wreck. Not done: the sawmill
 * operator's planks, Klarense on Crandor, the
 * other captains' refusals, Elvarg's head collection.
 */
class DragonSlayer
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val cutscenes: CutsceneRunner,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Players who came through the secret wall from the Karamja side (Karamja Medium: Crandor). */
    // transient: one dungeon walk (wall -> rope); a relog only means walking back through the wall,
    // and the diary bit itself is a Perm varbit once the rope is climbed.
    private val fromKaramja = HashSet<Int>()

    private val dialogue by lazy { QuestDialogue.load(DragonSlayer::class.java, "dragon_slayer") }

    private val voyageSpeakers: Map<String, NpcType> by lazy {
        mapOf(
            "Captain Ned" to Ds1Npcs.ned_cutscene,
            "Cabin Boy Jenkins" to Ds1Npcs.jenkins_cutscene,
        )
    }

    override fun ScriptContext.startup() {
        // Ryan: the journal only said "I have started this quest". While collecting (state 3-6)
        // list what's still needed, struck once found (OSRS shows each piece as found).
        JournalStages.registerExtra(DRAGON_SLAYER) { journalChecklist(it) }
        // ::questcomplete only: Duke Horacio gives the anti-dragon shield mid-quest.
        QuestRewards.keepItems(DRAGON_SLAYER, QuestRewards.KeptItem(Ds1Objs.shield))
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(DRAGON_SLAYER) {
            statAdvance(stats.strength, REWARD_XP * xpMods.get(player, stats.strength))
            statAdvance(stats.defence, REWARD_XP * xpMods.get(player, stats.defence))
        }
        onNpcOpLabel(npcTypes, Ds1Npcs.guildmaster, "Talk-to") { talkGuildmaster(it) }
        onNpcOpLabel(npcTypes, Ds1Npcs.oziach, "Talk-to") { talkOziach(it) }
        onNpcOpLabel(npcTypes, Ds1Npcs.oracle, "Talk-to") { talkOracle(it) }
        onNpcOpLabel(npcTypes, Ds1Npcs.wormbrain, "Talk-to") { talkWormbrain(it) }
        // Wormbrain is locked in a Port Sarim cell: OSRS talks to him through the bars (no tile
        // reaches him by walking; npc_barriers.tsv, NpcReachSweepTest).
        onNpcOpLabel(npcTypes, Ds1Npcs.klarense, "Talk-to") { talkKlarense(it) }
        with(QuestTalk) {
            register(npcTypes, Ds1Npcs.ned, DRAGON_SLAYER, wants = { wantsNed() }) { talkNed(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(Ds1Npcs.ned, Ds1Objs.map) { questTalk(it.npc, Ds1Npcs.ned) }
            onOpNpcU(Ds1Npcs.ned, Ds1Objs.map_melzar) { questTalk(it.npc, Ds1Npcs.ned) }
            onOpNpcU(Ds1Npcs.ned, Ds1Objs.map_thalzar) { questTalk(it.npc, Ds1Npcs.ned) }
            onOpNpcU(Ds1Npcs.ned, Ds1Objs.map_lozar) { questTalk(it.npc, Ds1Npcs.ned) }
            register(npcTypes, Ds1Npcs.duke, DRAGON_SLAYER, wants = { needsShield() }) {
                runQuestSection(it, dialogue, "Talking to Duke Horacio", shieldHooks())
            }
        }
        onNpcOpLabel(npcTypes, Ds1Npcs.ned_ship, "Talk-to") { talkNedOnShip(it) }
        onNpcOpLabel(npcTypes, Ds1Npcs.jenkins, "Talk-to") { talkJenkins(it) }
        onEvent<NpcKilledEvent> { npcKilled(this) }

        // Melzar's Maze
        onLocOpLabel(locTypes, Ds1Locs.maze_door, "Open") { mazeDoor(it) }
        onLocOpLabel(locTypes, Ds1Locs.maze_exit, "Open") { mazeExit(it) }
        for (door in Ds1Locs.colour_doors) {
            onLocOpLabel(locTypes, door.shut, "Open") { colourDoor(it, door) }
        }
        onLocOpLabel(locTypes, Ds1Locs.wardrobe, "Open") { searchWardrobe() }
        onLocOpLabel(locTypes, Ds1Locs.bookshelves, "Search") {
            runQuestSection(null, dialogue, "Searching bookshelves")
        }
        onLocOpLabel(locTypes, Ds1Locs.melzar_chest, "Open") {
            mapChest(Ds1Objs.map_melzar, "Searching the chest")
        }

        // Thalzar's door and the Oracle's chest
        // Bound on every magic-door variant: the map's door can show as another one (skilling's
        // F2P runner: silk on the door at 3050,9839 said "Nothing interesting happens").
        for (door in Ds1Locs.magic_doors) {
            for (item in Ds1Objs.oracle_items) {
                onOpLocU(door, item) { useOnMagicDoor(item) }
            }
        }
        onLocOpLabel(locTypes, Ds1Locs.magic_door, "Open") { magicDoor(it) }
        onLocOpLabel(locTypes, Ds1Locs.oracle_chest, "Open") {
            mapChest(Ds1Objs.map_thalzar, "Searching the chest (2)")
        }

        // The map
        for ((piece, section) in Ds1Objs.studies) {
            onHeldOpLabel(objTypes, piece, "Study") { runQuestSection(null, dialogue, section) }
        }
        // OpHeldU is order-independent: register each unordered pair once.
        val pieces = Ds1Objs.pieces
        for (i in pieces.indices) {
            for (j in i + 1 until pieces.size) {
                onOpHeldU(pieces[i], pieces[j]) { joinMap() }
            }
        }

        // The Lady Lumbridge
        onLocOpLabel(locTypes, Ds1Locs.gangplank_on, "Cross") { board() }
        onLocOpLabel(locTypes, Ds1Locs.gangplank_off, "Cross") { telejump(PORT_SARIM_DOCK) }
        onLocOpLabel(locTypes, Ds1Locs.deck_ladder, "Climb-down") { telejumpNear(HULL) }
        onLocOpLabel(locTypes, Ds1Locs.hull_ladder, "Climb-up") { telejump(DECK) }
        onLocOpLabel(locTypes, Ds1Locs.ship_hole, "Repair") { repairHole() }

        // Crandor
        onLocOpLabel(locTypes, Ds1Locs.volcano_hole, "Enter") { telejump(LAIR_ROPE) }
        onLocOpLabel(locTypes, Ds1Locs.lair_rope, "Climb") { climbLairRope() }
        onLocOpLabel(locTypes, Ds1Locs.secret_door, "Open") { secretDoor(it) }
        for (wall in Ds1Locs.lair_walls) {
            onLocOpLabel(locTypes, wall, "Climb-over") { passThroughWall(it) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DRAGON_SLAYER)

    /**
     * The wall between the Karamja volcano dungeon and Crandor's (Wiki "Wall (Crandor and Karamja
     * Dungeon)"): it opens once you have sailed to Crandor, from either side, and stays open.
     * Karamja Medium: "Discover hidden wall in the dungeon below the volcano."
     */
    private suspend fun ProtectedAccess.secretDoor(wall: BoundLocInfo) {
        val found = vars[Ds1VarBits.found_secret_door] != 0
        if (!found && state < WRECKED) {
            mes("You can't find a way to open this wall.") // Authored (not Wiki).
            return
        }
        // The wall is on the south edge of its tile: the Karamja side is south.
        val karamjaSide = player.coords.z < wall.coords.z
        passThroughWall(wall)
        if (!found) vars[Ds1VarBits.found_secret_door] = 1
        diaries.complete(player, DiaryTask.KaramjaHiddenWall)
        if (karamjaSide) fromKaramja += player.uid.packed else fromKaramja -= player.uid.packed
    }

    /**
     * The rope up to Crandor. Karamja Medium: "Visit the Isle of Crandor via the dungeon below the
     * volcano." (Wiki note: through the hidden wall from Karamja, past the lesser demons, up this rope.)
     */
    private fun ProtectedAccess.climbLairRope() {
        telejumpNear(VOLCANO_TOP)
        if (fromKaramja.remove(player.uid.packed)) diaries.complete(player, DiaryTask.KaramjaCrandor)
    }

    private fun journalChecklist(player: Player): List<String> {
        val state = player.questState(DRAGON_SLAYER)
        if (state !in EXPLAINED until NED_HIRED) return emptyList()
        fun has(obj: ObjType) = obj in player.inv || obj in player.worn
        val fullMap = has(Ds1Objs.map)
        val flags = player.vars[Ds1Varps.progress]
        val items =
            listOf(
                "Map piece - Melzar's Maze, Rimmington" to (fullMap || has(Ds1Objs.map_melzar)),
                "Map piece - the Oracle, beneath Ice Mountain" to (fullMap || has(Ds1Objs.map_thalzar)),
                "Map piece - Wormbrain, Port Sarim jail" to (fullMap || has(Ds1Objs.map_lozar)),
                "Anti-dragonbreath shield - the Duke of Lumbridge" to has(Ds1Objs.shield),
                "A ship - Klarense, Port Sarim" to (flags and SHIP_BOUGHT != 0),
                "A captain - Ned, Draynor Village" to false,
            )
        // Authored (not Wiki): the checklist wording.
        return listOf("", "<col=800000>Still to get:</col>") +
            items.map { (text, done) ->
                if (done) "<str>$text</str>" else "<col=000080>$text</col>"
            }
    }

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(DRAGON_SLAYER, value)
    }

    private fun ProtectedAccess.bit(varbit: VarBitType): Boolean = player.vars[varbit] == 1

    private fun ProtectedAccess.setBit(varbit: VarBitType) {
        VarPlayerIntMapSetter.set(player, varbit, 1)
    }

    private fun ProtectedAccess.flag(bit: Int): Boolean =
        player.vars[Ds1Varps.progress] and bit != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        val value = player.vars[Ds1Varps.progress] or bit
        VarPlayerIntMapSetter.set(player, Ds1Varps.progress, value)
    }

    private fun ProtectedAccess.hasFullMap(): Boolean =
        carries(Ds1Objs.map) || Ds1Objs.pieces.all { carries(it) }

    private fun ProtectedAccess.shipFixed(): Boolean = bit(Ds1VarBits.ship_fixed)

    /* The Guildmaster and Oziach */

    private suspend fun ProtectedAccess.talkGuildmaster(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have 45 combat or 33 Magic:" to {
                            player.appearance.combatLevel < RECOMMENDED_COMBAT
                        },
                        "If the player has completed Pandemonium:" to { false },
                    ),
                options =
                    mapOf(
                        "Yes." to { if (state == 0) setState(TO_OZIACH) },
                        "Where is Melzar's map piece?" to { setBit(Ds1VarBits.told_melzar) },
                        "Where is Thalzar's map piece?" to { setBit(Ds1VarBits.told_oracle) },
                        "Where is Lozar's map piece?" to { setBit(Ds1VarBits.told_wormbrain) },
                        "What kind of ship do I need?" to { setBit(Ds1VarBits.told_ship) },
                        "How can I protect myself from the dragon's breath?" to {
                            setBit(Ds1VarBits.told_shield)
                        },
                    ),
                boxes =
                    mapOf(
                        // Given as the box shows: the map-piece submenu has no exit option, so
                        // players close it and code after the chat never ran (no key arrived).
                        "The Guildmaster hands you a key." to {
                            if (!carries(Ds1Objs.maze_key)) invAddOrDrop(objRepo, Ds1Objs.maze_key)
                            false
                        },
                    ),
            )
        when {
            state == 0 -> {
                if (player.isFeatureOn(Feature.QuestGates) && player.questPoints < REQUIRED_QP) {
                    startDialogue(npc) {
                        // authored: QuestGates requirement line, not in the Wiki
                        chatNpc(neutral, "Only champions with $REQUIRED_QP quest points come here.")
                    }
                    return
                }
                runQuestSection(npc, dialogue, "Talking to the Guildmaster", hooks)
            }
            state == TO_OZIACH -> runQuestSection(npc, dialogue, GUILDMASTER_BEFORE_OZIACH, hooks)
            state == TASK -> {
                // Advance as the chat starts: its map-piece submenu has no exit option (each
                // answer is `action other`), so players close it and code after it never ran
                // (skilling's F2P runner: state stuck at TASK, maze/Oracle chests empty).
                setState(EXPLAINED)
                runQuestSection(npc, dialogue, GUILDMASTER_AFTER_OZIACH, hooks)
            }
            state in EXPLAINED until ELVARG_DEAD ->
                runQuestSection(npc, dialogue, "Talking to the Guildmaster again", hooks)
            state == ELVARG_DEAD -> {
                runQuestSection(npc, dialogue, "Talking to the Guildmaster after slaying Elvarg")
                finish()
            }
            // authored: fallback line, the Wiki transcript has none
            else -> startDialogue(npc) { chatNpc(happy, "Greetings, champion.") }
        }
    }

    private suspend fun ProtectedAccess.talkOziach(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If Murder Mystery has been completed:" to { false },
                        "If the player has Elvarg's head in their inventory:" to {
                            carries(Ds1Objs.elvarg_head)
                        },
                    ),
                options =
                    mapOf(
                        "A dragon, that sounds like fun." to {
                            if (state == TO_OZIACH) setState(TASK)
                        },
                    ),
            )
        when {
            state == TO_OZIACH -> runQuestSection(npc, dialogue, "Talking to Oziach", hooks)
            state in TASK until ELVARG_DEAD ->
                runQuestSection(npc, dialogue, "Talking to Oziach before slaying the dragon", hooks)
            state == ELVARG_DEAD -> {
                runQuestSection(npc, dialogue, "Talking to Oziach after slaying Elvarg", hooks)
                finish()
            }
            else -> startDialogue(npc) { chatNpc(neutral, "Aye, 'tis a fair day my friend.") }
        }
    }

    private suspend fun ProtectedAccess.finish() {
        if (state != ELVARG_DEAD) return
        completeQuest(DRAGON_SLAYER) // Rewards come from the reward hook.
    }

    /* Melzar's Maze */

    private suspend fun ProtectedAccess.mazeDoor(door: BoundLocInfo) {
        // Outside is the door tile's side (the door sits on the west edge of its own tile, so the
        // old `x > door.x` check never fired from the outside tile and the maze was unlocked).
        val outside = sameSideOfWall(door, player.coords, door.coords)
        if (!carries(Ds1Objs.maze_key) && outside) {
            mes("This door is locked.")
            return
        }
        passThroughWall(door)
    }

    /**
     * The Exit door (rsmod-backlog#1379) is the way out: the chest room's ladder comes up in the north-east room, and
     * this door lets the player from there into the first hall. It opens only from the north-east room, the side of
     * its own tile (2938,3252; the wall is on the tile's west edge). From the hall, which needs no key, it is locked,
     * or the hall would reach the chest without the maze. The basement's three Exit doors (2924,9654, 2927,9649 and
     * 2931,9640, also on level 0) open both ways, as before.
     */
    private suspend fun ProtectedAccess.mazeExit(door: BoundLocInfo) {
        val fromHall = door.coords == FUNEXIT_GROUND_FLOOR && !sameSideOfWall(door, player.coords, door.coords)
        if (fromHall) {
            mes("This door is locked.")
            return
        }
        passThroughWall(door)
    }

    /**
     * A colour door of Melzar's Maze (rsmod-backlog#1379). From its floor's side ([MazeDoor.start]) it needs its key: the
     * door opens on the map, the player walks through, it shuts behind them and the key is gone ("Once a key is used with
     * a door, it will disappear", Wiki Key (Melzar's Maze)). A wrong door then sends the player back ([MazeDoor.backTo]).
     * From the far side it opens with no key (ours: the Wiki doesn't say), so nobody is shut in a room.
     */
    private suspend fun ProtectedAccess.colourDoor(door: BoundLocInfo, colour: Ds1Locs.ColourDoor) {
        val maze = MAZE_DOORS[door.coords]
        if (maze == null) {
            logger.warn { "DS1 maze door ${door.coords} is not in MAZE_DOORS: it opens both ways with no key" }
            openColourDoor(door, colour)
            return
        }
        if (!sameSideOfWall(door, player.coords, maze.start)) {
            openColourDoor(door, colour)
            return
        }
        if (!carries(colour.key)) {
            mes("This door is locked.")
            return
        }
        if (!openColourDoor(door, colour)) return
        invDel(inv, colour.key)
        mes("The key disintegrates as it unlocks the door.")
        val back = maze.backTo ?: return
        delay(1)
        mes(WRONG_DOOR)
        telejump(back)
    }

    /** Opens [door] on the map for [DOOR_OPEN_TICKS] (its open twin swung on its hinge) and steps the player through. */
    private suspend fun ProtectedAccess.openColourDoor(door: BoundLocInfo, colour: Ds1Locs.ColourDoor): Boolean {
        val start = player.coords
        locRepo.del(door, DOOR_OPEN_TICKS)
        val opened = DoorTranslations.translateOpen(door.coords, door.shape, door.angle)
        locRepo.add(opened, colour.open, DOOR_OPEN_TICKS, door.turnAngle(rotations = 1), door.shape)
        if (!stepThroughWall(door)) {
            logger.warn { "DS1 maze door ${door.coords} angle=${door.angleId}: stuck at $start" }
            return false
        }
        return true
    }

    private suspend fun ProtectedAccess.searchWardrobe() {
        val level = player.coords.level
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "On the ground floor:" to { level == 0 },
                        "On the first floor:" to { level == 1 },
                        "On the second floor:" to { level == 2 },
                    ),
            )
        runQuestSection(null, dialogue, "Searching wardrobes", hooks)
    }

    /**
     * The maze chest (green door) and Thalzar's chest: each holds one map piece once the
     * Guildmaster has explained the map (state 3). Reaching the chest proves the maze / the magic
     * door, so the briefing topic itself is not re-checked (a player through the door before the
     * briefing gets the piece once briefed). Before that it points at the missing step.
     */
    private suspend fun ProtectedAccess.mapChest(piece: ObjType, section: String) {
        val hint = briefingHint(state)
        when {
            carries(piece) || hasFullMapAlready() || state == 0 -> mes("The chest is empty.")
            hint != null -> startDialogue { chatPlayer(neutral, hint) }
            else -> {
                runQuestSection(null, dialogue, section)
                invAddOrDrop(objRepo, piece)
            }
        }
    }

    /* The Oracle */

    private suspend fun ProtectedAccess.talkOracle(npc: Npc) {
        // Wiki: "If you didn't ask the Guildmaster about Thalzar's map piece, you won't have the
        // option to ask the Oracle about the map."
        // Without the map option the menu is the Oracle's standard dialogue (Transcript:Oracle).
        if (state >= EXPLAINED && bit(Ds1VarBits.told_oracle)) {
            runQuestSection(npc, dialogue, "Talking to the Oracle")
            return
        }
        startDialogue(npc) {
            chatPlayer(neutral, "Can you impart your wise knowledge to me, O Oracle?")
            chatNpc(neutral, random.ambient().pick(ORACLE_WISDOM))
        }
    }

    private fun ProtectedAccess.hasFullMapAlready(): Boolean =
        carries(Ds1Objs.map) || state >= NED_HIRED

    /* Thalzar's magic door */

    private fun ProtectedAccess.useOnMagicDoor(item: ObjType) {
        val varbit = Ds1VarBits.oracle_items.getValue(item.id)
        if (bit(varbit)) {
            mes("You've already put that in the door.")
            return
        }
        invDel(inv, item)
        setBit(varbit)
        mes("You put the item into the door.")
        if (Ds1VarBits.oracle_items.values.all { bit(it) }) {
            mes("You hear a click as the door unlocks.")
        }
    }

    private suspend fun ProtectedAccess.magicDoor(door: BoundLocInfo) {
        if (Ds1VarBits.oracle_items.values.all { bit(it) }) {
            passThroughWall(door)
        } else {
            mes("The door is locked. It has four slots for objects.")
        }
    }

    /* Wormbrain */

    private suspend fun ProtectedAccess.talkWormbrain(npc: Npc) {
        val coins = Ds1Objs.coins
        val ready = lozarReady(state, bit(Ds1VarBits.told_wormbrain))
        val owned = carries(Ds1Objs.map_lozar) || hasFullMapAlready()
        val hint = if (owned) null else lozarHint(state, bit(Ds1VarBits.told_wormbrain))
        val hooks =
            SimpleQuestHooks(
                // The deal needs the Guildmaster's word on Lozar's piece (as the attack does).
                visibility = mapOf(WORMBRAIN_PAY_OPTION to { ready && !owned }),
                options = mapOf(WORMBRAIN_MAP_OPTION to { if (hint != null) mes(hint) }),
                conditions =
                    mapOf(
                        "If the player does not have enough coins:" to {
                            !carries(coins, WORMBRAIN_PRICE)
                        },
                        "If the player has enough coins:" to { carries(coins, WORMBRAIN_PRICE) },
                    ),
                boxes =
                    mapOf(
                        // Traded as the box shows (closing the chat after it keeps the deal).
                        "You buy the map piece from Wormbrain." to {
                            if (carries(coins, WORMBRAIN_PRICE) && !carries(Ds1Objs.map_lozar)) {
                                invDel(inv, coins, WORMBRAIN_PRICE)
                                invAddOrDrop(objRepo, Ds1Objs.map_lozar)
                            }
                            false
                        },
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Wormbrain", hooks)
    }

    /** Wormbrain's kill: the piece once the Guildmaster named him, else why it didn't drop. */
    private fun wormbrainKilled(player: Player, at: CoordGrid, state: Int) {
        val owned =
            player.inv.count(objTypes[Ds1Objs.map_lozar]) > 0 ||
                player.inv.count(objTypes[Ds1Objs.map]) > 0 ||
                state >= NED_HIRED
        val told = player.vars[Ds1VarBits.told_wormbrain] == 1
        when {
            owned ->
                player.mes(
                    "You have already taken Wormbrain's map piece. There is no use in beating " +
                        "him up further."
                )
            lozarReady(state, told) -> {
                objRepo.add(Ds1Objs.map_lozar, at, DROP_TICKS, player)
                player.mes("Wormbrain drops a map piece on the floor.")
            }
            else -> lozarHint(state, told)?.let { player.mes(it) }
        }
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val id = event.npc.type.id
        val at = event.npc.coords
        val state = player.questState(DRAGON_SLAYER)
        if (id == Ds1Npcs.wormbrain.id) {
            if (state > 0) wormbrainKilled(player, at, state)
            return
        }
        if (state < EXPLAINED) return
        when {
            // The world spawns the multinpc base `elvarg` (its child is elvarg_alive).
            (id == Ds1Npcs.elvarg.id || id == Ds1Npcs.elvarg_base.id) && state == WRECKED -> {
                player.setQuestState(DRAGON_SLAYER, ELVARG_DEAD)
                // OSRS: the head goes straight into the inventory (floor only when it is full).
                player.invAddOrDrop(objRepo, Ds1Objs.elvarg_head, coords = at)
                player.mes("You cut off Elvarg's head as proof of your victory!")
            }
            else -> Ds1Npcs.key_carriers[id]?.let { objRepo.add(it, at, DROP_TICKS, player) }
        }
    }

    /* The map */

    private suspend fun ProtectedAccess.joinMap() {
        if (!Ds1Objs.pieces.all { carries(it) }) {
            runQuestSection(null, dialogue, "Using a map piece on another while only having 2")
            return
        }
        for (piece in Ds1Objs.pieces) invDel(inv, piece)
        invAdd(inv, Ds1Objs.map)
        runQuestSection(null, dialogue, "Joining the maps together")
    }

    /* The Lady Lumbridge */

    private suspend fun ProtectedAccess.talkKlarense(npc: Npc) {
        // Paid as the option is picked (closing the chat after it keeps the deal); the coin
        // conditions that follow it read the payment.
        var paid = false
        val coins = Ds1Objs.coins
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have enough coins:" to {
                            !paid && !carries(coins, SHIP_PRICE)
                        },
                        "If the player has enough coins:" to {
                            paid || carries(coins, SHIP_PRICE)
                        },
                        "If the player has not fixed the ship:" to { !shipFixed() },
                        "If the player has fixed the ship:" to { shipFixed() },
                    ),
                options =
                    mapOf(
                        "Yep, sounds good." to {
                            val buys =
                                carries(coins, SHIP_PRICE) && !flag(SHIP_BOUGHT) &&
                                    state >= EXPLAINED
                            if (buys) {
                                invDel(inv, coins, SHIP_PRICE)
                                setFlag(SHIP_BOUGHT)
                                paid = true
                            }
                        }
                    ),
            )
        val section =
            when {
                state >= WRECKED -> "Talking to Klarense after reaching Crandor"
                flag(SHIP_BOUGHT) -> "Talking to Klarense after purchasing the Lady Lumbridge"
                else -> "Talking to Klarense"
            }
        runQuestSection(npc, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.board() {
        if (!flag(SHIP_BOUGHT)) {
            runQuestSection(null, dialogue, "Attempting to board the ship before purchasing it", speakers = mapOf("Klarense" to Ds1Npcs.klarense))
            return
        }
        telejump(DECK)
    }

    private suspend fun ProtectedAccess.talkJenkins(npc: Npc) {
        var ashore = false
        val hooks =
            SimpleQuestHooks(options = mapOf("I'm ready to go back to shore." to { ashore = true }))
        val section =
            if (state >= NED_HIRED) JENKINS_NED_ABOARD else "Talking to Cabin Boy Jenkins"
        runQuestSection(npc, dialogue, section, hooks)
        if (ashore) telejump(PORT_SARIM_DOCK)
    }

    private suspend fun ProtectedAccess.repairHole() {
        val planks = carries(Ds1Objs.plank)
        val nails = carries(Ds1Objs.nails, NAILS_PER_PLANK)
        val hammer = carries(Ds1Objs.hammer)
        if (shipFixed()) return
        if (!planks || !nails || !hammer) {
            val text =
                when {
                    !planks -> "You'll need to use wooden planks on this hole to patch it up."
                    !nails -> "You need 30 steel nails to attach the plank with."
                    else -> "You need a hammer to force the nails in with."
                }
            startDialogue { mesbox(text) }
            return
        }
        invDel(inv, Ds1Objs.plank)
        invDel(inv, Ds1Objs.nails, NAILS_PER_PLANK)
        val text =
            when {
                !bit(Ds1VarBits.ship_third) -> {
                    setBit(Ds1VarBits.ship_third)
                    "You nail a plank over the hole, but you still need more planks to close the " +
                        "hole completely."
                }
                !bit(Ds1VarBits.ship_two_thirds) -> {
                    setBit(Ds1VarBits.ship_two_thirds)
                    "You nail a plank over the hole, but you still need one more plank to close " +
                        "the hole completely."
                }
                else -> {
                    setBit(Ds1VarBits.ship_fixed)
                    "You nail a final plank over the hole. You have successfully patched the " +
                        "hole in the ship."
                }
            }
        startDialogue { mesbox(text) }
    }

    /* Ned */

    private fun ProtectedAccess.wantsNed(): Boolean = state in EXPLAINED until NED_HIRED

    private suspend fun ProtectedAccess.talkNed(npc: Npc) {
        // Handed over as the box shows (closing the chat after it keeps the hand-in).
        val handOver: suspend () -> Boolean = {
            handMapToNed()
            false
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't bought the ship yet:" to { !flag(SHIP_BOUGHT) },
                        "If the player hasn't repaired the ship yet:" to {
                            flag(SHIP_BOUGHT) && !shipFixed()
                        },
                        "If the player has the completed map:" to { carries(Ds1Objs.map) },
                        "If the player has all three map parts:" to {
                            !carries(Ds1Objs.map) && Ds1Objs.pieces.all { carries(it) }
                        },
                        "If the player does not have the completed map:" to { !hasFullMap() },
                        "If the player has the completed map or all 3 pieces:" to { hasFullMap() },
                        "If the player does not have the completed map or all 3 pieces:" to {
                            !hasFullMap()
                        },
                    ),
                options =
                    mapOf(
                        "You're a sailor? Could you take me to Crandor?" to {
                            setBit(Ds1VarBits.asked_ned)
                        },
                    ),
                boxes =
                    mapOf(
                        "You hand the map to Ned." to handOver,
                        "You hand the map parts to Ned." to handOver,
                    ),
            )
        val section = if (bit(Ds1VarBits.asked_ned)) NED_AGAIN else "Ned"
        runQuestSection(npc, dialogue, section, hooks)
    }

    private fun ProtectedAccess.handMapToNed() {
        if (state >= NED_HIRED || !hasFullMap() || !flag(SHIP_BOUGHT) || !shipFixed()) return
        if (carries(Ds1Objs.map)) invDel(inv, Ds1Objs.map)
        for (piece in Ds1Objs.pieces) if (carries(piece)) invDel(inv, piece)
        setState(NED_HIRED)
    }

    private suspend fun ProtectedAccess.talkNedOnShip(npc: Npc) {
        var sail = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes, let's go!" to { sail = true }))
        when {
            state == NED_HIRED -> runQuestSection(npc, dialogue, NED_ON_SHIP, hooks)
            state >= WRECKED -> runQuestSection(npc, dialogue, NED_CRANDOR)
            else -> runQuestSection(npc, dialogue, NED_HAS_MAP)
        }
        if (sail && state == NED_HIRED) voyage()
    }

    /** The voyage: the ship instance, the storm and Elvarg, then Crandor's beach. */
    private suspend fun ProtectedAccess.voyage() {
        val finished =
            cutscenes.play(this, SHIP_TEMPLATE, returnTo = CRANDOR_BEACH) {
                val ned = spawn(Ds1Npcs.ned_cutscene, DECK_HELM)
                val jenkins = spawn(Ds1Npcs.jenkins_cutscene, DECK_BOW)
                teleport(DECK)
                camMoveTo(DECK_CAMERA, height = 900)
                camLookAt(DECK, height = 200)
                fadeIn()
                ned.faceTile(DECK)
                jenkins.faceTile(DECK)
                delay(2)
                conversation {
                    runQuestSection(null, dialogue, "Sailing to Crandor", speakers = voyageSpeakers)
                }
                val elvarg = spawn(Ds1Npcs.elvarg_cutscene, DECK_SKY)
                elvarg.walkTo(DECK_BOW)
                camShake(axis = 1, random = 2, amplitude = 12, rate = 40)
                delay(3)
                despawn(elvarg)
                fadeOut()
                delay(3)
            }
        if (!finished) return
        setState(WRECKED)
        mes("You are knocked unconscious and later awake on an ash-strewn beach.")
    }

    /* Duke Horacio */

    private fun ProtectedAccess.needsShield(): Boolean =
        state in EXPLAINED until ELVARG_DEAD && !carries(Ds1Objs.shield) &&
            invTotal(worn, Ds1Objs.shield) == 0

    private fun ProtectedAccess.shieldHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            boxes =
                mapOf(
                    "The Duke hands you a heavy orange shield." to {
                        invAddOrDrop(objRepo, Ds1Objs.shield)
                        false
                    },
                ),
        )

    companion object {
        private val logger = InlineLogger()

        const val TO_OZIACH = 1
        const val TASK = 2
        const val EXPLAINED = 3
        const val NED_HIRED = 7
        const val WRECKED = 8
        const val ELVARG_DEAD = 9
        const val COMPLETE = 10

        /* ds1_progress */
        private const val SHIP_BOUGHT = 1

        private const val REQUIRED_QP = 32
        private const val RECOMMENDED_COMBAT = 45
        private const val REWARD_XP = 18650.0
        private const val WORMBRAIN_PRICE = 10000
        private const val SHIP_PRICE = 2000
        private const val NAILS_PER_PLANK = 30
        private const val DROP_TICKS = 200

        /** How long a colour door of Melzar's Maze stands open once used: it shuts behind the player. */
        private const val DOOR_OPEN_TICKS = 5

        /** Ours: the Wiki gives no line for a wrong door of Melzar's Maze. */
        const val WRONG_DOOR = "The door leads you back the way you came."

        /**
         * A colour door of Melzar's Maze: [start] is a tile on its floor's side (the side the floor's start reaches on
         * the real map with every door shut, probe run 50703396107); [backTo] is where a wrong door sends the player, null
         * for the right one. OSRS Wiki, Melzar's Maze: "Only one door leads players to the next floor; the rest will send
         * them back to the previous floor." The right doors are Quest Helper's (tools/quest-check/qh_steps.tsv,
         * dragonslayer openRedDoor 2926,3253,0, openOrangeDoor 2931,3253,1, openYellowDoor 2924,3249,2, openBlueDoor,
         * openMagntaDoor, openGreenDoor). Back to: the ground floor's wrong doors to outside Melzar's door (its Open
         * row's outside tile), the first floor's to the ground floor's start (the zombie rat, Quest Helper killRat), the
         * second floor's to the first floor's start (the ghost, killGhost). The basement has one door of each colour.
         */
        private class MazeDoor(val start: CoordGrid, val backTo: CoordGrid? = null)

        private val MELZAR_DOOR_OUTSIDE = CoordGrid(2941, 3248, 0)
        private val RAT_ROOM = CoordGrid(2933, 3250, 0)
        private val GHOST_ROOM = CoordGrid(2927, 3253, 1)
        /** The one Exit door that opens one way only ([mazeExit]); the basement's open both ways. */
        private val FUNEXIT_GROUND_FLOOR = CoordGrid(2938, 3252, 0)

        private val MAZE_DOORS: Map<CoordGrid, MazeDoor> =
            mapOf(
                // Ground floor, red: the floor's side is east (the door tile).
                CoordGrid(2926, 3253, 0) to MazeDoor(CoordGrid(2926, 3253, 0)),
                CoordGrid(2926, 3248, 0) to MazeDoor(CoordGrid(2926, 3248, 0), MELZAR_DOOR_OUTSIDE),
                CoordGrid(2926, 3244, 0) to MazeDoor(CoordGrid(2926, 3244, 0), MELZAR_DOOR_OUTSIDE),
                // First floor, orange: the floor's side is west.
                CoordGrid(2931, 3253, 1) to MazeDoor(CoordGrid(2930, 3253, 1)),
                CoordGrid(2931, 3247, 1) to MazeDoor(CoordGrid(2930, 3247, 1), RAT_ROOM),
                CoordGrid(2931, 3250, 1) to MazeDoor(CoordGrid(2930, 3250, 1), RAT_ROOM),
                CoordGrid(2931, 3256, 1) to MazeDoor(CoordGrid(2930, 3256, 1), RAT_ROOM),
                // Second floor, yellow: the floor's side is north, or west for the door at 2936,3256.
                CoordGrid(2924, 3249, 2) to MazeDoor(CoordGrid(2924, 3250, 2)),
                CoordGrid(2928, 3249, 2) to MazeDoor(CoordGrid(2928, 3250, 2), GHOST_ROOM),
                CoordGrid(2931, 3249, 2) to MazeDoor(CoordGrid(2931, 3250, 2), GHOST_ROOM),
                CoordGrid(2936, 3256, 2) to MazeDoor(CoordGrid(2935, 3256, 2), GHOST_ROOM),
                // Basement: blue, magenta, green in a row.
                CoordGrid(2931, 9644, 0) to MazeDoor(CoordGrid(2931, 9644, 0)),
                CoordGrid(2929, 9652, 0) to MazeDoor(CoordGrid(2929, 9651, 0)),
                CoordGrid(2936, 9655, 0) to MazeDoor(CoordGrid(2936, 9655, 0)),
            )

        /** A few of the Oracle's standard answers (Transcript:Oracle). */
        private val ORACLE_WISDOM =
            listOf(
                "Capes are always in fashion!",
                "The light at the end of the tunnel is the demon-infested lava pit.",
                "Beware the cabbage: it is both green AND leafy.",
                "A woodchuck does not chuck wood.",
                "Too many cooks spoil the anchovy pizza.",
                "Pies...they're great, aren't they?",
                "Who guards the guardsmen?",
                "Do not fear the dragons...fear their kin.",
            )
        private const val WORMBRAIN_MAP_OPTION = "I believe you've got a piece of map that I need."
        private const val WORMBRAIN_PAY_OPTION = "I suppose I could pay you for the map piece..."

        // Authored (not Wiki): the Wiki has no line for these gates.
        const val HINT_OZIACH = "Perhaps I should speak to Oziach in Edgeville first."
        // Authored (not Wiki)
        const val HINT_GUILDMASTER =
            "Perhaps I should speak to the Guildmaster of the Champions' Guild first."
        // Authored (not Wiki)
        const val HINT_ASK_LOZAR =
            "Perhaps I should ask the Guildmaster about Lozar's map piece first."

        /** The step still missing before any map piece (state 1-2), or null. */
        fun briefingHint(state: Int): String? =
            when (state) {
                TO_OZIACH -> HINT_OZIACH
                TASK -> HINT_GUILDMASTER
                else -> null
            }

        /** Wiki: Wormbrain can be fought (or paid) once the Guildmaster named Lozar's piece. */
        fun lozarReady(state: Int, told: Boolean): Boolean =
            state in EXPLAINED until NED_HIRED && told

        fun lozarHint(state: Int, told: Boolean): String? =
            briefingHint(state)
                ?: if (state in EXPLAINED until NED_HIRED && !told) HINT_ASK_LOZAR else null

        private const val GUILDMASTER_BEFORE_OZIACH =
            "Talking to the Guildmaster again before talking to Oziach"
        private const val GUILDMASTER_AFTER_OZIACH =
            "Talking to the Guildmaster after talking to Oziach"
        private const val JENKINS_NED_ABOARD = "Talking to Cabin Boy Jenkins on the ship"
        private const val NED_ON_SHIP = "Talking to Ned on the Lady Lumbridge"
        private const val NED_CRANDOR = "Talking to Ned after reaching Crandor"
        private const val NED_HAS_MAP = "Talking to Ned after giving him the Crandor map"
        private const val NED_AGAIN =
            "Talking to Ned again if the player wasn't ready the first time"

        private val PORT_SARIM_DOCK = CoordGrid(3047, 3204, 0)
        private val DECK = CoordGrid(3047, 3207, 1)
        private val DECK_HELM = CoordGrid(3045, 3207, 1)
        private val DECK_BOW = CoordGrid(3050, 3207, 1)
        private val DECK_SKY = CoordGrid(3056, 3215, 1)
        private val DECK_CAMERA = CoordGrid(3047, 3199, 1)
        private val HULL = CoordGrid(3049, 9641, 1)
        private val CRANDOR_BEACH = CoordGrid(2849, 3239, 0)
        private val VOLCANO_TOP = CoordGrid(2834, 3256, 0)
        private val LAIR_ROPE = CoordGrid(2833, 9658, 0)

        /** The Lady Lumbridge at Port Sarim (zones 380-383 x 399-402, all levels). */
        private val SHIP_TEMPLATE =
            RegionTemplate.create {
                copyAllLevels(SHIP_ZONE_X, SHIP_ZONE_Z) {
                    zoneWidth = 4
                    zoneLength = 4
                }
            }
        private const val SHIP_ZONE_X = 380
        private const val SHIP_ZONE_Z = 399

        val DRAGON_SLAYER =
            QuestDef(
                name = "Dragon Slayer I",
                listRow = "quest_dragonslayer1",
                varp = { Ds1Varps.dragonquest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf("18,650 Strength XP", "18,650 Defence XP", "Rune platebody access"),
                scrollObj = { Ds1Objs.elvarg_head },
            )
    }
}

// Every cache ref Dragon Slayer I uses (re-check after the rev 243 cutover).

internal object Ds1Npcs : NpcReferences() {
    val guildmaster = find("guildmaster")
    val oziach = find("oziach")
    val oracle = find("oracle")
    val wormbrain = find("wormbrain")
    val klarense = find("klarense")
    val ned = find("ned")
    val duke = find("duke_of_lumbridge")

    /* Children of the dragonslayer_ned_on_ship / cabin_boy_jenkins / elvarg multinpcs. */
    val ned_ship = find("ned_1op")
    val jenkins = find("dragonslayer_jenkins_there")
    val elvarg = find("elvarg_alive")
    val elvarg_base = find("elvarg")
    val ned_cutscene = find("dragonslayer_ned_cutscene")
    val jenkins_cutscene = find("dragonslayer_jenkins_cutscene")
    val elvarg_cutscene = find("dragonslayer_elvarg_cutscene")

    private val rat_key = find("dragonslayer_giantrat_1_key")
    private val ghost_key = find("dragonslayer_ghost_1_key")
    private val skeleton_key = find("dragonslayer_skeleton_1_key")
    private val zombie_key = find("dragonslayer_zombie_1_key")
    private val melzar = find("melzar_the_mad")
    private val demon_key = find("dragonslayer_demon")

    /**
     * Maze key-carriers -> the key they drop. Lazy: ref ids only resolve after this object
     * finishes initialising.
     */
    val key_carriers: Map<Int, ObjType> by lazy {
        mapOf(
            rat_key.id to Ds1Objs.red_key,
            ghost_key.id to Ds1Objs.orange_key,
            skeleton_key.id to Ds1Objs.yellow_key,
            zombie_key.id to Ds1Objs.blue_key,
            melzar.id to Ds1Objs.magenta_key,
            demon_key.id to Ds1Objs.green_key,
        )
    }
}

internal object Ds1Locs : LocReferences() {
    val maze_door = find("melzardoor")
    /** "Exit door": one on the ground floor (north-east room, one-way) and two in the basement. */
    val maze_exit = find("funexit")
    /** A colour door, the open twin it swings to (loc.sym `<colour>door_open`) and its key. */
    class ColourDoor(val shut: LocType, val open: LocType, val key: ObjType)

    val colour_doors =
        listOf(
            ColourDoor(find("reddoor"), find("reddoor_open"), Ds1Objs.red_key),
            ColourDoor(find("orangedoor"), find("orangedoor_open"), Ds1Objs.orange_key),
            ColourDoor(find("yellowdoor"), find("yellowdoor_open"), Ds1Objs.yellow_key),
            ColourDoor(find("bluedoor"), find("bluedoor_open"), Ds1Objs.blue_key),
            ColourDoor(find("magentadoor"), find("magentadoor_open"), Ds1Objs.magenta_key),
            ColourDoor(find("greendoor"), find("greendoor_open"), Ds1Objs.green_key),
        )
    val wardrobe = find("dragonslayer_spookywardrobe")
    val bookshelves = find("dragon_slayer_qip_spookybookshelves")
    val melzar_chest = find("funchestshut")
    val magic_door = find("dragon_slayer_qip_magic_door")
    val magic_doors =
        listOf(
            magic_door,
            find("dragon_slayer_qip_magic_door_close"),
            find("dragon_slayer_qip_magic_door_left"),
            find("dragon_slayer_qip_magic_door_right"),
            find("dragon_slayer_qip_magic_door2"),
        )
    val oracle_chest = find("oraclechestshut")
    val gangplank_on = find("dragonshipgangplank_on")
    val gangplank_off = find("dragonshipgangplank_off")
    val deck_ladder = find("dragonshipladdertop")
    val hull_ladder = find("dragonshipladder")
    val ship_hole = find("dragonslayer_shiphole")
    val volcano_hole = find("dragon_slayer_qip_ruin_entrance")
    val lair_rope = find("dragon_slayer_qip_climbing_rope")
    /** The hidden wall between the Karamja and Crandor dungeons (2836,9600). */
    val secret_door = find("dragonsecretdoor")
    val lair_walls = listOf(find("dragon_slayer_qip_stalagtite_jump"))
}

internal object Ds1Objs : ObjReferences() {
    val maze_key = find("melzarkey")
    val red_key = find("redkey")
    val orange_key = find("orangekey")
    val yellow_key = find("yellowkey")
    val blue_key = find("bluekey")
    val magenta_key = find("magentakey")
    val green_key = find("greenkey")
    val map_melzar = find("mappart1")
    val map_thalzar = find("mappart2")
    val map_lozar = find("mappart3")
    val map = find("dragonmap")
    val pieces = listOf(map_melzar, map_thalzar, map_lozar)
    val studies =
        listOf(
            map_melzar to "Studying Melzar's map part",
            map_thalzar to "Studying Thalzar's map part",
            map_lozar to "Studying Lozar's map part",
        )
    val silk = find("silk")
    val mind_bomb = find("wizards_mind_bomb")
    val bowl = find("bowl_unfired")
    val lobster_pot = find("lobster_pot")
    val oracle_items = listOf(silk, mind_bomb, bowl, lobster_pot)
    val plank = find("woodplank")
    val nails = find("nails")
    val hammer = find("hammer")
    val shield = find("antidragonbreathshield")
    val elvarg_head = find("dragon_slayer_qip_elvargs_head")
    val coins = find("coins")
}

internal object Ds1Varps : VarpReferences() {
    val dragonquest = find("dragonquest")

    /** Server varp (65777): ship bought. */
    val progress = find("ds1_progress")
}

internal object Ds1VarBits : VarBitReferences() {
    val told_melzar = find("dragonslayer_instructions_melzar")
    val found_secret_door = find("dragonslayer_crandor_found_secret_door")
    val told_oracle = find("dragonslayer_instructions_oracle")
    val told_wormbrain = find("dragonslayer_instructions_wormbrain")
    val told_ship = find("dragonslayer_instructions_ship")
    val told_shield = find("dragonslayer_instructions_shield")
    val asked_ned = find("dragonslayer_asked_ned")
    val ship_third = find("dragonslayer_ship_onethird_fixed")
    val ship_two_thirds = find("dragonslayer_ship_twothird_fixed")
    val ship_fixed = find("dragonslayer_ship_fullyfixed")
    private val used_silk = find("dragonslayer_used_silk")
    private val used_mind_bomb = find("dragonslayer_used_wizards_mind_bomb")
    private val used_bowl = find("dragonslayer_used_bowl_unfired")
    private val used_lobster_pot = find("dragonslayer_used_lobster_pot")

    /** Oracle door item id -> its "used" varbit. Lazy: obj ids resolve after init. */
    val oracle_items: Map<Int, VarBitType> by lazy {
        mapOf(
            Ds1Objs.silk.id to used_silk,
            Ds1Objs.mind_bomb.id to used_mind_bomb,
            Ds1Objs.bowl.id to used_bowl,
            Ds1Objs.lobster_pot.id to used_lobster_pot,
        )
    }
}

internal object Ds1VarpBuilds : VarpBuilder() {
    init {
        build("ds1_progress")
    }
}
