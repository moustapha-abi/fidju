package sn.fidju.notification;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Code de connexion à usage unique à transmettre par SMS (L1-ACC-01) : de 4 à 8 chiffres, comme le motif du champ
 * {@code OtpVerification.code} du contrat.
 *
 * <p>Secret : {@link #toString()} ne le montre jamais. Le code ne s'obtient que par {@link #digits()}, que seule une
 * implémentation réelle de {@link SmsGateway} appelle pour composer le SMS.
 */
public final class LoginCode {

    private static final Pattern DIGITS = Pattern.compile("[0-9]{4,8}");

    private final String digits;

    /**
     * @throws IllegalArgumentException hors du motif ; le message ne reprend pas la valeur reçue
     */
    public LoginCode(String digits) {
        Objects.requireNonNull(digits, "digits");
        if (!DIGITS.matcher(digits).matches()) {
            throw new IllegalArgumentException("Code de connexion attendu : de 4 à 8 chiffres.");
        }
        this.digits = digits;
    }

    /** Chiffres du code, à ne jamais journaliser. */
    public String digits() {
        return digits;
    }

    /** Jamais le code. */
    @Override
    public String toString() {
        return "LoginCode[masqué]";
    }
}
