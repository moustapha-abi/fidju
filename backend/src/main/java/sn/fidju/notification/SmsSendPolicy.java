package sn.fidju.notification;

import sn.fidju.shared.PhoneNumber;

/**
 * Politique d'envoi des SMS réels (ADR 0062, décision 4 ; L1-ACC-01) : liste fermée de numéros et plafond quotidien,
 * pour ménager le crédit d'essai. À appeler <b>avant</b> de créer un code et d'appeler {@link SmsGateway} : une
 * demande refusée ne crée aucun code.
 *
 * <p>Le faux fournisseur ({@code provider=fake}, valeur par défaut de tous les profils tant que l'adaptateur n'existe pas) n'est pas soumis à la politique : {@link #authorize} n'y refuse rien.
 */
public interface SmsSendPolicy {

    /**
     * Autorise un envoi réel au numéro et le décompte du plafond quotidien. Le décompte se fait dès l'autorisation,
     * même si l'envoi échoue ensuite : c'est le choix prudent pour un crédit limité.
     *
     * @throws SmsDeliveryException si l'envoi est refusé (configuration absente, numéro hors liste, plafond atteint) ;
     *     le refus est journalisé sans le numéro en clair et la réponse ne dit pas lequel des motifs s'applique
     */
    void authorize(PhoneNumber recipient);
}
