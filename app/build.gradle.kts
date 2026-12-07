plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // KSP version MUST match Kotlin version (2.0.21)
    id("com.google.devtools.ksp") version "2.0.21-1.0.25"
}

android {
    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigField("String", "CLOUD_CLIENT_TOKEN", "\"cfbba38b87fdab1982787877d56b9e238c35cf3dc27da0cba56c155642e9c629\"")
    }

    namespace = "com.example.mycompose.hello"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nitin.algotrader.pro"
        minSdk = 24
        targetSdk = 34
        versionCode = 23
        versionName = "1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    
    signingConfigs {
        create("privateClean") {
            storeFile = file("nitin_private_release.jks")
            storePassword = "nitin123456"
            keyAlias = "nitin_key"
            keyPassword = "nitin123456"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        }
    }
    
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging.interceptor)

    val room_version = libs.versions.room.get()
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.coil.compose)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    
    implementation("androidx.compose.material:material-icons-extended") 
    implementation("io.coil-kt:coil-svg:2.6.0")

    // Cloud VPS server source is kept in the Android project for deployment,
    // but its JVM/Ktor server libraries must not be packaged into the APK.
    // compileOnly makes the existing CloudVpsServer_FIXED.kt compile without
    // changing or removing its server implementation.
    compileOnly("io.ktor:ktor-server-core-jvm:2.3.12")
    compileOnly("io.ktor:ktor-server-netty-jvm:2.3.12")
    compileOnly("io.ktor:ktor-server-content-negotiation:2.3.12")
    compileOnly("io.ktor:ktor-serialization-gson:2.3.12")
    compileOnly("org.jetbrains.kotlinx:kotlinx-serialization-core:1.6.3")
    
}


tasks.register("autoCleanOldProjectFiles") {
    doLast {
        fileTree(rootProject.projectDir) {
            include("**/*.bak", "**/*.backup", "**/*.backup*", "**/*.bak_*", "**/*.old", "**/*.tmp", "**/*~")
            exclude(".git/**", ".gradle/**", "**/build/**")
        }.files.forEach { it.delete() }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn("autoCleanOldProjectFiles")
}
