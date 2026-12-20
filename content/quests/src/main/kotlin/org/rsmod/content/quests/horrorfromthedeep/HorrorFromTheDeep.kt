package org.rsmod.content.quests.horrorfromthedeep

import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Horror from the Deep (OSRS Wiki). Cache quest varbit `horrorquest` (bits 0-10 of varp
 * `deephorror`), end state 10 (dbrow `quest_horrorfromthedeep` column 19; the cave ladder multiloc
 * `horror_ladder_top2` shows its post-quest child at 10). Alfred Grimhand's Barcrawl to start. No
 * cache multis key on the stages, so they are ours:
 * - 1 Larrissa, outside the Lighthouse, asks for help. Sub-steps live in the cache's own `horror*`
 *   bits of `deephorror`: the two bridge sides (`horrorbridgeleft`/`right`: a plank, a hammer and
 *   30 steel nails each, on the Broken bridge east of the Lighthouse) and Gunnjorn's key
 *   (`horroragilitykey`, Barbarian Outpost agility course).
 * - 2 key and bridge: the Lighthouse doorway unlocks (`horrorlighthouseentrance`).
 * - 3 inside for the first time (Larrissa's "This is terrible..." plays as you enter).
 * - 4 the Lighting mechanism (top floor) is fixed: swamp tar, molten glass, then a tinderbox on the
 *   tar (`horrortar`, `horrorglass`, `horrorlight`). The basement ladder opens.
 * - 5 the strange wall in the basement takes a fire, air, earth and water rune, a sword and an
 *   arrow (`horrorfire`... `horrorarrow`); then `horrordoor` and the east section opens.
 * - 6 Jossik found down the cave ladder; a level 100 dagannoth attacks.
 * - 7 dagannoth dead; the Dagannoth mother attacks.
 * - 9 mother dead, rewards pending (only if the reward couldn't be given at the kill).
 * - 10 complete: 2 QP, 4,662.5 Magic, Strength and Ranged XP and the rusty casket, which Jossik (in
 *   the Lighthouse) turns into a damaged god book of your choice.
 *
 * Simplified: the Lighthouse isn't instanced, so Larrissa stays outside (her "inside" lines play
 * as you enter); Jossik, the dagannoth and the mother are spawned for the player in the cave below
 * the strange wall. The mother's fight, with what hurts each of her six colours, is
 * content/bosses/specs/dagannoth_mother.toml. The god
 * book choice is an authored menu (the Wiki transcript has no casket dialogue). The Agility 35
 * pipe to Gunnjorn is an agility.tsv shortcut row (skills/agility).
 */
class HorrorFromTheDeep
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val protectedAccess: ProtectedAccessLauncher,
    private val xpMods: XpModifiers,
    private val spawns: TempSpawns,
    private val motherFight: QuestBossFight,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(HorrorFromTheDeep::class.java, "horror_from_the_deep") }

    private val speakers by lazy {
        mapOf(
            "Larrissa" to HftdNpcs.larrissa,
            "Jossik" to HftdNpcs.jossik_injured,
            "Gunnjorn" to HftdNpcs.gunnjorn,
            "Dagannoth mother" to HftdNpcs.mother,
        )
    }

    /** Per player (uid): the Jossik / dagannoth spawned for them in the cave. The mother is one of [spawns]. */
    // transient: the cave's injured Jossik (temp npc); the cave ladder spawns him per the Perm
    // quest state for the (new) uid.
    private val jossiks = HashMap<Int, Npc>()
    // transient: the dagannoth (temp npc); the kill is the Perm quest state, and the ladder or
    // Jossik's chat spawns one for the (new) uid.
    private val babies = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(HORROR_FROM_THE_DEEP) {
            for (stat in listOf(stats.magic, stats.strength, stats.ranged)) {
                statAdvance(stat, REWARD_XP * xpMods.get(player, stat))
            }
            invAddOrDrop(objRepo, HftdObjs.casket)
        }
        onNpcOpLabel(npcTypes, HftdNpcs.larrissa, "Talk-to") { talkLarrissa(it) }
        onNpcOpLabel(npcTypes, HftdNpcs.jossik_injured, "Talk-to") { talkJossikCave(it) }
        with(QuestTalk) {
            register(npcTypes, HftdNpcs.gunnjorn, HORROR_FROM_THE_DEEP, wants = { wantsKey() }) { talkGunnjorn(it) }
            default(npcTypes, HftdNpcs.gunnjorn) { gunnjornDefault(it) }
            register(npcTypes, HftdNpcs.jossik, HORROR_FROM_THE_DEEP, wants = { wantsJossik() }) {
                talkJossikHome(it)
            }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(HftdNpcs.jossik, HftdObjs.casket) { questTalk(it.npc, HftdNpcs.jossik) }
            default(npcTypes, HftdNpcs.jossik) { jossikDefault(it) }
        }

        onOpLocU(HftdLocs.bridge_left) { usePlank(it.objType, HftdVarBits.bridge_left) }
        onOpLocU(HftdLocs.bridge_right) { usePlank(it.objType, HftdVarBits.bridge_right) }
        onLocOpLabel(locTypes, HftdLocs.doorway, "Walk-through") { doorway(it) }
        onOpLocU(HftdLocs.mechanism) { useOnMechanism(it.objType) }
        onLocOpLabel(locTypes, HftdLocs.bookcase, "Search") { bookcase() }
        onLocOpLabel(locTypes, HftdLocs.ladder_down, "Climb") { basementDown() }
        onLocOpLabel(locTypes, HftdLocs.ladder_up, "Climb") { basementUp() }
        for (wall in HftdLocs.walls) onOpLocU(wall) { useOnWall(it.objType) }
        for (wall in HftdLocs.wall_doors) onLocOpLabel(locTypes, wall, "Open") { openWall(it) }
        for (ladder in HftdLocs.cave_ladders) onLocOpLabel(locTypes, ladder, "Climb") { caveDown() }
        onLocOpLabel(locTypes, HftdLocs.cave_ladder_up, "Climb") { caveUp() }

        onEvent<NpcKilledEvent> { npcKilled(this) }
        motherFight.start(this, "dagannoth_mother", onForm = ::motherChanged)
    }

    /* Vars */

    private val ProtectedAccess.state: Int
        get() = player.questState(HORROR_FROM_THE_DEEP)

    private fun ProtectedAccess.bit(varbit: VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setBit(varbit: VarBitType) {
        VarPlayerIntMapSetter.set(player, varbit, 1)
    }

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(HORROR_FROM_THE_DEEP, value)
    }

    private fun ProtectedAccess.bridgeFixed(): Boolean =
        bit(HftdVarBits.bridge_left) && bit(HftdVarBits.bridge_right)

    private fun ProtectedAccess.lightFixed(): Boolean =
        bit(HftdVarBits.tar) && bit(HftdVarBits.glass) && bit(HftdVarBits.light)

    private fun ProtectedAccess.anyWallItem(): Boolean = WALL_BITS.any { bit(it()) }

    private fun ProtectedAccess.wallComplete(): Boolean = WALL_BITS.all { bit(it()) }

    /* Larrissa */

    private suspend fun ProtectedAccess.talkLarrissa(npc: Npc) {
        when (state) {
            0 -> offerQuest(npc)
            STARTED -> larrissaStarted(npc)
            DOOR_UNLOCKED -> runQuestSection(npc, dialogue, "Talking to her again before going inside")
            INSIDE -> runQuestSection(npc, dialogue, "Talking to Larrissa outside the lighthouse before repairing the lighting mechanism")
            LIGHT_FIXED ->
                if (anyWallItem()) {
                    runQuestSection(npc, dialogue, "Talking to Larrissa after starting to put things in the strange wall")
                } else {
                    runQuestSection(npc, dialogue, "Returning to Larrissa")
                }
            WALL_OPEN, JOSSIK_FOUND -> runQuestSection(npc, dialogue, "Talking to Larrissa after putting evrything in the strange wall")
            BABY_DEAD -> runQuestSection(npc, dialogue, "Talking to Larrissa after killing the dagannoth")
            else ->
                startDialogue(npc) {
                    chatNpc(happy, "Thank you so much for rescuing my darling Jossik!") // Authored (not Wiki).
                }
        }
    }

    private suspend fun ProtectedAccess.offerQuest(npc: Npc) {
        if (!player.isQuestComplete(BARCRAWL)) {
            startDialogue(npc) {
                chatNpc(sad, "Oh... my poor darling Jossik... I just know something terrible has happened...")
            }
            mes("You need to complete Alfred Grimhand's Barcrawl to start this quest.") // Authored (not Wiki).
            return
        }
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { if (state == 0) setState(STARTED) }))
        runQuestSection(npc, dialogue, "Starting off", hooks)
    }

    private suspend fun ProtectedAccess.larrissaStarted(npc: Npc) {
        val key = carries(HftdObjs.key)
        val bridge = bridgeFixed()
        when {
            bridge && key -> {
                runQuestSection(npc, dialogue, "Returning with the key or door unlocked and the bridge repaired")
                unlockDoor()
            }
            key -> runQuestSection(npc, dialogue, "Returning the key to Larrissa before repairing the bridge")
            bridge -> runQuestSection(npc, dialogue, "Returning to Larrissa after repairing the bridge but without the key")
            bit(HftdVarBits.got_key) -> runQuestSection(npc, dialogue, "Unknown condition")
            else -> runQuestSection(npc, dialogue, "Talking to her again")
        }
    }

    private fun ProtectedAccess.unlockDoor() {
        setBit(HftdVarBits.entrance)
        if (state == STARTED) setState(DOOR_UNLOCKED)
    }

    /* Gunnjorn */

    private fun ProtectedAccess.wantsKey(): Boolean = state == STARTED && !carries(HftdObjs.key)

    private suspend fun ProtectedAccess.talkGunnjorn(npc: Npc) {
        val full = inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("With a full inventory:" to { full }, "With open inventory spaces:" to { !full })
            )
        val section = if (bit(HftdVarBits.got_key)) "After obtaining the key" else "Getting the key"
        runQuestSection(npc, dialogue, section, hooks, speakers)
        if (full) return
        invAddOrDrop(objRepo, HftdObjs.key)
        setBit(HftdVarBits.got_key)
    }

    private suspend fun ProtectedAccess.gunnjornDefault(npc: Npc) {
        startDialogue(npc) {
            chatNpc(
                happy,
                "Haha welcome to my obstacle course. Have fun, but remember this isn't a child's playground. People have died here.",
            )
        }
    }

    /* The bridge */

    private suspend fun ProtectedAccess.usePlank(obj: UnpackedObjType, side: VarBitType) {
        if (state == 0) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        if (obj.id != HftdObjs.plank.id) {
            runQuestSection(null, dialogue, "Using any non-plank item on the bridge before it is repaired")
            return
        }
        if (bit(side)) {
            mes("You have already repaired this side of the bridge.") // Authored (not Wiki).
            return
        }
        if (!carries(HftdObjs.hammer) || !carries(HftdObjs.nails, NAILS_PER_PLANK)) {
            mes("You need a hammer and $NAILS_PER_PLANK steel nails to fix the bridge.") // Authored (not Wiki).
            return
        }
        invDel(inv, HftdObjs.plank)
        invDel(inv, HftdObjs.nails, NAILS_PER_PLANK)
        setBit(side)
        val section =
            if (bridgeFixed()) "Repairing the second side of the bridge" else "Repairing one side of the bridge"
        runQuestSection(null, dialogue, section)
    }

    /* The Lighthouse */

    private suspend fun ProtectedAccess.doorway(door: BoundLocInfo) {
        val inside = player.coords.z >= door.coords.z
        if (inside || state >= DOOR_UNLOCKED) {
            passThroughWall(door)
            if (!inside) enteredLighthouse()
            return
        }
        when {
            state == STARTED && !bridgeFixed() ->
                runQuestSection(null, dialogue, "Attempting to enter the lighthouse before repairing the bridge", speakers = speakers)
            state == STARTED && carries(HftdObjs.key) -> {
                runQuestSection(null, dialogue, "Unlocking the lighthouse with the lighthouse key")
                unlockDoor()
                passThroughWall(door)
                enteredLighthouse()
            }
            else -> mes("The door is locked.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.enteredLighthouse() {
        if (state != DOOR_UNLOCKED) return
        runQuestSection(null, dialogue, "Talking to Larrissa inside the lighthouse", speakers = speakers)
        setState(INSIDE)
    }

    private suspend fun ProtectedAccess.bookcase() {
        val free = inv.freeSpace()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have an open inventory space:" to { free < 1 },
                        "If the player does have inventory space:" to { free >= 1 },
                        "If the player does not have three open inventory spaces:" to { free < 3 },
                        "If the player does have inventory space for all three:" to { free >= 3 },
                    ),
                options =
                    mapOf(
                        "Take the Lighthouse Manual" to { if (free >= 1) invAdd(inv, HftdObjs.manual) },
                        "Take the ancient Diary" to { if (free >= 1) invAdd(inv, HftdObjs.diary) },
                        "Take Jossiks' Journal" to { if (free >= 1) invAdd(inv, HftdObjs.journal) },
                        "Take all three books" to {
                            if (free >= 3) {
                                invAdd(inv, HftdObjs.manual)
                                invAdd(inv, HftdObjs.diary)
                                invAdd(inv, HftdObjs.journal)
                            }
                        },
                    ),
            )
        runQuestSection(null, dialogue, "Searching the bookcase in the uk=1", hooks)
    }

    private suspend fun ProtectedAccess.useOnMechanism(obj: UnpackedObjType) {
        if (state < INSIDE || state >= LIGHT_FIXED) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        val section =
            when (obj.id) {
                HftdObjs.swamp_tar.id -> {
                    if (bit(HftdVarBits.tar)) {
                        mes("The torch is already flammable.") // Authored (not Wiki).
                        return
                    }
                    invDel(inv, HftdObjs.swamp_tar)
                    setBit(HftdVarBits.tar)
                    "Using swamp tar on the lighting mechanism"
                }
                HftdObjs.molten_glass.id -> {
                    if (bit(HftdVarBits.glass)) {
                        mes("The lens is already repaired.") // Authored (not Wiki).
                        return
                    }
                    invDel(inv, HftdObjs.molten_glass)
                    setBit(HftdVarBits.glass)
                    "Using molten glass on the lighting mechanism"
                }
                HftdObjs.tinderbox.id -> {
                    if (!bit(HftdVarBits.tar) || bit(HftdVarBits.light)) {
                        mes("There is nothing to light.") // Authored (not Wiki).
                        return
                    }
                    setBit(HftdVarBits.light)
                    "Using a tinderbox on the lighting mechanism"
                }
                else -> {
                    mes("Nothing interesting happens.") // Authored (not Wiki).
                    return
                }
            }
        // The state goes with the last repair's bit, before the chats: a closed chat must not leave
        // every part repaired and the light unfixed (a re-use says "There is nothing to light").
        // Ordering authored (not Wiki).
        val fixed = lightFixed()
        if (fixed) setState(LIGHT_FIXED)
        runQuestSection(null, dialogue, section)
        if (fixed) runQuestSection(null, dialogue, "After repairing the lighthouse torch")
    }

    private suspend fun ProtectedAccess.basementDown() {
        if (state in STARTED until LIGHT_FIXED) {
            runQuestSection(null, dialogue, "Attempting to climb down the iron ladder before fixing the lighthouse", speakers = speakers)
            return
        }
        if (state == 0) {
            mes("You'd better not go poking around down there.") // Authored (not Wiki).
            return
        }
        climbTo(BASEMENT)
    }

    private suspend fun ProtectedAccess.basementUp() {
        climbTo(LIGHTHOUSE_LADDER)
    }

    private suspend fun ProtectedAccess.climbTo(dest: CoordGrid) {
        anim(HftdSeqs.climb)
        delay(1)
        telejump(dest)
    }

    /* The strange wall */

    private suspend fun ProtectedAccess.useOnWall(obj: UnpackedObjType) {
        if (state < LIGHT_FIXED || bit(HftdVarBits.door)) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        val rune = RUNES.firstOrNull { it.first().id == obj.id }
        when {
            rune != null -> placeRune(rune.first(), rune.second())
            isSword(obj) -> placeWeapon(obj, HftdVarBits.sword, "Using a valid sword on the strange wall")
            isArrow(obj) -> placeWeapon(obj, HftdVarBits.arrow, "Using a valid arrow on the strange wall")
            else -> {
                mes("Nothing interesting happens.") // Authored (not Wiki).
                return
            }
        }
        if (wallComplete()) {
            setBit(HftdVarBits.door)
            if (state == LIGHT_FIXED) setState(WALL_OPEN)
            runQuestSection(null, dialogue, "After everything has been put into the strange wall")
        }
    }

    private suspend fun ProtectedAccess.placeRune(rune: ObjType, slot: VarBitType) {
        if (bit(slot)) {
            mes("There is already a rune of that kind in the wall.") // Authored (not Wiki).
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the rune was a air rune:" to { rune.id == HftdObjs.air_rune.id },
                        "If the rune was a earth rune:" to { rune.id == HftdObjs.earth_rune.id },
                        "If the rune was a fire rune:" to { rune.id == HftdObjs.fire_rune.id },
                        "If the rune was a water rune:" to { rune.id == HftdObjs.water_rune.id },
                    ),
                options =
                    mapOf(
                        "Yes" to {
                            if (carries(rune) && !bit(slot)) {
                                invDel(inv, rune)
                                setBit(slot)
                            }
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Using a fire, water, air, or earth rune on the strange wall", hooks)
    }

    private suspend fun ProtectedAccess.placeWeapon(obj: UnpackedObjType, slot: VarBitType, section: String) {
        if (bit(slot)) {
            mes("There is already something in that slot.") // Authored (not Wiki).
            return
        }
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes" to {
                            if (invTotal(inv, obj) > 0 && !bit(slot)) {
                                invDel(inv, obj)
                                setBit(slot)
                            }
                        }
                    ),
                // The Wiki's sword box is an editor's note; this is our stand-in.
                rewrites = { if (it == WIKI_SWORD_NOTE) SWORD_PLACED else it },
            )
        runQuestSection(null, dialogue, section, hooks)
    }

    private fun isSword(obj: UnpackedObjType): Boolean {
        val name = obj.name.lowercase()
        return !obj.isCert && name.contains("sword") && !name.contains("swordfish")
    }

    private fun isArrow(obj: UnpackedObjType): Boolean {
        val name = obj.name.lowercase()
        return !obj.isCert &&
            ARROW_WORD.containsMatchIn(name) &&
            NOT_ARROWS.none { name.contains(it) }
    }

    private suspend fun ProtectedAccess.openWall(wall: BoundLocInfo) {
        if (!bit(HftdVarBits.door)) {
            mes("The wall won't budge.") // Authored (not Wiki).
            return
        }
        passThroughWall(wall)
    }

    /* The cave, Jossik and the dagannoths */

    private suspend fun ProtectedAccess.caveDown() {
        climbTo(CAVE)
        if (state in WALL_OPEN..BABY_DEAD) ensureJossik(player)
        if (state == JOSSIK_FOUND) ensureBaby(player)
        if (state == BABY_DEAD) ensureMother(player)
    }

    private suspend fun ProtectedAccess.caveUp() {
        climbTo(CAVE_TOP)
        if (state == MOTHER_DEAD) finishQuest()
    }

    private suspend fun ProtectedAccess.talkJossikCave(npc: Npc) {
        when (state) {
            WALL_OPEN -> {
                runQuestSection(npc, dialogue, "Talking to Jossik in the basement")
                setState(JOSSIK_FOUND)
                ensureBaby(player)
            }
            JOSSIK_FOUND -> {
                startDialogue(npc) {
                    chatNpc(worried, "NO! No, you can't leave me now! Look! They're coming again! Do something!")
                }
                ensureBaby(player)
            }
            BABY_DEAD -> {
                runQuestSection(npc, dialogue, "Upon killing the dagannoth or talking to Jossik")
                ensureMother(player)
            }
            MOTHER_DEAD -> finishQuest()
            else ->
                startDialogue(npc) {
                    chatNpc(neutral, "Follow me upstairs, I might be able to help you with that casket you found.")
                }
        }
    }

    private fun ensureJossik(player: Player) = ensure(jossiks, player, HftdNpcs.jossik_injured, JOSSIK_SPOT, attack = false)

    private fun ensureBaby(player: Player) = ensure(babies, player, HftdNpcs.baby, player.coords.translate(1, 1), attack = true)

    /**
     * The mother, attacking [player]. While she lives the same one attacks again, with the hitpoints and the colour
     * she has; a logout takes her away, and after [SPAWN_TICKS] she goes too, as soon as she isn't fighting.
     */
    private fun ensureMother(player: Player) {
        val mother = spawns.spawn(player, MOTHER, HftdNpcs.mother, motherSpot(collision, player.coords), SPAWN_TICKS, onKilled = ::motherKilled)
        if (mother.hitpoints > 0) mother.opPlayer2(player, aiInteractions)
    }

    private fun ensure(spawned: HashMap<Int, Npc>, player: Player, type: NpcType, at: CoordGrid, attack: Boolean) {
        val current = spawned[player.uid.packed]
        if (current != null && current.isSlotAssigned) return
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, SPAWN_TICKS)
        spawned[player.uid.packed] = npc
        if (attack) npc.opPlayer2(player, aiInteractions)
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val state = player.questState(HORROR_FROM_THE_DEEP)
        if (event.npc.type.id != HftdNpcs.baby.id || state != JOSSIK_FOUND) return
        babies.remove(player.uid.packed)
        player.setQuestState(HORROR_FROM_THE_DEEP, BABY_DEAD)
        protectedAccess.launch(player) {
            runQuestSection(null, dialogue, "Upon killing the dagannoth or talking to Jossik", speakers = speakers)
        }
        ensureMother(player)
    }

    /** Her call, and the message for the player she came for, if they are in the cave to see it. */
    private fun motherChanged(mother: Npc) {
        val colour = MotherColours.byNpc[mother.visType.internalName] ?: return
        mother.say(colour.call)
        val owner = spawns.ownerOf(mother) ?: return
        val player = players.firstOrNull { it.ownerKey == owner } ?: return
        if (inCave(player.coords)) player.mes("The Dagannoth changes to ${colour.name}...")
    }

    /** In whatever colour; only a kill by the player she came for counts ([TempSpawns]). */
    private fun motherKilled(player: Player) {
        if (player.questState(HORROR_FROM_THE_DEEP) != BABY_DEAD) return
        jossiks.remove(player.uid.packed)?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        player.setQuestState(HORROR_FROM_THE_DEEP, MOTHER_DEAD)
        protectedAccess.launch(player) {
            telejump(OUTSIDE_WALL)
            runQuestSection(null, dialogue, "Upon killing the dagannoth mother", speakers = speakers)
            finishQuest()
        }
    }

    /** Rewards: xp, the rusty casket, 2 QP and the scroll. */
    private fun ProtectedAccess.finishQuest() {
        if (state != MOTHER_DEAD) return
        completeQuest(HORROR_FROM_THE_DEEP) // Rewards come from the reward hook.
    }

    /* Jossik, back in the Lighthouse */

    private fun ProtectedAccess.wantsJossik(): Boolean = state == MOTHER_DEAD || carries(HftdObjs.casket)

    private suspend fun ProtectedAccess.talkJossikHome(npc: Npc) {
        finishQuest()
        if (!carries(HftdObjs.casket)) return
        var pick = -1
        startDialogue(npc) {
            chatNpc(neutral, "Let me see that casket... Yes, I thought so! It belonged to my uncle Silas.") // Authored (not Wiki).
            chatNpc(neutral, "There is a book inside, badly damaged. It is a holy book of one of the gods.") // Authored (not Wiki).
            chatNpc(neutral, "Which god's book is it, do you think?") // Authored (not Wiki).
            pick = choice3("Saradomin", 0, "Zamorak", 1, "Guthix", 2) // Authored (not Wiki).
        }
        val book = BOOKS.getOrNull(pick)?.invoke() ?: return
        if (!carries(HftdObjs.casket)) return
        invReplace(inv, HftdObjs.casket, 1, book)
        mes("Jossik hands you a damaged book.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.jossikDefault(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Welcome to my lighthouse, adventurer.") // Authored (not Wiki).
        }
    }

    companion object {
        const val STARTED = 1
        const val DOOR_UNLOCKED = 2
        const val INSIDE = 3
        const val LIGHT_FIXED = 4
        const val WALL_OPEN = 5
        const val JOSSIK_FOUND = 6
        const val BABY_DEAD = 7
        const val MOTHER_DEAD = 9
        const val COMPLETE = 10

        private const val NAILS_PER_PLANK = 30
        private const val REWARD_XP = 4_662.5
        private const val SPAWN_TICKS = 1_000
        /** Her key among the player's [TempSpawns]. */
        private const val MOTHER = "horror_mother"

        /** The cave below the strange wall; its ladder comes out south of it, in the basement on the same level. */
        fun inCave(at: CoordGrid): Boolean = at.level == 0 && at.x in 2496..2559 && at.z in 10008..10047

        /**
         * Where she comes for a player at [player]: the nearest place with room for her (3 by 3). Best is right next to
         * them, in reach of her melee attack (from a corner she would shoot), and of those places north of them.
         */
        fun motherSpot(map: CollisionFlagMap, player: CoordGrid): CoordGrid {
            val north = player.translate(0, 1)
            val around = (-8..6).flatMap { dx -> (-8..6).map { dz -> player.translate(dx, dz) } }
            return around
                .filter { steps(it, player) > 0 && hasRoom(map, it) }
                .minWithOrNull(compareBy({ steps(it, player) }, { it.chebyshevDistance(north) })) ?: north
        }

        /** Whether she can stand with her south-west tile on [at]: nine free tiles, with no wall on any of them. */
        fun hasRoom(map: CollisionFlagMap, at: CoordGrid): Boolean =
            (0 until MOTHER_SIZE).all { dx ->
                (0 until MOTHER_SIZE).all { dz -> map[at.x + dx, at.z + dz, at.level] and BLOCKED == 0 }
            }

        /** Steps from [player] to the mother at [at]: 0 = under her, 1 = in reach of her melee attack. */
        private fun steps(at: CoordGrid, player: CoordGrid): Int =
            maxOf(at.x - player.x, player.x - (at.x + MOTHER_SIZE - 1), 0) +
                maxOf(at.z - player.z, player.z - (at.z + MOTHER_SIZE - 1), 0)

        private const val MOTHER_SIZE = 3
        private const val BLOCKED =
            CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.GROUND_DECOR or
                CollisionFlag.WALL_NORTH or CollisionFlag.WALL_EAST or CollisionFlag.WALL_SOUTH or CollisionFlag.WALL_WEST or
                CollisionFlag.WALL_NORTH_EAST or CollisionFlag.WALL_SOUTH_EAST or
                CollisionFlag.WALL_SOUTH_WEST or CollisionFlag.WALL_NORTH_WEST

        private val BASEMENT = CoordGrid(2518, 9994, 0)
        private val LIGHTHOUSE_LADDER = CoordGrid(2510, 3644, 0)
        private val CAVE = CoordGrid(2515, 10008, 0)
        private val CAVE_TOP = CoordGrid(2515, 10005, 0)
        private val OUTSIDE_WALL = CoordGrid(2516, 10002, 0)
        /**
         * Next to the cave ladder's foot (the monsters spawn beside the player); 2516,10008 is a
         * stalagmite (horror_stalagmite_twin_grey), so the free tile just north of it.
         */
        private val JOSSIK_SPOT = CoordGrid(2516, 10009, 0)

        private val RUNES: List<Pair<() -> ObjType, () -> VarBitType>> =
            listOf(
                { HftdObjs.fire_rune } to { HftdVarBits.fire },
                { HftdObjs.air_rune } to { HftdVarBits.air },
                { HftdObjs.earth_rune } to { HftdVarBits.earth },
                { HftdObjs.water_rune } to { HftdVarBits.water },
            )

        private val WALL_BITS: List<() -> VarBitType> =
            listOf(
                { HftdVarBits.fire },
                { HftdVarBits.air },
                { HftdVarBits.earth },
                { HftdVarBits.water },
                { HftdVarBits.sword },
                { HftdVarBits.arrow },
            )

        private val BOOKS: List<() -> ObjType> =
            listOf({ HftdObjs.book_saradomin }, { HftdObjs.book_zamorak }, { HftdObjs.book_guthix })

        /** Wiki: any arrow but ogre and training arrows; bolts and arrow parts aren't arrows. */
        private val ARROW_WORD = Regex("""\barrows?\b""")
        private val NOT_ARROWS = listOf("ogre", "training", "shaft", "arrowtip", "headless", "bolt")

        private const val WIKI_SWORD_NOTE = "does this change if its a longsword"
        private const val SWORD_PLACED = "You place a sword into the slot in the wall." // Authored (not Wiki).

        val HORROR_FROM_THE_DEEP =
            QuestDef(
                name = "Horror from the Deep",
                varbit = { HftdVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "4,662.5 Magic XP",
                        "4,662.5 Strength XP",
                        "4,662.5 Ranged XP",
                        "A damaged god book (Jossik opens the casket)",
                        "Access to the Lighthouse shop",
                    ),
                scrollObj = { HftdObjs.casket },
                listRow = "quest_horrorfromthedeep",
            )
    }
}

