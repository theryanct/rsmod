package org.rsmod.content.other.skillcapes

import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.stat.Skillcapes
import org.rsmod.api.player.stat.statBase
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType

/**
 * Shared skillcape sale steps (OSRS Wiki "Cape of Accomplishment"): 99,000 coins buys the cape and
 * its hood; the trimmed cape when the player has 99 in at least one other skill. Level checks go
 * through [Skillcapes.buyRefusal] (plus the base level itself, for capes without the param).
 */
internal object SkillcapeSale {
    const val PRICE = 99_000

    /** Standard Wiki lines shared by almost every master (each master's transcript has them). */
    const val NO_MONEY_PLAYER = "But, unfortunately, I don't have enough money with me."
    const val NO_MONEY_NPC = "Well, come back and see me when you do."
    const val NO_SPACE =
        "Unfortunately all Skillcapes are only available with a free hood, it's part of a skill " +
            "promotion deal; buy one get one free, you know. So you'll need to free up some " +
            "inventory space before I can sell you one."
    const val HOOD_ASK = "May I have another hood for my cape, please?"
    const val HOOD_FREE = "Most certainly, and free of charge!"
    const val HOOD_NO_SPACE =
        "You don't appear to have enough space in your inventory, come back and see me when you do."
    const val WITH_PRIDE = "Excellent! Wear that cape with pride my friend."

    class CapeObjs(val cape: ObjType, val trimmed: ObjType, val hood: ObjType)

    private val byStat: Map<Int, CapeObjs> by lazy {
        mapOf(
            stats.attack.id to CapeObjs(objs.attack_skillcape, objs.attack_skillcape_t, objs.attack_hood),
            stats.defence.id to CapeObjs(objs.defence_skillcape, objs.defence_skillcape_t, objs.defence_hood),
            stats.strength.id to CapeObjs(objs.strength_skillcape, objs.strength_skillcape_t, objs.strength_hood),
            stats.hitpoints.id to CapeObjs(objs.hitpoints_skillcape, objs.hitpoints_skillcape_t, objs.hitpoints_hood),
            stats.ranged.id to CapeObjs(objs.ranged_skillcape, objs.ranged_skillcape_t, objs.ranged_hood),
            stats.prayer.id to CapeObjs(objs.prayer_skillcape, objs.prayer_skillcape_t, objs.prayer_hood),
            stats.magic.id to CapeObjs(objs.magic_skillcape, objs.magic_skillcape_t, objs.magic_hood),
            stats.cooking.id to CapeObjs(objs.cooking_skillcape, objs.cooking_skillcape_t, objs.cooking_hood),
            stats.woodcutting.id to CapeObjs(objs.woodcutting_skillcape, objs.woodcutting_skillcape_t, objs.woodcutting_hood),
            stats.fletching.id to CapeObjs(objs.fletching_skillcape, objs.fletching_skillcape_t, objs.fletching_hood),
            stats.fishing.id to CapeObjs(objs.fishing_skillcape, objs.fishing_skillcape_t, objs.fishing_hood),
            stats.firemaking.id to CapeObjs(objs.firemaking_skillcape, objs.firemaking_skillcape_t, objs.firemaking_hood),
            stats.crafting.id to CapeObjs(objs.crafting_skillcape, objs.crafting_skillcape_t, objs.crafting_hood),
            stats.smithing.id to CapeObjs(objs.smithing_skillcape, objs.smithing_skillcape_t, objs.smithing_hood),
            stats.mining.id to CapeObjs(objs.mining_skillcape, objs.mining_skillcape_t, objs.mining_hood),
            stats.herblore.id to CapeObjs(objs.herblore_skillcape, objs.herblore_skillcape_t, objs.herblore_hood),
            stats.agility.id to CapeObjs(objs.agility_skillcape, objs.agility_skillcape_t, objs.agility_hood),
            stats.thieving.id to CapeObjs(objs.thieving_skillcape, objs.thieving_skillcape_t, objs.thieving_hood),
            stats.slayer.id to CapeObjs(objs.slayer_skillcape, objs.slayer_skillcape_t, objs.slayer_hood),
            stats.farming.id to CapeObjs(objs.farming_skillcape, objs.farming_skillcape_t, objs.farming_hood),
            stats.runecrafting.id to CapeObjs(objs.runecrafting_skillcape, objs.runecrafting_skillcape_t, objs.runecrafting_hood),
            stats.hunter.id to CapeObjs(objs.hunter_skillcape, objs.hunter_skillcape_t, objs.hunter_hood),
            stats.construction.id to CapeObjs(objs.construction_skillcape, objs.construction_skillcape_t, objs.construction_hood),
            stats.sailing.id to CapeObjs(SkillcapeObjs.sailing_cape, SkillcapeObjs.sailing_cape_t, SkillcapeObjs.sailing_hood),
        )
    }

