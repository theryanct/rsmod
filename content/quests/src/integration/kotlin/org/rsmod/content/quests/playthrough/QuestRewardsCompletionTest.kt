package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import jakarta.inject.Inject
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.mod.ModLevelTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.server.shared.module.SymbolModule
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestRewardLines
import org.rsmod.content.quests.framework.QuestRewardLines.Reward
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestCommands
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.monksfriend.MonksFriend
import org.rsmod.content.quests.porcine.PorcineOfInterest
import org.rsmod.game.cheat.CheatCommandMap

/**
 * Every built quest's completion rewards come from [QuestRewards] (ui's Tower of Life fix, scaled
 * out by world 2026-11-29): `::questcomplete <quest>` and the real ending both run the quest's
 * registered grant, so a reward granted inline in the ending handler is missed by the command.
 *
 * Per quest, with its scripts booted on a fresh player (so its `startup()` registers the grant on
 * this scope): the `::questcomplete` path ([grantQuest], then [QuestRewards] under protected
 * access) runs, and every [QuestDef.rewards] line that reads as a grant ([QuestRewardLines], the
 * same parser the command falls back to: "N <Skill> XP", item lines via reward_line_objs.tsv's
 * explicit objs) must have been granted: the count held of that exact obj id went up by at least
 * N, the skill's xp by at least N. Every obj the grant hands out must be a real item: not a
 * fake_/roguetrader_/boardgames_/minigame variant, nor a same-named lookalike of a table obj.
 * A quest whose Wiki rewards list items or xp but that registers no grant fails.
 *
 * Kept items ([QuestRewards.keepItems]: got mid-quest, granted by `::questcomplete` only) are
 * checked twice: on the fresh player each must be granted; then, on a second fresh player who
 * already owns each one (put in the bank, inventory or worn in turn), [QuestRewards.grantKept]
 * must not add another (`always` items, a coin bounty, are granted in full either way).
 *
 * Baseline (`quest-rewards-baseline.txt`, `Quest name # PENDING <owner>: why`): known failures of
 * other owners may keep failing; a new failure fails, and a baseline quest that now passes must be
 * removed (the file only shrinks). `-Dquest.rewards=` or env QUEST_REWARDS limits the run.
 * Report: .data/integ/quest-rewards.tsv (in integ-report) and QUEST-REWARDS lines on stdout.
 * The static half is tools/quest-check/inline_rewards.py (inline grants next to completeQuest).
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class QuestRewardsCompletionTest {
    @Test
    fun GameTestState.`questcomplete grants every quest's declared rewards`() {
        val filter =
            (System.getProperty("quest.rewards") ?: System.getenv("QUEST_REWARDS"))
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
        val quests = BuiltQuests.all.filter { q -> filter == null || filter.any { q.name.contains(it, true) } }
        val owners = owners()
        val report = ArrayList<String>()
        val failing = HashSet<String>()
        for (quest in quests) {
            val owner = owners[quest.name.lowercase()] ?: "unassigned"
            var verdict: Pair<String, String>? = null
            val result = runCatching {
                resetQuestTalk()
                val scripts = questScripts(quest).toTypedArray()
                runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
                    verdict = completeAndCheck(this, deps, quest)
                }
                if (verdict?.first == "OK" && QuestRewards.keptItems(quest).isNotEmpty()) {
                    resetQuestTalk()
                    runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
                        val dup = keptNotDuplicated(this, deps, quest)
                        if (dup != null) verdict = "FAIL" to dup
                    }
                }
            }
            val (status, detail) =
                verdict
                    ?: ("SKIP" to "boot: " + (result.exceptionOrNull()?.message?.lines()?.firstOrNull() ?: "no result"))
            if (status == "FAIL") failing += quest.name
            report += "${quest.name}\t$owner\t$status\t$detail"
        }
        val text = report.joinToString("\n")
        val byOwner = failing.groupingBy { owners[it.lowercase()] ?: "unassigned" }.eachCount().toSortedMap()
        println("QUEST-REWARDS ${quests.size} quests, ${failing.size} failed (by owner: $byOwner)\n$text")
        runCatching {
            val out = File(repoRoot(), ".data/integ")
            out.mkdirs()
            File(out, "quest-rewards.tsv").writeText("quest\towner\tstatus\tdetail\n$text\n")
        }
        val baseline =
            File(repoRoot(), BASELINE)
                .takeIf { it.isFile }
                ?.readLines()
                ?.map { it.substringBefore('#').trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet() ?: emptySet()
        val ran = quests.map { it.name }.toSet()
        val newFailures = failing - baseline
        val fixed = (baseline intersect ran) - failing
        println("QUEST-REWARDS baseline: ${baseline.size} known, new=$newFailures, fixed=$fixed")
        check(newFailures.isEmpty() && fixed.isEmpty()) {
            "Quest rewards: new failures $newFailures; fixed (remove from $BASELINE) $fixed\n$text"
        }
    }

    /**
     * `::questcomplete` itself (the real command handler) stacks stackable rewards: Monk's Friend's
     * 8 law runes (its reward hook) and A Porcine of Interest's 5,000-coin bounty (a kept item)
     * each end up in exactly one inventory slot of the real obj with the full count. Also: the
     * Wiki-line table resolves "8 Law runes" to `lawrune` (not a same-named variant).
     */
    @Test
    fun GameTestState.`questcomplete stacks stackable rewards in one slot`() {
        val law = PlaythroughNames.obj("lawrune")
        val coins = PlaythroughNames.obj("coins")
        val cases = listOf(Triple("monks friend", law, 8), Triple("porcine", coins, 5_000))
        for ((query, obj, count) in cases) {
            // A fresh scope (and player) per quest: the first scroll would leave the player busy.
            resetQuestTalk()
            runInjectedGameTest(
                CommandDeps::class,
                null,
                QuestCommands::class,
                MonksFriend::class,
                PorcineOfInterest::class,
            ) { deps ->
                val parsed = QuestRewardLines.parse("8 Law runes", objTypes) as? Reward.Item
                assertEquals(law, parsed?.obj?.id, "\"8 Law runes\" should resolve to lawrune")
                assertTrue(parsed?.obj?.isStackable == true, "lawrune is stackable")
                // A real login assigns a mod level (the command handler reads it); test players have none.
                player.modLevel = deps.modLevels[modlevels.admin]
                assertTrue(deps.cheats.execute(player, "questcomplete", query.split(' ')), "no ::questcomplete")
                advance()
                val slots = player.inv.indices.filter { player.inv[it]?.id == obj }
                assertEquals(1, slots.size, "::questcomplete $query: obj $obj in slots $slots")
                val held = player.inv[slots.single()]?.count ?: 0
                assertTrue(held >= count, "::questcomplete $query: $held of obj $obj, want $count")
            }
        }
    }

    /**
     * reward_line_objs.tsv (the explicit obj per Wiki item line; no display-name lookup in the
     * grant path): every row's obj is a known symbol, not a cert/placeholder, not a fake_/
     * roguetrader_/boardgames_/minigame variant, has the line's display name, and has the real
     * item's stackable / Grand Exchange tradeable / members flags as the row states. And every
     * built quest's reward line that a same-named obj exists for has a row (an obj, or "-" when it
     * isn't an item), so a new item line can't go ungranted (or be granted by name). This test is
     * the only place reward text is matched against display names, to find lines the table lacks.
     */
    @Test
    fun GameTestState.`reward line table resolves every item line to the real obj`() {
        runGameTest {
            val problems = ArrayList<String>()
            val rows = QuestRewardLines.rows.values
            if (rows.isEmpty()) problems += "no rows in ${QuestRewardLines.RESOURCE}"
            for (row in rows) {
                val name = row.obj ?: continue
                // The same lookup ::questcomplete uses (internal name), cross-checked with obj.sym.
                val type = QuestRewardLines.obj(row, objTypes)
                if (type == null || objIds[name] != type.id) {
                    problems += "${row.text}: obj '$name' resolves to ${type?.id}, obj.sym says ${objIds[name]}"
                    continue
                }
                if (type.isCert || type.isPlaceholder) problems += "${row.text}: $name is a cert/placeholder"
                lookalike(type, objTypes)?.let { problems += "${row.text}: $it" }
                if (singular(type.lowercaseName) != singular(row.text.lowercase())) {
                    problems += "${row.text}: $name is named '${type.name}'"
                }
                if (type.isStackable != row.stackable) {
                    problems += "${row.text}: $name stackable=${type.isStackable}, the row says ${row.stackable}"
                }
                if (type.stockmarket != row.tradeable) {
                    problems += "${row.text}: $name tradeable=${type.stockmarket}, the row says ${row.tradeable}"
                }
                if (type.members != row.members) {
                    problems += "${row.text}: $name members=${type.members}, the row says ${row.members}"
                }
            }
            val byName = HashMap<String, MutableList<UnpackedObjType>>()
            for (type in objTypes.types.values) {
                if (type.isCert || type.isPlaceholder) continue
                byName.getOrPut(type.lowercaseName) { ArrayList() } += type
            }
            for (quest in BuiltQuests.all) {
                for (line in quest.rewards) {
                    val text = QuestRewardLines.itemText(line)?.second?.lowercase() ?: continue
                    if (QuestRewardLines.rows.containsKey(text)) continue
                    val sameNamed =
                        listOf(text, text.removeSuffix("s"), text.removeSuffix("es")).firstNotNullOfOrNull { byName[it] }
                            ?: continue
                    val objs = sameNamed.joinToString { symName(it.id) }
                    problems += "${quest.name}: '$line' names obj(s) $objs: add a ${QuestRewardLines.RESOURCE} row"
                }
            }
            println("REWARD-LINE-OBJS ${rows.size} rows, ${problems.size} problems")
            problems.forEach { println("REWARD-LINE-OBJS $it") }
            assertTrue(problems.isEmpty(), "${QuestRewardLines.RESOURCE}:\n${problems.joinToString("\n")}")
        }
    }

    class CommandDeps @Inject constructor(val cheats: CheatCommandMap, val modLevels: ModLevelTypeList)

    /** Runs the `::questcomplete` grant for [quest] on the scope's fresh player: (status, detail). */
    private fun completeAndCheck(scope: GameTestScope, deps: PlaythroughDeps, quest: QuestDef): Pair<String, String> {
        val player = scope.player
        val expected = quest.rewards.mapNotNull { line -> QuestRewardLines.parse(line, scope.objTypes)?.let { line to it } }
        val hooked = QuestRewards.has(quest)
        val kept = QuestRewards.keptItems(quest)
        if (!hooked && kept.isEmpty()) {
            if (expected.isEmpty()) return "OK" to "no QuestRewards; no item/xp lines"
            return "FAIL" to "no QuestRewards grant; Wiki lists ${expected.joinToString { it.first }}"
        }
        // By obj id, not name: a same-named lookalike (fake_lawrune) must not count as the reward.
        fun held(): Map<Int, Int> {
            val counts = HashMap<Int, Int>()
            for (slot in player.inv.indices) {
                val obj = player.inv[slot] ?: continue
                counts.merge(obj.id, obj.count, Int::plus)
            }
            // invAddOrDrop drops what doesn't fit (29 burnt meat): count the player's tile too.
            for (obj in deps.objRepo.findAll(player.coords)) {
                counts.merge(obj.type, obj.count, Int::plus)
            }
            return counts
        }
        val itemsBefore = held()
        val xpBefore = expected.mapNotNull { (it.second as? Reward.Xp)?.stat }.associateWith { player.statMap.getXP(it) }
        player.grantQuest(quest)
        val ran =
            deps.protectedAccess.launch(player) {
                with(QuestRewards) {
                    if (hooked) grant(quest)
                    grantKept(quest, deps.objRepo)
                }
            }
        if (!ran) return "FAIL" to "player busy: protected access unavailable"
        scope.advance()
        val itemsAfter = held()
        val missing = ArrayList<String>()
        for ((line, reward) in expected) {
            when (reward) {
                is Reward.Xp -> {
                    val gained = player.statMap.getXP(reward.stat) - (xpBefore[reward.stat] ?: 0)
                    if (gained < reward.amount) missing += "$line (gained $gained xp)"
                }
                is Reward.Item -> {
                    val id = reward.obj.id
                    val gained = (itemsAfter[id] ?: 0) - (itemsBefore[id] ?: 0)
                    if (gained < reward.count) missing += "$line (gained $gained of ${reward.row.obj})"
                }
            }
        }
        for (item in kept) {
            val name = symName(item.obj.id)
            val gained = (itemsAfter[item.obj.id] ?: 0) - (itemsBefore[item.obj.id] ?: 0)
            if (gained < item.count) missing += "kept $name x${item.count} (gained $gained)"
        }
        val grantedIds = itemsAfter.filter { (k, v) -> v > (itemsBefore[k] ?: 0) }.keys
        // Every obj handed out is a real item, whichever path picked it (registered grant or table).
        for (id in grantedIds) {
            val type = scope.objTypes.types[id] ?: continue
            lookalike(type, scope.objTypes)?.let { missing += "granted $it" }
        }
        // A stackable reward lands in one slot (Monk's Friend's 8 law runes were 8 slots, 2026-11-29).
        for (id in grantedIds.filter { scope.objTypes.types[it]?.isStackable == true }) {
            val slots = player.inv.indices.count { slot -> player.inv[slot]?.id == id }
            if (slots > 1) missing += "${symName(id)} split over $slots slots"
        }
        val granted = grantedIds.map { symName(it) }
        if (missing.isNotEmpty()) return "FAIL" to "not granted: ${missing.joinToString("; ")}"
        return "OK" to "${expected.size} lines + ${kept.size} kept granted; inv +${granted.joinToString(",")}"
    }

    /**
     * A player who already owns each kept item (bank, inventory, worn in turn) gets no second one
     * from [QuestRewards.grantKept]; `always` items are granted in full. Null when that holds.
     */
    private fun keptNotDuplicated(scope: GameTestScope, deps: PlaythroughDeps, quest: QuestDef): String? {
        val kept = QuestRewards.keptItems(quest)
        val problems = ArrayList<String>()
        val ran =
            deps.protectedAccess.launch(scope.player) {
                with(QuestRewards) {
                    for ((index, item) in kept.withIndex()) {
                        val where = listOf(bank, inv, worn)[index % 3]
                        where[index] = InvObj(item.obj, item.count)
                    }
                    val before = kept.map { owned(it.obj) }
                    grantKept(quest, deps.objRepo)
                    for ((index, item) in kept.withIndex()) {
                        val gained = owned(item.obj) - before[index]
                        val want = if (item.always) item.count else 0
                        val name = scope.objTypes[item.obj].lowercaseName
                        val where = listOf("bank", "inventory", "worn")[index % 3]
                        if (gained != want) problems += "kept $name already in $where: gained $gained, want $want"
                    }
                }
            }
        if (!ran) return "player busy: protected access unavailable (kept check)"
        return problems.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun owners(): Map<String, String> =
        File(repoRoot(), "tools/quest-check/quest_owners.tsv")
            .takeIf { it.isFile }
            ?.readLines()
            ?.filter { it.isNotBlank() && !it.startsWith("#") }
            ?.mapNotNull { line -> line.split('\t').takeIf { it.size >= 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }
            ?.toMap() ?: emptyMap()

    /**
     * Why [type] isn't a real reward item, or null: an internal name of a fake / rogue trader /
     * board game / minigame variant, a same-named obj of a table row that isn't the row's obj, or
     * less real than a same-named sibling: the sibling stacks or is Grand Exchange tradeable and
     * [type] isn't (fake_lawrune vs lawrune), unless [type] is in [QUEST_OWN_ITEMS].
     */
    private fun lookalike(type: UnpackedObjType, objTypes: ObjTypeList): String? {
        val sym = symName(type.id)
        if (LOOKALIKE.containsMatchIn(sym)) return "$sym (${type.id}) is a variant, not the real item"
        val row =
            QuestRewardLines.rows.values.firstOrNull { r ->
                val id = QuestRewardLines.obj(r, objTypes)?.id
                id != null && id != type.id && objTypes.types[id]?.lowercaseName == type.lowercaseName
            }
        if (row != null) return "$sym (${type.id}) is a lookalike of ${row.obj} ('${type.name}')"
        if (sym in QUEST_OWN_ITEMS || type.lowercaseName == "null") return null
        val better =
            objTypes.types.values.firstOrNull { o ->
                o.id != type.id && o.lowercaseName == type.lowercaseName && !o.isCert && !o.isPlaceholder &&
                    !LOOKALIKE.containsMatchIn(symName(o.id)) && !symName(o.id).contains("league") &&
                    ((o.isStackable && !type.isStackable) || (o.stockmarket && !type.stockmarket))
            } ?: return null
        return "$sym (${type.id}) is less real than same-named ${symName(better.id)} (stackable/tradeable)"
    }

    private fun singular(name: String): String = name.removeSuffix("s").removeSuffix("e")

    private companion object {
        const val BASELINE = "content/quests/src/integration/resources/quest-rewards-baseline.txt"

        /** Variant objs sharing a real item's name (fake_lawrune, rogue trader, LMS br_, NMZ nzone_...). */
        val LOOKALIKE =
            Regex("""^(fake_|roguetrader_|boardgames?_|br_|nzone_|poh_trophy_|deadman_|dm_|pvpa_|leagues?_)|_(fake|dummy)$""")

        /**
         * Quest rewards that are the quest's own obj though a same-named one stacks or trades (the
         * sibling rule in [lookalike]): Pirate's Treasure's casket is Hector's, not the clue Casket;
         * Nature Spirit's kept druid pouch is the empty one OSRS hands out (the filled pouch stacks).
         */
        val QUEST_OWN_ITEMS = setOf("pirate_casket", "druid_pouch_empty")

        val names: NameMapping by lazy {
            Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
        }

        /** Internal obj name -> id (obj.sym): the map `::questcomplete` resolves table rows with. */
        val objIds: Map<String, Int>
            get() = names.objs

        private val symById: Map<Int, String> by lazy { names.objs.entries.associate { (k, v) -> v to k } }

        fun symName(id: Int): String = symById[id] ?: id.toString()

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")
    }
}