internal object HftdNpcs : NpcReferences() {
    val larrissa = find("horror_girlfriend_prequest")
    val jossik = find("horror_lighthousekeeeper_well")
    val jossik_injured = find("horror_lighthousekeeeper_injured")
    val gunnjorn = find("gunnjorn")
    val baby = find("horror_dagannoth_jr4")
    /** She comes in this form. */
    val mother = find("horror_dagganoth_air")
    val mother_forms =
        listOf(
            mother,
            find("horror_dagganoth_water"),
            find("horror_dagganoth_melee"),
            find("horror_dagganoth_earth"),
            find("horror_dagganoth_fire"),
            find("horror_dagganoth_ranged"),
        )
}

/** Wiki Transcript:Horror from the Deep, "When dagannoth mother changes to ...". */
internal object MotherColours {
    class Colour(val name: String, val call: String)

    val byNpc: Map<String, Colour> =
        mapOf(
            "horror_dagganoth_air" to Colour("white", "Tktktktktktkt"),
            "horror_dagganoth_water" to Colour("blue", "Krrrrrrk"),
            "horror_dagganoth_melee" to Colour("orange", "Chkhkhkhkhk"),
            "horror_dagganoth_earth" to Colour("brown", "Krrrrrrssssssss"),
            "horror_dagganoth_fire" to Colour("red", "Sssssrrrkkkkk"),
            "horror_dagganoth_ranged" to Colour("green", "Krkrkrkrkrkrkrkr"),
        )
}

