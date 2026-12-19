package org.rsmod.content.quests.shadesofmortton

import jakarta.inject.Inject
import org.rsmod.api.config.refs.currencies
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvScope
import org.rsmod.game.type.inv.InvStackType
import org.rsmod.game.type.inv.InvStock
import org.rsmod.game.type.inv.InvType
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.inv.UnpackedInvType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Shades of Mort'ton (OSRS Wiki). Progress lives in the cache quest varp `morttonquest` (339, db end
 * state 85); flags in custom varp `mortton_flags`. The stages are ours:
 * - 5 the diary from the shelf in the south-west house is read (the quest start prompt);
 * - 10 the player has made Serum 207 (tarromin potion (unf) + ashes, 15 Herblore);
 * - 20-25 Razmire (cured with Serum 207) asks for five Loar Shades: each kill after that adds one;
 * - 30 Razmire takes two of the five remains and opens his stores;
 * - 40 Ulsquire (cured) is shown one remains; 50 he has explained the remains and the temple;
 * - 55 the temple ([MorttonTemple]) has been repaired at least once; 60 sacred oil made at its
 *   lit altar; 65 pyre logs made ([MorttonPyres]); 70 logs on a funeral pyre; 75 remains on them;
 *   80 lit (a reward on the stand); 85 Ulsquire hears of it: 3 QP, 2,000 Herblore and 2,000
 *   Crafting XP (cache db 20000 / 20000 tenths; Wiki 2,000 / 2,000).
 *
 * Razmire and Ulsquire stand afflicted (spawn types `*_afflicted`); a dose of Serum 207 turns the
 * npc into the cured type for [CURE_TICKS] (for everyone, as on the Wiki), Serum 208 cures them
 * for that player for good (they still look afflicted until talked to). The other afflicted talk
 * nonsense and turn into Mort'ton locals with a small reward when given a serum.
 *
 * Simplified: the diary shows its pages as message boxes (no book interface); the temporary cure
 * lasts a fixed [CURE_TICKS]; Razmire's stores restock from their Wiki stock (packs omitted);
 * starting needs Priest in Peril done (authored message otherwise).
 */
