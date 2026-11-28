plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.kotlin.multiplatform.library") version "9.5.3" apply false
    id("com.android.lint") version "9.5.3" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.compose") version "1.12.2" apply false
    id("com.diffplug.spotless") version "8.12.0"
    id("dev.detekt") version "2.0.0-alpha.6" apply false
}

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**")
        ktlint("1.8.0")
    }
    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**")
        ktlint("1.8.0")
    }
    java {
        target("**/*.java")
        targetExclude("**/build/**", "gradle/wrapper/**")
        googleJavaFormat("1.28.0")
    }
}
