plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    // Call follower (CallFollowerTest): the equipment tab button, a quest companion, a thrall.
    integrationImplementation(libs.guice)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.content.interfaces.equipment)
    integrationImplementation(projects.content.other.companions)
    integrationImplementation(projects.content.quests)
    integrationImplementation(projects.content.skills.magic.utility)
}
