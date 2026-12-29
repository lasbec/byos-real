plugins {
    kotlin("multiplatform") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
}

repositories { mavenCentral() }

kotlin {
    jvmToolchain(17)
    jvm()
    sourceSets {
        commonMain.dependencies {
            implementation("io.ktor:ktor-client-core:3.3.3")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("io.ktor:ktor-client-mock:3.3.3")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
        jvmTest.dependencies {
            implementation("io.ktor:ktor-client-okhttp:3.3.3")
        }
    }
}

tasks.named<Test>("jvmTest") {
    if (System.getenv("BYOS_TEST_SERVER") == null) {
        exclude("**/*IntegrationTest*")
    } else {
        outputs.upToDateWhen { false }
        systemProperty("javax.net.ssl.trustStore", System.getenv("BYOS_TEST_TRUSTSTORE"))
        systemProperty("javax.net.ssl.trustStorePassword", "changeit")
    }
}
