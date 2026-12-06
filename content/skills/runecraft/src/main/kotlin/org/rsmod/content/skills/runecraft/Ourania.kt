package org.rsmod.content.skills.runecraft

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.runecraftingLvl
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.isType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Ourania Altar (OSRS Wiki "Ourania Altar", "Eniola", "Transcript:Eniola"), driven by
 * `ourania.tsv` (generated from the Wiki's Module:Ourania Altar Table by
 * tools/skills/ourania_to_tsv.py):
 * - Craft-rune turns each pure or daeyalt essence into one random rune: a roll of 0-9999 against
 *   the player's Runecraft level band's cumulative thresholds (rarest rune first). No level or
 *   quest requirements, one rune per essence; xp is 1.7x the rune's base xp (daeyalt 1.5x more).
 *   With the medium Ardougne Diary done, each rune has the Wiki's estimated chance to be doubled
 *   (no extra xp).
 * - The crack at the end of the long path leads to the altar and back.
 * - Eniola (the cave's banker) opens the bank for 20 runes of one type (not combination runes):
 *   "Bank", or a rune used on him (that rune type); "Collect" opens the collection box. His
 *   "Who are you?" dialogue is the Wiki's.
 * The cave's ladders are in the generic transport table. Authored (not Wiki): the craft and payment
 * messages, and paying with the first carried rune stack of 20+ on "Bank" (the Wiki's rune
 * selection interface and quick payment deals are not built).
 */
class Ourania
@Inject
constructor(
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(OuraniaLocs.altar) { craft() }
        onOpLoc1(OuraniaLocs.crack_entrance) { squeeze(OuraniaCoords.crackExit) }
        onOpLoc1(OuraniaLocs.crack_exit) { squeeze(OuraniaCoords.crackEntrance) }
        onOpNpc1(OuraniaNpcs.eniola) { bankFor(firstPayment()) }
        onOpNpc3(OuraniaNpcs.eniola) { talk(it.npc) }
        onOpNpc4(OuraniaNpcs.eniola) { ifOpenMainModal(interfaces.ge_collection_box) }
        onOpNpcU(OuraniaNpcs.eniola) { bankFor(OuraniaObjs.runes.values.firstOrNull { r -> r.isType(it.objType) }) }
    }

    private fun ProtectedAccess.craft() {
        val pure = invTotal(inv, OuraniaObjs.pure_essence)
        val daeyalt = invTotal(inv, OuraniaObjs.daeyalt_essence)
        if (pure + daeyalt == 0) {
            mes("You do not have any pure essence to bind.") // Authored (not Wiki).
            return
        }
        if (pure > 0) invDel(inv, OuraniaObjs.pure_essence, pure)
        if (daeyalt > 0) invDel(inv, OuraniaObjs.daeyalt_essence, daeyalt)
        val band = OuraniaData.band(player.runecraftingLvl)
        val doubles = diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Medium)
        val made = LinkedHashMap<String, Int>()
        var xp = 0.0
        repeat(pure + daeyalt) { index ->
            val roll = random.of(OuraniaData.ROLL)
            val row = band.first { roll < it.threshold }
            var count = 1
            if (doubles && random.of(1000) < (OuraniaData.DIARY_DOUBLE_PERMILLE[row.rune] ?: 0)) count++
            made[row.rune] = (made[row.rune] ?: 0) + count
            xp += row.xp * XP_MULTIPLIER * (if (index < daeyalt) DAEYALT_MULTIPLIER else 1.0)
        }
        anim(OuraniaSeqs.bind)
        spotanim(RunecraftSpotanims.bind, height = 92)
        for ((rune, count) in made) invAdd(inv, OuraniaObjs.runes.getValue(rune), count)
        statAdvance(stats.runecrafting, xp * xpMods.get(player, stats.runecrafting))
        mes("You bind the temple's power into runes.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.squeeze(pin: CoordGrid) {
        telejump(nearestFree(pin))
    }

    private fun nearestFree(pin: CoordGrid): CoordGrid {
        for (r in 0..ARRIVAL_RADIUS) {
            for (dz in -r..r) {
                for (dx in -r..r) {
                    if (maxOf(abs(dx), abs(dz)) != r) continue
                    val tile = pin.translate(dx, dz)
                    if ((collision[tile.x, tile.z, tile.level] and BLOCKED) == 0) return tile
                }
            }
        }
        return pin
    }

    /** The first carried rune stack Eniola accepts (20 or more). */
    private fun ProtectedAccess.firstPayment(): ObjType? =
        inv.objs.filterNotNull().firstNotNullOfOrNull { obj ->
            OuraniaObjs.runes.values.firstOrNull { obj.isType(it) && invTotal(inv, it) >= FEE }
        }

    private fun ProtectedAccess.bankFor(rune: ObjType?) {
        if (rune == null || invTotal(inv, rune) < FEE) {
            mes("You need twenty runes of one type to pay Eniola.") // Authored (not Wiki).
            return
        }
        invDel(inv, rune, FEE)
        ifOpenMainSidePair(main = interfaces.bank_main, side = interfaces.bank_side)
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var choice = 0
        startDialogue(npc) {
            chatNpc(happy, "Well met, fellow adventurer! How can I help you?")
            chatPlayer(quiz, "Who are you?")
            chatNpc(
                happy,
                "How frightfully rude of me, my dear ${if (player.appearance.bodyType == 0) "chap" else "lady"}. " +
                    "My name is Eniola and I work for that most excellent enterprise, the Bank of Gielinor.",
            )
            chatPlayer(quiz, "If you work for the bank, what are you doing here?")
            chatNpc(neutral, "My presence here is the start of a new enterprise of travelling banks.")
            chatNpc(
                neutral,
                "I, and others like me, will provide you with the convenience of having banking " +
                    "facilities where they will be of optimum use to you.",
            )
            chatNpc(neutral, "Would you like to pay the price of twenty runes to open your bank account?")
            choice =
                choice3(
                    "Yes please.",
                    1,
                    "Let me open my account and then I'll give you the runes.",
                    2,
                    "No way! I'm not paying to withdraw my own money.",
                    3,
                )
            when (choice) {
                1 -> chatPlayer(happy, "Yes please.")
                2 -> {
                    chatPlayer(
                        neutral,
                        "I don't have the runes on me. Let me open my account and then I'll give them to you.",
                    )
                    chatNpc(
                        neutral,
                        "It's not that I don't trust you, old ${if (player.appearance.bodyType == 0) "chap" else "girl"}, " +
                            "but as the old adage goes: 'Payment comes before friends.'",
                    )
                }
                3 -> {
                    chatPlayer(angry, "That's preposterous! I'm not paying runes to withdraw my own stuff.")
                    chatNpc(
                        sad,
                        "I'm sorry to hear that, ${if (player.appearance.bodyType == 0) "sir" else "madam"}. If you " +
                            "should reconsider, because I believe this service offers excellent value for money, " +
                            "do not hesitate to contact me.",
                    )
                }
            }
        }
        if (choice == 1) bankFor(firstPayment())
    }

    private companion object {
        const val FEE = 20
        const val XP_MULTIPLIER = 1.7
        const val DAEYALT_MULTIPLIER = 1.5
        const val ARRIVAL_RADIUS = 4
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
    }
}

