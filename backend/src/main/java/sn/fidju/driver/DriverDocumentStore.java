package sn.fidju.driver;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Tables {@code driver_documents} et {@code driver_document_files} (migration V62). Ne voit que des chiffrés. */
@Repository
class DriverDocumentStore {

    /** Fiche d'une pièce, sans son fichier ; {@code documentNumber} chiffré ou {@code null}. */
    record Row(
            UUID id,
            UUID driverId,
            DriverDocumentType type,
            DriverDocumentStatus status,
            byte[] documentNumber,
            LocalDate issuedOn,
            LocalDate expiresOn,
            String contentType,
            long sizeBytes,
            UUID uploadedByUserId,
            String uploadedByRole,
            Instant uploadedAt) {}

    /** Permis en vigueur d'un chauffeur, réduit à ce que demande l'alerte d'expiration. */
    record CurrentLicense(UUID driverId, UUID driverDocumentId, LocalDate expiresOn) {}

    private static final String CURRENT_LICENSES = "SELECT driver_id, id, expires_on FROM fidju.driver_documents"
            + " WHERE type = 'DRIVING_LICENSE' AND status = 'CURRENT'";

    private static final RowMapper<CurrentLicense> LICENSE = (rs, index) -> new CurrentLicense(
            rs.getObject("driver_id", UUID.class),
            rs.getObject("id", UUID.class),
            rs.getObject("expires_on", LocalDate.class));

    private static final String COLUMNS = "id, driver_id, type, status, document_number, issued_on, expires_on,"
            + " content_type, size_bytes, uploaded_by_user_id, uploaded_by_role, uploaded_at";

    /** Rang de tri d'un type : l'ordre des constantes de {@link DriverDocumentType}. */
    private static final String TYPE_RANK = "array_position(ARRAY['ID_CARD','DRIVING_LICENSE','PHOTO']::varchar[], type)";

    private static final RowMapper<Row> ROW = DriverDocumentStore::row;

    private final NamedParameterJdbcTemplate jdbc;

    DriverDocumentStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Verrou de transaction sur la pièce en vigueur d'un type : deux téléversements simultanés se suivent. */
    void lockCurrent(UUID driverId, DriverDocumentType type) {
        jdbc.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))",
                new MapSqlParameterSource("key", "driver-document:" + driverId + ":" + type.name()),
                rs -> {});
    }

    /** Passe {@code REPLACED} la pièce en vigueur du type et rend son identifiant, s'il y en a une. */
    Optional<UUID> replaceCurrent(UUID driverId, DriverDocumentType type) {
        return jdbc
                .queryForList(
                        "UPDATE fidju.driver_documents SET status = 'REPLACED'"
                                + " WHERE driver_id = :driverId AND type = :type AND status = 'CURRENT' RETURNING id",
                        new MapSqlParameterSource("driverId", driverId).addValue("type", type.name()),
                        UUID.class)
                .stream()
                .findFirst();
    }

    void insert(Row row, byte[] encryptedFile) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("id", row.id())
                .addValue("driverId", row.driverId())
                .addValue("type", row.type().name())
                .addValue("status", row.status().name())
                .addValue("documentNumber", row.documentNumber(), Types.BINARY)
                .addValue("issuedOn", row.issuedOn(), Types.DATE)
                .addValue("expiresOn", row.expiresOn(), Types.DATE)
                .addValue("contentType", row.contentType())
                .addValue("sizeBytes", row.sizeBytes())
                .addValue("uploadedByUserId", row.uploadedByUserId())
                .addValue("uploadedByRole", row.uploadedByRole())
                .addValue("uploadedAt", row.uploadedAt().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("content", encryptedFile, Types.BINARY);
        jdbc.update(
                "INSERT INTO fidju.driver_documents (" + COLUMNS + ") VALUES (:id, :driverId, :type, :status,"
                        + " :documentNumber, :issuedOn, :expiresOn, :contentType, :sizeBytes, :uploadedByUserId,"
                        + " :uploadedByRole, :uploadedAt)",
                parameters);
        jdbc.update(
                "INSERT INTO fidju.driver_document_files (document_id, content) VALUES (:id, :content)", parameters);
    }

    /** La pièce, seulement si elle appartient à ce chauffeur. */
    Optional<Row> find(UUID driverId, UUID documentId) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM fidju.driver_documents WHERE id = :id AND driver_id = :driverId",
                        new MapSqlParameterSource("id", documentId).addValue("driverId", driverId),
                        ROW)
                .stream()
                .findFirst();
    }

    /**
     * Comme {@link #find}, la fiche restant verrouillée jusqu'à la fin de la transaction : une correction part de l'état
     * courant, même face à une autre correction, un remplacement ou une suppression simultanés.
     */
    Optional<Row> findForUpdate(UUID driverId, UUID documentId) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS
                                + " FROM fidju.driver_documents WHERE id = :id AND driver_id = :driverId FOR UPDATE",
                        new MapSqlParameterSource("id", documentId).addValue("driverId", driverId),
                        ROW)
                .stream()
                .findFirst();
    }

    /** Écrit les seules métadonnées corrigeables : numéro (chiffré), dates de délivrance et d'expiration. */
    void updateMetadata(Row row) {
        jdbc.update(
                "UPDATE fidju.driver_documents SET document_number = :documentNumber, issued_on = :issuedOn,"
                        + " expires_on = :expiresOn WHERE id = :id AND driver_id = :driverId",
                new MapSqlParameterSource()
                        .addValue("id", row.id())
                        .addValue("driverId", row.driverId())
                        .addValue("documentNumber", row.documentNumber(), Types.BINARY)
                        .addValue("issuedOn", row.issuedOn(), Types.DATE)
                        .addValue("expiresOn", row.expiresOn(), Types.DATE));
    }

    /**
     * Supprime définitivement la pièce de ce chauffeur, son fichier avec elle (clé étrangère en cascade), et rend son
     * type ; vide si ce chauffeur n'a pas cette pièce.
     */
    Optional<DriverDocumentType> delete(UUID driverId, UUID documentId) {
        return jdbc
                .queryForList(
                        "DELETE FROM fidju.driver_documents WHERE id = :id AND driver_id = :driverId RETURNING type",
                        new MapSqlParameterSource("id", documentId).addValue("driverId", driverId),
                        String.class)
                .stream()
                .map(DriverDocumentType::valueOf)
                .findFirst();
    }

    /** Fichier chiffré d'une pièce ; à n'appeler qu'après {@link #find}, qui vérifie son chauffeur. */
    byte[] file(UUID documentId) {
        return jdbc.queryForObject(
                "SELECT content FROM fidju.driver_document_files WHERE document_id = :id",
                new MapSqlParameterSource("id", documentId),
                byte[].class);
    }

    /** Permis en vigueur du chauffeur, s'il en a un. */
    Optional<CurrentLicense> currentLicense(UUID driverId) {
        return jdbc
                .query(
                        CURRENT_LICENSES + " AND driver_id = :driverId",
                        new MapSqlParameterSource("driverId", driverId),
                        LICENSE)
                .stream()
                .findFirst();
    }

    /** Permis en vigueur de tous les chauffeurs, dans l'ordre des chauffeurs. */
    List<CurrentLicense> currentLicenses() {
        return jdbc.query(CURRENT_LICENSES + " ORDER BY driver_id", LICENSE);
    }

    /** Pièces d'un chauffeur, par type puis date de téléversement décroissante, après {@code after}. */
    List<Row> page(
            UUID driverId,
            DriverDocumentType type,
            DriverDocumentStatus status,
            DriverDocumentCursor after,
            int limit) {
        StringBuilder sql = new StringBuilder("SELECT ")
                .append(COLUMNS)
                .append(" FROM fidju.driver_documents WHERE driver_id = :driverId");
        MapSqlParameterSource parameters = new MapSqlParameterSource("driverId", driverId).addValue("limit", limit);
        if (type != null) {
            sql.append(" AND type = :type");
            parameters.addValue("type", type.name());
        }
        if (status != null) {
            sql.append(" AND status = :status");
            parameters.addValue("status", status.name());
        }
        if (after != null) {
            sql.append(" AND (" + TYPE_RANK + " > :rank OR (" + TYPE_RANK + " = :rank"
                    + " AND (uploaded_at, id) < (:uploadedAt, :id)))");
            parameters
                    .addValue("rank", after.type().ordinal() + 1)
                    .addValue("uploadedAt", after.uploadedAt().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                    .addValue("id", after.id());
        }
        sql.append(" ORDER BY " + TYPE_RANK + ", uploaded_at DESC, id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), parameters, ROW);
    }

    private static Row row(ResultSet rs, int index) throws SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getObject("driver_id", UUID.class),
                DriverDocumentType.valueOf(rs.getString("type")),
                DriverDocumentStatus.valueOf(rs.getString("status")),
                rs.getBytes("document_number"),
                rs.getObject("issued_on", LocalDate.class),
                rs.getObject("expires_on", LocalDate.class),
                rs.getString("content_type"),
                rs.getLong("size_bytes"),
                rs.getObject("uploaded_by_user_id", UUID.class),
                rs.getString("uploaded_by_role"),
                rs.getObject("uploaded_at", OffsetDateTime.class).toInstant());
    }
}
