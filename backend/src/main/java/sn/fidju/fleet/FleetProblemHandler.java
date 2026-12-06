package sn.fidju.fleet;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat (schéma {@code Problem}).
 *
 * <p>Le champ {@code detail} est un texte fixe, rédigé par le module : jamais le message d'une exception technique,
 * qui pourrait recopier une valeur reçue (IMEI, numéro de SIM). Rien n'est journalisé ici.
 *
 * <p>Les refus d'accès (401, 403) ne passent pas par ici : ils sont rendus par la sécurité du cœur
 * ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(
        assignableTypes = {
            VehicleController.class,
            TabletController.class,
            MaintenancePlanController.class,
            MaintenanceRecordController.class,
            OdometerReadingController.class
        })
class FleetProblemHandler {

    static final String PROBLEM_TYPE_BASE = "https://fidju.sn/problems/";

    @ExceptionHandler(FleetException.class)
    public ResponseEntity<Map<String, Object>> fleetError(FleetException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (texte à la place d'un nombre, statut inconnu…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(FleetErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /**
     * Paramètre de chemin, de requête ou d'en-tête d'un type invalide. Un identifiant de chemin qui n'est pas un UUID
     * ne désigne aucune ressource : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(FleetErrorCode.RESOURCE_NOT_FOUND, "Ressource inconnue.", null, request);
        }
        return problem(
                FleetErrorCode.VALIDATION_ERROR, "Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                FleetErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            FleetErrorCode code, String detail, String field, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(code.httpStatus());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", PROBLEM_TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", title(code));
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", code.name());
        if (code == FleetErrorCode.VALIDATION_ERROR && field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    private static String title(FleetErrorCode code) {
        return switch (code) {
            case VALIDATION_ERROR -> "Requête invalide";
            case RESOURCE_NOT_FOUND -> "Ressource introuvable";
            case VEHICLE_PLATE_ALREADY_EXISTS -> "Immatriculation déjà enregistrée";
            case TABLET_IMEI_ALREADY_EXISTS -> "IMEI déjà enregistré";
            case TABLET_ALREADY_ASSOCIATED -> "Tablette déjà associée";
            case TABLET_REVOKED_NOT_ASSIGNABLE -> "Tablette révoquée";
            case VEHICLE_IN_SHIFT -> "Véhicule en service";
            case VEHICLE_NOT_AVAILABLE -> "Véhicule non disponible";
            case MAINTENANCE_PLAN_NOT_APPLICABLE -> "Plan d'entretien non applicable";
            case ODOMETER_READING_ALREADY_INVALIDATED -> "Relevé déjà invalidé";
            case ODOMETER_INVALID -> "Kilométrage invalide";
            case ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION -> "Date du relevé antérieure à la création du véhicule";
        };
    }

    /** Chemin du champ en notation pointée ({@code FieldError.field} du contrat), ou {@code null} s'il est inconnu. */
    static String path(JsonMappingException e) {
        StringBuilder path = new StringBuilder();
        for (JsonMappingException.Reference reference : e.getPath()) {
            if (reference.getFieldName() != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(reference.getFieldName());
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.isEmpty() ? null : path.toString();
    }
}
