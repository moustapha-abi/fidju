package sn.fidju.account;

import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoi du code de connexion à un numéro (L1-ACC-01) : SPI définie par le module Comptes et implémentée par le module
 * Notifications ({@code docs/conception/evenements-modules.md}, sections 2 et 3.1). Le code passe par cet appel direct,
 * jamais par un événement. Le texte du message, le canal et le fournisseur sont l'affaire de l'implémentation.
 *
 * <p>Règle de toutes les implémentations : le code n'est jamais écrit dans un journal, une exception ou une réponse ;
 * le numéro n'est journalisé que masqué ({@link PhoneNumber#masked()}).
 */
public interface OtpSender {

    /**
     * Demande l'autorisation d'envoyer un code au numéro (politique d'envoi des SMS réels : liste fermée de numéros,
     * plafond quotidien, ADR 0062, décision 4). Appelée <b>avant</b> de créer le code : un refus n'en laisse aucun.
     * Le décompte du plafond se fait dès l'autorisation, même si l'envoi échoue ensuite.
     *
     * @throws OtpSendException si l'envoi est refusé ; même exception qu'un échec du fournisseur, la réponse ne dit
     *     pas lequel des motifs s'applique
     */
    void authorize(PhoneNumber recipient);

    /**
     * Envoie le code au numéro, après {@link #authorize}.
     *
     * @param language langue du message ; {@code null} si l'app ne l'a pas précisée
     * @throws OtpSendException si le fournisseur refuse l'envoi : la demande de code est alors annulée ; le message ne
     *     contient jamais le code
     */
    void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language);
}
