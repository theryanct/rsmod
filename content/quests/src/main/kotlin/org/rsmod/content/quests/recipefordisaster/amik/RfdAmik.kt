package org.rsmod.content.quests.recipefordisaster.amik

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.lostcity.ZanarisHooks
import org.rsmod.content.quests.recipefordisaster.AMIK_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing Sir Amik Varze (OSRS Wiki walkthrough; Quest Helper's
 * RFDSirAmikVarze for the states: 0, 5 inspected, 10 the Cook's recipe, 20 freed).
 *
 * Inspect Sir Amik, ask the Cook ("Protecting Sir Amik Varze"), ask the Wise Old Man about the
 * Evil Chicken (`chickenquest_wom_warning`), then the brulee: milk + cream, cornflour, a vanilla
 * pod from the Kharazi Jungle plants, the Evil Chicken's egg (the Chicken Shrine's lair: the
 * chicken is a personal spawn once the Wise Old Man has told you), cinnamon (a ground dramen
 * branch), and K'klik's flambe from a black dragon's token rubbed in Lumbridge or Zanaris.
 *
 * Authored (not Wiki): the requirement message; the lair's three black dragons (world spawns at
 * authored tiles: OSRS instances them); the Evil Chicken's tile (Quest Helper's 2455,4399); the
 * flambe's damage numbers (Wiki: "up to 50", "5 or less" with an anti-dragon shield; never
 * lethal here); the egg's nest is the lair's sans-eggs nest swapped to the full one while the
 * egg is lost. Not built: milling sweetcorn into cornflour (a pot of it can be bought).
 */
