package sn.fidju.driver;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverDocumentAccessTrace.Action;
import sn.fidju.driver.DriverDocumentRules.Changes;
import sn.fidju.driver.DriverDocumentStore.Row;
import sn.fidju.driver.DriverDocumentViews.DriverDocument;
import sn.fidju.driver.DriverDocumentViews.DriverDocumentPage;
import sn.fidju.driver.PlannedShiftViews.Actor;
import sn.fidju.shared.IdGenerator;

/**
 * Pièces du dossier chauffeur (L1-DRV-03) : téléverser (la nouvelle pièce d'un type remplace la précédente), lister,
 * consulter, lire le fichier, corriger les métadonnées et supprimer. Chaque opération écrit le journal dans sa
 * transaction. Les contrôles précèdent les écritures.
 */
@Service
class DriverDocumentService {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final DriverDocumentStore store;
    private final DriverDocumentAccessTrace trace;
    private final DriverDocumentCipher cipher;
    private final DriverDocumentProperties properties;
    private final DriverLicenses licenses;
    private final UserDirectory users;
    private final IdGenerator ids;
    private final Clock clock;

    DriverDocumentService(
            DriverDocumentStore store,
            DriverDocumentAccessTrace trace,
            DriverDocumentCipher cipher,
            DriverDocumentProperties properties,
            DriverLicenses licenses,
            UserDirectory users,
            IdGenerator ids,
            Clock clock) {
        this.store = store;
        this.trace = trace;
        this.cipher = cipher;
        this.properties = properties;
        this.licenses = licenses;
        this.users = users;
        this.ids = ids;
        this.clock = clock;
    }

    /** Pièce reçue, champs de texte déjà lus ; {@code content} en clair, jamais écrit ni journalisé tel quel. */
    record Upload(
            DriverDocumentType type, String documentNumber, LocalDate issuedOn, LocalDate expiresOn, byte[] content) {

        /** Ni le numéro de la pièce ni le contenu dans un journal. */
        @Override
        public String toString() {
            return "Upload[type=" + type + ", issuedOn=" + issuedOn + ", expiresOn=" + expiresOn + "]";
        }
    }

    /** Auteur d'un téléversement. */
    record Uploader(UUID userId, PlannedShiftAuthorRole role) {}

    /** Fichier d'une pièce, en clair ; {@code contentType} est le type reconnu à l'enregistrement. */
    record DocumentFile(String contentType, byte[] content) {

        /** Aucun contenu dans un journal. */
        @Override
        public String toString() {
            return "DocumentFile[contentType=" + contentType + "]";
        }
    }

    /*
     * noRollbackFor : un refus métier doit laisser la transaction validable, pour que ShiftIdempotency le mémorise.
     * Invariant à garder : aucune DriverException après la première écriture (replaceCurrent), sinon l'écriture
     * partielle serait validée.
     */
    @Transactional(noRollbackFor = DriverException.class)
    public DriverDocument upload(UUID driverId, Upload upload, Uploader uploader) {
        requireDriver(driverId);
        String contentType =
                DriverDocumentRules.contentType(upload.content(), properties.maxFileSize().toBytes());
        DriverDocumentRules.requireLicenseExpiry(upload.type(), upload.expiresOn());
        // Images ré-encodées sans métadonnées avant tout chiffrement ; les PDF sont gardés tels quels (à traiter).
        byte[] content = DriverDocumentImages.sanitize(
                contentType,
                upload.content(),
                properties.maxImagePixels(),
                properties.maxImageMemory().toBytes());

        UUID id = ids.newId();
        byte[] file = cipher.encrypt(content, fileContext(driverId, id));
        byte[] number = encryptNumber(upload.documentNumber(), driverId, id);
        Instant now = now();
        Row row = new Row(
                id,
                driverId,
                upload.type(),
                DriverDocumentStatus.CURRENT,
                number,
                upload.issuedOn(),
                upload.expiresOn(),
                contentType,
                content.length,
                uploader.userId(),
                uploader.role().name(),
                now);

        store.lockCurrent(driverId, upload.type());
        store.replaceCurrent(driverId, upload.type())
                .ifPresent(previous -> trace.record(Action.REPLACED, driverId, previous, uploader.userId(), now));
        store.insert(row, file);
        trace.record(Action.ADDED, driverId, id, uploader.userId(), now);
        if (upload.type() == DriverDocumentType.DRIVING_LICENSE) {
            licenses.licenseChanged(driverId, id);
        }
        return views(List.of(row)).get(0);
    }