internal object MotherNpcEditor : NpcEditor() {
    init {
        for (form in HftdNpcs.mother_forms) {
            edit(form) {
                // Her next colour comes with this timer (her spec's form_ticks, checked when the server starts).
                timer = 30
                // As far as her spec's ranged attacks reach.
                attackRange = 10
                // The shared data has these for her white form only.
                param[params.attack_anim] = HftdSeqs.mother_attack
                param[params.defend_anim] = HftdSeqs.mother_defend
            }
        }
    }
}

internal object HftdLocs : LocReferences() {
    val bridge_left = find("horror_broken_bridge_left_spot")
    val bridge_right = find("horror_broken_bridge_right_spot")
    val doorway = find("horror_lighthouse_doorway")
    val mechanism = find("horror_lighthouse_cog")
    val bookcase = find("horror_bookcase")
    val ladder_down = find("horror_ladder_top")
    val ladder_up = find("horror_ladder_base")
    val wall_far_right = find("horror_far_right_door")
    val wall_far_left = find("horror_far_left_door")
    val walls = listOf(find("horror_mid_left_door"), find("horror_mid_right_door"), wall_far_right, wall_far_left)
    val wall_doors = listOf(wall_far_right, wall_far_left)
    val cave_ladders = listOf(find("horror_ladder_top2_prequest"), find("horror_ladder_top2_postquest"))
    val cave_ladder_up = find("horror_ladder_base2")
}

