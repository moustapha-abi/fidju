package sn.fidju.shared;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Numéro de téléphone sénégalais au format E.164 (schéma {@code PhoneNumber} du contrat : {@code +221} suivi de
 * 9 chiffres).
 *
 * <p>Donnée personnelle : {@link #toString()} renvoie la forme masquée ({@link #masked()}), pour qu'un numéro écrit
 * par mégarde dans un journal ou un message d'erreur ne s'y trouve jamais en clair. Le numéro complet ne s'obtient
 * que par {@link #value()}.
 */
public final class PhoneNumber {

    private static final Pattern FORMAT = Pattern.compile("\\+221[0-9]{9}");
    private static final int VISIBLE_PREFIX = 6; // « +221 » et les deux chiffres de l'opérateur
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

    /** Forme masquée pour les journaux : préfixe pays et opérateur, deux derniers chiffres (« +22177*****67 »). */
    public String masked() {
        int hidden = value.length() - VISIBLE_PREFIX - VISIBLE_SUFFIX;
        return value.substring(0, VISIBLE_PREFIX) + "*".repeat(hidden) + value.substring(value.length() - VISIBLE_SUFFIX);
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
