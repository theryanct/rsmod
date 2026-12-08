plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.content.quests)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.content.interfaces.collectionLog)
}
