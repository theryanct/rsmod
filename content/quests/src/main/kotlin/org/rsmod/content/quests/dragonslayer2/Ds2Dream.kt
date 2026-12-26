package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FIND_BOB
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.IN_DREAM
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.MEMORIES
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.ONEIROMANCER
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.POTION
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.ROBERT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.ROBERT_KILLED
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.SOPHANEM
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.SharedLocUse
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.totc.BobSearches
import org.rsmod.content.quests.totc.TailOfTwoCats
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import java.util.WeakHashMap

/**
 * Dragon Slayer II chapter 4 (walkthrough "Bob the Cat" and "Robert the Strong"):
 * - 90: find Bob the cat. A Tail of Two Cats' compass (the catspeak amulet (e)) points at the
 *   Catherby spot ([BobSearches]).
 * - 95: the Sphinx in Sophanem. Her enchantment lets the player talk to cats without the amulet
 *   ([canTalkToCats]).
 * - 100: the Oneiromancer on Lunar Isle; she gives a dream vial.
 * - 105: the Potion of Shared Dreaming (Dream Mentor's recipe: its spec takes the ds2 stage too),
 *   then the Ceremonial Brazier.
 * - 110: in Bob's dream (Bob and Not Bob).
 * - 111: through the barrier to the guardian, Robert the Strong.
 * - 115: back by the brazier; Bob's memories.
 * - 120: Bob on the key pieces.
 * - 125: the four key pieces (the next chapter).
 *
 * Bob is a multinpc per place, each showing `death_growncat_black_child` by stage: Sophanem 95-104,
 * by the Oneiromancer 100-109, by the brazier 105-125. Talk-to is bound once on the child and
 * routed by the spawn.
 */