    /**
     * Corrige les métadonnées d'une pièce, en vigueur ou remplacée ; le fichier ne change pas. Même invariant que
     * {@link #upload} pour {@code noRollbackFor} : aucune {@code DriverException} après la première écriture.
     */
    @Transactional(noRollbackFor = DriverException.class)
    public DriverDocument update(UUID driverId, UUID documentId, Changes changes, UUID authorId) {
        Row row = store.findForUpdate(driverId, documentId).orElseThrow(DriverDocumentService::unknownDocument);
        LocalDate issuedOn = changes.hasIssuedOn() ? changes.issuedOn() : row.issuedOn();
        LocalDate expiresOn = changes.hasExpiresOn() ? changes.expiresOn() : row.expiresOn();
        DriverDocumentRules.requireLicenseExpiry(row.type(), expiresOn);
        byte[] number =
                changes.hasNumber() ? encryptNumber(changes.number(), driverId, documentId) : row.documentNumber();

        Row updated = new Row(
                row.id(),
                row.driverId(),
                row.type(),
                row.status(),
                number,
                issuedOn,
                expiresOn,
                row.contentType(),
                row.sizeBytes(),
                row.uploadedByUserId(),
                row.uploadedByRole(),
                row.uploadedAt());
        store.updateMetadata(updated);
        trace.record(Action.UPDATED, driverId, documentId, authorId, now());
        if (row.type() == DriverDocumentType.DRIVING_LICENSE) {
            licenses.licenseChanged(driverId, documentId);
        }
        return views(List.of(updated)).get(0);
    }

    /**
     * Supprime définitivement la pièce et son fichier ; le journal garde qui, quand et quelle pièce. La suppression de
     * la pièce en vigueur ne remet pas en vigueur une pièce remplacée (le contrat ne le prévoit pas).
     */
    @Transactional(noRollbackFor = DriverException.class)
    public void delete(UUID driverId, UUID documentId, UUID authorId) {
        DriverDocumentType type =
                store.delete(driverId, documentId).orElseThrow(DriverDocumentService::unknownDocument);
        trace.record(Action.DELETED, driverId, documentId, authorId, now());
        if (type == DriverDocumentType.DRIVING_LICENSE) {
            licenses.licenseChanged(driverId, documentId);
        }
    }

    @Transactional
    public DriverDocumentPage list(
            UUID driverId,
            DriverDocumentType type,
            DriverDocumentStatus status,
            String cursor,
            Integer limit,
            UUID readerId) {
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw DriverException.invalid("limit", "Le paramètre limit doit être compris entre 1 et 100.");
        }
        DriverDocumentCursor after = DriverDocumentCursor.read(cursor);
        requireDriver(driverId);
        List<Row> rows = store.page(driverId, type, status, after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Row last = rows.get(size - 1);
            next = new DriverDocumentCursor(last.type(), last.uploadedAt(), last.id()).encode();
        }
        Instant now = now();
        if (rows.isEmpty()) {
            trace.record(Action.LISTED, driverId, null, readerId, now);
        }
        rows.forEach(row -> trace.record(Action.LISTED, driverId, row.id(), readerId, now));
        return new DriverDocumentPage(views(rows), next);
    }

    @Transactional
    public DriverDocument get(UUID driverId, UUID documentId, UUID readerId) {
        Row row = require(driverId, documentId);
        trace.record(Action.VIEWED, driverId, documentId, readerId, now());
        return views(List.of(row)).get(0);
    }

    /** Fichier déchiffré d'une pièce, en vigueur ou remplacée ; rien n'est rendu si la lecture n'est pas journalisée. */
    @Transactional
    public DocumentFile file(UUID driverId, UUID documentId, UUID readerId) {
        Row row = require(driverId, documentId);
        byte[] content = cipher.decrypt(store.file(documentId), fileContext(driverId, documentId));
        trace.record(Action.DOWNLOADED, driverId, documentId, readerId, now());
        return new DocumentFile(row.contentType(), content);
    }

    private Row require(UUID driverId, UUID documentId) {
        return store.find(driverId, documentId).orElseThrow(DriverDocumentService::unknownDocument);
    }

    private static DriverException unknownDocument() {
        return new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Pièce inconnue pour ce chauffeur.");
    }

    private byte[] encryptNumber(String number, UUID driverId, UUID documentId) {
        return number == null
                ? null
                : cipher.encrypt(number.getBytes(StandardCharsets.UTF_8), numberContext(driverId, documentId));
    }

    private void requireDriver(UUID driverId) {
        if (!users.isDriverAccount(driverId)) {
            throw new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Chauffeur inconnu.");
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private List<DriverDocument> views(List<Row> rows) {
        Map<UUID, DirectoryUser> authors = users
                .findAllById(rows.stream().map(Row::uploadedByUserId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(DirectoryUser::id, Function.identity()));
        return rows.stream().map(row -> view(row, authors.get(row.uploadedByUserId()))).toList();
    }

    private DriverDocument view(Row row, DirectoryUser author) {
        String number = row.documentNumber() == null
                ? null
                : new String(
                        cipher.decrypt(row.documentNumber(), numberContext(row.driverId(), row.id())),
                        StandardCharsets.UTF_8);
        return new DriverDocument(
                row.id(),
                row.driverId(),
                row.type(),
                row.status(),
                number,
                row.issuedOn(),
                row.expiresOn(),
                row.contentType(),
                row.sizeBytes(),
                new Actor(
                        row.uploadedByUserId(),
                        row.uploadedByRole(),
                        author == null ? null : PlannedShiftRules.authorName(author)),
                row.uploadedAt());
    }

    static String fileContext(UUID driverId, UUID documentId) {
        return "driver-document-file:" + driverId + ":" + documentId;
    }

    static String numberContext(UUID driverId, UUID documentId) {
        return "driver-document-number:" + driverId + ":" + documentId;
    }
}
