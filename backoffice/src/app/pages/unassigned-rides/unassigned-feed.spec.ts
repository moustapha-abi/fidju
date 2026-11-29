import { ride } from '../../../testing/ride-fixtures';
import { Ride } from '../../api/ride.models';
import { KnownRides } from '../rides/ride-feed';
import {
  applyPushedToQueue,
  AWAITING_OPERATOR_FILTERS,
  compareQueue,
  isAwaitingOperator,
  newestQueueKey,
  QueueContext,
} from './unassigned-feed';

function waiting(id: string, createdAt: string, overrides: Partial<Ride> = {}): Ride {
  return ride({ id, status: 'DISPATCH_OPERATEUR', revision: 4, createdAt, ...overrides });
}

const A = waiting('r-a', '2026-11-28T09:00:00Z');
const B = waiting('r-b', '2026-11-28T09:10:00Z');
const C = waiting('r-c', '2026-11-28T09:20:00Z');

const ALL_READ: QueueContext = { nextCursor: null, pageBound: null, holdRows: false };

describe('File « Demandes sans chauffeur » : règle de fusion des messages', () => {
  it('ne reconnaît que le statut DISPATCH_OPERATEUR', () => {
    expect(isAwaitingOperator({ status: 'DISPATCH_OPERATEUR' })).toBe(true);
    for (const status of ['RECHERCHE', 'ACCEPTEE', 'ANNULEE', 'TERMINEE'] as const) {
      expect(isAwaitingOperator({ status })).toBe(false);
    }
  });

  it('ordonne par heure de création, puis par identifiant (ordre du serveur)', () => {
    expect(compareQueue(A, B)).toBeLessThan(0);
    expect(compareQueue(C, B)).toBeGreaterThan(0);
    const same = '2026-11-28T09:00:00Z';
    expect(
      compareQueue({ createdAt: same, id: 'r-1' }, { createdAt: same, id: 'r-2' }),
    ).toBeLessThan(0);
    expect(compareQueue({ createdAt: same, id: 'r-1' }, { createdAt: same, id: 'r-1' })).toBe(0);
  });

  it('place une demande entrante entre deux demandes, à sa place par heure de création', () => {
    const middle = waiting('r-m', '2026-11-28T09:15:00Z', { revision: 1 });
    const outcome = applyPushedToQueue([A, B, C], middle, ALL_READ);
    expect(outcome.change).toBe('added');
    expect(outcome.items.map((item) => item.id)).toEqual(['r-a', 'r-b', 'r-m', 'r-c']);
    expect(outcome.resync).toBe(false);
  });

  it('place une demande plus récente à la fin, plus ancienne en tête, dans une liste vide aussi', () => {
    const newest = waiting('r-n', '2026-11-28T10:00:00Z');
    const oldest = waiting('r-o', '2026-11-28T08:00:00Z');
    expect(applyPushedToQueue([A, B], newest, ALL_READ).items.map((i) => i.id)).toEqual([
      'r-a',
      'r-b',
      'r-n',
    ]);
    expect(applyPushedToQueue([A, B], oldest, ALL_READ).items.map((i) => i.id)).toEqual([
      'r-o',
      'r-a',
      'r-b',
    ]);
    expect(applyPushedToQueue([], newest, ALL_READ).items).toEqual([newest]);
  });

  it('départage deux demandes de même heure par l’identifiant', () => {
    const first = waiting('r-1', '2026-11-28T09:00:00Z');
    const second = waiting('r-2', '2026-11-28T09:00:00Z');
    expect(applyPushedToQueue([second], first, ALL_READ).items.map((i) => i.id)).toEqual([
      'r-1',
      'r-2',
    ]);
  });

  it('retire une demande qui quitte le statut, sans toucher aux autres', () => {
    const taken = { ...B, status: 'ACCEPTEE' as const, revision: 5 };
    const outcome = applyPushedToQueue([A, B, C], taken, ALL_READ);
    expect(outcome.change).toBe('removed');
    expect(outcome.items.map((item) => item.id)).toEqual(['r-a', 'r-c']);
  });

  it('met à jour la ligne d’une demande qui reste en attente (RIDE_UPDATED)', () => {
    const edited = { ...B, revision: 5, dropoff: null };
    const outcome = applyPushedToQueue([A, B, C], edited, ALL_READ);
    expect(outcome.change).toBe('updated');
    expect(outcome.items[1]).toBe(edited);
    expect(outcome.resync).toBe(false);
  });

  it('ignore un état plus ancien ou identique à la ligne affichée', () => {
    for (const revision of [3, 4]) {
      const outcome = applyPushedToQueue([A, B], { ...B, status: 'ACCEPTEE', revision }, ALL_READ);
      expect(outcome.change).toBe('none');
      expect(outcome.items.map((item) => item.id)).toEqual(['r-a', 'r-b']);
    }
  });

  it('ignore une course absente qui n’attend pas l’opérateur', () => {
    const searching = ride({ id: 'r-s', status: 'RECHERCHE', createdAt: '2026-11-28T09:30:00Z' });
    expect(applyPushedToQueue([A], searching, ALL_READ).change).toBe('none');
  });

  describe('pages suivantes à lire', () => {
    const BOUND = { createdAt: B.createdAt, id: B.id };
    const PAGED: QueueContext = { nextCursor: 'curseur-2', pageBound: BOUND, holdRows: false };

    it('ignore une demande plus récente que la dernière lue : « Afficher plus » la lira', () => {
      const outcome = applyPushedToQueue([A, B], C, PAGED);
      expect(outcome.change).toBe('none');
      expect(outcome.resync).toBe(false);
    });

    it('ajoute une demande placée avant la borne', () => {
      const inside = waiting('r-i', '2026-11-28T09:05:00Z');
      expect(applyPushedToQueue([A, B], inside, PAGED).items.map((i) => i.id)).toEqual([
        'r-a',
        'r-i',
        'r-b',
      ]);
    });

    it('garde la borne même si la dernière demande lue a quitté la liste', () => {
      expect(applyPushedToQueue([A], C, PAGED).change).toBe('none');
    });

    it('ignore la demande, sans borne connue, tant qu’une page reste à lire', () => {
      expect(
        applyPushedToQueue([], A, { nextCursor: 'curseur-2', pageBound: null, holdRows: false })
          .change,
      ).toBe('none');
    });
  });

  describe('volet ouvert', () => {
    const HELD: QueueContext = { ...ALL_READ, holdRows: true };

    it('n’ajoute aucune ligne : relecture à la fermeture du volet', () => {
      const outcome = applyPushedToQueue([A, B], C, HELD);
      expect(outcome.change).toBe('none');
      expect(outcome.items).toEqual([A, B]);
      expect(outcome.resync).toBe(true);
    });

    it('ne retire aucune ligne : la ligne prend le nouvel état, relecture à la fermeture', () => {
      const taken = { ...B, status: 'ACCEPTEE' as const, revision: 5 };
      const outcome = applyPushedToQueue([A, B], taken, HELD);
      expect(outcome.change).toBe('updated');
      expect(outcome.items.map((item) => item.id)).toEqual(['r-a', 'r-b']);
      expect(outcome.items[1].status).toBe('ACCEPTEE');
      expect(outcome.resync).toBe(true);
    });

    it('met à jour une ligne qui reste en attente, sans relecture', () => {
      const outcome = applyPushedToQueue([A, B], { ...B, revision: 5 }, HELD);
      expect(outcome.change).toBe('updated');
      expect(outcome.resync).toBe(false);
    });
  });

  describe('borne des pages lues', () => {
    it('est la demande la plus récente de la page, ou la précédente si la page est vide', () => {
      expect(newestQueueKey([A, B, C])).toEqual({ createdAt: C.createdAt, id: C.id });
      expect(newestQueueKey([])).toBeNull();
      const previous = { createdAt: C.createdAt, id: C.id };
      expect(newestQueueKey([A], previous)).toEqual(previous);
      expect(newestQueueKey([], previous)).toEqual(previous);
    });
  });

  describe('dernier état connu (KnownRides, filtre DISPATCH_OPERATEUR)', () => {
    it('une réponse REST plus ancienne que l’état poussé n’est pas affichée telle quelle', () => {
      const known = new KnownRides();
      expect(known.accept({ ...B, status: 'ACCEPTEE', revision: 5 })).toBe(true);
      const page = known.reconcilePage([A, B], AWAITING_OPERATOR_FILTERS);
      expect(page.items.map((item) => item.id)).toEqual(['r-a']);
      // L'état connu n'est plus en attente : rien à relire.
      expect(page.incomplete).toBe(false);
    });

    it('un état plus ancien reçu après une sortie de la file ne la fait pas réapparaître', () => {
      const known = new KnownRides();
      expect(known.accept({ ...B, status: 'ACCEPTEE', revision: 5 })).toBe(true);
      expect(known.accept(B)).toBe(false);
    });

    it('une réponse plus ancienne d’une demande encore en attente sans état complet rend la page incomplète', () => {
      const known = new KnownRides();
      expect(known.accept({ ...B, revision: 6 })).toBe(true);
      const page = known.reconcilePage([A, B], AWAITING_OPERATOR_FILTERS);
      expect(page.items.map((item) => item.id)).toEqual(['r-a']);
      expect(page.incomplete).toBe(true);
    });
  });
});
