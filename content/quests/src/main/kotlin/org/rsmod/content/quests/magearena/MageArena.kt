package org.rsmod.content.quests.magearena

import jakarta.inject.Inject
import jakarta.inject.Provider
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.combatClearQueue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mage Arena I (OSRS Wiki miniquest). The quest varp is the cache's `magearena` (0-8).
 * - Kolodion (Mage Arena bank, under the ruins north of the arena; 60 Magic) duels you in the arena:
 *   five forms (human, ogre, spider, ghost, demon); each death brings the next. Their attacks are
 *   content/bosses/specs/kolodion_<form>.toml, and only magic hurts them. After the last you are back with
 *   him in the bank. Leave by the lever, and he is in the form you left off at.
 * - The sparkling pool in the bank leads to the god chamber; pray at a statue for its cape; the
 *   chamber guardian swaps the cape's god for a staff; Kolodion finishes it.
 *
 * Stages: 1-5 the form being fought, 6 Kolodion beaten, 7 staff given, 8 done.
 *
 * Authored, not Wiki: the spawn and arrival tiles are best guesses (Ryan-test); recoil and poison
 * don't hurt Kolodion either.
 */
class MageArena
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val aiInteractions: AiPlayerInteractions,
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val launcher: ProtectedAccessLauncher,
    private val fights: Provider<QuestBossFight>,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(MageArena::class.java, "mage_arena_1") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Kolodion" to npcTypes[MaNpcs.kolodion])
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, MaNpcs.kolodion, MAGE_ARENA_I, wants = { true }) { talkKolodion(it) }
            register(npcTypes, MaNpcs.guardian, MAGE_ARENA_I, wants = { wantsGuardian() }) {
                talkGuardian(it)
            }
        }
        for ((type, spec) in MaNpcs.forms.zip(FORM_SPECS)) {
            fights.get().start(this, spec)
            // Wiki: "melee and ranged attacks cannot be used against him".
            onModifyNpcHit(type) { if (hit.type != HitType.Magic) hit.damage = 0 }
        }
        onLocOpLabel(locTypes, MaLocs.bank_pool, "Step-into") { stepIntoPool(toChamber = true) }
        onLocOpLabel(locTypes, MaLocs.chamber_pool, "Step-into") { stepIntoPool(toChamber = false) }
        for ((statue, god) in MaLocs.statues.zip(God.entries)) {
            onLocOpLabel(locTypes, statue, "Pray-at") { pray(god) }
        }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(MAGE_ARENA_I)

    private fun ProtectedAccess.setStage(value: Int) = player.setQuestState(MAGE_ARENA_I, value)

    /* Kolodion */

    private suspend fun ProtectedAccess.talkKolodion(npc: Npc) {
        when {
            stage == 0 && statBase(stats.magic) < MAGIC_REQUIRED ->
                runQuestSection(npc, dialogue, "Without level 60 Magic")
            stage == 0 -> {
                var fight = false
                val hooks = SimpleQuestHooks(options = mapOf("Okay, let's fight." to { fight = true }))
                runQuestSection(npc, dialogue, "Introduction", hooks)
                if (fight) {
                    setStage(FIRST_FORM)
                    startDuel(FIRST_FORM)
                }
            }
            stage < DEFEATED -> startDuel(stage)
            stage == DEFEATED || stage == STAFF && !hasStaff() -> {
                startDialogue(npc) {
                    chatPlayer(neutral, "Hello, Kolodion.")
                    chatNpc(neutral, "Hello, young mage. You're a tough one.")
                    chatPlayer(neutral, "What now?")
                    chatNpc(
                        neutral,
                        "Step into the magic pool. It will take you to a chamber. There, you must " +
                            "decide which god you will represent in the arena.",
                    )
                }
            }
            else -> {
                val god = God.entries.firstOrNull { carries(it.staff) || invTotal(worn, it.staff) > 0 }
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            God.entries.associate { g ->
                                "If player has cast ${g.spell} (unknown) times:" to { god == g }
                            } + mapOf("If player hasn't mastered all the god spells yet:" to { true })
                    )
                runQuestSection(npc, dialogue, "Talking to Kolodion after choosing a god", hooks)
                if (stage == STAFF) completeQuest(MAGE_ARENA_I)
            }
        }
    }

    private fun ProtectedAccess.hasStaff(): Boolean =
        God.entries.any { carries(it.staff) || invTotal(worn, it.staff) > 0 }

    private suspend fun ProtectedAccess.startDuel(form: Int) {
        telejump(ARENA_CENTRE)
        delay(1)
        spawnForm(player, form)
    }

    /** QUEST BLOCK 2: Kolodion's form is a personal temp spawn (one at a time, owner-credited). */
    private fun spawnForm(player: Player, form: Int) {
        val type = MaNpcs.forms[form - FIRST_FORM]
        val npc =
            spawns.spawn(
                player,
                FORM_KEY,
                type,
                FORM_SPAWN,
                FORM_TICKS,
                onKilled = { formKilled(it, form) },
            )
        // Also for a player who comes back to a form that is still there.
        if (npc.hitpoints <= 0) return
        npc.opPlayer2(player, aiInteractions)
        npc.say(FORM_LINES[form - FIRST_FORM])
    }

    private fun formKilled(player: Player, form: Int) {
        if (player.questState(MAGE_ARENA_I) != form) return
        val next =
            when (form) {
                FIRST_FORM -> SECOND_FORM
                SECOND_FORM -> THIRD_FORM
                THIRD_FORM -> FOURTH_FORM
                FOURTH_FORM -> LAST_FORM
                else -> DEFEATED
            }
        player.setQuestState(MAGE_ARENA_I, next)
        if (next == DEFEATED) player.praised() else spawnForm(player, next)
    }

    /**
     * Back to Kolodion in the bank, where he tells what comes next. Not for a player who is dying, whose death it would
     * cut short, nor for one who has already left; talking to him tells them the same.
     */
    private fun Player.praised() {
        if (!inArena(coords)) return
        launcher.launchWinScene(this) {
            // He is beaten: a spell he had already cast doesn't land in the bank.
            player.combatClearQueue()
            telejump(BANK_ARRIVE)
            // The section starts with what his five forms say in the arena.
            val talk = dialogue.section("The duel").drop(FORM_LINES.size)
            startDialogue { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, talk) }
        }
    }

    /* The god chamber */

    private suspend fun ProtectedAccess.stepIntoPool(toChamber: Boolean) {
        if (toChamber && stage < DEFEATED) {
            mes("You must defeat Kolodion before the pool will take you anywhere.") // Authored.
            return
        }
        runQuestSection(null, dialogue, "Entering/exiting the chamber")
        telejump(if (toChamber) CHAMBER_ARRIVE else BANK_ARRIVE)
    }

    private suspend fun ProtectedAccess.pray(god: God) {
        if (stage < DEFEATED) {
            mes("You kneel and chant, but there is no response.") // Authored (not Wiki).
            return
        }
        val full = inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has 1 inventory space open:" to { !full },
                        "If the player has no inventory spaces open:" to { full },
                    )
            )
        runQuestSection(null, dialogue, god.label, hooks)
        if (!full) invAdd(inv, god.cape)
    }

    private fun ProtectedAccess.wantsGuardian(): Boolean = stage in DEFEATED until COMPLETE

    private suspend fun ProtectedAccess.talkGuardian(npc: Npc) {
        val cape = God.entries.firstOrNull { carries(it.cape) || invTotal(worn, it.cape) > 0 }
        if (stage == STAFF || cape == null) {
            runQuestSection(npc, dialogue, "Talking to the chamber guardian")
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the cape with them:" to { cape == null },
                        "If the player has the cape with them:" to { cape != null },
                    ) + God.entries.associate { g -> "If player chose ${g.label} cape:" to { cape == g } }
            )
        runQuestSection(npc, dialogue, "Talking to the chamber guardian after choosing a cape", hooks)
        if (cape != null) {
            invAddOrDrop(objRepo, cape.staff)
            setStage(STAFF)
        }
    }

    private enum class God(val label: String, val spell: String) {
        SARADOMIN("Saradomin", "Saradomin Strike"),
        GUTHIX("Guthix", "Claws of Guthix"),
        ZAMORAK("Zamorak", "Flames of Zamorak");

        val cape: ObjType
            get() =
                when (this) {
                    SARADOMIN -> MaObjs.saradomin_cape
                    GUTHIX -> MaObjs.guthix_cape
                    ZAMORAK -> MaObjs.zamorak_cape
                }

        val staff: ObjType
            get() =
                when (this) {
                    SARADOMIN -> MaObjs.saradomin_staff
                    GUTHIX -> MaObjs.guthix_staff
                    ZAMORAK -> MaObjs.zamorak_staff
                }
    }

    companion object {
        const val FIRST_FORM = 1
        const val SECOND_FORM = 2
        const val THIRD_FORM = 3
        const val FOURTH_FORM = 4
        const val LAST_FORM = 5
        const val DEFEATED = 6
        const val STAFF = 7
        const val COMPLETE = 8

        private const val MAGIC_REQUIRED = 60
        private const val FORM_TICKS = 500
        private const val FORM_KEY = "mage_arena_kolodion"

        /** The Wiki's duel lines, one per form. */
        private val FORM_LINES =
            listOf(
                "You must prove yourself... now!",
                "This is only the beginning; you can't beat me!",
                "Foolish mortal; I am unstoppable.",
                "Now you feel it... The dark energy.",
                "Aaaaaaaarrgghhhh! The power!",
            )

        /** Their fights, in the same order. */
        private val FORM_SPECS = listOf("kolodion_human", "kolodion_ogre", "kolodion_spider", "kolodion_ghost", "kolodion_demon")

        /**
         * The arena and the path around it. A route search on the real map from its centre reaches 917 tiles, up to each of
         * these four sides and none beyond. The box's corners lie outside the round wall: from there he goes to the bank too.
         */
        internal fun inArena(at: CoordGrid): Boolean = at.level == 0 && at.x in 3084..3126 && at.z in 3914..3952

        private val ARENA_CENTRE = CoordGrid(3105, 3934, 0)
        /** Room for the largest forms (3 by 3): a skeleton lies on 3104 and 3105,3938. */
        internal val FORM_SPAWN = CoordGrid(3106, 3938, 0)
        /** Authored arrival tiles (Ryan-test). */
        private val BANK_ARRIVE = CoordGrid(2538, 4716, 0)
        private val CHAMBER_ARRIVE = CoordGrid(2508, 4689, 0)

        val MAGE_ARENA_I =
            QuestDef(
                name = "Mage Arena I",
                varp = { MaVarps.magearena },
                complete = COMPLETE,
                questPoints = 0,
                rewards = listOf("A god staff", "A god cape", "The god spells"),
                scrollObj = { MaObjs.saradomin_staff },
                listRow = "miniquest_magearena1",
            )
    }
}

