// Bouchon du développement et des tests : réponses de `getSharedRide` au contrat. Toutes les données
// sont fictives. Ce dossier n'entre jamais dans dist/.

const TRICYCLE = {
  id: '00000000-0000-4000-8000-000000000002',
  plateNumber: 'DEMO-ZG-02',
  fleetNumber: '02',
};

function vue(status, plus = {}) {
  return {
    status,
    driverFirstName: 'Modou',
    vehicle: TRICYCLE,
    lastPosition: { lat: 12.5681, lng: -16.2719 },
    lastPositionAt: '2027-01-02T10:25:00Z',
    updatedAt: '2027-01-02T10:25:00Z',
    ...plus,
  };
}

const SANS_CHAUFFEUR = {
  driverFirstName: null,
  vehicle: null,
  lastPosition: null,
  lastPositionAt: null,
};

function probleme(status, code) {
  return { status, corps: { type: 'about:blank', title: code, status, code, traceId: 'bouchon' } };
}

/** Jeton de l'adresse, puis réponse rendue. Tout autre jeton reçoit `404 SHARE_LINK_NOT_FOUND`. */
export const REPONSES = {
  'bouchon-recherche': { status: 200, corps: vue('RECHERCHE', SANS_CHAUFFEUR) },
  'bouchon-acceptee': { status: 200, corps: vue('ACCEPTEE') },
  'bouchon-sur-place': { status: 200, corps: vue('SUR_PLACE') },
  'bouchon-en-course': { status: 200, corps: vue('EN_COURSE') },
  'bouchon-sans-position': {
    status: 200,
    corps: vue('ACCEPTEE', { lastPosition: null, lastPositionAt: null }),
  },
  'bouchon-terminee': { status: 200, corps: vue('TERMINEE', SANS_CHAUFFEUR) },
  'bouchon-course-annulee': { status: 200, corps: vue('ANNULEE', SANS_CHAUFFEUR) },
  'bouchon-erreur-serveur': probleme(500, 'INTERNAL_ERROR'),
  'bouchon-trop-de-demandes': probleme(429, 'RATE_LIMITED'),
};

export function repondre(jeton) {
  return Object.hasOwn(REPONSES, jeton) ? REPONSES[jeton] : probleme(404, 'SHARE_LINK_NOT_FOUND');
}