    fun capes(skill: StatType): CapeObjs? = byStat[skill.id]

    fun has99(player: Player, skill: StatType): Boolean = player.statBase(skill) >= skill.maxLevel

    /** 99 in [skill] and [Skillcapes.buyRefusal] lets the player buy its untrimmed cape. */
    fun Dialogue.mayBuy(skill: StatType): Boolean {
        if (!has99(player, skill)) return false
        val capes = capes(skill) ?: return false
        return Skillcapes.buyRefusal(player, access.ocUncert(capes.cape)) == null
    }

    /** Has the cape (either version) in the inventory or worn: the Wiki's "Skillcape / Hood". */
    fun Dialogue.ownsCape(skill: StatType): Boolean {
        val capes = capes(skill) ?: return false
        return listOf(capes.cape, capes.trimmed).any {
            access.invTotal(player.inv, it) > 0 || access.invTotal(player.worn, it) > 0
        }
    }

    enum class Paid {
        Sold,
        NoMoney,
        NoSpace,
        Refused,
    }

    /**
     * Takes 99,000 coins and gives the cape (trimmed with a second 99) and hood. Needs two free
     * slots, counting the coin slot that paying exactly 99,000 empties.
     */
    fun Dialogue.pay(skill: StatType): Paid {
        val capes = capes(skill) ?: return Paid.Refused
        val trimmed = Skillcapes.count99s(player) >= 2
        val cape = if (trimmed) capes.trimmed else capes.cape
        if (!has99(player, skill)) return Paid.Refused
        if (Skillcapes.buyRefusal(player, access.ocUncert(cape)) != null) return Paid.Refused
        val coins = access.invTotal(player.inv, objs.coins)
        if (coins < PRICE) return Paid.NoMoney
        val freed = if (coins == PRICE) 1 else 0
        if (player.inv.freeSpace() + freed < 2) return Paid.NoSpace
        access.invDel(player.inv, objs.coins, PRICE)
        access.invAdd(player.inv, cape)
        access.invAdd(player.inv, capes.hood)
        return Paid.Sold
    }

    /** Runs the standard not-enough-money / no-space lines; true when the cape was sold. */
    suspend fun Dialogue.payStandard(
        skill: StatType,
        noMoneyPlayer: String = NO_MONEY_PLAYER,
        noMoneyNpc: String = NO_MONEY_NPC,
        noSpace: String = NO_SPACE,
    ): Boolean =
        when (pay(skill)) {
            Paid.Sold -> true
            Paid.NoMoney -> {
                chatPlayer(sad, noMoneyPlayer)
                chatNpc(neutral, noMoneyNpc)
                false
            }
            Paid.NoSpace -> {
                chatNpc(neutral, noSpace)
                false
            }
            Paid.Refused -> false
        }

    /**
     * The Wiki's free replacement hood: [ask] from the player, then the hood (one free slot) and
     * "[giver] hands you another hood for your skillcape.".
     */
    suspend fun Dialogue.hood(
        skill: StatType,
        giver: String,
        ask: String = HOOD_ASK,
        noSpace: String = HOOD_NO_SPACE,
        free: String = HOOD_FREE,
    ) {
        val capes = capes(skill) ?: return
        chatPlayer(quiz, ask)
        if (player.inv.isFull()) {
            chatNpc(neutral, noSpace)
            return
        }
        chatNpc(happy, free)
        access.invAdd(player.inv, capes.hood)
        objbox(capes.hood, "$giver hands you another hood for your skillcape.")
    }

    /** With the cape already owned the Wiki asks "Skillcape / Hood" first; true = skillcape. */
    suspend fun Dialogue.capeOrHood(skill: StatType, giver: String): Boolean {
        if (!ownsCape(skill)) return true
        val cape = choice2("Skillcape", true, "Hood", false)
        if (!cape) hood(skill, giver)
        return cape
    }
}
