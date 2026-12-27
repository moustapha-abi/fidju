package sn.fidju.shared;

import org.springframework.boot.autoconfigure.transaction.TransactionManagerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaTransactionManager;

/**
 * Autorise les transactions imbriquées (points de sauvegarde, {@code PROPAGATION_NESTED}), refusées par défaut par
 * {@link JpaTransactionManager}. Sans effet sur le code qui ne les demande pas. Le point de sauvegarde porte sur la
 * connexion JDBC, pas sur le contexte JPA : à réserver à des écritures faites en SQL.
 */
@Configuration(proxyBeanMethods = false)
class NestedTransactionConfiguration {

    @Bean
    TransactionManagerCustomizer<JpaTransactionManager> nestedTransactionsAllowed() {
        return manager -> manager.setNestedTransactionAllowed(true);
    }
}
