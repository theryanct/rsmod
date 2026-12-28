package org.rsmod.content.quests.spec

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.leaveHookMisuse
import org.rsmod.content.quests.framework.spec.locHookMisuse
import org.rsmod.content.quests.framework.spec.rewriteMisuse
import org.rsmod.content.quests.framework.spec.speakersMisuse
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * Every quest spec (the .toml files in content/quests/specs) loads (schema version, built vocabulary, named
 * sets), and every transcript section, `cond` and option it names is in its `.dialogue` file.
 */
class QuestSpecsTest {
    @Test
    fun `every spec loads and names only real transcript lines`() {
        val specs = specsDir().listFiles { f -> f.name.endsWith(".toml") }.orEmpty().sortedBy { it.name }
        assertTrue(specs.isNotEmpty()) { "no specs in ${specsDir().absolutePath}" }
        val problems = ArrayList<String>()
        for (file in specs) {
            val key = file.name.removeSuffix(".toml")
            val spec =
                try {
                    QuestSpecs.load(key)
                } catch (e: QuestSpecException) {
                    problems += e.message.orEmpty()
                    continue
                }
            val dialogue = dialogueFile(spec.dialogue)
            if (dialogue == null) {
                problems += "$key: no ${spec.dialogue}.dialogue under src/main/resources"
                continue
            }
            val lines = dialogue.readLines().map { it.split('\t') }
            // As QuestDialogue.parse names them: repeated headings become "Title (2)", "Title (3)", ...
            val sections = HashSet<String>()
            // Sections with no rows before the next heading (a Wiki parent heading, or rows an older
            // converter dropped: Lunar Diplomacy's RSFont message played nothing).
            val empty = HashSet<String>()
            val rows = lines.filter { it.size > 1 && !it[0].startsWith("#") }
            for ((i, row) in rows.withIndex()) {
                if (row[1] != "section") continue
                val title = row.getOrNull(2) ?: continue
                var name = title
                var copy = 2
                while (name in sections) name = "$title (${copy++})"
                sections += name
                if (rows.getOrNull(i + 1)?.get(1).let { it == null || it == "section" }) empty += name
            }
            val conds = lines.filter { it.getOrNull(1) == "cond" }.mapNotNull { it.getOrNull(2) }.toSet()
            val options = lines.filter { it.getOrNull(1) == "option" }.mapNotNull { it.getOrNull(2) }.toSet()
            val ruleLists = spec.talks.map { it.rules } + spec.interacts.map { it.rules }
            for (rules in ruleLists) {
                for (rule in rules) {
                    val named = listOfNotNull(rule.section) +
                        (rule.then + rule.after.flatMap { it.actions })
                            .filter { it.startsWith("section:") }
                            .map { it.removePrefix("section:") }
                    for (s in named) if (s !in sections) problems += "$key: no section '$s' in ${dialogue.name}"
                    // An empty section plays nothing unless the rule hands the talk to a hook
                    // (Dream Mentor's "Gearing up": hook:dream_gear).
                    if (rule.then.none { it.startsWith("hook:") }) {
                        for (s in named) if (s in empty) problems += "$key: section '$s' in ${dialogue.name} is empty"
                    }
                }
            }
            spec.requirements.refuse?.let {
                if (it !in sections) problems += "$key: no refuse section '$it' in ${dialogue.name}"
            }
            for (talk in spec.talks) {
                for (c in talk.conditions.keys) if (c !in conds) problems += "$key: no cond '$c' in ${dialogue.name}"
                for (o in talk.options.keys) if (o !in options) problems += "$key: no option '$o' in ${dialogue.name}"
            }
        }
        assertTrue(problems.isEmpty()) { problems.joinToString("\n") }
    }

    @Test
    fun `vocabulary the runner doesn't build fails the load`() {
        val spec =
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["moon_is_full"]
            section = "Talking to Wizard Mizgog"
            """.trimIndent()
        val error = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec) }
        assertTrue("moon_is_full" in error.message.orEmpty()) { error.message.orEmpty() }
    }

    /** A talk rule that runs only hook: actions loads (the hook owns the chat); one with no line and no hook still fails. */
    @Test
    fun `a hook-only talk rule loads, an empty or mixed one does not`() {
        fun spec(then: String) =
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            hooks = ["greet"]
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["state=0"]
            then = $then
            """.trimIndent()
        QuestSpecs.parseText("x", spec("""["hook:greet"]"""))
        for (bad in listOf("""[]""", """["hook:greet", "set_state:1"]""")) {
            val error = assertThrows<QuestSpecException>(bad) { QuestSpecs.parseText("x", spec(bad)) }
            assertTrue("needs section, authored or a hand_in action" in error.message.orEmpty()) { error.message.orEmpty() }
        }
    }

