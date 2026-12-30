plugins {
    id("com.android.application")
}

android {
    namespace = "br.com.kakatecnologias.home3d"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.kakatecnologias.home3d"
        minSdk = 31
        targetSdk = 33
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}

android.testOptions.unitTests.isIncludeAndroidResources = true
