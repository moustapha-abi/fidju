package sn.fidju.notification;

import java.util.Locale;
import java.util.Objects;
import sn.fidju.account.LoginCode;

/**
 * Texte du SMS du code de connexion (L1-ACC-01), en français seul (ADR 0057), sans lettre accentuée ni caractère hors
 * de l'alphabet GSM de base (ADR 0062, décision 2 : {@link SmsAlphabet}). Pas de préfixe « FIDJU : » en tête : le
 * passager reconnaît le service à l'expéditeur « Fidju » (ADR 0061, décision 2 ; valeur « Fidju » : ADR 0062, décision 1). Formulation minimale et neutre ;
 * « a » remplace « à ».
 *
 * <p>Les implémentations réelles de {@link SmsGateway} composent leur SMS avec {@link #text}.
 */
final class LoginCodeSms {

    /** Gabarit du texte ; {@code %s} reçoit les chiffres du code. */
    static final String TEMPLATE = "Votre code FIDJU : %s. Ne le donnez a personne.";

    private LoginCodeSms() {}

    /**
     * Texte à envoyer. Contient le code : à ne jamais journaliser.
     *
     * @throws IllegalStateException si le texte composé sort de l'alphabet des SMS (défaut du gabarit)
     */
    static String text(LoginCode code) {
        Objects.requireNonNull(code, "code");
        String text = String.format(Locale.ROOT, TEMPLATE, code.digits());
        if (!SmsAlphabet.isSendable(text)) {
            // Le message ne reprend pas le texte, qui porte le code.
            throw new IllegalStateException("Gabarit du SMS du code de connexion hors de l'alphabet des SMS.");
        }
        return text;
    }
}
