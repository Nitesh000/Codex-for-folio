plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.bcv)
    alias(libs.plugins.spotless)
}

apiValidation {
    // Only the library modules have a public API to guard.
    ignoredProjects += listOf("codex-cli")
}

spotless {
    kotlin {
        target("**/src/**/*.kt")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(mapOf("max_line_length" to 140))
    }
    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
}

allprojects {
    group = "io.github.nitesh000.codex"
    version = providers.gradleProperty("codexVersion").getOrElse("0.1.0-SNAPSHOT")
}

subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/Nitesh000/Codex-for-folio")
                    credentials {
                        username = System.getenv("GITHUB_ACTOR")
                        password = System.getenv("GITHUB_TOKEN")
                    }
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    description.set("Codex: a spoiler-free knowledge engine for novels")
                    url.set("https://github.com/Nitesh000/Codex-for-folio")
                    licenses {
                        license {
                            name.set("Apache-2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0")
                        }
                    }
                    scm { url.set("https://github.com/Nitesh000/Codex-for-folio") }
                }
            }
        }
    }
}
