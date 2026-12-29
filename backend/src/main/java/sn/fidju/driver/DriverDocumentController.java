package sn.fidju.driver;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import sn.fidju.driver.DriverDocumentService.DocumentFile;
import sn.fidju.driver.DriverDocumentService.Upload;
import sn.fidju.driver.DriverDocumentService.Uploader;
import sn.fidju.driver.DriverDocumentViews.DriverDocument;
import sn.fidju.driver.DriverDocumentViews.DriverDocumentPage;

/**
 * Routes du dossier chauffeur (L1-DRV-03) : {@code uploadDriverDocument}, {@code listDriverDocuments},
 * {@code getDriverDocument} et {@code downloadDriverDocumentFile}, réservées à {@code FLEET_MANAGER} et {@code ADMIN}
 * ({@code x-roles} du contrat).
 *
 * <p>Avec {@code Idempotency-Key}, la réponse mémorisée du téléversement, qui porte le numéro de la pièce, est chiffrée
 * ({@link ShiftIdempotency.BodyProtection}).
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
        String context = "driver-document-response:" + uploader.userId() + ":" + idempotencyKey;
        return idempotency.execute(
                new ShiftIdempotency.Call(
                        uploader.userId(),
                        idempotencyKey,
                        "uploadDriverDocument",
                        fingerprint(driverId, upload),
                        HttpStatus.CREATED.value(),
                        instance),
                () -> documents.upload(driverId, upload, uploader),
                new ShiftIdempotency.BodyProtection() {
                    @Override
                    public String seal(String body) {
                        return cipher.encryptText(body, context);
                    }

                    @Override
                    public String open(String stored) {
                        return cipher.decryptText(stored, context);
                    }
                });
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
            return mapper.writeValueAsString(fingerprint);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("Empreinte de la requête non calculable.", e);
        }
    }
}