class RfdAmik
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
    private val spawns: TempSpawns,
    private val zanaris: ZanarisHooks,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdAmik::class.java, "rfd_sir_amik") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Aris" to RfdNpcs.aris, "Cook" to RfdNpcs.cook, "Wise Old Man" to AmikNpcs.wise_old_man, "K'klik" to AmikNpcs.kklik)
            .mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_AMIK) {
            for (stat in listOf(stats.cooking, stats.hitpoints)) statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
        }
        statues.register(RfdLocs.statue_amik) { inspect() }
        onOpLocU(RfdLocs.statue_amik, AmikObjs.brulee_supreme) { free() }
        with(QuestTalk) {
            register(npcTypes, RfdNpcs.cook, RFD_AMIK, wants = { player.questState(RFD_AMIK) == AMIK_INSPECTED }) {
                askBrulee(it)
            }
            register(
                npcTypes,
                AmikNpcs.wise_old_man,
                RFD_AMIK,
                wants = { player.questState(RFD_AMIK) == COOK_TOLD && varbit(AmikVarBits.wom_warning) == 0 },
            ) {
                talkWiseOldMan(it)
            }
        }
        onLocOpLabel(locTypes, AmikLocs.vanilla_plant, "Search") { searchVanilla() }
        onLocOpLabel(locTypes, AmikLocs.nest, "Search") { searchNest() }
        zanaris.enteredLair = { enteredLair() }
        onEvent<NpcKilledEvent> { dragonKilled(this) }
        onHeldOpLabel(objTypes, AmikObjs.dragon_token, "Rub") { rubToken() }
        for (obj in AmikObjs.brulees) onHeldOpLabel(objTypes, obj, "Empty") { emptyBrulee(obj) }
        // The brulee, step by step (the Wiki's "Assembling the brulee").
        onOpHeldU(AmikObjs.milk, AmikObjs.cream) {
            mix(listOf(AmikObjs.milk to AmikObjs.bucket, AmikObjs.cream to AmikObjs.milky), "Using milk with a pot of cream")
        }
        onOpHeldU(AmikObjs.cornflour, AmikObjs.milky) {
            mix(listOf(AmikObjs.cornflour to AmikObjs.pot, AmikObjs.milky to AmikObjs.cornflour_mixture), "Using cournflour on milky mixture")
        }
        onOpHeldU(AmikObjs.vanilla, AmikObjs.cornflour_mixture) {
            mix(listOf(AmikObjs.vanilla to null, AmikObjs.cornflour_mixture to AmikObjs.brulee), "Using vanilla pod cornflour mixture")
        }
        onOpHeldU(AmikObjs.evil_egg, AmikObjs.brulee) {
            mix(listOf(AmikObjs.evil_egg to null, AmikObjs.brulee to AmikObjs.brulee_egg), "Using evil egg on brulee")
        }
        onOpHeldU(AmikObjs.pestle, AmikObjs.dramen_branch) {
            mix(listOf(AmikObjs.dramen_branch to AmikObjs.cinnamon), "Using pestle and mortar on a dramen branch")
        }
        onOpHeldU(AmikObjs.cinnamon, AmikObjs.brulee_egg) {
            mix(listOf(AmikObjs.cinnamon to null, AmikObjs.brulee_egg to AmikObjs.brulee_cinnamon), "Using cinnamon on brulee")
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_AMIK)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_AMIK, value)

    private fun ProtectedAccess.has(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = has(obj) || invTotal(bank, obj) > 0

    private fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(conditions = conditions, options = options, boxes = boxes, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.questPoints >= QUEST_POINTS &&
            listOf(FAMILY_CREST, HEROES_QUEST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST).all { player.isQuestComplete(it) } &&
            player.questState(LEGENDS_QUEST) > 0

    private suspend fun ProtectedAccess.inspect() {
        when {
            state == 0 -> {
                if (!meetsRequirements()) {
                    mes("You don't have the requirements to help Sir Amik Varze.") // Authored (not Wiki).
                    return
                }
                section(null, "Inspecting Sir Amik Varze")
                setState(AMIK_INSPECTED)
            }
            else -> section(null, "Inspecting Sir Amik Varze again")
        }
    }

    private suspend fun ProtectedAccess.free() {
        if (state != COOK_TOLD || !has(AmikObjs.brulee_supreme)) return
        invDel(inv, AmikObjs.brulee_supreme, 1)
        freeMember(RFD_AMIK) {
            section(null, "Using the brulee supreme on Sir Amik Varze", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        }
    }

    /* The Cook and the Wise Old Man */

    private suspend fun ProtectedAccess.askBrulee(npc: Npc) {
        section(npc, "Talking to the Cook", options = mapOf("Protecting Sir Amik Varze" to { if (state == AMIK_INSPECTED) setState(COOK_TOLD) }))
    }

    private suspend fun ProtectedAccess.talkWiseOldMan(npc: Npc) {
        section(npc, "Talking to the Wise Old Man", options = mapOf("The Evil Chicken" to { setVarbit(AmikVarBits.wom_warning, 1) }))
    }

    /* The vanilla pod */

    private suspend fun ProtectedAccess.searchVanilla() {
        val full = inv.isFull()
        section(
            null,
            "Searching the vanilla plant",
            conditions = mapOf("If the player has no inventory space:" to { full }),
            boxes = mapOf("You pick a vanilla pod." to { invAdd(inv, AmikObjs.vanilla, 1); false }),
        )
    }

    /* The Evil Chicken's lair */

    private fun ProtectedAccess.hunting(): Boolean = state == COOK_TOLD && varbit(AmikVarBits.wom_warning) != 0

    private fun ProtectedAccess.eggLost(): Boolean =
        !owns(AmikObjs.evil_egg) && AmikObjs.after_egg.none { owns(it) }

    private fun ProtectedAccess.enteredLair() {
        if (!hunting() || !eggLost()) return
        if (varbit(AmikVarBits.chicken_dead) == 0) {
            spawns.spawn(player, CHICKEN_KEY, AmikNpcs.evil_chicken, CHICKEN_AT, CHICKEN_TICKS, onKilled = { chickenKilled(it) })
            return
        }
        // Killed before, egg lost since: the Evil Chicken's nest holds another.
        val nest = locRepo.findExact(NEST_AT, AmikLocs.nest_empty) ?: return
        locRepo.change(nest, AmikLocs.nest, NEST_TICKS)
    }

    private fun chickenKilled(player: Player) {
        VarPlayerIntMapSetter.set(player, AmikVarBits.chicken_dead, 1)
        objRepo.add(AmikObjs.evil_egg, CHICKEN_AT, DROP_TICKS, receiver = player)
    }

    private suspend fun ProtectedAccess.searchNest() {
        if (!hunting() || !eggLost()) return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, AmikObjs.evil_egg, 1)
        section(null, "Searching Evil Chicken's nest after losing the egg")
    }

    /** A black dragon in the lair drops K'klik's token for whoever is after the brulee. */
    private fun dragonKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != AmikNpcs.black_dragon.id || !event.npc.coords.inLair()) return
        val player = event.hero
        if (player.questState(RFD_AMIK) != COOK_TOLD) return
        val owned = { obj: ObjType -> obj in player.inv || player.invMap[invs.bank]?.let { obj in it } == true }
        if (owned(AmikObjs.dragon_token) || owned(AmikObjs.brulee_supreme)) return
        VarPlayerIntMapSetter.set(player, AmikVarBits.dragon_drop, 1)
        objRepo.add(AmikObjs.dragon_token, event.npc.coords, DROP_TICKS, receiver = player)
    }

    /* K'klik */

    private suspend fun ProtectedAccess.rubToken() {
        if (!player.coords.inLumbridge() && !player.coords.inZanaris()) {
            section(null, "Rubbing Dragon token while not in Zanaris or Lumbridge")
            return
        }
        val gloves = wears(AmikObjs.ice_gloves)
        val shield = AmikObjs.shields.any { wears(it) }
        section(
            null,
            "Rubbing Dragon token while in Zanaris or Lumbridge",
            conditions =
                mapOf(
                    "If the player is not wearing ice gloves:" to { !gloves },
                    "If the player is wearing an anti-dragon shield:" to { shield },
                ),
            // With ice gloves K'klik flambes it there and then ("Sure, that's easy.").
            options = mapOf("Please flambe this creme brulee for me." to { if (gloves && canFlambe()) flambe() }),
            boxes =
                mapOf(
                    "The dragon's token has vanished from your backpack." to {
                        // Nothing to flambe: no fire, and the token stays.
                        val ready = canFlambe()
                        if (ready) {
                            val hp = stat(stats.hitpoints)
                            val damage = minOf(if (shield) 1 + random.of(0, 4) else FLAMBE_DAMAGE, hp - 1)
                            if (damage > 0) player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
                            flambe()
                        }
                        !ready
                    }
                ),
        )
    }

    private fun ProtectedAccess.canFlambe(): Boolean {
        if (has(AmikObjs.brulee_cinnamon) && has(AmikObjs.dragon_token)) return true
        mes("You don't have a brulee ready to flambe.") // Authored (not Wiki).
        return false
    }

    private fun ProtectedAccess.flambe() {
        invDel(inv, AmikObjs.dragon_token, 1)
        invReplace(inv, AmikObjs.brulee_cinnamon, 1, AmikObjs.brulee_supreme)
    }

    /* The brulee */

    /** Each (used, becomes) pair: null deletes it. The Wiki box follows. */
    private suspend fun ProtectedAccess.mix(parts: List<Pair<ObjType, ObjType?>>, title: String) {
        if (parts.any { !has(it.first) }) return
        for ((used, into) in parts) {
            if (into == null) invDel(inv, used, 1) else invReplace(inv, used, 1, into)
        }
        section(null, title)
    }

    private suspend fun ProtectedAccess.emptyBrulee(obj: ObjType) {
        section(null, "Emptying the brulee", options = mapOf("Yes" to { invReplace(inv, obj, 1, AmikObjs.pot) }))
    }

    private fun CoordGrid.inLair(): Boolean = level == 0 && x in 2430..2492 && z in 4355..4407

    private fun CoordGrid.inZanaris(): Boolean = level == 0 && x in 2368..2495 && z in 4353..4479

    /** Lumbridge town and castle (any floor): Authored bounds. */
    private fun CoordGrid.inLumbridge(): Boolean = x in 3190..3260 && z in 3190..3260

    companion object {
        const val AMIK_INSPECTED = 5
        const val COOK_TOLD = 10

        private const val QUEST_POINTS = 107
        private const val SKILL_XP = 4000.0
        private const val CHICKEN_KEY = "rfd_evil_chicken"
        private const val CHICKEN_TICKS = 1000
        private const val NEST_TICKS = 200
        private const val DROP_TICKS = 200
        private const val FLAMBE_DAMAGE = 50

        /** Quest Helper's Evil Chicken pin (the lair's northern chamber). */
        val CHICKEN_AT = CoordGrid(2455, 4399, 0)
        /** The lair's sans-eggs nest (cache map). */
        val NEST_AT = CoordGrid(2453, 4402, 0)

        val RFD_AMIK =
            QuestDef(
                name = "Freeing Sir Amik Varze",
                varbit = { AmikVarBits.quest },
                complete = AMIK_FREED,
                questPoints = 1,
                rewards = listOf("4,000 Cooking XP", "4,000 Hitpoints XP"),
                scrollObj = { AmikObjs.brulee_supreme },
                listRow = "subquest_rfd_amikvarze",
            )
    }
}

