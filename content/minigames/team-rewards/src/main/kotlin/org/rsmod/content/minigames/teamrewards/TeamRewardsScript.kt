package org.rsmod.content.minigames.teamrewards

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.builders.inv.InvBuilder
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Player
import org.rsmod.game.type.inv.InvScope
import org.rsmod.game.type.inv.InvStackType
import org.rsmod.game.type.inv.InvType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * Team minigame rewards, free (Ryan's rule: team minigames aren't played here, so their reward
 * NPCs hand out the rewards at no cost). Castle Wars (Lanthus), Soul Wars (Nomad), Trouble Brewing
 * (Honest Jimmy), Pest Control (Void Knight), Barbarian Assault (Commander Connad), Fishing Trawler
 * (Murphy: the angler outfit), Last Man Standing (Justine). Clan Wars has no rewards.
 *
 * Each opens a free shop (sell percentage 0, see StandardGpShopOperations) on the NPC's reward
 * op, stocked with every fixed reward item on the OSRS Wiki page (rewards.tsv). Not included:
 * random rolls (BA gambles), imbues (Soul Wars), PC's herb/seed/mineral packs and LMS's animation
 * unlocks. Trouble Brewing's medium clue ("map") comes from Honest Jimmy's Talk-to instead, free
 * per Ryan team-rewards rule ([talkHonestJimmy]). Later polish: each minigame's own reward
 * interface.
 *
 * Minigame pets (Ryan 12-07: every minigame pet easy to get) for minigames not playable here are
 * stocked free too: the penance queen (Connad), Lil' creator (Nomad), and two pet shops, at
 * TzHaar-Mej-Jal (TzRek-Jad, Jal-nib-rek, Smol heredit) and Ignisia (Phoenix, Youngllef). Bryn
 * (Gauntlet) and Minimus (Colosseum) aren't spawned here, so their pets are hosted there instead.
 * Buying a pet marks it owned through the pets module (ShopBoughtEvent).
 */
class TeamRewardsScript
@Inject
constructor(
    private val shops: Shops,
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private companion object {
        const val HONEST_JIMMY = "honest_jimmy"
    }

    override fun ScriptContext.startup() {
        var bound = 0
        for (shop in TeamRewardsData.shops) {
            val npc = TeamRewardsNpcs.byName.getValue(shop.npc)
            val ops = npcTypes[npc].op.map { it?.trim() }
            val op = ops.indexOfFirst { it.equals(shop.op, ignoreCase = true) } + 1
            if (op <= 0) {
                logger.warn { "Team rewards: ${shop.npc} has no '${shop.op}' op (${ops}); skipped." }
                continue
            }
            // A Talk-to vendor goes through QuestTalk (as generic-shops does), so a quest can claim the
            // conversation (Recipe for Disaster: Murphy); with no quest wanting it the npc's own
            // conversation (Murphy's Wiki dialogue) or the shop runs.
            if (op == 1 && ops.getOrNull(0).equals("Talk-to", ignoreCase = true)) {
                with(QuestTalk) {
                    if (shop.npc == "murphy") {
                        default(npcTypes, npc) { talkMurphy(it) { open(shop) } }
                    } else {
                        default(npcTypes, npc) { open(shop) }
                    }
                }
                bound++
                continue
            }
            if (isNpcOpBound(npc, op)) {
                logger.warn { "Team rewards: ${shop.npc} op $op is already bound; skipped." }
                continue
            }
            bindOp(npc, op) { open(shop) }
            bound++
            // Honest Jimmy's Talk-to: his Wiki conversation; "the stuff" opens this same shop.
            if (shop.npc == HONEST_JIMMY && ops.getOrNull(0).equals("Talk-to", ignoreCase = true)) {
                with(QuestTalk) {
                    default(npcTypes, npc) { talkHonestJimmy(it, objRepo) { open(shop) } }
                }
            }
        }
        logger.info { "Team rewards: bound $bound free reward shops." }
        onEvent<ShopBoughtEvent> { unlockGoldenSpec(player, obj.internalName) }
    }

    /**
     * LMS's golden godsword special attacks (Wiki "Animation overrides": unlocked at Justine's
     * shop): the bought obj is the unlock itself, so it's taken back and its varbit set for good.
     * The collection log has already recorded the buy (its own ShopBoughtEvent listener).
     */
    private fun unlockGoldenSpec(player: Player, obj: String?) {
        val varbit = GoldenSpecVarbits.byObj[obj] ?: return
        val type = TeamRewardsObjs.byName[obj] ?: return
        for (slot in player.inv.indices) {
            if (player.inv[slot]?.id == type.id) player.inv[slot] = null
        }
        if (player.vars[varbit] != 0) {
            player.mes("You have already unlocked that special attack.") // Authored (not Wiki).
            return
        }
        VarPlayerIntMapSetter.set(player, varbit, 1)
        player.mes("You unlock the golden special attack for that godsword.") // Authored (not Wiki).
    }

    private fun ScriptContext.bindOp(npc: NpcType, op: Int, action: ProtectedAccess.() -> Unit) {
        when (op) {
            1 -> onOpNpc1(npc) { action() }
            2 -> onOpNpc2(npc) { action() }
            3 -> onOpNpc3(npc) { action() }
            4 -> onOpNpc4(npc) { action() }
            5 -> onOpNpc5(npc) { action() }
        }
    }

    private fun ProtectedAccess.open(shop: TeamRewardsData.ShopDef) {
        shops.open(
            player = player,
            title = shop.title,
            shopInv = TeamRewardsInvs.byName.getValue(shop.key),
            buyPercentage = 0.0,
            sellPercentage = 0.0,
            changePercentage = 0.0,
            subtext = "Free (minigame rewards)",
        )
    }
}

