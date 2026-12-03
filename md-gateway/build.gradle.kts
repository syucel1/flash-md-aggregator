description = "GUI gateway: WebSocket + static file server for the browser trader view, on top of md.aggregated."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}

// The trader view (ui/, TypeScript) is served from the classpath under ui/. A built ui/dist
// replaces the placeholder page; `-PwithUi` builds it first (needs node + npm on the PATH).
val uiDir = rootProject.layout.projectDirectory.dir("ui")
val npm = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"

val installUi by tasks.registering(Exec::class) {
    description = "npm ci for the trader view"
    workingDir = uiDir.asFile
    commandLine(npm, "ci", "--no-audit", "--no-fund")
    inputs.file(uiDir.file("package-lock.json"))
    outputs.dir(uiDir.dir("node_modules"))
}

val buildUi by tasks.registering(Exec::class) {
    description = "Type checks, tests and builds the trader view into ui/dist"
    dependsOn(installUi)
    workingDir = uiDir.asFile
    commandLine(npm, "run", "build")
    inputs.dir(uiDir.dir("src"))
    inputs.dir(uiDir.dir("public"))
    outputs.dir(uiDir.dir("dist"))
}

tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    from(uiDir.dir("dist")) {
        into("ui")
    }
    if (providers.gradleProperty("withUi").isPresent) {
        dependsOn(buildUi)
    }
}
