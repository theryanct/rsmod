package org.rsmod.content.minigames.templetrekking

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Temple Trekking, minimal (Ryan, 2026-12-08): agreeing to take a Burgh de Rott companion to
 * Paterdomus completes the trek. There is no escort, no route walking, no events and no follower
 * hitpoints. Talk-to runs the companion's Wiki dialogue; "I can take you to Paterdomus." or Escort
 * asks the Wiki's "Ok, which route should we take?" and the route sets the token colour (OSRS Wiki
 * "Temple Trekking": route 1 blue, 2 yellow, 3 red). The companion then gives its Wiki finishing
 * lines and a reward token.
 * - Morytania Hard 27 "Complete a temple trek with a hard companion." is credited for Smiddi Ryak
 *   and Rolayne Twickit only.
 * - The token's Look-at opens a free reward menu (in place of the trek_rewards interface): the top
 *   of each Wiki reward range for that colour, a tome of that colour, or the lumberjack outfit.
 *   Tomes Read for a random amount within the Wiki range for their level.
 * - Supply (the follower inventory) is not bound: there is no follower.
 */
class TempleTrekkingScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (follower in COMPANIONS) {
            val type = follower.type()
            bindNpc(type, "Talk-to") { talk(it, follower) }
            bindNpc(type, "Escort") { escort(it, follower) }
        }
        for (token in Token.entries) bindHeld(token.obj(), "Look-at") { rewards(token) }
        for (tome in TOMES) bindHeld(tome.obj(), "Read") { read(tome) }
    }

    /* Companions. */

    private suspend fun ProtectedAccess.talk(npc: Npc, follower: Follower) =
        startDialogue(npc) {
            chatPlayer(quiz, "Hello there. What are you doing here?")
            chatNpc(
                neutral,
                "I'm waiting here hoping that someone can guide me to the Paterdomus, the temple on the Salve.",
            )
            companionMenu(follower)
        }

    private suspend fun Dialogue.companionMenu(follower: Follower) {
        val choice =
            choice5(
                "Where is Paterdomus?",
                1,
                "Why do you want to go to Paterdomus?",
                2,
                "Could you defend yourself if we met enemies...?",
                3,
                "I can take you to Paterdomus.",
                4,
                "Ok, thanks.",
                5,
            )
        when (choice) {
            1 -> {
                chatPlayer(quiz, "Where is Paterdomus?")
                chatNpc(
                    neutral,
                    "Oh, Paterdomus is that rather impressive looking temple on the Salve... I'm sure you must have passed it on your way into Morytania.",
                )
                companionMenu(follower)
            }
            2 -> {
                chatPlayer(quiz, "Why do you want to go to Paterdomus?")
                // The Blood Moon Rises is not in this world: the "before" line.
                chatNpc(
                    neutral,
                    "I'm hoping to get back to civilisation and see what the lands of Misthalin look like.",
                )
                companionMenu(follower)
            }
            3 -> {
                chatPlayer(
                    quiz,
                    "Could you defend yourself if we met enemies on the route to Paterdomus?",
                )
                chatNpc(neutral, follower.defend)
                companionMenu(follower)
            }
            4 -> {
                chatPlayer(happy, "I can take you to Paterdomus.")
                chatNpc(
                    happy,
                    "Oh really? That would be great! I'll give you a small reward once we reach our destination.",
                )
                trek(follower)
            }
            else -> chatPlayer(neutral, "Ok, thanks.")
        }
    }

    /** Temple Trekking opens with In Aid of the Myreque (Ryan 12-08: quest unlocks gated). */
    internal fun trekUnlocked(player: Player): Boolean =
        player.vars[TtVarBits.myreque_2] >= IN_AID_OF_THE_MYREQUE_COMPLETE

    private suspend fun ProtectedAccess.escort(npc: Npc, follower: Follower) =
        startDialogue(npc) { trek(follower) }

    private suspend fun Dialogue.trek(follower: Follower) {
        // Ryan 12-08 (quest unlocks gated): Temple Trekking opens with In Aid of the Myreque.
        if (!trekUnlocked(player)) {
            chatNpc(neutral, "I don't think it's safe for us to travel with you just yet.") // Authored (not Wiki).
            access.mes("You need to complete In Aid of the Myreque to take part in Temple Trekking.") // Authored.
            return
        }
        chatNpc(neutral, "Ok, which route should we take?")
        // Authored option text: the route interface is a menu here (no walking).
        val token =
            choice3(
                "Route 1 (through the swamp)", // Authored (not Wiki).
                Token.BLUE,
                "Route 2 (along the Salve)", // Authored (not Wiki).
                Token.YELLOW,
                "Route 3 (through the Hollows)", // Authored (not Wiki).
                Token.RED,
            )
        if (access.inv.freeSpace() == 0) {
            mesbox("You need a free inventory space for your reward.") // Authored (not Wiki).
            return
        }
        chatNpc(happy, "Many thanks for getting me safely to the temple. Here's your reward.")
        mesbox("${follower.name} gives you a reward token!")
        access.reward(follower, token)
    }

    fun ProtectedAccess.reward(follower: Follower, token: Token) {
        invAdd(inv, token.obj(), 1)
        if (follower.hard) diaries.complete(player, DiaryTask.MorytaniaTempleTrek)
    }

    /* Rewards: the top of each Wiki range for the token's route. */

    private suspend fun ProtectedAccess.rewards(token: Token) = startDialogue {
        val choice =
            choice5(
                "Lumberjack outfit",
                1,
                "Tome of experience",
                2,
                "Pure essence",
                3,
                "Silver bars",
                4,
                "More...",
                5,
                title = "Choose your reward", // Authored (not Wiki).
            )
        val pick =
            if (choice != 5) {
                choice
            } else {
                choice5(
                    "Bow strings",
                    6,
                    "Herbs",
                    7,
                    "Coal and iron ore",
                    8,
                    "Watermelon seeds",
                    9,
                    "Raw lobsters",
                    10,
                    title = "Choose your reward", // Authored (not Wiki).
                )
            }
        access.claim(token, pick)
    }

    fun ProtectedAccess.claim(token: Token, pick: Int) {
        if (token.obj() !in inv) return
        val route = token.ordinal
        val items: List<Pair<ObjType, Int>> =
            when (pick) {
                1 -> OUTFIT.map { it() to 1 }.filter { (obj, _) -> obj !in inv && obj !in worn }
                2 ->
                    listOf(
                        TOMES.filter { it.level == route + 1 }[random.of(maxExclusive = 7)].obj() to
                            1
                    )
                3 -> listOf(TtObjs.cert_pure_essence to ESSENCE[route])
                4 -> listOf(TtObjs.cert_silver_bar to SILVER[route])
                6 -> listOf(TtObjs.cert_bow_string to BOW_STRINGS[route])
                7 -> {
                    val herb =
                        if (random.of(maxExclusive = 2) == 0) TtObjs.cert_tarromin
                        else TtObjs.cert_harralander
                    listOf(TtObjs.cert_toadflax to TOADFLAX[route], herb to HERBS[route])
                }
                8 -> listOf(TtObjs.cert_coal to COAL[route], TtObjs.cert_iron_ore to IRON[route])
                9 -> listOf(TtObjs.watermelon_seed to SEEDS[route])
                else -> listOf(TtObjs.cert_raw_lobster to LOBSTERS[route])
            }
        if (items.isEmpty()) {
            mes("You already have the whole lumberjack outfit.") // Authored (not Wiki).
            return
        }
        if (inv.freeSpace() + 1 < items.size) {
            mes("You don't have enough inventory space for that reward.") // Authored (not Wiki).
            return
        }
        invDel(inv, token.obj(), 1)
        for ((obj, count) in items) invAdd(
            inv,
            obj,
            count,
        ) // inline-rewards: allow the token reward
        mes("You exchange your reward token.") // Authored (not Wiki).
    }

    fun ProtectedAccess.read(tome: Tome) {
        if (tome.obj() !in inv) return
        val range = TOME_XP[tome.level - 1]
        val xp = random.of(range.first, range.last).toDouble()
        invDel(inv, tome.obj(), 1)
        statAdvance(tome.stat(), xp * xpMods.get(player, tome.stat()))
        mes("You read the tome and gain some experience.") // Authored (not Wiki).
    }

    /* Binding by op label (the cache's op order varies between these npcs/objs). */

    private fun ScriptContext.bindNpc(
        type: NpcType,
        label: String,
        action: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        val op = npcTypes[type].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isNpcOpBound(type, op)) return
        when (op) {
            1 -> onOpNpc1(type) { action(it.npc) }
            2 -> onOpNpc2(type) { action(it.npc) }
            3 -> onOpNpc3(type) { action(it.npc) }
            4 -> onOpNpc4(type) { action(it.npc) }
            else -> onOpNpc5(type) { action(it.npc) }
        }
    }

    private fun ScriptContext.bindHeld(
        type: ObjType,
        label: String,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        val op = objTypes[type].iop.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isHeldOpBound(type, op)) return
        when (op) {
            1 -> onOpHeld1(type) { action() }
            2 -> onOpHeld2(type) { action() }
            3 -> onOpHeld3(type) { action() }
            else -> onOpHeld4(type) { action() }
        }
    }

    class Follower(
        val type: () -> NpcType,
        val name: String,
        val hard: Boolean,
        val defend: String,
    )

    enum class Token(val obj: () -> ObjType) {
        BLUE({ TtObjs.blue_token }),
        YELLOW({ TtObjs.yellow_token }),
        RED({ TtObjs.red_token }),
    }

    class Tome(val obj: () -> ObjType, val stat: () -> StatType, val level: Int)

    companion object {
        private const val DEFEND_HARD =
            "What sort of guide are you? I'm pretty healthy, but you'll have to protect me else I'll be sure to die... Oh, I do hope you can manage that."
        private const val DEFEND_EASY =
            "Let's just say that I'm somewhat experienced and I'm happy to take on my fair share of bad guys. You don't need to worry about that."
        private const val DEFEND_VALANTAY =
            "I can defend myself somewhat if we run into trouble...yes, but let's hope that we don't, eh!"

        /**
         * Wiki ids: 1562 Smiddi, 1563 Rolayne, 1564 Jayene, 1565 Valantay, 1566 Dalcian, 1567
         * Fyiona.
         */
        val COMPANIONS =
            listOf(
                Follower({ TtNpcs.smiddi }, "Smiddi Ryak", true, DEFEND_HARD),
                Follower({ TtNpcs.rolayne }, "Rolayne Twickit", true, DEFEND_HARD),
                Follower({ TtNpcs.jayene }, "Jayene Kliyn", false, DEFEND_HARD),
                Follower({ TtNpcs.valantay }, "Valantay Eppel", false, DEFEND_VALANTAY),
                Follower({ TtNpcs.dalcian }, "Dalcian Fang", false, DEFEND_EASY),
                Follower({ TtNpcs.fyiona }, "Fyiona Fray", false, DEFEND_EASY),
            )

        /** Top of the Wiki "Temple Trekking" reward ranges for routes 1, 2 and 3. */
        val ESSENCE = intArrayOf(150, 380, 660)
        val BOW_STRINGS = intArrayOf(200, 250, 300)
        val SILVER = intArrayOf(50, 100, 150)
        val TOADFLAX = intArrayOf(5, 7, 10)
        val HERBS = intArrayOf(10, 13, 20)
        val COAL = intArrayOf(48, 110, 144)
        val IRON = intArrayOf(24, 55, 72)
        val SEEDS = intArrayOf(20, 30, 40)
        val LOBSTERS = intArrayOf(35, 65, 80)
        val TOME_XP = listOf(1100..1650, 2035..3025, 4015..5005)

        val OUTFIT =
            listOf<() -> ObjType>(
                { TtObjs.lumberjack_hat },
                { TtObjs.lumberjack_top },
                { TtObjs.lumberjack_legs },
                { TtObjs.lumberjack_boots },
            )

        val TOMES: List<Tome> =
            listOf<Pair<String, () -> StatType>>(
                    "agility" to { stats.agility },
                    "firemaking" to { stats.firemaking },
                    "fishing" to { stats.fishing },
                    "mining" to { stats.mining },
                    "slayer" to { stats.slayer },
                    "thieving" to { stats.thieving },
                    "woodcutting" to { stats.woodcutting },
                )
                .flatMap { (skill, stat) ->
                    (1..3).map { level -> Tome({ TtObjs.tome(skill, level) }, stat, level) }
                }
    }
}