class ShadesOfMortton
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val invTypes: InvTypeList,
    private val objRepo: ObjRepository,
    private val shops: Shops,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (type in listOf(SmNpcs.razmire, SmNpcs.razmire_afflicted)) {
                register(npcTypes, type, SHADES_OF_MORTTON, wants = { state < COMPLETE }) { talkRazmireAny(it) }
                default(npcTypes, type) { talkRazmireAny(it) }
            }
            for (type in listOf(SmNpcs.ulsquire, SmNpcs.ulsquire_afflicted)) {
                register(npcTypes, type, SHADES_OF_MORTTON, wants = { state < COMPLETE }) { talkUlsquireAny(it) }
                default(npcTypes, type) { talkUlsquireAny(it) }
            }
            for (type in SmNpcs.afflicted) {
                if (!isNpcOpBound(type, 1)) default(npcTypes, type) { gibberish(it) }
            }
            for (type in SmNpcs.locals) {
                if (!isNpcOpBound(type, 1)) default(npcTypes, type) { talkLocal(it) }
            }
        }
        for (type in listOf(SmNpcs.razmire, SmNpcs.razmire_afflicted)) {
            for (dose in SmObjs.serum207) onOpNpcU(type, dose) { serumOnRazmire(it.npc, dose) }
            for (dose in SmObjs.serum208) onOpNpcU(type, dose) { permOnRazmire(it.npc, dose) }
        }
        for (type in listOf(SmNpcs.ulsquire, SmNpcs.ulsquire_afflicted)) {
            for (dose in SmObjs.serum207) onOpNpcU(type, dose) { serumOnUlsquire(it.npc, dose) }
            for (dose in SmObjs.serum208) onOpNpcU(type, dose) { permOnUlsquire(it.npc, dose) }
        }
        for (type in SmNpcs.afflicted + SmNpcs.locals) {
            for (dose in SmObjs.serum207) onOpNpcU(type, dose) { serumOnVillager(it.npc, dose, perm = false) }
            for (dose in SmObjs.serum208) onOpNpcU(type, dose) { serumOnVillager(it.npc, dose, perm = true) }
        }
        // The cured Razmire's store ops (op3 Trade-General-Store, op4 Trade-Builders-Store).
        if (!isNpcOpBound(SmNpcs.razmire, 3)) onOpNpc3(SmNpcs.razmire) { tradeOp(it.npc, general = true) }
        if (!isNpcOpBound(SmNpcs.razmire, 4)) onOpNpc4(SmNpcs.razmire) { tradeOp(it.npc, general = false) }

        onLocOpLabel(locTypes, SmLocs.shelf, "Search") { searchShelf() }
        onLocOpLabel(locTypes, SmLocs.smashed_table, "Search") { searchTable() }
        onHeldOpLabel(objTypes, SmObjs.diary, "Read") { readDiary() }
        if (!pairBound(eventBus, SmObjs.tarromin_unf, SmObjs.ashes)) {
            onOpHeldU(SmObjs.tarromin_unf, SmObjs.ashes) { makeSerum() }
        }
        onEvent<NpcKilledEvent> { shadeKilled(this) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(SHADES_OF_MORTTON)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(SHADES_OF_MORTTON, value)
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SmHooks = SmHooks(this)) =
        runHub(npc, SmDialogue.quest, title, hooks)

    /* The diary and the house */

    private suspend fun ProtectedAccess.searchShelf() {
        if (carries(SmObjs.diary)) {
            mes("You find nothing useful here.") // Wiki {{mes}}
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, SmObjs.diary)
        section(null, "Finding the diary")
    }

    private suspend fun ProtectedAccess.searchTable() {
        if (player.hasSmFlag(FLAG_TABLE)) {
            mes("You search the table but find nothing.") // Wiki {{mes}}
            return
        }
        player.setSmFlag(FLAG_TABLE)
        invAddOrDrop(objRepo, SmObjs.grimy_tarromin, 2)
        invAddOrDrop(objRepo, SmObjs.grimy_rogues_purse)
        section(null, "Searching the smashed table")
    }

    private suspend fun ProtectedAccess.readDiary() {
        if (state == 0) {
            if (!player.isQuestComplete(PRIEST_IN_PERIL)) {
                // Authored (not Wiki): the quest needs Priest in Peril.
                mes("You need to have completed Priest in Peril to start this quest.")
                return
            }
            val hooks = SmHooks(this)
            section(null, "Reading the book", hooks)
            if ("Yes." !in hooks.picked || state != 0) return
            setState(READ)
        }
        startDialogue { for (page in DIARY_PAGES) mesbox(page) }
    }

    private suspend fun ProtectedAccess.makeSerum() {
        if (state < READ) {
            mes("You don't know how to make that.") // Authored (not Wiki): the diary has the recipe.
            return
        }
        if (stat(stats.herblore) < SERUM_LEVEL) {
            mes("You need a Herblore level of $SERUM_LEVEL to make this potion.") // Authored (not Wiki).
            return
        }
        // Wiki: no make-x; it keeps going until the supplies run out.
        while (carries(SmObjs.tarromin_unf) && carries(SmObjs.ashes)) {
            anim(SmSeqs.mix)
            invDel(inv, SmObjs.tarromin_unf)
            invDel(inv, SmObjs.ashes)
            invAdd(inv, SmObjs.serum207[2])
            statAdvance(stats.herblore, SERUM_XP * xpMods.get(player, stats.herblore))
            mes("You make serum 207.") // Wiki {{mes}}
            if (state == READ) setState(MADE_SERUM)
            weakDelay(2)
        }
    }

    /* The Loar Shades */

    private fun shadeKilled(event: NpcKilledEvent) {
        val ids = setOf(event.npc.type.id, event.npc.visType.id)
        if (SmNpcs.loar_shade.id !in ids && SmNpcs.loar_shadow.id !in ids) return
        val player = event.hero
        val state = player.questState(SHADES_OF_MORTTON)
        if (state !in KILLS until KILLS_DONE) return
        val kills = (state - KILLS) / KILL_STEP + 1
        val next =
            when (state) {
                KILLS -> ONE_KILLED
                ONE_KILLED -> TWO_KILLED
                TWO_KILLED -> THREE_KILLED
                THREE_KILLED -> FOUR_KILLED
                else -> KILLS_DONE
            }
        player.setQuestState(SHADES_OF_MORTTON, next)
        player.mes(KILL_MES[kills - 1]) // Wiki {{mes}}
    }

    /* Razmire */

    private suspend fun ProtectedAccess.talkRazmireAny(npc: Npc) {
        if (npc.visType.id == SmNpcs.razmire.id) {
            talkRazmire(npc)
        } else if (player.hasSmFlag(FLAG_RAZMIRE_CURED)) {
            // Wiki: permanently cured, he turns back to normal when talked to.
            npc.transmog(npcTypes[SmNpcs.razmire], CURE_TICKS)
            talkRazmire(npc)
        } else {
            gibberish(npc)
        }
    }

    private suspend fun ProtectedAccess.talkRazmire(npc: Npc) {
        val st = state
        if (st >= COMPLETE) {
            razmireStores(npc, SmDialogue.razmire, "After Shades of Mort'ton")
            return
        }
        when {
            st < KILLS -> acceptKills(npc, "Talking to him again before accepting to kill shades")
            st < KILLS_DONE -> section(npc, "Returning before killing 5 shade remains")
            st == KILLS_DONE && !carries(SmObjs.remains[0], KILLS_NEEDED) ->
                section(npc, "Returning without the five shade remains")
            st == KILLS_DONE -> giveRazmireRemains(npc)
            st >= BURNED -> razmireStores(npc, SmDialogue.quest, "Returning to Razmire after burning shade remains")
            st == REPAIRED -> razmireStores(npc, SmDialogue.quest, "Returning to Razmire before making sacred oil")
            else -> razmireStores(npc, SmDialogue.quest, "Talking to Razmire again")
        }
    }

    private suspend fun ProtectedAccess.acceptKills(npc: Npc, title: String) {
        val hooks = SmHooks(this)
        section(npc, title, hooks)
        if (ACCEPT in hooks.picked && state == MADE_SERUM) setState(KILLS)
    }

    private suspend fun ProtectedAccess.giveRazmireRemains(npc: Npc) {
        val hooks =
            SmHooks(
                this,
                boxes =
                    mapOf(
                        "Razmire takes two Shade remains." to {
                            if (carries(SmObjs.remains[0], RAZMIRE_TAKES)) {
                                invDel(inv, SmObjs.remains[0], RAZMIRE_TAKES)
                                if (state == KILLS_DONE) setState(GAVE_RAZMIRE)
                            }
                            false
                        }
                    ),
            )
        section(npc, "Giving Razmire his shades", hooks)
        openPickedStore(hooks)
    }

    private suspend fun ProtectedAccess.razmireStores(
        npc: Npc,
        dialogue: QuestDialogue,
        section: String,
    ) {
        val hooks = SmHooks(this)
        runHub(npc, dialogue, section, hooks)
        openPickedStore(hooks)
    }

    private fun ProtectedAccess.openPickedStore(hooks: SmHooks) {
        if (state < GAVE_RAZMIRE) return
        when (hooks.last) {
            GENERAL_STORE -> openStore(general = true)
            BUILDING_STORE,
            MATERIALS -> openStore(general = false)
        }
    }

    private suspend fun ProtectedAccess.tradeOp(npc: Npc, general: Boolean) {
        if (state < GAVE_RAZMIRE) {
            // Wiki: his stock is packed away until five Shades are dealt with.
            val option = if (general) "Can I see your general store please" else "Can I see your build supplies store please"
            val hooks = SmHooks(this)
            startDialogue(npc) {
                QuestDialogueRunner(hooks, smSpeakers)
                    .run(this, SmDialogue.quest.branch("Curing Razmire", option))
            }
            if (ACCEPT in hooks.picked && state == MADE_SERUM) setState(KILLS)
            return
        }
        openStore(general)
    }

    private suspend fun ProtectedAccess.serumOnRazmire(npc: Npc, dose: ObjType) {
        if (state < MADE_SERUM) {
            runHub(npc, SmDialogue.razmire, "Using a serum 207 on him before making one in the quest", SmHooks(this))
            gibberish(npc)
            return
        }
        if (!useDose(SmObjs.serum207, dose)) return
        npc.transmog(npcTypes[SmNpcs.razmire], CURE_TICKS)
        if (state == MADE_SERUM) acceptKills(npc, "Curing Razmire") else talkRazmire(npc)
    }

    private suspend fun ProtectedAccess.permOnRazmire(npc: Npc, dose: ObjType) {
        if (player.hasSmFlag(FLAG_RAZMIRE_CURED)) {
            runHub(npc, SmDialogue.razmire, "Using serum 208 on him again", SmHooks(this))
            return
        }
        if (!useDose(SmObjs.serum208, dose)) return
        player.setSmFlag(FLAG_RAZMIRE_CURED)
        npc.transmog(npcTypes[SmNpcs.razmire], CURE_TICKS)
        val coins = rng.of(186, 197)
        // Paid with the cure (set above): a chat closed before the box lost the coins for good.
        invAddOrDrop(objRepo, SmObjs.coins, coins)
        val hooks =
            SmHooks(
                this,
                rewrites = mapOf("Razmire gives you [186-197] gold coins" to "Razmire gives you $coins gold coins"),
            )
        runHub(npc, SmDialogue.razmire, "Using Serum 208 on him", hooks)
        openPickedStore(hooks)
    }

    /* Razmire's stores (Wiki: General Store 1300/400/30, Builders Merchants 1050/950/40). */

    private val generalStore: Inventory by lazy {
        storeInv(
            SmInvs.general,
            general = true,
            listOf(
                Triple(SmObjs.pot, 3, 100),
                Triple(SmObjs.jug, 2, 100),
                Triple(SmObjs.shears, 2, 100),
                Triple(SmObjs.bucket, 2, 100),
                Triple(SmObjs.tinderbox, 2, 100),
                Triple(SmObjs.chisel, 2, 100),
                Triple(SmObjs.hammer, 5, 100),
                Triple(SmObjs.olive_oil[3], 150, 10),
                Triple(SmObjs.vial_water, 100, 100),
                Triple(SmObjs.pot_flour, 100, 10),
                Triple(SmObjs.flamtaer_hammer, 3, 10),
            ),
        )
    }

    private val buildersStore: Inventory by lazy {
        storeInv(
            SmInvs.builders,
            general = false,
            listOf(
                Triple(SmObjs.limestone, 1000, 10),
                Triple(SmObjs.brick, 1000, 10),
                Triple(SmObjs.timber, 1000, 10),
                Triple(SmObjs.paste, 1000, 10),
                Triple(SmObjs.plank, 10, 1000),
            ),
        )
    }

    /**
     * The cache invs carry no stock (the Wiki shop generator skipped Razmire), so the store is a
     * shared runtime inventory over the same inv id with the Wiki stock (cache types untouched).
     */
    private fun storeInv(type: InvType, general: Boolean, stock: List<Triple<ObjType, Int, Int>>): Inventory {
        val base = invTypes[type]
        val unpacked =
            UnpackedInvType(
                scope = InvScope.Shared,
                stack = InvStackType.Always,
                size = maxOf(base.size, stock.size),
                restock = true,
                allStock = general,
                protect = false,
                runWeight = false,
                dummyInv = false,
                placeholders = false,
                stock =
                    Array<InvStock?>(stock.size) { index ->
                        val (obj, count, cycles) = stock[index]
                        InvStock(obj, count, cycles)
                    },
                internalId = type.id,
                internalName = base.internalName ?: "razmire_store",
            )
        return Inventory.create(unpacked)
    }

    private fun ProtectedAccess.openStore(general: Boolean) {
        if (general) {
            shops.open(
                player = player,
                title = "Razmire General Store.",
                shopInv = generalStore,
                sideInv = player.inv,
                currency = currencies.standard_gp,
                buyPercentage = 40.0,
                sellPercentage = 130.0,
                changePercentage = 3.0,
                subtext = Shops.DEFAULT_SUBTEXT,
            )
        } else {
            shops.open(
                player = player,
                title = "Razmire Builders Merchants.",
                shopInv = buildersStore,
                sideInv = player.inv,
                currency = currencies.standard_gp,
                buyPercentage = 95.0,
                sellPercentage = 105.0,
                changePercentage = 4.0,
                subtext = Shops.DEFAULT_SUBTEXT,
            )
        }
    }

    /* Ulsquire */

    private suspend fun ProtectedAccess.talkUlsquireAny(npc: Npc) {
        if (npc.visType.id == SmNpcs.ulsquire.id) {
            talkUlsquire(npc)
        } else if (player.hasSmFlag(FLAG_ULSQUIRE_CURED)) {
            npc.transmog(npcTypes[SmNpcs.ulsquire], CURE_TICKS)
            talkUlsquire(npc)
        } else {
            gibberish(npc)
        }
    }

    private suspend fun ProtectedAccess.talkUlsquire(npc: Npc) {
        val st = state
        when {
            st >= COMPLETE -> runHub(npc, SmDialogue.ulsquire, "After Shades of Mort'ton", SmHooks(this))
            st < KILLS && !player.hasSmFlag(FLAG_ULSQUIRE_MET) -> {
                player.setSmFlag(FLAG_ULSQUIRE_MET)
                section(npc, "Curing Ulsquire")
            }
            st < KILLS -> section(npc, "Talking to him again")
            st <= KILLS_DONE -> section(npc, "Talking to Ulsquire before giving Razmire 5 shade remains")
            st == GAVE_RAZMIRE && carries(SmObjs.remains[0]) -> showRemains(npc)
            st == GAVE_RAZMIRE -> section(npc, "Going to Ulsquire without remains")
            st < REPAIRED -> askAboutTemple(npc)
            st == REPAIRED -> repairingTalk(npc)
            st == SACRED -> section(npc, "Talking to Ulsquire")
            st == PYRE_LOGS -> section(npc, "Returning to Ulsquire after making pyre logs")
            st < BURNED -> section(npc, "Talking to Ulsquire (2)")
            else -> finishTalk(npc)
        }
    }

    private suspend fun ProtectedAccess.showRemains(npc: Npc) {
        val hooks =
            SmHooks(
                this,
                boxes =
                    mapOf(
                        "You show the shade remains to the priest. He wanders off to study the bones." to {
                            if (carries(SmObjs.remains[0]) && state == GAVE_RAZMIRE) {
                                invDel(inv, SmObjs.remains[0])
                                setState(SHOWED_ULSQUIRE)
                            }
                            false
                        }
                    ),
            )
        section(npc, "Giving Ulsquire the remains", hooks)
    }

    private suspend fun ProtectedAccess.askAboutTemple(npc: Npc) {
        val hooks = SmHooks(this)
        section(npc, "Talking with Ulsquire again", hooks)
        if ("What did you find out about the remains?" in hooks.picked) player.setSmFlag(FLAG_ASKED_REMAINS)
        if ("What can you tell me about that temple?" in hooks.picked) player.setSmFlag(FLAG_ASKED_TEMPLE)
        if (state == SHOWED_ULSQUIRE && player.hasSmFlag(FLAG_ASKED_REMAINS) && player.hasSmFlag(FLAG_ASKED_TEMPLE)) {
            setState(TEMPLE)
        }
    }

    private suspend fun ProtectedAccess.repairingTalk(npc: Npc) {
        val given = player.hasSmFlag(FLAG_OLIVE_OIL)
        val hooks =
            SmHooks(
                this,
                conditions =
                    mapOf(
                        "If the player has not already received olive oil:" to { !given },
                        "If the player has received olive oil already:" to { given },
                    ),
            )
        section(npc, "Returning to Ulsquire before making sacred oil", hooks)
        if (!given && "What should I do when the temple is built?" in hooks.picked) {
            // The transcript's {{tact|receives=olive oil (3)}}.
            player.setSmFlag(FLAG_OLIVE_OIL)
            invAddOrDrop(objRepo, SmObjs.olive_oil[2])
        }
    }

    private suspend fun ProtectedAccess.finishTalk(npc: Npc) {
        section(npc, "Talking to Ulsquire after burning shade remains")
        finish()
    }

    private suspend fun ProtectedAccess.serumOnUlsquire(npc: Npc, dose: ObjType) {
        if (state < MADE_SERUM) {
            runHub(npc, SmDialogue.ulsquire, "Using a serum 207 on him before making one in the quest", SmHooks(this))
            gibberish(npc)
            return
        }
        if (!useDose(SmObjs.serum207, dose)) return
        npc.transmog(npcTypes[SmNpcs.ulsquire], CURE_TICKS)
        talkUlsquire(npc)
    }

    private suspend fun ProtectedAccess.permOnUlsquire(npc: Npc, dose: ObjType) {
        if (player.hasSmFlag(FLAG_ULSQUIRE_CURED)) {
            runHub(npc, SmDialogue.ulsquire, "Using serum 208 on him again", SmHooks(this))
            return
        }
        if (!useDose(SmObjs.serum208, dose)) return
        player.setSmFlag(FLAG_ULSQUIRE_CURED)
        npc.transmog(npcTypes[SmNpcs.ulsquire], CURE_TICKS)
        val coins = rng.of(180, 220)
        // Paid with the cure (set above): a chat closed before the box lost the coins for good.
        invAddOrDrop(objRepo, SmObjs.coins, coins)
        val ready = state == BURNED
        val hooks =
            SmHooks(
                this,
                conditions =
                    mapOf(
                        "If Shades of Mort'ton is ready to be completed:" to { ready },
                        "After Shades of Mort'ton:" to { !ready },
                    ),
                rewrites = mapOf("Ulsquire gives you [180-220] gold coins." to "Ulsquire gives you $coins gold coins."),
            )
        runHub(npc, SmDialogue.ulsquire, "Using Serum 208 on him", hooks)
        if (ready) finishTalk(npc) else if (state < COMPLETE && state >= KILLS) talkUlsquire(npc)
    }

    private suspend fun ProtectedAccess.finish() {
        if (state >= COMPLETE) return
        statAdvance(stats.herblore, HERBLORE_XP * xpMods.get(player, stats.herblore))
        statAdvance(stats.crafting, CRAFTING_XP * xpMods.get(player, stats.crafting))
        completeQuest(SHADES_OF_MORTTON)
    }

    /* The afflicted and the Mort'ton locals */

    private suspend fun ProtectedAccess.gibberish(npc: Npc) {
        // Wiki: one random phrase of 1-6 of these "words" every time.
        val phrase = List(rng.of(1, 6)) { AFFLICTED_WORDS[rng.of(AFFLICTED_WORDS.size)] }.joinToString(" ")
        startDialogue(npc) {
            chatNpc(neutral, phrase)
            chatNpc(neutral, "<col=0000ff>~ This person doesn't make any sense at all. ~</col>") // wiki: Afflicted
        }
    }

    private suspend fun ProtectedAccess.talkLocal(npc: Npc) {
        runHub(npc, SmDialogue.local, "Standard dialogue", SmHooks(this))
    }

    private suspend fun ProtectedAccess.serumOnVillager(npc: Npc, dose: ObjType, perm: Boolean) {
        val index = SmNpcs.afflicted.indexOfFirst { it.id == npc.visType.id }
        if (index < 0) {
            // Already a Mort'ton local.
            talkLocal(npc)
            return
        }
        if (!useDose(if (perm) SmObjs.serum208 else SmObjs.serum207, dose)) return
        npc.transmog(npcTypes[SmNpcs.locals[index]], LOCAL_TICKS)
        val (obj, count) = cureReward(perm)
        val name = objTypes[obj].name
        val text = if (count > 1) "The local gives you $count x $name." else "The local gives you $name."
        val box = "The local gives you [reward]."
        val hooks =
            SmHooks(
                this,
                boxes =
                    mapOf(
                        box to {
                            invAddOrDrop(objRepo, obj, count)
                            false
                        }
                    ),
                rewrites = mapOf(box to text),
            )
        val section = if (perm) "Using or Serum 208 on Afflicted" else "Using Serum 207 on Afflicted"
        runHub(npc, SmDialogue.local, section, hooks)
    }

    /** The Wiki's cure reward tables ("Mort'ton local", Serum 207 /256 and Serum 208 /128). */
    private fun cureReward(perm: Boolean): Pair<ObjType, Int> {
        val table = if (perm) PERM_REWARDS else SERUM_REWARDS
        var roll = rng.of(table.sumOf { it.weight })
        for (entry in table) {
            if (roll < entry.weight) return entry.obj() to rng.of(entry.min, entry.max)
            roll -= entry.weight
        }
        return SmObjs.coins to 10
    }

    /** Uses one dose of [dose] (a [family] potion), leaving the next lower dose or a vial. */
    private fun ProtectedAccess.useDose(family: List<ObjType>, dose: ObjType): Boolean {
        val index = family.indexOfFirst { it.id == dose.id }
        if (index < 0 || !carries(dose)) return false
        invDel(inv, dose)
        invAdd(inv, if (index == 0) SmObjs.vial else family[index - 1])
        return true
    }

    private class Reward(val obj: () -> ObjType, val min: Int, val max: Int, val weight: Int)

    companion object {
        const val READ = 5
        const val MADE_SERUM = 10
        // Quest Helper's values (QH sync; Ryan hadn't started it, so no migration): 15 + 5 per
        // Loar shade killed (15 = none yet, 35 = one left), 40 all five (Razmire with the remains),
        // 45 Ulsquire, 47 Ulsquire again.
        const val KILLS = 15
        const val KILLS_NEEDED = 5
        const val KILL_STEP = 5
        const val ONE_KILLED = 20
        const val TWO_KILLED = 25
        const val THREE_KILLED = 30
        const val FOUR_KILLED = 35
        const val KILLS_DONE = 40
        const val GAVE_RAZMIRE = 45
        const val SHOWED_ULSQUIRE = 47
        const val TEMPLE = 50
        const val REPAIRED = 55
        const val SACRED = 60
        const val PYRE_LOGS = 65
        const val LOGS_ON_PYRE = 70
        const val REMAINS_ON_PYRE = 75
        const val BURNED = 80
        const val COMPLETE = 85

        const val FLAG_ASKED_REMAINS = 1 shl 0
        const val FLAG_ASKED_TEMPLE = 1 shl 1
        const val FLAG_OLIVE_OIL = 1 shl 2
        const val FLAG_TABLE = 1 shl 3
        const val FLAG_RAZMIRE_CURED = 1 shl 4
        const val FLAG_ULSQUIRE_CURED = 1 shl 5
        const val FLAG_ULSQUIRE_MET = 1 shl 6

        private const val SERUM_LEVEL = 15
        private const val SERUM_XP = 50.0
        private const val RAZMIRE_TAKES = 2
        /** Authored: how long a temporary cure (Serum 207) or a cured villager lasts. */
        const val CURE_TICKS = 500
        private const val LOCAL_TICKS = 100
        /** Cache db stat_xp_awarded herblore 20000, crafting 20000 (tenths); Wiki 2,000 / 2,000. */
        const val HERBLORE_XP = 2000.0
        const val CRAFTING_XP = 2000.0

        private const val ACCEPT = "Yes, I'll dispatch those dark and evil creatures."
        private const val GENERAL_STORE = "Can I see the general store please?"
        private const val BUILDING_STORE = "Can I see the building store please?"
        /** Razmire's answer opens the builders store (the transcript's {{tact|opens=...}}). */
        private const val MATERIALS = "I keep running out of building materials!"

        private val KILL_MES =
            listOf(
                "That's one Shade!",
                "That's two Shades!",
                "That's three Shades!",
                "That's four Shades!",
                "That's all five Shades!",
            )

        private val AFFLICTED_WORDS =
            listOf("ughugh", "knows'is", "nots", "pirsl", "wot's", "zurgle", "gurghl", "mee's", "seysyi", "sfriess", "says")

        private val SERUM_REWARDS =
            listOf(
                Reward({ SmObjs.coins }, 10, 20, 59),
                Reward({ SmObjs.paste }, 1, 20, 26),
                Reward({ SmObjs.olive_oil[0] }, 1, 3, 20),
                Reward({ SmObjs.olive_oil[1] }, 1, 3, 15),
                Reward({ SmObjs.olive_oil[2] }, 1, 1, 8),
                Reward({ SmObjs.olive_oil[3] }, 1, 1, 11),
                Reward({ SmObjs.vial_water }, 1, 3, 30),
                Reward({ SmObjs.logs }, 1, 5, 40),
                Reward({ SmObjs.grimy_tarromin }, 1, 3, 34),
                Reward({ SmObjs.hammer }, 1, 1, 3),
                Reward({ SmObjs.vial }, 1, 3, 10),
            )

        private val PERM_REWARDS =
            listOf(
                Reward({ SmObjs.coins }, 30, 40, 30),
                Reward({ SmObjs.grimy_tarromin }, 2, 5, 16),
                Reward({ SmObjs.brick }, 1, 5, 14),
                Reward({ SmObjs.paste }, 10, 35, 14),
                Reward({ SmObjs.olive_oil[0] }, 2, 5, 10),
                Reward({ SmObjs.olive_oil[1] }, 2, 5, 7),
                Reward({ SmObjs.olive_oil[3] }, 1, 3, 5),
                Reward({ SmObjs.logs }, 1, 5, 5),
                Reward({ SmObjs.olive_oil[2] }, 1, 3, 4),
                Reward({ SmObjs.keys[0][0] }, 1, 1, 4),
                Reward({ SmObjs.oak_logs }, 1, 5, 4),
                Reward({ SmObjs.keys[0][2] }, 1, 1, 3),
                Reward({ SmObjs.keys[0][1] }, 1, 1, 3),
                Reward({ SmObjs.willow_logs }, 1, 5, 2),
                Reward({ SmObjs.maple_logs }, 1, 5, 1),
            )

        /** The diary's text (Wiki "Transcript:Diary (Shades of Mort'ton)", pages 11-20). */
        private val DIARY_PAGES =
            listOf(
                "Some local townsfolk are worried about the mists coming from the North East. Ordered more fire logs from Razmire's shop, must find a more reliable source of fyreneght. That money grabbing Razmire didn't know what I was talking about, had to explain they were ashes!",
                "Herbs like harralander, marrentil and tarromin in short supply. I'm hoping the latter will make solution 194 the best yet. The remains of a primitive temple to the north have piqued my curiosity.",
                "Temple was almost surely made of limestone bricks and shows signs of heat damage in the centre. Samples from Mort Myre appear inconclusive at this stage, more testing needed.",
                "First test vials with Guam not succesful. Senithiline process with water and tarromin proving succesful.",
                "Temple to the North, is known to the locals as 'Flamtaer' holds an interesting story. Local superstition talks about pagan rites and a sacred flame which could, 'hold for permanence'.",
                "A small breakthrough! A patient only slightly afflicted had a short recovery with solution 194, but this lasted only a few minutes. Although a small step, this gives me a hope that a cure can be found.",
                "This new solution might last longer with fyreneght, but I must pack and leave soon before the affliction gets to me.",
                "Possible last entry... solution 194 revised to 207 which gives longer term but still not permanent relief from the affliction.",
                "Senithelene works best with added fyrneght but lasts short time... agitation and warmth should seal this.. This cursed affliction has some evil to it, a darkness I cannot fathom.",
                "Index of Solution content value (ScV): Water ScV(100), Tarromin ScV(94), Fyrneght ScV(13). Water+Tarromin ScV(194). Fyrneght+Water ScV(113).",
            )

        val SHADES_OF_MORTTON =
            QuestDef(
                name = "Shades of Mort'ton",
                varp = { SmVarps.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("2,000 Herblore XP", "2,000 Crafting XP", "The Shades of Mort'ton minigame"),
                scrollObj = { SmObjs.sacred_oil[3] },
            )

        /** A use pair another script already binds, in either order. */
        internal fun pairBound(bus: EventBus, a: ObjType, b: ObjType): Boolean =
            bus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(a.id, b.id)) ||
                bus.isClaimed(HeldUEvents.Type::class.java, EventBus.composeLongKey(b.id, a.id))
    }
}
