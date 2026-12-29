import { HttpErrorResponse } from '@angular/common/http';

/** `components.schemas.FieldError`. */
export interface FieldError {
  /** Chemin du champ en notation pointée. */
  field: string;
  message: string;
}

/**
 * `components.schemas.Problem` (RFC 9457, `application/problem+json`). Le `code` est un
 * `ErrorCode` du contrat ; un code inconnu reste possible et le client se rabat sur le statut.
 */
export interface Problem {
  type: string;
  title: string;
  status: number;
  detail?: string;
  instance?: string;
  code: string;
  traceId?: string;
  errors?: FieldError[];
}

/** Codes d'erreur du contrat traités par les écrans de la flotte (`ErrorCode`). */
export type FleetErrorCode =
  | 'VALIDATION_ERROR'
  | 'UNAUTHENTICATED'
  | 'FORBIDDEN'
  | 'ACCOUNT_DISABLED'
  | 'RESOURCE_NOT_FOUND'
  | 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  | 'IDEMPOTENCY_KEY_REUSED'
  | 'VEHICLE_PLATE_ALREADY_EXISTS'
  | 'TABLET_IMEI_ALREADY_EXISTS'
  | 'TABLET_ALREADY_ASSOCIATED'
  | 'TABLET_NOT_ASSOCIATED'
  | 'TABLET_REVOKED_NOT_ASSIGNABLE'
  | 'VEHICLE_IN_SHIFT'
  | 'VEHICLE_NOT_AVAILABLE'
  | 'MAINTENANCE_PLAN_NOT_APPLICABLE'
  | 'ODOMETER_INVALID'
  | 'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION'
  | 'ODOMETER_READING_ALREADY_INVALIDATED'
  | 'ZONE_GEOMETRY_INVALID'
  | 'INVALID_PHONE_NUMBER'
  | 'OUTSIDE_SERVICE_AREA'
  | 'ESTIMATE_EXPIRED'
  | 'RATE_LIMITED'
  | 'RIDE_NOT_CANCELLABLE'
  | 'RIDE_NOT_AWAITING_OPERATOR'
  | 'DRIVER_NOT_AVAILABLE'
  | 'PLANNED_SHIFT_CONFLICT'
  | 'PLANNED_SHIFT_NOT_EDITABLE'
  | 'PLANNED_SHIFT_START_IN_PAST'
  | 'CASH_HANDOVER_ALREADY_VALIDATED'
  | 'DISCREPANCY_COMMENT_REQUIRED'
  | 'PROMO_CODE_ALREADY_EXISTS'
  | 'PROMO_CODE_NOT_EDITABLE'
  | 'DISPATCH_SETTINGS_NOT_SET'
  | 'DRIVER_SETTINGS_NOT_SET'
  | 'SAFETY_SETTINGS_NOT_SET'
  | 'TRACKING_SETTINGS_NOT_SET';

/** Erreur d'appel à l'API, réduite à ce dont l'interface a besoin. */
export interface ApiError {
  /** Statut HTTP ; 0 quand le serveur n'a pas répondu (réseau). */
  readonly status: number;
  readonly code: string | null;
  readonly fieldErrors: readonly FieldError[];
  readonly traceId: string | null;
}

export function toApiError(error: unknown): ApiError {
  if (!(error instanceof HttpErrorResponse)) {
    return { status: 0, code: null, fieldErrors: [], traceId: null };
  }
  const body: unknown = error.error;
  const problem =
    body !== null && typeof body === 'object'
      ? (body as Partial<Problem>)
      : ({} as Partial<Problem>);
  return {
    status: error.status,
    code: typeof problem.code === 'string' ? problem.code : null,
    fieldErrors: Array.isArray(problem.errors)
      ? problem.errors.filter(
          (item): item is FieldError =>
            !!item && typeof item.field === 'string' && typeof item.message === 'string',
        )
      : [],
    traceId:
      typeof problem.traceId === 'string' && TRACE_ID.test(problem.traceId)
        ? problem.traceId
        : null,
  };
}