    /** A loc hook (QuestSpecHooks.action with ClickedLoc) runs only from an `[[interact]]` loc rule; from a talk the bind refuses it. */
    @Test
    fun `a loc hook binds from a loc rule and is refused from a talk`() {
        fun spec(talkThen: String) =
            """
            schema_version = 2
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            hooks = ["greet", "plinth"]
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["state=0"]
            then = $talkThen
            [[interact]]
            loc = "ds2_tomb_plinth_empty"
            op = "Search"
            [[interact.rules]]
            when = ["state=0"]
            then = ["hook:plinth"]
            """.trimIndent()
        val hooks = QuestSpecHooks().apply {
            action("greet") {}
            action("plinth", QuestSpecHooks.ClickedLoc) {}
        }
        assertEquals(null, locHookMisuse(QuestSpecs.parseText("x", spec("""["hook:greet"]""")), hooks))
        val refused = locHookMisuse(QuestSpecs.parseText("x", spec("""["hook:plinth"]""")), hooks)
        assertTrue(refused.orEmpty().startsWith("talk[0] runs loc hook 'plinth'")) { refused.orEmpty() }
        // Registered as a plain action, the same name is no loc hook.
        val plain = QuestSpecHooks().apply { action("greet") {}; action("plinth") {} }
        assertEquals(null, locHookMisuse(QuestSpecs.parseText("x", spec("""["hook:plinth"]""")), plain))
    }

    /**
     * `[quest.leave_hooks]` is opt-in (none without the key), and refused at load for an empty table, a hook not in
     * `[quest] hooks`, an empty list and a condition that isn't a stage; at bind for a hook with no `leave()` behind it,
     * a `leave()` the key doesn't name, and a leave hook run as `hook:`.
     */
    @Test
    fun `leave hooks are opt-in and refused when wrong`() {
        fun spec(quest: String, talkThen: String = """["hook:greet"]""") =
            """
            schema_version = 5
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            $quest
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["state=0"]
            then = $talkThen
            """.trimIndent()
        val hooks = """hooks = ["greet", "ashore"]"""
        assertEquals(emptyMap<String, List<String>>(), QuestSpecs.parseText("x", spec("""hooks = ["greet"]""")).leaveHooks)
        val good = QuestSpecs.parseText("x", spec("$hooks\nleave_hooks = { ashore = [\"state in 1..2\"] }"))
        assertEquals(mapOf("ashore" to listOf("state in 1..2")), good.leaveHooks)
        for ((quest, says) in listOf(
            "$hooks\nleave_hooks = {}" to "leave_hooks is empty",
            """hooks = ["greet"]""" + "\nleave_hooks = { ashore = [\"state=1\"] }" to "no such hook in [quest] hooks",
            "$hooks\nleave_hooks = { ashore = [] }" to "an empty list",
            "$hooks\nleave_hooks = { ashore = [\"carries:hammer\"] }" to "not a stage condition",
            "$hooks\nleave_hooks = [\"ashore\"]" to "must be a table",
        )) {
            val error = assertThrows<QuestSpecException>(quest) { QuestSpecs.parseText("x", spec(quest)) }
            assertTrue(says in error.message.orEmpty()) { "$quest: ${error.message}" }
        }
        val both = QuestSpecHooks().apply { action("greet") {}; leave("ashore") { _, _ -> } }
        assertEquals(null, leaveHookMisuse(good, both))
        val none = QuestSpecHooks().apply { action("greet") {}; action("ashore") {} }
        assertEquals("leave hook 'ashore' has no leave(\"ashore\") behind it", leaveHookMisuse(good, none))
        val extra = QuestSpecHooks().apply { action("greet") {}; leave("ashore") { _, _ -> }; leave("other") { _, _ -> } }
        assertEquals("leave(\"other\") is not in [quest.leave_hooks]", leaveHookMisuse(good, extra))
        val runAsAction = QuestSpecs.parseText("x", spec("$hooks\nleave_hooks = { ashore = [\"state=1\"] }", """["hook:ashore"]"""))
        assertTrue(leaveHookMisuse(runAsAction, both).orEmpty().startsWith("leave hook 'ashore' is run as hook:ashore")) {
            leaveHookMisuse(runAsAction, both).orEmpty()
        }
    }

    /** A hand-in's then runs wherever its hand_in action runs (a talk too), so a loc hook there is refused as well. */
    @Test
    fun `a loc hook in a hand-in's then is refused`() {
        fun spec(handThen: String) =
            """
            schema_version = 5
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            hooks = ["greet", "plinth"]
            [[hand_ins]]
            key = "beads"
            items = [{ obj = "red_bead", mark = "imp:1" }]
            then = $handThen
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["state=0"]
            then = ["hand_in:beads"]
            """.trimIndent()
        val hooks = QuestSpecHooks().apply {
            action("greet") {}
            action("plinth", QuestSpecHooks.ClickedLoc) {}
        }
        assertEquals(null, locHookMisuse(QuestSpecs.parseText("x", spec("""["hook:greet"]""")), hooks))
        val refused = locHookMisuse(QuestSpecs.parseText("x", spec("""["hook:plinth"]""")), hooks)
        assertTrue(refused.orEmpty().startsWith("hand_ins 'beads' runs loc hook 'plinth'")) { refused.orEmpty() }
    }

