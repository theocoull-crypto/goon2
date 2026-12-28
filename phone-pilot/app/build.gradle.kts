import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// The signing key is never part of the repository. Point PHONE_PILOT_KEYSTORE at a properties file with
// storeFile, storePassword, keyAlias and keyPassword to sign a release build. Without it, release builds are unsigned.
val signing = System.getenv("PHONE_PILOT_KEYSTORE")?.let { path ->
    Properties().apply { file(path).inputStream().use { load(it) } }
}

android {
    namespace = "app.phonepilot"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.phonepilot"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "2.0.1"
        buildConfigField("String", "NGROK_SERVER", "null")
        buildConfigField("String", "NGROK_CERTIFICATE", "null")
    }

    signingConfigs {
        if (signing != null) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }

        // The release build, pointed at the pretend ngrok server in tools/pretend-ngrok on the development machine, so
        // that the connection can be tested without an account.
        create("pretend") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".pretend"
            versionNameSuffix = "-pretend"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "NGROK_SERVER", "\"10.0.2.2:8443\"")
            val certificate = file("../tools/pretend-ngrok/ca.pem").takeIf { it.exists() }?.readText().orEmpty()
            buildConfigField("String", "NGROK_CERTIFICATE", "\"${certificate.trim().replace("\n", "\\n")}\"")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Compressed, which halves the download.
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += setOf(
                "META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
                "META-INF/native-image/**",
                "META-INF/versions/9/module-info.class",
                "META-INF/versions/9/OSGI-INF/**",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// ngrok's native code, taken out of its JAR files and put where Android expects it.
val ngrokCode: Configuration by configurations.creating { isTransitive = false }
val processors = mapOf("linux-android-aarch_64" to "arm64-v8a", "linux-android-armv7" to "armeabi-v7a")
val unpackNgrokCode by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("ngrok-code"))
    for ((classifier, processor) in processors) {
        from(ngrokCode.elements.map { jars -> jars.map { it.asFile }.filter { classifier in it.name }.map(::zipTree) }) {
            include("libngrok_java.so")
            into(processor)
        }
    }
}
android.sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("ngrok-code"))
tasks.configureEach { if (name.endsWith("JniLibFolders")) dependsOn(unpackNgrokCode) }

dependencies {
    implementation(libs.ngrok)
    implementation(libs.ngrok.native)
    // ngrok needs a logging library to be there. This one throws the messages away.
    implementation(libs.slf4j.nop)
    for (classifier in processors.keys) {
        ngrokCode(libs.ngrok.native) { artifact { this.classifier = classifier; name = "ngrok-java-native"; type = "jar" } }
    }
    implementation(libs.coroutines.android)
    implementation(libs.core.ktx)
    implementation(libs.appcompat)
    implementation(libs.activity.ktx)
    implementation(libs.lifecycle.runtime)
    implementation(libs.material)
    implementation(libs.recyclerview)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
