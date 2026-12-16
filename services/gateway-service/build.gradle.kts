plugins {
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.jooq.codegen)
}

dependencies {
    // Spring Cloud 버전표: gateway 관련 라이브러리 버전을 여기서 정해줌 (Spring Boot BOM은 루트에서 적용)
    implementation(platform(libs.spring.cloud.bom))

    implementation(libs.spring.cloud.gateway.webmvc)   // 라우팅 (서블릿 기반)
    implementation(libs.spring.webmvc)
    implementation(libs.spring.actuator)               // health 확인 창구
    implementation(libs.spring.security)               // API Key 인증 (필터 체인)
    implementation(libs.caffeine)                      // API Key 조회 캐시
    implementation(libs.spring.data.redis)             // 요청 수 세기 (Valkey, Lua 스크립트)

    // API Key 저장소 (gateway 전용 데이터베이스 coin_gateway)
    implementation(libs.spring.jooq)
    implementation(libs.spring.flyway)
    implementation(libs.flyway.mysql)
    runtimeOnly(libs.mariadb)

    jooqCodegen(libs.jooq.meta.extensions)

    testImplementation(platform(libs.spring.cloud.bom))
    testImplementation(libs.spring.boot.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.mariadb)
    testImplementation(libs.testcontainers.toxiproxy)   // Valkey·MariaDB 끊김·지연 주입
    testImplementation(libs.archunit)
}

// jOOQ 코드 생성: Flyway SQL 파일을 읽어서 Java 코드 생성 (DB 접속 불필요, premium과 같은 방식)
jooq {
    configuration {
        generator {
            database {
                name = "org.jooq.meta.extensions.ddl.DDLDatabase"
                properties {
                    property {
                        key = "scripts"
                        value = "src/main/resources/db/migration/*.sql"   // Flyway 파일 위치
                    }
                    property {
                        key = "sort"
                        value = "flyway"                                   // V1, V2... 순서대로 적용
                    }
                    property {
                        key = "defaultNameCase"
                        value = "lower"                                    // 테이블·컬럼명 소문자 유지
                    }
                }
            }
            target {
                packageName = "com.uni.coinpremium.gateway.jooq"
                directory = "build/generated-sources/jooq"
            }
        }
    }
}

// 생성된 코드를 컴파일 대상에 포함하고, 컴파일 전에 항상 코드 생성
sourceSets {
    main {
        java {
            srcDir("build/generated-sources/jooq")
        }
    }
}
tasks.named("compileJava") {
    dependsOn("jooqCodegen")
}
