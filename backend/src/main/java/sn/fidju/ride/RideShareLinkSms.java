package sn.fidju.ride;

import sn.fidju.shared.PhoneNumber;

/**
 * Interface fournisseur (SPI) : envoi au proche du SMS qui porte le lien de partage du trajet ({@code
 * createRideShareLink}, L1-RID-04). Implémentée par le module {@code notification}, qui dépend déjà de {@code ride} :
 * l'interface vit ici pour éviter un cycle (comme {@link LastPaymentStatuses}).
 *
 * <p>L'envoi est fait pendant la requête (choix 135 A) : le numéro n'est ni enregistré, ni mis dans un événement.
 */
public interface RideShareLinkSms {

    /**
     * Envoie le lien au numéro. Ne lève jamais d'exception : un envoi impossible (texte non configuré, refus de la
     * politique d'envoi, panne du fournisseur) rend {@code false}. L'implémentation ne journalise ni l'adresse du lien ni
     * le numéro en clair.
     *
     * @param recipient numéro du proche
     * @param url lien public à partager
     * @return vrai si la passerelle a accepté le SMS
     */
    boolean send(PhoneNumber recipient, String url);
}
