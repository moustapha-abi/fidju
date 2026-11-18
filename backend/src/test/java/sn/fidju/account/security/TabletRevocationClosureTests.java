package sn.fidju.account.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.account.security.AccountSessions.Closure;
import sn.fidju.fleet.TabletRevoked;

/**
 * La fermeture n'a lieu qu'après la validation de la transaction qui publie {@link TabletRevoked} : contexte Spring
 * minimal avec un gestionnaire de transactions factice, aucune base.
 */
class TabletRevocationClosureTests {

    private static final UUID TABLET = UUID.fromString("7d1f6a5e-3b0c-4c55-9a2e-0f3a1b2c4e01");
    private static final AccountSessions SESSIONS = mock(AccountSessions.class);

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        AccountSessions sessions() {
            return SESSIONS;
        }

        @Bean
        TabletRevocationClosure closure(AccountSessions sessions) {
            return new TabletRevocationClosure(sessions);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {}

                @Override
                protected void doCommit(DefaultTransactionStatus status) {}

                @Override
                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void start() {
        reset(SESSIONS);
        context = new AnnotationConfigApplicationContext(Config.class);
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void closesTheTabletSessionsOnlyOnceTheTransactionIsCommitted() {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

        tx.executeWithoutResult(status -> {
            context.publishEvent(new TabletRevoked(TABLET, Instant.parse("2026-11-18T10:00:00Z")));
            verifyNoInteractions(SESSIONS);
        });

        verify(SESSIONS).closeTablet(TABLET, Closure.TABLET_REVOKED);
    }

    @Test
    void closesNothingWhenTheTransactionIsRolledBack() {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

        tx.executeWithoutResult(status -> {
            context.publishEvent(new TabletRevoked(TABLET, Instant.parse("2026-11-18T10:00:00Z")));
            status.setRollbackOnly();
        });

        verifyNoInteractions(SESSIONS);
    }
}
