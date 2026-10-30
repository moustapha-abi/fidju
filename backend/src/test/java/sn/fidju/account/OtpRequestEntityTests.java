package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Column;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Demande de code, sans base. */
class OtpRequestEntityTests {

    /**
     * Hibernate n'écrit que la fin d'une demande : ce sont les seules colonnes sur lesquelles le rôle d'exécution a le
     * droit {@code UPDATE} ({@code afterMigrate.sql}, R104).
     */
    @Test
    void onlyTheEndOfARequestIsUpdatable() {
        List<String> updatable = Arrays.stream(OtpRequestEntity.class.getDeclaredFields())
                .map(field -> field.getAnnotation(Column.class))
                .filter(column -> column != null && column.updatable())
                .map(Column::name)
                .toList();

        assertThat(updatable).containsExactlyInAnyOrder("consumed_at", "superseded_at");
    }
}
