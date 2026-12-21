package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Museum display cases ("Study") and wall maps ("Look-at", "Take").
 *
 * Study: the cache has the two display interfaces, `vm_digsite` (528, the ground floor's Dig Site
 * finds) and `vm_timeline` (534, the timeline upstairs), each with a static "Display number"
 * label, a number component, a text component and one model component per exhibit. No
 * clientscript fills them (none references them), so the server opens the interface, shows the
 * exhibit's models and sets the number and text, as for the natural history plaques
 * (NaturalHistoryQuizScript). The display text is not in the cache: it is the Wiki's, verbatim
 * (Varrock Museum "display cases" tables, Description column; Transcript:Display case (Varrock
 * Museum, number 22/36/37/44/45)). Each loc is matched to its display number through its cache
 * examine text, which is the tables' Examine text column.
 *
 * Multiloc cases (the shown exhibit hangs on a varbit) are bound on the placed base type: the
 * handler reads the same varbit the multiloc does, so the text always matches the exhibit shown.
 * Variant texts follow the Wiki's "After telling about <quest>" rows, read from the flags Historian
 * Minas sets (VarrockMuseumScript).
 *
 * Unsourced:
 * - The age line and the paragraphs go into the one text component, paragraphs split by a blank
 *   line (layout guess; the Wiki prints them as paragraphs).
 * - Which model components make up an exhibit (by their cache names, every part of a multi-part
 *   map or painting shown); `vm_timeline_map_model` and the `vm_timeline_map_text` layer are kept
 *   hidden (nothing says which exhibit they belong to).
 * - An empty case with no Wiki text (36, 37, 42, 43, 44, 45 before their find is added; 3, 9, 20,
 *   23, 28 before Minas is told; 21's runes exhibit) opens with its number and model and no text.
 * - 28: `vm_staff_of_armadyl` is 1 once Minas is told about Temple of Ikov, 2 for Curse of the
 *   Empty Lord (cs2 1968 `vm_kudos_get_status`: Ikov's entry is value > 0, the Curse's value == 2;
 *   the multiloc shows the staff for both). A told case shows the Wiki's "After telling about
 *   Temple of Ikov" text; the Wiki's first text has no state in that encoding (0 is the empty
 *   case), so it isn't used. Value 2 isn't reachable (the Curse isn't built).
 * - Not built, so their variants are never shown: Curse of the Empty Lord (16), In Aid of the
 *   Myreque (23), Defender of Varrock (24).
 *
 * Maps (Wiki Map (Varrock Museum): "It can be looked at to open a map of the museum, and a copy of
 * the map can be directly taken from it."; Museum map: id 11184): Look-at opens `vm_museum_map`
 * (527) on the player's floor's layer (unsourced choice of layer); its "Stairs to ..." buttons
 * swap the floor layers. Take gives one museum map, with no message (none sourced). Unsourced:
 * a full inventory gets the engine's default Take message, and copies are not limited.
 */
class MuseumDisplaysScript @Inject constructor() : PluginScript() {
    private lateinit var cases: List<Case>
    private lateinit var timelineModels: List<ComponentType>
    private lateinit var digsiteModels: List<ComponentType>

    override fun ScriptContext.startup() {
        cases = buildCases()
        timelineModels = TimelineComponents.allModels
        digsiteModels = DigsiteComponents.allModels
        for (case in cases) onOpLoc1(case.loc) { study(case) }
        // The information booth's "Look at" (MuseumClerkScript has its "Check Kudos").
        onOpLoc1(ClerkLocs.booth) { lookAtMap() }
        for (map in DisplayLocs.maps) {
            onOpLoc1(map) { lookAtMap() }
            onOpLoc2(map) { takeMap() }
        }
        for ((button, layer) in MapComponents.buttons) {
            onIfModalButton(button) { showFloor(layer) }
        }
        // Saves from before Minas's Shield of Arrav entry set `vm_soa_vis` (the told flag
        // `vm_soa` is saved): case 24 shows the shield once he has been told.
        onPlayerLogin {
            if (player.vars[MuseumVarBits.soa] != 0 && player.vars[MuseumVarBits.soa_vis] == 0) {
                VarPlayerIntMapSetter.set(player, MuseumVarBits.soa_vis, 1)
            }
        }
    }

    /* Display cases */

    /** One placed display case: its [number], interface and what [shown] it holds for a player. */
    private class Case(
        val loc: LocType,
        val number: Int,
        val digsite: Boolean,
        val shown: (Player) -> Exhibit,
    )

    /** The models one state of a case shows and its Wiki text (null: none sourced). */
    private class Exhibit(val models: List<ComponentType>, val text: String?)

    private fun ProtectedAccess.study(case: Case) {
        val exhibit = case.shown(player)
        val interf: InterfaceType
        val models: List<ComponentType>
        val number: ComponentType
        val text: ComponentType
        if (case.digsite) {
            interf = DisplayInterfaces.digsite
            models = digsiteModels
            number = DigsiteComponents.display_num
            text = DigsiteComponents.text
        } else {
            interf = DisplayInterfaces.timeline
            models = timelineModels
            number = TimelineComponents.display_num
            text = TimelineComponents.text
        }
        ifOpenMainModal(interf)
        for (model in models) ifSetHide(model, hide = true)
        if (!case.digsite) ifSetHide(TimelineComponents.map_text, hide = true)
        for (model in exhibit.models) ifSetHide(model, hide = false)
        ifSetText(number, case.number.toString())
        ifSetText(text, exhibit.text ?: "")
    }

    /* Wall maps */

    private fun ProtectedAccess.lookAtMap() {
        ifOpenMainModal(DisplayInterfaces.map)
        val layer =
            when (player.coords.level) {
                1 -> MapComponents.lvl_1
                2 -> MapComponents.lvl_2
                else -> MapComponents.lvl_0
            }
        for ((button, _) in MapComponents.buttons) ifSetEvents(button, -1..-1, IfEvent.Op1)
        showFloor(layer)
    }

    private fun ProtectedAccess.showFloor(layer: ComponentType) {
        for (floor in MapComponents.floors) ifSetHide(floor, hide = floor != layer)
    }

    private fun ProtectedAccess.takeMap() {
        if (!invAdd(inv, DisplayObjs.museum_map).success) mes(Constants.dm_take_invspace)
    }

    /* The cases */

    private fun buildCases(): List<Case> {
        val t = TimelineComponents
        val d = DigsiteComponents
        val l = DisplayLocs
        val v = DisplayVarBits
        val m = MuseumVarBits
        val x = DisplayTexts

        fun plain(loc: LocType, number: Int, models: List<ComponentType>, text: String) =
            Case(loc, number, digsite = false) { Exhibit(models, text) }

        fun told(
            loc: LocType,
            number: Int,
            flag: VarBitType,
            models: List<ComponentType>,
            before: String,
            after: String,
        ) =
            Case(loc, number, digsite = false) {
                Exhibit(models, if (it.vars[flag] != 0) after else before)
            }

        /** A case that is empty (no Wiki text) until [flag] is set. */
        fun filled(
            loc: LocType,
            number: Int,
            flag: VarBitType,
            digsite: Boolean,
            models: List<ComponentType>,
            text: String,
        ) =
            Case(loc, number, digsite) {
                if (it.vars[flag] == 0) {
                    Exhibit(listOf(if (digsite) d.no_display else t.no_display), null)
                } else {
                    Exhibit(models, text)
                }
            }

        fun shelf(loc: LocType, number: Int, model: ComponentType, text: String) =
            Case(loc, number, digsite = true) { Exhibit(listOf(model), text) }

        return listOf(
            // Ground floor: the Dig Site finds (vm_digsite).
            Case(l.pottery, 22, digsite = true) {
                if (it.vars[v.pottery] == 0) {
                    Exhibit(listOf(d.pottery_before_digsite), x.D22)
                } else {
                    Exhibit(listOf(d.pottery), x.D22_POTTERY)
                }
            },
            filled(l.symbol_old, 36, v.symbol_old, digsite = true, listOf(d.symbol_old), x.D36),
            filled(
                l.symbol_ancient,
                37,
                v.symbol_anc,
                digsite = true,
                listOf(d.symbol_ancient),
                x.D37,
            ),
            shelf(l.vase, 38, d.vase, x.D38),
            shelf(l.jewellery, 40, d.jewellery, x.D40),
            shelf(l.arrow_heads, 41, d.arrow_heads, x.D41),
            filled(l.talisman, 42, v.talisman, digsite = true, listOf(d.talisman), x.D42),
            filled(l.tablet, 43, v.tablet, digsite = true, listOf(d.tablet), x.D43),
            filled(
                l.coin_senntisten,
                44,
                v.coin_senn,
                digsite = true,
                listOf(d.coin_senntisten),
                x.D44,
            ),
            filled(
                l.coin_saranthium,
                45,
                v.coin_sara,
                digsite = true,
                listOf(d.coin_saranthium),
                x.D45,
            ),
            // The timeline (vm_timeline).
            plain(l.soil_layers, 27, listOf(t.soil_layers), x.D27),
            plain(l.map_of_runescape, 16, t.map_of_runescape, x.D16),
            Case(l.staff_of_armadyll, 28, digsite = false) {
                if (it.vars[m.staff_of_armadyl] == 0) {
                    Exhibit(listOf(t.no_display), null)
                } else {
                    Exhibit(listOf(t.staff_of_armadyll), x.D28_IKOV)
                }
            },
            plain(l.three_god_symbols, 31, listOf(t.three_god_symbols), x.D31),
            Case(l.terracotta_statue, 30, digsite = false) {
                if (it.vars[v.golem_statuette] == 0) {
                    Exhibit(listOf(t.terracotta_statue), x.D30)
                } else {
                    Exhibit(listOf(t.no_display), x.D30_STOLEN)
                }
            },
            plain(l.random_stuff, 19, listOf(t.random_stuff), x.D19),
            filled(
                l.robert_the_strong,
                20,
                m.robert,
                digsite = false,
                listOf(t.robert_the_strong),
                x.D20,
            ),
            plain(l.druid_stone_circle, 8, listOf(t.druid_stone_circle), x.D8),
            plain(l.star_chart, 29, listOf(t.star_chart), x.D29),
            plain(l.world_map, 34, t.world_map, x.D34),
            Case(l.shield_of_arrav, 24, digsite = false) {
                // vm_soa_vis: set when Minas is told about Shield of Arrav (VarrockMuseumScript).
                if (it.vars[m.soa_vis] == 0) {
                    Exhibit(listOf(t.no_display), x.D24)
                } else {
                    Exhibit(listOf(t.shield_of_arrav), x.D24_SHIELD)
                }
            },
            filled(
                l.seven_knights_helms,
                23,
                m.salveknights,
                digsite = false,
                listOf(t.seven_knights_helms),
                x.D23,
            ),
            plain(l.map_of_morytania, 15, t.map_of_morytania, x.D15),
            plain(l.bridge, 6, listOf(t.bridge), x.D6),
            Case(l.runestone_rock, 21, digsite = false) {
                if (it.vars[m.runes] == 0) {
                    Exhibit(listOf(t.runestones), null)
                } else {
                    Exhibit(listOf(t.runestone_rock), x.D21)
                }
            },
            Case(l.broken_arrow, 7, digsite = false) {
                val hazeel = it.vars[m.ardy] != 0 && it.vars[v.hazeel_side] != 0
                Exhibit(listOf(t.broken_arrow), if (hazeel) x.D7_HAZEEL else x.D7)
            },
            plain(l.black_knight_armour, 4, listOf(t.black_knight_armour), x.D4),
            plain(l.infinity_armour, 11, listOf(t.infinity_armour), x.D11),
            Case(l.observatory, 17, digsite = false) {
                if (it.vars[m.observatory] == 0) {
                    Exhibit(listOf(t.no_display), x.D17_EMPTY)
                } else {
                    Exhibit(listOf(t.observatory), x.D17)
                }
            },
            told(
                l.silverlight,
                25,
                m.silverlight,
                listOf(t.silverlight),
                x.D25,
                x.D25_DEMON_SLAYER,
            ),
            plain(l.werewolf_skin, 32, listOf(t.werewolf_skin), x.D32),
            plain(l.barbarian_weapons, 2, listOf(t.barbarian_weapons), x.D2),
            plain(l.bow_and_sword, 5, listOf(t.bow_and_sword), x.D5),
            plain(l.barbarian_village, 1, listOf(t.barbarian_village), x.D1),
            // Second floor.
            told(l.gnome_glider, 10, m.glider, listOf(t.gnome_glider), x.D10, x.D10_GRAND_TREE),
            plain(l.zamorakian_symbol, 35, listOf(t.zamorakian_symbol), x.D35),
            filled(l.surok_tomb, 3, m.surok, digsite = false, listOf(t.surok_tomb), x.D3),
            told(
                l.king_painting,
                46,
                m.lathas,
                t.king_lathas_painting,
                x.D46,
                x.D46_MAKING_HISTORY,
            ),
            filled(l.excalibur, 9, m.excalibur, digsite = false, listOf(t.excalibur), x.D9),
            plain(l.map_of_ardougne, 47, t.map_of_ardougne, x.D47),
            plain(l.phoenix_crossbow, 18, listOf(t.phoenix_crossbow), x.D18),
            plain(l.skeleton, 26, listOf(t.skeleton), x.D26),
            plain(l.white_knights_armour, 33, listOf(t.white_knights_armour), x.D33),
            plain(l.map_of_edgeville, 14, t.map_of_edgeville, x.D14),
            plain(l.mage_training_guardian, 12, listOf(t.mage_training_guardian), x.D12),
        )
    }
}

/**
 * The display texts, verbatim from the Wiki (Varrock Museum, "display cases" tables, Description
 * column; the Wiki's own sic spellings kept). Paragraphs are joined by a blank line.
 */
internal object DisplayTexts {
    private fun p(vararg paragraphs: String) = paragraphs.joinToString("<br><br>")

    const val D22 =
        "Two beautiful examples of the many items of pottery found around the Dig Site. There " +
            "appear to be Saradominist markings upon these artefacts, indicating that this was at " +
            "one time a Saradominist city. This pottery appears to be dated around the beginning " +
            "of the 4th Age."
    const val D22_POTTERY =
        "Two distinct types of pottery have been recovered from the Dig Site, adding evidence to " +
            "the two settlements on this site. The red clay pottery appears to be much older and " +
            "occasionally has purple Zarosian symbols, while the Saradominist artefacts are " +
            "usually of a lighter shade with blue decorations."
    val D27 =
        p(
            "The Layers of Archaeology<br>Soil Layers",
            "O horizon - The top layer of soil is made up mostly of leaves and decomposed organic " +
                "matter.",
            "A horizon (topsoil) - Plants grow in this dark-coloured layer, which is made up of " +
                "decomposed organic matter mixed with mineral particles.",
            "E horizon - This eluviation (leaching) layer has a light colour and is made up of " +
                "sand and silt. We often find significant archaeological artefacts in this layer.",
            "B horizon (subsoil) - Contains clay and mineral deposits that it receives from layers " +
                "above, when water drips through.",
            "C horizon - Regolith consists of slightly broken up bedrock. Plant roots do not " +
                "penetrate into this layer.",
            "R horizon - The bedrock layer that is beneath all the other layers.",
        )
    const val D36 =
        "Thought to be an altar decoration, possibly celebrating the beginning of the 4th Age when " +
            "Saranthium was at its most vibrant. Lovingly crafted in silver and sapphire, it is " +
            "still in good condition."
    const val D37 =
        "This small symbol was used as a decoration on the Saradominist altars throughout the " +
            "city. Two or three examples have been found, but this is the best. Worked in " +
            "blue-enamelled bronze, it has not survived the ages well. We believe this to be from " +
            "the early years when the city was still being built."
    const val D38 =
        "One of the few vases found in good condition. Its markings show some kind of celebration " +
            "to Saradomin."
    const val D40 =
        "Fine silver and gold jewellery has been found concealed in one of the many urns " +
            "scattered around the Dig Site. Not much is known about it, although most of the " +
            "items do have Saradominist markings."
    const val D41 =
        "Arrowheads of crude bronze have been found along with the finds deeper in the Dig Site, " +
            "which leads us to believe that the forces occupying the city before the " +
            "Saradominists used bows, as well as other methods of war."
    const val D42 =
        "Found at the Dig Site east of Varrock by a recently qualified archaeologist. It appears " +
            "to be a symbol of the god, Zaros."
    const val D43 =
        "Excavated recently from a cavernous temple below the Dig Site by a recently qualified " +
            "archaeologist. It is of great significance, as it proves the existence of a " +
            "settlement that predates the Saradominist city currently being excavated. The temple " +
            "appears to be dedicated to the pagan god, Zaros, and survived the destruction of the " +
            "Zarosian city which was rebuilt by Saradominists."
    const val D44 =
        "A battered and bent coin with Zamorakian markings. It bears the word 'Senntisten', which " +
            "we believe to be the original name of the city, Saranthium, before it was rebuilt by " +
            "those loyal to Saradomin. Partial numbers on the coin would indicate that it is from " +
            "the year 3740, presumably from the 3rd Age."
    const val D45 =
        "A coin in very good condition with Saradominist markings. It bears the word " +
            "'Saranthium', which we have found to be the name of the city being excavated east of " +
            "Varrock. The numbers on the coin would indicate that it is from the year 3804, " +
            "presumably from the 3rd Age as the Godwars were coming to an end."

    val D16 =
        p(
            "1st-2nd Age",
            "The 1st Age is thought to have been 4,000 years long. The world of Gielinor was " +
                "created by the gods Saradomin, Zamorak and Guthix at the beginning of the 1st " +
                "Age. It's thought that, for much of this time, the gods were still in the process " +
                "of forming the world and making the various lands, seas, plants and animals.",
            "2nd Age - Research suggests this age was roughly 2,000 years long. This map is our " +
                "approximation of the lands at that time, based upon our existing knowledge of " +
                "the world.",
        )
    val D28_IKOV =
        p(
            "End of 2nd Age",
            "This is a replica of the Staff of Armadyl, made from descriptions given to us by a " +
                "brave adventurer. It was this staff, wielded by Zamorak, which killed the god " +
                "Zaros and cursed all those who aided this treacherous deed. It would seem that it " +
                "was around this time that Zamorak ascended to godhood. Not much is known of what " +
                "happened to the staff afterwards, until its recent discovery. Armadyl is said to " +
                "be a god whom was worshipped during the 2nd and 3rd Ages, though he does not seem " +
                "to have much of a following in modern times.",
        )
    val D31 =
        p(
            "3rd Age - 4,000 years long",
            "The scorched earth of the Wilderness is a lasting reminder of the destruction wrought " +
                "during the God Wars. The little evidence found intact from these times would " +
                "indicate that most of the mortal races only just survived this onslaught. Stories " +
                "handed down over generations tell of great, powerful entities and agents of the " +
                "gods fighting cataclysmic wars. However, at the end of this 4,000 year long 3rd " +
                "Age, it seems that Saradomin, Guthix and Zamorak settled for less direct influence " +
                "on our world.",
        )
    private const val D30_BODY =
        "This statuette was found in an underground temple in the ruined city of Uzer, which was " +
            "destroyed late in the 3rd Age, suddenly, due to causes unknown. It probably " +
            "represents one of the clay golems that the craftsmen of the city built as warriors " +
            "and servants. The statuette was originally part of a mechanism whose purpose is " +
            "unknown."
    val D30 = p("3rd Age - yr 3000-4000", D30_BODY)
    val D30_STOLEN =
        p(
            "3rd Age - yr 3000-4000",
            D30_BODY,
            "Recently this display was stolen and its whereabouts are unknown.",
        )
    val D19 =
        p(
            "4th Age - 2,000 yrs long",
            "Finds indicate that at the beginning of the 4th Age, the humans who had survived the " +
                "God Wars formed nomadic tribes that battled for survival against not only each " +
                "other, but also the dwarves, goblins, ogres, gnomes and many more races that were " +
                "competing for land and resources. Over time, they started to make more permanent " +
                "settlements throughout the world, but they continued to battle with their " +
                "neighbours.",
        )
    val D20 =
        p(
            "4th Age - yr 1-100",
            "Around the beginning of the 4th Age, a new terror was seen in the world: the " +
                "dragonkin. Without active gods, the people had to deal with this problem largely " +
                "by themselves. Heroes arose to step up to this challenge, one of them being Robert " +
                "the Strong, who led the resistance against the dragonkin threat.",
        )
    val D8 =
        p(
            "4th Age - yr 1-200",
            "Taverley is the site of the only known example of a surviving druidic stone circle, " +
                "but the druids of Guthix speak of many others scattered across Gielinor in the " +
                "past. Our best dating techniques place them in the 4th Age. The druids built them " +
                "to worship Guthix all across the world. The Druids claim to be keeping watch for " +
                "Guthix, keeping balance in the world.",
        )
    val D29 =
        p(
            "4th Age - yr 31-60",
            "A fine example of an incredibly old star chart. Not much is known about it, but the " +
                "positions of the stars indicate that it was made around the years 31-60 of the 4th " +
                "Age.",
        )
    val D34 =
        p(
            "4th Age - yr 500-900",
            "An early 4th Age map showing the human civilisations starting to settle into more " +
                "permanent villages. After the God Wars, all the races began to rebuild their " +
                "settlements.",
        )
    val D24 =
        p(
            "4th Age - yr 700-800",
            "Arrav is probably the best known hero from the 4th Age. In his youth, he was found by " +
                "a tribe that took him to be a good omen and set up a camp that they called " +
                "Avarrocka. That camp, in later years, became known as our glorious city of " +
                "Varrock. Many legends are told of Arrav's heroics later in his life.",
            "The shield of Arrav was lost in year 143 of the 5th Age, when a gang of thieves called " +
                "the Phoenix Gang broke into Varrock Museum and stole it. King Roald has offered a " +
                "1,200gp bounty for the reward of the shield and we keep this display case empty in " +
                "the hopes it will one day be returned.",
        )
    val D24_SHIELD =
        p(
            "4th Age - yr 700-800",
            "Arrav is probably the best known hero from the 4th Age. In his youth, he was found by " +
                "a tribe that took him to be a good omen and set up a camp which they called " +
                "Avarrocka. That camp, in later years, became known as our glorious city of " +
                "Varrock. Many legends are told of Arrav's heroics later in his life.",
            "The shield you see here actually belonged to Arrav. For a time, this priceless exhibit " +
                "was lost to us, when a bunch of thieves called the Phoenix Gang broke into the " +
                "Varrock Museum and stole it. We thank the daring adventurer who recently returned " +
                "the shield to us.",
        )
    val D23 =
        p(
            "4th Age - yr 1100-1200",
            "A tide of evil creatures from the east threatened Avarrocka and border skirmishes " +
                "were seen between them and the human settlers. Seven priestly warriors - Iriandul " +
                "Caistlyn, Sarl Dunegun, Friar Twiblick, Derygull, Ivandis Seergaze, Erysail the " +
                "Pious and Essiandar Gar - attempted to drive the evil creatures back into what we " +
                "now know as Morytania. Saradomin blessed the River Salve, making it impassable to " +
                "the foul things lurking in the swamps, and the brave priests were buried in the " +
                "temple above the river.",
        )
    val D15 =
        p(
            "4th Age - yr 1777",
            "Temple records show that human settlers came to the temple on the River Salve looking " +
                "for new lands in which to settle. While there were legends that the temple on the " +
                "Salve was blocking great evil, they refused to heed the warnings of the then " +
                "custodians of the temple, thinking them possibly behind the times or reciting old " +
                "legends. The lands of Misthalin and Asgarnia weren't the safest places in the " +
                "world - the human tribes of these times were having constant troubles with " +
                "goblins, hobgoblins, giants, etc., so how much worse could Morytania have been? " +
                "So, human settlers passed over the Salve into Morytania. The Museum recently came " +
                "into possession of this torn map showing the expansion routes of the settlers.",
        )
    val D6 =
        p(
            "4th Age - yr 1937",
            "Settlers established a town on the River Lum. Across the river they build a bridge " +
                "and hence the town became called Lumbridge. This heralded more human settlements " +
                "springing up early in the next age, where humans began to move into the desert, " +
                "establishing Al Kharid, and towns on both Karamja and Entrana.",
        )
    val D21 =
        p(
            "5th Age - currently 169 years old",
            "In the first years of the 5th Age, human mages discovered the secrets of making runes " +
                "from rune essence. They did so by using various runic altars (also called " +
                "runecrafting altars) across Gielinor. Due to the power of these runes, humans " +
                "started to become dominant within the world, with the human kingdoms of Misthalin " +
                "and Asgarnia quickly growing to become the ones we know today. The mages who " +
                "discovered rune essence (modelled here) set up a great tower of wizardry in " +
                "southern Misthalin.",
        )
    val D7 =
        p(
            "5th Age - yr 7",
            "Using the power of runes, Saradominist humans in Kandarin, led by the Carnillean " +
                "family, became confident and decided to take on the evil influences resident in " +
                "the area around what is now known as Ardougne. From there, they expanded their " +
                "territory until Kandarin was the largest of the human kingdoms.",
        )
    val D7_HAZEEL =
        p(
            "5th Age - yr 7",
            "Using the power of runes, Saradominist humans in Kandarin, led by the Carnillean " +
                "family, became confident and decided to take on the evil influences resident in " +
                "the area around what is now know as Ardougne. Of particular note was an evil lord " +
                "by the name of Hazeel, so they stormed his home and defeated the Zamorakians " +
                "inside. The following morning, the Carnillean forefathers moved into the empty " +
                "household and claimed it as their own. From this base the Carnilleans began to " +
                "build the city of Ardougne. From there, they expanded their territory until " +
                "Kandarin was the largest of the human kingdoms.",
        )
    val D4 =
        p(
            "5th Age - yr 8",
            "The kingdom of Asgarnia grew rapidly. King Raddallin, who was one of the tribal " +
                "leaders of the area, had united many of the smaller tribes and settlements. " +
                "However, one group within his domain is known as the Kinshra, or Black Knights. " +
                "They had originally proved cooperative in helping the expansion of the kingdom of " +
                "Asgarnia, and as a result he'd supported them in building a great fortress on his " +
                "border to the Wilderness in the north-east. Another group known as the White " +
                "Knights had also proven to be particularly competent in battle and were now " +
                "helping him by being the main military force defending his capital city of " +
                "Falador. However, it turned out that the White Knights and Black Knights had " +
                "always been bitter rivals. It has been a constant political battle ever since for " +
                "the kings of Asgarnia to prevent their kingdoms sliding into an out-and-out, very " +
                "bloody civil war.",
        )
    val D11 =
        p(
            "5th Age - yr 9",
            "As the manufacture of runes intensified and Magic became available to people of a " +
                "great variety of ages and backgrounds. It soon became evident just how dangerous " +
                "this was, with a great many tragic accidents occurring due to inexperienced " +
                "wizards. Wizards and victims alike called for something to be done, but it was " +
                "only due to a tragic accident involving one of the leaders of that time that the " +
                "Mage Training Arena was constructed, established with all skill levels in mind. " +
                "They even created magic guardians to run the building.",
        )
    const val D17_EMPTY = "No information at this time."
    val D17 =
        p(
            "5th Age - yr 12",
            "Scorpius, the early 4th Age astrologer, used this machine (in the Observatory, which " +
                "he designed) to track the stars and predict the future, gaining dark knowledge. " +
                "The plans for his machine were lost in the early 4th Age. In the early 5th Age " +
                "they were rediscovered and from these plans the Observatory was restored. Since " +
                "then, many have learned the ways of the astrologer.",
        )
    val D25 =
        p(
            "5th Age - yr 20",
            "A striking example of early 5th Age weapon-smithing - this steel sword has been " +
                "magically treated to make it especially powerful against demons. It is thought to " +
                "have belonged to a warrior who lived in Varrock. This is a replica; the original " +
                "Silverlight is in the hands of Sir Prysin of Varrock.",
        )
    val D25_DEMON_SLAYER =
        p(
            "5th Age - yr 20",
            "A striking example of early 5th Age weapon-smithing, this steel sword has been " +
                "magically treated to make it especially powerful against demons. It originally " +
                "belonged to a warrior who defended Varrock from the demon Delrith, and was " +
                "recently used to drive off the very same demon once again. This is a replica; the " +
                "original Silverlight is in the hands of a private collector.",
        )
    val D32 =
        p(
            "5th Age - yr 23",
            "An evil vampyre lord started to take control over northern Morytania and his minions " +
                "visited the various human groups in the area demanding blood tithes, causing " +
                "widespread panic. Werewolves founded a settlement near to the temple. From the few " +
                "survivors, we learned that most of the human inhabitants eventually succumbed and " +
                "paid the blood tithe imposed by the vampyres. Only the inhabitants of Castle " +
                "Fenkenstrain stood up to this evil influence.",
        )
    val D2 =
        p(
            "5th Age - yr 42-62",
            "The Fremennik mountain tribe has always been opposed to the manufacture of runes, as " +
                "they feel this should be the work of the gods. A group of the more warmongering of " +
                "the mountain tribe broke away, led by a warrior called Gunnar, and went on a " +
                "rampage across northern Kandarin and Asgarnia to put a stop to this " +
                "'runecrafting'.",
            "A group of master smith dwarves, known as the Imcando, were some of the most " +
                "unfortunate during this period. They had been given many fire and nature runes by " +
                "the White Knights of Falador to help with their smithing by use of the Superheat " +
                "Item spell. The invading Fremennik were not happy about all the spellcasting and " +
                "launched many attacks, reducing the Imcando to near extinction. The invading " +
                "Fremennik met a fair amount of resistance and their numbers were reduced very " +
                "significantly over the years.",
        )
    val D5 =
        p(
            "5th Age - yr 47",
            "The invading Fremennik had a number of sympathisers within the kingdom of Misthalin. " +
                "There were many warriors skilled in the art of the sword and bow that take offence " +
                "to this art of spellcasting, and taking matters into their own hands, they " +
                "destroyed the Mage Training Arena.",
        )
    val D1 =
        p(
            "5th Age - yr 62",
            "The barbarian invaders were running out of steam. They were pretty much forced to " +
                "make peace or be wiped out, so they agreed to settle down peacefully and make a " +
                "village on the Misthalin/Asgarnia border, thinking that they could lie low, " +
                "well-positioned to build up strength and resume their campaign later. This is " +
                "what is now called the Barbarian Village.",
        )
    private const val D10_START =
        "What little we know of gnomish history is mainly learned from the glider pilots " +
            "scattered around Gielinor. They did mention that an old gnome engineer called Oaknock " +
            "used to make model gliders for his children. Oaknock's son, Yewknock, ended up " +
            "creating this method of transport with inspiration from his father's models. Captain " +
            "Daerkin and Captain Ninto were said to be the test pilots of the initial prototypes, " +
            "though enquiries have proved them to be reticent to give much information."
    val D10 =
        p(
            "5th Age - yr 20",
            "$D10_START It appears that these gliders will safely support one gnome in flight. The " +
                "staff at the Museum have carefully constructed this replica model.",
        )
    val D10_GRAND_TREE =
        p(
            "5th Age - yr 20",
            "$D10_START Previously, we thought that the strange, 'bird-like', wood and leather " +
                "gliders that the gnomes find so useful would only support a single gnome in " +
                "flight. However, due to a brave adventurer heroically aiding the gnomes to save " +
                "their Grand Tree and earning their gratitude, we find that the gliders can indeed " +
                "transport at least one human and one gnome. The staff at the Museum have " +
                "carefully constructed this replica model.",
        )
    val D35 =
        p(
            "5th Age - yr 70",
            "The open nature of the Order of Wizards ended in disaster in the 70th year of the 5th " +
                "Age. Zamorakian members of the order betrayed them and burnt down the Wizards' " +
                "Tower. The tower was rebuilt, but the location of the Rune Essence Mine used by " +
                "the order was lost. As a result, the further campaigns of the barbarians never " +
                "happened.",
        )
    val D3 =
        p(
            "5th Age - yr 70",
            "Donated by one of our citizens, this historic tome details the rise and fall of an " +
                "order of Zamorakian mages, called the Dagon'hai, residing in Varrock. Skilled in " +
                "the art of chaos Magic, the Dagon'hai fought continually with the priests of " +
                "Saradomin until the day they were forced out of the city. They were not seen again " +
                "until they were discovered recently in a tunnel near Varrock.",
        )
    val D46 = p("5th Age - yr 98", "A portrait of King Lathas of Ardougne.")
    val D46_MAKING_HISTORY =
        p(
            "5th Age - yr 98",
            "One of the survivors of the great battle became king in year 98 of the 5th Age. His " +
                "goal was to listen to people's views and ensure a fair and equal life for " +
                "everyone. He was the first of a line of kings in Ardougne that continues to this " +
                "day. The other survivor of the battle founded the marketplace, allowing people to " +
                "trade their skills and wares under equal rights and opportunities. More " +
                "information is available at a small museum north of Ardougne.",
        )
    val D9 =
        p(
            "5th Age - yr 132",
            "King Arthur and the Knights of the Round Table arrive on Gielinor in year 132 of the " +
                "5th Age. Legend says they will return to Britain in its time of greatest need, so " +
                "they're passing their time on Gielinor until then. King Ulthas saw them as good " +
                "and rightful men who would do much good in the world, and granted them a large " +
                "area of land to set up a new Camelot in north-east Kandarin. This is a replica of " +
                "King Arthur's sword, Excalibur.",
        )
    val D47 =
        p(
            "5th Age - yr 136",
            "King Ulthas of Ardougne dies from an accidental arrow shot while out on a hunting " +
                "expedition. Ardougne is left to his two sons Tyras and Lathas with the city split " +
                "between them.",
        )
    val D18 =
        p(
            "5th Age - yr 143",
            "The Phoenix Gang had a big fight amongst themselves and the Shield of Arrav was broken " +
                "in half as a result. Shortly afterwards, some gang members decided they didn't " +
                "want to be part of the Phoenix Gang anymore, so split off to form the Black Arm " +
                "Gang. On their way out they looted what treasures they could, which included one " +
                "of the halves of the shield. The Phoenix and Black Arm gangs became bitter rivals " +
                "- a rivalry that lasts to this day.",
        )
    val D26 =
        p(
            "5th Age - yr 154",
            "A strange undead necromancer leads an army of undead out of the Wilderness in an " +
                "attack upon Varrock. Misthalin is strong enough and still has enough runes that " +
                "the attack is defeated fairly quickly.",
        )
    val D33 =
        p(
            "5th Age - yr 162-163",
            "The old king of Asgarnia, King Vallance, falls very ill. The White Knights took " +
                "advantage of this and began to take control of Falador and Asgarnia for " +
                "themselves.",
            "Year 163, 5th Age - The White Knights declared that the Black Knights were no longer " +
                "to have any political power within Asgarnia. Lord Daquarius of the Kinshra " +
                "immediately responds by declaring his Black Knights as being at a state of war " +
                "with Falador. The two sides engaged in a big battle to the north of Falador - " +
                "however, both sides were fairly evenly matched, and retreated to their fortresses " +
                "to build up their forces and devise plans to crush the other, once and for all.",
        )
    val D14 =
        p(
            "5th Age - yr 169",
            "King Roald of Misthalin renovated a ruined town in north-west Misthalin. It was a town " +
                "once known as Padewwa, but was destroyed during the God Wars and known to the " +
                "humans only as Ghost Town. King Roald renamed the town Edgeville.",
        )
    val D12 =
        p(
            "5th Age - yr 169",
            "A collection of wizards took it upon themselves to resurrect the Mage Training Arena " +
                "along with all the guardians that were destroyed with it. These guardians were " +
                "created out of the very same essence as runes, embodying the Magic power and " +
                "authority needed to oversee the Arena.",
        )
}

internal object DisplayInterfaces : InterfaceReferences() {
    val digsite = find("vm_digsite")
    val timeline = find("vm_timeline")
    val map = find("vm_museum_map")
}

internal object DigsiteComponents : ComponentReferences() {
    val text = find("vm_digsite:vm_digsite_text")
    val display_num = find("vm_digsite:vm_digsite_display_num")
    val coin_saranthium = find("vm_digsite:vm_digsite_coin_saranthium_model")
    val coin_senntisten = find("vm_digsite:vm_digsite_coin_senntisten_model")
    val arrow_heads = find("vm_digsite:vm_digsite_arrow_heads_model")
    val jewellery = find("vm_digsite:vm_digsite_jewllery_model")
    val no_display = find("vm_digsite:vm_timeline_no_display_model")
    val pottery = find("vm_digsite:vm_digsite_pottery_model")
    val pottery_before_digsite = find("vm_digsite:vm_digsite_pottery_before_digsite_model")
    val symbol_ancient = find("vm_digsite:vm_digsite_symbol_ancient_model")
    val symbol_old = find("vm_digsite:vm_digsite_symbol_old_model")
    val tablet = find("vm_digsite:vm_digsite_tablet_model")
    val talisman = find("vm_digsite:vm_digsite_talisman_model")
    val vase = find("vm_digsite:vm_digsite_vase_model")
    val allModels: List<ComponentType>
        get() =
            listOf(
                coin_saranthium, coin_senntisten, arrow_heads, jewellery, no_display, pottery,
                pottery_before_digsite, symbol_ancient, symbol_old, tablet, talisman, vase,
            )
}

internal object TimelineComponents : ComponentReferences() {
    val text = find("vm_timeline:vm_timeline_text")
    val display_num = find("vm_timeline:display_num")
    val map_text = find("vm_timeline:vm_timeline_map_text")
    val barbarian_village = find("vm_timeline:vm_timeline_barbarian_village_model")
    val barbarian_weapons = find("vm_timeline:vm_timeline_barbarian_weapons_model")
    val barrows_suit_of_arms = find("vm_timeline:vm_timeline_barrows_suit_of_arms_model")
    val black_knight_armour = find("vm_timeline:vm_timeline_black_knight_armour_model")
    val bow_and_sword = find("vm_timeline:vm_timeline_bow_and_sword_surrounding_runes_model")
    val bridge = find("vm_timeline:vm_timeline_bridge_over_water_model_model")
    val broken_arrow = find("vm_timeline:vm_timeline_broken_arrow_model")
    val druid_stone_circle = find("vm_timeline:vm_timeline_druid_stone_circle_model")
    val excalibur = find("vm_timeline:vm_timeline_excalibur_model")
    val gnome_glider = find("vm_timeline:vm_timeline_gnome_glider_model")
    val infinity_armour = find("vm_timeline:vm_timeline_infinity_armour_model")
    val mage_training_guardian = find("vm_timeline:vm_timeline_mage_training_guardian_model")
    val map_model = find("vm_timeline:vm_timeline_map_model")
    val map_of_ardougne =
        listOf(
            find("vm_timeline:vm_timeline_map_of_ardougne_model"),
            find("vm_timeline:vm_timeline_map_of_ardougne_02_model"),
            find("vm_timeline:vm_timeline_map_of_ardougne_03_model"),
            find("vm_timeline:vm_timeline_map_of_ardougne_04_model"),
            find("vm_timeline:vm_timeline_map_of_ardougne_05_model"),
            find("vm_timeline:vm_timeline_map_of_ardougne_06_model"),
        )
    val map_of_edgeville =
        listOf(
            find("vm_timeline:vm_timeline_map_of_edgeville_model"),
            find("vm_timeline:vm_timeline_map_of_edgeville_02_model"),
        )
    val map_of_morytania =
        listOf(
            find("vm_timeline:vm_timeline_map_of_morytania_model"),
            find("vm_timeline:vm_timeline_map_of_morytania_03_model"),
            find("vm_timeline:vm_timeline_map_of_morytania_04_model"),
            find("vm_timeline:vm_timeline_map_of_morytania_05_model"),
            find("vm_timeline:vm_timeline_map_of_morytania_06_model"),
            find("vm_timeline:vm_timeline_map_of_morytania_07_model"),
        )
    val map_of_runescape =
        listOf(
            find("vm_timeline:vm_timeline_map_of_runescape_model"),
            find("vm_timeline:vm_timeline_map_of_runescape_02_model"),
            find("vm_timeline:vm_timeline_map_of_runescape_03_model"),
            find("vm_timeline:vm_timeline_map_of_runescape_04_model"),
            find("vm_timeline:vm_timeline_map_of_runescape_05_model"),
        )
    val no_display = find("vm_timeline:vm_timeline_no_display_model")
    val observatory = find("vm_timeline:vm_timeline_observatory_model_model")
    val phoenix_crossbow =
        find("vm_timeline:vm_timeline_phoenix_crossbow_and_black_arm_bands_model")
    val random_stuff = find("vm_timeline:vm_timeline_random_stuff_model")
    val robert_the_strong = find("vm_timeline:vm_timeline_robert_the_strong_model")
    val runestone_rock = find("vm_timeline:vm_timeline_runestone_rock_model_model")
    val runestones = find("vm_timeline:vm_timeline_runestones_model")
    val seven_knights_helms = find("vm_timeline:vm_timeline_seven_kights_helms_model")
    val shield_of_arrav = find("vm_timeline:vm_timeline_shield_of_arrav_model")
    val silverlight = find("vm_timeline:vm_timeline_silverlight_model")
    val skeleton = find("vm_timeline:vm_timeline_skeleton_model")
    val soil_layers = find("vm_timeline:vm_timeline_soil_layers_model")
    val staff_of_armadyll = find("vm_timeline:vm_timeline_staff_of_armadyll_model")
    val star_chart = find("vm_timeline:vm_timeline_star_chart_model")
    val terracotta_statue = find("vm_timeline:vm_timeline_terracotta_statue_model")
    val three_god_symbols = find("vm_timeline:vm_timeline_three_god_symbols_model")
    val werewolf_skin = find("vm_timeline:vm_timeline_werewolf_skin_model")
    val white_knights_armour = find("vm_timeline:vm_timeline_white_knights_armour_model")
    val world_map =
        listOf(
            find("vm_timeline:vm_timeline_world_map_model"),
            find("vm_timeline:vm_timeline_world_map_model_1"),
            find("vm_timeline:vm_timeline_world_map_model_2"),
            find("vm_timeline:vm_timeline_world_map_model_3"),
            find("vm_timeline:vm_timeline_world_map_model_4"),
        )
    val zamorakian_symbol = find("vm_timeline:vm_timeline_zamorakian_symbol_model")
    val king_lathas_painting =
        listOf(
            find("vm_timeline:vm_timeline_king_lathas_painting_model_1"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_2"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_3"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_4"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_5"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_6"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_7"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_8"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_9"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_10"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_11"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_12"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_13"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_14"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_15"),
            find("vm_timeline:vm_timeline_king_lathas_painting_model_16"),
        )
    val surok_tomb = find("vm_timeline:vm_timeline_surok_tomb")
    val allModels: List<ComponentType>
        get() =
            listOf(
                barbarian_village, barbarian_weapons, barrows_suit_of_arms, black_knight_armour,
                bow_and_sword, bridge, broken_arrow, druid_stone_circle, excalibur, gnome_glider,
                infinity_armour, mage_training_guardian, map_model, no_display, observatory,
                phoenix_crossbow, random_stuff, robert_the_strong, runestone_rock, runestones,
                seven_knights_helms, shield_of_arrav, silverlight, skeleton, soil_layers,
                staff_of_armadyll, star_chart, terracotta_statue, three_god_symbols, werewolf_skin,
                white_knights_armour, zamorakian_symbol, surok_tomb,
            ) + map_of_ardougne + map_of_edgeville + map_of_morytania + map_of_runescape +
                world_map + king_lathas_painting
}

internal object MapComponents : ComponentReferences() {
    val lvl_0 = find("vm_museum_map:vm_lvl_0")
    val lvl_1 = find("vm_museum_map:vm_lvl_1")
    val lvl_2 = find("vm_museum_map:vm_lvl_2")
    val basement = find("vm_museum_map:vm_level_basement_layer")
    val floors: List<ComponentType> = listOf(lvl_0, lvl_1, lvl_2, basement)

    /** Each "Stairs to ..." button (cache op label) and the floor layer it shows. */
    val buttons: List<Pair<ComponentType, ComponentType>> =
            listOf(
                find("vm_museum_map:lvl0_level_up") to lvl_1,
                find("vm_museum_map:lvl0_level_up_1") to lvl_1,
                find("vm_museum_map:lvl0_level_down_1") to basement,
                find("vm_museum_map:lvl0_level_down_1_1") to basement,
                find("vm_museum_map:lvl1_level_up") to lvl_2,
                find("vm_museum_map:lvl1_level_up_1") to lvl_2,
                find("vm_museum_map:lvl1_level_down") to lvl_0,
                find("vm_museum_map:lvl1_level_down_1") to lvl_0,
                find("vm_museum_map:lvl2_level_down") to lvl_1,
                find("vm_museum_map:lvl2_level_down_1") to lvl_1,
                find("vm_museum_map:basement_level_up_1") to lvl_0,
                find("vm_museum_map:basement_level_up_1_1") to lvl_0,
            )
}

internal object DisplayLocs : LocReferences() {
    val pottery = find("vm_digsite_finds_pottery")
    val symbol_old = find("vm_digsite_finds_saradomin_symbol_old")
    val symbol_ancient = find("vm_digsite_finds_saradomin_symbol_ancient")
    val vase = find("vm_digsite_finds_vase")
    val jewellery = find("vm_digsite_finds_jewellery")
    val arrow_heads = find("vm_digsite_finds_arrow_heads")
    val talisman = find("vm_digsite_finds_talisman")
    val tablet = find("vm_digsite_finds_tablet")
    val coin_senntisten = find("vm_digsite_finds_coin_senntisten")
    val coin_saranthium = find("vm_digsite_finds_coin_saranthium")
    val soil_layers = find("vm_timeline_soil_layers")
    val map_of_runescape = find("vm_timeline_map_of_runescape")
    val staff_of_armadyll = find("vm_timeline_staff_of_armadyll")
    val three_god_symbols = find("vm_timeline_three_god_symbols")
    val terracotta_statue = find("vm_timeline_terracotta_statue")
    val random_stuff = find("vm_timeline_random_stuff")
    val robert_the_strong = find("vm_timeline_robert_the_strong")
    val druid_stone_circle = find("vm_timeline_druid_stone_circle")
    val star_chart = find("vm_timeline_star_chart")
    val world_map = find("vm_timeline_world_map")
    val shield_of_arrav = find("vm_timeline_shield_of_arrav")
    val seven_knights_helms = find("vm_timeline_seven_kights_helms")
    val map_of_morytania = find("vm_timeline_map_of_morytania")
    val bridge = find("vm_timeline_bridge_over_water_model")
    val runestone_rock = find("vm_timeline_runestone_rock_model")
    val broken_arrow = find("vm_timeline_broken_arrow")
    val black_knight_armour = find("vm_timeline_black_knight_armour")
    val infinity_armour = find("vm_timeline_infinity_armour")
    val observatory = find("vm_timeline_observatory_model")
    val silverlight = find("vm_timeline_silverlight")
    val werewolf_skin = find("vm_timeline_werewolf_skin")
    val barbarian_weapons = find("vm_timeline_barbarian_weapons")
    val bow_and_sword = find("vm_timeline_bow_and_sword_surrounding_runes")
    val barbarian_village = find("vm_timeline_barbarian_village")
    val gnome_glider = find("vm_timeline_gnome_glider")
    val zamorakian_symbol = find("vm_timeline_zamorakian_symbol")
    val surok_tomb = find("surok_timeline_tomb")
    val king_painting = find("vm_timeline_king_painting")
    val excalibur = find("vm_timeline_excalibur")
    val map_of_ardougne = find("vm_timeline_map_of_ardougne")
    val phoenix_crossbow = find("vm_timeline_phoenix_crossbow_and_black_arm_bands")
    val skeleton = find("vm_timeline_skeleton")
    val white_knights_armour = find("vm_timeline_white_knights_armour")
    val map_of_edgeville = find("vm_timeline_map_of_edgeville")
    val mage_training_guardian = find("vm_timeline_mage_training_guardian")
    val maps =
        listOf(
            find("vm_museum_wallmounted_map_01"),
            find("vm_museum_wallmounted_map_02"),
            find("vm_museum_wallmounted_map_03"),
        )
}

internal object DisplayObjs : ObjReferences() {
    /** Museum map (Wiki id 11184). */
    val museum_map = find("vm_museum_map")
}

/** The multiloc varbits the cases read (cache loc configs), and the Hazeel Cult side. */
internal object DisplayVarBits : VarBitReferences() {
    val pottery = find("vm_digsite_pottery")
    val symbol_old = find("vm_digsite_symbol_old")
    val symbol_anc = find("vm_digsite_symbol_anc")
    val talisman = find("vm_digsite_talisman")
    val tablet = find("vm_digsite_tablet")
    val coin_senn = find("vm_digsite_coin_senn")
    val coin_sara = find("vm_digsite_coin_sara")
    val golem_statuette = find("golem_retrieved_statuette")
    /** Hazeel Cult: set on the Hazeel side (HazeelCult `hazeelSide`). */
    val hazeel_side = find("hazeelcult_given_poison")
}
