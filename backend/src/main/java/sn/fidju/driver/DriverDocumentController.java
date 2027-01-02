package sn.fidju.driver;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import sn.fidju.driver.DriverDocumentRules.Changes;
import sn.fidju.driver.DriverDocumentService.DocumentFile;
import sn.fidju.driver.DriverDocumentService.Upload;
import sn.fidju.driver.DriverDocumentService.Uploader;
import sn.fidju.driver.DriverDocumentViews.DriverDocument;
import sn.fidju.driver.DriverDocumentViews.DriverDocumentPage;

/**
 * Routes du dossier chauffeur (L1-DRV-03) : {@code uploadDriverDocument}, {@code listDriverDocuments},
 * {@code getDriverDocument}, {@code updateDriverDocument}, {@code deleteDriverDocument} et
 * {@code downloadDriverDocumentFile}, réservées à {@code FLEET_MANAGER} et {@code ADMIN} ({@code x-roles} du contrat).
 *
 * <p>Avec {@code Idempotency-Key}, les réponses mémorisées du téléversement et de la correction, qui portent le numéro de
 * la pièce, sont chiffrées ({@link ShiftIdempotency.BodyProtection}).
 *
 * <p>Les images sont traitées une à la fois ({@link DriverDocumentImageGate}). L'attente se fait ici, avant la
 * transaction : une requête en file ne retient ni connexion à la base ni verrou, et son expiration n'écrit rien.
 */
@RestController
class DriverDocumentController {

    private static final String DOCUMENTS = "/api/v1/drivers/{driverId}/documents";

    private final DriverDocumentService documents;
    private final DriverDocumentCipher cipher;
    private final ShiftIdempotency idempotency;
    private final DriverDocumentImageGate imageGate;
    private final ObjectMapper mapper;

    DriverDocumentController(
            DriverDocumentService documents,
            DriverDocumentCipher cipher,
            ShiftIdempotency idempotency,
            DriverDocumentImageGate imageGate,
            ObjectMapper mapper) {
        this.documents = documents;
        this.cipher = cipher;
        this.idempotency = idempotency;
        this.imageGate = imageGate;
        this.mapper = mapper;
    }

