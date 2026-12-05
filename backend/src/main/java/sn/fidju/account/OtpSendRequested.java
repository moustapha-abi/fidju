package sn.fidju.account;

import java.util.UUID;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoi d'un code de connexion demandé par {@link OtpService#request} (ADR 0076, décision 1). Événement interne au
 * module, jamais persisté ni envoyé hors du processus : il porte le code en clair, le seul temps qu'il faut pour
 * l'envoyer. {@link OtpSendDispatcher} le reçoit <b>après la validation</b> de la transaction de la demande (une
 * transaction annulée n'envoie rien) et le confie à un exécuteur dédié : le fil de la requête n'attend jamais le
 * fournisseur.
 *
 * @param requestId demande de code concernée
 * @param smsRecipient faux pour un numéro de chauffeur ou du back-office (ADR 0010) : la demande suit le même chemin,
 *     mais aucun SMS ne part
 */
record OtpSendRequested(
        UUID requestId, PhoneNumber recipient, LoginCode code, Language language, boolean smsRecipient) {

    /** Jamais le code ; le numéro seulement masqué. */
    @Override
    public String toString() {
        return "OtpSendRequested[" + requestId + ", " + recipient.masked() + "]";
    }
}