internal object AmikNpcs : NpcReferences() {
    val wise_old_man = find("wise_old_man")
    val kklik = find("chickenquest_fairy_dragon")
    val evil_chicken = find("chickenquest_evil_chicken")
    val black_dragon = find("black_dragon")
}

internal object AmikLocs : LocReferences() {
    val vanilla_plant = find("chickenquest_vanilla_plant")
    val nest = find("chickenquest_evil_chicken_nest")
    val nest_empty = find("chickenquest_evil_chicken_nest_sans_eggs")
}

internal object AmikObjs : ObjReferences() {
    val milk = find("bucket_milk")
    val bucket = find("bucket_empty")
    val cream = find("pot_of_cream")
    val pot = find("pot_empty")
    val cornflour = find("chickenquest_pot_cornflour")
    val milky = find("chickenquest_milky_mixture")
    val cornflour_mixture = find("chickenquest_cornflour_milky_mixture")
    val vanilla = find("chickenquest_vanilla_pod")
    val brulee = find("chickenquest_brulee_mixture")
    val evil_egg = find("chickenquest_evil_chicken_egg")
    val brulee_egg = find("chickenquest_brulee_mixture_egg")
    val pestle = find("pestle_and_mortar")
    val dramen_branch = find("dramen_branch")
    val cinnamon = find("chickenquest_cinamon")
    val brulee_cinnamon = find("chickenquest_brulee_mixture_cinamon")
    val brulee_supreme = find("chickenquest_brulee_mixture_supreme")
    val dragon_token = find("chickenquest_dragon_coin")
    val ice_gloves = find("ice_gloves")
    val shields = listOf(find("antidragonbreathshield"), find("dragonfire_shield"), find("dragonfire_ward"))
    /** The mixtures that can be emptied. */
    val brulees = listOf(milky, cornflour_mixture, brulee, brulee_egg, brulee_cinnamon)
    /** The egg is already in these: it isn't lost. */
    val after_egg = listOf(brulee_egg, brulee_cinnamon, brulee_supreme)
}

internal object AmikVarBits : VarBitReferences() {
    val quest = find("chickenquest")
    val wom_warning = find("chickenquest_wom_warning")
    val chicken_dead = find("chickenquest_chicken_dead")
    val dragon_drop = find("chickenquest_dragon_drop")
}
