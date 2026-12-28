plugins {
    alias(libs.plugins.kotlin)
    alias(libs.plugins.serialization)
    application
}

repositories { mavenCentral() }

dependencies {
    implementation(libs.ktor.netty)
    implementation(libs.ktor.html)
    implementation(libs.ktor.auth)
    implementation(libs.ktor.sessions)
    implementation(libs.ktor.csrf)
    implementation(libs.ktor.headers)
    implementation(libs.ktor.forwarded)
    implementation(libs.ktor.status)
    implementation(libs.coroutines)
    implementation(libs.json)
    implementation(libs.sqlite)
    implementation(libs.logback)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.test)
}

kotlin { jvmToolchain(25) }

application {
    mainClass = "desk.MainKt"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
