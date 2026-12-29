package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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

/** Lecture et remplacement des paramètres du module chauffeurs, sans base : dépôt simulé. */
class DriverSettingsAdministrationTests {

    private static final Instant NOW = Instant.parse("2026-12-29T09:30:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2026-12-29T09:30:00.123Z");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final DriverSettings FIRST = new DriverSettings(12, 0);
    private static final DriverSettings SECOND = new DriverSettings(20, 7);

    private final DriverSettingsStore store = mock(DriverSettingsStore.class);
    private final DriverLicenses licenses = mock(DriverLicenses.class);
    private final DriverSettingsAdministration administration =
            new DriverSettingsAdministration(store, licenses, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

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

        assertThatThrownBy(administration::current)
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.DRIVER_SETTINGS_NOT_SET);
                    assertThat(e.code().httpStatus()).isEqualTo(404);
                });
    }

    @Test
    void theFirstSaveCreatesTheRowAndJournalsItWithoutPreviousValues() {
        when(store.find()).thenReturn(Optional.empty());

        assertThat(administration.replace(FIRST)).isEqualTo(FIRST);

        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).insert(FIRST, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), isNull(), eq(FIRST), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).replace(any(), any(), any());
    }

    @Test
    void aLaterSaveReplacesTheSetAndJournalsOldAndNewValues() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        assertThat(administration.replace(SECOND)).isEqualTo(SECOND);

        InOrder order = inOrder(store);
        order.verify(store).lock();
        order.verify(store).replace(SECOND, ADMIN, NOW_MS);
        order.verify(store).journal(any(UUID.class), eq(FIRST), eq(SECOND), eq(ADMIN), eq(NOW_MS));
        verify(store, never()).insert(any(), any(), any());
    }

    @Test
    void aNewOrChangedNoticeReevaluatesTheLicenses() {
        when(store.find()).thenReturn(Optional.empty(), Optional.of(FIRST));

        administration.replace(FIRST);
        administration.replace(SECOND);

        verify(licenses, times(2)).noticeChanged();
    }

    @Test
    void anUnchangedNoticeDoesNotReevaluateTheLicenses() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        administration.replace(FIRST);
        administration.replace(new DriverSettings(FIRST.licenseExpiryNoticeDays(), 7));

        verify(licenses, never()).noticeChanged();
    }

    @Test
    void theSameValuesChangeAndJournalNothing() {
        when(store.find()).thenReturn(Optional.of(FIRST));

        assertThat(administration.replace(new DriverSettings(12, 0))).isEqualTo(FIRST);

        verify(store, never()).insert(any(), any(), any());
        verify(store, never()).replace(any(), any(), any());
        verify(store, never()).journal(any(), any(), any(), any(), any());
    }

    @Test
    void anUnidentifiedAuthorIsRefusedBeforeAnyAccessToTheDatabase() {
        signIn("not-a-uuid");

        assertThatThrownBy(() -> administration.replace(FIRST)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(store);
    }
}
