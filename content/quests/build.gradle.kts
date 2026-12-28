plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.fastutil)
    implementation(libs.rsprot.api)
    implementation(projects.api.pluginCommons)
    // Quest specs (content/quests/specs/*.toml, QUEST_SCHEMA.md) are parsed with Jackson TOML.
    implementation(projects.api.parsers.toml)
    // Recipe for Disaster's finale: bosses that pick melee, ranged or magic (NpcAttackChoosers).
    implementation(projects.api.combat.combatScripts)
    // The Gelatinnoth Mother rolls a ranged and a magic hit in one attack (AccuracyFormulae).
    implementation(projects.api.combat.combatFormulas)
    // Quest bosses fight by a boss spec (QuestBossFight).
    implementation(projects.content.bosses)
    implementation(projects.api.registry)
    implementation(projects.api.scriptAdvanced)
    implementation(projects.api.spells)
    implementation(projects.content.interfaces.bank)
    implementation(projects.content.other.skillcapes)
    implementation(projects.content.generic.genericFood)
    implementation(projects.content.generic.genericPoison)
    implementation(projects.content.skills.cooking)
    implementation(projects.content.other.pets)
    // Ellen's combat training (Myths' Guild): the xp lamps' skill picker (XpRewardPicker).
    implementation(projects.content.other.xpLamps)
    implementation(projects.content.skills.fletching)
    implementation(projects.content.skills.crafting)
    implementation(projects.content.skills.farming)
    implementation(projects.content.skills.fishing)
    implementation(projects.content.skills.hunter)
    implementation(projects.content.skills.magic.utility)
    implementation(projects.content.skills.mining)
    implementation(projects.content.skills.runecraft)
    implementation(projects.content.skills.sailing)
    implementation(projects.content.skills.thieving)
    implementation(projects.content.travel.fairyRings)
    implementation(projects.content.travel.ships)
    // Quest unlocks of jewellery destinations (JewelleryGates: Bone Voyage's Fossil Island).
    implementation(projects.content.other.teleportJewellery)
    // Quest gates of the gated loc transports (TransportQuestGatesScript -> TransportQuests).
    implementation(projects.content.generic.genericLocs)
    // Quest playthrough runner (src/integration/.../playthrough).
    integrationImplementation(libs.fastutil)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.death)
    integrationImplementation(projects.content.other.teleportJewellery)
    integrationImplementation(projects.content.other.xpLamps)
    integrationImplementation(projects.content.other.achievementDiaries)
    // Lumbridge & Draynor diary: Hans + Mikasi (LumbridgeDiaryEasyTest).
    integrationImplementation(projects.content.areas.city.lumbridge)
    integrationImplementation(projects.content.generic.genericLocs)
    integrationImplementation(projects.content.areas.misc.brimhavenDungeon)
    // Varrock diary: the Lumber Yard's dying tree (VarrockDiaryEasyTest).
    integrationImplementation(projects.content.skills.woodcutting)
    // Falador Easy blurite limbs at Doric's anvil (FaladorDiaryEasyTest).
    integrationImplementation(projects.content.skills.smithing)
    // The Sawmill operator across his hut counter: Buy-plank (construction) and Trade (shops).
    integrationImplementation(projects.content.generic.genericShops)
    integrationImplementation(projects.content.skills.construction)
    integrationImplementation(projects.content.other.levelup)
    integrationImplementation(projects.content.areas.misc.worldSpawns)
    // Quest list "Show on map" opens the world map (QuestShowOnMapTest).
    integrationImplementation(projects.content.interfaces.gameframe)
    integrationImplementation(projects.content.interfaces.grandExchange)
    // Falador Easy duck kill through the Ducks death queue (FaladorDiaryEasyTest).
    integrationImplementation(projects.content.generic.genericNpcs)
    // Barbarian Training: bow lighting and the pyre bone bonus run through the real skill scripts.
    integrationImplementation(projects.content.skills.firemaking)
    integrationImplementation(projects.content.skills.prayer)
    // Playthrough pray(...): PrayerRepository (combat = true installs PrayerModule).
    integrationImplementation(projects.content.interfaces.prayerTab)
    // The Depths of Despair: the Crabclaw Caves obstacles are agility.tsv shortcut rows.
    integrationImplementation(projects.content.skills.agility)
    // FaladorDiaryHardTest: the Rogues' Den lobby wall safe.
    integrationImplementation(projects.content.minigames.roguesDen)
    integrationImplementation(projects.content.minigames.teamRewards)
    // Fairytale II: the magic essence is made through the real herblore scripts.
    integrationImplementation(projects.content.skills.herblore)
    // Remote Slayer: the gem, the masters and the rewards through the real scripts.
    integrationImplementation(projects.content.skills.slayer)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.objPlugin)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.engine.module)
    integrationImplementation(projects.server.shared)
    // Strict playthrough mode: the gameplay-problems listener is a logback appender.
    integrationImplementation(libs.logback.classic)
    // Strict mode's planner uses the charter ships (TransportGraph).
    integrationImplementation(projects.content.travel.charter)
    integrationImplementation(projects.content.travel.desert)
    integrationImplementation(projects.content.travel.gliders)
    // Strict mode loads every live PluginScript (StrictScripts: the server's ClassGraph scan;
    // server:shared already puts every content/api plugin module on this classpath).
    integrationImplementation(libs.classgraph)
}