// Every cache ref Mage Arena I uses (re-check after cache updates).

internal object MaNpcs : NpcReferences() {
    val kolodion = find("arenamage1")
    val guardian = find("magearena_guardian")
    /** Kolodion's five duel forms, in order. */
    val forms =
        listOf(find("kolhuman"), find("kologre"), find("kolspider"), find("kolethereal"), find("koldemon"))
}

/**
 * Wiki "Kolodion": his last form has 400 Magic, where the cache has 80 ("The inaccuracy of Kolodion's attacks have been
 * fixed", 27 March 2024). Authored, not Wiki: he, and none of the others, resists spells with his Defence level instead.
 * So only his attacks change, and beating all five forms takes about as long as before: some 39 casts of Iban Blast at
 * level 60 instead of 37 (with 400 to resist, about 80; QuestBossFiguresTest). The Wiki's counts don't settle it: "as few
 * as 50" of those casts (more than ours), and "only around 100" blast or wave spells at level 70 and up.
 */
internal object KolodionNpcEditor : NpcEditor() {
    init {
        edit(MaNpcs.forms.last()) {
            magic = 400
            param[params.magic_defence_uses_defence_level] = true
        }
    }
}

internal object MaLocs : LocReferences() {
    val bank_pool = find("magearena_waterportal1")
    val chamber_pool = find("magearena_waterportal2")
    /** Saradomin, Guthix, Zamorak (the [MageArena.God] order). */
    val statues =
        listOf(
            find("magearena_statue_saradomin"),
            find("magearena_statue_guthix"),
            find("magearena_statue_zamorak"),
        )
}

internal object MaObjs : ObjReferences() {
    val saradomin_cape = find("saradomin_cape")
    val guthix_cape = find("guthix_cape")
    val zamorak_cape = find("zamorak_cape")
    val saradomin_staff = find("saradomin_staff")
    val guthix_staff = find("guthix_staff")
    val zamorak_staff = find("zamorak_staff")
}

internal object MaVarps : VarpReferences() {
    val magearena = find("magearena")
}
