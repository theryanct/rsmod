package org.rsmod.content.quests.throneofmiscellania

import jakarta.inject.Inject
import java.time.LocalDate
import java.time.ZoneOffset
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.events.StatAdvanced
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania.Companion.COMPLETE
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania.Companion.THRONE_OF_MISCELLANIA
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Managing Miscellania (OSRS Wiki "Managing Miscellania", Module:Miscellania calculator), the
 * kingdom Throne of Miscellania hands over. Royal Trouble isn't built, so this is the before-Royal
 * Trouble kingdom: 10 subjects, at most 50,000 coins paid a day, a 5,000,000 coin coffer, no
 * hardwood or farm (their bars stay at 0) and the 2.5% daily approval drop.
 *
 * State: the cache's own varbits (`misc_approval`, `misc_coffers`, the four worker counts,
 * `misc_herbs_or_flax`, `misc_cooked`, `misc_restotal_lowbits` = the resource points, capped at
 * 262,143) so the client's interface reads them directly; server varps `misc_kingdom_day` (65590:
 * the last UTC day processed) and `misc_kingdom_visit` (65591: the last UTC day on the islands, bit
 * 16 = a citizen killed since Ghrim last mentioned it).
 *
 * Each UTC midnight (caught up lazily whenever the kingdom is looked at): pay = min(5 + coffers/10,
 * 50,000, coffers) leaves the coffers; points += floor(floor(pay*100/8333) * approval/100); approval
 * then drops by ceil((160 - approval)/15) while above 25%. Days more than 30 after the last visit are
 * paused (neither paid nor worked). Collecting turns the points into goods with the allocation at
 * collect time: base = floor(workers * cost * points / 2048), cost maple 160, coal 98, fish 158,
 * herbs 11, flax 224, with the Module's rate tables for nests, gems, fishing loot, herbs and seeds.
 *
 * Approval (Wiki table): coal +1 a coal, maple logs and fish 50% (+10% with the Fremennik Medium
 * diary, +15% Elite) +1, raking the castle's herb or flax plot +1 a weed (10 Farming), a gem given to
 * Miner Magnus +2, a rake or iron sickle from Gardener Gunnhild ~10%, the Flower Girl 50% (the
 * quest's flowers), a citizen killed -6, a market stall robbed -4. A gain says "Thanks!" from the
 * subject who saw it (Wiki: Lumberjack Leif's overhead). The weed plots regrow one stage a minute
 * (authored rate) and are fully grown again on login (Wiki: world hopping resets them).
 *
 * Simplified: "The storerooms are full" is the subject's overhead text, not a chat box; stealing is
 * any Thieving xp within 3 tiles of a Miscellania market stall. The Royal Trouble start ("Has
 * anything been happening in the kingdom recently?") plays Ghrim's lines and stops before the
 * quest prompt.
 */
class ManagingMiscellania
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val workerBars by lazy {
        listOf(
            Bar(MmVarBits.mine, MmComponents.mining_up, MmComponents.mining_down),
            Bar(MmVarBits.herb, MmComponents.herbs_up, MmComponents.herbs_down),
            Bar(MmVarBits.wood, MmComponents.wood_up, MmComponents.wood_down),
            Bar(MmVarBits.fish, MmComponents.fishing_up, MmComponents.fishing_down),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, MmNpcs.ghrim_2ops) { talkGhrim(it) }
            default(npcTypes, MmNpcs.magnus) { talkSubject(it, MINER_LINES) }
            default(npcTypes, MmNpcs.leif) { talkSubject(it, LUMBERJACK_LINES) }
            default(npcTypes, MmNpcs.frodi) { talkFrodi(it) }
            default(npcTypes, MmNpcs.gunnhild) { talkGunnhild(it) }
        }
        onOpNpc3(MmNpcs.ghrim_2ops) { collectOp(it.npc) }
        for (subject in MmNpcs.subjects) onOpNpc3(subject) { checkApproval(it.npc) }
        for (gem in MmObjs.gems) onOpNpcU(MmNpcs.magnus, gem) { giveGem(it.npc, gem) }

        for (bar in workerBars) {
            onIfModalButton(bar.up) { allocate(bar, +1) }
            onIfModalButton(bar.down) { allocate(bar, -1) }
        }
        onIfModalButton(MmComponents.herbs_chooseherb) { setVar(MmVarBits.herbs_or_flax, 0) }
        onIfModalButton(MmComponents.herbs_chooseflax) { setVar(MmVarBits.herbs_or_flax, 1) }
        onIfModalButton(MmComponents.fishing_cooked) { setVar(MmVarBits.cooked, 1 - player.vars[MmVarBits.cooked]) }
        onIfModalButton(MmComponents.coffers_deposit) { deposit() }
        onIfModalButton(MmComponents.coffers_withdraw) { withdraw() }

        for (stage in MmLocs.weedy) onOpLoc1(stage) { rake() }
        // Wiki "Weedy patch": Etceteria's patch "can be raked after the Royal Trouble quest", which isn't built.
        for (stage in MmLocs.etceteria_weedy) onOpLoc1(stage) {
            mes("You need to complete Royal Trouble to rake this patch.") // Authored (not Wiki).
        }
        onPlayerSoftTimer(MmTimers.weeds) { regrow(player) }
        onPlayerLogin {
            player.setVar(MmVarBits.flax_patch, 0)
            player.setVar(MmVarBits.herb_patch, 0)
            if (onIslands(player.coords)) visit(player)
        }

        onEvent<StatAdvanced> { worked(player, stat.id) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    /* The kingdom's day */

    private fun today(): Int = LocalDate.now(ZoneOffset.UTC).toEpochDay().toInt()

    private fun Player.ruler(): Boolean = questState(THRONE_OF_MISCELLANIA) >= COMPLETE

    /** Runs every unprocessed UTC day (up to 30 after the last visit), then marks today as done. */
    private fun catchUp(player: Player) {
        if (!player.ruler()) return
        val today = today()
        val last = player.vars[MmVarps.day]
        if (last == 0) {
            player.setVar(MmVarps.day, today)
            return
        }
        val visit = player.vars[MmVarps.visit] and DAY_MASK
        val until = minOf(today, if (visit == 0) today else visit + PAUSE_DAYS)
        var coffers = player.vars[MmVarBits.coffers]
        var approval = player.vars[TomVarBits.approval]
        var points = player.vars[MmVarBits.points]
        for (day in last + 1..until) {
            val pay = minOf(5 + coffers / 10, MAX_PAY, coffers)
            coffers -= pay
            points = minOf(MAX_POINTS, points + (pay * 100 / 8333) * approval / 100)
            if (approval > MIN_APPROVAL) {
                approval = maxOf(MIN_APPROVAL, approval - ceilDiv(DECAY_BASE - approval, 15))
            }
        }
        player.setVar(MmVarBits.coffers, coffers)
        player.setVar(TomVarBits.approval, approval)
        player.setVar(MmVarBits.points, points)
        player.setVar(MmVarps.day, today)
    }

    private fun visit(player: Player) {
        if (!player.ruler()) return
        catchUp(player)
        val flags = player.vars[MmVarps.visit] and DAY_MASK.inv()
        player.setVar(MmVarps.visit, flags or today())
        fullSupport(player)
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b

    /* Approval */

    private val Player.approvalPercent: Int
        get() = vars[TomVarBits.approval] * 100 / METER_MAX

    private fun changeApproval(player: Player, delta: Int, thanks: NpcType?) {
        val before = player.vars[TomVarBits.approval]
        val after = (before + delta).coerceIn(MIN_APPROVAL, METER_MAX)
        if (after == before) return
        player.setVar(TomVarBits.approval, after)
        if (delta > 0 && thanks != null) nearest(player, thanks)?.say("Thanks!")
        fullSupport(player)
    }

    /** Fremennik Hard: "Obtain 100% support from your kingdom subjects." (approval at 127). */
    private fun fullSupport(player: Player) {
        if (player.vars[TomVarBits.approval] >= METER_MAX) diaries.complete(player, DiaryTask.FremennikMiscSupport)
    }

    /** 50% chance actions: Fremennik Medium adds 10%, Elite 15% (Wiki). */
    private fun chance(player: Player): Int =
        when {
            diaries.tierComplete(player, DiaryRegion.Fremennik, DiaryTier.Elite) -> 65
            diaries.tierComplete(player, DiaryRegion.Fremennik, DiaryTier.Medium) -> 60
            else -> 50
        }

    private fun worked(player: Player, stat: Int) {
        if (!player.ruler() || !onMiscellania(player.coords)) return
        visit(player)
        when (stat) {
            stats.mining.id -> gain(player, 1, MmNpcs.magnus)
            stats.woodcutting.id -> if (random.of(100) < chance(player)) gain(player, 1, MmNpcs.leif)
            stats.fishing.id -> if (random.of(100) < chance(player)) gain(player, 1, MmNpcs.frodi)
            stats.thieving.id -> if (MmCoords.stalls.any { it.chebyshev(player.coords) <= 3 }) changeApproval(player, -4, null)
        }
    }

    /** A worked gain: at full storerooms the subject says so instead (Wiki: "informed ... when gaining favour"). */
    private fun gain(player: Player, amount: Int, subject: NpcType) {
        if (player.vars[MmVarBits.points] >= MAX_POINTS) {
            nearest(player, subject)?.say(STOREROOMS_FULL)
        }
        changeApproval(player, amount, subject)
    }

    private fun killed(npc: Npc, hero: Player) {
        if (!hero.ruler() || !onMiscellania(npc.coords)) return
        if (MmNpcs.citizens.none { it.id == npc.id }) return
        changeApproval(hero, -6, null)
        hero.setVar(MmVarps.visit, hero.vars[MmVarps.visit] or KILLED_FLAG)
    }

    private fun nearest(player: Player, type: NpcType): Npc? =
        npcRepo.findAll(ZoneKey.from(player.coords), 2).filter { it.id == type.id }.minByOrNull { it.coords.chebyshev(player.coords) }

    /* Advisor Ghrim */

    private fun Player.engaged(): Boolean = vars[TomVarps.progress] and MARRIED_BIT != 0

    private fun Player.address(): String = if (engaged()) "Your Royal Highness" else "Thane $fremennikName"

    private suspend fun ProtectedAccess.talkGhrim(npc: Npc) {
        visit(player)
        val killed = player.vars[MmVarps.visit] and KILLED_FLAG != 0
        var next: suspend () -> Unit = {}
        startDialogue(npc) {
            // Wiki transcript "Talking to Advisor Ghrim after the quest" (before Royal Trouble).
            chatNpc(neutral, if (player.engaged()) "Greetings, Your Royal Highness." else "Greetings, Thane ${player.fremennikName}.")
            if (killed) {
                player.setVar(MmVarps.visit, player.vars[MmVarps.visit] and KILLED_FLAG.inv())
                chatNpc(
                    angry,
                    "Your Royal Highness, I should tell you right away that killing the people of this Kingdom will not make " +
                        "you popular with anyone.",
                )
            }
            when (
                choice4(
                    "How is the Kingdom faring?",
                    1,
                    "Has anything been happening in the kingdom recently?",
                    2,
                    "How do I manage the kingdom?",
                    3,
                    "What am I meant to be doing again?",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "How is the Kingdom faring?")
                    chatNpc(neutral, "Your subjects are worried about the possibility of war, but they are still happy to work for you.")
                    next = { offerCollect(npc) }
                }
                2 -> {
                    chatPlayer(quiz, "Has anything been happening in the kingdom recently?")
                    happenings()
                }
                3 -> {
                    chatPlayer(quiz, "How do I manage the kingdom?")
                    for (line in MANAGE_LINES) chatNpc(neutral, line)
                    if (!carries(TomObjs.ghrim_book)) {
                        chatNpc(neutral, "Have you got a copy of my book? It explains everything in more detail.")
                        chatPlayer(neutral, "No, I don't...")
                        chatNpc(neutral, "Here, you can have this one, I have plenty spare.")
                        invAddOrDrop(objRepo, TomObjs.ghrim_book)
                        chatPlayer(happy, "Thanks!")
                    }
                }
                else -> {
                    chatPlayer(quiz, "What am I meant to be doing again?")
                    chatNpc(neutral, "Dealing with all the little troubles that come up from time to time, ${player.address()}.")
                    chatNpc(neutral, "Such as the predicament we are now in.")
                    chatPlayer(quiz, "What do you mean?")
                    chatPlayer(quiz, "Has anything been happening in the kingdom recently?")
                    happenings()
                }
            }
        }
        next()
    }

    /** Ghrim transcript "Before Royal Trouble" up to the quest prompt (Royal Trouble isn't built). */
    private suspend fun org.rsmod.api.player.dialogue.Dialogue.happenings() {
        chatNpc(neutral, "Interesting that you should ask that, Your Royal Highness.")
        chatNpc(neutral, "You see, the people are worried that war will break out again.")
        chatNpc(
            neutral,
            "King Vargas has found himself with little to do now that you are the regent. He intended, at first, to return to adventuring.",
        )
        chatNpc(neutral, "Unfortunately, we still have not had the doors to the throne room enlarged so that he can leave...")
        chatPlayer(quiz, "So, what has he been doing?")
        chatNpc(
            neutral,
            "He has been trying to rule once more, in your absence. However, he has once again quarrelled with the Queen of Etceteria.",
        )
        chatNpc(
            neutral,
            "The two of them have been writing letters to each other, threatening to raise armies and declare war on each other once more!",
        )
        chatPlayer(neutral, "I see.")
        chatNpc(
            neutral,
            "Your Royal Highness, I suggest that you deal with this matter and reconcile the two of them again. Such a quarrel is not " +
                "good for Miscellania.",
        )
    }

    /** "How is the Kingdom faring?" after the opening line; Collect skips straight here. */
    private suspend fun ProtectedAccess.offerCollect(npc: Npc) {
        catchUp(player)
        val loot = rollLoot(player, dryRun = true)
        val percent = player.approvalPercent
        if (loot.isEmpty()) {
            startDialogue(npc) {
                chatNpc(neutral, "Your current approval rating is $percent%. I'm afraid your subjects have not yet collected anything.")
            }
            openManage()
            return
        }
        var collect = false
        startDialogue(npc) {
            chatNpc(neutral, "Your current approval rating is $percent%. Would you like to collect the resources gathered by your subjects?")
            collect = choice2("Yes", true, "No", false)
            if (!collect) {
                chatPlayer(neutral, "No, thank you.")
                chatNpc(neutral, "Very well, ${player.address()}.")
                chatNpc(neutral, "This is how your subjects are distributing their effort.")
            }
        }
        if (!collect) {
            openManage()
            return
        }
        collect(npc)
    }

    private suspend fun ProtectedAccess.collectOp(npc: Npc) {
        visit(player)
        offerCollect(npc)
    }

    private suspend fun ProtectedAccess.collect(npc: Npc) {
        val bank = inv(invs.bank)
        val goods = rollLoot(player, dryRun = false)
        val newTypes = goods.keys.count { it !in bank }
        val short = newTypes - bank.freeSpace()
        if (short > 0) {
            startDialogue(npc) {
                chatPlayer(happy, "Yes, please.")
                chatNpc(neutral, "Let me check if you have made enough space in your bank, Your Royal Highness.")
                val spaces = if (short == 1) "space" else "spaces"
                chatNpc(
                    sad,
                    "I'm afraid you will need $short more free $spaces in your bank to hold all the items your subjects have collected.",
                )
            }
            return
        }
        player.setVar(MmVarBits.points, 0)
        for ((obj, count) in goods) invAdd(bank, obj, count, strict = true)
        val shown = inv(MmInvs.collected)
        invClear(shown)
        for ((obj, count) in goods) invAdd(shown, obj, count, strict = false)
        startDialogue(npc) {
            chatPlayer(happy, "Yes, please.")
            chatNpc(neutral, "Here is a list of what your subjects have collected.")
            chatNpc(neutral, "I shall tell your subjects to deliver your resources to your storage right away, ${player.address()}.")
        }
        invTransmit(shown)
        ifOpenMainModal(MmInterfaces.collection)
    }

    /* Resources */

    /**
     * The goods the stored points buy with today's allocation (Module:Miscellania calculator).
     * [dryRun] only tells whether anything at all would come (no rolls), so asking is free.
     */
    private fun rollLoot(player: Player, dryRun: Boolean): Map<ObjType, Int> {
        val points = player.vars[MmVarBits.points]
        val out = LinkedHashMap<ObjType, Int>()
        fun add(obj: ObjType, n: Int) {
            if (n > 0) out[obj] = (out[obj] ?: 0) + n
        }
        fun base(workers: VarBitType, cost: Int): Int = (player.vars[workers].toLong() * cost * points / 2048).toInt()

        val maple = base(MmVarBits.wood, 160)
        val coal = base(MmVarBits.mine, 98)
        val fish = base(MmVarBits.fish, 158)
        val flax = player.vars[MmVarBits.herbs_or_flax] == 1
        val herbs = base(MmVarBits.herb, if (flax) 224 else 11)
        if (dryRun) {
            return if (maple + coal + fish + herbs > 0) mapOf(MmObjs.maple_logs to 1) else emptyMap()
        }
        add(MmObjs.maple_logs, maple)
        roll(out, MmTables.nests, minOf(999, maple / 100))
        add(MmObjs.coal, coal)
        roll(out, MmTables.gems, (coal + 100) / 200)
        val cooked = player.vars[MmVarBits.cooked] == 1
        add(if (cooked) MmObjs.tuna else MmObjs.raw_tuna, fish / 2)
        add(if (cooked) MmObjs.swordfish else MmObjs.raw_swordfish, fish * 15 / 100)
        roll(out, MmTables.fishing, fish / 200)
        if (flax) {
            add(MmObjs.flax, herbs)
            roll(out, MmTables.seeds, herbs / 600)
        } else {
            roll(out, MmTables.herbs, herbs)
            roll(out, MmTables.seeds, herbs / 100, ranarrCap = 2)
        }
        return out
    }

    private fun roll(out: MutableMap<ObjType, Int>, table: List<Pair<ObjType, Int>>, times: Int, ranarrCap: Int = Int.MAX_VALUE) {
        if (times <= 0) return
        val total = table.sumOf { it.second }
        repeat(times) {
            var pick = random.of(total)
            for ((obj, weight) in table) {
                if (pick < weight) {
                    if (obj == MmObjs.ranarr_seed && (out[obj] ?: 0) >= ranarrCap) return@repeat
                    out[obj] = (out[obj] ?: 0) + 1
                    return@repeat
                }
                pick -= weight
            }
        }
    }

    /* The Managing Miscellania interface */

    private fun ProtectedAccess.openManage() {
        catchUp(player)
        ifOpenMainModal(MmInterfaces.manage)
        ifSetText(MmComponents.coffers_money, "%,d".format(player.vars[MmVarBits.coffers]))
    }

    private fun ProtectedAccess.allocate(bar: Bar, delta: Int) {
        val now = player.vars[bar.varbit]
        val total = workerBars.sumOf { player.vars[it.varbit] }
        if (delta > 0 && total >= MAX_WORKERS) return
        if (delta < 0 && now == 0) return
        setVar(bar.varbit, now + delta)
    }

    private suspend fun ProtectedAccess.deposit() {
        val carried = invTotal(inv, MmObjs.coins)
        if (carried <= 0) {
            mesbox("You aren't carrying any coins.")
            openManage()
            return
        }
        val asked = countDialog("You are carrying ${"%,d".format(carried)} coins. Enter an amount to deposit in the coffers.")
        val coffers = player.vars[MmVarBits.coffers]
        val amount = minOf(asked, carried, MAX_COFFERS - coffers)
        if (asked > 0 && amount <= 0) {
            mesbox("The coffers can't hold any more coins.") // Authored (not Wiki): 5,000,000 before Royal Trouble.
        } else if (amount > 0) {
            invDel(inv, MmObjs.coins, amount)
            setVar(MmVarBits.coffers, coffers + amount)
            mesbox("Added ${"%,d".format(amount)} coins to the coffers.")
        }
        openManage()
    }

    private suspend fun ProtectedAccess.withdraw() {
        val coffers = player.vars[MmVarBits.coffers]
        if (coffers <= 0) {
            mesbox("There are no coins to withdraw.")
            openManage()
            return
        }
        val asked = countDialog("The coffers contain ${"%,d".format(coffers)} coins. Enter an amount to withdraw from the coffers.")
        val room = if (MmObjs.coins in inv || inv.freeSpace() > 0) Int.MAX_VALUE - invTotal(inv, MmObjs.coins) else 0
        val amount = minOf(asked, coffers, room)
        if (asked > 0 && amount <= 0) {
            mes("You don't have enough inventory space.")
        } else if (amount > 0) {
            setVar(MmVarBits.coffers, coffers - amount)
            invAdd(inv, MmObjs.coins, amount)
            mesbox("Withdrew ${"%,d".format(amount)} coins.")
        }
        openManage()
    }

    /* Subjects */

    private suspend fun ProtectedAccess.checkApproval(npc: Npc) {
        visit(player)
        startDialogue(npc) {
            if (player.questState(THRONE_OF_MISCELLANIA) < SIGNED) {
                chatNpc(confused, "Who are you again?") // Wiki: Lumberjack Leif's; the others have none recorded.
                return@startDialogue
            }
            chatPlayer(quiz, "Can you tell me how the kingdom approves of me?")
            chatNpc(neutral, "${player.approvalPercent}% of people approve of you.")
        }
    }

    private suspend fun ProtectedAccess.talkSubject(npc: Npc, lines: Pair<String, String>) {
        visit(player)
        val ruler = player.ruler()
        startDialogue(npc) {
            chatNpc(neutral, if (ruler) "Good day, Your Royal Highness." else "Hello.")
            chatPlayer(quiz, "Good day. What are you doing?")
            chatNpc(neutral, lines.first)
            chatPlayer(neutral, "Good luck with that.")
            chatNpc(happy, if (ruler) "Thank you, Your Royal Highness." else lines.second)
        }
    }

    private suspend fun ProtectedAccess.talkFrodi(npc: Npc) {
        visit(player)
        startDialogue(npc) {
            chatNpc(neutral, "Good day, Your Royal Highness.")
            chatPlayer(quiz, "Good day. What are you doing?")
            chatNpc(neutral, "You know very well what I'm doing, Your Royal Highness.")
            chatPlayer(laugh, "Just teasing!")
        }
    }

    private suspend fun ProtectedAccess.talkGunnhild(npc: Npc) {
        visit(player)
        val ruler = player.ruler()
        var bought: ObjType? = null
        startDialogue(npc) {
            if (ruler) chatPlayer(neutral, "Hello there.")
            chatNpc(neutral, if (ruler) "Good day, Your Royal Highness." else "Hello.")
            chatPlayer(quiz, "Good day. What are you doing?")
            chatNpc(neutral, "I'm weeding this herb garden. It's hard work! I also sell a few gardening supplies.")
            val sale = choice2("Good luck with that.", false, "What do you have for sale?", true)
            if (!sale) {
                chatPlayer(neutral, "Good luck with that.")
                chatNpc(happy, if (ruler) "Thank you, Your Royal Highness." else "Thanks.")
                return@startDialogue
            }
            chatPlayer(quiz, "What do you have for sale?")
            chatNpc(
                neutral,
                if (ruler) {
                    "At the moment I'm selling garden rakes and iron sickles. If you'd like one, Your Royal Highness,"
                } else {
                    "At the moment I'm selling garden rakes and iron sickles. They're 15gp each, if you'd like one?"
                },
            )
            when (
                choice4(
                    "I'd like a rake, please.",
                    1,
                    "I'd like an iron sickle, please.",
                    2,
                    "What are iron sickles for?",
                    3,
                    "No, thank you.",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(neutral, "I'd like a rake, please.")
                    bought = MmObjs.rake
                }
                2 -> {
                    chatPlayer(neutral, "I'd like an iron sickle, please.")
                    bought = MmObjs.iron_sickle
                }
                3 -> {
                    chatPlayer(quiz, "What are iron sickles for?")
                    chatNpc(
                        neutral,
                        if (ruler) {
                            "I can't think of anything just now. But you can buy one if you like, Your Highness!"
                        } else {
                            "I can't think of anything just now. But you can buy one if you like!"
                        },
                    )
                }
                else -> chatPlayer(neutral, "No, thank you.")
            }
        }
        val item = bought ?: return
        if (invTotal(inv, MmObjs.coins) < TOOL_PRICE) {
            mes("You don't have enough coins.") // Authored (not Wiki).
            return
        }
        if (inv.freeSpace() <= 0) {
            mes("You don't have enough inventory space.")
            return
        }
        invDel(inv, MmObjs.coins, TOOL_PRICE)
        invAdd(inv, item)
        startDialogue(npc) { chatNpc(happy, "Thank you! Here you go.") }
        if (ruler && random.of(10) == 0) changeApproval(player, 1, MmNpcs.gunnhild)
    }

    private suspend fun ProtectedAccess.giveGem(npc: Npc, gem: ObjType) {
        if (!player.ruler()) {
            mes("Nothing interesting happens.")
            return
        }
        visit(player)
        invDel(inv, gem, 1)
        changeApproval(player, 2, MmNpcs.magnus)
        if (player.vars[TomVarBits.approval] >= METER_MAX) npc.say("Thanks!")
    }

    /* The castle's herb and flax plots */

    private suspend fun ProtectedAccess.rake() {
        val flaxSide = player.coords.z >= FLAX_MIN_Z
        val patch = if (flaxSide) MmVarBits.flax_patch else MmVarBits.herb_patch
        if (statBase(stats.farming) < RAKE_LEVEL) {
            mes("You need a Farming level of $RAKE_LEVEL to rake this patch.") // Authored (not Wiki).
            return
        }
        if (!carries(MmObjs.rake)) {
            mes("You need a rake to weed a farming patch.")
            return
        }
        while (player.vars[patch] < CLEARED) {
            anim(MmSeqs.rake)
            delay(RAKE_TICKS)
            setVar(patch, player.vars[patch] + 1)
            invAddOrDrop(objRepo, MmObjs.weeds)
            statAdvance(stats.farming, RAKE_XP * xpMods.get(player, stats.farming))
            if (player.ruler()) {
                visit(player)
                changeApproval(player, 1, MmNpcs.gunnhild)
            }
            softTimer(MmTimers.weeds, REGROW_TICKS)
        }
        resetAnim()
    }

    private fun regrow(player: Player) {
        var weedy = false
        for (patch in listOf(MmVarBits.flax_patch, MmVarBits.herb_patch)) {
            val stage = player.vars[patch]
            if (stage > 0) player.setVar(patch, stage - 1)
            if (stage > 1) weedy = true
        }
        if (weedy) player.softTimer(MmTimers.weeds, REGROW_TICKS)
    }

    /* Helpers */

    private fun Player.setVar(varbit: VarBitType, value: Int) = VarPlayerIntMapSetter.set(this, varbit, value)

    private fun Player.setVar(varp: org.rsmod.game.type.varp.VarpType, value: Int) = VarPlayerIntMapSetter.set(this, varp, value)

    private fun ProtectedAccess.setVar(varbit: VarBitType, value: Int) = player.setVar(varbit, value)

    private fun CoordGrid.chebyshev(other: CoordGrid): Int = maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

    private class Bar(val varbit: VarBitType, val up: ComponentType, val down: ComponentType)

    companion object {
        private const val SIGNED = 90
        private const val METER_MAX = 127
        private const val MIN_APPROVAL = 32 // 25%
        private const val DECAY_BASE = 160 // before Royal Trouble (Module: favourSubtraction)
        private const val MAX_PAY = 50_000
        private const val MAX_COFFERS = 5_000_000
        private const val MAX_POINTS = 262_143
        private const val MAX_WORKERS = 10
        private const val PAUSE_DAYS = 30
        private const val DAY_MASK = 0xFFFF
        private const val KILLED_FLAG = 1 shl 16
        private const val MARRIED_BIT = 1 shl 5 // ThroneOfMiscellania MARRIED
        private const val TOOL_PRICE = 15
        private const val RAKE_LEVEL = 10
        private const val RAKE_TICKS = 4
        private const val RAKE_XP = 0.1 // Wiki: raking here gives 0.1 xp, not 4
        private const val CLEARED = 3
        private const val REGROW_TICKS = 100
        private const val FLAX_MIN_Z = 3851 // flax plot 2524-2527 x 3852-3854; herb plot at 2526,3848
        private const val STOREROOMS_FULL =
            "The storerooms are full, your Highness. You should talk to Advisor Ghrim to collect what we've gathered for you."

        private val MINER_LINES = "I'm mining coal. It's pretty tough going." to "Thanks."
        private val LUMBERJACK_LINES = "I'm cutting down maple trees for their wood. It's a living." to "Thanks."

        private val MANAGE_LINES =
            listOf(
                "Your loyal subjects work hard to collect resources for you. Every day they bring what they have collected to the " +
                    "castle. The resources which they collect are coal from the rocks to the north, maple logs from the trees",
                "to the east, herbs from the garden just outside the castle, and tuna and swordfish fished at the port to the south. " +
                    "They are paid from the money in the coffers; each day, one-tenth of the money in the coffers is",
                "distributed to them. A maximum of 50k is paid to your subjects and the coffers can store up to 5 million gp. " +
                    "Another thing which affects the amounts of resources collected is your approval rating. The more your",
                "subjects love you, the more they will be motivated to work hard. King Vargas would often go and help out his " +
                    "subjects in their daily tasks, when he was still able to do so, and they loved him dearly for it. Finally, you",
                "can choose how much of their efforts your subjects devote to each resource; of course, the harder they work at " +
                    "collecting one, the less time they have to spend collecting the others.",
            )

        /** Miscellania itself (region 39_60 and its pier east to 2589), as the quest counts it. */
        fun onMiscellania(c: CoordGrid): Boolean = c.z / 64 == 60 && c.x >= 39 * 64 && c.x < 2590

        /** Both islands (Miscellania and Etceteria): regions 39_60 and 40_60. */
        fun onIslands(c: CoordGrid): Boolean = c.z / 64 == 60 && c.x >= 39 * 64 && c.x < 41 * 64
    }
}

internal object MmNpcs : NpcReferences() {
    val ghrim_2ops = find("misc_advisor_ghrim_2ops")
    val magnus = find("misc_miner")
    val leif = find("misc_lumberjack")
    val frodi = find("misc_fisherman")
    val gunnhild = find("misc_gardener")
    val subjects = listOf(magnus, leif, frodi, gunnhild)
    val citizens =
        listOf(
            find("misc_man_1"),
            find("misc_man_2"),
            find("misc_man_3"),
            find("misc_man_4"),
            find("misc_man_5"),
            find("misc_man_6"),
            find("misc_man_7"),
            find("misc_woman_1"),
            find("misc_woman_2"),
            find("misc_woman_3"),
            find("misc_woman_4"),
            find("misc_woman_5"),
            find("misc_woman_6"),
            find("misc_fish_monger"),
            find("misc_veg_monger"),
            find("misc_sailor"),
            find("misc_farmer"),
            magnus,
            leif,
            frodi,
            gunnhild,
        )
}

internal object MmObjs : ObjReferences() {
    val coins = find("coins")
    val rake = find("rake")
    val iron_sickle = find("iron_sickle")
    val weeds = find("weeds")
    val maple_logs = find("maple_logs")
    val coal = find("coal")
    val raw_tuna = find("raw_tuna")
    val raw_swordfish = find("raw_swordfish")
    val tuna = find("tuna")
    val swordfish = find("swordfish")
    val flax = find("flax")
    val uncut_sapphire = find("uncut_sapphire")
    val uncut_emerald = find("uncut_emerald")
    val uncut_ruby = find("uncut_ruby")
    val uncut_diamond = find("uncut_diamond")
    val gems =
        listOf(
            find("uncut_opal"),
            find("uncut_jade"),
            find("uncut_red_topaz"),
            uncut_sapphire,
            uncut_emerald,
            uncut_ruby,
            uncut_diamond,
            find("uncut_dragonstone"),
        )
    val casket = find("casket")
    val fremennik_boots = find("vikingboots")
    val fremennik_gloves = find("vikinggloves")
    val tooth_half = find("keyhalf1")
    val loop_half = find("keyhalf2")
    val clue_easy = find("trail_clue_easy_simple001")
    val nest_seeds = find("bird_nest_seeds")
    val nest_ring = find("bird_nest_ring")
    val nest_green = find("bird_nest_egg_green")
    val nest_blue = find("bird_nest_egg_blue")
    val nest_red = find("bird_nest_egg_red")
    val ranarr_seed = find("ranarr_seed")
}

/** Module:Miscellania calculator rate tables (weights out of each table's total). */
internal object MmTables {
    private fun o(name: String): ObjType = MmTableObjs.byName.getValue(name)

    val nests by lazy {
        listOf(MmObjs.nest_seeds to 65, MmObjs.nest_ring to 32, MmObjs.nest_green to 1, MmObjs.nest_blue to 1, MmObjs.nest_red to 1)
    }
    val gems by lazy {
        listOf(MmObjs.uncut_sapphire to 32, MmObjs.uncut_emerald to 16, MmObjs.uncut_ruby to 8, MmObjs.uncut_diamond to 2)
    }
    val fishing by lazy {
        listOf(
            MmObjs.uncut_sapphire to 32,
            MmObjs.uncut_emerald to 16,
            MmObjs.uncut_ruby to 8,
            MmObjs.uncut_diamond to 2,
            MmObjs.casket to 32,
            MmObjs.fremennik_boots to 4,
            MmObjs.fremennik_gloves to 4,
            MmObjs.loop_half to 1,
            MmObjs.tooth_half to 1,
            MmObjs.clue_easy to 4,
        )
    }
    val herbs by lazy {
        listOf(
            o("unidentified_tarromin") to 10,
            o("unidentified_harralander") to 9,
            o("unidentified_irit") to 6,
            o("unidentified_avantoe") to 6,
            o("unidentified_ranarr") to 3,
            o("unidentified_kwuarm") to 3,
            o("unidentified_cadantine") to 3,
            o("unidentified_dwarf_weed") to 3,
            o("unidentified_lantadyme") to 3,
        )
    }
    val seeds by lazy {
        listOf(
            o("guam_seed") to 320,
            o("marrentill_seed") to 218,
            o("tarromin_seed") to 149,
            o("harralander_seed") to 101,
            MmObjs.ranarr_seed to 69,
            o("toadflax_seed") to 47,
            o("irit_seed") to 32,
            o("avantoe_seed") to 22,
            o("kwuarm_seed") to 15,
            o("snapdragon_seed") to 10,
            o("cadantine_seed") to 7,
            o("lantadyme_seed") to 5,
            o("dwarf_weed_seed") to 3,
            o("torstol_seed") to 2,
        )
    }
}

internal object MmTableObjs : ObjReferences() {
    private val names =
        listOf(
            "unidentified_tarromin",
            "unidentified_harralander",
            "unidentified_irit",
            "unidentified_avantoe",
            "unidentified_ranarr",
            "unidentified_kwuarm",
            "unidentified_cadantine",
            "unidentified_dwarf_weed",
            "unidentified_lantadyme",
            "guam_seed",
            "marrentill_seed",
            "tarromin_seed",
            "harralander_seed",
            "toadflax_seed",
            "irit_seed",
            "avantoe_seed",
            "kwuarm_seed",
            "snapdragon_seed",
            "cadantine_seed",
            "lantadyme_seed",
            "dwarf_weed_seed",
            "torstol_seed",
        )
    val byName: Map<String, ObjType> = names.associateWith { find(it) }
}

internal object MmVarBits : VarBitReferences() {
    val coffers = find("misc_coffers")
    val wood = find("misc_points_wood")
    val herb = find("misc_points_herb")
    val fish = find("misc_points_fish")
    val mine = find("misc_points_mine")
    val herbs_or_flax = find("misc_herbs_or_flax")
    val cooked = find("misc_cooked")
    val points = find("misc_restotal_lowbits")
    val flax_patch = find("misc_flax_multivar")
    val herb_patch = find("misc_herb_multivar")
}

internal object MmVarps : VarpReferences() {
    /** Server varp (65590): the last UTC epoch day the kingdom was run for. */
    val day = find("misc_kingdom_day")

    /** Server varp (65591): the last UTC epoch day on the islands (low 16 bits); bit 16 = a citizen killed. */
    val visit = find("misc_kingdom_visit")
}

internal object MmVarpBuilds : VarpBuilder() {
    init {
        build("misc_kingdom_day")
        build("misc_kingdom_visit")
    }
}

internal object MmTimers : TimerReferences() {
    /** Custom timer (65592): the castle weed plots grow back a stage. */
    val weeds = find("misc_weeds_regrow")
}

internal object MmInterfaces : InterfaceReferences() {
    val manage = find("misc_both_manage")
    val collection = find("misc_collection")
}

internal object MmInvs : InvReferences() {
    val collected = find("misc_resources_collected")
}

internal object MmComponents : ComponentReferences() {
    val mining_up = find("misc_both_manage:miscb_if_mining_up")
    val mining_down = find("misc_both_manage:miscb_if_mining_down")
    val herbs_up = find("misc_both_manage:miscb_if_herbs_up")
    val herbs_down = find("misc_both_manage:miscb_if_herbs_down")
    val wood_up = find("misc_both_manage:miscb_if_wood_up")
    val wood_down = find("misc_both_manage:miscb_if_wood_down")
    val fishing_up = find("misc_both_manage:miscb_if_fishing_up")
    val fishing_down = find("misc_both_manage:miscb_if_fishing_down")
    val herbs_chooseherb = find("misc_both_manage:miscb_if_herbs_chooseherb")
    val herbs_chooseflax = find("misc_both_manage:miscb_if_herbs_chooseflax")
    val fishing_cooked = find("misc_both_manage:miscb_if_fishing_cooked")
    val coffers_money = find("misc_both_manage:miscb_if_coffers_money")
    val coffers_deposit = find("misc_both_manage:miscb_if_coffers_deposit")
    val coffers_withdraw = find("misc_both_manage:miscb_if_coffers_withdraw")
}

internal object MmLocs : LocReferences() {
    val weedy =
        listOf(
            find("misc_flax_heavyweeds"),
            find("misc_flax_medweeds"),
            find("misc_flax_lightweeds"),
            find("misc_herb_heavyweeds"),
            find("misc_herb_medweeds"),
            find("misc_herb_lightweeds"),
        )

    /** Etceteria's weedy patch (`misc_weedingpatch_multiloc` 15067): its three "Rake" stages. */
    val etceteria_weedy =
        listOf(
            find("misc_weedingpatch_heavyweeds"),
            find("misc_weedingpatch_medweeds"),
            find("misc_weedingpatch_lightweeds"),
        )
}

internal object MmSeqs : SeqReferences() {
    val rake = find("farming_raking")
}

internal object MmCoords {
    /** The Miscellania market stalls (cache map): fish 2513,3862 + 2519,3866; veg 2517,3862. */
    val stalls = listOf(CoordGrid(2513, 3862, 0), CoordGrid(2519, 3866, 0), CoordGrid(2517, 3862, 0))
}
