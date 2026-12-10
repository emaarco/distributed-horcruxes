import io.miragon.bpmn.adapter.GenerateBpmnModelsTask
import io.miragon.bpmn.domain.shared.OutputLanguage
import io.miragon.bpmn.domain.shared.ProcessEngine

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinKapt)
    alias(libs.plugins.kotlinJpa)
    alias(libs.plugins.kotlinSpring)
    alias(libs.plugins.springframework)
    alias(libs.plugins.springDependency)
    alias(libs.plugins.bpmnToCode)
}

group = "io.miragon.example"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    implementation(libs.bundles.defaultService)
    implementation(libs.bundles.database)
    implementation(libs.flyway)
    implementation(libs.flywayPostgres)
    implementation(libs.namastackOutbox)
    implementation(libs.jacksonKotlin)
    testImplementation(libs.bundles.test)
}

tasks.named<GenerateBpmnModelsTask>("generateBpmnModelApi") {
    baseDir = "$projectDir/src/main/resources"
    filePattern = "inner-circle-membership.bpmn"
    outputFolderPath = "$projectDir/src/main/kotlin"
    packagePath = "io.miragon.example.adapter.process"
    outputLanguage = OutputLanguage.KOTLIN
    processEngine = ProcessEngine.ZEEBE
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

kotlin {
    jvmToolchain(21)
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.named("build") {
    dependsOn("generateBpmnModelApi")
}
