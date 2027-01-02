package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import sn.fidju.account.ActivePassengerLock;
import sn.fidju.account.PassengerAccountDisabledException;

/**
 * Écritures du service des installations push, sans base : l'enregistrement est un seul ordre atomique d'insertion ou de
 * mise à jour rattaché au compte de l'appelant, en UTC ; le retrait est borné à l'installation du compte de l'appelant.
 */
class PushDeviceServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00.123456Z");
    private static final UUID INSTALLATION = UUID.fromString("0190d0a0-0000-7000-8000-0000000007a2");
    private static final String TOKEN = "jeton-fcm-fictif-abcdef";

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ActivePassengerLock passengers = mock(ActivePassengerLock.class);
    private final PushDeviceService service =
            new PushDeviceService(jdbc, Clock.fixed(NOW, ZoneOffset.UTC), passengers);
    private final PushDeviceCaller caller = new PushDeviceCaller(UUID.randomUUID(), Set.of("PASSENGER"));

    @Test
    void aDisabledPassengerAccountRegistersNothing() {
        doThrow(PassengerAccountDisabledException.class).when(passengers).lockActive(caller.userId());

        assertThatThrownBy(() -> service.register(
                        caller,
                        new PushDeviceOrder(INSTALLATION, PushPlatform.ANDROID, PushApp.PASSENGER, TOKEN, "1.0")))
                .isInstanceOf(PassengerAccountDisabledException.class);

        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void registerWritesOneUpsertForTheCallerInUtcAndReturnsTheViewWithoutToken() throws Exception {
        PushDeviceView expected = new PushDeviceView(
                INSTALLATION, PushPlatform.ANDROID, PushApp.PASSENGER, "1.0", Instant.parse("2026-11-22T10:00:00.123Z"));
        when(jdbc.query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(expected));

        PushDeviceView view = service.register(
                caller, new PushDeviceOrder(INSTALLATION, PushPlatform.ANDROID, PushApp.PASSENGER, TOKEN, "1.0"));

        assertThat(view).isEqualTo(expected);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(sql.capture(), parameters.capture(), any(RowMapper.class));
        assertThat(sql.getValue())
                .contains("INSERT INTO fidju.push_devices")
                .contains("ON CONFLICT (installation_id) DO UPDATE")
                .contains("user_id = EXCLUDED.user_id")
                .contains("push_token = EXCLUDED.push_token")
                .contains("WHERE d.user_id = EXCLUDED.user_id OR d.push_token = EXCLUDED.push_token");
        MapSqlParameterSource values = (MapSqlParameterSource) parameters.getValue();
        assertThat(values.getValue("installationId")).isEqualTo(INSTALLATION);
        assertThat(values.getValue("userId")).isEqualTo(caller.userId());
        assertThat(values.getValue("platform")).isEqualTo("ANDROID");
        assertThat(values.getValue("app")).isEqualTo("PASSENGER");
        assertThat(values.getValue("pushToken")).isEqualTo(TOKEN);
        assertThat(values.getValue("appVersion")).isEqualTo("1.0");
        assertThat(values.getValue("now"))
                .isEqualTo(OffsetDateTime.parse("2026-11-22T10:00:00.123Z"))
                .isInstanceOfSatisfying(OffsetDateTime.class, now -> assertThat(now.getOffset()).isEqualTo(ZoneOffset.UTC));
        // Le jeton ne fait pas partie de la vue renvoyée.
        assertThat(view.toString()).doesNotContain(TOKEN);
    }

    @Test
    @SuppressWarnings("unchecked")
    void registerRefusesWith409WhenNoRowIsReturned() {
        when(jdbc.query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.register(
                        caller, new PushDeviceOrder(INSTALLATION, PushPlatform.ANDROID, PushApp.PASSENGER, TOKEN, null)))
                .isInstanceOfSatisfying(PushDeviceException.class, e -> {
                    assertThat(e.code()).isEqualTo(PushDeviceErrorCode.PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT);
                    assertThat(e.code().httpStatus()).isEqualTo(409);
                    assertThat(e.getMessage()).doesNotContain(TOKEN).doesNotContain(INSTALLATION.toString());
                });
    }

    @Test
    void unregisterDeletesOnlyTheInstallationOfTheCaller() {
        service.unregister(caller, INSTALLATION);

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(
                contains("DELETE FROM fidju.push_devices WHERE installation_id = :installationId AND user_id = :userId"),
                parameters.capture());
        MapSqlParameterSource values = (MapSqlParameterSource) parameters.getValue();
        assertThat(values.getValue("installationId")).isEqualTo(INSTALLATION);
        assertThat(values.getValue("userId")).isEqualTo(caller.userId());
    }
}