/**
 * Forme admise d'un identifiant de trace avant de l'afficher au support : lettres, chiffres et
 * séparateurs courants seulement. Tout autre texte reçu n'est pas recopié à l'écran.
 */
const TRACE_ID = /^[A-Za-z0-9._:-]{1,128}$/;

/** Messages propres à un code d'erreur du contrat (clés de `fr.json`). */
const CODE_MESSAGES: Partial<Record<FleetErrorCode, string>> = {
  ACCOUNT_DISABLED: 'errors.accountDisabled',
  IDEMPOTENCY_REQUEST_IN_PROGRESS: 'errors.requestInProgress',
  VEHICLE_PLATE_ALREADY_EXISTS: 'errors.plateAlreadyExists',
  TABLET_IMEI_ALREADY_EXISTS: 'errors.imeiAlreadyExists',
  TABLET_ALREADY_ASSOCIATED: 'errors.tabletAlreadyAssociated',
  TABLET_NOT_ASSOCIATED: 'errors.tabletNotAssociated',
  TABLET_REVOKED_NOT_ASSIGNABLE: 'errors.tabletRevokedNotAssignable',
  VEHICLE_IN_SHIFT: 'errors.vehicleInShift',
  VEHICLE_NOT_AVAILABLE: 'errors.vehicleNotAvailable',
  MAINTENANCE_PLAN_NOT_APPLICABLE: 'errors.maintenancePlanNotApplicable',
  ODOMETER_INVALID: 'errors.odometerInvalid',
  ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION: 'errors.odometerRecordedBeforeVehicleCreation',
  ODOMETER_READING_ALREADY_INVALIDATED: 'errors.odometerReadingAlreadyInvalidated',
  ZONE_GEOMETRY_INVALID: 'errors.zoneGeometryInvalid',
  INVALID_PHONE_NUMBER: 'errors.invalidPhoneNumber',
  OUTSIDE_SERVICE_AREA: 'errors.outsideServiceArea',
  ESTIMATE_EXPIRED: 'errors.estimateExpired',
  RATE_LIMITED: 'errors.rateLimited',
  RIDE_NOT_CANCELLABLE: 'errors.rideNotCancellable',
  RIDE_NOT_AWAITING_OPERATOR: 'errors.rideNotAwaitingOperator',
  DRIVER_NOT_AVAILABLE: 'errors.driverNotAvailable',
  PLANNED_SHIFT_CONFLICT: 'errors.plannedShiftConflict',
  PLANNED_SHIFT_NOT_EDITABLE: 'errors.plannedShiftNotEditable',
  PLANNED_SHIFT_START_IN_PAST: 'errors.plannedShiftStartInPast',
  CASH_HANDOVER_ALREADY_VALIDATED: 'errors.cashHandoverAlreadyValidated',
  DISCREPANCY_COMMENT_REQUIRED: 'errors.discrepancyCommentRequired',
  PROMO_CODE_ALREADY_EXISTS: 'errors.promoCodeAlreadyExists',
  PROMO_CODE_NOT_EDITABLE: 'errors.promoCodeNotEditable',
};

/**
 * Clé de traduction du message d'une erreur : d'abord le code métier du contrat, puis le
 * statut HTTP (les clients tolèrent un code inconnu).
 */
/**
 * Refus d'accès : session close (401) ou rôle retiré (403). Les volets d'une page le remontent à
 * la page, qui ferme le volet et efface les données du client au lieu de le montrer en place.
 */
export function isAccessDenied(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

export function errorMessageKey(error: ApiError): string {
  const byCode = error.code ? CODE_MESSAGES[error.code as FleetErrorCode] : undefined;
  if (byCode) {
    return byCode;
  }
  if (error.status === 0) {
    return 'errors.network';
  }
  if (error.status === 400 || error.status === 422) {
    return 'errors.validation';
  }
  if (error.status === 401) {
    return 'errors.unauthenticated';
  }
  if (error.status === 403) {
    return 'errors.forbidden';
  }
  if (error.status === 404) {
    return 'errors.notFound';
  }
  if (error.status === 409) {
    return 'errors.conflict';
  }
  return 'errors.server';
}
