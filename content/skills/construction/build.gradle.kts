plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    implementation(projects.content.other.pets)
    implementation(projects.content.quests)
}
