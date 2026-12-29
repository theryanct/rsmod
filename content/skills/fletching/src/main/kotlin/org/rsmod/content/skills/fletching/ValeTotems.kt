package org.rsmod.content.skills.fletching

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.fletchingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Vale Totems (OSRS Wiki "Vale Totems", "Template:Vale Totem creation", "Vale offerings", "Vale
 * Totems/Strategies"): the Auburn Valley Fletching minigame. At each of the 8 totem sites a log
 * (and a knife) builds a totem, three carvings must match the three animal spirits at the site,
 * then four fletched decorations of the same wood finish it. Ents visit finished totems, leave
 * offerings and wear the totem down until it collapses. Claimed vale offerings are rummaged 100 at
 * a time for one research point and one roll of the Wiki loot table.
 *
 * All state is per player in the cache varps ent_totems_site_N_a/b (saved, transmitted), so the
 * site multilocs show the player's own totem. Ops bind once per shared child loc and work out the
 * site from the base loc ([org.rsmod.api.player.events.interact.LocEvents.Op.loc]).
 *
 * Simplified (see ~/code/rsmod-vale-totems-notes.md): the spirit npcs are not spawned, so the
 * spirits are named in the carve menu; spirits are rolled when a totem is built and kept until it
 * collapses; one soft timer visits every finished totem each 80 ticks; no ent trails, admiring,
 * Construction xp or Vale Research Exchange (no shop interface in the cache syms).
 *
 * The Vale Totems miniquest (content/quests ValeTotemsMiniquest, varbit `ent_totems_intro`, complete 100) gates
 * the totems (Wiki: the miniquest gives "access to the minigame"). Its steps at the intro site (site 1, north of
 * Ranulph) run here while it is 30-99: building needs no knife, carving and decorating wait for Ranulph's and
 * Isadora's chats (`ent_totems_carve_chat` / `_decorate_chat`), a wrong animal is refused, and at 50 the
 * offerings give 100 vale offerings and move it to 60. Ents don't visit site 1 before it is complete. A player
 * who used the totems before the gate (intro 0 with any totem progress, research points, offerings or a
 * Vale Totems collection log item) keeps using them.
 */
class ValeTotems
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
) : PluginScript() {
    /** Wiki "Template:Vale Totem creation" and the offerings table on "Vale Totems". */
    private class Wood(
        val name: String,
        val logs: ObjType,
        val level: Int,
        val actionXp: Double,
        val decorationXp: Double,
        val visits: Int,
        val offerings: IntArray,
        val decorations: List<Pair<ObjType, Int>>,
    )

    private class Site(
        val base: VarBitType,
        val carved: VarBitType,
        val parts: List<VarBitType>,
        val decorations: VarBitType,
        val animals: List<VarBitType>,
        val decay: VarBitType,
        val points: VarBitType,
        val spirits: List<VarBitType>,
    )

    private val woods by lazy {
        listOf(
            Wood("Oak", VtObjs.oak_logs, 20, 12.5, 51.2, 2, intArrayOf(2, 4, 6, 8, 10), decos("oak", 20, 25, 27, 24)),
            Wood("Willow", VtObjs.willow_logs, 35, 31.7, 126.9, 3, intArrayOf(2, 4, 6, 8, 10), decos("willow", 35, 40, 42, 39)),
            Wood("Maple", VtObjs.maple_logs, 50, 50.8, 201.0, 4, intArrayOf(2, 4, 6, 8, 10), decos("maple", 50, 55, 57, 54)),
            Wood("Yew", VtObjs.yew_logs, 65, 82.6, 326.2, 5, intArrayOf(3, 5, 8, 10, 13), decos("yew", 65, 70, 72, 69)),
            Wood("Magic", VtObjs.magic_logs, 80, 156.1, 619.8, 6, intArrayOf(3, 6, 9, 12, 15), decos("magic", 80, 85, 87, 78)),
            Wood(
                "Redwood", VtObjs.redwood_logs, 90, 221.3, 725.5, 7, intArrayOf(3, 6, 9, 12, 15),
                listOf(VtObjs.redwood_hiking_staff to 90, VtObjs.redwood_shield to 92),
            ),
        )
    }

    private fun decos(wood: String, short: Int, long: Int, shield: Int, stock: Int): List<Pair<ObjType, Int>> {
        val d = VtObjs.decorations.getValue(wood)
        return listOf(d[0] to short, d[1] to short, d[2] to long, d[3] to long, d[4] to shield, d[5] to stock)
    }

    private val sites by lazy {
        (0 until SITES).map { i ->
            Site(
                base = VtVarBits.base[i],
                carved = VtVarBits.carved[i],
                parts = listOf(VtVarBits.low[i], VtVarBits.mid[i], VtVarBits.top[i]),
                decorations = VtVarBits.decorations[i],
                animals = VtVarBits.animals[i],
                decay = VtVarBits.decay[i],
                points = VtVarBits.points[i],
                spirits = VtVarBits.spirits[i],
            )
        }
    }

    /** Base loc id (every site's base, low, mid, top and offerings multiloc) to site index. */
    private val siteByBase: Map<Int, Int> by lazy {
        buildMap { VtLocs.siteBases.forEachIndexed { i, bases -> bases.forEach { put(it.id, i) } } }
    }

    override fun ScriptContext.startup() {
        bindLoc(VtLocs.site_none, 1) { build(it) }
        for (type in VtLocs.carvable) bindLoc(type, 1) { carve(it) }
        for (type in VtLocs.carved_bases) bindLoc(type, 1) { decorate(it) }
        for (type in VtLocs.offerings) {
            bindLoc(type, 1) { claim(it) }
            bindLoc(type, 3) { inspect(it) }
        }
        onOpHeldLabel(objTypes, VtObjs.vale_offerings, "Rummage") { rummage(1) }
        onOpHeldLabel(objTypes, VtObjs.vale_offerings, "Hasty-rummage") { rummage(HASTY_ROLLS) }
        onOpHeldLabel(objTypes, VtObjs.vale_offerings, "Inspect") { inspectOfferings() }
        onOpNpc3(VtNpcs.ranulph_trade) { trade() }
        onPlayerSoftTimer(VtTimers.visit) { visit(player) }
        onPlayerQueueWithArgs<DecorateJob>(VtQueues.decorate) { decorateOne(it.args) }
        onPlayerLogin { if (activeSites(player) > 0) player.softTimer(VtTimers.visit, VISIT_TICKS) }
    }

    private fun ScriptContext.bindLoc(type: LocType, op: Int, action: suspend ProtectedAccess.(BoundLocInfo) -> Unit) {
        if (isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action(it.loc) }
            3 -> onOpLoc3(type) { action(it.loc) }
        }
    }

    /* State helpers. */

    private fun siteOf(loc: BoundLocInfo): Site? = siteByBase[loc.id]?.let { sites[it] }

    private fun Player.bit(varbit: VarBitType): Int = vars[varbit]

    private fun Player.setBit(varbit: VarBitType, value: Int) = VarPlayerIntMapSetter.set(this, varbit, value)

    private fun Player.wood(site: Site): Wood? = woods.getOrNull(bit(site.base) - 1)

    private fun Player.isFinished(site: Site): Boolean = bit(site.base) != 0 && bit(site.carved) == 1

    private fun activeSites(player: Player): Int = sites.count { player.isFinished(it) }

    private fun Player.activeSpirits(site: Site): List<Int> = (0 until ANIMALS).filter { bit(site.spirits[it]) == 1 }

    /** Carvings that don't match a distinct active spirit (Wiki: -25% xp per wrong animal). */
    private fun Player.wrongCarvings(site: Site): Int {
        val open = activeSpirits(site).toMutableList()
        var wrong = 0
        for (part in site.animals) {
            val animal = bit(part) - 1
            if (!open.remove(animal)) wrong++
        }
        return wrong
    }

    private fun spiritNames(indices: List<Int>): String {
        val names = indices.map { ANIMAL_NAMES[it].lowercase() }
        if (names.size < 2) return names.firstOrNull() ?: "none"
        return names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    private fun ProtectedAccess.hasKnife(): Boolean = player.hasTool(VtObjs.knife) || player.hasTool(VtObjs.fletching_knife)

    private fun ProtectedAccess.fletchXp(xp: Double) = statAdvance(stats.fletching, xp * xpMods.get(player, stats.fletching))

    /* Build: one log on an empty site. */

    private suspend fun ProtectedAccess.build(loc: BoundLocInfo) {
        val site = siteOf(loc) ?: return
        if (!allowed(site)) return
        if (player.bit(site.base) != 0) return
        if (inIntro(site)) {
            introBuild(site)
            return
        }
        if (player.bit(site.points) >= OFFERING_SOFT_CAP) {
            mes("You should take some of the offerings already here before building a new totem.")
            return
        }
        if (!hasKnife()) {
            mes("You need a knife to build a totem.") // Authored (Wiki: a knife is required).
            return
        }
        val held = woods.filter { invTotal(inv, it.logs) > 0 }
        if (held.isEmpty()) {
            mes("You need some logs to build a totem.") // Authored.
            return
        }
        // Authored: the best wood the player has the level for (the Wiki doesn't give the choice).
        val wood = held.lastOrNull { player.fletchingLvl >= it.level }
        if (wood == null) {
            mes("You need a Fletching level of ${held.first().level} to build a ${held.first().name.lowercase()} totem.")
            return
        }
        if (invDel(inv, wood.logs, 1).failure) return
        anim(VtSeqs.fletching)
        delay(2)
        val index = woods.indexOf(wood) + 1
        player.setBit(site.carved, 0)
        player.setBit(site.base, index)
        for (part in site.parts) player.setBit(part, index)
        for (animal in site.animals) player.setBit(animal, 0)
        player.setBit(site.decorations, 0)
        player.setBit(site.decay, wood.visits)
        if (player.activeSpirits(site).size != SPIRITS) rollSpirits(player, site)
        player.runEnergy = (player.runEnergy + constants.run_max_energy * 15 / 100).coerceAtMost(constants.run_max_energy)
        fletchXp(wood.actionXp)
        mes("You build a ${wood.name.lowercase()} totem.") // Authored.
    }

    private fun rollSpirits(player: Player, site: Site) {
        val pool = (0 until ANIMALS).toMutableList()
        val picked = HashSet<Int>()
        repeat(SPIRITS) { picked += pool.removeAt(random.of(pool.size)) }
        for (i in 0 until ANIMALS) player.setBit(site.spirits[i], if (i in picked) 1 else 0)
    }

    /* Carve: the three sections, each one animal chosen from the five. */

    private suspend fun ProtectedAccess.carve(loc: BoundLocInfo) {
        val site = siteOf(loc) ?: return
        if (!allowed(site)) return
        val wood = player.wood(site) ?: return
        val intro = inIntro(site)
        if (intro && player.bit(VtVarBits.carve_chat) == 0) {
            mesbox("You're not quite sure how to carve the totem. Ranulph and Isadora might be able to help.")
            return
        }
        if (!hasKnife()) {
            mes("You need a knife to carve the totem.") // Authored.
            return
        }
        while (true) {
            val section = site.parts.indexOfFirst { player.bit(it) in 1..6 }
            if (section < 0) break
            val spirits = player.activeSpirits(site)
            var animal = -1
            startDialogue {
                animal =
                    choice5(
                        ANIMAL_NAMES[0], 0,
                        ANIMAL_NAMES[1], 1,
                        ANIMAL_NAMES[2], 2,
                        ANIMAL_NAMES[3], 3,
                        ANIMAL_NAMES[4], 4,
                        title = "Spirits nearby: ${spiritNames(spirits)}",
                    )
            }
            if (animal !in 0 until ANIMALS) return
            if (intro && animal !in spirits) {
                startDialogue {
                    chatNpcSpecific("Isadora", VtNpcs.isadora, neutral, "That's not right!")
                    chatNpcSpecific(
                        "Ranulph",
                        VtNpcs.ranulph,
                        neutral,
                        "Remember, you need to make carvings of the animal spirits that are currently in this area.",
                    )
                }
                return
            }
            anim(VtSeqs.fletching)
            weakDelay(2)
            // The site may have changed while the menu was open (another click, a collapse).
            if (player.bit(site.parts[section]) !in 1..6 || player.wood(site) != wood) return
            player.setBit(site.parts[section], ANIMAL_PART_OFFSET + animal)
            player.setBit(site.animals[section], animal + 1)
            fletchXp(wood.actionXp)
        }
        if (player.bit(site.carved) == 1) return
        if (intro) {
            player.setBit(site.carved, 1)
            mesbox("You finish carving the totem, but it still seems to be missing something. Ranulph and Isadora might know what to do next.")
            return
        }
        val wasActive = activeSites(player)
        player.setBit(site.carved, 1)
        val wrong = player.wrongCarvings(site)
        if (wrong == 0) {
            mes("The spirits seem pleased with your carvings.") // Authored.
        } else {
            mes("The spirits don't recognise ${if (wrong == 1) "one of your carvings" else "$wrong of your carvings"}.") // Authored.
        }
        if (wasActive == 0) player.softTimer(VtTimers.visit, VISIT_TICKS)
    }

    /* Decorate: four fletched items of the totem's wood, first held type first. */

    private suspend fun ProtectedAccess.decorate(loc: BoundLocInfo) {
        val site = siteOf(loc) ?: return
        if (!allowed(site)) return
        val wood = player.wood(site) ?: return
        if (inIntro(site) && !introCanDecorate(site, wood)) return
        decorateNext(site, wood, preferred = null)
    }

    /**
     * Starts the next decoration (anim now, placed 2 ticks later by [decorateOne]) until the totem
     * has [MAX_DECORATIONS]. A weak queue, so a walk or any click stops it.
     */
    private fun ProtectedAccess.decorateNext(site: Site, wood: Wood, preferred: ObjType?) {
        if (player.bit(site.decorations) >= MAX_DECORATIONS) return
        val usable = wood.decorations.filter { player.fletchingLvl >= it.second }.map { it.first }
        val item =
            preferred?.takeIf { invTotal(inv, it) > 0 }
                ?: inv.objs.firstNotNullOfOrNull { o -> usable.firstOrNull { it.id == o?.id } }
        if (item == null) {
            if (preferred == null) {
                val names = wood.decorations.joinToString(", ") { objTypes[it.first].name.lowercase() }
                mes("You need a ${wood.name.lowercase()} decoration you can use to decorate this totem: $names.") // Authored.
            }
            return
        }
        anim(VtSeqs.fletching)
        // Authored (not Wiki) as the decoration's tick: Wiki "Vale Totems" (read 12-29) states none. Its Creation
        // infobox says "Ticks 2 (1.2s)" without naming the action (rsmod-backlog#1228).
        weakQueue(VtQueues.decorate, 2, DecorateJob(site, wood, item))
    }

    private suspend fun ProtectedAccess.decorateOne(job: DecorateJob) {
        val site = job.site
        val wood = job.wood
        if (player.wood(site) != wood || player.bit(site.decorations) >= MAX_DECORATIONS) return
        if (invDel(inv, job.item, 1).failure) return
        player.setBit(site.decorations, player.bit(site.decorations) + 1)
        val wrong = player.wrongCarvings(site)
        fletchXp(wood.decorationXp * (1.0 - WRONG_PENALTY * wrong))
        if (inIntro(site) && player.bit(site.decorations) >= MAX_DECORATIONS) {
            // Quest Helper valetotems: 40 is "talk to Isadora after decorating the totem".
            player.setBit(VtVarBits.intro, INTRO_DECORATED)
            startDialogue {
                mesbox("You add the final decoration to the totem.")
                chatPlayer(neutral, "There we go! I's say that's the totem finished!")
            }
            return
        }
        decorateNext(site, wood, preferred = job.item)
    }

    private class DecorateJob(val site: Site, val wood: Wood, val item: ObjType)

    /* Ents: every 80 ticks each finished totem gets one visit. */

    private fun visit(player: Player) {
        for (site in sites) {
            if (!player.isFinished(site)) continue
            if (site === sites[INTRO_SITE] && player.bit(VtVarBits.intro) < INTRO_COMPLETE) continue
            val wood = player.wood(site) ?: continue
            val decorations = player.bit(site.decorations).coerceIn(0, MAX_DECORATIONS)
            val wrong = player.wrongCarvings(site)
            // Authored: the Wiki only says "significantly fewer"; use the -25% per wrong animal xp rule.
            val left = (wood.offerings[decorations] * (1.0 - WRONG_PENALTY * wrong)).toInt().coerceAtLeast(1)
            player.setBit(site.points, (player.bit(site.points) + left).coerceAtMost(MAX_POINTS))
            val decay = player.bit(site.decay) - 1
            if (decay <= 0) {
                collapse(player, site)
                player.mes("One of your ${wood.name.lowercase()} totems has collapsed.") // Authored.
            } else {
                player.setBit(site.decay, decay)
            }
        }
        if (activeSites(player) == 0) player.clearSoftTimer(VtTimers.visit)
    }

    private fun collapse(player: Player, site: Site) {
        player.setBit(site.carved, 0)
        player.setBit(site.base, 0)
        for (part in site.parts) player.setBit(part, 0)
        for (animal in site.animals) player.setBit(animal, 0)
        player.setBit(site.decorations, 0)
        player.setBit(site.decay, 0)
        for (spirit in site.spirits) player.setBit(spirit, 0)
    }

    /* Offerings pile. */

    private suspend fun ProtectedAccess.claim(loc: BoundLocInfo) {
        val site = siteOf(loc) ?: return
        if (!allowed(site)) return
        if (inIntro(site)) {
            introClaim(site)
            return
        }
        val points = player.bit(site.points)
        if (points <= 0) return
        val offerings = player.minigamePoints(points)
        if (invAdd(inv, VtObjs.vale_offerings, offerings).failure) {
            mes("You don't have enough inventory space.")
            return
        }
        player.setBit(site.points, 0)
        mes("You claim ${"%,d".format(offerings)} vale offerings.") // Authored.
    }

    /* The Vale Totems miniquest: its gate and its steps at the intro site. */

    /**
     * Whether the player may use [site]: after the miniquest; at the intro site during it (30-99); before it
     * (0) only with evidence of earlier use. Otherwise an Authored (not Wiki) refusal naming the miniquest.
     */
    private fun ProtectedAccess.allowed(site: Site): Boolean {
        val intro = player.bit(VtVarBits.intro)
        val ok =
            when {
                intro >= INTRO_COMPLETE -> true
                intro >= INTRO_STARTED -> site === sites[INTRO_SITE]
                else -> usedBefore()
            }
        if (!ok) mes("You need to complete the Vale Totems miniquest to use the totems.") // Authored (not Wiki).
        return ok
    }

    /** Totem use from before the gate: any site's progress, research points, offerings, or a Vale Totems log item. */
    private fun ProtectedAccess.usedBefore(): Boolean =
        VtVarps.sites.any { player.vars[it] != 0 } ||
            player.vars[VtVarps.research_points] > 0 ||
            invTotal(inv, VtObjs.vale_offerings) > 0 ||
            invTotal(bank, VtObjs.vale_offerings) > 0 ||
            VtObjs.logged.any { (player.collectionLog.obtained[it.id] ?: 0) > 0 }

    private fun ProtectedAccess.inIntro(site: Site): Boolean =
        site === sites[INTRO_SITE] && player.bit(VtVarBits.intro) in INTRO_STARTED until INTRO_COMPLETE

    /** Transcript "Fixing the totem": any logs (oak or better), no knife. */
    private suspend fun ProtectedAccess.introBuild(site: Site) {
        val wood = woods.lastOrNull { invTotal(inv, it.logs) > 0 && player.fletchingLvl >= it.level }
        if (wood == null) {
            mesbox("You don't have any logs to build a totem with.")
            return
        }
        if (invDel(inv, wood.logs, 1).failure) return
        anim(VtSeqs.fletching)
        delay(2)
        val index = woods.indexOf(wood) + 1
        player.setBit(site.carved, 0)
        player.setBit(site.base, index)
        for (part in site.parts) player.setBit(part, index)
        for (animal in site.animals) player.setBit(animal, 0)
        player.setBit(site.decorations, 0)
        player.setBit(site.decay, wood.visits)
        if (player.activeSpirits(site).size != SPIRITS) rollSpirits(player, site)
        fletchXp(wood.actionXp)
        mesbox("You erect ${if (wood.name == "Oak") "an" else "a"} ${wood.name.lowercase()} totem. It's now ready to be carved. Ranulph and Isadora might be able to tell you how.")
    }

    /** Transcript "Decorating the totem" refusals; true when the minigame's decorating may go on. */
    private suspend fun ProtectedAccess.introCanDecorate(site: Site, wood: Wood): Boolean {
        if (player.bit(site.carved) != 1) return false
        if (player.bit(VtVarBits.decorate_chat) == 0) {
            mesbox("You're not quite sure how to decorate the totem. Ranulph and Isadora might be able to help.")
            return false
        }
        if (player.bit(site.decorations) >= MAX_DECORATIONS) {
            // A totem already finished here before the miniquest (pre-gate use) counts as decorated, else the
            // talk would wait at 30 for a decoration that can't be added.
            if (player.bit(VtVarBits.intro) == INTRO_STARTED) player.setBit(VtVarBits.intro, INTRO_DECORATED)
            mesbox("You have already fully decorated the totem. Ranulph and Isadora might know what to do next.")
            return false
        }
        val usable = wood.decorations.filter { player.fletchingLvl >= it.second }.map { it.first }
        if (usable.any { invTotal(inv, it) > 0 }) return true
        val anyDecoration = woods.any { w -> w.decorations.any { invTotal(inv, it.first) > 0 } }
        if (anyDecoration) {
            mesbox("You may only add decorations which match the wood used to build the totem.")
        } else {
            mesbox("You don't have anything to decorate the totem with.")
        }
        return false
    }

    /** Transcript "Claiming": at 50 the ents' gift is 100 offerings, and the miniquest moves to 60. */
    private suspend fun ProtectedAccess.introClaim(site: Site) {
        if (player.bit(VtVarBits.intro) != INTRO_OFFERINGS) return
        if (invAdd(inv, VtObjs.vale_offerings, INTRO_GIFT).failure) {
            mes("You don't have enough inventory space.")
            return
        }
        player.setBit(site.points, 0)
        player.setBit(VtVarBits.intro, INTRO_CLAIMED)
        mesbox("You collect 100 offerings.")
    }

    private fun ProtectedAccess.inspect(loc: BoundLocInfo) {
        val site = siteOf(loc) ?: return
        mes("There are ${"%,d".format(player.bit(site.points))} offerings here.") // Authored.
    }

    /**
     * Ranulph's Trade (Wiki: the Vale Research Exchange, bought with research points). Its interface isn't in
     * the cache syms, so it says the player's points and that the exchange can't be used yet.
     */
    private fun ProtectedAccess.trade() {
        val points = player.vars[VtVarps.research_points]
        mes("You have ${"%,d".format(points)} research points. The Vale Research Exchange isn't open yet.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.inspectOfferings() {
        val held = invTotal(inv, VtObjs.vale_offerings)
        val points = player.vars[VtVarps.research_points]
        mes("You have ${"%,d".format(held)} vale offerings and ${"%,d".format(points)} research points.") // Authored.
    }

    /** Wiki "Vale offerings": each 100 is one research point and one roll; hasty does 500. */
    private fun ProtectedAccess.rummage(maxRolls: Int) {
        val rolls = minOf(maxRolls, invTotal(inv, VtObjs.vale_offerings) / OFFERINGS_PER_ROLL)
        if (rolls <= 0) {
            mes("You need at least $OFFERINGS_PER_ROLL vale offerings to rummage through.") // Authored.
            return
        }
        if (invDel(inv, VtObjs.vale_offerings, rolls * OFFERINGS_PER_ROLL).failure) return
        VarPlayerIntMapSetter.set(player, VtVarps.research_points, player.vars[VtVarps.research_points] + rolls)
        repeat(rolls) {
            val (obj, count) = roll(player.fletchingLvl)
            invAddOrDrop(objRepo, obj, count)
            publish(CollectionLogObtained(player, objTypes[obj].id, count))
        }
        mes("You rummage through the offerings.") // Authored.
    }

    private fun roll(level: Int): Pair<ObjType, Int> {
        if (random.of(UNIQUE_CHANCE) == 0) {
            val r = random.of(10)
            val unique = if (r < 5) VtObjs.bowstring_spool else if (r < 8) VtObjs.fletching_knife else VtObjs.greenman_mask
            return unique to 1
        }
        var r = random.of(MAIN_WEIGHT)
        for (entry in VtLoot.resources) {
            if (r < entry.weight) return entry.obj to random.of(entry.min, entry.max)
            r -= entry.weight
        }
        if (r < ROOTS_WEIGHT) {
            val root = VtLoot.roots[weighted(VtLoot.roots.map { it.weight })]
            return root.obj to random.of(root.min, root.max)
        }
        r -= ROOTS_WEIGHT
        if (r < NESTS_WEIGHT) {
            val nest = VtLoot.nests[weighted(VtLoot.nests.map { it.weight })]
            return nest.obj to if (level >= 80) 2 else 1
        }
        val bracket = VtLoot.seedWeights.first { level >= it.first }.second
        val seed = VtLoot.seeds[weighted(bracket.toList())]
        return seed.obj to random.of(seed.min, seed.max)
    }

    private fun weighted(weights: List<Int>): Int {
        var r = random.of(weights.sum())
        for ((i, w) in weights.withIndex()) {
            if (r < w) return i
            r -= w
        }
        return weights.lastIndex
    }

    private companion object {
        const val SITES = 8
        const val ANIMALS = 5
        const val SPIRITS = 3
        const val ANIMAL_PART_OFFSET = 10
        const val MAX_DECORATIONS = 4
        const val VISIT_TICKS = 80
        const val WRONG_PENALTY = 0.25
        const val OFFERING_SOFT_CAP = 15_000
        const val MAX_POINTS = 16_383
        const val OFFERINGS_PER_ROLL = 100
        const val HASTY_ROLLS = 5
        const val UNIQUE_CHANCE = 100
        const val MAIN_WEIGHT = 399
        const val ROOTS_WEIGHT = 24
        const val NESTS_WEIGHT = 50
        val ANIMAL_NAMES = listOf("Buffalo", "Jaguar", "Eagle", "Snake", "Scorpion")

        /** `ent_totems_intro` (content/quests ValeTotemsMiniquest): 30 started ... 50 offerings, 60 claimed. */
        const val INTRO_SITE = 0
        const val INTRO_STARTED = 30
        const val INTRO_DECORATED = 40
        const val INTRO_OFFERINGS = 50
        const val INTRO_CLAIMED = 60
        const val INTRO_COMPLETE = 100
        const val INTRO_GIFT = 100
    }
}

internal class VtLootEntry(val obj: ObjType, val min: Int, val max: Int, val weight: Int)

/** Wiki "Vale offerings" loot table, out of 399 after the 1/100 unique pre-roll. */
internal object VtLoot {
    val resources by lazy {
        listOf(
            VtLootEntry(VtObjs.dirty_arrowtips, 26, 32, 80),
            VtLootEntry(VtObjs.ent_branch, 1, 1, 65),
            VtLootEntry(VtObjs.flax_bale, 5, 6, 50),
            VtLootEntry(VtObjs.blessed_bone_shard, 70, 90, 35),
            VtLootEntry(VtObjs.anima_bark, 70, 90, 25),
            VtLootEntry(VtObjs.feather, 400, 500, 15),
        )
    }

    /** 24/399 split 3:3:2:2. */
    val roots by lazy {
        listOf(
            VtLootEntry(VtObjs.magic_roots, 2, 3, 3),
            VtLootEntry(VtObjs.yew_roots, 3, 4, 3),
            VtLootEntry(VtObjs.maple_roots, 3, 4, 2),
            VtLootEntry(VtObjs.willow_roots, 3, 4, 2),
        )
    }

    /** 50/399: seeds 60, ring 32, each egg 1 (out of 100). Authored: the unlisted 5 (clue nests) are seed nests. */
    val nests by lazy {
        listOf(
            VtLootEntry(VtObjs.nest_seeds, 1, 1, 65),
            VtLootEntry(VtObjs.nest_ring, 1, 1, 32),
            VtLootEntry(VtObjs.nest_egg_red, 1, 1, 1),
            VtLootEntry(VtObjs.nest_egg_green, 1, 1, 1),
            VtLootEntry(VtObjs.nest_egg_blue, 1, 1, 1),
        )
    }

    /** 55/399, order matches [seedWeights]. */
    val seeds by lazy {
        listOf(
            VtLootEntry(VtObjs.willow_seed, 1, 2, 0),
            VtLootEntry(VtObjs.maple_seed, 1, 2, 0),
            VtLootEntry(VtObjs.papaya_seed, 1, 2, 0),
            VtLootEntry(VtObjs.yew_seed, 1, 2, 0),
            VtLootEntry(VtObjs.palm_seed, 1, 2, 0),
            VtLootEntry(VtObjs.limpwurt_seed, 3, 6, 0),
            VtLootEntry(VtObjs.acorn, 3, 6, 0),
            VtLootEntry(VtObjs.pineapple_seed, 1, 2, 0),
            VtLootEntry(VtObjs.magic_seed, 1, 2, 0),
            VtLootEntry(VtObjs.dragonfruit_seed, 1, 2, 0),
            VtLootEntry(VtObjs.watermelon_seed, 5, 8, 0),
            VtLootEntry(VtObjs.apple_seed, 1, 2, 0),
            VtLootEntry(VtObjs.cadavaberry_seed, 7, 11, 0),
        )
    }

    /** Wiki drop-log weights per Fletching bracket (highest first). */
    val seedWeights: List<Pair<Int, IntArray>> =
        listOf(
            90 to intArrayOf(103420, 68556, 68471, 41544, 40942, 27786, 20912, 20797, 20736, 733, 328, 318, 39),
            80 to intArrayOf(81764, 54087, 54436, 32536, 32739, 24525, 17949, 18007, 16246, 557, 3034, 3746, 4268),
            65 to intArrayOf(72148, 47628, 50564, 28129, 28183, 41411, 29219, 29040, 14171, 464, 25261, 30304, 37383),
            50 to intArrayOf(9324, 5497, 7993, 3135, 3142, 20472, 13764, 13646, 1577, 63, 20400, 24585, 30425),
            0 to intArrayOf(367, 43, 666, 0, 5, 3963, 2619, 2627, 0, 0, 4289, 5192, 6637),
        )
}

internal object VtLocs : LocReferences() {
    val site_none = find("ent_totems_base_none")
    private val woods = listOf("oak", "willow", "maple", "yew", "magic", "redwood")
    val carvable: List<LocType> =
        woods.flatMap { w -> listOf("base", "low", "mid", "top").map { find("ent_totems_${it}_$w") } }
    val carved_bases: List<LocType> = woods.map { find("ent_totems_carved_base_$it") }
    val offerings: List<LocType> = listOf("a", "b", "c", "d").map { find("ent_totems_offerings_$it") }
    val siteBases: List<List<LocType>> =
        (1..8).map { n -> listOf("base", "low", "mid", "top", "offerings").map { find("ent_totems_site_${n}_$it") } }
}

internal object VtObjs : ObjReferences() {
    val knife = find("knife")
    val fletching_knife = find("fletching_knife")
    val oak_logs = find("oak_logs")
    val willow_logs = find("willow_logs")
    val maple_logs = find("maple_logs")
    val yew_logs = find("yew_logs")
    val magic_logs = find("magic_logs")
    val redwood_logs = find("redwood_logs")
    val redwood_hiking_staff = find("redwood_hiking_staff")
    val redwood_shield = find("redwood_shield")
    val decorations: Map<String, List<ObjType>> =
        listOf("oak", "willow", "maple", "yew", "magic").associateWith { w ->
            listOf(
                find("unstrung_${w}_shortbow"),
                find("${w}_shortbow"),
                find("unstrung_${w}_longbow"),
                find("${w}_longbow"),
                find("${w}_shield"),
                find("xbows_crossbow_stock_$w"),
            )
        }
    val vale_offerings = find("ent_totems_loot")
    val bowstring_spool = find("bowstring_spool")
    val greenman_mask = find("greenman_mask")
    /** The Vale Totems collection log items that show earlier use (the miniquest gate's carve-out). */
    val logged: List<ObjType> by lazy { listOf(bowstring_spool, fletching_knife, greenman_mask) }
    val dirty_arrowtips = find("dirty_arrowtips")
    val ent_branch = find("ent_branch")
    val flax_bale = find("flax_bale")
    val blessed_bone_shard = find("blessed_bone_shard")
    val anima_bark = find("forestry_currency")
    val feather = find("feather")
    val magic_roots = find("magic_roots")
    val yew_roots = find("yew_roots")
    val maple_roots = find("maple_roots")
    val willow_roots = find("willow_roots")
    val nest_seeds = find("bird_nest_seeds_jan2019")
    val nest_ring = find("bird_nest_ring")
    val nest_egg_red = find("bird_nest_egg_red")
    val nest_egg_green = find("bird_nest_egg_green")
    val nest_egg_blue = find("bird_nest_egg_blue")
    val willow_seed = find("willow_seed")
    val maple_seed = find("maple_seed")
    val papaya_seed = find("papaya_tree_seed")
    val yew_seed = find("yew_seed")
    val palm_seed = find("palm_tree_seed")
    val limpwurt_seed = find("limpwurt_seed")
    val acorn = find("acorn")
    val pineapple_seed = find("pineapple_tree_seed")
    val magic_seed = find("magic_tree_seed")
    val dragonfruit_seed = find("dragonfruit_tree_seed")
    val watermelon_seed = find("watermelon_seed")
    val apple_seed = find("apple_tree_seed")
    val cadavaberry_seed = find("cadavaberry_bush_seed")
}

internal object VtVarBits : VarBitReferences() {
    private fun site(suffix: String): List<VarBitType> = (1..8).map { find("ent_totems_site_${it}_$suffix") }

    val base = site("base")
    val carved = site("base_carved")
    val low = site("low")
    val mid = site("mid")
    val top = site("top")
    val decorations = site("decorations")
    val animals: List<List<VarBitType>> = (1..8).map { n -> (1..3).map { find("ent_totems_site_${n}_animal_$it") } }
    val decay = site("decay")
    val points = site("points")
    val spirits: List<List<VarBitType>> =
        (1..8).map { n -> listOf("a", "b", "c", "d", "e").map { find("ent_totems_site_${n}_multianimal_${it}_1") } }
    /** The miniquest's progress and its two chat bits (content/quests ValeTotemsMiniquest). */
    val intro = find("ent_totems_intro")
    val carve_chat = find("ent_totems_carve_chat")
    val decorate_chat = find("ent_totems_decorate_chat")
}

internal object VtVarps : VarpReferences() {
    /** Cache varp; the Vale Research Exchange that spends it isn't in the cache syms yet. */
    val research_points = find("ent_totems_research_points")
    /** Every site's two state varps (ent_totems_site_N_a/b): any set means the totems were used. */
    val sites: List<VarpType> = (1..8).flatMap { n -> listOf(find("ent_totems_site_${n}_a"), find("ent_totems_site_${n}_b")) }
}

internal object VtNpcs : NpcReferences() {
    val ranulph = find("ent_totems_intro_ranulph_1op")
    /** His form after the miniquest's 60 (cache multinpc): Talk-to and Trade (op3). */
    val ranulph_trade = find("ent_totems_intro_ranulph_2op")
    val isadora = find("ent_totems_intro_child_vis")
}

internal object VtSeqs : SeqReferences() {
    val fletching = find("human_fletching")
}

internal object VtQueues : QueueReferences() {
    val decorate = find("fletching_vt_decorate")
}

internal object VtTimers : TimerReferences() {
    val visit = find("vale_totems_visit")
}
