import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';

import fr from '../i18n/fr.json';
import { IdempotencyKey } from './idempotency';
import { errorMessageKey, toApiError } from './problem';

function problemResponse(status: number, body: unknown): HttpErrorResponse {
  return new HttpErrorResponse({
    status,
    error: body,
    headers: new HttpHeaders({ 'Content-Type': 'application/problem+json' }),
  });
}

function translate(key: string): unknown {
  return key
    .split('.')
    .reduce<unknown>((node, part) => (node as Record<string, unknown>)?.[part], fr);
}

describe('Erreurs de l’API', () => {
  it('lit le code métier, les erreurs de champ et la trace du Problem Details', () => {
    const error = toApiError(
      problemResponse(400, {
        type: 'https://fidju.sn/problems/validation-error',
        title: 'Requête invalide',
        status: 400,
        code: 'VALIDATION_ERROR',
        traceId: 'abc123',
        errors: [{ field: 'plateNumber', message: 'ne doit pas être vide' }, { field: 1 }],
      }),
    );

    expect(error).toEqual({
      status: 400,
      code: 'VALIDATION_ERROR',
      fieldErrors: [{ field: 'plateNumber', message: 'ne doit pas être vide' }],
      traceId: 'abc123',
    });
  });

  it('n’affiche pas une trace qui n’a pas la forme d’un identifiant', () => {
    const traceOf = (traceId: unknown) =>
      toApiError(problemResponse(500, { code: 'INTERNAL_ERROR', traceId })).traceId;

    expect(traceOf('4bf92f3577b34da6a3ce929d0e0e4736')).toBe('4bf92f3577b34da6a3ce929d0e0e4736');
    expect(traceOf('<b>appelez le 77 000 00 00</b>')).toBeNull();
    expect(traceOf('x'.repeat(129))).toBeNull();
    expect(traceOf(42)).toBeNull();
  });

  it('tolère une réponse sans corps et une erreur réseau', () => {
    expect(toApiError(problemResponse(502, null))).toEqual({
      status: 502,
      code: null,
      fieldErrors: [],
      traceId: null,
    });
    expect(toApiError(new HttpErrorResponse({ status: 0 })).status).toBe(0);
    expect(toApiError(new Error('inattendue')).status).toBe(0);
  });

  it('donne le message du contrat pour une tablette déjà associée', () => {
    const key = errorMessageKey({
      status: 409,
      code: 'TABLET_ALREADY_ASSOCIATED',
      fieldErrors: [],
      traceId: null,
    });

    expect(key).toBe('errors.tabletAlreadyAssociated');
    expect(translate(key)).toBe(
      "Cette tablette est déjà associée à un autre véhicule\u00a0: dissociez-la d'abord.",
    );
  });

  it.each([
    [409, 'VEHICLE_PLATE_ALREADY_EXISTS', 'errors.plateAlreadyExists'],
    [409, 'TABLET_IMEI_ALREADY_EXISTS', 'errors.imeiAlreadyExists'],
    [409, 'TABLET_NOT_ASSOCIATED', 'errors.tabletNotAssociated'],
    [409, 'VEHICLE_IN_SHIFT', 'errors.vehicleInShift'],
    [409, 'VEHICLE_NOT_AVAILABLE', 'errors.vehicleNotAvailable'],
    [403, 'ACCOUNT_DISABLED', 'errors.accountDisabled'],
    [409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', 'errors.requestInProgress'],
    [429, 'RATE_LIMITED', 'errors.rateLimited'],
    [422, 'INVALID_PHONE_NUMBER', 'errors.invalidPhoneNumber'],
    [422, 'OUTSIDE_SERVICE_AREA', 'errors.outsideServiceArea'],
    [422, 'ESTIMATE_EXPIRED', 'errors.estimateExpired'],
    [422, 'ODOMETER_INVALID', 'errors.odometerInvalid'],
    [
      422,
      'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION',
      'errors.odometerRecordedBeforeVehicleCreation',
    ],
    [409, 'MAINTENANCE_PLAN_NOT_APPLICABLE', 'errors.maintenancePlanNotApplicable'],
    [409, 'CASH_HANDOVER_ALREADY_VALIDATED', 'errors.cashHandoverAlreadyValidated'],
    [422, 'DISCREPANCY_COMMENT_REQUIRED', 'errors.discrepancyCommentRequired'],
    [0, null, 'errors.network'],
    [400, 'VALIDATION_ERROR', 'errors.validation'],
    [401, 'UNAUTHENTICATED', 'errors.unauthenticated'],
    [403, 'FORBIDDEN', 'errors.forbidden'],
    [404, 'RESOURCE_NOT_FOUND', 'errors.notFound'],
    [409, 'CODE_INCONNU', 'errors.conflict'],
    [500, null, 'errors.server'],
  ])('statut %s, code %s : message %s, traduit', (status, code, expected) => {
    const key = errorMessageKey({ status, code, fieldErrors: [], traceId: null });

    expect(key).toBe(expected);
    expect(typeof translate(key)).toBe('string');
  });
});

describe('Clé d’idempotence', () => {
  let counter: number;
  let key: IdempotencyKey;

  beforeEach(() => {
    counter = 0;
    key = new IdempotencyKey(() => `cle-${++counter}`);
  });

  it('garde la même clé pour un renvoi du même corps', () => {
    expect(key.for({ a: 1 })).toBe('cle-1');
    expect(key.for({ a: 1 })).toBe('cle-1');
  });

  it('change de clé quand le corps change ou après un succès', () => {
    expect(key.for({ a: 1 })).toBe('cle-1');
    expect(key.for({ a: 2 })).toBe('cle-2');
    key.reset();
    expect(key.for({ a: 2 })).toBe('cle-3');
  });

  it('garde la clé quand le serveur n’a rien mémorisé', () => {
    key.for({ a: 1 });
    for (const error of [
      { status: 0, code: null },
      { status: 503, code: null },
      { status: 429, code: 'RATE_LIMITED' },
      { status: 409, code: 'IDEMPOTENCY_REQUEST_IN_PROGRESS' },
    ]) {
      key.afterFailure(error);
      expect(key.for({ a: 1 })).toBe('cle-1');
    }
  });

  it('prend une nouvelle clé après un refus mémorisé', () => {
    key.for({ a: 1 });
    key.afterFailure({ status: 409, code: 'VEHICLE_IN_SHIFT' });

    expect(key.for({ a: 1 })).toBe('cle-2');
  });

  it('produit des UUID par défaut', () => {
    expect(new IdempotencyKey().for({})).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/,
    );
  });
});
