plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    // Spring Cloud 버전표: gateway 관련 라이브러리 버전을 여기서 정해줌 (Spring Boot BOM은 루트에서 적용)
    implementation(platform(libs.spring.cloud.bom))

    implementation(libs.spring.cloud.gateway.webmvc)   // 라우팅 (서블릿 기반)
    implementation(libs.spring.webmvc)
    implementation(libs.spring.actuator)               // health 확인 창구

    testImplementation(platform(libs.spring.cloud.bom))
    testImplementation(libs.spring.boot.test)
    testImplementation(libs.archunit)
}
