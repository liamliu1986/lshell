import java.util.Properties
import org.gradle.api.tasks.Sync

plugins {
    id("com.android.application")
}

val lshellVersion = "0.5.0"
// Optional overrides used when producing a test build (e.g. an older versionName to verify the updater).
val effectiveVersion = (project.findProperty("lshellVersionOverride") as String?) ?: lshellVersion
val effectiveVersionCode = (project.findProperty("lshellVersionCodeOverride") as String?)?.toInt() ?: 25
val keystorePath = System.getenv("LSHELL_KEYSTORE")

// Android counterpart of the desktop application. Shared core sources (models,
// DTOs, crypto/store, connections/providers, AI clients & service, shell command
// capture) are synced from the desktop module so both apps stay in sync.
val sharedJavaDir = layout.projectDirectory.dir("../../src/main/java")
val generatedSharedDir = layout.buildDirectory.dir("generated/shared-java")
val syncSharedSources = tasks.register<Sync>("syncSharedSources") {
    from(sharedJavaDir) {
        include(
            "com/lshell/audit/**",
            "com/lshell/common/**",
            "com/lshell/config/**",
            "com/lshell/dto/**",
            "com/lshell/model/**",
            "com/lshell/security/**",
            "com/lshell/store/**",
            "com/lshell/service/**",
            "com/lshell/update/UpdateSupport.java",
            "com/lshell/monitor/**",
            "com/lshell/ssh/KnownHostsRepository.java",
            "com/lshell/ssh/SshAlgorithmCompatibility.java",
            "com/lshell/ssh/ShellCommandCapture.java",
            "com/lshell/ai/AiClientRegistry.java",
            "com/lshell/ai/AiPrompts.java",
            "com/lshell/ai/AiProviderClient.java",
            "com/lshell/ai/AnthropicClient.java",
            "com/lshell/ai/AiService.java",
            "com/lshell/ai/CompletionPostProcessor.java",
            "com/lshell/ai/OpenAiCompatibleClient.java"
        )
    }
    into(generatedSharedDir)
}

android {
    namespace = "com.lshell.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lshell.android"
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
                storePassword = System.getenv("LSHELL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LSHELL_KEY_ALIAS") ?: "lshell"
                keyPassword = System.getenv("LSHELL_KEY_PASSWORD") ?: System.getenv("LSHELL_KEYSTORE_PASSWORD")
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
