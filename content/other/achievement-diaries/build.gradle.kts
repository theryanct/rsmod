plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.objPlugin)
    implementation(projects.content.quests)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.content.quests)
}
