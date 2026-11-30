plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    implementation(projects.api.registry)
    implementation(projects.content.quests)
}
