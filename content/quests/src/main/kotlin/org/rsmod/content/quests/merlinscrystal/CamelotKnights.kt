package org.rsmod.content.quests.merlinscrystal

/**
 * The Camelot knights' ordinary Talk-to (Wiki "Transcript:Sir <name>", "Standard dialogue": before
 * and after Merlin's Crystal). The quests' own knight conversations win while a quest wants the
 * player; this is the default, so no state leaves a knight silent. The "After King's Ransom"
 * variants are left out until that quest exists here.
 *
 * Authored lines (Wiki Transcripts "Sir Bedivere/Kay/Lancelot/Lucan/Palomedes/Pelleas/Tristram/
 * Gawain": not on the Merlin's Crystal transcript page).
 */
internal object CamelotKnights {
    /** One spoken line: [npc] true when the knight speaks, false when the player does. */
    class Line(val npc: Boolean, val text: String)

    private fun n(text: String) = Line(true, text)

    private fun p(text: String) = Line(false, text)

    /** Knight display name (the Wiki's, as in [McNpcs.knights]) -> his lines before / after Merlin's Crystal. */
    val linear: Map<String, Pair<List<Line>, List<Line>>> =
        mapOf(
            "Sir Bedivere" to
                (listOf(
                    n("May I help you?"),
                    p("I'm really just looking for a quest..."),
                    n("Fortune favours us both then adventurer. I suggest you go and speak to King Arthur."),
                ) to
                    listOf(
                        n("May I help you?"),
                        n("All Knights of the Round thank you for your assistance in this trying time for us."),
                    )),
            "Sir Kay" to
                (listOf(
                    n("Good morrow!"),
                    p("Morning. Know where an adventurer has to go to find a quest around here?"),
                    n(
                        "An adventurer eh? There is no service finer than serving the bountiful King Arthur, and I happen to know there's an important quest to fulfill."
                    ),
                ) to
                    listOf(
                        n("Good morrow!"),
                        n("Sir Knight! Many thanks for your assistance in restoring Merlin to his former freedom!"),
                    )),
            "Sir Lucan" to
                (listOf(
                    n("Hello there adventurer."),
                    p("I'm looking for a quest..."),
                    n("Talk to the King then adventurer. He is always looking for men of bravery to aid him in his actions."),
                ) to listOf(n("Hello there adventurer."), n("Congratulations on freeing Merlin!"))),
            "Sir Palomedes" to
                (listOf(
                    n("Hello there adventurer, what do you want of me?"),
                    p("I'd like some advice on finding a quest."),
                    n(
                        "I do not know of any myself... but it would perhaps be worth your while asking the King if he has any tasks for you."
                    ),
                ) to
                    listOf(
                        n("Hello there adventurer, what do you want of me?"),
                        n("After your help freeing Merlin, my help is the least I can offer as a man of honour."),
                        p("Nothing right now, but I'll bear it in mind. Thanks."),
                    )),
            "Sir Pelleas" to
                (listOf(
                    n("Greetings to the court of King Arthur!"),
                    p("Hello. I'm looking for a quest. Who should I talk to?"),
                    n("King Arthur will let you know. I believe he has a quest at the moment."),
                ) to
                    listOf(
                        n("Greetings to the court of King Arthur!"),
                        n("You are a very talented Knight indeed to have freed Merlin so quickly. You have all of our gratitude."),
                    )),
            "Sir Tristram" to
                (listOf(
                    n("Hail Arthur, King of the Britons!"),
                    p("Um... Hello."),
                    p("I'm looking for adventure! More specifically, some sort of quest."),
                    n("...Then hail Arthur, King of Britons, like I just said."),
                    p("Oh. Ok."),
                    p("I thought you just had a weird way of saying hello is all."),
                ) to
                    listOf(
                        n("Hail Arthur, King of the Britons!"),
                        p("Um... Hello."),
                        n("Thanks for freeing Merlin."),
                        p("No problem. It was easy."),
                    )),
        )

    /** Sir Gawain: "Good day." / "Know you of any quests sir knight?" with the reply by quest progress. */
    const val GAWAIN_GREETING = "Good day to you!"
    const val GAWAIN_QUEST_BEFORE = "The king is the man to talk to if you want a quest."
    const val GAWAIN_QUEST_AFTER = "I think you've done the main quest we were on right now..."

    /** Sir Lancelot's greeting and the replies of his two options (the second one by progress). */
    const val LANCELOT_GREETING = "Greetings! I am Sir Lancelot, the greatest Knight in the land! What do you want?"
    val LANCELOT_PROUD = listOf("I have every right to be proud of myself.", "My prowess in battle is world renowned!")
    val LANCELOT_QUEST_BEFORE = listOf("Leave questing to the professionals.", "Such as myself.")
    const val LANCELOT_AFTER =
        "Hmmm. I heard you freed Merlin. Either you're better than you look or you got lucky. I think the latter."
}
