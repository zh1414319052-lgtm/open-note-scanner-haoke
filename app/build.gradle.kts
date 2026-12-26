plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    compileSdk = 35
    namespace = "com.todobom.opennotescanner"

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    defaultConfig {
        applicationId = "com.todobom.opennotescanner"
        minSdk = 21
        targetSdk = 35
        versionCode = 39
        versionName = "1.0.36-haoke.3"

        resourceConfigurations += listOf(
            "en",
            "zh",
            "zh-rCN",
            "zh-rTW",
            "zh-rHK",
            "zh-rMO",
            "zh-rSG",
            "b+zh+Hans",
            "b+zh+Hant"
        )

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            matchingFallbacks += listOf("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    flavorDimensions += "version"
    productFlavors {
        create("fdroid") {
            dimension = "version"
            applicationIdSuffix = ""
            versionNameSuffix = ""
        }
        create("gplay") {
            dimension = "version"
            applicationIdSuffix = ""
            versionNameSuffix = "-gplay"
        }
    }

    lint {
        abortOnError = false
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
        jniLibs {
            pickFirsts += setOf("lib/**/libc++_shared.so")
        }
    }
}

dependencies {
    implementation(fileTree(mapOf("include" to listOf("*.jar"), "dir" to "libs")))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.android.material:material:1.12.0")

    implementation("com.google.zxing:core:3.5.3")
    implementation("org.opencv:opencv:4.12.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.coil-kt:coil:2.7.0")
    implementation("com.github.MikeOrtiz:TouchImageView:3.7.1")
    implementation("com.github.matomo-org:matomo-sdk-android:4.1.4")

    val itextpdfVersion = "7.2.5"
    implementation("com.itextpdf:kernel:$itextpdfVersion")
    implementation("com.itextpdf:layout:$itextpdfVersion")
    implementation("com.itextpdf:io:$itextpdfVersion")
    implementation("com.itextpdf:font-asian:$itextpdfVersion")

    testImplementation("junit:junit:4.13.2")
}
