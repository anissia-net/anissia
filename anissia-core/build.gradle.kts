import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	val kotlinVersion = "2.4.20-Beta2"
	id("org.jetbrains.kotlin.jvm") version kotlinVersion
	id("org.jetbrains.kotlin.plugin.spring") version kotlinVersion
	id("org.jetbrains.kotlin.plugin.allopen") version kotlinVersion
	id("org.jetbrains.kotlin.plugin.jpa") version kotlinVersion
	id("org.springframework.boot") version "4.1.0"
	id("io.spring.dependency-management") version "1.1.7"
	id("org.ec4j.editorconfig") version "0.1.0"
	id("idea")
	java
}

group = "anissia"
version = "1.0"

repositories {
	mavenCentral()
}

idea {
	module {
		excludeDirs = listOf("build", "logs", "out", "tmp").map { file(it) }.toSet()
	}
}

extra["jooq.version"] = "3.21.6"

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-jooq")

	runtimeOnly("org.mariadb.jdbc:mariadb-java-client")

	implementation("org.elasticsearch.client:elasticsearch-rest-client:9.4.3")
	implementation("org.springframework.ai:spring-ai-model:2.0.2")
	implementation("com.microsoft.onnxruntime:onnxruntime:1.24.3")
	implementation("ai.djl.huggingface:tokenizers:0.36.0")

	implementation("me.saro:kit:0.2.3")
    implementation("me.saro:dat:4.6.1")
	implementation("tools.jackson.module:jackson-module-kotlin")

	implementation("nl.martijndwars:web-push:5.1.2") {
		exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
		exclude(group = "org.apache.httpcomponents", module = "httpasyncclient")
		exclude(group = "org.asynchttpclient", module = "async-http-client")
		exclude(group = "com.beust", module = "jcommander")
	}
	implementation("org.bouncycastle:bcprov-jdk18on:1.86")
	implementation("org.bitbucket.b_c:jose4j:0.9.6")
	implementation("com.google.firebase:firebase-admin:9.12.0")

	implementation("org.slf4j:slf4j-api")
	implementation("ch.qos.logback:logback-classic")

	implementation("org.springframework.boot:spring-boot-starter-web")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-mail")
	implementation("com.github.ben-manes.caffeine:caffeine")
	implementation("org.jetbrains.kotlin:kotlin-reflect")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.security:spring-security-test")
	testImplementation("org.mindrot:jbcrypt:0.4")
}

tasks.test {
	useJUnitPlatform()
	failOnNoDiscoveredTests = false
}

java {
	toolchain {
		languageVersion.set(JavaLanguageVersion.of(25))
	}
}

kotlin {
	compilerOptions {
		jvmTarget.set(JvmTarget.JVM_25)
	}
}

configure<JavaPluginExtension> {
	sourceCompatibility = JavaVersion.VERSION_25
	targetCompatibility = JavaVersion.VERSION_25
}
