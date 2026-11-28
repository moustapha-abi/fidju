package sn.fidju.notification;

import java.time.Duration;
import java.util.List;
import sn.fidju.shared.PhoneNumber;

/**
 * Envoi du SMS d'escalade d'une alerte de sécurité non accusée (L1-SAF-01, partie 2b-2b), API publique du module
 * Notifications : le module {@code safety} décide de l'échéance et des destinataires, ce module compose et envoie le SMS.
 *
 * <p>Le texte est fixe, en français sans accent (ADR 0057, ADR 0062). Seule donnée : le numéro de flotte du tricycle, quand
 * il est connu et envoyable (décision du product owner titulaire du 27 novembre 2026) ; ni position, ni nom, ni numéro
 * de téléphone, ni identifiant de course. Il part sous le nom d'expéditeur de la passerelle (« Fidju »). Chaque envoi réel
 * passe d'abord par la politique d'envoi des SMS réels ({@code SmsSendPolicy}, ADR 0062, décision 4).
 */
public interface SafetyEscalationSms {

    /**
     * Envoie le SMS d'escalade à chaque destinataire, un envoi par numéro. Un échec pour un numéro (refus de la politique,
     * panne du fournisseur, erreur inattendue) n'empêche pas les envois aux autres et ne lève aucune exception : il est
     * compté et journalisé sans le numéro en clair.
     *
     * <p>Durée bornée : une fois {@code budget} écoulé depuis le début de l'appel, aucun nouvel envoi ne démarre, et les
     * destinataires restants comptent comme échecs. Pire cas : le budget plus un seul envoi en cours (délais de la
     * passerelle).
     *
     * @param recipients numéros destinataires
     * @param fleetNumber numéro de flotte du tricycle ({@code null} ou vide : texte sans numéro) ; saisie du gestionnaire,
     *     contrôlée avec l'alphabet des SMS : hors alphabet, ou texte de plus de 160 caractères, le SMS part sans numéro
     *     (voir {@link Result#fleetNumberOmitted()})
     * @param budget durée globale de l'appel au-delà de laquelle plus aucun envoi ne démarre
     * @return le nombre de SMS remis à la passerelle et le nombre d'échecs
     */
    Result send(List<PhoneNumber> recipients, String fleetNumber, Duration budget);

    /**
     * Compte rendu d'un envoi.
     *
     * @param delivered nombre de SMS remis à la passerelle
     * @param failed nombre de destinataires pour lesquels aucun SMS n'est parti
     * @param fleetNumberOmitted vrai si un numéro de flotte a été fourni mais n'a pas pu entrer dans le texte (hors de
     *     l'alphabet des SMS ou texte trop long) : le SMS est parti sans numéro ; l'appelant journalise l'écart
     */
    record Result(int delivered, int failed, boolean fleetNumberOmitted) {

        public Result(int delivered, int failed) {
            this(delivered, failed, false);
        }

        public Result {
            if (delivered < 0 || failed < 0) {
                throw new IllegalArgumentException("Les nombres d'envois ne sont pas négatifs.");
            }
        }
    }
}
