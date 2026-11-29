plugins {
    id("base-conventions")
}

kotlin {
    explicitApi()
}

dependencies {
    implementation(libs.guice)
    api(projects.engine.events)
    implementation(projects.engine.game)
}
