package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcDeathTicks
import org.rsmod.api.death.NpcRespawnTicks
import org.rsmod.api.death.NpcDropReach
import org.rsmod.api.death.NpcDropRolls
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.features.bossAutoPrayer
import org.rsmod.api.player.features.bossDifficulty
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.content.interfaces.prayer.tab.configs.PrayerTabQueues
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One boss. [npcs] are internal names (every form the boss takes); [kcName] is its key in the
 * collection log's kill counts (the npc name, lower case); [protect] is the protection prayer the
 * auto-prayer turns on against it; [tip] is shown once, the first time the player fights it.
 * [index] is the boss's tips bit (`boss_tips_seen`, then `boss_tips_seen_2` from 32): append only.
 */
public class BossDef(
    public val index: Int,
    public val display: String,
    public val kcName: String,
    public val npcs: List<String>,
    public val protect: HitType,
    public val tip: List<String>,
    /** False for kills that are not the boss's KC (Barrows brothers: the KC is chests). */
    public val kcMessage: Boolean = true,
)

/**
 * Per-boss hit hooks. The toolkit owns each boss npc's single onNpcHit registration (the event bus
 * fails boot on a second one at the same tier); a boss script adds its mechanics here, keyed by
 * npc internal name. Re-registering replaces (scripts start once per boot, tests reboot).
 */
public object BossHitHooks {
    private val hooks = HashMap<String, LinkedHashMap<String, NpcHitEvents.Impact.() -> Unit>>()

    /** Adds [owner]'s hook on boss npc [npc]; re-registering the same owner replaces it. */
    public fun register(npc: String, owner: String, hook: NpcHitEvents.Impact.() -> Unit) {
        hooks.getOrPut(npc) { LinkedHashMap() }[owner] = hook
    }

    public operator fun get(npc: String): Collection<NpcHitEvents.Impact.() -> Unit> =
        hooks[npc]?.values.orEmpty()
}

/**
 * The toolkit's own hit hooks: the spec engine's `undying` and [BossTopDamage]'s count. One per server, not global as
 * [BossHitHooks] is: a server booted without the engine has none of them, whatever an earlier boot in the same JVM ran
 * (a test without the engine sees a plain npc). Run by the toolkit after the boss's own hooks.
 */
@Singleton
public class BossToolkitHitHooks @Inject constructor() {
    private val hooks = HashMap<String, LinkedHashMap<String, NpcHitEvents.Impact.() -> Unit>>()

    /** Adds [owner]'s hook on boss npc [npc]; re-registering the same owner replaces it. */
    public fun register(npc: String, owner: String, hook: NpcHitEvents.Impact.() -> Unit) {
        hooks.getOrPut(npc) { LinkedHashMap() }[owner] = hook
    }

    public operator fun get(npc: String): Collection<NpcHitEvents.Impact.() -> Unit> =
        hooks[npc]?.values.orEmpty()
}

