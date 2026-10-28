package sn.fidju;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

/**
 * Le contexte Spring démarre sur la base de test : migrations Flyway appliquées sous {@code fidju_migration}, schéma
 * validé par Hibernate sous {@code fidju_app}.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class FidjuApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getBean(FidjuApplication.class)).isNotNull();
    }
}
