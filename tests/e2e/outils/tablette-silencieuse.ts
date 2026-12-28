import { type Alerte, type ClientApi, type ParametresSuivi, type Service } from './api';
import { pause } from './attente';
import { lireConfig, type Config } from './config';
import { garantirParametresDeSuivi, exigerPileLocale } from './positions';
import { type MessageTempsReel, type SessionStomp } from './stomp';

/**
 * Aides des scénarios de la tablette silencieuse (critère 6, L1-TRK-02), partie API et STOMP.
 *
 * Le cœur crée l'alerte `TABLET_SILENT` quand son horloge dépasse STRICTEMENT la dernière réception d'une position du
 * service (à défaut l'ouverture du service) de plus de `silentTabletThresholdSeconds`. La détection est une tâche
 * planifiée à délai fixe (`fidju.tracking.silent-tablet-check-interval`, 30 s par défaut) : une alerte apparaît donc au
 * plus « délai saisi + pause de détection » après la dernière réception.
 */

export const TOPIC_ALERTES = '/topic/alerts';

/** Délai de tablette silencieuse saisi pour les essais, en secondes : le minimum du contrat est 1 ; 5 laisse de la marge aux étapes qui suivent l'envoi. */
export const DELAI_D_ESSAI_SECONDES = 5;

/** Marge ajoutée à l'attente d'une passe de détection (passe lente, horloge, transport). */
export const MARGE_DE_DETECTION_SECONDES = 15;

/**
 * Durée maximale à attendre une alerte : délai saisi, plus la pause de détection, plus une marge. Une passe qui
 * commence juste avant l'expiration du délai ne voit rien, la suivante arrive une pause plus tard.
 */
export function attenteMaxDeDetectionMs(delaiSecondes: number, config: Pick<Config, 'silentTabletCheckSeconds'> = lireConfig()): number {
  return (delaiSecondes + config.silentTabletCheckSeconds + MARGE_DE_DETECTION_SECONDES) * 1000;
}

/**
 * Attente de l'absence d'alerte (G2-6.4) : une pause de détection entière plus une marge, pour qu'au moins une passe
 * complète ait eu lieu depuis l'ouverture du service.
 */
export function attenteDUnePasseMs(config: Pick<Config, 'silentTabletCheckSeconds'> = lireConfig()): number {
  return (config.silentTabletCheckSeconds + 10) * 1000;
}

/** Alerte portée par une trame `ALERT_RAISED` ou `ALERT_UPDATED` (`data.alert`), ou `undefined`. */
export function alerteDeLaTrame(message: MessageTempsReel): Alerte | undefined {
  if (message.type !== 'ALERT_RAISED' && message.type !== 'ALERT_UPDATED') {
    return undefined;
  }
  const alerte = message.data['alert'];
  return alerte && typeof alerte === 'object' ? (alerte as Alerte) : undefined;
}

/** Trames de l'alerte donnée, dans l'ordre de réception. */
export function tramesDeLAlerte(session: SessionStomp, alertId: string, type?: 'ALERT_RAISED' | 'ALERT_UPDATED'): MessageTempsReel[] {
  return session.messages.filter((m) => (type === undefined || m.type === type) && alerteDeLaTrame(m)?.id === alertId);
}

/** Attend la première trame `ALERT_RAISED` d'une alerte `TABLET_SILENT` du véhicule et du service donnés. */
export function attendreAlerteSilencieuse(
  session: SessionStomp,
  vehicleId: string,
  shiftId: string,
  delaiMs: number,
): Promise<MessageTempsReel> {
  return session.attendreMessage(
    `ALERT_RAISED d'une alerte TABLET_SILENT du véhicule ${vehicleId} (service ${shiftId})`,
    (m) => {
      const alerte = alerteDeLaTrame(m);
      return (
        m.type === 'ALERT_RAISED' &&
        alerte?.type === 'TABLET_SILENT' &&
        alerte.vehicle?.id === vehicleId &&
        alerte.shiftId === shiftId
      );
    },
    delaiMs,
  );
}

/** Attend une trame `ALERT_UPDATED` de l'alerte donnée, au statut donné. */
export function attendreMiseAJour(
  session: SessionStomp,
  alertId: string,
  statut: Alerte['status'],
  delaiMs = 10_000,
): Promise<MessageTempsReel> {
  return session.attendreMessage(
    `ALERT_UPDATED de l'alerte ${alertId} au statut ${statut}`,
    (m) => m.type === 'ALERT_UPDATED' && alerteDeLaTrame(m)?.id === alertId && alerteDeLaTrame(m)?.status === statut,
    delaiMs,
  );
}

/** Attend que le service ait au moins `ageMs` : les points mesurés avant l'envoi restent dans la période du service. */
export async function attendreAgeDuService(service: Service, ageMs = 1_700): Promise<number> {
  if (!service.startedAt) {
    throw new Error('openShift doit rendre startedAt.');
  }
  const debut = Date.parse(service.startedAt);
  const reste = debut + ageMs - Date.now();
  if (reste > 0) {
    await pause(reste);
  }
  return debut;
}

/** Délai saisi pour un essai, avec de quoi le remettre tel qu'il était. */
export interface ReglageDuDelai {
  /** Paramètres de suivi en vigueur avant l'essai (aucun n'est modifié, sauf le délai). */
  avant: ParametresSuivi;
  /** Remet le délai d'avant ; sans effet après un succès. Un échec est signalé par `console.warn` et retenté à l'appel suivant ; ne lève jamais d'erreur. */
  restaurer: () => Promise<void>;
}

/**
 * Fixe `silentTabletThresholdSeconds` (les quatre autres valeurs restent celles en vigueur ; si rien n'a jamais été
 * saisi, les valeurs d'essai sont saisies d'abord). Écrit seulement sur la pile de développement. Le délai d'avant est
 * remis par `restaurer`, à appeler en fin d'essai : un paramètre saisi ne s'efface pas, mais il se modifie.
 */
export async function fixerDelaiDeTabletteSilencieuse(
  admin: ClientApi,
  secondes: number,
  config: Config = lireConfig(),
): Promise<ReglageDuDelai> {
  exigerPileLocale(config);
  const { parametres } = await garantirParametresDeSuivi(admin, config);
  const avant = parametres;
  const ecrire = async (delai: number): Promise<number> => {
    const reponse = await admin.modifierParametresSuivi({ ...avant, silentTabletThresholdSeconds: delai });
    return reponse.statut;
  };
  const statut = await ecrire(secondes);
  if (statut !== 200) {
    throw new Error(`updateTrackingSettings (délai d'essai ${secondes} s) : HTTP ${statut}`);
  }
  let restaure = false;
  return {
    avant,
    restaurer: async () => {
      if (restaure) {
        return;
      }
      // Jamais ignoré : un échec est signalé (sans corps de réponse) et retenté à l'appel suivant (le `finally` du test).
      const retour = avant.silentTabletThresholdSeconds;
      try {
        const statut = await ecrire(retour);
        if (statut === 200) {
          restaure = true;
          return;
        }
        console.warn(`ATTENTION : délai de tablette silencieuse non remis à ${retour} s (updateTrackingSettings : HTTP ${statut}).`);
      } catch (erreur) {
        const motif = erreur instanceof Error ? erreur.message : 'erreur inconnue';
        console.warn(`ATTENTION : délai de tablette silencieuse non remis à ${retour} s (${motif}).`);
      }
    },
  };
}
