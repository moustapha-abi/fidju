package sn.fidju.account;

import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Faux émetteur de jetons des tests de {@code verifyOtp} (le cœur n'en fournit aucun sans clé de signature) : rend des
 * jetons reconnaissables, garde les identifiants demandés, peut échouer à la demande, et relève ce que tient le fil
 * <b>pendant</b> l'émission (transaction ouverte, connexions PostgreSQL empruntées au pool), qui est le moment de l'appel
 * à Keycloak.
 */
final class TestPassengerTokenIssuer implements PassengerTokenIssuer {

    private final DataSource dataSource;
    private final List<UUID> issuedFor = new ArrayList<>();
    private final List<Boolean> transactionActive = new ArrayList<>();
    private final List<Integer> activeConnections = new ArrayList<>();
    private RuntimeException failure;

    TestPassengerTokenIssuer(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public PassengerTokens issueFor(UUID userId) {
        boolean inTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        int active = borrowedConnections();
        RuntimeException toThrow;
        synchronized (this) {
            issuedFor.add(userId);
            transactionActive.add(inTransaction);
            activeConnections.add(active);
            toThrow = failure;
        }
        if (toThrow != null) {
            throw toThrow;
        }
        return new PassengerTokens("acces-" + userId, "renouvellement-" + userId, null, 300, 2_592_000);
    }

    /** Connexions du pool empruntées en ce moment (toutes causes confondues), ou 0 si le pool n'est pas lisible. */
    private int borrowedConnections() {
        try {
            HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
            return pool.getHikariPoolMXBean() == null ? 0 : pool.getHikariPoolMXBean().getActiveConnections();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Les émissions suivantes échouent avec cette exception ({@code null} : elles réussissent). */
    synchronized void failWith(RuntimeException failure) {
        this.failure = failure;
    }

    synchronized List<UUID> issuedFor() {
        return List.copyOf(issuedFor);
    }

    /** Pour chaque émission : une transaction était-elle ouverte sur le fil ? */
    synchronized List<Boolean> transactionActive() {
        return List.copyOf(transactionActive);
    }

    /** Pour chaque émission : nombre de connexions du pool empruntées à ce moment. */
    synchronized List<Integer> activeConnectionsDuringIssue() {
        return List.copyOf(activeConnections);
    }

    synchronized void reset() {
        issuedFor.clear();
        transactionActive.clear();
        activeConnections.clear();
        failure = null;
    }
}
