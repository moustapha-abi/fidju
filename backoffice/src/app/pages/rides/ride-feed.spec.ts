import { ride } from '../../../testing/ride-fixtures';
import { RealtimeEnvelope } from '../../realtime/realtime.service';
import { applyPushedRide, KnownRides, mergeFirstPage, rideFromFleetMessage } from './ride-feed';

const NEWEST = ride({
  id: 'r-3',
  status: 'EN_COURSE',
  revision: 5,
  createdAt: '2026-10-31T10:12:00Z',
});
const MIDDLE = ride({
  id: 'r-2',
  status: 'RECHERCHE',
  revision: 2,
  createdAt: '2026-10-31T09:40:00Z',
});
const OLDEST = ride({ id: 'r-1', status: 'PAYEE', revision: 9, createdAt: '2026-10-30T18:05:00Z' });
const SHOWN = [NEWEST, MIDDLE, OLDEST];

const OPEN = { filters: {}, nextCursor: null, holdRows: false };

function message(data: Record<string, unknown>, type = 'RIDE_STATUS_CHANGED'): RealtimeEnvelope {
  return { type, messageId: 'm-1', sentAt: '2026-10-31T10:30:00Z', data };
}

describe('rideFromFleetMessage', () => {
  it('rend la course de RIDE_STATUS_CHANGED et de RIDE_UPDATED', () => {
    const data = { rideId: MIDDLE.id, version: 2, revision: 2, ride: MIDDLE };
    expect(rideFromFleetMessage(message(data))).toEqual(MIDDLE);
    expect(rideFromFleetMessage(message(data, 'RIDE_UPDATED'))).toEqual(MIDDLE);
  });

  it('ignore les autres types, et un contenu incomplet ou incohérent', () => {
    expect(rideFromFleetMessage(message({ ride: MIDDLE }, 'PAYMENT_TIMEOUT'))).toBeNull();
    expect(rideFromFleetMessage(message({ ride: null }))).toBeNull();
    expect(rideFromFleetMessage(message({ ride: { ...MIDDLE, revision: '2' } }))).toBeNull();
    expect(rideFromFleetMessage(message({ ride: { ...MIDDLE, status: 'INCONNU' } }))).toBeNull();
    expect(rideFromFleetMessage(message({ ride: { ...MIDDLE, createdAt: 'hier' } }))).toBeNull();
    expect(rideFromFleetMessage(message({ revision: 3, ride: MIDDLE }))).toBeNull();
    expect(rideFromFleetMessage(message({ rideId: 'autre', ride: MIDDLE }))).toBeNull();
  });
});

describe('applyPushedRide', () => {
  it('remplace la ligne quand la revision est plus récente, à sa place', () => {
    const accepted = { ...MIDDLE, status: 'ACCEPTEE' as const, version: 3, revision: 3 };
    const outcome = applyPushedRide(SHOWN, accepted, OPEN);
    expect(outcome.change).toBe('updated');
    expect(outcome.items.map((item) => item.status)).toEqual(['EN_COURSE', 'ACCEPTEE', 'PAYEE']);
  });

  it('ignore un message plus ancien ou identique à la ligne affichée (revision, pas version)', () => {
    const older = { ...NEWEST, status: 'SUR_PLACE' as const, version: 99, revision: 4 };
    expect(applyPushedRide(SHOWN, older, OPEN)).toEqual({
      items: SHOWN,
      change: 'none',
      resync: false,
    });
    const same = { ...NEWEST, status: 'SUR_PLACE' as const, revision: 5 };
    expect(applyPushedRide(SHOWN, same, OPEN).change).toBe('none');
  });

  it('ajoute une nouvelle course qui correspond au filtre, à sa place par date de création', () => {
    const created = ride({
      id: 'r-4',
      status: 'RECHERCHE',
      revision: 1,
      createdAt: '2026-10-31T10:20:00Z',
    });
    const outcome = applyPushedRide(SHOWN, created, {
      ...OPEN,
      filters: { status: ['RECHERCHE'] },
    });
    expect(outcome.change).toBe('added');
    expect(outcome.items.map((item) => item.id)).toEqual(['r-4', 'r-3', 'r-2', 'r-1']);

    const between = ride({ id: 'r-5', revision: 1, createdAt: '2026-10-31T08:00:00Z' });
    expect(applyPushedRide(SHOWN, between, OPEN).items.map((item) => item.id)).toEqual([
      'r-3',
      'r-2',
      'r-5',
      'r-1',
    ]);
  });

  it('ignore une course absente qui ne correspond pas au filtre', () => {
    const other = ride({
      id: 'r-4',
      status: 'PAYEE',
      revision: 1,
      createdAt: '2026-10-31T10:20:00Z',
    });
    const outcome = applyPushedRide(SHOWN, other, { ...OPEN, filters: { status: ['RECHERCHE'] } });
    expect(outcome).toEqual({ items: SHOWN, change: 'none', resync: false });
  });

  it('n’ajoute pas une course plus ancienne que les pages lues quand d’autres pages restent', () => {
    const old = ride({ id: 'r-0', revision: 1, createdAt: '2026-10-29T08:00:00Z' });
    expect(applyPushedRide(SHOWN, old, { ...OPEN, nextCursor: 'c-2' }).change).toBe('none');
    // Toutes les courses lues : elle prend la dernière place.
    expect(applyPushedRide(SHOWN, old, OPEN).items.map((item) => item.id)).toEqual([
      'r-3',
      'r-2',
      'r-1',
      'r-0',
    ]);
  });

  it('retire une course qui ne correspond plus au filtre', () => {
    const accepted = { ...MIDDLE, status: 'ACCEPTEE' as const, revision: 3 };
    const outcome = applyPushedRide([MIDDLE], accepted, {
      ...OPEN,
      filters: { status: ['RECHERCHE'] },
    });
    expect(outcome).toEqual({ items: [], change: 'removed', resync: false });
  });

  it('volet ouvert : la ligne prend le nouvel état, sans ajout ni retrait, et la liste sera relue', () => {
    const held = { ...OPEN, filters: { status: ['RECHERCHE' as const] }, holdRows: true };
    const accepted = { ...MIDDLE, status: 'ACCEPTEE' as const, revision: 3 };
    const kept = applyPushedRide([MIDDLE], accepted, held);
    expect(kept).toEqual({ items: [accepted], change: 'updated', resync: true });

    const created = ride({
      id: 'r-4',
      status: 'RECHERCHE',
      revision: 1,
      createdAt: '2026-10-31T10:20:00Z',
    });
    expect(applyPushedRide([MIDDLE], created, held)).toEqual({
      items: [MIDDLE],
      change: 'none',
      resync: true,
    });
  });
});

