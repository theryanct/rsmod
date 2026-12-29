plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.objPlugin)
    implementation(projects.content.quests)
    // WildernessLevel: the one Wilderness check every teleport shares.
    implementation(projects.content.other.teleportJewellery)
    // Probita's Pet Insurance list (ArdougneEasyScript).
    implementation(projects.content.other.pets)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    // The ring's alchemy asks the spells' AlchemyHooks.
    implementation(projects.content.skills.magic.utility)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.content.quests)
}
