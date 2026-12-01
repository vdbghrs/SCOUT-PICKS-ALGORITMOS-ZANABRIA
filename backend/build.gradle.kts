import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    application
}

group = "com.scoutpicks"
version = "1.0.0"

val ktor = "3.6.2"

repositories {
    mavenCentral()
}

dependencies {
    // Servidor (nuestra API)
    implementation("io.ktor:ktor-server-core:$ktor")
    implementation("io.ktor:ktor-server-netty:$ktor")
    implementation("io.ktor:ktor-server-content-negotiation:$ktor")
    implementation("io.ktor:ktor-server-cors:$ktor")
    implementation("io.ktor:ktor-server-websockets:$ktor")
    implementation("io.ktor:ktor-server-call-logging:$ktor")
    implementation("io.ktor:ktor-server-status-pages:$ktor")
    implementation("io.ktor:ktor-server-compression:$ktor") // respuestas gzip -> menos datos al celular
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktor")

    // Cliente HTTP (para consultar ESPN, OpenLigaDB, ...)
    implementation("io.ktor:ktor-client-core:$ktor")
    implementation("io.ktor:ktor-client-cio:$ktor")
    implementation("io.ktor:ktor-client-content-negotiation:$ktor")
    implementation("io.ktor:ktor-client-encoding:$ktor") // pedir gzip a ESPN: 936 KB -> 57 KB

    implementation("ch.qos.logback:logback-classic:1.5.18")

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host:$ktor")
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
}

application {
    mainClass.set("com.scoutpicks.ApplicationKt")
}

tasks.test {
    useJUnitPlatform()
}
