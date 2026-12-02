description = "360T (multi-bank platform) market data adapter: per LP full amount ladders over FIX 4.4."

dependencies {
    api(project(":md-adapter-fix-common"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}
