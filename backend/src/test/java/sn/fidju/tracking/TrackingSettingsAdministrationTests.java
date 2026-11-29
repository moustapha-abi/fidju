package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.TrackingSettings.OperatingHours;
import sn.fidju.tracking.TrackingSettings.ReportingIntervals;
import sn.fidju.tracking.TrackingSettings.Slot;

/**
 * Remplacement et lecture des paramètres de suivi, sans base : dépôt simulé. Les valeurs sont celles du test, pas des
 * valeurs de départ du produit : le contrat n'en fixe aucune.
 */
class TrackingSettingsAdministrationTests {

    private static final Instant NOW = Instant.parse("2026-11-29T09:30:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2026-11-29T09:30:00.123Z");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final TrackingSettings FIRST = settings(11, 12, 13, 14, 15, 16);
    private static final TrackingSettings SECOND = settings(21, 22, 23, 24, 25, 26);

    private final TrackingSettingsStore store = mock(TrackingSettingsStore.class);
    private final TrackingSettingsAdministration administration =
            new TrackingSettingsAdministration(store, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    static TrackingSettings settings(int idle, int onRide, int offDuty, int threshold, int silent, int batch) {
        return new TrackingSettings(
                new ReportingIntervals(idle, onRide, offDuty),
                new OperatingHours(
                        "Africa/Dakar",
                        List.of(new Slot(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), "06:00", "22:00"))),
                threshold,
                silent,
                batch);
    }

    @BeforeEach
    void signedInAsAdmin() {
        signIn(ADMIN.toString());
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String subject) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(subject).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void nothingIsReturnedBeforeTheFirstSave() {
        when(store.find()).thenReturn(Optional.empty());

        assertThatThrownBy(administration::current).isInstanceOfSatisfying(PositionException.class, e -> {
            assertThat(e.code()).isEqualTo(PositionErrorCode.TRACKING_SETTINGS_NOT_SET);
            assertThat(e.code().httpStatus()).isEqualTo(404);
        });
    }

    @Test
    void theCurrentSettingsAreReadAsSaved() {
        when(store.find()).thenReturn(Optional.of(SECOND));

        assertThat(administration.current()).isEqualTo(SECOND);
    }

    @Test
    void theFirstSaveCreatesTheRowAndJournalsItWithoutPreviousValues() {
        when(store.find()).thenReturn(Optional.empty());

        TrackingSettings saved = administration.replace(FIRST);

        assertThat(saved).isEqualTo(FIRST);
        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).find();
        order.verify(store).insert(FIRST, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), isNull(), eq(FIRST), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).replace(any(), any(), any());
    }

    @Test
    void aLaterSaveReplacesTheRowAndJournalsOldAndNewValues() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        administration.replace(SECOND);

        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).replace(SECOND, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), eq(FIRST), eq(SECOND), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).insert(any(), any(), any());
    }

    @Test
    void identicalValuesChangeNothingAndAreNotJournaled() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        TrackingSettings saved = administration.replace(settings(11, 12, 13, 14, 15, 16));

        assertThat(saved).isEqualTo(FIRST);
        verify(store, never()).insert(any(), any(), any());
        verify(store, never()).replace(any(), any(), any());
        verify(store, never()).journal(any(), any(), any(), any(), any());
    }

    @Test
    void aTokenWithoutAUuidSubjectIsRefusedBeforeAnyAccess() {
        signIn("770000999");

        assertThatThrownBy(() -> administration.replace(FIRST)).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(store);
    }

    @Test
    void noSignedInCallerIsRefusedBeforeAnyAccess() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> administration.replace(FIRST)).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(store);
    }
}