/** `ourania.tsv`: per level band, the runes in roll order. */
internal object OuraniaData {
    class Row(val min: Int, val max: Int, val rune: String, val threshold: Int, val xp: Double)

    const val ROLL = 10000

    /** Wiki "Ourania Altar" (Ardougne diary): estimated chance of a doubled rune, per mille. */
    val DIARY_DOUBLE_PERMILLE: Map<String, Int> =
        mapOf(
            "air" to 250, "mind" to 250, "water" to 250, "earth" to 250, "fire" to 250, "body" to 250,
            "cosmic" to 250, "chaos" to 250, "astral" to 250, "nature" to 225, "law" to 200,
            "death" to 175, "blood" to 150, "soul" to 100,
        )

    val rows: List<Row> by lazy {
        val text = Ourania::class.java.getResourceAsStream("ourania.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { Row(it[0].toInt(), it[1].toInt(), it[2], it[3].toInt(), it[4].toDouble()) }
            .toList()
    }

    fun band(level: Int): List<Row> {
        val capped = level.coerceIn(1, 99)
        return rows.filter { capped in it.min..it.max }.sortedBy { it.threshold }
    }
}

internal object OuraniaCoords {
    /** Cache map: the crack's two sides at the end of the long path (3053,5587 / 3055,5586). */
    val crackEntrance = CoordGrid(3052, 5587)
    val crackExit = CoordGrid(3056, 5586)
}

internal object OuraniaLocs : LocReferences() {
    val altar = find("rc_zmi_dungeon_cracked_center_altar")
    val crack_entrance = find("rc_zmi_dungeon_wall_crack_entrance")
    val crack_exit = find("rc_zmi_dungeon_wall_crack_entrance_exit")
}

internal object OuraniaNpcs : NpcReferences() {
    val eniola = find("rc_zmi_banker")
}

internal object OuraniaSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val bind = find("human_runecraft")
}

internal object OuraniaObjs : ObjReferences() {
    val pure_essence = find("blankrune_high")
    val daeyalt_essence = find("blankrune_daeyalt")
    val runes: Map<String, ObjType> =
        listOf("air", "mind", "water", "earth", "fire", "body", "cosmic", "chaos", "astral", "nature", "law",
                "death", "blood", "soul")
            .associateWith { find("${it}rune") }
}
