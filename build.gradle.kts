
plugins {
    java
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "de.vnm"
version = "0.0.1"
description = "Prices, price history and trade opportunities of SpaceTraders markets"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

springBoot {
    mainClass.set("de.vnm.market.MarketServiceApplication")
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    // The plain driver, no Spring Data: the address is an SRV host, not a connection string (MongoSettings).
    implementation("org.mongodb:mongodb-driver-sync")
    // 2.8 is the line built for Spring Boot 3.5.
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.17")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.testcontainers:testcontainers")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// openapi.json is written by a tagged test class (OpenApiSpecWriter), never by the suite.
tasks.test {
    useJUnitPlatform {
        excludeTags("openapi")
    }
}

// Regenerates openapi.json in the repository root from the whole application context,
// through MockMvc, with a store address nothing answers on: no container, no external network. CI runs it and fails on any diff, so commit the result with the change behind it.
tasks.register<Test>("openapi") {
    description = "Regenerates openapi.json from the application context."
    group = "documentation"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("openapi")
    }
    systemProperty("openapi.output", layout.projectDirectory.file("openapi.json").asFile.absolutePath)
    // Always runs: the file is the product, and a hand-edited or deleted one must be rewritten.
    outputs.upToDateWhen { false }
}

// Only the executable jar is ever deployed; leaving the plain library jar enabled means
// build/libs holds two jars, and the Dockerfile's `COPY build/libs/*.jar app.jar` breaks
// the moment anything runs `build` instead of `bootJar`.
tasks.named<Jar>("jar") {
    enabled = false
}
