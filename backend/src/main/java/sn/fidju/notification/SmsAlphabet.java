package sn.fidju.notification;

import java.util.Objects;

/**
 * Alphabet des SMS de FIDJU (ADR 0062, décision 2) : l'alphabet GSM 03.38 de base, <b>sans aucune lettre accentuée</b>,
 * et au plus 160 caractères.
 *
 * <p>Un caractère hors de l'alphabet de base fait passer le SMS en codage Unicode (70 caractères par SMS au lieu de 160
 * en 7 bits, donc un coût plus élevé). Les caractères de l'extension ({@code [ ] { } \ ^ ~ | €}) comptent double et
 * sont refusés. Le titulaire demande en plus « on ecrit sans accent » : les lettres accentuées qui tiennent pourtant en
 * 7 bits (é, è, à, ù, ì, ò, É, Ç, ä, ö, ñ, ü, Å, Ø, Æ, ß...) sont refusées elles aussi.
 *
 * <p>Liste blanche retenue, volontairement plus étroite que l'alphabet GSM : lettres latines non accentuées, chiffres,
 * espace, fin de ligne, et {@code @ $ _ ! " # % & ' ( ) * + , - . / : ; < = > ?}.
 */
final class SmsAlphabet {

    /** Longueur maximale d'un SMS en 7 bits. */
    static final int MAX_LENGTH = 160;

    private static final String PUNCTUATION = "@$_!\"#%&'()*+,-./:;<=>?";

    private SmsAlphabet() {}

    /** Vrai si le caractère est admis dans un texte de SMS de FIDJU. */
    static boolean isAllowed(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == ' '
                || c == '\n'
                || c == '\r'
                || PUNCTUATION.indexOf(c) >= 0;
    }

    /** Vrai si le texte tient en un SMS de 160 caractères et n'emploie que l'alphabet admis. */
    static boolean isSendable(String text) {
        return violation(text) == null;
    }

    /**
     * @throws IllegalArgumentException si le texte est vide, trop long ou emploie un caractère hors de l'alphabet ; le
     *     message donne la position et le point de code du premier caractère refusé, jamais le texte
     */
    static void requireSendable(String text) {
        String violation = violation(text);
        if (violation != null) {
            throw new IllegalArgumentException(violation);
        }
    }

    private static String violation(String text) {
        Objects.requireNonNull(text, "text");
        if (text.isEmpty()) {
            return "Texte de SMS vide.";
        }
        if (text.length() > MAX_LENGTH) {
            return "Texte de SMS trop long : " + text.length() + " caractères, " + MAX_LENGTH + " au plus.";
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isAllowed(text.charAt(i))) {
                return "Caractère hors de l'alphabet des SMS (GSM de base, sans accent) à la position " + i
                        + " : U+" + String.format("%04X", (int) text.charAt(i)) + ".";
            }
        }
        return null;
    }
}
