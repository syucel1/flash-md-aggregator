description = "QuickFIX/J glue shared by FIX venue adapters (session handling, MD requests, book decoding)."

dependencies {
    api(project(":md-adapter-api"))
    api(libs.quickfixj.core)
    api(libs.quickfixj.fix44)
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}