/** Every built boss. Append only ([BossDef.index] is saved). */
public object Bosses {
    public val all: List<BossDef> =
        listOf(
            BossDef(
                index = 0,
                display = "Giant Mole",
                kcName = "giant mole",
                npcs = listOf("mole_giant"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "The Giant Mole only fights in melee: Protect from Melee blocks all of it.",
                        "Below half health she may burrow away; follow her through the lair.",
                        "Keep a light source lit: her dirt can put out candles and torches.",
                    ),
            ),
            BossDef(
                index = 1,
                display = "Brutus",
                kcName = "brutus",
                npcs = listOf("cowboss"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Brutus only melees: Protect from Melee blocks his basic attack, not his specials.",
                        "*growls*: step out of his charge line. *snorts*: step back one tile.",
                        "He alternates his two specials every four to five attacks.",
                    ),
            ),
            BossDef(
                index = 2,
                display = "King Black Dragon",
                kcName = "king black dragon",
                npcs = listOf("king_dragon"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Protect from Melee stops his bite; his breath is dragonfire, not magic.",
                        "Anti-dragon shield + antifire blocks his fiery breath; his toxic, icy and shocking breaths still hit up to 10.",
                        "Shocking breath lowers your combat stats by 2; toxic breath can poison you.",
                    ),
            ),
            BossDef(
                index = 3,
                display = "Ahrim the Blighted",
                kcName = "ahrim the blighted",
                npcs = listOf("barrows_ahrim"),
                protect = HitType.Magic,
                tip = listOf("Protect from Magic stops his spells, not the Strength drain his set effect can still apply."),
                kcMessage = false,
            ),
            BossDef(
                index = 4,
                display = "Dharok the Wretched",
                kcName = "dharok the wretched",
                npcs = listOf("barrows_dharok"),
                protect = HitType.Melee,
                tip = listOf("Keep Protect from Melee on: at low health he hits up to 57."),
                kcMessage = false,
            ),
            BossDef(
                index = 5,
                display = "Guthan the Infested",
                kcName = "guthan the infested",
                npcs = listOf("barrows_guthan"),
                protect = HitType.Melee,
                tip = listOf("Protect from Melee also stops his healing."),
                kcMessage = false,
            ),
            BossDef(
                index = 6,
                display = "Karil the Tainted",
                kcName = "karil the tainted",
                npcs = listOf("barrows_karil"),
                protect = HitType.Ranged,
                tip = listOf("Protect from Missiles blocks his bolts, not the Agility drain."),
                kcMessage = false,
            ),
            BossDef(
                index = 7,
                display = "Torag the Corrupted",
                kcName = "torag the corrupted",
                npcs = listOf("barrows_torag"),
                protect = HitType.Melee,
                tip = listOf("Protect from Melee blocks his hammers, not his run-energy drain."),
                kcMessage = false,
            ),
            BossDef(
                index = 8,
                display = "Verac the Defiled",
                kcName = "verac the defiled",
                npcs = listOf("barrows_verac"),
                protect = HitType.Melee,
                tip = listOf("His set effect hits through Protect from Melee (up to 15): keep it on anyway."),
                kcMessage = false,
            ),
            BossDef(
                index = 9,
                display = "Obor",
                kcName = "obor",
                npcs = listOf("hillgiant_boss"),
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Obor melees when you stand next to him and throws from range; Protect from Missiles halves his throws.",
                        "His melee can knock you back a tile.",
                        "He is weak to magic: snare him and keep your distance.",
                    ),
            ),
            BossDef(
                index = 10,
                display = "Bryophyta",
                kcName = "bryophyta",
                npcs = listOf("gb_mossgiant"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Bryophyta never moves: out of her reach she only casts magic, which Protect from Magic blocks.",
                        "Below three quarters health she can summon three growthlings: she takes no damage until they die.",
                        "Growthlings only die to an axe or secateurs; the log pile in her lair gives a bronze axe.",
                    ),
            ),
            BossDef(
                index = 11,
                display = "Kalphite Queen",
                kcName = "kalphite queen",
                npcs = listOf("kalphite_queen", "kalphite_flyingqueen"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "The Kalphite Queen fights in two forms: when the first dies, she rises again at full health.",
                        "The crawling form resists magic and ranged; the airborne form resists melee.",
                        "Her ranged spines drain a prayer point each hit; Protect from Magic is the usual choice.",
                        "Use a rope on each tunnel entrance once and it stays tied.",
                    ),
            ),
            BossDef(
                index = 12,
                display = "Sarachnis",
                kcName = "sarachnis",
                npcs = listOf("sarachnis"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Sarachnis melees when you are next to her and shoots from range otherwise; her hits heal her.",
                        "Every fourth attack is a sticky web: you are bound for 6 ticks unless you wear aranea boots.",
                        "At 66% and 33% health she summons a melee spawn (west) and a magic spawn (east).",
                    ),
            ),
            BossDef(
                index = 13,
                display = "Dagannoth Rex",
                kcName = "dagannoth rex",
                npcs = listOf("dagcave_melee_boss"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Rex fights with melee only: Protect from Melee blocks him.",
                        "He has very high defence against everything but magic.",
                    ),
            ),
            BossDef(
                index = 14,
                display = "Dagannoth Prime",
                kcName = "dagannoth prime",
                npcs = listOf("dagcave_magic_boss"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Prime fights with magic only: Protect from Magic blocks him.",
                        "He has very high defence against everything but ranged.",
                    ),
            ),
            BossDef(
                index = 15,
                display = "Dagannoth Supreme",
                kcName = "dagannoth supreme",
                npcs = listOf("dagcave_ranged_boss"),
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Supreme fights with ranged only: Protect from Missiles blocks him.",
                        "He has very high defence against everything but melee.",
                    ),
            ),
            // 16-29: the draft specs (16-21) and world's Wilderness bosses (22-29), by agreement.
            BossDef(
                index = 16,
                display = "Zulrah",
                kcName = "zulrah",
                npcs = listOf("snakeboss_boss_ranged", "snakeboss_boss_melee", "snakeboss_boss_magic"),
                // Her green form opens the fight with Ranged; her blue one is mostly Magic (Wiki).
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Green Zulrah attacks with Ranged, blue mostly with Magic: pray against each, and swap on every attack of her green \"Jad\" phase.",
                        "Red Zulrah stares at your tile, then whips her tail there: step two tiles away.",
                        "Her four rotations are fixed; stay out of the venom clouds and kill the snakelings.",
                    ),
            ),
            BossDef(
                index = 17,
                display = "Vorkath",
                kcName = "vorkath",
                npcs = listOf("vorkath", "vorkath_sleeping"),
                // Wiki Vorkath/Strategies: Protect from Magic with melee (his magic and fires), else the ranged prayer.
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Poke the sleeping dragon to wake him; bring antifire and an anti-dragon shield: his fires burn through prayer alone.",
                        "When he freezes you, kill his zombified spawn (one Crumble Undead that lands kills it) before it reaches you.",
                        "When he spits acid, walk and never stand still: his rapid fireballs land where you stood.",
                    ),
            ),
            BossDef(
                index = 18,
                display = "General Graardor",
                kcName = "general graardor",
                npcs = listOf("godwars_bandos_avatar"),
                // Wiki General Graardor/Strategies: "players targeted by him directly should use Protect from Melee".
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Two in three of his attacks are melee; the other is a slam that hits everyone in his chamber, 15-35 when it lands.",
                        "He only slams when he is next to his target. In a group, those he isn't attacking pray Protect from Missiles; his target prays Protect from Melee.",
                        "His three sergeants fight beside him: Strongstack with melee, Steelwill with magic, Grimspike with ranged.",
                        "If everyone leaves his chamber, he heals fully.",
                    ),
            ),
            BossDef(
                index = 19,
                display = "Commander Zilyana",
                kcName = "commander zilyana",
                npcs = listOf("godwars_saradomin_avatar"),
                // Wiki Commander Zilyana/Strategies: "The player should always pray protect from magic".
                protect = HitType.Magic,
                tip =
                    listOf(
                        "She attacks very fast: melee up to 27, and magic 10-20 when it hits, which she uses only next to her target.",
                        "Her three bodyguards fight beside her: Starlight with melee, Growler with magic, Bree with ranged.",
                        "If everyone leaves her chamber, she heals fully.",
                    ),
            ),
            BossDef(
                index = 20,
                display = "Kree'arra",
                kcName = "kree'arra",
                npcs = listOf("godwars_armadyl_avatar"),
                // Wiki Kree'arra/Strategies: "keep Protect from Missiles on at all times while Kree'arra is alive".
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "While someone attacks him he throws ranged (up to 69) or magic (up to 21) at everyone in the chamber, and can knock you back a tile.",
                        "His magic rolls against your ranged defence. Nobody attacking him? He flies up to his target and swipes, up to 25.",
                        "Melee can't reach him or his bodyguards in the air, except a halberd or a salamander.",
                        "His three bodyguards fight beside him: Flight Kilisa with melee, Wingman Skree with magic, Flockleader Geerin with ranged.",
                        "If everyone leaves his chamber, he heals fully.",
                    ),
            ),
            BossDef(
                index = 21,
                display = "K'ril Tsutsaroth",
                kcName = "k'ril tsutsaroth",
                npcs = listOf("godwars_zamorak_avatar"),
                // Wiki K'ril Tsutsaroth/Strategies: "a 2/3 chance of performing a melee attack" (up to 46); his smash goes
                // through it, which the Wiki's tank answers with Protect from Magic: ours, his main damage.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Two in three of his attacks are melee, up to 46, and can poison; the other is magic, 10-30, used only next to his target.",
                        "Against Protect from Melee, one melee hit in nine becomes a smash: 35-49 through the prayer, and half the prayer points left are drained.",
                        "His three bodyguards fight beside him: Tstanon Karlak with melee, Zakl'n Gritch with ranged, Balfrug Kreeyath with magic.",
                        "If everyone leaves his chamber, he heals fully.",
                    ),
            ),
            BossDef(
                index = 22,
                display = "Chaos Elemental",
                kcName = "chaos elemental",
                npcs = listOf("chaoselemental"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Its Discord attack hits with Magic, Ranged or Melee at random: no one protection prayer stops it.",
                        "Madness unequips your gear into empty inventory slots; a full inventory blocks it.",
                        "Confusion teleports you a few tiles away from it.",
                    ),
            ),
            BossDef(
                index = 23,
                display = "Chaos Fanatic",
                kcName = "chaos fanatic",
                npcs = listOf("chaos_fanatic"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Protect from Magic stops his red spell; ranged is his weakness.",
                        "His green disarm spell unequips your weapon unless your inventory is full.",
                        "Step off your tile when he throws three green orbs: they explode where they land.",
                    ),
            ),
            BossDef(
                index = 24,
                display = "Crazy archaeologist",
                kcName = "crazy archaeologist",
                npcs = listOf("crazy_archaeologist"),
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Protect from Missiles stops his thrown books; stay out of melee range or he punches too.",
                        "When he shouts \"Rain of knowledge!\", step off your tile: three books blast where they land.",
                    ),
            ),
            BossDef(
                index = 25,
                display = "Scorpia",
                kcName = "scorpia",
                npcs = listOf("scorpia"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "She only uses melee, and her sting poisons hard: bring antipoison.",
                        "Below half health two guardians heal her from within 3 tiles: kill them, or lure her away.",
                    ),
            ),
            BossDef(
                index = 26,
                display = "Vet'ion",
                kcName = "vet'ion",
                npcs = listOf("vetion", "vetion_2"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Every attack he makes is area damage: watch for glowing tiles and step off them.",
                        "Next to him he bashes with his shield; at half health his hellhounds make him immune until they die.",
                        "Beaten once, he rises enraged at full health and attacks faster.",
                    ),
            ),
            BossDef(
                index = 27,
                display = "Calvar'ion",
                kcName = "calvar'ion",
                npcs = listOf("vetion_single", "vetion_2_single"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Every attack he makes is area damage: watch for glowing tiles and step off them.",
                        "Next to him he bashes with his shield; at half health his hellhounds make him immune until they die.",
                        "Beaten once, he rises enraged at full health and attacks faster.",
                    ),
            ),
            BossDef(
                index = 30,
                display = "Callisto",
                kcName = "callisto",
                npcs = listOf("callisto"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Callisto's melee hits through Protect from Melee for about half: keep your distance and range him.",
                        "Pray Protect from Magic against his slow white orb, or it knocks you back and stuns you.",
                        "At 66% and 33% health he roars and scatters bear traps: don't step on them.",
                    ),
            ),
            BossDef(
                index = 31,
                display = "Artio",
                kcName = "artio",
                npcs = listOf("callisto_singles"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Artio is a smaller Callisto: Protect from Melee only halves her swipe, so fight from range.",
                        "Pray Protect from Magic against the slow white orb, or it knocks you back and stuns you.",
                        "At 66% and 33% health she roars and scatters bear traps: don't step on them.",
                    ),
            ),
            // 32+: the tips bit lives in boss_tips_seen_2 (index / 32 picks the varp).
            BossDef(
                index = 32,
                display = "Venenatis",
                kcName = "venenatis",
                npcs = listOf("venenatis"),
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Venenatis fires 8 ranged then 8 magic attacks: switch protection prayers and fight from range.",
                        "Kill her spiderlings at once: while they live her attacks pierce your prayer.",
                        "Step out of the sticky web: it drains your prayer and run energy.",
                    ),
            ),
            BossDef(
                index = 33,
                display = "Spindel",
                kcName = "spindel",
                npcs = listOf("venenatis_singles"),
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Spindel is a smaller Venenatis: 8 ranged then 8 magic attacks, so switch protection prayers.",
                        "Kill her spiderlings at once: while they live her attacks pierce your prayer.",
                        "Step out of the sticky web: it drains your prayer and run energy.",
                    ),
            ),
            BossDef(
                index = 34,
                display = "Skotizo",
                kcName = "skotizo",
                npcs = listOf("cata_boss"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Skotizo melees in reach and casts magic from range: Protect from Magic away from him.",
                        "Awakened altars on the four walls shield him (25% each); a charged Arclight disables one in a hit.",
                        "Below a third of his health he raises three demon spawns.",
                    ),
            ),
            BossDef(
                index = 35,
                display = "Thermonuclear smoke devil",
                kcName = "thermonuclear smoke devil",
                npcs = listOf("smoke_devil_boss"),
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "Wear a facemask, gas mask or Slayer helmet: the smoke in his lair hurts you without one.",
                        "Protection prayers don't block his attack.",
                        "He is weak to air spells.",
                    ),
            ),
            BossDef(
                index = 36,
                display = "Kraken",
                kcName = "kraken",
                npcs = listOf("slayer_kraken_boss"),
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "Disturb the four small whirlpools first, or use a fishing explosive on the large one.",
                        "Use magic: ranged does a seventh of its damage, and melee can't reach him.",
                        "Protection prayers don't block his or the tentacles' attacks.",
                    ),
            ),
            BossDef(
                index = 37,
                display = "Scurrius",
                kcName = "scurrius",
                npcs = listOf("rat_boss_instance"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Protect from Melee until he is below 30%: his tail is his fastest, most accurate attack.",
                        "Step off the shadows: falling bricks hit hard.",
                        "Kill his giant rats with any hit; below 30% he uses only magic and ranged.",
                    ),
            ),
            BossDef(
                index = 38,
                display = "Cerberus",
                kcName = "cerberus",
                npcs = listOf("cerberus_attacking"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Pray against each style: she opens with magic, ranged and a bite, and repeats it every 10th attack.",
                        "Below 400 her souls attack west to east: pray against each in turn (a spectral spirit shield halves the drain).",
                        "Below 200 she spits lava every 5th attack: step off the pools.",
                    ),
            ),
            BossDef(
                index = 43,
                display = "Tormented Demon",
                kcName = "tormented demon",
                npcs = listOf("tormented_demon_1", "tormented_demon_2"),
                // He changes style (melee, magic, ranged): no one prayer covers him.
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "He prays against one style and switches to the last one that hurt him every 150 damage: bring two styles.",
                        "Every 10th attack he binds you and drops two fire bombs: step off both tiles at once.",
                        "Demonbane and abyssal weapons get through his fire shield; anything else does 20% less while it is up.",
                    ),
            ),
            BossDef(
                index = 39,
                display = "Vardorvis",
                kcName = "vardorvis",
                npcs = listOf("vardorvis"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Pray melee: he only melees you, and heals half of what he deals.",
                        "Watch the axes come in from the edges and step out of their path; they bleed you, more while you run.",
                        "Below 570 keep Protect from Missiles ready for his head's gaze, and click every spore when he strangles you.",
                    ),
            ),
            BossDef(
                index = 40,
                display = "Amoxliatl",
                kcName = "amoxliatl",
                npcs = listOf("amoxliatl"),
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Pray magic, and step off each icy pool: it hurts every tick you stand on it.",
                        "When she turns your prayers off, put Protect from Magic back on before her icicle lands.",
                        "Smash her ice blocks with melee before they shatter, or she heals and the floor freezes round them.",
                    ),
            ),
            BossDef(
                index = 44,
                display = "Demonic gorilla",
                kcName = "demonic gorilla",
                npcs =
                    listOf(
                        "mm2_demon_gorilla_1_melee", "mm2_demon_gorilla_1_ranged", "mm2_demon_gorilla_1_magic",
                        "mm2_demon_gorilla_2_melee", "mm2_demon_gorilla_2_ranged", "mm2_demon_gorilla_2_magic",
                    ),
                // He changes style after three misses: no one prayer covers him.
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "He prays against one style and switches to your last one after four hits and 70 damage: bring two styles.",
                        "After three missed hits he screams and changes style: count them and switch your prayer.",
                        "In ranged or magic he drops a boulder on your tile: step off it.",
                    ),
            ),
            BossDef(
                index = 46,
                display = "Alchemical Hydra",
                kcName = "alchemical hydra",
                // His spec's main and variants: his four forms and the three he shows while a head falls off.
                npcs =
                    listOf(
                        "hydraboss", "hydraboss_4", "hydraboss_3", "hydraboss_2",
                        "hydraboss_p1_transition", "hydraboss_p2_transition", "hydraboss_p3_transition",
                    ),
                // Ranged and magic by turns: no one prayer covers him.
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "Lure him onto the vent of the colour that beats his: until it sprays him he takes a quarter of your damage.",
                        "He changes style after every three attacks; enraged, after every one.",
                        "Wear boots of stone in the dungeon: its heat burns without them.",
                    ),
            ),
            BossDef(
                index = 47,
                display = "Duke Sucellus",
                kcName = "duke sucellus",
                npcs = listOf("duke_sucellus_awake"),
                // His icicles and slam in his reach, magic out of it: Protect from Melee where players fight him.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "In his reach he raises icicles, then slams the tile you stood on: step off it.",
                        "When he turns his gaze on you, get behind a pillar before it lands.",
                        "Move away from the vent he spits gas at: it hurts and drains your prayer every tick you stand in it.",
                    ),
            ),
            BossDef(
                index = 41,
                display = "Corporeal Beast",
                kcName = "corporeal beast",
                npcs = listOf("corp_beast"),
                // He melees only beside him; from a distance every attack is a spell.
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Only a corpbane weapon on stab hurts him fully: anything else does half. Magic hurts him fully but rarely hits.",
                        "Protect from Magic takes a third off each of his spells; stand away from him to stop his melee.",
                        "Don't stand under him: he stomps whoever does, through any prayer.",
                        "Kill his dark energy core quickly: it leeches your hitpoints to heal him.",
                    ),
            ),
            BossDef(
                index = 45,
                display = "Araxxor",
                kcName = "araxxor",
                npcs = listOf("araxxor"),
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Stay next to him and pray melee: out of reach he uses magic or ranged instead.",
                        "After every six standard attacks he covers you in venom: step off the acid pool it leaves.",
                        "You need 92 Slayer to damage him.",
                    ),
            ),
            BossDef(
                index = 48,
                display = "Gemstone Crab",
                kcName = "gemstone crab",
                npcs = listOf("gemstone_crab"),
                // His one attack is a 1-damage melee claw on the side he faces.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "The Gemstone Crab never dies: his bar shows the time left before he burrows to his next nest.",
                        "He only hits the players on the side he faces, for 1; the centre tile under him is never hit.",
                        "The 16 players who hurt him most may mine his shell for three gems. Logging out loses your share.",
                    ),
            ),
            BossDef(
                index = 49,
                display = "Deranged archaeologist",
                kcName = "deranged archaeologist",
                npcs = listOf("fossil_crazy_archaeologist"),
                // He throws books from a distance; he punches only beside him.
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Protect from Missiles stops his thrown books; stay out of melee range or he punches too.",
                        "When he shouts \"Learn to Read!\", move away: his books ignore prayer, and the one on your tile bursts into two more.",
                    ),
            ),
            BossDef(
                index = 50,
                display = "Hespori",
                kcName = "hespori",
                npcs = listOf("hespori"),
                // Ranged spores and a magic wave, equally often: no one prayer covers him.
                protect = HitType.Typeless,
                tip =
                    listOf(
                        "His four flowers keep him from harm: kill them first, each time they open (at the start, 66% and 33%).",
                        "Caught in his vines, click a tile or him again and again to break free before they hit you for 40.",
                        "Fire spells hit him hard: he is weak to fire.",
                    ),
            ),
            BossDef(
                index = 51,
                display = "Crystalline Hunllef",
                kcName = "crystalline hunllef",
                // His three prayers' ids (his spawn is the melee one; BossStyleForms changes between them).
                npcs = listOf("crystal_hunllef_melee", "crystal_hunllef_ranged", "crystal_hunllef_magic"),
                // Ranged first, then magic every four attacks: Protect from Missiles for his opening style.
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "He changes style every four attacks, ranged first: switch your protection prayer with him.",
                        "Every sixth hit he doesn't block makes him pray against it: switch between bow and staff.",
                        "Step off the orange floor and away from the tornadoes, and never stand under him.",
                    ),
            ),
            BossDef(
                index = 52,
                display = "The Mimic",
                kcName = "the mimic",
                npcs = listOf("trail_mimic_combat"),
                // Strategies: "Always use Protect from Melee" (his candies and stomp go through prayers).
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Pray melee: his candies and stomp go through any prayer.",
                        "When he throws candies, step off the tiles they fall on.",
                        "Don't stand under him: every tick there hurts more, up to 6. Step out at once.",
                    ),
            ),
            BossDef(
                index = 53,
                display = "Phantom Muspah",
                kcName = "phantom muspah",
                // His spec's main and variants: his five forms.
                npcs = listOf("muspah", "muspah_melee", "muspah_teleport", "muspah_soulsplit", "muspah_final"),
                // Ranged is his most common attack (Strategies: "more common"); his melee form never reaches a player who
                // keeps away.
                protect = HitType.Ranged,
                tip =
                    listOf(
                        "Pray against his style: Protect from Missiles in his ranged form, swap to Magic when he charges a purple orb; keep away from his melee form.",
                        "He changes form after 100 damage in ranged form and 80 in melee. Never stand on a spike.",
                        "Below 127 hide behind a spike from his shockwave; Smite drains his prayer shield faster.",
                    ),
            ),
            BossDef(
                index = 54,
                display = "Blue Moon",
                kcName = "blue moon",
                npcs = listOf("pmoon_boss_blue_moon"),
                // Her three hits are typeless (Wiki infobox): no prayer stops them. Melee is the style they roll on.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Stand on Eyatlalli's glyph while she attacks; off it the cold hurts more each tick.",
                        "Relight both braziers in her Frost Storm, and punch your weapon free of the glowing ice.",
                        "Her -5 flat armour makes every hit on her 5 higher: fast, many-hit weapons do well.",
                    ),
            ),
            BossDef(
                index = 55,
                display = "Eclipse Moon",
                kcName = "eclipse moon",
                npcs = listOf("pmoon_boss_eclipse_moon"),
                // Her three hits are typeless (Wiki infobox): no prayer stops them. Melee is the style they roll on.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Stand on Eyatlalli's glyph while she attacks; off it the light burns more each tick.",
                        "Walk behind her shield in Searing Rays; in her Clones click toward each clone as it appears.",
                        "Her 6 flat armour (4 in her Clones) takes 6 off every hit: bring a slow, hard-hitting stab weapon.",
                    ),
            ),
            BossDef(
                index = 56,
                display = "Blood Moon",
                kcName = "blood moon",
                npcs = listOf("pmoon_boss_blood_moon"),
                // Her three hits are typeless (Wiki infobox): no prayer stops them. Melee is the style they roll on.
                protect = HitType.Melee,
                tip =
                    listOf(
                        "Stand on Eyatlalli's glyph while she attacks; her hits heal her, so bring defence as well as damage.",
                        "In Blood Rain keep off the pools; in Blood Jaguar step in from the jaguar as it strikes, and hit it to heal.",
                        "Her -2 flat armour makes every hit on her 2 higher; she is weak to slash.",
                    ),
            ),
            BossDef(
                index = 57,
                display = "The Leviathan",
                kcName = "the leviathan",
                npcs = listOf("leviathan"),
                // Its volleys mix magic, ranged and melee orbs; magic opens the first.
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Pray against each orb's colour: blue magic, green ranged, orange melee. Keep off the tiles beside the pool.",
                        "Step off your tile as it roars: the debris on it stays for the rest of the fight.",
                        "Cast a shadow spell to stun it, then hit its back from behind for a special; at 180 stand in the pathfinder's aura.",
                    ),
            ),
            BossDef(
                index = 58,
                display = "Galvek",
                kcName = "galvek",
                npcs = listOf("galvek_fire", "galvek_wind", "galvek_water", "galvek_earth"),
                // Wiki Galvek, phase I: "Pray Magic"; his magic is in every phase.
                protect = HitType.Magic,
                tip =
                    listOf(
                        "Bring an anti-dragon shield and a super antifire: his fires are nothing then, but antifire doesn't stop his bomb.",
                        "Step two tiles away from where you stood when he throws his bomb; never step within a tile of a fire trap.",
                        "When the wave rises, run into its gap at once; step off the tile his earth rock flies at.",
                    ),
            ),
        )
}

