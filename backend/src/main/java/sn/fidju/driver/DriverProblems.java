package sn.fidju.driver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import sn.fidju.driver.ShiftWavePayments.PendingWaveRide;

/**
 * Corps d'erreur du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le champ
 * {@code code} du contrat (schéma {@code Problem}). Le champ {@code detail} est toujours un texte fixe du module.
 */
final class DriverProblems {

    static final String TYPE_BASE = "https://fidju.sn/problems/";

    private DriverProblems() {}

    static Map<String, Object> body(DriverErrorCode code, String detail, String field, String instance) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title());
        body.put("status", code.httpStatus());
        body.put("detail", detail);
        body.put("instance", instance);
        body.put("code", code.name());
        if (code == DriverErrorCode.VALIDATION_ERROR && field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return body;
    }

    /**
     * Corps d'une exception du module ; {@code pendingWaveRides} (schéma {@code ShiftCloseProblem}) seulement pour
     * {@code WAVE_PAYMENT_PENDING} : l'identifiant, le montant dû et l'échéance de chaque course, rien du passager.
     */
    static Map<String, Object> body(DriverException e, String instance) {
        Map<String, Object> body = body(e.code(), e.getMessage(), e.field(), instance);
        if (e.code() == DriverErrorCode.WAVE_PAYMENT_PENDING) {
            List<Map<String, Object>> rides = new ArrayList<>();
            for (PendingWaveRide ride : e.pendingWaveRides()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("rideId", ride.rideId().toString());
                item.put("amountDueXof", ride.amountDueXof());
                item.put(
                        "mobilePaymentDeadlineAt",
                        ride.mobilePaymentDeadlineAt() == null ? null : ride.mobilePaymentDeadlineAt().toString());
                rides.add(item);
            }
            body.put("pendingWaveRides", rides);
        }
        return body;
    }

    static MediaType contentType(int status) {
        return status >= 400 ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
    }
}
