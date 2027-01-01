plugins {
    id("com.android.application")
}

android {
    namespace = "com.bypasscharge"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bypasscharge"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.6.0"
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

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 仅编译期依赖，不打进 APK（由 Vector 框架在运行时提供）
    compileOnly("io.github.libxposed:api:102.0.0")
}