class Ds2Dream
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val spawns: TempSpawns,
    private val launcher: ProtectedAccessLauncher,
    private val fight: QuestBossFight,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val lines by lazy { RayCastValidator(collision) }

    /** Each Robert whose strong arrow is on its way, with the player it is for ([faceMe] after it). */
    // transient: his strong arrow's few ticks; a relog despawns him anyway.
    private val strongArrowFor = WeakHashMap<Npc, Player>()

    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf(
            "Bob" to Ds2DreamNpcs.bob_child,
            "Neite" to Ds2DreamNpcs.neite,
            "Sphinx" to Ds2DreamNpcs.sphinx,
            "Oneiromancer" to Ds2DreamNpcs.oneiromancer,
            "Not Bob" to Ds2DreamNpcs.not_bob,
            "Dragonkin" to Ds2DreamNpcs.flashback_dragonkin,
            "Robert the Strong" to Ds2DreamNpcs.flashback_robert,
            "Aivas" to Ds2DreamNpcs.flashback_aivas,
            "Camorra" to Ds2DreamNpcs.flashback_camorra,
            "Tristan" to Ds2DreamNpcs.flashback_tristan,
        )
    }

    /** The player's own pet cat following them (the pets' own cat check: a kitten or grown cat), for the transcript's "Cat". */
    private fun petCat(player: Player): NpcType? = if (PetHooks.catKind(player) != null) PetHooks.follower(player)?.type else null

    private fun speakersWith(cat: NpcType?): Map<String, NpcType> = if (cat != null) speakers + ("Cat" to cat) else speakers

    /** Each Robert the Strong a passage let out, with its owner's account (only the owner's kill counts). */
    // transient: temp npcs the owner's logout despawns; the quest state (111) lets out another.
    private val robertOwners = WeakHashMap<Npc, Long>()

    private val ProtectedAccess.state: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(DRAGON_SLAYER_II, value)

    override fun ScriptContext.startup() {
        // The Sphinx's enchantment: every cat talks to the player from here on, amulet or not.
        PetHooks.catTalkers["Dragon Slayer II"] = { it.questState(DRAGON_SLAYER_II) >= ONEIROMANCER }
        BobSearches.register("Dragon Slayer II") { p ->
            if (p.questState(DRAGON_SLAYER_II) in FIND_BOB until ONEIROMANCER) BOB_SPOT else null
        }
        with(QuestTalk) {
            // Bob only talks to a catspeak amulet (A Tail of Two Cats' conversation otherwise).
            register(npcTypes, Ds2DreamNpcs.bob_vis, DRAGON_SLAYER_II, wants = { state in FIND_BOB until ONEIROMANCER && canTalkToCats(player) }) {
                talkBobFound(it)
            }
            register(npcTypes, Ds2DreamNpcs.sphinx, DRAGON_SLAYER_II, wants = { state == SOPHANEM }) { talkSphinx(it) }
            register(npcTypes, Ds2DreamNpcs.bob_child, DRAGON_SLAYER_II, wants = { state in SOPHANEM until KEYS }) {
                talkBob(it)
            }
            register(npcTypes, Ds2DreamNpcs.oneiromancer, DRAGON_SLAYER_II, wants = { state in ONEIROMANCER until IN_DREAM }) {
                talkOneiromancer(it)
            }
            register(npcTypes, Ds2DreamNpcs.bob_dream, DRAGON_SLAYER_II, wants = { state in IN_DREAM until ROBERT_KILLED }) {
                talkInDream(it, notBob = false)
            }
            register(npcTypes, Ds2DreamNpcs.not_bob, DRAGON_SLAYER_II, wants = { state in IN_DREAM until ROBERT_KILLED }) {
                talkInDream(it, notBob = true)
            }
        }
        with(SharedLocUse) {
            claim(Ds2DreamLocs.brazier, Ds2DreamObjs.tinderbox, "Dragon Slayer II", claims = { state == POTION && player.vars[Ds2DreamVarBits.brazier_lit] == 0 }) {
                VarPlayerIntMapSetter.set(player, Ds2DreamVarBits.brazier_lit, 1)
                mes("You light the brazier.") // Authored (not Wiki): Dream Mentor's line.
            }
            claim(Ds2DreamLocs.brazier, Ds2DreamObjs.dream_potion, "Dragon Slayer II", claims = { state == POTION }) {
                usePotion()
            }
        }
        check(onLocOpLabel(locTypes, Ds2DreamLocs.barrier, "Pass-through") { passBarrier(it) }) {
            "DS2: ds2_dream_barrier has no 'Pass-through' op"
        }
        // Wiki "Dragon Slayer II/Quick guide": "You may leave to prepare by using the giant history book at the entrance,
        // then rejoin the fight at any time by talking to Bob again."
        check(onLocOpLabel(locTypes, Ds2DreamLocs.plinth, "Read") { leaveDream() }) {
            "DS2: ds2_dream_plinth has no 'Read' op"
        }
        onEvent<NpcKilledEvent> { robertKilled(this) }
        // His bow and his Strong Arrow (specs/robert_the_strong.toml); the lightning on his bow and "Face me you coward!".
        fight.start(this, ROBERT_SPEC, hooks = mapOf(STRONG_ARROW_HOOK to { npc, target -> strongArrow(npc, target) }))
        onAiTimer(Ds2DreamNpcs.robert) { faceMe(npc) }
        onPlayerLogin { wakeAfterRobert(player) }
    }

    /**
     * rsmod-backlog#1299: his death saves 115 at once and the win scene moves the player a moment later; a save in
     * between, then a hard stop, logs them in inside the dream, where nothing talks to them at 115 or later. They wake by
     * the brazier, where the scene would have put them.
     */
    private fun wakeAfterRobert(player: Player) {
        if (player.questState(DRAGON_SLAYER_II) < ROBERT_KILLED || !inDream(player.coords)) return
        player.coords = BY_BRAZIER
    }

    private fun inDream(coords: CoordGrid): Boolean =
        coords.level == DREAM_ENTRY.level && coords.mx == DREAM_ENTRY.mx && coords.mz == DREAM_ENTRY.mz

    /* 90: Bob, found with the compass */

    private suspend fun ProtectedAccess.talkBobFound(npc: Npc) {
        if (state == FIND_BOB) {
            runQuestSection(npc, dialogue, "Talking to Bob", speakers = speakers)
            if (state == FIND_BOB) setState(SOPHANEM)
        } else {
            runQuestSection(npc, dialogue, "Talking to Bob again", speakers = speakers)
        }
    }

    /* 95: the Sphinx */

    private suspend fun ProtectedAccess.talkSphinx(npc: Npc) {
        val amulet = wearsCatspeak()
        val cat = petCat(player)
        var asked = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is not wearing a catspeak amulet:" to { !amulet },
                        "If the player is wearing a catspeak amulet:" to { amulet },
                        "If the player has their pet cat with them:" to { cat != null },
                    ),
                options = mapOf("Ask the Sphinx for help with Bob's memories." to { asked = true }),
            )
        runQuestSection(npc, dialogue, "Talking to the Sphinx", hooks, speakersWith(cat))
        if (asked && amulet && state == SOPHANEM) setState(ONEIROMANCER)
    }

    /* Bob as the child of the Sophanem, Oneiromancer and brazier spawns */

    private suspend fun ProtectedAccess.talkBob(npc: Npc) {
        val spawn = npc.type
        when {
            spawn.isType(Ds2DreamNpcs.bob_sophanem) ->
                if (state == SOPHANEM) {
                    // Authored (not Wiki): Bob in Sophanem before the Sphinx plays her scene (he is in it).
                    talkSphinx(npc)
                } else {
                    runQuestSection(npc, dialogue, "Talking to Bob before leaving Sophanem", speakers = speakers)
                }
            spawn.isType(Ds2DreamNpcs.bob_astral) ->
                if (state == ONEIROMANCER) {
                    talkLunarIsle(npc)
                } else {
                    bobPotion(npc, byBrazier = false)
                }
            else -> bobByBrazier(npc)
        }
    }

    private suspend fun ProtectedAccess.bobPotion(npc: Npc, byBrazier: Boolean) {
        if (!carries(Ds2DreamObjs.dream_potion)) {
            return runQuestSection(npc, dialogue, "Talking to Bob again before making the dream potion", speakers = speakers)
        }
        if (!byBrazier) return runQuestSection(npc, dialogue, "Talking to Bob after making the dream potion", speakers = speakers)
        val lit = player.vars[Ds2DreamVarBits.brazier_lit] != 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not lit up the Ceremonial Brazier:" to { !lit },
                        "If the player has lit up the Ceremonial Brazier:" to { lit },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Bob by the Ceremonial Brazier", hooks, speakers)
    }

    private suspend fun ProtectedAccess.bobByBrazier(npc: Npc) {
        when (state) {
            POTION -> bobPotion(npc, byBrazier = true)
            IN_DREAM,
            ROBERT -> {
                var go = false
                runQuestSection(npc, dialogue, "Re-entering the dream", SimpleQuestHooks(options = mapOf("Yes." to { go = true })), speakers)
                if (go) enterDream()
            }
            ROBERT_KILLED -> {
                // TODO(Ryan call #5): the memories as a real cutscene; dialogue only until then.
                runQuestSection(npc, dialogue, "Robert's memories", speakers = speakers)
                if (state == ROBERT_KILLED) setState(MEMORIES)
            }
            else -> {
                runQuestSection(npc, dialogue, "Talking to Bob again (3)", speakers = speakers)
                if (state == MEMORIES) setState(KEYS)
            }
        }
    }

    /* 100: the Oneiromancer (and Bob beside her) */

    private suspend fun ProtectedAccess.talkOneiromancer(npc: Npc) {
        if (state == ONEIROMANCER) return talkLunarIsle(npc)
        if (carries(Ds2DreamObjs.dream_potion)) {
            return runQuestSection(npc, dialogue, "Talking to her after making the dream potion", speakers = speakers)
        }
        val hasVial = ownsVial()
        val full = inv.freeSpace() == 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player already has a dream vial:" to { hasVial },
                        "If the player does not have a free inventory space:" to { full },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to the Oneiromancer before making the dream potion", hooks, speakers)
        if (!hasVial && !full) giveVial()
    }

    /** "Talking to Bob on Lunar Isle": the shared dream, and a dream vial (100 -> 105). */
    private suspend fun ProtectedAccess.talkLunarIsle(npc: Npc) {
        val full = inv.freeSpace() == 0
        val cat = petCat(player)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has their pet cat with them:" to { cat != null },
                        "If the player doesn't have their pet cat with them:" to { cat == null },
                        "If the player does not have a free inventory space:" to { full },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Bob on Lunar Isle", hooks, speakersWith(cat))
        if (full || state != ONEIROMANCER) return
        if (!ownsVial()) giveVial()
        setState(POTION)
    }

    private fun ProtectedAccess.giveVial() {
        invAdd(inv, Ds2DreamObjs.dream_vial)
    }

    private fun ProtectedAccess.ownsVial(): Boolean =
        Ds2DreamObjs.vials.any { invTotal(inv, it) > 0 || invTotal(bank, it) > 0 }

    /* 105: the brazier and the dream */

    private suspend fun ProtectedAccess.usePotion() {
        if (player.vars[Ds2DreamVarBits.brazier_lit] == 0) {
            mes("You need to light the brazier first.") // Authored (not Wiki).
            return
        }
        var go = false
        runQuestSection(null, dialogue, "Using the potion on the brazier", SimpleQuestHooks(options = mapOf("Yes." to { go = true })), speakers)
        if (!go || state != POTION) return
        invDel(inv, Ds2DreamObjs.dream_potion, count = 1)
        enterDream()
    }

    private fun ProtectedAccess.enterDream() {
        telejump(DREAM_ENTRY)
        if (state == POTION) setState(IN_DREAM)
    }

    private suspend fun ProtectedAccess.talkInDream(npc: Npc, notBob: Boolean) {
        if (state == IN_DREAM) {
            runQuestSection(npc, dialogue, "Inside Bob's dream", speakers = speakers)
            if (state == IN_DREAM) setState(ROBERT)
            return
        }
        val section = if (notBob) "Talking to Not Bob again" else "Talking to Bob again (2)"
        runQuestSection(npc, dialogue, section, speakers = speakers)
    }

    /** The barrier between Bob and Robert: through it (and back); the guardian waits beyond. */
    private fun ProtectedAccess.passBarrier(loc: BoundLocInfo) {
        if (state < ROBERT) {
            mes("You should find out what is going on first.") // Authored (not Wiki).
            return
        }
        val north = player.coords.z < loc.coords.z
        // Beyond the barrier with the guardian gone (a relog despawns a personal temp npc): the
        // barrier lets him out again instead of sending the player back. Authored (not Wiki): no
        // relog rule exists; without it a relogged player is stranded without his fight.
        if (!north && state == ROBERT && spawns.active(player, ROBERT_KEY) == null) {
            releaseRobert()
            return
        }
        telejump(CoordGrid(player.coords.x, if (north) loc.coords.z + 1 else loc.coords.z - 1, loc.coords.level))
        if (north && state == ROBERT) releaseRobert()
    }

    /**
     * The giant history book: out of the dream to the brazier, where Bob takes the player back in ("Re-entering the
     * dream"). His guardian goes with them; the barrier lets out a new one. Authored (not Wiki): the tile (the win
     * scene's) and that the fight starts over.
     */
    private fun ProtectedAccess.leaveDream() {
        spawns.despawn(player, ROBERT_KEY)
        telejump(BY_BRAZIER)
    }

    private fun ProtectedAccess.releaseRobert() {
        val robert = spawns.spawn(player, ROBERT_KEY, Ds2DreamNpcs.robert, ROBERT_AT, ROBERT_LIFETIME, attack = true)
        robertOwners[robert] = player.ownerKey
    }

    /**
     * His shout (the strong arrow's hook): "a lightning bolt strikes his bow" (Wiki "Dragon Slayer II"), the spotanim
     * ds2_robert_spec_launch on him, and after it [faceMe]. Estimate: that spotanim is the lightning (its name says only
     * that it goes with the special's launch).
     */
    private fun strongArrow(npc: Npc, target: Player) {
        npc.spotanim(Ds2DreamSpots.bow_lightning)
        strongArrowFor[npc] = target
        npc.aiTimer(FACE_ME_TICKS)
    }

    /**
     * Wiki "Dragon Slayer II": "If you do not run back out to fight him, Robert will teleport you back to him, telling you
     * to 'Face me you coward!', though it does not deal damage or have any other effect". The player his arrow was for,
     * still in his arena and still out of his sight, lands on the free tile beside him nearest to where they hid (none free:
     * no teleport).
     * Estimates: [FACE_ME_TICKS] after his shout (the Wiki gives no time), and the tile.
     */
    private fun faceMe(npc: Npc) {
        npc.aiTimer(0)
        val target = strongArrowFor.remove(npc) ?: return
        if (!npc.isSlotAssigned || npc.hitpoints <= 0 || !target.isSlotAssigned || target.hitpoints <= 0) return
        if (!inArena(target.coords) || !bossHiddenFrom(lines, npc.coords, npc.visType.size, target.coords)) return
        val beside =
            (-1..1).flatMap { dx -> (-1..1).map { dz -> npc.coords.translate(dx, dz) } }
                .filter { it != npc.coords && inArena(it) && free(it) }
                .minByOrNull { it.chebyshevDistance(target.coords) } ?: return
        npc.say(FACE_ME)
        PathingEntityCommon.telejump(target, collision, beside)
    }

    /** A tile a player may stand on: no wall and no loc (a pillar sets LOC, not BLOCK_WALK), as telejumpNear's. */
    private fun free(c: CoordGrid): Boolean =
        collision.isZoneValid(c) && collision[c.x, c.z, c.level] and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0

    /** His arena inside its invisible walls (the real map, read by a probe): the floor between x 1815-1833, z 5214-5232. */
    private fun inArena(c: CoordGrid): Boolean = c.level == ROBERT_AT.level && c.x in ARENA_X && c.z in ARENA_Z

    private fun robertKilled(event: NpcKilledEvent) {
        val hero = event.hero
        if (robertOwners.remove(event.npc) != hero.ownerKey) return
        if (hero.questState(DRAGON_SLAYER_II) != ROBERT) return
        hero.setQuestState(DRAGON_SLAYER_II, ROBERT_KILLED)
        // Authored (not Wiki): you wake by the brazier, where Bob waits (Quest Helper: talk to him there).
        launcher.launchWinScene(hero) { telejump(BY_BRAZIER) }
    }

    private fun ProtectedAccess.wearsCatspeak(): Boolean = Ds2DreamObjs.catspeak.any { invTotal(worn, it) > 0 }

    companion object {
        /** A Tail of Two Cats' first Bob spot: the Catherby archery shop (Quick guide). */
        val BOB_SPOT: CoordGrid = TailOfTwoCats.BOB_SPOTS[0]

        /** Quest Helper: Bob in the dream (1824,5209,2); arriving just south (a guess). */
        val DREAM_ENTRY = CoordGrid(1824, 5207, 2) // Beside Quest Helper DragonSlayerII.java:803 (1824,5209,2); the exact tile is authored, off by 2 tiles (Manhattan).

        /** Quest Helper: Robert the Strong beyond the barrier. */
        val ROBERT_AT = CoordGrid(1824, 5224, 2) // Quest Helper DragonSlayerII.java:805 (1824,5224,2).

        /** Dream Mentor's wake-up tile by the Ceremonial Brazier. */
        val BY_BRAZIER = CoordGrid(2074, 3911, 0) // Beside Quest Helper DragonSlayerII.java:800 (2074,3912,0); the exact tile is authored, off by 1 tiles (Manhattan).

        private const val ROBERT_KEY = "ds2_robert"
        /** His boss spec (content/bosses specs). */
        const val ROBERT_SPEC = "robert_the_strong"
        private const val ROBERT_LIFETIME = 3000

        /** His spec's strong arrow hook (specs/robert_the_strong.toml). */
        const val STRONG_ARROW_HOOK = "robert_strong_arrow"
        /** Wiki "Dragon Slayer II": his overhead line when he teleports a hidden player back. */
        const val FACE_ME = "Face me you coward!"
        /** Estimate: 4 ticks after his strong arrow lands (6 after the shout, his spec). */
        const val FACE_ME_TICKS = 10
        val ARENA_X = 1815..1833
        val ARENA_Z = 5214..5232

        /**
         * The Sphinx's enchantment (ds2 100 on): cats talk to the player without the catspeak amulet.
         * The other quests' and the pets' cat talk read the same grant through PetHooks.talksToCats.
         */
        fun canTalkToCats(player: Player): Boolean =
            player.questState(DRAGON_SLAYER_II) >= ONEIROMANCER ||
                Ds2DreamObjs.catspeak.any { player.worn.objs.any { o -> o.isType(it) } }
    }
}

