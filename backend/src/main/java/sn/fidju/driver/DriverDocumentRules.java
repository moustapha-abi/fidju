package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

/** Contrôles d'une pièce (schémas {@code DriverDocumentUpload} et {@code DriverDocumentUpdate}). */
final class DriverDocumentRules {

    /** {@code maxLength} de {@code documentNumber} au contrat. */
    static final int MAX_NUMBER_LENGTH = 50;

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};

    private DriverDocumentRules() {}

    /**
     * Format d'après les premiers octets du fichier, jamais d'après le type ou le nom annoncés par le client.
     *
     * @throws DriverException {@code DOCUMENT_FILE_INVALID} si le fichier est vide, trop gros ou d'un autre format
     */
    static String contentType(byte[] content, long maxBytes) {
        if (content.length == 0) {
            throw fileInvalid("Fichier vide.");
        }
        if (content.length > maxBytes) {
            throw fileTooLarge();
        }
        if (startsWith(content, JPEG)) {
            return "image/jpeg";
        }
        if (startsWith(content, PNG)) {
            return "image/png";
        }
        if (startsWith(content, PDF)) {
            return "application/pdf";
        }
        throw fileInvalid("Format de fichier non accepté : JPEG, PNG ou PDF.");
    }

    static DriverException fileTooLarge() {
        return fileInvalid("Fichier trop volumineux.");
    }

    static DriverException fileInvalid(String detail) {
        return new DriverException(DriverErrorCode.DOCUMENT_FILE_INVALID, detail);
    }

    private static boolean startsWith(byte[] content, byte[] signature) {
        return content.length >= signature.length
                && Arrays.equals(content, 0, signature.length, signature, 0, signature.length);
    }

    static DriverDocumentType type(String value) {
        for (DriverDocumentType type : DriverDocumentType.values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        throw DriverException.invalid("type", "Le champ type est absent ou inconnu.");
    }

    /** Numéro sans espaces de bord ; {@code null} s'il est absent ou vide. */
    static String number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String number = value.strip();
        if (number.codePointCount(0, number.length()) > MAX_NUMBER_LENGTH || number.indexOf('\0') >= 0) {
            throw DriverException.invalid("documentNumber", "Le champ documentNumber est invalide (50 caractères au plus).");
        }
        return number;
    }

    /** Date {@code AAAA-MM-JJ} ; {@code null} si le champ est absent ou vide. */
    static LocalDate date(String field, String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() >= 1 && date.getYear() <= 9999) {
                return date;
            }
        } catch (DateTimeParseException e) {
            // Même refus que pour une année hors des quatre chiffres.
        }
        throw DriverException.invalid(field, "Le champ " + field + " doit être une date AAAA-MM-JJ.");
    }

    /**
     * Correction demandée (schéma {@code DriverDocumentUpdate}). Un champ absent reste inchangé ; présent à
     * {@code null}, il est effacé.
     */
    record Changes(
            boolean hasNumber,
            String number,
            boolean hasIssuedOn,
            LocalDate issuedOn,
            boolean hasExpiresOn,
            LocalDate expiresOn) {

        /** Sans le numéro de la pièce. */
        @Override
        public String toString() {
            return "Changes[hasNumber=" + hasNumber + ", hasIssuedOn=" + hasIssuedOn + ", hasExpiresOn="
                    + hasExpiresOn + "]";
        }
    }

    /**
     * Corps d'{@code updateDriverDocument}. Les champs hors du schéma sont ignorés ; un corps sans aucun des trois champs
     * est refusé ({@code minProperties: 1}). Mêmes règles de numéro et de date qu'au téléversement.
     */
    static Changes changes(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw DriverException.invalid(null, "Corps de requête absent ou illisible : un objet JSON est attendu.");
        }
        boolean hasNumber = body.has("documentNumber");
        boolean hasIssuedOn = body.has("issuedOn");
        boolean hasExpiresOn = body.has("expiresOn");
        if (!(hasNumber || hasIssuedOn || hasExpiresOn)) {
            throw DriverException.invalid(null, "Aucun champ à modifier.");
        }
        return new Changes(
                hasNumber,
                number(text(body, "documentNumber")),
                hasIssuedOn,
                jsonDate(body, "issuedOn"),
                hasExpiresOn,
                jsonDate(body, "expiresOn"));
    }

    /** Texte du champ ; {@code null} s'il est absent ou à {@code null}. */
    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw DriverException.invalid(field, "Le champ " + field + " n'a pas le type attendu.");
        }
        return value.textValue();
    }

    /** En JSON, seul {@code null} efface une date : une chaîne vide n'est pas une date. */
    private static LocalDate jsonDate(JsonNode body, String field) {
        String value = text(body, field);
        if (value != null && value.isEmpty()) {
            throw DriverException.invalid(field, "Le champ " + field + " doit être une date AAAA-MM-JJ.");
        }
        return date(field, value);
    }

    static void requireLicenseExpiry(DriverDocumentType type, LocalDate expiresOn) {
        if (type == DriverDocumentType.DRIVING_LICENSE && expiresOn == null) {
            throw new DriverException(
                    DriverErrorCode.DOCUMENT_EXPIRY_REQUIRED, "Le permis de conduire exige une date d'expiration.");
        }
    }
}
