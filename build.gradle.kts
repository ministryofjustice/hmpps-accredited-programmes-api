@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  // Bumped from 11.1.2 to 11.1.5 to pick up patched Tomcat 11.0.30 (floats transitively, fixing
  // the December 2026 Apache Tomcat security batch) and patched Jackson 2.21.10/3.1.10
  // (CVE-2026-142546). NOTE: 11.1.6 is available but upgrades Kotlin to 2.5.0, which the CodeQL
  // Java/Kotlin extractor currently rejects ("Kotlin version 2.5.0 is too recent"), breaking our
  // CodeQL workflow - stay on 11.1.5 until CodeQL supports it, and use the spring-framework.version
  // override below to pick up the Spring fix in the meantime.
  id("uk.gov.justice.hmpps.gradle-spring-boot") version "11.1.5"
  `jvm-test-suite`
  kotlin("plugin.spring") version "2.4.21"
  kotlin("plugin.jpa") version "2.4.21"
}

configurations {
  testImplementation { exclude(group = "org.junit.vintage") }

  all {
    resolutionStrategy {
      // APG-2773: swagger-ui 5.34.0 (pulled in transitively via springdoc) bundles a
      // vulnerable dompurify (<3.4.17, multiple CVEs). 5.34.1 bundles dompurify ^3.4.17.
      force("org.webjars:swagger-ui:5.36.0")

      // CVE-2026-135460 / CVE-2026-135461: software.amazon.awssdk:apache5-client (pulled in
      // transitively via hmpps-sqs-spring-boot-starter) resolves httpclient5 to 5.6.5, which
      // falls within the vulnerable range [5.6-alpha1, 5.6.6). A plain force() here is
      // overridden by Spring's BOM-driven rule-based resolution, so use eachDependency instead.
      eachDependency {
        if (requested.group == "org.apache.httpcomponents.client5" && requested.name == "httpclient5") {
          useVersion("5.6.6")
          because("CVE-2026-135460 / CVE-2026-135461: patch improper certificate validation in SpkiPinningClientTlsStrategy")
        }
      }
    }
  }
}

// CVE-2026-147430
ext["netty.version"] = "4.2.22.Final"
// Spring Boot 4.1.1 (managed by the plugin above) only brings Spring Framework 7.1.0, which is
// still vulnerable. Override to the patched version until the plugin manages Spring Boot 4.2.1+.
// CVE-2026-59451 / CVE-2026-59495 / CVE-2026-59496
ext["spring-framework.version"] = "7.1.1"

dependencies {
  val kotestVersion = "6.3.0"
  val springdocVersion = "3.3.0"
  val sentryVersion = "8.69.0"
  val springSecurityVersion = "7.2.1"
  val flywayVersion = "13.15.0"

  runtimeOnly("org.postgresql:postgresql:42.7.15")
  implementation("org.flywaydb:flyway-core:$flywayVersion")
  implementation("uk.gov.justice.service.hmpps:hmpps-kotlin-spring-boot-starter:3.1.0")
  implementation("uk.gov.justice.service.hmpps:hmpps-sqs-spring-boot-starter:7.7.0")

  implementation("org.springframework.boot:spring-boot-starter-webflux")
  implementation("org.springframework.boot:spring-boot-starter-security")
  implementation("org.springframework.boot:spring-boot-starter-web")
  implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
  implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
  implementation("org.springframework.boot:spring-boot-starter-data-jpa")
  implementation("org.springframework.boot:spring-boot-starter-flyway")
  implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-csv")
  implementation("com.google.guava:guava:33.7.2-jre")

  implementation("io.sentry:sentry-spring-boot-4:$sentryVersion")
  implementation("io.sentry:sentry-logback:$sentryVersion")

  implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVersion")

  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
  // Plugin 11.1.5 (above) only manages Tomcat 11.0.27, which is still vulnerable. Override to the
  // patched version until the plugin manages Tomcat 11.0.30+.
  // Fixes the December 2026 Apache Tomcat security batch, including CVE-2026-95517,
  // CVE-2026-133325, CVE-2026-135902 (Critical) and several High severity CVEs.
  implementation("org.apache.tomcat.embed:tomcat-embed-core:11.0.30")
  implementation("org.apache.tomcat.embed:tomcat-embed-websocket:11.0.30")

  testImplementation("io.kotest:kotest-assertions-core:$kotestVersion")
  testImplementation("com.ninja-squad:springmockk:5.0.1")
  testImplementation("au.com.dius.pact.provider:junit5spring:4.7.7")
  testImplementation("org.springframework.security:spring-security-test:$springSecurityVersion")
  testImplementation("org.wiremock:wiremock-standalone:3.13.3")
  testImplementation("org.springframework.boot:spring-boot-starter-test")
  testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
  testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")
  testImplementation("org.awaitility:awaitility-kotlin")

  testImplementation("org.testcontainers:testcontainers:2.0.5")
  testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
  testImplementation("org.testcontainers:testcontainers-localstack:2.0.5")
  testImplementation("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
  testImplementation("org.jetbrains.kotlin:kotlin-test")
  testImplementation("uk.gov.justice.service.hmpps:hmpps-subject-access-request-test-support:2.12.2")
  testImplementation("uk.gov.justice.service.hmpps:hmpps-kotlin-spring-boot-starter-test:3.1.0")

  runtimeOnly("org.flywaydb:flyway-database-postgresql:$flywayVersion")
}

java {
  toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

kotlin {
  kotlinDaemonJvmArgs = listOf("-Xmx2g")
  jvmToolchain(25)
}

testing {
  suites {
    val test by getting(JvmTestSuite::class) {
      useJUnitJupiter()

      targets {
        all {
          testTask.configure {
            // Uncomment this next line if you need to debug tests in CI
            // testLogging.showStandardStreams = true
            maxParallelForks = 1
            environment["pact_do_not_track"] = "true"
            val pactProviderTag = System.getenv("PACT_PROVIDER_TAG")
            val pactProviderVersion = System.getenv("PACT_PROVIDER_VERSION")

            if (pactProviderTag != null && pactProviderVersion != null) {
              environment["pact.provider.tag"] = pactProviderTag
              environment["pact.provider.version"] = pactProviderVersion
              environment["pact.verifier.publishResults"] =
                System.getenv("PACT_PUBLISH_RESULTS") ?: "false"
            }
          }
        }
      }
    }
  }
}

tasks {
  withType<KotlinCompile> {
    compilerOptions {
      jvmTarget.set(JvmTarget.JVM_25)
    }

    kotlin.sourceSets["main"].kotlin.srcDir(layout.buildDirectory.dir("generated/src/main/kotlin"))
    kotlin.sourceSets["main"].kotlin.srcDir(layout.buildDirectory.dir("generated/src/main/resources"))
  }

  register("bootRunLocal") {
    group = "application"
    description = "Runs this project as a Spring Boot application with the local profile"
    doFirst {
      bootRun.configure {
        systemProperty("spring.profiles.active", "local,dev,seed")
      }
    }
    finalizedBy("bootRun")
  }
}

ktlint {
  filter {
    val openApiGeneratedSrcPath = layout.buildDirectory.dir("generated").get().asFile.path
    exclude { it.file.startsWith(openApiGeneratedSrcPath) }
  }
}

allOpen {
  annotations(
    "jakarta.persistence.Entity",
    "jakarta.persistence.MappedSuperclass",
    "jakarta.persistence.Embeddable",
  )
}