internal object Ds2DreamNpcs : NpcReferences() {
    val bob_vis = find("death_growncat_black_vis")
    val bob_child = find("death_growncat_black_child")
    val bob_sophanem = find("death_growncat_black_sophanem")
    val bob_astral = find("death_growncat_black_astral")
    val bob_lunar = find("death_growncat_black_lunar")
    val bob_dream = find("death_growncat_black_dream")
    val not_bob = find("not_bob")
    val neite = find("twocats_niete_cutscene")
    val sphinx = find("ics_little_sphinx")
    val oneiromancer = find("lunar_oneiromancer")
    val robert = find("dream_robert_combat")
    val flashback_dragonkin = find("flashback_dragonkin")
    val flashback_robert = find("flashback_robert")
    val flashback_aivas = find("flashback_aivas")
    val flashback_camorra = find("flashback_camorra")
    val flashback_tristan = find("flashback_tristan")
}

internal object Ds2DreamLocs : LocReferences() {
    val brazier = find("lunar_moonclan_brazier_multi")
    val barrier = find("ds2_dream_barrier")
    val plinth = find("ds2_dream_plinth")
}

internal object Ds2DreamObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val dream_vial = find("dream_vial_empty")
    val dream_potion = find("dream_vial_full")
    val vials = listOf(dream_vial, find("dream_vial_water"), find("dream_vial_weed"), dream_potion)
    val catspeak = listOf(find("ics_little_amulet_of_catspeak"), find("twocats_amuletofcatspeak"))
}

internal object Ds2DreamSpots : SpotanimReferences() {
    val bow_lightning = find("ds2_robert_spec_launch")
}

internal object Ds2DreamVarBits : VarBitReferences() {
    val brazier_lit = find("lunar_brazier_lit")
}