    @GetMapping(DOCUMENTS)
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public DriverDocumentPage listDriverDocuments(
            @PathVariable("driverId") UUID driverId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "type", required = false) DriverDocumentType type,
            @RequestParam(name = "status", required = false) DriverDocumentStatus status) {
        return documents.list(driverId, type, status, cursor, limit, DriverActor.requiredUserId());
    }

    @GetMapping(DOCUMENTS + "/{documentId}")
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public DriverDocument getDriverDocument(
            @PathVariable("driverId") UUID driverId, @PathVariable("documentId") UUID documentId) {
        return documents.get(driverId, documentId, DriverActor.requiredUserId());
    }

    /** {@code updateDriverDocument} : 200 et la pièce ; seuls les champs présents sont modifiés. */
    @PatchMapping(DOCUMENTS + "/{documentId}")
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public ResponseEntity<?> updateDriverDocument(
            @PathVariable("driverId") UUID driverId,
            @PathVariable("documentId") UUID documentId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest http) {
        UUID authorId = DriverActor.requiredUserId();
        Changes changes = DriverDocumentRules.changes(body);
        if (idempotencyKey == null) {
            return ResponseEntity.ok(documents.update(driverId, documentId, changes, authorId));
        }
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        authorId,
                        idempotencyKey,
                        "updateDriverDocument",
                        fingerprint(driverId, documentId, changes),
                        HttpStatus.OK.value(),
                        http.getRequestURI()),
                () -> documents.update(driverId, documentId, changes, authorId),
                protection(authorId, idempotencyKey));
    }

    /** {@code deleteDriverDocument} : 204 sans corps. */
    @DeleteMapping(DOCUMENTS + "/{documentId}")
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public ResponseEntity<?> deleteDriverDocument(
            @PathVariable("driverId") UUID driverId,
            @PathVariable("documentId") UUID documentId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            HttpServletRequest http) {
        UUID authorId = DriverActor.requiredUserId();
        if (idempotencyKey == null) {
            documents.delete(driverId, documentId, authorId);
            return ResponseEntity.noContent().build();
        }
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        authorId,
                        idempotencyKey,
                        "deleteDriverDocument",
                        deletionFingerprint(driverId, documentId),
                        HttpStatus.NO_CONTENT.value(),
                        http.getRequestURI()),
                () -> {
                    documents.delete(driverId, documentId, authorId);
                    return null;
                });
    }

    /** Le contrat impose {@code Cache-Control: no-store} et le type de la pièce (JPEG, PNG ou PDF). */
    @GetMapping(DOCUMENTS + "/{documentId}/file")
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public ResponseEntity<byte[]> downloadDriverDocumentFile(
            @PathVariable("driverId") UUID driverId, @PathVariable("documentId") UUID documentId) {
        DocumentFile file = documents.file(driverId, documentId, DriverActor.requiredUserId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    @PostMapping(DOCUMENTS)
    @PreAuthorize(PlannedShiftController.MANAGE_ROLES)
    public ResponseEntity<?> uploadDriverDocument(
            @PathVariable("driverId") UUID driverId,
            @RequestHeader(name = ShiftController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestParam(name = "file", required = false) MultipartFile file,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "documentNumber", required = false) String documentNumber,
            @RequestParam(name = "issuedOn", required = false) String issuedOn,
            @RequestParam(name = "expiresOn", required = false) String expiresOn,
            HttpServletRequest http) {
        Uploader uploader = new Uploader(
                DriverActor.requiredUserId(), PlannedShiftAuthorRole.of(DriverActor.currentAuthorities()));
        if (file == null) {
            throw DriverException.invalid("file", "Le champ file est obligatoire (multipart/form-data).");
        }
        Upload upload = new Upload(
                DriverDocumentRules.type(type),
                DriverDocumentRules.number(documentNumber),
                DriverDocumentRules.date("issuedOn", issuedOn),
                DriverDocumentRules.date("expiresOn", expiresOn),
                content(file));
        if (!DriverDocumentImages.isImage(upload.content())) {
            return store(driverId, upload, uploader, idempotencyKey, http.getRequestURI());
        }
        return imageGate.run(() -> store(driverId, upload, uploader, idempotencyKey, http.getRequestURI()));
    }

    private ResponseEntity<?> store(
            UUID driverId, Upload upload, Uploader uploader, UUID idempotencyKey, String instance) {
        if (idempotencyKey == null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(documents.upload(driverId, upload, uploader));
        }
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        uploader.userId(),
                        idempotencyKey,
                        "uploadDriverDocument",
                        fingerprint(driverId, upload),
                        HttpStatus.CREATED.value(),
                        instance),
                () -> documents.upload(driverId, upload, uploader),
                protection(uploader.userId(), idempotencyKey));
    }

    private ShiftIdempotency.BodyProtection protection(UUID userId, UUID idempotencyKey) {
        String context = "driver-document-response:" + userId + ":" + idempotencyKey;
        return new ShiftIdempotency.BodyProtection() {
            @Override
            public String seal(String body) {
                return cipher.encryptText(body, context);
            }

            @Override
            public String open(String stored) {
                return cipher.decryptText(stored, context);
            }
        };
    }

    /**
     * Chemin et champs présents ; un champ présent à {@code null} (liste d'une valeur nulle) diffère d'un champ absent.
     * Seul le SHA-256 de ce texte est gardé. Le numéro n'y entre que par son empreinte à clé secrète
     * ({@link DriverDocumentCipher#keyedHash}) : l'empreinte conservée ne permet pas de le retrouver sans la clé.
     */
    private String fingerprint(UUID driverId, UUID documentId, Changes changes) {
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("driverId", driverId);
        fingerprint.put("documentId", documentId);
        if (changes.hasNumber()) {
            String number = changes.number();
            fingerprint.put("documentNumber", Arrays.asList(number == null ? null : cipher.keyedHash(number)));
        }
        if (changes.hasIssuedOn()) {
            fingerprint.put("issuedOn", String.valueOf(changes.issuedOn()));
        }
        if (changes.hasExpiresOn()) {
            fingerprint.put("expiresOn", String.valueOf(changes.expiresOn()));
        }
        return json(fingerprint);
    }

    private String deletionFingerprint(UUID driverId, UUID documentId) {
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("driverId", driverId);
        fingerprint.put("documentId", documentId);
        return json(fingerprint);
    }

    private String json(Map<String, Object> fingerprint) {
        try {
            return mapper.writeValueAsString(fingerprint);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }

    private static byte[] content(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new MultipartException("Fichier reçu illisible.", e);
        }
    }

    /** Champs de la requête et empreinte du fichier ; seul le SHA-256 de ce texte est gardé. */
    private String fingerprint(UUID driverId, Upload upload) {
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("driverId", driverId);
        fingerprint.put("type", upload.type());
        fingerprint.put("documentNumber", upload.documentNumber());
        fingerprint.put("issuedOn", String.valueOf(upload.issuedOn()));
        fingerprint.put("expiresOn", String.valueOf(upload.expiresOn()));
        try {
            fingerprint.put(
                    "file",
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(upload.content())));
            return json(fingerprint);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }
}
