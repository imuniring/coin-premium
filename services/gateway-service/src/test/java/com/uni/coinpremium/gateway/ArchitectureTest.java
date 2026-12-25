package com.uni.coinpremium.gateway;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * gateway-service 구조 규칙
 * - gateway는 헥사고날이 아니라 기능별 패키지(apikey, security, ratelimit ...)라서 "순환 금지"로 구조를 지킨다
 */
@AnalyzeClasses(packages = "com.uni.coinpremium.gateway", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    // (*) 자리의 이름으로 묶는다: gateway.security 아래는 전부 "security" 한 덩어리
    @ArchTest
    static final ArchRule packagesAreFreeOfCycles = slices()
            .matching("com.uni.coinpremium.gateway.(*)..")
            .should().beFreeOfCycles()
            .because("서로 참조하는 패키지는 한쪽만 고치거나 테스트하기 어렵다");
}
