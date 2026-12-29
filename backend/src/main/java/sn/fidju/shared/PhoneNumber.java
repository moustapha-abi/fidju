package sn.fidju.shared;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Numéro de téléphone sénégalais au format E.164 (schéma {@code PhoneNumber} du contrat : {@code +221} suivi de
 * 9 chiffres).
 *
 * <p>Donnée personnelle : {@link #toString()} renvoie la forme masquée ({@link #masked()}), pour qu'un numéro écrit
 * par mégarde dans un journal ou un message d'erreur ne s'y trouve jamais en clair. Le numéro complet ne s'obtient
 * que par {@link #value()}. Les journaux ne montrent que l'indicatif +221 (le même pour tous) et les deux derniers
 * chiffres, jamais le préfixe de l'opérateur (ADR 0062, décision 4).
 */
public final class PhoneNumber {

    private static final Pattern FORMAT = Pattern.compile("\\+221[0-9]{9}");
    private static final int COUNTRY_CODE_LENGTH = 4; // « +221 », identique pour tous les numéros
    private static final int OPERATOR_PREFIX_LENGTH = 2; // chiffres qui révèlent l'opérateur (« 77 », « 78 », « 70 »...)
    private static final int VISIBLE_SUFFIX = 2;

    private final String value;

    private PhoneNumber(String value) {
        this.value = value;
    }

    /**
     * @throws IllegalArgumentException hors du format du contrat ; le message ne reprend pas la valeur reçue
     */
    public static PhoneNumber of(String value) {
        if (!isValid(value)) {
            throw new IllegalArgumentException("Numéro de téléphone attendu au format +221 suivi de 9 chiffres.");
        }
        return new PhoneNumber(value);
    }

    /** Vrai si la valeur suit le format du contrat. */
    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    /** Numéro complet, à ne jamais journaliser. */
    public String value() {
        return value;
    }

    /**
     * Forme masquée pour les journaux : l'indicatif +221 et les deux derniers chiffres seulement (« +221*******67 »).
     * Le préfixe de l'opérateur n'y figure pas (ADR 0062, décision 4). C'est aussi la forme de {@link #toString()}.
     */
    public String masked() {
        int hidden = value.length() - COUNTRY_CODE_LENGTH - VISIBLE_SUFFIX;
        return value.substring(0, COUNTRY_CODE_LENGTH) + "*".repeat(hidden) + value.substring(value.length() - VISIBLE_SUFFIX);
    }

    /**
     * Forme de la seule trace d'audit des numéros d'escalade de sécurité (« +22177*****67 ») : l'indicatif, les deux
     * chiffres de l'opérateur et les deux derniers chiffres, comme le décrit le contrat d'API
     * ({@code updateSafetySettings}) et comme les lignes déjà écrites, qui doivent rester comparables.
     *
     * <p>Ces numéros sont ceux du personnel d'escalade, pas ceux de passagers. À n'employer nulle part ailleurs :
     * ni journal applicatif, ni message d'erreur, ni métrique ; ceux-là utilisent {@link #masked()}.
     */
    public String escalationAuditMasked() {
        int visiblePrefix = COUNTRY_CODE_LENGTH + OPERATOR_PREFIX_LENGTH;
        int hidden = value.length() - visiblePrefix - VISIBLE_SUFFIX;
        return value.substring(0, visiblePrefix) + "*".repeat(hidden) + value.substring(value.length() - VISIBLE_SUFFIX);
    }

    /**
     * Forme affichée au suivi des suppressions de compte (« +221 77 *** ** 67 »), telle que la décrit le contrat d'API
     * ({@code AccountDeletionRequest.phoneNumberMasked}). Réservée à cette réponse : ni journal applicatif, ni message
     * d'erreur, ni métrique ; ceux-là utilisent {@link #masked()}.
     */
    public String backOfficeMasked() {
        int operatorEnd = COUNTRY_CODE_LENGTH + OPERATOR_PREFIX_LENGTH;
        return value.substring(0, COUNTRY_CODE_LENGTH) + " " + value.substring(COUNTRY_CODE_LENGTH, operatorEnd)
                + " *** ** " + value.substring(value.length() - VISIBLE_SUFFIX);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PhoneNumber phone && value.equals(phone.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    /** Forme masquée, jamais le numéro complet. */
    @Override
    public String toString() {
        return masked();
    }
}
