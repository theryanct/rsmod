plugins {
    id("base-conventions")
}

dependencies {
    implementation(projects.api.combat.combatManager)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.weapons)
    // PoweredStaffWeapons: a "(full)" trident's charges packed into the obj vars.
    implementation(projects.engine.utilsBits)
}
