import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';

import { API_BASE, idempotencyHeaders } from './http-options';

/**
 * `components.schemas.SafetySettings` : paramètres d'escalade des alertes, toujours envoyés
 * ensemble. Le contrat ne fixe aucune valeur par défaut.
 */
export interface SafetySettings {
  /** Délai sans accusé de réception avant le SMS d'escalade, en secondes (`int32`, minimum 1). */
  acknowledgementTimeoutSeconds: number;
  /** Destinataires du SMS d'escalade : de 1 à 3 numéros `+221` et 9 chiffres, sans doublon. */
  escalationPhoneNumbers: string[];
}

/** Bornes du contrat : `format: int32` et `minimum: 1` du délai (aucune borne haute métier). */
export const SAFETY_TIMEOUT_LIMITS = { min: 1, max: 2_147_483_647 } as const;

/** Bornes du contrat : `minItems: 1` et `maxItems: 3` de `escalationPhoneNumbers`. */
export const SAFETY_PHONE_LIMITS = { min: 1, max: 3 } as const;

/** Réponse de `updateSafetySettings` et indication d'un rejeu de la réponse mémorisée. */
export interface SafetySettingsSaved {
  readonly settings: SafetySettings;
  /** En-tête `Idempotent-Replayed: true` : l'écran relit alors les paramètres par `GET`. */
  readonly replayed: boolean;
}

/**
 * Client de la sécurité (tag `safety` de `docs/api/openapi.yaml`). Rôles (`x-roles`) :
 * `getSafetySettings` : OPERATOR et ADMIN ; `updateSafetySettings` : ADMIN seul. L'écran est ouvert en
 * lecture à OPERATOR et ADMIN, la saisie reste à ADMIN (décision du product owner titulaire du
 * 27 novembre 2026, issue #291 ; voir `navigation.ts`).
 */
@Injectable({ providedIn: 'root' })
export class SafetyApi {
  private readonly http = inject(HttpClient);

  /**
   * `getSafetySettings` : paramètres en vigueur. Jamais saisis : `404 SAFETY_SETTINGS_NOT_SET`
   * (le contrat ne fixe aucune valeur par défaut ; aucun SMS d'escalade n'est alors envoyé).
   */
  getSafetySettings(): Observable<SafetySettings> {
    return this.http.get<SafetySettings>(`${API_BASE}/admin/safety/settings`);
  }

  /**
   * `updateSafetySettings` : délai et numéros ensemble, qui remplacent l'ensemble des paramètres.
   * `Idempotency-Key` facultatif dans le contrat, toujours envoyé par l'écran.
   * Refus : `400 VALIDATION_ERROR`, `422 IDEMPOTENCY_KEY_REUSED`, `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
   */
  updateSafetySettings(
    body: SafetySettings,
    idempotencyKey?: string,
  ): Observable<SafetySettingsSaved> {
    return this.http
      .put<SafetySettings>(`${API_BASE}/admin/safety/settings`, body, {
        headers: idempotencyHeaders(idempotencyKey),
        observe: 'response',
      })
      .pipe(
        map((response) => ({
          settings: response.body as SafetySettings,
          replayed: response.headers.get('Idempotent-Replayed') === 'true',
        })),
      );
  }
}
