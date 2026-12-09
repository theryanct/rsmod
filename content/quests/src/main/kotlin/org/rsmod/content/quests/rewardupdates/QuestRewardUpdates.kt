package org.rsmod.content.quests.rewardupdates

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.sheepherder.SheepHerder.Companion.SHEEP_HERDER
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * Rewards OSRS added to quests that were already built here (Wiki update "Quest Month Kick Off, TFA
 * Tweaks & More", 3 Nov 2026). One table drives both paths, so they can't drift apart:
 * - each quest's own completion grant calls [grantUpdate] (new completions);
 * - [QuestRewardCatchUpScript] calls it at login for players who finished the quest before this
 *   shipped (Ryan approved the retro-grant 2026-12-08).
 *
 * Each quest has a bit in the saved server-only varp `qmko_catchup`; [grantUpdate] sets it, so a
 * player never gets an update twice. Items go to the inventory, else the bank, never the floor; if
 * neither has room nothing is granted and the bit stays clear, so the next login retries.
 *
 * Not here on purpose: Pirate's Treasure (800 Cooking), Clock Tower (1,000 Firemaking) and Below
 * Ice Mountain (1,200 Mining) granted their XP since they were built (d5cdfa639), and Daddy's
 * Home's quest point is recomputed from completed quests. Demon Slayer's lamps come from Aris after
 * the quest in OSRS; here they come with the completion grant.
 */
@Singleton
public class QuestRewardUpdates @Inject constructor(private val xpMods: XpModifiers) {
    public sealed interface Reward

    public data class Xp(val stat: StatType, val xp: Double) : Reward

    public data class Item(val obj: ObjType, val count: Int = 1) : Reward

    public class Update(
        public val quest: QuestDef,
        public val bit: Int,
        public val rewards: List<Reward>,
    )

    /**
     * Grants [quest]'s update unless the player already has it. Returns `false` only when its items
     * fit neither the inventory nor the bank (nothing granted; retried at the next login).
     */
    public fun ProtectedAccess.grantUpdate(quest: QuestDef, announce: Boolean = false): Boolean {
        val update = updateFor(quest) ?: return true
        if (player.hasUpdate(update)) return true
        if (!addItems(update.rewards.filterIsInstance<Item>())) return false
        for (reward in update.rewards) {
            if (reward is Xp) statAdvance(reward.stat, reward.xp * xpMods.get(player, reward.stat))
        }
        VarPlayerIntMapSetter.set(
            player,
            UpdateVarps.catchup,
            vars[UpdateVarps.catchup] or (1 shl update.bit),
        )
        if (announce) mes("You receive the updated reward for ${quest.name}.")
        return true
    }

    /** Adds every item (inventory first, else the bank); all or nothing. */
    private fun ProtectedAccess.addItems(items: List<Item>): Boolean {
        val added = ArrayList<Pair<Inventory, Item>>()
        for (item in items) {
            val into =
                listOf(inv, bank).firstOrNull { target ->
                    invAdd(target, item.obj, item.count).success
                }
            if (into == null) {
                for ((target, done) in added) invDel(target, done.obj, done.count)
                return false
            }
            added += into to item
        }
        return true
    }

    public companion object {
        /** Bits are saved: never reuse or renumber one. */
        public val UPDATES: List<Update> by lazy {
            listOf(
                Update(
                    PRINCE_ALI_RESCUE,
                    0,
                    listOf(Xp(stats.smithing, 500.0), Xp(stats.crafting, 500.0)),
                ),
                Update(RUNE_MYSTERIES, 1, listOf(Xp(stats.runecrafting, 500.0))),
                Update(ROMEO_AND_JULIET, 2, listOf(Item(UpdateObjs.randj_lamp))),
                Update(SHIELD_OF_ARRAV, 3, listOf(Item(UpdateObjs.soa_lamp))),
                Update(DEMON_SLAYER, 4, listOf(Item(UpdateObjs.demon_slayer_lamp, 2))),
                Update(BLACK_KNIGHTS_FORTRESS, 5, listOf(Item(UpdateObjs.bkf_lamp, 2))),
                Update(ERNEST, 6, listOf(Item(UpdateObjs.ernest_chicken_lamp))),
                Update(MERLINS_CRYSTAL, 7, listOf(Xp(stats.firemaking, 1_000.0))),
                Update(SHEEP_HERDER, 8, listOf(Xp(stats.hunter, 1_000.0))),
                // Forward fix (Ryan hadn't started it on 3 Nov 2026; the bit just guards the
                // grant).
                Update(
                    LOST_CITY,
                    9,
                    listOf(Xp(stats.woodcutting, 1_500.0), Xp(stats.crafting, 1_500.0)),
                ),
            )
        }

        public fun updateFor(quest: QuestDef): Update? =
            UPDATES.firstOrNull { it.quest.name == quest.name }

        public fun Player.hasUpdate(update: Update): Boolean =
            vars[UpdateVarps.catchup] and (1 shl update.bit) != 0
    }
}

/**
 * One-time login catch-up: a player who completed a quest before its [QuestRewardUpdates] entry
 * shipped gets the new reward once, with a message per quest.
 */
public class QuestRewardCatchUpScript
@Inject
constructor(
    private val protectedAccess: ProtectedAccessLauncher,
    private val updates: QuestRewardUpdates,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { catchUp(player) }
    }

    private fun catchUp(player: Player) {
        val pending =
            QuestRewardUpdates.UPDATES.filter {
                player.isQuestComplete(it.quest) &&
                    !with(QuestRewardUpdates) { player.hasUpdate(it) }
            }
        if (pending.isEmpty()) return
        val launched =
            protectedAccess.launch(player) {
                for (update in pending) {
                    val granted = with(updates) { grantUpdate(update.quest, announce = true) }
                    if (!granted) {
                        // Authored (not OSRS): retried at the next login.
                        mes(
                            "Your inventory and bank are full: the updated reward for ${update.quest.name} waits for your next login."
                        )
                    }
                }
            }
        if (!launched)
            logger.info { "Quest reward catch-up deferred for ${player.username} (busy)." }
    }
}

/** Custom (skilling overflow range, 65454): bit n = [QuestRewardUpdates.UPDATES] bit n granted. */
public object UpdateVarpBuilds : VarpBuilder() {
    init {
        build("qmko_catchup")
    }
}

internal object UpdateVarps : VarpReferences() {
    val catchup = find("qmko_catchup")
}

internal object UpdateObjs : ObjReferences() {
    val randj_lamp = find("randj_lamp")
    val soa_lamp = find("soa_lamp")
    val demon_slayer_lamp = find("demon_slayer_lamp")
    val bkf_lamp = find("bkf_lamp")
    val ernest_chicken_lamp = find("ernest_chicken_lamp")
}