internal object HftdObjs : ObjReferences() {
    val plank = find("woodplank")
    val nails = find("nails")
    val hammer = find("hammer")
    val key = find("horror_key")
    val swamp_tar = find("swamp_tar")
    val molten_glass = find("molten_glass")
    val tinderbox = find("tinderbox")
    val journal = find("horror_diary1")
    val diary = find("horror_diary2")
    val manual = find("horror_diary3")
    val fire_rune = find("firerune")
    val water_rune = find("waterrune")
    val air_rune = find("airrune")
    val earth_rune = find("earthrune")
    val casket = find("horror_casket")
    val book_saradomin = find("unfinished_saradominbook")
    val book_zamorak = find("unfinished_zamorakbook")
    val book_guthix = find("unfinished_guthixbook")
}

internal object HftdVarBits : VarBitReferences() {
    val quest = find("horrorquest")
    val door = find("horrordoor")
    val bridge_left = find("horrorbridgeleft")
    val bridge_right = find("horrorbridgeright")
    val got_key = find("horroragilitykey")
    val entrance = find("horrorlighthouseentrance")
    val fire = find("horrorfire")
    val water = find("horrorwater")
    val earth = find("horrorearth")
    val air = find("horrorair")
    val sword = find("horrorsword")
    val arrow = find("horrorarrow")
    val tar = find("horrortar")
    val glass = find("horrorglass")
    val light = find("horrorlight")
}

internal object HftdSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val climb = find("human_reachforladder")
    val mother_attack = find("horror_dagannoth_attack")
    val mother_defend = find("horror_dagannoth_defend")
}
