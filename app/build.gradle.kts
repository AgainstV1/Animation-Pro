import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.animationpro"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.animationpro"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()

        val releaseTag = (project.findProperty("releaseTag") as String?)?.trim().orEmpty()
        val ciRunNumber = (project.findProperty("versionCode") as String?)?.toIntOrNull()
        val baseVersionName = "0.1.0"
        versionCode = ciRunNumber ?: 1
        versionName = releaseTag.removePrefix("v").ifBlank { baseVersionName }
        buildConfigField(
            "String",
            "VERSION_DISPLAY",
            "\"${releaseTag.ifBlank { if (ciRunNumber != null) "v$baseVersionName · run #$ciRunNumber" else "v$baseVersionName · dev" }}\"",
        )

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val keystorePath: String? = System.getenv("KEYSTORE_PATH")?.takeIf { file(it).length() > 0 }
    signingConfigs {
        if (keystorePath != null) {
            create("animationpro") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("animationpro")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("fast") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.findByName("animationpro")
            applicationIdSuffix = ".fast"
            matchingFallbacks += "release"
        }
    }

    applicationVariants.all {
        val variantName = name
        outputs.all {
            val out = this as? BaseVariantOutputImpl
            out?.outputFileName = if (variantName == "debug") {
                "AnimationPro.apk"
            } else {
                "AnimationPro-$variantName.apk"
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:scene-protocol"))
    implementation(project(":core:templates"))
    implementation(project(":core:ai"))
    implementation(project(":core:datastore"))
    implementation(project(":core:engine-bridge"))
    implementation(project(":core:export"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:viewport"))
    implementation(project(":feature:outliner"))
    implementation(project(":feature:inspector"))
    implementation(project(":feature:timeline"))
    implementation(project(":feature:nodeeditor"))
    implementation(project(":feature:aiassistant"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