// Strict quest report (StrictQuestReportTest): `-Pstrict=true` turns it on (or env STRICT_QUESTS=1).
tasks.withType<Test>().configureEach {
    providers.gradleProperty("strict").orNull?.let { systemProperty("strict", it) }
}

// Unit tests: CI logs name each test that ran, and a failure's message (the area and the wrong value).
tasks.named<Test>("test") {
    testLogging {
        events(
            org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED,
            org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED,
        )
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// RfdProgressTest reads Quest Helper's steps: a regenerated table must rerun it.
tasks.named<Test>("test") { inputs.file(rootProject.file("tools/quest-check/qh_steps.tsv")) }

// Report files the integration tests write themselves (QuestJournalCoverageTest, SharedNpcTalkTest).
// Declared as outputs so a build-cache hit restores them with the JUnit XML: on 2026-12-01..06 every
// scheduled nightly-ci restored `:content:quests:integration` FROM-CACHE without them and the report
// job failed "missing report input". Missing files (a shard that does not run that class) are fine.
tasks.named<Test>("integration") {
    // The strict tests load every live script per test world: 2 GB left the garbage collector no room
    // (StrictWarmUpRelogTest 426 s there, 37 s with room, 2026-12-19) and part 5 near its time limit.
    maxHeapSize = "4g"
    // A fresh test process every 30 classes: a shard's quest classes left 3.6-3.9 GB of the 4 GB in use after
    // a collection on a green run, and one more boss class ran out of heap (part 5, 392 tests, 2026-12-26).
    // Each process starts with an empty heap. Not with a --tests pattern that starts with "*" (focused rounds,
    // '*Name*'): such a pattern can match a method of any class, so Gradle counts every one of the ~505 scanned
    // classes toward forkEvery. A 34-class focused round started 17 processes at ~22 s each (2026-12-26).
    // A part's whole class names are filtered before counting; its excludes ('*' part) are not, so Gradle counts
    // every scanned class (~870) and the '*' part started ~29 processes for 106 classes (release run, 2026-12-26).
    // tools/ci/integ_shard.sh sets INTEG_FORK_EVERY per part: 100 for the '*' part, 15 for a named part; base.yml sets
    // 10 for the affected run (all its quest classes in one job) and 30 for its exclude run. Any other run (no value, or not 1-9999) gets 15: at 30 the
    // affected run of release r54 ran out of heap in Ds2VoyagePlaythroughTest and lost 7 classes' results (2026-12-27),
    // and a full-run part at 20 already used 3846 of 4096 MB after a collection.
    val args = gradle.startParameter.taskRequests.flatMap { it.args }
    val wildcardTests =
        args.withIndex().any { (i, a) ->
            (a == "--tests" && args.getOrNull(i + 1)?.startsWith("*") == true) || a.startsWith("--tests=*")
        }
    val forkEnv = System.getenv("INTEG_FORK_EVERY").orEmpty()
    val fork = if (Regex("[1-9][0-9]{0,3}").matches(forkEnv)) forkEnv.toInt() else 15
    if (!wildcardTests) forkEvery = fork.toLong()
    outputs.file(rootProject.file(".data/integ/journal-coverage.tsv")).optional()
    outputs.file(rootProject.file(".data/integ/shared-npc-menu.tsv")).optional()
}

// The bug-hunting bot (tools/bot/bot.sh, BotServerTest): a self-contained classpath + the JUnit
// console launcher under build/bot, uploaded by bot-dist.yml so the laptop never runs gradle for it.
// Code only: never .data (the bot reads its own copy of the cache).
val botLauncher by configurations.creating
dependencies { botLauncher("org.junit.platform:junit-platform-console-standalone:1.13.2") }
tasks.register("botDist") {
    dependsOn("integrationClasses")
    val classpath = sourceSets["integration"].runtimeClasspath
    val launcher = files(botLauncher)
    val out = layout.buildDirectory.dir("bot")
    doLast {
        val dir = out.get().asFile
        dir.deleteRecursively()
        val lib = dir.resolve("lib").apply { mkdirs() }
        val entries = ArrayList<String>()
        classpath.files.forEachIndexed { i, f ->
            when {
                f.isFile -> {
                    val name = "${i}_${f.name}"
                    f.copyTo(lib.resolve(name), overwrite = true)
                    entries += "lib/$name"
                }
                f.isDirectory -> {
                    f.copyRecursively(dir.resolve("dirs/$i"), overwrite = true)
                    entries += "dirs/$i"
                }
            }
        }
        launcher.singleFile.copyTo(dir.resolve("junit-console.jar"), overwrite = true)
        dir.resolve("classpath.txt").writeText(entries.joinToString("\n") + "\n")
    }
}

// The quest specs live beside the module (content/quests/specs) and ship as resources.
tasks.named<ProcessResources>("processResources") {
    from("specs") {
        include("*.toml")
        into("org/rsmod/content/quests/specs")
    }
}
