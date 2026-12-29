package sn.fidju.notification;

import sn.fidju.account.LoginCode;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Passerelle d'envoi des SMS. Une implémentation par fournisseur ; le fournisseur est LAfricaMobile (ADR 0061 et
 * 0062), dont l'adaptateur est actif avec {@code fidju.notification.sms.provider=lafricamobile}. Les implémentations
 * réelles lisent leurs clés dans des variables d'environnement documentées dans la section « Adaptateur LAfricaMobile »
 * de {@code backend/README.md}.
 *
 * <p>Toute passerelle réelle est précédée de {@link SmsSendPolicy} (liste fermée et plafond quotidien, ADR 0062,
 * décision 4), appelée par l'appelant avant la création du code. Le texte du code de connexion est composé par
 * l'implémentation avec {@code LoginCodeSms.text}, sans accent (ADR 0062, décision 2) ; une panne du fournisseur se signale par
 * {@link SmsDeliveryException} (message unique, sans le code ni le numéro).
 *
 * <p>Règle de toutes les implémentations : le code n'est jamais écrit dans un journal, une exception ou une
 * réponse ; le numéro n'est journalisé que masqué ({@link PhoneNumber#masked()}).
 */
interface SmsGateway {

    /**
     * Envoie le code de connexion au numéro. Le texte du SMS est celui de {@code LoginCodeSms.text}
     * (défini dans le cœur) ; la passerelle ne reçoit que le code et la langue.
     *
     * @param language langue du SMS ; {@code null} si l'app ne l'a pas précisée
     * @throws SmsDeliveryException si le fournisseur refuse l'envoi : la demande de code est alors annulée (une exception
     *     contrôlée levée sans être déclarée l'annule aussi) ; son message ne contient jamais le code
     */
    void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language);

    /**
     * Envoie le SMS de secours d'une étape de course (L1-NOT-01, partie 3). Le texte vient de {@code RideStepSmsTexts}
     * (sans accent, GSM de base, 160 caractères) ; l'implémentation réelle le vérifie avec {@link SmsAlphabet} avant tout
     * appel. L'appelant a déjà obtenu l'accord de {@link SmsSendPolicy}. Le texte n'est jamais journalisé.
     *
     * @throws SmsDeliveryException si le fournisseur refuse l'envoi ; son message ne contient ni le numéro ni le texte
     */
    void sendRideStep(PhoneNumber recipient, String text);

    /**
     * Envoie le SMS d'escalade d'une alerte de sécurité non accusée (L1-SAF-01, partie 2b-2b). Le texte vient de
     * {@code RideStepSmsTexts#safetyEscalation} (sans accent, GSM de base, 160 caractères, sans position ni donnée
     * personnelle) ; l'implémentation réelle le vérifie avec {@link SmsAlphabet} avant tout appel. L'appelant a déjà
     * obtenu l'accord de {@link SmsSendPolicy}. Le texte n'est jamais journalisé.
     *
     * @throws SmsDeliveryException si le fournisseur refuse l'envoi ; son message ne contient ni le numéro ni le texte
     */
    void sendSafetyEscalation(PhoneNumber recipient, String text);

    /**
     * Envoie le SMS d'un reçu (L1-PAY-04). Le texte vient de {@code ReceiptSmsTexts} ; l'implémentation réelle le vérifie
     * avec {@link SmsAlphabet} avant tout appel. L'appelant a déjà obtenu l'accord de {@link SmsSendPolicy}. Le texte
     * n'est jamais journalisé.
     *
     * @throws SmsDeliveryException si le fournisseur refuse l'envoi ; son message ne contient ni le numéro ni le texte
     */
    void sendReceipt(PhoneNumber recipient, String text);

    /**
     * Envoie au proche le SMS du lien de partage du trajet (L1-RID-04). Le texte vient de {@code
     * RideShareLinkSmsSender} ; l'implémentation réelle le vérifie avec {@link SmsAlphabet} avant tout appel. L'appelant a
     * déjà obtenu l'accord de {@link SmsSendPolicy}. Le texte porte le jeton du lien : jamais journalisé.
     *
     * @throws SmsDeliveryException si le fournisseur refuse l'envoi ; son message ne contient ni le numéro ni le texte
     */
    void sendRideShareLink(PhoneNumber recipient, String text);
}
