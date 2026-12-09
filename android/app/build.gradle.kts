plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

android {
    namespace = "eu.elraro.babytracker"
    compileSdk = 37

    defaultConfig {
        applicationId = "eu.elraro.babytracker"
        minSdk = 26
        targetSdk = 36
        // CI passes its run number so that each build installs over the previous one.
        versionCode = providers.environmentVariable("BT_VERSION_CODE").orNull?.toInt() ?: 1
        // CI passes the tag's version (v1.2.3 → 1.2.3) when it builds a release.
        // CI passes the tag (v1.2.3); the version name is the bare number.
        versionName =
            providers
                .environmentVariable("BT_VERSION_NAME")
                .orNull
                ?.removePrefix("v")
                ?.takeIf { it.isNotBlank() } ?: "0.1.0"
        // Where the optional update check looks for published releases (a fork changes this).
        buildConfigField("String", "UPDATE_REPOSITORY", "\"elraro/babytracker\"")
        // Languages the app is translated into; keeps library strings in other languages out.
        androidResources.localeFilters += listOf("en", "es")
    }

    // The app switches language itself (Settings, and text shown outside the app), so an app
    // bundle must keep every language in the base APK rather than split them by device.
    bundle {
        language {
            enableSplit = false
        }
    }

    // The release key is never in the repository. CI writes it from secrets and passes these
    // variables (docs/ARCHITECTURE.md §12); without them `assembleRelease` stays unsigned.
    val releaseStore = providers.environmentVariable("BT_SIGNING_STORE_FILE").orNull
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = providers.environmentVariable("BT_SIGNING_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("BT_SIGNING_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("BT_SIGNING_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            // Plain HTTP is accepted so that a development server on the LAN can be used.
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "false")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        // The release build (minified, not debuggable) signed with the debug key and allowed to
        // use plain HTTP: for checking the shrunk app against a local server. Never distribute it.
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        // Localization rules of AGENTS.md §10.
        error +=
            listOf(
                "HardcodedText",
                "MissingTranslation",
                "ExtraTranslation",
                "StringFormatMatches",
                "StringFormatInvalid",
            )
        // Version nags are handled deliberately, not by the build.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("detekt.yml"))
}

dependencies {
    implementation(project(":stats"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.room.testing)
    testImplementation(libs.okhttp.mockwebserver)
    // Compose UI tests run on the JVM under Robolectric (src/test/.../ui/compose).
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