/**
 * The boss toolkit (Ryan): difficulty (Normal = exact Wiki stats; Story/Hard scale the damage
 * bosses deal), auto protection prayer (default ON; drains prayer points as usual), a first-time
 * tip, the kill-count message, and the boss drop multiplier (default 1x: extra rolls of the boss's
 * Wiki drop table). Pets are rolled by content/other/pets (with its own dupe handling).
 *
 * The auto-prayer turns on when the player's hits land on the boss (the bosses built so far never
 * attack first), through the prayer tab's own toggle queue, so requirements, drain and the overhead
 * icon are the normal ones.
 */
public class BossToolkitScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcList: NpcList,
    private val players: PlayerList,
    private val prayers: PrayerRepository,
    private val toolkitHooks: BossToolkitHitHooks,
) : PluginScript() {
    private val byNpc = HashMap<Int, BossDef>()

    override fun ScriptContext.startup() {
        val types = npcTypes.values.associateBy { it.internalName }
        // `[npc] death_ticks` (SCHEMA.md): a death seq with no frames gets the spec's length, opt-in.
        NpcDeathTicks.clear()
        for (spec in BossSpecLoader.loadAll()) {
            val ticks = spec.npc.deathTicks ?: continue
            for (name in listOf(spec.npc.main) + spec.npc.variants) NpcDeathTicks.register(name, ticks)
        }
        // `[npc] respawn_ticks` above 0: his natural respawn takes that long (0: his type's own rate, as before).
        NpcRespawnTicks.clear()
        for (spec in BossSpecLoader.loadAll()) {
            val ticks = spec.npc.respawnTicks
            if (ticks <= 0) continue
            for (name in spec.npc.names) NpcRespawnTicks.register(name, ticks)
        }
        for (boss in Bosses.all) {
            for (name in boss.npcs) {
                val type = checkNotNull(types[name]) { "Boss ${boss.display}: no npc '$name'" }
                byNpc[type.id] = boss
                onNpcHit(type) {
                    if (!BossArenas.isBoss(npc)) return@onNpcHit
                    if (hit.isFromPlayer) {
                        hit.resolvePlayerSource(players)?.let { fighting(it, boss) }
                    }
                    for (hook in BossHitHooks[name]) hook()
                    for (hook in toolkitHooks[name]) hook()
                }
            }
        }
        onEvent<NpcDropsEvent> { bossOf(npc)?.takeIf { it.kcMessage }?.let { killCount(hero, it) } }
        NpcDropRolls.register { npc, hero -> if (bossOf(npc) != null) hero.bossDropMultiplier else 1 }
        NpcDropReach.register { npc -> bossOf(npc) != null }
        PlayerHitModifiers.register { target ->
            if (!isFromNpc) return@register
            val slot = sourceSlot ?: return@register
            val source = npcList[slot] ?: return@register
            if (bossOf(source) == null) return@register
            val percent = target.bossDifficulty.damagePercent
            if (percent != 100) {
                damage = damage * percent / 100
            }
        }
    }

    private fun bossOf(npc: Npc): BossDef? =
        (byNpc[npc.id] ?: byNpc[npc.visType.id])?.takeIf { BossArenas.isBoss(npc) }

    private fun fighting(player: Player, boss: BossDef) {
        firstTimeTip(player, boss)
        autoPrayer(player, boss)
    }

    private fun firstTimeTip(player: Player, boss: BossDef) {
        // 32 bits per varp: index / 32 picks the varp, index % 32 the bit (an Int shl wraps at 32).
        val varp = BossVarps.tips_seen.getOrNull(boss.index / 32) ?: return
        val seen = player.vars[varp]
        val bit = 1 shl (boss.index % 32)
        if (seen and bit != 0) return
        VarPlayerIntMapSetter.set(player, varp, seen or bit)
        player.mes("<col=ef1020>${boss.display} tip:</col>")
        for (line in boss.tip) player.mes(line)
    }

    private fun autoPrayer(player: Player, boss: BossDef) {
        if (!player.bossAutoPrayer || player.prayerLvl <= 0) return
        val varbit = protectVarbit(boss.protect) ?: return
        if (player.vars[varbit] != 0) return
        val prayer = prayers.prayerList.firstOrNull { it.enabled.isType(varbit) } ?: return
        if (!prayer.hasAllRequirements(player)) return
        player.strongQueue(PrayerTabQueues.toggle, 1, args = prayer)
    }

    private fun protectVarbit(type: HitType): VarBitType? =
        when (type) {
            HitType.Melee -> varbits.protect_from_melee
            HitType.Ranged -> varbits.protect_from_missiles
            HitType.Magic -> varbits.protect_from_magic
            HitType.Typeless -> null
        }

    private fun killCount(player: Player, boss: BossDef) {
        // The collection log counts the kill on NpcKilledEvent, published before the drops.
        val count = player.collectionLog.kills[boss.kcName] ?: return
        player.mes("Your ${boss.display} kill count is: <col=ef1020>$count</col>.")
    }

}

internal object BossVarps : VarpReferences() {
    /**
     * Custom varps, one bit per [BossDef.index] whose tip was shown: boss_tips_seen (65814) holds
     * 0-31, boss_tips_seen_2 (65817, given by world) 32-63.
     */
    val tips_seen = listOf(find("boss_tips_seen"), find("boss_tips_seen_2"))
}