internal object TeamRewardsData {
    class ShopDef(val key: String, val npc: String, val op: String, val title: String) {
        val items = ArrayList<String>()
    }

    val shops: List<ShopDef> by lazy {
        val input =
            checkNotNull(TeamRewardsData::class.java.getResourceAsStream("rewards.tsv")) {
                "rewards.tsv not found"
            }
        val out = ArrayList<ShopDef>()
        for (line in input.bufferedReader().use { it.readLines() }) {
            val parts = line.split('\t')
            when (parts[0]) {
                "shop" -> out += ShopDef(parts[1], parts[2], parts[3], parts[4])
                "item" -> out.last().items += parts[1]
            }
        }
        out
    }

    fun invName(key: String): String = "minigame_rewards_$key"
}

internal object TeamRewardsInvs : InvReferences() {
    val byName: Map<String, InvType> =
        TeamRewardsData.shops.associate { it.key to find(TeamRewardsData.invName(it.key)) }
}

internal object TeamRewardsObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        TeamRewardsData.shops.flatMap { it.items }.distinct().associateWith { find(it) }
}

internal object TeamRewardsNpcs : NpcReferences() {
    val byName: Map<String, NpcType> =
        TeamRewardsData.shops.map { it.npc }.distinct().associateWith { find(it) }
}

/** `item_redemption` bits 9-16: one 2-bit unlock per godsword (1 = unlocked). */
internal object GoldenSpecVarbits : VarBitReferences() {
    val byObj =
        mapOf(
            "bh_ags_spec" to find("bh_unlocks_ags_spec"),
            "bh_bgs_spec" to find("bh_unlocks_bgs_spec"),
            "bh_sgs_spec" to find("bh_unlocks_sgs_spec"),
            "bh_zgs_spec" to find("bh_unlocks_zgs_spec"),
        )
}

/** Custom shop invs (ui range 65301..65309), one per minigame. */
internal object TeamRewardsInvBuilder : InvBuilder() {
    init {
        for (shop in TeamRewardsData.shops) {
            build(TeamRewardsData.invName(shop.key)) {
                scope = InvScope.Shared
                stack = InvStackType.Always
                size = shop.items.size.coerceAtLeast(1)
                restock = true
                allStock = false
                for (item in shop.items) {
                    stock.add(stock(TeamRewardsObjs.byName.getValue(item), count = STOCK, restockCycles = 1))
                }
            }
        }
    }

    private const val STOCK = 100
}
