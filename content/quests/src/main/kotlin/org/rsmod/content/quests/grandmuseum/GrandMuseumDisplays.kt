package org.rsmod.content.quests.grandmuseum

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Grand Museum of Civitas illa Fortis (map square 6705): "Inspect" on its displays and statues.
 *
 * Inspect opens the cache's `fortis_museum` interface (the OSRS Wiki, Kualti Daggers: "inspecting
 * any variant will show an interface containing the display"). Its `text` component gets the
 * display's info card, verbatim from the display's Wiki Transcript page (each entry cites it; the
 * same texts are the Description column of the Wiki's Grand Museum page). The `title` component gets
 * the display's bold label in that column (title placement unsourced: the Wiki gives no screenshot
 * text for it). Transcript paragraphs (`<br>` on the Wiki) are joined with `<br><br>` (separator
 * unsourced). The `model` component is left as the cache has it (unsourced: no source names the
 * model each display shows).
 *
 * No display here has quest-dependent text: only Xerna's Diadem's display changes, and that one is
 * Ethically Acquired Antiquities' (EaaLocs.display_empty / display_full).
 */
class GrandMuseumDisplays : PluginScript() {
    override fun ScriptContext.startup() {
        for (display in GrandMuseumDisplayTexts.all) {
            onOpLoc1(display.loc) { inspect(display) }
        }
    }

    private fun ProtectedAccess.inspect(display: MuseumDisplay) = showMuseumDisplay(display)
}

/** Opens `fortis_museum` with [display]'s title and info card (also Xerna's Diadem's, from EAA). */
internal fun ProtectedAccess.showMuseumDisplay(display: MuseumDisplay) {
    ifOpenMainModal(GrandMuseumInterfaces.fortis_museum)
    ifSetText(GrandMuseumComponents.title, display.title)
    ifSetText(GrandMuseumComponents.text, display.text)
}

internal class MuseumDisplay(val loc: LocType, val title: String, paragraphs: List<String>) {
    val text: String = paragraphs.joinToString(PARAGRAPH)

    private companion object {
        const val PARAGRAPH = "<br><br>"
    }
}

internal object GrandMuseumDisplayTexts {
    private val L = GrandMuseumLocs

    /** Wiki: Transcript:Dizana's Quiver (scenery). */
    val quiver =
        MuseumDisplay(
            L.quiver,
            "Dizana's Quiver",
            listOf(
                "The quiver on display here is a replica of the one originally created by the hero Dizana. The " +
                    "hardiness of the quiver, along with Dizana's fame, led to many of these replicas being created. " +
                    "Some of them still exist today and are often used by fighters in the Fortis Colosseum.",
                "The status of the original quiver is heavily debated. Many claim that it has long been lost, while " +
                    "others believe it exists among the replicas being used within the Colosseum.",
            ),
        )

    /** Wiki: Transcript:Crown of Ralos. */
    val crown =
        MuseumDisplay(
            L.crown,
            "The Crown of Ralos",
            listOf(
                "The crown on display here is the original Crown of Ralos. When King Marhuitz was crowned the first " +
                    "king of Fortis, it was this crown that was placed upon his head.",
                "Since its creation, the crown has been worn by every ruler of the Tullus dynasty. However, after the " +
                    "execution of Emperor Imafore and the passing of the throne to the Arkan dynasty, King Mezpah had " +
                    "a new crown created.",
            ),
        )

    /** Wiki: Transcript:Cloak of Ranul. */
    val cape =
        MuseumDisplay(
            L.cape,
            "Cloak of Ranul",
            listOf(
                "It is said that the cloak on display here was crafted during the first Teok Xiki, more commonly " +
                    "known as the Gathering.",
                "The Gathering is the process used by both the Church of Ralos and the Sect of Ranul to select a new " +
                    "Teokan after the death of the previous one. This cloak was likely presented as a gift to the " +
                    "newly selected Teokan of Ranul.",
            ),
        )

    /** Wiki: Transcript:Empty Display (Knight of Varlamore Armour) (loc 52697, "Empty Display"). */
    val armour =
        MuseumDisplay(
            L.armour,
            "Knight of Varlamore Armour",
            listOf(
                "The armour normally displayed here is currently being cleaned.",
                "The Knights of Varlamore were founded by King Mezpah after his ascension to the throne. These " +
                    "knights are selected by either the kingdom's ruler or their heir, with any citizen of Varlamore " +
                    "having the ability to become one.",
                "Knights of Varlamore can serve in a variety of duties across the kingdom and are granted a set of " +
                    "prestigious armour like that shown here.",
            ),
        )