    /**
     * `[[talk]] wants` (opt-in): the quest is in the shared npc's menu only while all of it holds. The default talk still
     * has a rule before the start and after the end, and there the quest is not offered; without `wants` it was, by the
     * old "any rule applies". An empty `wants` or an unbuilt predicate fails the load.
     */
    @Test
    fun `talk wants keeps the quest out of the shared menu where only the plain talk has a rule`() {
        fun spec(wants: String?) =
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 105
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            default = true
            ${if (wants != null) "wants = $wants" else ""}
            [[talk.rules]]
            when = ["state<5"]
            authored = { mood = "neutral", text = "Before." }
            [[talk.rules]]
            when = ["state in 5..104"]
            authored = { mood = "neutral", text = "During." }
            [[talk.rules]]
            when = ["state>=105"]
            authored = { mood = "neutral", text = "After." }
            """.trimIndent()
        // The state predicates this spec uses, for one quest state.
        fun holds(state: Int): (String) -> Boolean = { p ->
            when (p) {
                "started" -> state > 0
                "state<5" -> state < 5
                "state in 5..104" -> state in 5..104
                "state>=105" -> state >= 105
                "state<105" -> state < 105
                else -> error("predicate '$p' not in this test")
            }
        }
        val plain = QuestSpecs.parseText("x", spec(null)).talks.single()
        val gated = QuestSpecs.parseText("x", spec("""["started", "state<105"]""")).talks.single()
        for (state in listOf(0, 105)) {
            assertTrue(plain.wanted(holds(state))) { "without wants, state $state has a rule, so the quest is offered" }
            assertTrue(!gated.wanted(holds(state))) { "with wants, state $state (the plain talk's rule only) offers no quest" }
        }
        assertTrue(gated.wanted(holds(50))) { "with wants, the running quest is offered" }
        // wants only narrows: where it holds but no rule does, nothing is offered (no silent Talk-to).
        val wide = QuestSpecs.parseText("x", spec("""["state<105"]""")).talks.single()
        val ruleless = wide.copy(rules = wide.rules.filter { "state<5" !in it.whenAll })
        val setup = ruleless.wants.all(holds(0)) && ruleless.rules.none { r -> r.whenAll.all(holds(0)) }
        assertTrue(setup) { "setup: wants holds at 0, no rule does" }
        assertTrue(!ruleless.wanted(holds(0))) { "wants holds but no rule applies at 0: the quest is not offered" }
        for (bad in listOf("[]", """["moon_is_full"]""", "\"started\"")) {
            assertThrows<QuestSpecException>(bad) { QuestSpecs.parseText("x", spec(bad)) }
        }
    }

    /** [quest.hook_states] is grader/lint metadata (progression check): the loader must accept it. */
    @Test
    fun `quest hook_states loads`() {
        val spec =
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [quest.hook_states]
            fight = [1, "complete"]
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            section = "Talking to Wizard Mizgog"
            """.trimIndent()
        val parsed = QuestSpecs.parseText("x", spec)
        assertEquals(2, parsed.complete)
        // SpecPlayer M1: the loader keeps the table (it was accepted but dropped).
        assertEquals(mapOf("fight" to listOf("1", "complete")), parsed.hookStates)
    }

