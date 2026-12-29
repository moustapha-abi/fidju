package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.security.AccountSessions;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Journal des consultations de {@code getUser} (L1-ACC-02 ; ADR 0041, point 7), sans base : quand la ligne est écrite
 * par {@link StaffUserService#get}, ce qu'elle reçoit, l'échec d'écriture, et l'écriture elle-même
 * ({@link StaffUserAccessTrace#record}). Le comportement en base et par HTTP est couvert par
 * {@link StaffUserAccessTraceIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéro, noms, matricule et permis inventés.
 */
class StaffUserAccessTraceTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:15:30.123456Z");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b801");
    private static final UUID READER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b802");

    private StaffUserRepository users;
    private StaffUserAccessTrace trace;
    private StaffUserService service;

    @BeforeEach
    void service() {
        users = mock(StaffUserRepository.class);
        trace = mock(StaffUserAccessTrace.class);
        service = new StaffUserService(
                users,
                mock(KeycloakAdminJournal.class),
                trace,
                new StaticListableBeanFactory().getBeanProvider(AccountDeactivationGuard.class),
                mock(AccountSessions.class),
                mock(AccountDeletionRepository.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // ---------------------------------------------------------------- écriture de la ligne par le service

    /** Compte rendu : une ligne, avec le compte, l'appelant et l'heure du cœur (à la milliseconde), rien d'autre. */
    @Test
    void aServedAccountWritesOneLineWithTheIdentifiersOnly() {
        when(users.findStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));

        User user = service.get(ACCOUNT, READER);

        assertThat(user.id()).isEqualTo(ACCOUNT);
        verify(trace).record(ACCOUNT, READER, Instant.parse("2026-11-08T10:15:30.123Z"));
    }

    /** Compte inconnu ou passager seul ({@code 404}) : aucune ligne. */
    @Test
    void anUnknownAccountIsNotTraced() {
        when(users.findStaffById(ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(ACCOUNT, READER))
                .isInstanceOfSatisfying(AccountException.class, e -> assertThat(e.code())
                        .isEqualTo(AccountException.Code.RESOURCE_NOT_FOUND));
        verifyNoInteractions(trace);
    }

    /** Échec d'écriture de la ligne : l'exception remonte, aucun compte n'est rendu. */
    @Test
    void aTraceWriteFailureFailsTheRead() {
        when(users.findStaffById(ACCOUNT)).thenReturn(Optional.of(driver()));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("base indisponible");
        doThrow(failure).when(trace).record(any(), any(), any());

        assertThatThrownBy(() -> service.get(ACCOUNT, READER)).isSameAs(failure);
    }

    // ---------------------------------------------------------------- écriture SQL

    /** Quatre valeurs seulement : identifiant UUID v7 du cœur, compte consulté, appelant, heure en UTC. */
    @Test
    void theLineHoldsFourValues() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        StaffUserAccessTrace real = new StaffUserAccessTrace(jdbc, new IdGenerator());

        real.record(ACCOUNT, READER, Instant.parse("2026-11-08T10:15:30.123Z"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), parameters.capture());
        assertThat(sql.getValue())
                .contains("fidju.staff_user_access_traces")
                .contains("(id, user_id, accessed_by_user_id, accessed_at)");
        MapSqlParameterSource values = parameters.getValue();
        assertThat(values.getParameterNames()).containsExactlyInAnyOrder("id", "userId", "readerId", "accessedAt");
        assertThat(((UUID) values.getValue("id")).version()).isEqualTo(7);
        assertThat(values.getValue("userId")).isEqualTo(ACCOUNT);
        assertThat(values.getValue("readerId")).isEqualTo(READER);
        assertThat(values.getValue("accessedAt"))
                .isEqualTo(OffsetDateTime.parse("2026-11-08T10:15:30.123Z"));
    }

    /** Aucune valeur manquante : une ligne incomplète n'est jamais écrite. */
    @Test
    void everyValueIsRequired() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        StaffUserAccessTrace real = new StaffUserAccessTrace(jdbc, new IdGenerator());

        assertThatThrownBy(() -> real.record(null, READER, NOW)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> real.record(ACCOUNT, null, NOW)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> real.record(ACCOUNT, READER, null)).isInstanceOf(NullPointerException.class);
        verifyNoInteractions(jdbc);
    }

    private static StoredUser driver() {
        return new StoredUser(
                ACCOUNT,
                PhoneNumber.of("+221770000881"),
                null,
                "Prénom",
                "Fictif",
                Language.FR,
                EnumSet.of(Role.DRIVER),
                true,
                Instant.parse("2026-11-01T08:00:00Z"),
                "FDJ-0881",
                "ZG-PERMIS-0881");
    }
}
