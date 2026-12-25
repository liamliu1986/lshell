import java.util.Properties
import org.gradle.api.tasks.Sync

plugins {
    id("com.android.application")
}

val sctermVersion = "0.6.1"
// Optional overrides used when producing a test build (e.g. an older versionName to verify the updater).
val effectiveVersion = (project.findProperty("sctermVersionOverride") as String?) ?: sctermVersion
val effectiveVersionCode = (project.findProperty("sctermVersionCodeOverride") as String?)?.toInt() ?: 27
val keystorePath = System.getenv("SCTERM_KEYSTORE")

// Android counterpart of the desktop application. Shared core sources (models,
// DTOs, crypto/store, connections/providers, AI clients & service, shell command
// capture) are synced from the desktop module so both apps stay in sync.
val sharedJavaDir = layout.projectDirectory.dir("../../src/main/java")
val generatedSharedDir = layout.buildDirectory.dir("generated/shared-java")
val syncSharedSources = tasks.register<Sync>("syncSharedSources") {
    from(sharedJavaDir) {
        include(
            "com/scterm/audit/**",
            "com/scterm/common/**",
            "com/scterm/config/**",
            "com/scterm/dto/**",
            "com/scterm/model/**",
            "com/scterm/security/**",
            "com/scterm/store/**",
            "com/scterm/service/**",
            "com/scterm/transfer/**",
            "com/scterm/terminal/PromptDialects.java",
            "com/scterm/update/UpdateSupport.java",
            "com/scterm/monitor/**",
            "com/scterm/ssh/KnownHostsRepository.java",
            "com/scterm/ssh/SshAlgorithmCompatibility.java",
            "com/scterm/ssh/ShellCommandCapture.java",
            "com/scterm/ai/AiClientRegistry.java",
            "com/scterm/ai/AiPrompts.java",
            "com/scterm/ai/AiProviderClient.java",
            "com/scterm/ai/AnthropicClient.java",
            "com/scterm/ai/AiService.java",
            "com/scterm/ai/CompletionPostProcessor.java",
            "com/scterm/ai/OpenAiCompatibleClient.java"
        )
    }
    into(generatedSharedDir)
}

android {
    namespace = "com.scterm.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.scterm.android"
        minSdk = 26
        targetSdk = 35
        versionCode = effectiveVersionCode
        versionName = effectiveVersion
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SCTERM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SCTERM_KEY_ALIAS") ?: "scterm"
                keyPassword = System.getenv("SCTERM_KEY_PASSWORD") ?: System.getenv("SCTERM_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (!keystorePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDir(generatedSharedDir)
            assets.srcDir("src/main/assets")
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                "META-INF/versions/**"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

tasks.withType<JavaCompile>().configureEach {
    dependsOn(syncSharedSources)
}
tasks.named("preBuild") {
    dependsOn(syncSharedSources)
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("com.github.mwiede:jsch:2.28.9")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.1")
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("org.slf4j:slf4j-simple:2.0.20")
}
