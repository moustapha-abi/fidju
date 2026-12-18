package sn.fidju.safety;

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
import sn.fidju.shared.PhoneNumber;

/** Remplacement et lecture des paramètres d'escalade, sans base : dépôt simulé. Numéros fictifs. */
class SafetySettingsAdministrationTests {

    private static final Instant NOW = Instant.parse("2026-11-27T09:30:00.123456Z");
    private static final Instant NOW_MS = Instant.parse("2026-11-27T09:30:00.123Z");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");
    private static final SafetyEscalationSettings FIRST = settings(45, "+221770000001");
    private static final SafetyEscalationSettings SECOND = settings(60, "+221770000002", "+221770000003");

    private final SafetySettingsStore store = mock(SafetySettingsStore.class);
    private final SafetySettingsAdministration administration =
            new SafetySettingsAdministration(store, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    private static SafetyEscalationSettings settings(int timeout, String... numbers) {
        return new SafetyEscalationSettings(
                timeout, java.util.stream.Stream.of(numbers).map(PhoneNumber::of).toList());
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

        assertThatThrownBy(administration::current).isInstanceOfSatisfying(SafetyException.class, e -> {
            assertThat(e.code()).isEqualTo(SafetyErrorCode.SAFETY_SETTINGS_NOT_SET);
            assertThat(e.code().httpStatus()).isEqualTo(404);
        });
        assertThat(new SafetyEscalationSettingsService(store).current()).isEmpty();
    }

    @Test
    void theCurrentSettingsAreReadAsSaved() {
        when(store.find()).thenReturn(Optional.of(SECOND));

        SafetySettings read = administration.current();

        assertThat(read.acknowledgementTimeoutSeconds()).isEqualTo(60);
        assertThat(read.escalationPhoneNumbers()).containsExactly("+221770000002", "+221770000003");
        assertThat(new SafetyEscalationSettingsService(store).current()).contains(SECOND);
    }

    @Test
    void theFirstSaveCreatesTheRowAndJournalsItWithoutPreviousValues() {
        when(store.find()).thenReturn(Optional.empty());

        SafetySettings saved = administration.replace(FIRST);

        assertThat(saved.escalationPhoneNumbers()).containsExactly("+221770000001");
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

        SafetySettings saved = administration.replace(settings(45, "+221770000001"));

        assertThat(saved.acknowledgementTimeoutSeconds()).isEqualTo(45);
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

    @Test
    void theTextFormOfTheSettingsShowsNoClearNumber() {
        assertThat(SECOND.toString()).doesNotContain("770000002", "770000003", "+22177").contains("+221*******02");
        assertThat(SafetySettings.of(SECOND).toString()).doesNotContain("77000000");
        assertThat(List.of(SECOND).toString()).doesNotContain("770000002");
    }
}