describe('mergeFirstPage', () => {
  it('garde l’état affiché quand il est plus récent que la page relue', () => {
    const pushed = { ...MIDDLE, status: 'ACCEPTEE' as const, revision: 3 };
    const merged = mergeFirstPage([NEWEST, pushed, OLDEST], [NEWEST, MIDDLE, OLDEST]);
    expect(merged.map((item) => item.status)).toEqual(['EN_COURSE', 'ACCEPTEE', 'PAYEE']);
  });

  it('prend la page relue à revision égale ou plus récente', () => {
    const relu = { ...MIDDLE, status: 'ACCEPTEE' as const, revision: 2 };
    expect(mergeFirstPage(SHOWN, [relu])).toEqual([relu]);
  });

  it('ne garde que la page relue : les courses affichées hors de la page en sortent', () => {
    // Plusieurs pages affichées : r-2 et r-1, non relues, ne sont pas gardées sans vérification.
    expect(mergeFirstPage(SHOWN, [NEWEST]).map((item) => item.id)).toEqual(['r-3']);
  });
});

describe('KnownRides', () => {
  const RECHERCHE = { ...MIDDLE, status: 'RECHERCHE' as const, revision: 2 };
  const ACCEPTEE = { ...MIDDLE, status: 'ACCEPTEE' as const, revision: 3 };

  it('écarte un message plus ancien ou identique au dernier état connu, même hors des lignes', () => {
    const known = new KnownRides();
    expect(known.accept(ACCEPTEE)).toBe(true);
    // Révision 2 reçue après la 3 (autre messageId) : ignorée, la course ne réapparaît pas.
    expect(known.accept(RECHERCHE)).toBe(false);
    expect(known.accept({ ...ACCEPTEE })).toBe(false);
    expect(known.get(MIDDLE.id)).toEqual(ACCEPTEE);
    expect(known.accept({ ...ACCEPTEE, status: 'SUR_PLACE', revision: 4 })).toBe(true);
  });

  it('page REST : l’état connu plus récent remplace la réponse, et sort de la page hors filtre', () => {
    const known = new KnownRides();
    known.accept(ACCEPTEE);
    expect(known.reconcilePage([NEWEST, RECHERCHE], { status: ['RECHERCHE'] })).toEqual([]);
    expect(known.reconcilePage([NEWEST, RECHERCHE], {})).toEqual([NEWEST, ACCEPTEE]);
    expect(known.get(MIDDLE.id)).toEqual(ACCEPTEE);
  });

  it('page REST : une réponse plus récente ou identique n’est jamais bloquée', () => {
    const known = new KnownRides();
    known.accept(RECHERCHE);
    expect(known.reconcilePage([RECHERCHE], { status: ['RECHERCHE'] })).toEqual([RECHERCHE]);
    expect(known.reconcilePage([ACCEPTEE], {})).toEqual([ACCEPTEE]);
    expect(known.get(MIDDLE.id)).toEqual(ACCEPTEE);
    // La réponse fait foi pour les messages suivants.
    expect(known.accept(RECHERCHE)).toBe(false);
    // À revision égale, la réponse est prise telle quelle ; un message identique est ignoré.
    const relu = { ...ACCEPTEE, status: 'SUR_PLACE' as const };
    expect(known.remember(relu)).toEqual(relu);
    expect(known.accept(ACCEPTEE)).toBe(false);
  });

  it('reste bornée : la course touchée le moins récemment est oubliée la première', () => {
    const known = new KnownRides(2);
    known.accept(NEWEST);
    known.accept(MIDDLE);
    known.remember(NEWEST);
    known.accept(OLDEST);
    expect(known.size).toBe(2);
    expect(known.get(MIDDLE.id)).toBeUndefined();
    expect(known.get(NEWEST.id)).toEqual(NEWEST);
    expect(known.get(OLDEST.id)).toEqual(OLDEST);
  });
});
