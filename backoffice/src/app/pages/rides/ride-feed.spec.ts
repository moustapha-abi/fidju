import { ride } from '../../../testing/ride-fixtures';
import { Ride } from '../../api/ride.models';
import { RealtimeEnvelope } from '../../realtime/realtime.service';
import {
  applyPushedRide,
  KnownRides,
  mergeFirstPage,
  oldestCreatedAt,
  rideFromFleetMessage,
  rideFromRideMessage,
} from './ride-feed';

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

const OPEN = { filters: {}, nextCursor: null, pageBound: OLDEST.createdAt, holdRows: false };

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

describe('rideFromRideMessage (/topic/rides/{rideId}/status)', () => {
  const data = { rideId: MIDDLE.id, revision: MIDDLE.revision, ride: MIDDLE };

  it('rend la course des deux types de statut et des quatre messages du cycle du paiement', () => {
    for (const type of [
      'RIDE_STATUS_CHANGED',
      'RIDE_UPDATED',
      'PAYMENT_AWAITED',
      'PAYMENT_STATUS_CHANGED',
      'PAYMENT_TIMEOUT',
      'PAYMENT_RECEIVED',
    ]) {
      expect(rideFromRideMessage(message(data, type))).toEqual(MIDDLE);
    }
  });

  it('ignore un type inconnu et applique les mêmes contrôles de cohérence', () => {
    expect(rideFromRideMessage(message(data, 'PAYMENT_REFUNDED'))).toBeNull();
    expect(rideFromRideMessage(message({ ...data, revision: 3 }, 'PAYMENT_TIMEOUT'))).toBeNull();
    expect(
      rideFromRideMessage(message({ ...data, rideId: 'autre' }, 'PAYMENT_RECEIVED')),
    ).toBeNull();
    expect(rideFromRideMessage(message({ ride: null }, 'PAYMENT_AWAITED'))).toBeNull();
  });

  it('les listes (/topic/fleet/rides) n’appliquent pas PAYMENT_TIMEOUT : il ne modifie pas la course', () => {
    expect(rideFromFleetMessage(message(data, 'PAYMENT_TIMEOUT'))).toBeNull();
    expect(rideFromFleetMessage(message(data, 'PAYMENT_RECEIVED'))).toBeNull();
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
    // Créée à la date de la borne : sa place dépend de l'ordre de la page suivante.
    const tied = ride({ id: 'r-00', revision: 1, createdAt: OLDEST.createdAt });
    expect(applyPushedRide(SHOWN, tied, { ...OPEN, nextCursor: 'c-2' }).change).toBe('none');
    // Toutes les courses lues : elle prend la dernière place.
    expect(applyPushedRide(SHOWN, old, OPEN).items.map((item) => item.id)).toEqual([
      'r-3',
      'r-2',
      'r-1',
      'r-0',
    ]);
  });

  it('liste vidée par le filtre avec d’autres pages : ajoute une course récente, laisse une plus ancienne que la borne', () => {
    // Toutes les courses affichées ont quitté le filtre : il ne reste aucune ligne pour situer la
    // nouvelle course, mais la borne des pages lues est gardée.
    const context = {
      filters: { status: ['RECHERCHE' as const] },
      nextCursor: 'c-2',
      pageBound: OLDEST.createdAt,
      holdRows: false,
    };
    const recent = ride({
      id: 'r-4',
      status: 'RECHERCHE',
      revision: 1,
      createdAt: '2026-10-31T10:20:00Z',
    });
    expect(applyPushedRide([], recent, context)).toEqual({
      items: [recent],
      change: 'added',
      resync: false,
    });

    // Plus récente que la borne mais plus ancienne que les lignes restantes : dernière place.
    const afterBound = ride({
      id: 'r-5',
      status: 'RECHERCHE',
      revision: 1,
      createdAt: '2026-10-30T20:00:00Z',
    });
    expect(applyPushedRide([recent], afterBound, context).items.map((item) => item.id)).toEqual([
      'r-4',
      'r-5',
    ]);

    // Plus ancienne que la borne : « Afficher plus » la lira.
    const older = ride({
      id: 'r-0',
      status: 'RECHERCHE',
      revision: 1,
      createdAt: '2026-10-29T08:00:00Z',
    });
    expect(applyPushedRide([], older, context)).toEqual({
      items: [],
      change: 'none',
      resync: false,
    });

    // Sans borne (aucune course lue) alors que des pages restent : rien n'est ajouté.
    expect(applyPushedRide([], recent, { ...context, pageBound: null }).change).toBe('none');
    // Sans page suivante, la borne ne compte pas.
    expect(applyPushedRide([], older, { ...context, nextCursor: null }).change).toBe('added');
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

describe('oldestCreatedAt', () => {
  it('rend la date de création la plus ancienne de la page et de la borne précédente', () => {
    expect(oldestCreatedAt(SHOWN)).toBe(OLDEST.createdAt);
    expect(oldestCreatedAt([NEWEST], MIDDLE.createdAt)).toBe(MIDDLE.createdAt);
    expect(oldestCreatedAt([OLDEST], MIDDLE.createdAt)).toBe(OLDEST.createdAt);
    expect(oldestCreatedAt([], MIDDLE.createdAt)).toBe(MIDDLE.createdAt);
    expect(oldestCreatedAt([])).toBeNull();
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
  const stamp = (item: Ride) => ({
    id: item.id,
    revision: item.revision,
    status: item.status,
    createdAt: item.createdAt,
  });

  it('écarte un message plus ancien ou identique au dernier état connu, même hors des lignes', () => {
    const known = new KnownRides();
    expect(known.accept(ACCEPTEE)).toBe(true);
    // Révision 2 reçue après la 3 (autre messageId) : ignorée, la course ne réapparaît pas.
    expect(known.accept(RECHERCHE)).toBe(false);
    expect(known.accept({ ...ACCEPTEE })).toBe(false);
    expect(known.get(MIDDLE.id)).toEqual(stamp(ACCEPTEE));
    expect(known.accept({ ...ACCEPTEE, status: 'SUR_PLACE', revision: 4 })).toBe(true);
  });

  it('ne garde qu’une projection : ni client, ni chauffeur, ni lieu, ni motif d’annulation', () => {
    const known = new KnownRides();
    const cancelled = ride({
      id: 'r-9',
      status: 'ANNULEE',
      revision: 6,
      passenger: { id: null, displayName: 'Client fictif', phoneNumber: '+221770000000' },
      driver: { id: 'd-1', firstName: 'Chauffeur', lastName: 'Fictif' },
      cancellation: {
        cancelledBy: { userId: null, role: 'OPERATOR' },
        reason: 'Motif fictif',
        cancelledAt: '2026-10-31T10:20:00Z',
      },
    });
    // Course hors du filtre affiché, reçue par message, puis relue par REST.
    expect(known.accept(cancelled)).toBe(true);
    expect(known.reconcilePage([cancelled], { status: ['RECHERCHE'] }).items).toEqual([]);

    const kept = known.get('r-9');
    expect(kept).toEqual({
      id: 'r-9',
      revision: 6,
      status: 'ANNULEE',
      createdAt: cancelled.createdAt,
    });
    expect(Object.keys(kept ?? {}).sort()).toEqual(['createdAt', 'id', 'revision', 'status']);
    expect(kept).not.toHaveProperty('passenger');
    expect(kept).not.toHaveProperty('driver');
    expect(kept).not.toHaveProperty('pickup');
    expect(kept).not.toHaveProperty('dropoff');
    expect(kept).not.toHaveProperty('cancellation');
  });

  it('page REST plus ancienne que l’état connu : retirée sans état complet, et sort hors filtre', () => {
    const known = new KnownRides();
    known.accept(ACCEPTEE);
    // État connu hors du filtre : la course en serait sortie de toute façon.
    expect(known.reconcilePage([NEWEST, RECHERCHE], { status: ['RECHERCHE'] })).toEqual({
      items: [],
      incomplete: false,
    });
    // État connu dans le filtre, sans état complet sous la main : retirée, page à relire.
    expect(known.reconcilePage([NEWEST, RECHERCHE], {})).toEqual({
      items: [NEWEST],
      incomplete: true,
    });
    expect(known.get(MIDDLE.id)).toEqual(stamp(ACCEPTEE));
  });

  it('page REST plus ancienne que l’état connu : prend l’état complet le plus récent sous la main', () => {
    const known = new KnownRides();
    const SUR_PLACE = { ...MIDDLE, status: 'SUR_PLACE' as const, revision: 4 };
    known.accept(SUR_PLACE);
    // Ligne affichée (révision 3) et message en attente (révision 4) : le plus récent l'emporte.
    expect(known.reconcilePage([NEWEST, RECHERCHE], {}, [ACCEPTEE, SUR_PLACE])).toEqual({
      items: [NEWEST, SUR_PLACE],
      incomplete: false,
    });
    // L'état repris est vérifié contre le filtre.
    expect(known.reconcilePage([RECHERCHE], { status: ['RECHERCHE'] }, [SUR_PLACE]).items).toEqual(
      [],
    );
    // Un état sous la main qui n'est pas plus récent que la réponse n'est pas repris.
    expect(known.reconcilePage([RECHERCHE], {}, [RECHERCHE]).items).toEqual([]);
  });

  it('page REST : une réponse plus récente ou identique n’est jamais bloquée', () => {
    const known = new KnownRides();
    known.accept(RECHERCHE);
    expect(known.reconcilePage([RECHERCHE], { status: ['RECHERCHE'] }).items).toEqual([RECHERCHE]);
    expect(known.reconcilePage([ACCEPTEE], {}).items).toEqual([ACCEPTEE]);
    expect(known.get(MIDDLE.id)).toEqual(stamp(ACCEPTEE));
    // La réponse fait foi pour les messages suivants.
    expect(known.accept(RECHERCHE)).toBe(false);
    // À revision égale, la réponse est prise telle quelle ; un message identique est ignoré.
    const relu = { ...ACCEPTEE, status: 'SUR_PLACE' as const };
    expect(known.remember(relu)).toBe(true);
    expect(known.get(MIDDLE.id)).toEqual(stamp(relu));
    expect(known.accept(ACCEPTEE)).toBe(false);
    // Plus ancienne : refusée, l'état connu reste.
    expect(known.remember(RECHERCHE)).toBe(false);
    expect(known.get(MIDDLE.id)).toEqual(stamp(relu));
  });

  it('reste bornée : la course touchée le moins récemment est oubliée la première', () => {
    const known = new KnownRides(2);
    known.accept(NEWEST);
    known.accept(MIDDLE);
    known.remember(NEWEST);
    known.accept(OLDEST);
    expect(known.size).toBe(2);
    expect(known.get(MIDDLE.id)).toBeUndefined();
    expect(known.get(NEWEST.id)).toEqual(stamp(NEWEST));
    expect(known.get(OLDEST.id)).toEqual(stamp(OLDEST));
  });

  it('se vide entièrement (destruction de la page)', () => {
    const known = new KnownRides();
    known.accept(NEWEST);
    known.remember(MIDDLE);
    known.clear();
    expect(known.size).toBe(0);
    expect(known.get(NEWEST.id)).toBeUndefined();
    // Plus rien ne bloque : un état quelconque est de nouveau accepté.
    expect(known.accept(NEWEST)).toBe(true);
  });
});
