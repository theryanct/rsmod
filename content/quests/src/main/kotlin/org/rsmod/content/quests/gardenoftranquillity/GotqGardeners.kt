package org.rsmod.content.quests.gardenoftranquillity

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.skills.farming.FarmingHooks
import org.rsmod.content.skills.farming.QuestPatches
import org.rsmod.content.skills.farming.QuestSeedlings.bindQuestSeedling
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Garden of Tranquillity's seed givers: Elstan (marigolds -> delphiniums), Lyra (onions ->
 * orchids), Kragen (cabbages -> snowdrops), Dantaera and the White Tree on Ice Mountain, Brother
 * Althric's roses and the Edgeville well, Bernald's vines with Alain's stronger plant cure.
 *
 * The three gardeners' crops must be planted after they ask, in their own patches: farming's
 * [FarmingHooks.onPlanted] marks them (the cache `garden_patch_7/8` / `garden_kragen_patch_5/6`
 * bits for Lyra's Morytania and Kragen's Ardougne allotments; Elstan's sub-varbit for his flower
 * patch). While a gardener's crop is wanted, he refuses to be paid to protect it (Wiki).
 */
class GotqGardeners
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    /** Fishing attempts at the well this session (the ring always comes up by the 4th). */
    private val casts = java.util.WeakHashMap<Player, Int>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, GotqNpcs.elstan, GARDEN_OF_TRANQUILLITY, wants = { wantsElstan() }) { talkElstan(it) }
            register(npcTypes, GotqNpcs.lyra, GARDEN_OF_TRANQUILLITY, wants = { wantsLyra() }) { talkLyra(it) }
            register(npcTypes, GotqNpcs.kragen, GARDEN_OF_TRANQUILLITY, wants = { wantsKragen() }) { talkKragen(it) }
            register(npcTypes, GotqNpcs.dantaera, GARDEN_OF_TRANQUILLITY, wants = { wantsDantaera() }) { talkDantaera(it) }
            register(npcTypes, GotqNpcs.alain, GARDEN_OF_TRANQUILLITY, wants = { wantsAlain() }) { talkAlain(it) }
            register(npcTypes, GotqNpcs.bernald, GARDEN_OF_TRANQUILLITY, wants = { player.gotqStage >= GotqStage.STARTED }) {
                talkBernald(it)
            }
            register(npcTypes, GotqNpcs.althric, GARDEN_OF_TRANQUILLITY, wants = { player.gotqStage >= GotqStage.STARTED }) {
                talkAlthric(it)
            }
        }
        FarmingHooks.onPlanted("garden_of_tranquillity") { player, patch, crop -> planted(player, patch, crop) }
        vetoPay(GotqNpcs.elstan, GotqVarBits.elstan, GotqSub.AGREED..GotqSub.PLANTED, ELSTAN_VETO)
        vetoPay(GotqNpcs.lyra, GotqVarBits.lyra, GotqSub.AGREED..GotqSub.AGREED, LYRA_VETO)
        vetoPay(GotqNpcs.kragen, GotqVarBits.kragen, GotqSub.AGREED..GotqSub.AGREED, KRAGEN_VETO)

        // Bernald's vines and the stronger plant cure.
        onOpLocU(GotqLocs.burthorpe_vines, GotqObjs.plant_cure) { cureVines(strong = false) }
        onOpLocU(GotqLocs.burthorpe_vines, GotqObjs.plant_cure_strong) { cureVines(strong = true) }
        for (essence in listOf(GotqObjs.rune_essence, GotqObjs.pure_essence)) {
            for (tool in listOf(GotqObjs.hammer, GotqObjs.chisel)) {
                bindHeldU(tool, essence) { crush(essence) }
            }
            bindHeldU(GotqObjs.pestle, essence) { tooBig(essence) }
        }
        bindHeldU(GotqObjs.pestle, GotqObjs.rune_shards) { grind() }
        bindHeldU(GotqObjs.rune_dust, GotqObjs.plant_cure) { mixCure() }

        // Brother Althric's roses and the Edgeville well.
        for ((loc, colour) in roses()) {
            onLocOpLabel(locTypes, loc, "Take-seed") { takeSeeds(loc, colour) }
        }
        onOpLocU(GotqLocs.well, GotqObjs.ring_a) { ringOnWell(it.loc) }
        for (rod in listOf(GotqObjs.fishing_rod, GotqObjs.fly_fishing_rod)) {
            onOpLocU(GotqLocs.well, rod) { fishWell(it.loc) }
        }
        onOpLocU(GotqLocs.well, GotqObjs.oily_fishing_rod) {
            if (isEdgevilleWell(it.loc)) wellCond("If the player uses the oily fishing rod or barbarian rod on the well:")
            else mes("Nothing interesting happens.")
        }

        // The White Tree on Ice Mountain and its shoot.
        for (secateurs in listOf(GotqObjs.secateurs, GotqObjs.magic_secateurs)) {
            onOpLocU(GotqLocs.dead_white_tree, secateurs) { cutShoot() }
        }
        bindQuestSeedling(
            cutting = GotqObjs.shoot,
            seedling = GotqObjs.shoot_pot,
            watered = GotqObjs.shoot_pot_watered,
            sapling = GotqObjs.sapling,
            label = "White Tree shoot",
        )
    }

    private fun ScriptContext.bindHeldU(first: ObjType, second: ObjType, action: suspend ProtectedAccess.() -> Unit) {
        val key = EventBus.composeLongKey(first.id, second.id)
        val reverse = EventBus.composeLongKey(second.id, first.id)
        if (eventBus.isClaimed(HeldUEvents.Type::class.java, key) || eventBus.isClaimed(HeldUEvents.Type::class.java, reverse)) return
        onOpHeldU(first, second) { action() }
    }

    private fun vetoPay(gardener: NpcType, varbit: org.rsmod.game.type.varbit.VarBitType, active: IntRange, line: String) {
        FarmingHooks.vetoPay(gardener) { npc ->
            if (player.gotqStage !in GotqStage.STARTED until GotqStage.COMPLETE || player.vars[varbit] !in active) {
                false
            } else {
                converse(npc) { chatNpc(neutral, line) }
                true
            }
        }
    }

    private fun ProtectedAccess.inProgress(): Boolean =
        player.gotqStage in GotqStage.STARTED until GotqStage.COMPLETE

    /** Space for a stack of quest seeds. */
    private fun ProtectedAccess.hasSpace(): Boolean = !inv.isFull()

    private fun spaceConds(access: ProtectedAccess): Map<String, () -> Boolean> =
        mapOf(
            "If the player does not have inventory space:" to { !access.hasSpace() },
            "If the player has inventory space:" to { access.hasSpace() },
            "If the player has no inventory space:" to { !access.hasSpace() },
            "If the player does not have enough inventory space:" to { !access.hasSpace() },
            "If the player has enough inventory space:" to { access.hasSpace() },
        )

    private fun ProtectedAccess.give(obj: ObjType, count: Int) {
        invAddOrDrop(objRepo, obj, count)
    }

    /** All the farming tools the Wiki lists (Elstan only takes an equipped farmer seriously). */
    private fun ProtectedAccess.hasFarmingTools(): Boolean =
        player.hasTool(GotqObjs.rake) &&
            player.hasTool(GotqObjs.dibber) &&
            player.hasTool(GotqObjs.spade) &&
            (player.hasTool(GotqObjs.secateurs) || player.hasTool(GotqObjs.magic_secateurs)) &&
            GotqObjs.watering_cans.any { player.hasTool(it) } &&
            player.hasTool(GotqObjs.trowel)

    /** Planted (or a seed still owned): the seeds were not lost. */
    private fun ProtectedAccess.lost(seed: ObjType, planted: org.rsmod.game.type.varbit.VarBitType): Boolean =
        !owns(seed) && player.vars[planted] < QuestPatches.SEED

    /* Farming: crops planted for the gardeners */

    private fun planted(player: Player, patch: String, crop: String) {
        if (player.gotqStage !in GotqStage.STARTED until GotqStage.COMPLETE) return
        when (patch) {
            "morytania_veg1" -> mark(player, GotqVarBits.lyra_patch_7, crop == "onion" && player.vars[GotqVarBits.lyra] == GotqSub.AGREED)
            "morytania_veg2" -> mark(player, GotqVarBits.lyra_patch_8, crop == "onion" && player.vars[GotqVarBits.lyra] == GotqSub.AGREED)
            "ardougne_veg1" -> mark(player, GotqVarBits.kragen_patch_5, crop == "cabbage" && player.vars[GotqVarBits.kragen] == GotqSub.AGREED)
            "ardougne_veg2" -> mark(player, GotqVarBits.kragen_patch_6, crop == "cabbage" && player.vars[GotqVarBits.kragen] == GotqSub.AGREED)
            "falador_flower" -> {
                val elstan = player.vars[GotqVarBits.elstan]
                if (elstan == GotqSub.AGREED && crop == "marigold") player.setSub(GotqVarBits.elstan, GotqSub.PLANTED)
                else if (elstan == GotqSub.PLANTED && crop != "marigold") player.setSub(GotqVarBits.elstan, GotqSub.AGREED)
            }
        }
    }

    private fun mark(player: Player, varbit: org.rsmod.game.type.varbit.VarBitType, on: Boolean) {
        player.setSub(varbit, if (on) 1 else 0)
    }

    /* Elstan */

    private fun ProtectedAccess.wantsElstan(): Boolean {
        if (!inProgress()) return false
        val v = player.vars[GotqVarBits.elstan]
        return v < GotqSub.ELSTAN_GIVEN || lost(GotqObjs.seed_delphinium, GotqVarBits.delphiniums)
    }

    private fun ProtectedAccess.elstanReady(): Boolean =
        player.vars[GotqVarBits.elstan] == GotqSub.PLANTED && marigolds() != null

    /** The marigolds to hand over: plain, or noted (noted gathering). */
    private fun ProtectedAccess.marigolds(): org.rsmod.game.type.obj.ObjType? =
        listOf(GotqObjs.marigold, GotqObjs.marigold_noted).firstOrNull { holds(it) }

    private suspend fun ProtectedAccess.talkElstan(npc: Npc) {
        val access = this
        val v = player.vars[GotqVarBits.elstan]
        val giveSeeds: suspend Dialogue.() -> Boolean = {
            val marigold = access.marigolds()
            if (access.player.vars[GotqVarBits.elstan] == GotqSub.PLANTED && marigold != null) {
                access.invDel(access.inv, marigold)
                access.player.setSub(GotqVarBits.elstan, GotqSub.ELSTAN_GIVEN)
            }
            access.give(GotqObjs.seed_delphinium, DELPHINIUM_SEEDS)
            false
        }
        val hooks =
            GotqHooks(
                access,
                conditions =
                    spaceConds(access) +
                        mapOf(
                            "If the player does not have the enchanted Ring of Charos and all of the farming equipment:" to
                                { !(owns(GotqObjs.ring_a) && hasFarmingTools()) },
                            "If the player has the enchanted Ring of Charos:" to { true },
                            // Wiki walkthrough: marigolds from before Elstan's request don't count.
                            "If the player already has marigolds in their inventory:" to { false },
                            "If the player did not grow the marigolds in his patch:" to { !elstanReady() },
                            "If the player grew the marigolds in his patch:" to { elstanReady() },
                            "If the player lost the delphinium seeds:" to { true },
                        ),
                options =
                    mapOf(
                        "Okay, I'll grow you some marigolds." to {
                            if (access.player.vars[GotqVarBits.elstan] == 0) access.player.setSub(GotqVarBits.elstan, GotqSub.AGREED)
                        }
                    ),
                boxes = mapOf("Elstan gives you some delphinium seeds." to giveSeeds),
            )
        val section =
            when {
                v == 0 -> "Talking to Elstan"
                v < GotqSub.ELSTAN_GIVEN -> "Talking to Elstan again"
                else -> "Subsequent dialogue with Elstan"
            }
        converse(npc) { playSection(hooks, section) }
    }

    /* Lyra */

    private fun ProtectedAccess.wantsLyra(): Boolean {
        if (!inProgress()) return false
        return player.vars[GotqVarBits.lyra] < GotqSub.GIVEN || lostOrchids()
    }

    private fun ProtectedAccess.lostOrchids(): Boolean =
        lost(GotqObjs.seed_orchid_pink, GotqVarBits.orchid_pink) || lost(GotqObjs.seed_orchid_yellow, GotqVarBits.orchid_yellow)

    private fun ProtectedAccess.giveOrchids() {
        if (lost(GotqObjs.seed_orchid_pink, GotqVarBits.orchid_pink)) give(GotqObjs.seed_orchid_pink, ORCHID_SEEDS)
        if (lost(GotqObjs.seed_orchid_yellow, GotqVarBits.orchid_yellow)) give(GotqObjs.seed_orchid_yellow, ORCHID_SEEDS)
    }

    private suspend fun ProtectedAccess.talkLyra(npc: Npc) {
        val access = this
        val v = player.vars[GotqVarBits.lyra]
        val hooks =
            GotqHooks(
                access,
                conditions =
                    spaceConds(access) +
                        mapOf(
                            "If the player is not wearing the Ring of Charos:" to { !wearsCharm() },
                            "If the player is wearing the Ring of Charos:" to { wearsCharm() },
                        ),
                options =
                    mapOf(
                        "That's a deal - I'll grow a patch of onions for you." to {
                            if (access.player.vars[GotqVarBits.lyra] == 0) access.player.setSub(GotqVarBits.lyra, GotqSub.AGREED)
                        }
                    ),
                boxes =
                    mapOf(
                        "Lyra gives you some orchid seeds." to {
                            access.giveOrchids()
                            access.player.setSub(GotqVarBits.lyra, GotqSub.GIVEN)
                            false
                        }
                    ),
            )
        when {
            v == 0 -> converse(npc) { playSection(hooks, "Talking to Lyra") }
            v >= GotqSub.GIVEN -> converse(npc) { playSection(hooks, "Subsequent dialogue with Lyra") }
            lyraGrown(player) ->
                converse(npc) { play(hooks, GotqDialogue.cond("Talking to Lyra again", "If the player fully grown the onion seeds:")) }
            else -> gardenerMenu(npc, hooks, "Talking to Lyra again", "What did you ask me to do?")
        }
    }

    /* Kragen */

    private fun ProtectedAccess.wantsKragen(): Boolean {
        if (!inProgress()) return false
        return player.vars[GotqVarBits.kragen] < GotqSub.GIVEN || lost(GotqObjs.seed_snowdrop, GotqVarBits.snowdrops)
    }

    private suspend fun ProtectedAccess.talkKragen(npc: Npc) {
        val access = this
        val v = player.vars[GotqVarBits.kragen]
        val refusal = GotqDialogue.cond("Talking to Kragen", "If the player is not wearing the Ring of Charos:")
        val hooks =
            GotqHooks(
                access,
                conditions =
                    spaceConds(access) +
                        mapOf(
                            "If the player is not wearing the Ring of Charos:" to { !wearsCharm() },
                            "If the player is wearing the Ring of Charos:" to { wearsCharm() },
                        ),
                options =
                    mapOf(
                        "That's a deal - I'll let you know when your cabbages are ready." to {
                            if (access.player.vars[GotqVarBits.kragen] == 0) access.player.setSub(GotqVarBits.kragen, GotqSub.AGREED)
                        }
                    ),
                boxes =
                    mapOf(
                        "Kragen gives you some snowdrop seeds." to {
                            if (access.lost(GotqObjs.seed_snowdrop, GotqVarBits.snowdrops)) access.give(GotqObjs.seed_snowdrop, SNOWDROP_SEEDS)
                            access.player.setSub(GotqVarBits.kragen, GotqSub.GIVEN)
                            false
                        }
                    ),
                // "But I was told that you did!" (bare `above`): the refusal; no space: nothing more.
                actions = mapOf("above" to { if (v == 0) play(GotqHooks(access), refusal) }),
                takeover = setOf("above"),
            )
        val section = "Talking to Kragen again"
        when {
            v == 0 -> converse(npc) { playSection(hooks, "Talking to Kragen") }
            v >= GotqSub.GIVEN -> converse(npc) { playSection(hooks, "Subsequent dialogue with Kragen") }
            kragenGrown(player) -> gardenerMenu(npc, hooks, section, "Okay, I've grown those cabbages like you asked.")
            else -> gardenerMenu(npc, hooks, section, "What did you ask me to do?")
        }
    }

    /** The quest option plus the gardener's everyday options; the quest one plays its branch. */
    private suspend fun ProtectedAccess.gardenerMenu(npc: Npc, hooks: GotqHooks, section: String, option: String) {
        converse(npc) {
            val label = pick(listOf(option) + GARDENER_OPTIONS)
            if (label == option) playBranch(hooks, section, option) else gardenerReply(label)
        }
    }

    /* Dantaera and the White Tree */

    private fun ProtectedAccess.lostShoot(): Boolean =
        player.vars[GotqVarBits.dantaera] >= GotqSub.DANTAERA_CUT &&
            listOf(GotqObjs.shoot, GotqObjs.shoot_pot, GotqObjs.shoot_pot_watered, GotqObjs.sapling).none { owns(it) } &&
            player.vars[GotqVarBits.white_tree] < QuestPatches.SEED

    private fun ProtectedAccess.wantsDantaera(): Boolean {
        if (!inProgress()) return false
        return player.vars[GotqVarBits.dantaera] == 0 || lostShoot()
    }

    private suspend fun ProtectedAccess.talkDantaera(npc: Npc) {
        val access = this
        val section = "Talking to Dantaera"
        if (player.vars[GotqVarBits.dantaera] != 0) {
            converse(npc) {
                play(GotqHooks(access), GotqDialogue.cond("Talking to Dantaera again", "If the player gets the white tree shoot and loses it after:"))
            }
            return
        }
        val refusal = GotqDialogue.cond(section, "If the player is not wearing a Ring of Charos:")
        val hooks =
            GotqHooks(
                access,
                conditions =
                    mapOf(
                        "If the player is not wearing a Ring of Charos:" to { !wearsCharm() },
                        "If the player is wearing a Ring of Charos:" to { wearsCharm() },
                    ),
                options =
                    mapOf(
                        "[Charm] Unless you allow me to do this she will die anyway." to {
                            access.player.setSub(GotqVarBits.dantaera, GotqSub.DANTAERA_ALLOWED)
                        }
                    ),
                // "Then my quest is over - I cannot grow a White Tree." (bare `above`).
                actions = mapOf("above" to { play(GotqHooks(access), refusal) }),
                takeover = setOf("above"),
            )
        converse(npc) { playSection(hooks, section) }
    }

    private suspend fun ProtectedAccess.cutShoot() {
        val v = player.vars[GotqVarBits.dantaera]
        if (v < GotqSub.DANTAERA_ALLOWED) {
            mes("Nothing interesting happens.")
            return
        }
        val section = "Getting the white tree shoot"
        val carrying = listOf(GotqObjs.shoot, GotqObjs.shoot_pot, GotqObjs.shoot_pot_watered, GotqObjs.sapling).any { holds(it) }
        if (carrying) {
            converse(null) {
                play(GotqHooks(this@cutShoot), GotqDialogue.cond(section, "If the player attempts to cut down the White tree after receiving a shoot in their inventory:"))
            }
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space to do that.")
            return
        }
        if (v == GotqSub.DANTAERA_ALLOWED) {
            val access = this
            val hooks =
                GotqHooks(
                    access,
                    boxes =
                        mapOf(
                            "You cut a shoot from the White Tree." to {
                                if (access.player.vars[GotqVarBits.dantaera] == GotqSub.DANTAERA_ALLOWED) {
                                    access.invAdd(access.inv, GotqObjs.shoot)
                                    access.player.setSub(GotqVarBits.dantaera, GotqSub.DANTAERA_CUT)
                                }
                                false
                            }
                        ),
                )
            converse(null) { play(hooks, GotqDialogue.cond(section, "If this is the first time the player cuts down the shoot:")) }
            return
        }
        converse(null) { play(GotqHooks(this@cutShoot), GotqDialogue.cond(section, "If there are other subsequent attempts after losing the shoot:")) }
        invAdd(inv, GotqObjs.shoot)
    }

    /* Bernald, the vines and Alain */

    private fun ProtectedAccess.wantsAlain(): Boolean =
        inProgress() && player.vars[GotqVarBits.bernald] in GotqSub.BERNALD_TRIED until GotqSub.BERNALD_CURED

    private suspend fun ProtectedAccess.talkAlain(npc: Npc) {
        converse(npc) { playSection(GotqHooks(this@talkAlain), "Talking to Alain") }
    }

    private suspend fun ProtectedAccess.talkBernald(npc: Npc) {
        val access = this
        val v = player.vars[GotqVarBits.bernald]
        val first = "Talking to Bernald"
        val refusal = GotqDialogue.cond(first, "If the player is not wearing the Ring of Charos:")
        val hooks =
            GotqHooks(
                access,
                conditions =
                    spaceConds(access) +
                        mapOf(
                            "If the player is not wearing the Ring of Charos:" to { !wearsCharm() },
                            "If the player is wearing the Ring of Charos:" to { wearsCharm() },
                            "If the player has not gotten the plant cure in their inventory yet:" to { v == GotqSub.BERNALD_ALAIN },
                            "If the player talks to Bernald after curing the vines:" to { v == GotqSub.BERNALD_CURED },
                            "If the player is missing vine seeds:" to { lost(GotqObjs.seed_vine, GotqVarBits.vines) },
                            "If the player has the vine seeds in their inventory or bank:" to { true },
                        ),
                options =
                    mapOf(
                        "I accept the deal." to {
                            if (access.player.vars[GotqVarBits.bernald] == 0) access.player.setSub(GotqVarBits.bernald, GotqSub.BERNALD_DEAL)
                        }
                    ),
                boxes =
                    mapOf(
                        "Bernald gives you some Burthorpe Vine seeds." to {
                            if (access.lost(GotqObjs.seed_vine, GotqVarBits.vines)) access.give(GotqObjs.seed_vine, VINE_SEEDS)
                            access.player.setSub(GotqVarBits.bernald, GotqSub.BERNALD_GIVEN)
                            false
                        }
                    ),
                // "I thought you said anything!" (bare `above`): the refusal; no space: nothing more.
                actions = mapOf("above" to { if (v == 0 || v == GotqSub.BERNALD_DEAL) play(GotqHooks(access), refusal) }),
                takeover = setOf("above"),
            )
        when (v) {
            0,
            GotqSub.BERNALD_DEAL -> converse(npc) { playSection(hooks, first) }
            GotqSub.BERNALD_TRIED -> {
                converse(npc) { playSection(hooks, "Talking to Bernald after trying to cure the vines") }
                if (player.vars[GotqVarBits.bernald] == GotqSub.BERNALD_TRIED) player.setSub(GotqVarBits.bernald, GotqSub.BERNALD_ALAIN)
            }
            GotqSub.BERNALD_ALAIN,
            GotqSub.BERNALD_CURED -> converse(npc) { playSection(hooks, "Talking to Bernald with the stronger plant cure") }
            else -> converse(npc) { playSection(hooks, "Subsequent dialogue with Bernald") }
        }
    }

    private suspend fun ProtectedAccess.cureVines(strong: Boolean) {
        val v = player.vars[GotqVarBits.bernald]
        if (!inProgress() || v == 0 || v >= GotqSub.BERNALD_CURED) {
            mes("Nothing interesting happens.")
            return
        }
        val cure = if (strong) GotqObjs.plant_cure_strong else GotqObjs.plant_cure
        val (section, text) =
            if (strong) {
                "Talking to Bernald with the stronger plant cure" to "If the player uses the stronger plant cure on the vines:"
            } else {
                "Talking to Bernald" to "If the player uses the plant cure on the diseased grapevines:"
            }
        invReplace(inv, cure, 1, GotqObjs.vial)
        if (strong) {
            player.setSub(GotqVarBits.bernald, GotqSub.BERNALD_CURED)
        } else if (v == GotqSub.BERNALD_DEAL) {
            player.setSub(GotqVarBits.bernald, GotqSub.BERNALD_TRIED)
        }
        converse(null) { play(GotqHooks(this@cureVines), GotqDialogue.cond(section, text)) }
    }

    private fun essenceWord(essence: ObjType): String = if (essence.id == GotqObjs.pure_essence.id) "pure" else "rune"

    private suspend fun ProtectedAccess.essenceBox(text: String, word: String) {
        val hooks = GotqHooks(this, rewrites = { it.replace("[rune/pure essence]", "rune").replace("[rune/pure]", word) })
        converse(null) { play(hooks, GotqDialogue.cond("Making a stronger plant cure", text)) }
    }

    private suspend fun ProtectedAccess.tooBig(essence: ObjType) {
        essenceBox("If the player uses the pestle mortar on the rune/pure essence:", essenceWord(essence))
    }

    private suspend fun ProtectedAccess.crush(essence: ObjType) {
        if (!inProgress()) {
            mes("Nothing interesting happens.")
            return
        }
        invReplace(inv, essence, 1, GotqObjs.rune_shards)
        essenceBox("If the player uses a hammer on the rune/pure essence:", essenceWord(essence))
    }

    private suspend fun ProtectedAccess.grind() {
        invReplace(inv, GotqObjs.rune_shards, 1, GotqObjs.rune_dust)
        essenceBox("If the player uses the rune/pure essence with the pestle and mortar:", "rune")
    }

    private suspend fun ProtectedAccess.mixCure() {
        invDel(inv, GotqObjs.rune_dust)
        invReplace(inv, GotqObjs.plant_cure, 1, GotqObjs.plant_cure_strong)
        essenceBox("If the player uses the rune dust with the plant cure:", "rune")
    }

    /* Brother Althric, the roses and the well */

    private fun roses(): List<Pair<LocType, String>> =
        listOf(GotqLocs.roses_red to "red", GotqLocs.roses_white to "white", GotqLocs.roses_pink to "pink")

    private fun seedFor(colour: String): ObjType =
        when (colour) {
            "red" -> GotqObjs.seed_rose_red
            "white" -> GotqObjs.seed_rose_white
            else -> GotqObjs.seed_rose_pink
        }

    private suspend fun ProtectedAccess.talkAlthric(npc: Npc) {
        val access = this
        val v = player.vars[GotqVarBits.althric]
        if (v >= GotqSub.ALTHRIC_TOLD) {
            converse(npc) {
                play(GotqHooks(access), GotqDialogue.cond("Talking to Brother Althric again", "If the player did or did not throw the ring in the well:"))
            }
            return
        }
        val section = "Talking to Brother Althric"
        val refusal = GotqDialogue.cond(section, "If the player talks to him without the Ring of Charos:")
        val hooks =
            GotqHooks(
                access,
                conditions =
                    mapOf(
                        "If the player talks to him without the Ring of Charos:" to { !wearsCharm() },
                        "If the player talks to him whilst wearing the ring:" to { wearsCharm() },
                    ),
                options =
                    mapOf(
                        "[Charm] These are the most beautiful rosebushes I've ever seen." to {
                            if (access.inProgress() && access.player.gotqStage >= GotqStage.RING_ACTIVE) {
                                access.player.setSub(GotqVarBits.althric, GotqSub.ALTHRIC_TOLD)
                            }
                        }
                    ),
                // "Can I have some rosebush seeds, please?" (bare `above`): the refusal.
                actions = mapOf("above" to { play(GotqHooks(access), refusal) }),
                takeover = setOf("above"),
            )
        converse(npc) { playSection(hooks, section) }
    }

    private suspend fun ProtectedAccess.takeSeeds(loc: LocType, colour: String) {
        val access = this
        val v = player.vars[GotqVarBits.althric]
        val again = "Talking to Brother Althric again"
        when {
            !inProgress() || v < GotqSub.ALTHRIC_TOLD -> {
                val refusal = GotqDialogue.cond("Talking to Brother Althric", "If the player talks to him without the Ring of Charos:")
                converse(null) { play(GotqHooks(access), refusal) }
                return
            }
            carriesARing() -> {
                converse(null) {
                    play(GotqHooks(access), GotqDialogue.cond(again, "If the player attempts to pick some seeds whilst still having the ring:"))
                }
                return
            }
            v == GotqSub.ALTHRIC_TOLD -> {
                converse(null) {
                    play(GotqHooks(access), GotqDialogue.cond(again, "If the player attempts to pick some seeds after throwing the ring in the well:"))
                }
                player.setSub(GotqVarBits.althric, GotqSub.ALTHRIC_ALLOWED)
            }
        }
        val bush =
            when (colour) {
                "red" -> "If the player takes some seeds from the red bush:"
                "white" -> "If the player takes some seeds from the white bush:"
                else -> "If the player takes some seeds from the pink bush:"
            }
        val seed = seedFor(colour)
        val hooks =
            GotqHooks(
                access,
                conditions = spaceConds(access) + mapOf(bush to { true }),
                actions = mapOf("" to { access.give(seed, ROSE_SEEDS) }, "above" to {}),
                takeover = setOf("above"),
                // The Wiki's boxes name the wrong bushes (red -> "pink", pink -> "yellow").
                rewrites = { if (it.startsWith("You take some seeds from the")) "You take some seeds from the $colour rosebush." else it },
            )
        converse(null) { play(hooks, GotqDialogue.quest.section("Taking seeds from the roses")) }
    }

    private fun isEdgevilleWell(loc: BoundLocInfo): Boolean = loc.coords == GotqCoords.EDGEVILLE_WELL

    private suspend fun ProtectedAccess.wellCond(text: String, hooks: GotqHooks = GotqHooks(this)) {
        converse(null) { play(hooks, GotqDialogue.cond("The Edgeville Well", text)) }
    }

    private suspend fun ProtectedAccess.ringOnWell(loc: BoundLocInfo) {
        if (!isEdgevilleWell(loc) || !inProgress()) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.vars[GotqVarBits.althric] < GotqSub.ALTHRIC_TOLD) {
            wellCond("If the player uses the ring on the well without talking to Brother Althric:")
            return
        }
        invDel(inv, GotqObjs.ring_a)
        player.setSub(GotqVarBits.ring_in_well, 1)
        wellCond("If the player uses the ring on the well:")
    }

    private suspend fun ProtectedAccess.fishWell(loc: BoundLocInfo) {
        if (!isEdgevilleWell(loc)) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.vars[GotqVarBits.ring_in_well] == 0) {
            wellCond("If the player uses the fishing rod on the well without throwing the ring in first:")
            return
        }
        val access = this
        val cast = (casts[player] ?: 0) + 1
        // Wiki: "It might take several tries" (authored odds: 1 in 3, sure by the 4th cast).
        val success = cast >= SURE_CAST || kotlin.random.Random.nextInt(3) == 0
        casts[player] = if (success) 0 else cast
        val hooks =
            GotqHooks(
                access,
                conditions =
                    mapOf(
                        "If the player is successful:" to { success },
                        "If the player is unsuccessful:" to { !success },
                    ),
                boxes =
                    mapOf(
                        "... and you retrieve the Ring of Charos." to {
                            if (access.player.vars[GotqVarBits.ring_in_well] == 1) {
                                access.player.setSub(GotqVarBits.ring_in_well, 0)
                                access.give(GotqObjs.ring_a, 1)
                            }
                            false
                        }
                    ),
            )
        wellCond("If the player uses the fishing rod (or the oily version) on the well:", hooks)
    }

    companion object {
        const val DELPHINIUM_SEEDS = 4
        const val ORCHID_SEEDS = 3
        const val SNOWDROP_SEEDS = 4
        const val VINE_SEEDS = 4
        const val ROSE_SEEDS = 4
        const val SURE_CAST = 4

        const val ELSTAN_VETO =
            "I can't believe you're asking me to do that! I asked you to grow some marigolds for me, not for me " +
                "to look after them for you! No, I won't look after them!"
        const val LYRA_VETO =
            "I can't believe you're asking me to do that! I asked you to grow some onions for me, not for me to " +
                "look after them for you! No, I won't look after them!"
        const val KRAGEN_VETO =
            "I can't believe you're asking me to do that! I asked you to grow some cabbages for me, not for me " +
                "to look after them for you! No, I won't look after them!"

        /** Onions grown for Lyra in a patch marked when they were planted (after she asked). */
        internal fun lyraGrown(player: Player): Boolean =
            grown(player, GotqVarBits.lyra_patch_7, "morytania_veg1", "onion") ||
                grown(player, GotqVarBits.lyra_patch_8, "morytania_veg2", "onion")

        internal fun kragenGrown(player: Player): Boolean =
            grown(player, GotqVarBits.kragen_patch_5, "ardougne_veg1", "cabbage") ||
                grown(player, GotqVarBits.kragen_patch_6, "ardougne_veg2", "cabbage")

        private fun grown(player: Player, flag: org.rsmod.game.type.varbit.VarBitType, patch: String, crop: String): Boolean =
            player.vars[flag] == 1 && FarmingHooks.cropIn(player, patch) == crop && FarmingHooks.isGrown(player, patch)
    }
}