    /**
     * Wiki: Transcript:Kualti Daggers ("six elite warrior" as written). All three variants show the same
     * card (Kualti Daggers, Trivia).
     */
    private val kualtiText =
        listOf(
            "The Kualti were founded by King Mezpah after his ascension to the throne. These six elite warrior are " +
                "chosen from the Knights of Varlamore and act as the royal guard for the ruler of the kingdom.",
            "Upon their selection, each Kualti is granted a weapon of their choice alongside a Kualti dagger, with " +
                "them keeping these weapons until death. After the passing of a Kualti, their dagger is displayed " +
                "here in the Grand Museum.",
        )
    val dagger01 = MuseumDisplay(L.dagger01, "Kualti Daggers", kualtiText)
    val dagger02 = MuseumDisplay(L.dagger02, "Kualti Daggers", kualtiText)
    val dagger03 = MuseumDisplay(L.dagger03, "Kualti Daggers", kualtiText)

    /** Wiki: Transcript:Royal Accord of Twill (scenery). */
    val scroll =
        MuseumDisplay(
            L.scroll,
            "Royal Accord of Twill",
            listOf(
                "The Royal Accord of Twill is an ancient document detailing the transfer of power from Kourend's " +
                    "Council of Elders to the Five Houses.",
                "Following the War of Betrayal, King Kharedst III of Kourend arranged for the original document to " +
                    "be displayed here in the Grand Museum. However, a naval disaster resulted in the loss of the " +
                    "accord. As such, the document shown here is a replica.",
            ),
        )

    /** Wiki: Transcript:Icon of Ralos ("existance" as written, marked sic on the Wiki). */
    val ralos =
        MuseumDisplay(
            L.ralos,
            "Icon of Ralos",
            listOf(
                "The icon on display here is believed to be the oldest icon of Ralos in existance. The icon predates " +
                    "the founding of Fortis by hundreds of years and acts as a reminder of just how long Ralos has " +
                    "been worshipped.",
                "While the origin of the icon has long been debated, most historians now agree that it came to " +
                    "Varlamore alongside early settlers from Kourend.",
            ),
        )

    /** Wiki: Transcript:Column of Kourend. */
    val kourendHistory =
        MuseumDisplay(
            L.kourend_history,
            "History of Kourend",
            listOf(
                "The column on display here is one of two built at the end of the War of Betrayal. This column " +
                    "depicts various key events in Kourend's history, most notably the Age of Strife.",
                "The Age of Strife was considered the darkest era in Kourend's history, but it was also during this " +
                    "period that refugees fleeing Kourend first braved the Custodia Mountains. It was these refugees " +
                    "who would go on to found the first settlements of Varlamore, including Fortis.",
            ),
        )

    /** Wiki: Transcript:Column of Imafore's Betrayal. */
    val imaforeHistory =
        MuseumDisplay(
            L.imafore_history,
            "Imafore's Betrayal",
            listOf(
                "The column on display here is one of two built at the end of the War of Betrayal. This column " +
                    "depicts the event that ignited the war between Kourend and Varlamore: Imafore's killing of the " +
                    "Kourend royal family.",
                "The war went on to last six years and ended at the Battle of the Proudspire when Varlamorian freedom " +
                    "fighters led by Imafore's own cousin captured him. Imafore was executed soon after, with his " +
                    "cousin, Mezpah Arkan, taking the throne.",
            ),
        )

    /**
     * Wiki: Transcript:Empty display (Tempestus Model) (loc 52706, "Empty display"; "construnction" as
     * written, marked sic on the Wiki).
     */
    val tempestus =
        MuseumDisplay(
            L.tempestus,
            "Tempestus Model",
            listOf(
                "The model normally displayed here is currently being cleaned.",
                "100 years after the founding of Fortis, it was decreed that a second settlement be built to address " +
                    "issues caused by the fast growing population. At the time, the islands of Tempest Bay were not " +
                    "considered a strong contender due to the unstable ground and the presence of a band of hill " +
                    "giants. However, the unlikely defeat of the giants ultimately led to the construnction of " +
                    "Tempestus. The model here shows the city as it exists today.",
            ),
        )

    /** Wiki: Transcript:Armour of the Cloud Titan (loc `civitas_museum_display_storm_titan`). */
    val stormTitan =
        MuseumDisplay(
            L.storm_titan,
            "Armour of the Cloud Titan",
            listOf(
                "The armour on display here was once worn by the Cloud Titan that inhabited the islands of Tempest Bay.",
                "Despite the Cloud Titan being defeated around 900 years ago, the armour was not found until roughly " +
                    "700 years later when it was donated to the museum by a traveller.",
                "The traveller claimed to have slain the Cloud Titan himself, with the giant having survived its " +
                    "original defeat. However, experts consider this unlikely.",
            ),
        )

    /** Wiki: Transcript:Old One Statue (loc `civitas_museum_display_perilous_moons`). */
    val oldOne =
        MuseumDisplay(
            L.perilous_moons,
            "Old One Statue",
            listOf(
                "On display here are various pieces of an Old One statue. The Old Ones were a race that inhabited " +
                    "Varlamore hundreds of years before the first human settlers arrived here, with them being strong " +
                    "worshippers of Ralos and Ranul.",
                "This statue is believed to depict a spirit called a nagua. It is said that the Old Ones summoned " +
                    "these spirits for various reasons via a magical art called naguanil.",
            ),
        )