    @Test
    fun `quest def_name loads`() {
        // RFD subquests (checker 12-09): Wiki page and QuestDef name differ.
        val spec =
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "Recipe for Disaster/Freeing Pirate Pete"
            def_name = "Freeing Pirate Pete"
            wiki_page = "Recipe for Disaster/Freeing Pirate Pete"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            section = "Talking to Wizard Mizgog"
            """.trimIndent()
        assertEquals("Freeing Pirate Pete", QuestSpecs.parseText("x", spec).defName)
    }

    private fun sourcesSpec(sources: String) =
        """
        schema_version = 1
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        [item_sources]
        $sources
        [[talk]]
        npcs = ["wizard_mizgog_quest"]
        [[talk.rules]]
        section = "Talking to Wizard Mizgog"
        """.trimIndent()

    @Test
    fun `item_sources load and bad ones are refused`() {
        val s =
            QuestSpecs.parseText(
                "x",
                sourcesSpec(
                    """
                    red_bead = "drop:imp@3100,3250,0"
                    bucket = "spawn:3225,3290,0"
                    pot = "shop:generalshopkeeper1"
                    egg = "locker:chickencoop/Take@3230,3298,0"
                    flour = "locker:sack@3166,3305,0"
                    rope = "supply:"
                    lit = "make:tinderbox>unlit"
                    water = "make:sink>vial"
                    """.trimIndent()
                ),
            )
        val src = s.itemSources
        assertEquals(QuestSpec.ItemSource("drop", "imp", null, listOf(3100, 3250, 0)), src["red_bead"])
        assertEquals(QuestSpec.ItemSource("spawn", null, null, listOf(3225, 3290, 0)), src["bucket"])
        assertEquals(QuestSpec.ItemSource("shop", "generalshopkeeper1", null, null), src["pot"])
        assertEquals(QuestSpec.ItemSource("locker", "chickencoop", "Take", listOf(3230, 3298, 0)), src["egg"])
        assertEquals("Search", src.getValue("flour").op)
        assertEquals(QuestSpec.ItemSource("supply", null, null, null), src["rope"])
        assertEquals(QuestSpec.ItemSource("make", "tinderbox>unlit", null, null), src["lit"]) // v5 ext 4
        assertEquals(QuestSpec.ItemSource("make", "sink>vial", null, null), src["water"]) // v5 ext 5: a loc first
        for (bad in listOf("drop:imp", "spawn:imp", "shop:x/Buy@1,2,0", "chest:x", "locker:sack", "supply:rope", "make:tinderbox", "make:a>b@1,2,0")) {
            assertThrows<QuestSpecException>(bad) { QuestSpecs.parseText("x", sourcesSpec("a = \"$bad\"")) }
        }
    }

    @Test
    fun `v4 reads requirements combat and item-on-item interacts`() {
        val spec = QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            use = ["bucket_empty"]"""))
        assertEquals(85, spec.requirements.combat)
        assertEquals("spade", spec.interacts.single().obj)
        val withOp = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            op = "Dig"""")) }
        assertTrue("obj takes use" in withOp.message.orEmpty()) { withOp.message.orEmpty() }
        val twoTargets = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            loc = "fountain"
            use = ["bucket_empty"]""")) }
        assertTrue("exactly one of loc / npc / obj" in twoTargets.message.orEmpty()) { twoTargets.message.orEmpty() }
    }

    @Test
    fun `v5 reads hand_ins, external and the new predicates and actions`() {
        val spec =
            QuestSpecs.parseText(
                "x",
                v5Spec(
                    whenAll = """["not_started", "owns:spade", "wears:amulet_of_accuracy", "inv_space:2", "at:3200,3200,3210,3210,0", "can_hand_in:beads", "!handed:beads:red_bead"]""",
                    then = """["hand_in:beads", "add_var:imp+1"]""",
                ),
            )
        val hand = spec.handIns.single()
        assertEquals(listOf("red_bead", "black_bead"), hand.items.map { it.obj })
        assertEquals("imp:1", hand.items[1].mark)
        assertEquals(1, hand.perTalk)
        assertEquals("Thanks for all of them", hand.last)
        assertEquals("fountain", spec.external.single().loc)
        assertEquals(intArrayOf(3200, 3200, 3210, 3210, 0).toList(), QuestSpecs.parseArea("3210,3210,3200,3200,0")!!.toList())
        fun bad(whenAll: String, then: String = "[]"): String =
            assertThrows<QuestSpecException> { QuestSpecs.parseText("x", v5Spec(whenAll, then)) }.message.orEmpty()
        bad("""["handed:nope"]""").let { assertTrue("names no [[hand_ins]] key" in it) { it } }
        bad("""["handed:beads:white_bead"]""").let { assertTrue("names no item" in it) { it } }
        bad("""["at:1,2,3"]""").let { assertTrue("at:x1,z1,x2,z2" in it) { it } }
        bad("""["inv_space:40"]""").let { assertTrue("inv_space:<1..28>" in it) { it } }
        bad("""["not_started"]""", """["add_var:imp=1"]""").let { assertTrue("add_var:<var>+<n>" in it) { it } }
        bad("""["not_started"]""", """["hand_in:nope"]""").let { assertTrue("names no [[hand_ins]] key" in it) { it } }
    }

    @Test
    fun `kills load, and a bad one is refused`() {
        fun spec(kill: String) = v5Spec("""["not_started"]""", "[]") + "\n" + kill.trimIndent()
        val good =
            """
            [[kills]]
            npc = "imp"
            when = ["state=1"]
            do = ["set_state:2", "set_flag:imp", "mes:The imp is dead."]
            """
        val kill = QuestSpecs.parseText("x", spec(good)).kills.single()
        assertEquals("imp", kill.npc)
        assertEquals(listOf("state=1"), kill.whenAll)
        assertEquals(listOf("set_state:2", "set_flag:imp", "mes:The imp is dead."), kill.actions)
        fun bad(kill: String): String = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec(kill)) }.message.orEmpty()
        bad("[[kills]]\nwhen = []\ndo = [\"set_state:2\"]").let { assertTrue("needs npc" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = []").let { assertTrue("needs do" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"give:spade\"]").let { assertTrue("can't run on a kill" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"complete\"]").let { assertTrue("can't run on a kill" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"mes:x\", \"set_state:2\"]").let { assertTrue("go after the var actions" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = [\"nope:1\"]\ndo = [\"set_state:2\"]").let { assertTrue("is not built yet" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"set_var:imp\"]").let { assertTrue("needs set_var" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"set_state:2\"]\nhero = true").let { assertTrue("is not built yet" in it) { it } }
    }

    /** v5 extension 10: `share` is off unless set, true or false only. */
    @Test
    fun `kills share is off by default and must be true or false`() {
        fun spec(extra: String) = v5Spec("""["not_started"]""", "[]") + "\n[[kills]]\nnpc = \"imp\"\nwhen = [\"state=1\"]\ndo = [\"set_state:2\"]\n$extra"
        assertEquals(false, QuestSpecs.parseText("x", spec("")).kills.single().share)
        assertEquals(true, QuestSpecs.parseText("x", spec("share = true")).kills.single().share)
        assertEquals(false, QuestSpecs.parseText("x", spec("share = false")).kills.single().share)
        val notBool = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec("share = \"yes\"")) }.message.orEmpty()
        assertTrue("share must be true or false" in notBool) { notBool }
    }

    /** v5 extension 11: a quest spec with an imp spawn, [quest] extra keys and a kill. */
    private fun ext11Spec(quest: String, kill: String = "", spawn: String = "") =
        """
        schema_version = 5
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        $quest
        [[talk]]
        npcs = ["wizard_mizgog_quest"]
        [[talk.rules]]
        when = ["state=0"]
        then = ["mes:Authored test line."]
        section = "Talking to Mizgog"
        [[spawns]]
        key = "imp_a"
        npc = "imp"
        at = [3200, 3200, 0]
        $spawn
        [[spawns]]
        key = "imp_b"
        npc = "imp"
        at = [3202, 3200, 0]
        $kill
        """.trimIndent()

    /** v5 extension 11: rounds hold only spawn:/despawn: of real keys; absent = none. */
    @Test
    fun `rounds load and anything but spawn or despawn is refused`() {
        assertEquals(emptyMap<String, List<String>>(), QuestSpecs.parseText("x", ext11Spec("")).rounds)
        val good = QuestSpecs.parseText("x", ext11Spec("rounds = { deck = [\"spawn:imp_a\", \"spawn:imp_b\"] }"))
        assertEquals(mapOf("deck" to listOf("spawn:imp_a", "spawn:imp_b")), good.rounds)
        for ((quest, says) in listOf(
            "rounds = {}" to "rounds is empty",
            "rounds = { deck = [] }" to "an empty round",
            "rounds = { deck = [\"set_state:2\"] }" to "can't run in a round",
            "rounds = { deck = [\"hook:greet\"] }" to "can't run in a round",
            "rounds = { deck = [\"spawn:nope\"] }" to "names no [[spawns]] key",
            "rounds = [\"spawn:imp_a\"]" to "must be a table",
        )) {
            val error = assertThrows<QuestSpecException>(quest) { QuestSpecs.parseText("x", ext11Spec(quest)) }
            assertTrue(says in error.message.orEmpty()) { "$quest: ${error.message}" }
        }
    }

    /** v5 extension 11: a kill may spawn the next and test killed:<key>; killed of a key with no spawn is refused. */
    @Test
    fun `kills may spawn and despawn, and killed names a spawn key`() {
        val kill = "[[kills]]\nnpc = \"imp\"\nwhen = [\"state=1\", \"killed:imp_a\", \"killed:imp_b\"]\ndo = [\"set_state:2\", \"despawn:imp_a\", \"spawn:imp_b\"]"
        val loaded = QuestSpecs.parseText("x", ext11Spec("", kill)).kills.single()
        assertEquals(listOf("set_state:2", "despawn:imp_a", "spawn:imp_b"), loaded.actions)
        fun bad(kill: String): String = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", ext11Spec("", kill)) }.message.orEmpty()
        bad("[[kills]]\nnpc = \"imp\"\nwhen = [\"killed:nope\"]\ndo = [\"set_state:2\"]").let { assertTrue("names no [[spawns]] key" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"spawn:nope\"]").let { assertTrue("names no [[spawns]] key" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"give:spade\"]").let { assertTrue("can't run on a kill" in it) { it } }
    }

    /** A kill's opt-in tele: once a rule, never with share, its args checked; absent = no kill moves anyone. */
    @Test
    fun `a kill may tele once and never with share`() {
        val kill = "[[kills]]\nnpc = \"imp\"\nwhen = [\"state=1\"]\ndo = [\"set_state:2\", \"tele:3200,3201,0\"]"
        assertEquals(listOf("set_state:2", "tele:3200,3201,0"), QuestSpecs.parseText("x", ext11Spec("", kill)).kills.single().actions)
        fun bad(kill: String): String = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", ext11Spec("", kill)) }.message.orEmpty()
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"tele:1,2,0\", \"tele:3,4,0\"]").let { assertTrue("one tele a kill" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"tele:1,2,0\"]\nshare = true").let { assertTrue("tele can't go with share" in it) { it } }
        bad("[[kills]]\nnpc = \"imp\"\nwhen = []\ndo = [\"tele:1,2\"]").let { assertTrue("needs tele:x,z,level" in it) { it } }
    }

    /** v5 extension 11: aggro_range is off unless set, a whole number of tiles in 1..MAX_AGGRO_RANGE. */
    @Test
    fun `spawns aggro_range is off by default and bounded`() {
        val spawns = QuestSpecs.parseText("x", ext11Spec("", spawn = "aggro_range = 6")).spawns
        assertEquals(listOf(6, null), spawns.map { it.aggroRange })
        fun bad(range: String): String =
            assertThrows<QuestSpecException> { QuestSpecs.parseText("x", ext11Spec("", spawn = "aggro_range = $range")) }.message.orEmpty()
        mapOf(
                "0" to "must be 1..${QuestSpecs.MAX_AGGRO_RANGE} tiles",
                "${QuestSpecs.MAX_AGGRO_RANGE + 1}" to "must be 1..${QuestSpecs.MAX_AGGRO_RANGE} tiles",
                "2.5" to "must be a whole number of tiles",
                "\"6\"" to "must be a whole number of tiles",
            )
            .forEach { (range, want) -> bad(range).let { assertTrue(want in it) { "$range: $it" } } }
    }

    /** v5 extension 11: owner_only is off unless set, and true or false only. */
    @Test
    fun `spawns owner_only is off by default and a boolean`() {
        val spawns = QuestSpecs.parseText("x", ext11Spec("", spawn = "owner_only = true")).spawns
        assertEquals(listOf(true, false), spawns.map { it.ownerOnly })
        for (raw in listOf("1", "\"true\"")) {
            val error = assertThrows<QuestSpecException>(raw) { QuestSpecs.parseText("x", ext11Spec("", spawn = "owner_only = $raw")) }
            assertTrue("owner_only must be true or false" in error.message.orEmpty()) { "$raw: ${error.message}" }
        }
    }

    /** `[[spawns]] keep` is off unless set, and true or false only. */
    @Test
    fun `spawns keep is off by default and a boolean`() {
        val spawns = QuestSpecs.parseText("x", ext11Spec("", spawn = "keep = true")).spawns
        assertEquals(listOf(true, false), spawns.map { it.keep })
        for (raw in listOf("1", "\"true\"")) {
            val error = assertThrows<QuestSpecException>(raw) { QuestSpecs.parseText("x", ext11Spec("", spawn = "keep = $raw")) }
            assertTrue("keep must be true or false" in error.message.orEmpty()) { "$raw: ${error.message}" }
        }
    }

    /**
     * v5 extension 11: `[quest] hazards` is off unless set; it loads its numbers and its `when`, and is refused at load
     * for a wrong shape (land_ticks below 1, every below land_ticks + 1, an empty or long damage list, a damage outside
     * 1..255, no tile_spotanim, no or an empty when, a predicate the loader doesn't know, an unknown key). The least
     * every (land_ticks + 1) and the damage's ends load.
     */
    @Test
    fun `hazards are off by default and refused when wrong`() {
        assertEquals(emptyMap<String, QuestSpec.Hazard>(), QuestSpecs.parseText("x", ext11Spec("")).hazards)
        fun hazard(body: String) = "hazards = { fireball = { $body } }"
        val ok = "every = 10, land_ticks = 4, tile_spotanim = \"galvek_area_travel\", damage = [115, 57], when = [\"state=1\"]"
        val good = QuestSpecs.parseText("x", ext11Spec(hazard(ok))).hazards.getValue("fireball")
        assertEquals(QuestSpec.Hazard(10, 4, "galvek_area_travel", null, listOf(115, 57), listOf("state=1")), good)
        val ends = ok.replace("every = 10", "every = 5").replace("damage = [115, 57]", "damage = [255, 1]")
        val least = QuestSpecs.parseText("x", ext11Spec(hazard(ends))).hazards.getValue("fireball")
        assertEquals(QuestSpec.Hazard(5, 4, "galvek_area_travel", null, listOf(255, 1), listOf("state=1")), least)
        for ((quest, says) in listOf(
            "hazards = {}" to "hazards is empty",
            "hazards = [\"fireball\"]" to "must be a table",
            hazard(ok.replace("every = 10", "every = 0")) to "every must be a whole number of ticks from land_ticks + 1 (5)",
            hazard(ok.replace("every = 10", "every = 4")) to "every must be a whole number of ticks from land_ticks + 1 (5)",
            hazard(ok.replace("land_ticks = 4", "land_ticks = 0")) to "land_ticks must be a whole number of ticks from 1",
            hazard(ok.replace("damage = [115, 57]", "damage = []")) to "damage must be",
            hazard(ok.replace("damage = [115, 57]", "damage = [115, 57, 1]")) to "damage must be",
            hazard(ok.replace("damage = [115, 57]", "damage = [-1]")) to "damage must be",
            hazard(ok.replace("damage = [115, 57]", "damage = [0]")) to "whole numbers from 1 to 255",
            hazard(ok.replace("damage = [115, 57]", "damage = [256, 57]")) to "whole numbers from 1 to 255",
            hazard(ok.replace("tile_spotanim = \"galvek_area_travel\", ", "")) to "tile_spotanim is needed",
            hazard(ok.replace(", when = [\"state=1\"]", "")) to "when is needed",
            hazard(ok.replace("when = [\"state=1\"]", "when = []")) to "when is needed",
            hazard(ok.replace("when = [\"state=1\"]", "when = [\"weather:rain\"]")) to "weather:rain",
            hazard("$ok, size = 3") to "unknown key 'size'",
        )) {
            val error = assertThrows<QuestSpecException>(quest) { QuestSpecs.parseText("x", ext11Spec(quest)) }
            assertTrue(says in error.message.orEmpty()) { "$quest: ${error.message}" }
        }
    }

    /** v5 extension 10: `ap` is a loc op's reach in whole tiles, 1..MAX_AP; anything else fails the load. */
    @Test
    fun `interact ap loads on a loc op and is refused otherwise`() {
        fun spec(target: String, ap: String) =
            v5Spec("""["not_started"]""", "[]") + "\n[[interact]]\n$target\nap = $ap\n[[interact.rules]]\nwhen = [\"state=1\"]\nthen = [\"mes:Authored test line.\"]"
        val loc = "loc = \"fountain\"\nop = \"Search\""
        assertEquals(3, QuestSpecs.parseText("x", spec(loc, "3")).interacts.single().ap)
        assertEquals(QuestSpecs.MAX_AP, QuestSpecs.parseText("x", spec(loc, "${QuestSpecs.MAX_AP}")).interacts.single().ap)
        assertEquals(null, QuestSpecs.parseText("x", v4Spec("loc = \"fountain\"\nop = \"Search\"")).interacts.single().ap)
        fun bad(target: String, ap: String): String = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec(target, ap)) }.message.orEmpty()
        mapOf(
                (loc to "2.5") to "must be a whole number of tiles",
                (loc to "\"3\"") to "must be a whole number of tiles",
                (loc to "0") to "must be 1..${QuestSpecs.MAX_AP} tiles",
                (loc to "${QuestSpecs.MAX_AP + 1}") to "must be 1..${QuestSpecs.MAX_AP} tiles",
                ("npc = \"imp\"\nop = \"Attack\"" to "3") to "is for loc ops only",
                ("loc = \"fountain\"\nuse = [\"spade\"]" to "3") to "needs an op",
            )
            .forEach { (case, want) -> bad(case.first, case.second).let { assertTrue(want in it) { "$case: $it" } } }
    }

    private fun v5Spec(whenAll: String, then: String): String =
        """
        schema_version = 5
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        [[talk]]
        npcs = ["wizard_mizgog_quest"]
        [[talk.rules]]
        when = $whenAll
        then = $then
        section = "Talking to Mizgog"
        [[hand_ins]]
        key = "beads"
        per_talk = 1
        last = "Thanks for all of them"
        another = "Bring me the rest"
        then = ["set_state:2"]
        items = [{ obj = "red_bead", mark = "imp:0" }, { obj = "black_bead", mark = "imp:1", section = "A black bead" }]
        [[external]]
        loc = "fountain"
        owner = "XHooks"
        op = "Search"
        """.trimIndent()

    private fun v4Spec(interact: String): String =
        """
        schema_version = 4
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        [requirements]
        combat = 85
        [[interact]]
        $interact
        [[interact.rules]]
        when = ["not_started"]
        start = true
        then = ["mes:Authored test line."]
        """.trimIndent()

    /** A hook rewrite stands for a transcript placeholder: one whose token is in no line (a typo) fails the bind. */
    @Test
    fun `a rewrite binds when its token is in a line and is refused when it is in none`() {
        val dialogue = QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii")
        assertEquals(null, rewriteMisuse(dialogue, QuestSpecHooks()))
        val good = QuestSpecHooks().apply {
            rewrite("[Fremennik name]") { "Hero" }
            rewrite("[Lathas/Thoros]") { "Lathas" }
        }
        assertEquals(null, rewriteMisuse(dialogue, good))
        val typo = QuestSpecHooks().apply { rewrite("[Fremenik name]") { "Hero" } }
        assertEquals("rewrite '[Fremenik name]' is in no line", rewriteMisuse(dialogue, typo))
    }

    /** `[talk.speakers]` (opt-in): one talk's own chatheads, read as a table of names; anything else is refused. */
    @Test
    fun `a talk's own speakers load as a table and anything else is refused`() {
        fun spec(speakers: String) =
            """
            schema_version = 2
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 2
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "imp_catcher"
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            $speakers
            [[talk.rules]]
            when = ["state=0"]
            authored = { mood = "neutral", text = "Hello." }
            """.trimIndent()
        val plain = QuestSpecs.parseText("x", spec(""))
        assertEquals(emptyMap<String, String>(), plain.talks.single().speakers)
        val own = QuestSpecs.parseText("x", spec("speakers = { \"Wizard Mizgog\" = \"wizard_mizgog\" }"))
        assertEquals(mapOf("Wizard Mizgog" to "wizard_mizgog"), own.talks.single().speakers)
        val notTable = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec("speakers = \"wizard_mizgog\"")) }
        assertTrue("must be a table" in notTable.message.orEmpty()) { notTable.message.orEmpty() }
        val notNpc = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec("speakers = { \"Wizard Mizgog\" = 3 }")) }
        assertTrue("must name an npc" in notNpc.message.orEmpty()) { notNpc.message.orEmpty() }
    }

    /**
     * `[interact.speakers]` loads as a talk's own does; the bind refuses a speaker in any of the three tables that names
     * an npc no type has, or that says no line of the quest's dialogue.
     */
    @Test
    fun `interact speakers load, and the bind refuses an unknown npc or a speaker who says nothing`() {
        fun spec(quest: String = "", talk: String = "", interact: String = "") =
            QuestSpecs.parseText(
                "x",
                """
                schema_version = 5
                [quest]
                key = "x"
                name = "X"
                wiki_page = "X"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "dragon_slayer_ii"
                $quest
                [[talk]]
                npcs = ["king_roald"]
                $talk
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to King Roald"
                [[interact]]
                loc = "ds2_varrock_door"
                op = "Open"
                $interact
                [[interact.rules]]
                when = ["state=0"]
                section = "Meeting Between Leaders"
                """.trimIndent(),
            )
        val dialogue = QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii")
        val npcs = setOf("ds2_meeting_king_roald", "ds2_meeting_jardric")
        fun misuse(s: QuestSpec) = speakersMisuse(s, dialogue) { it in npcs }

        val good = spec(interact = "speakers = { \"King Roald\" = \"ds2_meeting_king_roald\", \"Jardric\" = \"ds2_meeting_jardric\" }")
        assertEquals(mapOf("King Roald" to "ds2_meeting_king_roald", "Jardric" to "ds2_meeting_jardric"), good.interacts.single().speakers)
        assertEquals(emptyMap<String, String>(), good.talks.single().speakers)
        assertEquals(null, misuse(good))
        val notTable = assertThrows<QuestSpecException> { spec(interact = "speakers = \"ds2_meeting_king_roald\"") }
        assertTrue("must be a table" in notTable.message.orEmpty()) { notTable.message.orEmpty() }

        // An npc no type has, in each table.
        assertEquals(
            "[interact.speakers] 'King Roald': no npc 'ds2_meeting_roald'",
            misuse(spec(interact = "speakers = { \"King Roald\" = \"ds2_meeting_roald\" }")),
        )
        assertEquals(
            "[talk.speakers] 'King Roald': no npc 'ds2_meeting_roald'",
            misuse(spec(talk = "speakers = { \"King Roald\" = \"ds2_meeting_roald\" }")),
        )
        assertEquals(
            "[speakers] 'King Roald': no npc 'ds2_meeting_roald'",
            misuse(spec(quest = "[speakers]\n\"King Roald\" = \"ds2_meeting_roald\"")),
        )
        // A speaker who says no line (a typo): the chathead would never show.
        assertEquals(
            "[speakers] 'King Rold' says no line in dragon_slayer_ii.dialogue",
            misuse(spec(interact = "speakers = { \"King Rold\" = \"ds2_meeting_king_roald\" }")),
        )
        assertEquals(
            "[speakers] 'King Rold' says no line in dragon_slayer_ii.dialogue",
            misuse(spec(talk = "speakers = { \"King Rold\" = \"ds2_meeting_king_roald\" }")),
        )
    }

    private fun specsDir(): File =
        listOf(File("specs"), File("content/quests/specs")).firstOrNull { it.isDirectory } ?: File("specs")

    private fun dialogueFile(name: String): File? {
        val root =
            listOf(File("src/main/resources"), File("content/quests/src/main/resources")).firstOrNull { it.isDirectory }
                ?: return null
        return root.walkTopDown().firstOrNull { it.isFile && it.name == "$name.dialogue" }
    }
}
