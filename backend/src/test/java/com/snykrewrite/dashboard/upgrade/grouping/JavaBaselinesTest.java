package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JavaBaselinesTest {

    private static boolean crosses(String coordinate, String from, String to) {
        return JavaBaselines.crossesJakarta(PackageCoordinate.parse(coordinate, PackageCoordinate.MAVEN), from, to);
    }

    @Test
    void javaxToJakartaHappensOnceAtTheFirstJakartaRelease() {
        // Tomcat moved to jakarta in 10.0; 10.1 and 11.0 only raise the Java baseline.
        assertThat(crosses("org.apache.tomcat.embed:tomcat-embed-core", "9.0.83", "10.1.24")).isTrue();
        assertThat(crosses("org.apache.tomcat.embed:tomcat-embed-core", "10.1.24", "11.0.27")).isFalse();
        // Spring Boot 2 -> 3 is the migration; 3 -> 4 is not.
        assertThat(crosses("org.springframework.boot:spring-boot", "2.7.18", "3.5.14")).isTrue();
        assertThat(crosses("org.springframework.boot:spring-boot", "3.3.0", "4.0.10")).isFalse();
        assertThat(crosses("org.springframework:spring-core", "6.1.8", "7.0.11")).isFalse();
        assertThat(crosses("org.hibernate.validator:hibernate-validator", "8.0.1.Final", "9.0.1.Final")).isFalse();
    }
}