internal object TtVarBits : VarBitReferences() {
    val myreque_2 = find("myreque_2_quest")
}

private const val IN_AID_OF_THE_MYREQUE_COMPLETE = 430 // InAidOfTheMyreque.COMPLETE

internal object TtNpcs : NpcReferences() {
    val smiddi = find("templetrek_child_hard")
    val rolayne = find("templetrek_oldman_hard")
    val jayene = find("templetrek_woman_med")
    val valantay = find("templetrek_man_med")
    val dalcian = find("templetrek_retired_man_easy")
    val fyiona = find("templetrek_retired_soldier_easy")
}

internal object TtObjs : ObjReferences() {
    val blue_token = find("templetrek_blue_token")
    val yellow_token = find("templetrek_yellow_token")
    val red_token = find("templetrek_red_token")
    val lumberjack_hat = find("ramble_lumberjack_hat")
    val lumberjack_top = find("ramble_lumberjack_top")
    val lumberjack_legs = find("ramble_lumberjack_legs")
    val lumberjack_boots = find("ramble_lumberjack_boots")
    val cert_pure_essence = find("cert_blankrune_high")
    val cert_silver_bar = find("cert_silver_bar")
    val cert_bow_string = find("cert_bow_string")
    val cert_toadflax = find("cert_unidentified_toadflax")
    val cert_tarromin = find("cert_unidentified_tarromin")
    val cert_harralander = find("cert_unidentified_harralander")
    val cert_coal = find("cert_coal")
    val cert_iron_ore = find("cert_iron_ore")
    val watermelon_seed = find("watermelon_seed")
    val cert_raw_lobster = find("cert_raw_lobster")

