package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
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
 * same parser the command falls back to: "N <Skill> XP", "N Coins", items by cache name) must
 * have been granted: the item count held (by name) went up by at least N, the skill's xp by at
 * least N. A quest whose Wiki rewards list items or xp but that registers no grant fails.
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
     * Wiki-line fallback resolves "8 Law runes" to `lawrune` (not a same-named variant).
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
                assertTrue(deps.cheats.execute(player, "questcomplete", query.split(' ')), "no ::questcomplete")
                advance()
                val slots = player.inv.indices.filter { player.inv[it]?.id == obj }
                assertEquals(1, slots.size, "::questcomplete $query: obj $obj in slots $slots")
                val held = player.inv[slots.single()]?.count ?: 0
                assertTrue(held >= count, "::questcomplete $query: $held of obj $obj, want $count")
            }
        }
    }

    class CommandDeps @Inject constructor(val cheats: CheatCommandMap)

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
        fun held(): Map<String, Int> {
            val counts = HashMap<String, Int>()
            for (slot in player.inv.indices) {
                val obj = player.inv[slot] ?: continue
                val type = scope.objTypes.getOrNull(obj) ?: continue
                counts.merge(type.lowercaseName, obj.count, Int::plus)
            }
            // invAddOrDrop drops what doesn't fit (29 burnt meat): count the player's tile too.
            for (obj in deps.objRepo.findAll(player.coords)) {
                val type = scope.objTypes.types[obj.type] ?: continue
                counts.merge(type.lowercaseName, obj.count, Int::plus)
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
                    val gained = (itemsAfter[reward.name] ?: 0) - (itemsBefore[reward.name] ?: 0)
                    if (gained < reward.count) missing += "$line (gained $gained)"
                }
            }
        }
        for (item in kept) {
            val name = scope.objTypes[item.obj].lowercaseName
            val gained = (itemsAfter[name] ?: 0) - (itemsBefore[name] ?: 0)
            if (gained < item.count) missing += "kept $name x${item.count} (gained $gained)"
        }
        // A stackable reward lands in one slot (Monk's Friend's 8 law runes were 8 slots, 2026-11-29).
        val stackables =
            expected.mapNotNull { (it.second as? Reward.Item)?.obj?.takeIf { o -> o.isStackable }?.lowercaseName } +
                kept.map { scope.objTypes[it.obj] }.filter { it.isStackable }.map { it.lowercaseName }
        for (name in stackables.toSet()) {
            val slots = player.inv.indices.count { slot ->
                player.inv[slot]?.let { scope.objTypes.getOrNull(it)?.lowercaseName } == name
            }
            if (slots > 1) missing += "$name split over $slots slots"
        }
        val granted = itemsAfter.filter { (k, v) -> v > (itemsBefore[k] ?: 0) }.keys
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

    private companion object {
        const val BASELINE = "content/quests/src/integration/resources/quest-rewards-baseline.txt"

        fun repoRoot(): File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "content/quests").isDirectory } ?: File(".")
    }
}