    /** Wiki: Transcript:Fang of the Colossal Wyrm. */
    val wyrmFang =
        MuseumDisplay(
            L.wyrm_fang,
            "Fang of the Colossal Wyrm",
            listOf(
                "On display here is a fang from the Colossal Wyrm. The wyrm is believed to have originated from deep " +
                    "within the Hailstorm Mountains, but for unknown reasons, it travelled to the Avium Savannah " +
                    "around 200 years ago. The wyrm terrorised the region for many moons before warriors from across " +
                    "the kingdom finally banded together to defeat it."
            ),
        )

    /** Wiki: Transcript:Statue of Taur. */
    val taur =
        MuseumDisplay(
            L.statue_taur,
            "Statue of Taur",
            listOf("This statue depicts the legendary hero Taur, sometimes known as the Young Bull."),
        )

    /** Wiki: Transcript:Statue of Dizana. */
    val dizana =
        MuseumDisplay(
            L.statue_dizana,
            "Statue of Dizana",
            listOf("This statue depicts the legendary hero Dizana, sometimes known as the Heroine of the Hunt."),
        )

    /** Wiki: Transcript:Statue of Xerna. */
    val xerna =
        MuseumDisplay(
            L.statue_xerna,
            "Statue of Xerna",
            listOf("This statue depicts the legendary hero Xerna, sometimes known as the Mother of Wisdom."),
        )

    /** Wiki: Transcript:Statue of Marhuitz. */
    val marhuitz =
        MuseumDisplay(
            L.statue_marhuitz,
            "Statue of Marhuitz",
            listOf(
                "This statue depicts the legendary hero Marhuitz, the first king of Fortis. He was sometimes known as " +
                    "the Old Wolf."
            ),
        )

    /** Wiki: Transcript:Statue of Atlazora. */
    val atlazora =
        MuseumDisplay(
            L.statue_atlazora,
            "Statue of Atlazora",
            listOf(
                "This statue depicts the legendary hero Atlazora, sometimes known as the Jaguar of Night's Shadow."
            ),
        )

    /** Wiki: Transcript:Statue of Quoatlos. */
    val quoatlos =
        MuseumDisplay(
            L.statue_quoatlos,
            "Statue of Quoatlos",
            listOf("This statue depicts the legendary hero Quoatlos, sometimes known as the Feathered Serpent."),
        )

    /** Wiki: Transcript:Statue of King Maximus ("sacrified" as written). */
    val maximus =
        MuseumDisplay(
            L.statue_maximus,
            "Statue of King Maximus",
            listOf(
                "This statue depicts King Maximus, the creator of the Fortis Colosseum.",
                "In the early days of the kingdom, criminals were sacrified to Ralos in a temple atop the Fortis " +
                    "Cliffs. However, King Maximus ordered the destruction of this temple, insisting there was no " +
                    "place for human sacrifice in Varlamore.",
                "In place of the temple, King Maximus had the Fortis Colosseum built, with it remaining there to this " +
                    "day.",
            ),
        )

    val all: List<MuseumDisplay> =
        listOf(
            quiver,
            crown,
            cape,
            armour,
            dagger01,
            dagger02,
            dagger03,
            scroll,
            ralos,
            kourendHistory,
            imaforeHistory,
            tempestus,
            stormTitan,
            oldOne,
            wyrmFang,
            taur,
            dizana,
            xerna,
            marhuitz,
            atlazora,
            quoatlos,
            maximus,
        )
}

internal object GrandMuseumLocs : LocReferences() {
    val quiver = find("civitas_museum_display_quiver")
    val crown = find("civitas_museum_display_crown")
    val cape = find("civitas_museum_display_cape")
    val armour = find("civitas_museum_display_armour")
    val dagger01 = find("civitas_museum_display_dagger01")
    val dagger02 = find("civitas_museum_display_dagger02")
    val dagger03 = find("civitas_museum_display_dagger03")
    val scroll = find("civitas_museum_display_scroll")
    val ralos = find("civitas_museum_display_ralos01")
    val kourend_history = find("civitas_museum_display_kourend_history")
    val imafore_history = find("civitas_museum_display_imafore_history")
    val tempestus = find("civitas_museum_display_tempestus")
    val storm_titan = find("civitas_museum_display_storm_titan")
    val perilous_moons = find("civitas_museum_display_perilous_moons")
    val wyrm_fang = find("civitas_museum_display_wyrm_fang")
    val statue_taur = find("civitas_museum_statue_taur")
    val statue_dizana = find("civitas_museum_statue_dizana")
    val statue_xerna = find("civitas_museum_statue_xerna")
    val statue_marhuitz = find("civitas_museum_statue_marhuitz")
    val statue_atlazora = find("civitas_museum_statue_atlazora")
    val statue_quoatlos = find("civitas_museum_statue_quoatlos")
    val statue_maximus = find("civitas_museum_statue_maximus")
}

internal object GrandMuseumInterfaces : InterfaceReferences() {
    val fortis_museum = find("fortis_museum")
}

internal object GrandMuseumComponents : ComponentReferences() {
    val title = find("fortis_museum:title")
    val text = find("fortis_museum:text")
}