    private val tomes =
        mapOf(
            "agility1" to find("templetrek_tome_agility_level_1"),
            "agility2" to find("templetrek_tome_agility_level_2"),
            "agility3" to find("templetrek_tome_agility_level_3"),
            "firemaking1" to find("templetrek_tome_firemaking_level_1"),
            "firemaking2" to find("templetrek_tome_firemaking_level_2"),
            "firemaking3" to find("templetrek_tome_firemaking_level_3"),
            "fishing1" to find("templetrek_tome_fishing_level_1"),
            "fishing2" to find("templetrek_tome_fishing_level_2"),
            "fishing3" to find("templetrek_tome_fishing_level_3"),
            "mining1" to find("templetrek_tome_mining_level_1"),
            "mining2" to find("templetrek_tome_mining_level_2"),
            "mining3" to find("templetrek_tome_mining_level_3"),
            "slayer1" to find("templetrek_tome_slayer_level_1"),
            "slayer2" to find("templetrek_tome_slayer_level_2"),
            "slayer3" to find("templetrek_tome_slayer_level_3"),
            "thieving1" to find("templetrek_tome_thieving_level_1"),
            "thieving2" to find("templetrek_tome_thieving_level_2"),
            "thieving3" to find("templetrek_tome_thieving_level_3"),
            "woodcutting1" to find("templetrek_tome_woodcutting_level_1"),
            "woodcutting2" to find("templetrek_tome_woodcutting_level_2"),
            "woodcutting3" to find("templetrek_tome_woodcutting_level_3"),
        )

    fun tome(skill: String, level: Int): ObjType = tomes.getValue("$skill$level")
}

internal object TtNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<TtNpcSpawns>("npcs.toml")
    }
}
