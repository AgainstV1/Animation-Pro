import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.animationpro"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()

    defaultConfig {
        applicationId = "com.animationpro"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()

        val ciRunNumber = (project.findProperty("versionCode") as String?)?.toIntOrNull()
        val releaseTag = (project.findProperty("releaseTag") as String?)?.trim().orEmpty()
        versionCode = ciRunNumber ?: 1
        versionName = releaseTag.removePrefix("v").ifBlank { "0.2.0" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    applicationVariants.all {
        val variantName = name
        outputs.all {
            val out = this as? BaseVariantOutputImpl
            out?.outputFileName = if (variantName == "debug") "AnimationPro.apk" else "AnimationPro-$variantName.apk"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
