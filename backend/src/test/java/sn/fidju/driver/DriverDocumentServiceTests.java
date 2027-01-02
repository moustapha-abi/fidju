package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverDocumentAccessTrace.Action;
import sn.fidju.driver.DriverDocumentRules.Changes;
import sn.fidju.driver.DriverDocumentStore.Row;
import sn.fidju.shared.IdGenerator;

/** Correction et suppression d'une pièce : journal, contrôles, et appel à {@code licenseChanged} pour le seul permis. */
class DriverDocumentServiceTests {

    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000000d1");
    private static final UUID DOCUMENT = UUID.fromString("0190d0a0-0000-7000-8000-0000000000e1");
    private static final UUID AUTHOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000000f1");
    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final LocalDate EXPIRY = LocalDate.of(2028, 1, 31);

    private final DriverDocumentStore store = mock(DriverDocumentStore.class);
    private final DriverDocumentAccessTrace trace = mock(DriverDocumentAccessTrace.class);
    private final DriverLicenses licenses = mock(DriverLicenses.class);
    private final DriverDocumentService service = new DriverDocumentService(
            store,
            trace,
            mock(DriverDocumentCipher.class),
            mock(DriverDocumentProperties.class),
            licenses,
            mock(UserDirectory.class),
            mock(IdGenerator.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static Row row(DriverDocumentType type, DriverDocumentStatus status) {
        return new Row(
                DOCUMENT, DRIVER, type, status, null, null, EXPIRY, "application/pdf", 10, AUTHOR, "ADMIN", NOW);
    }

    private static Changes expiresOn(LocalDate date) {
        return new Changes(false, null, false, null, true, date);
    }

    @ParameterizedTest
    @EnumSource(DriverDocumentStatus.class)
    void aCorrectedLicenseIsRecordedAndReevaluated(DriverDocumentStatus status) {
        when(store.findForUpdate(DRIVER, DOCUMENT))
                .thenReturn(Optional.of(row(DriverDocumentType.DRIVING_LICENSE, status)));

        var view = service.update(DRIVER, DOCUMENT, expiresOn(EXPIRY.plusYears(1)), AUTHOR);

        assertThat(view.expiresOn()).isEqualTo(EXPIRY.plusYears(1));
        assertThat(view.status()).isEqualTo(status);
        verify(trace).record(Action.UPDATED, DRIVER, DOCUMENT, AUTHOR, NOW);
        verify(licenses).licenseChanged(DRIVER, DOCUMENT);
    }

    @ParameterizedTest
    @EnumSource(value = DriverDocumentType.class, names = {"ID_CARD", "PHOTO"})
    void anotherPieceNeverTouchesTheLicenseAlert(DriverDocumentType type) {
        when(store.findForUpdate(DRIVER, DOCUMENT))
                .thenReturn(Optional.of(row(type, DriverDocumentStatus.CURRENT)));
        when(store.delete(DRIVER, DOCUMENT)).thenReturn(Optional.of(type));

        service.update(DRIVER, DOCUMENT, expiresOn(null), AUTHOR);
        service.delete(DRIVER, DOCUMENT, AUTHOR);

        verify(trace).record(Action.DELETED, DRIVER, DOCUMENT, AUTHOR, NOW);
        verifyNoInteractions(licenses);
    }

    @Test
    void aLicenseKeepsItsExpiryDate() {
        when(store.findForUpdate(DRIVER, DOCUMENT))
                .thenReturn(Optional.of(row(DriverDocumentType.DRIVING_LICENSE, DriverDocumentStatus.CURRENT)));

        assertThatThrownBy(() -> service.update(DRIVER, DOCUMENT, expiresOn(null), AUTHOR))
                .isInstanceOfSatisfying(DriverException.class,
                        e -> assertThat(e.code()).isEqualTo(DriverErrorCode.DOCUMENT_EXPIRY_REQUIRED));

        verify(store, never()).updateMetadata(any());
        verifyNoInteractions(trace, licenses);
    }

    @Test
    void aDeletedLicenseIsRecordedAndReevaluated() {
        when(store.delete(DRIVER, DOCUMENT)).thenReturn(Optional.of(DriverDocumentType.DRIVING_LICENSE));

        service.delete(DRIVER, DOCUMENT, AUTHOR);

        verify(trace).record(Action.DELETED, DRIVER, DOCUMENT, AUTHOR, NOW);
        verify(licenses).licenseChanged(DRIVER, DOCUMENT);
    }

    @Test
    void anUnknownPieceIsNotFoundAndNothingIsRecorded() {
        when(store.findForUpdate(DRIVER, DOCUMENT)).thenReturn(Optional.empty());
        when(store.delete(DRIVER, DOCUMENT)).thenReturn(Optional.empty());

        for (Runnable write : new Runnable[] {
            () -> service.update(DRIVER, DOCUMENT, expiresOn(EXPIRY), AUTHOR),
            () -> service.delete(DRIVER, DOCUMENT, AUTHOR)
        }) {
            assertThatThrownBy(write::run)
                    .isInstanceOfSatisfying(DriverException.class,
                            e -> assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND));
        }

        verifyNoInteractions(trace, licenses);
    }
}
