package sn.fidju.notification;

import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Passerelle d'envoi des SMS. Une implémentation par fournisseur ; le fournisseur réel n'est pas encore choisi
 * (action humaine L0-H9, issue #18). Les implémentations réelles liront leurs clés dans des variables d'environnement
 * documentées dans {@code backend/.env.example}.
 *
 * <p>Règle de toutes les implémentations : le code n'est jamais écrit dans un journal, une exception ou une
 * réponse ; le numéro n'est journalisé que masqué ({@link PhoneNumber#masked()}).
 */
public interface SmsGateway {

    /**
     * Envoie le code de connexion au numéro. Le texte du SMS appartient à l'implémentation (aucun libellé n'est
     * encore décidé) ; la passerelle ne reçoit que le code et la langue.
     *
     * @param language langue du SMS ; {@code null} si l'app ne l'a pas précisée
     * @throws RuntimeException si le fournisseur refuse l'envoi : la demande de code est alors annulée (une exception
     *     contrôlée levée sans être déclarée l'annule aussi) ; son message ne contient jamais le code
     */
    void sendLoginCode(PhoneNumber recipient, LoginCode code, Language language);
}
