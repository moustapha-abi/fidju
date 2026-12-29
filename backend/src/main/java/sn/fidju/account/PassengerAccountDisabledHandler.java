package sn.fidju.account;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Refus de {@link ActivePassengerLock}, quelle que soit la route : même code que la sécurité du cœur. */
@RestControllerAdvice
class PassengerAccountDisabledHandler {

    @ExceptionHandler(PassengerAccountDisabledException.class)
    ResponseEntity<Map<String, Object>> disabled(PassengerAccountDisabledException e, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", AccountException.TYPE_BASE + "account-disabled");
        body.put("title", "Compte désactivé");
        body.put("status", 403);
        body.put("detail", e.getMessage());
        body.put("instance", request.getRequestURI());
        body.put("code", "ACCOUNT_DISABLED");
        return ResponseEntity.status(403).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
