plugins {
    application
}

description = "Venue simulator (FIX 4.4 acceptor generating synthetic books) and its adapter."

dependencies {
    implementation(project(":md-adapter-fix-common"))
    implementation(project(":md-transport-chronicle"))
    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}

application {
    mainClass.set("com.turing.md.sim.SimVenueMain")
    @Suppress("UNCHECKED_CAST")
    applicationDefaultJvmArgs = rootProject.extra["chronicleJvmArgs"] as List<String>
}
