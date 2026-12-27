import {
  maintenanceDueAlert,
  outOfZoneAlert,
  safetyAlert,
  silentAlert,
  heldAlert,
} from '../../testing/tracking-fixtures';
import { Alert } from '../api/alert.models';
import {
  AlertFeed,
  alertFromMessage,
  applyAlert,
  KNOWN_ALERTS_LIMIT,
  projectAlert,
} from './alert-feed';
import { RealtimeEnvelope } from './realtime.service';

let sequence = 0;

/** Message de `/topic/alerts` (`websocket.md`, section 3.3), données fictives. */
function message(alert: unknown, type = 'ALERT_RAISED'): RealtimeEnvelope {
  sequence += 1;
  return {
    type,
    messageId: `m-${sequence}`,
    sentAt: '2026-11-05T10:42:00Z',
    data: { alert } as Record<string, unknown>,
  };
}

const OPEN = silentAlert({ id: 'a-1', createdAt: '2026-11-05T10:38:12Z' });
const ACKNOWLEDGED = silentAlert({
  id: 'a-1',
  createdAt: '2026-11-05T10:38:12Z',
  status: 'ACKNOWLEDGED',
  acknowledgedAt: '2026-11-05T10:41:00Z',
  acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: 'Nom à ne pas garder' },
  acknowledgementComment: 'Chauffeur joint (démo)',
});
const RESOLVED = silentAlert({
  id: 'a-1',
  createdAt: '2026-11-05T10:38:12Z',
  status: 'RESOLVED',
  resolvedAt: '2026-11-05T10:42:00Z',
});
/** Plus ancienne que `OPEN`. */
const OLDER = silentAlert({
  id: 'a-0',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  createdAt: '2026-11-05T10:30:00Z',
});
/** Plus récente que `OPEN`. */
const NEWER = silentAlert({
  id: 'a-2',
  vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  createdAt: '2026-11-05T10:41:30Z',
});

const ids = (items: readonly Alert[]) => items.map((alert) => alert.id);

describe('projectAlert', () => {
  it('ne garde d’une tablette silencieuse que les champs affichés', () => {
    const projected = projectAlert(
      {
        ...ACKNOWLEDGED,
        passenger: { id: 'p-1', displayName: 'Passager', phoneNumber: '+221770000000' },
        raisedBy: { userId: 'u-1', role: 'PASSENGER' },
        driver: { id: 'd-2', firstName: 'Fatou', lastName: 'DÉMO', contactPhoneNumber: '+22177' },
        vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02', imei: '000' },
        rideId: 'r-1',
        shiftId: 's-1',
        escalatedBySmsAt: '2026-11-05T10:41:00Z',
      },
      ['TABLET_SILENT'],
    );

    expect(projected).toEqual({
      id: 'a-1',
      type: 'TABLET_SILENT',
      status: 'ACKNOWLEDGED',
      vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
      createdAt: '2026-11-05T10:38:12Z',
      acknowledgedAt: '2026-11-05T10:41:00Z',
      acknowledgedBy: { role: 'OPERATOR' },
      acknowledgementComment: 'Chauffeur joint (démo)',
      driver: { id: 'd-2', firstName: 'Fatou', lastName: 'DÉMO' },
      position: OPEN.position,
      positionRecordedAt: OPEN.positionRecordedAt,
    });
  });

  it('ne garde d’un entretien dû ni chauffeur ni position, mais son plan et son échéance', () => {
    const projected = projectAlert(
      maintenanceDueAlert({
        driver: { id: 'd-1', firstName: 'Aliou' },
        position: { lat: 12.5, lng: -16.2 },
      }),
      ['MAINTENANCE_DUE'],
    );

    expect(projected).not.toHaveProperty('driver');
    expect(projected).not.toHaveProperty('position');
    expect(projected).toMatchObject({
      type: 'MAINTENANCE_DUE',
      maintenancePlanId: 'p1',
      maintenancePlanLabel: 'Vidange (démo)',
      dueOdometerKm: 12500,
    });
  });

  it('écarte une alerte d’un type non suivi, ou hors du contrat', () => {
    expect(projectAlert(OPEN, ['MAINTENANCE_DUE'])).toBeNull();
    expect(projectAlert({ ...OPEN, id: '' }, ['TABLET_SILENT'])).toBeNull();
    expect(projectAlert({ ...OPEN, status: 'CLOSED' }, ['TABLET_SILENT'])).toBeNull();
    expect(projectAlert({ ...OPEN, createdAt: 'hier' }, ['TABLET_SILENT'])).toBeNull();
    expect(projectAlert(null, ['TABLET_SILENT'])).toBeNull();
    expect(projectAlert([OPEN], ['TABLET_SILENT'])).toBeNull();
  });

  it('remplace une position, un véhicule ou un auteur invalides par null', () => {
    const projected = projectAlert(
      {
        ...OPEN,
        position: { lat: 120, lng: 0 },
        vehicle: { id: 'v-2' },
        acknowledgedBy: { role: 'PIRATE' },
      },
      ['TABLET_SILENT'],
    );
    expect(projected?.position).toBeNull();
    expect(projected?.vehicle).toBeNull();
    expect(projected?.acknowledgedBy).toBeNull();
  });
});

describe('alertFromMessage', () => {
  it('lit ALERT_RAISED et ALERT_UPDATED, et ignore tout autre type de message', () => {
    expect(alertFromMessage(message(OPEN), ['TABLET_SILENT'])?.id).toBe('a-1');
    expect(alertFromMessage(message(OPEN, 'ALERT_UPDATED'), ['TABLET_SILENT'])?.id).toBe('a-1');
    expect(alertFromMessage(message(OPEN, 'ALERT_DELETED'), ['TABLET_SILENT'])).toBeNull();
    expect(
      alertFromMessage({ ...message(OPEN), data: { autre: OPEN } }, ['TABLET_SILENT']),
    ).toBeNull();
  });

  it.each([
    'OUT_OF_ZONE',
    'SAFETY',
    'MAINTENANCE_DUE',
    'DRIVER_LICENSE_EXPIRING',
    'OFF_DUTY_MOVEMENT',
    'OFF_SCHEDULE_SHIFT',
  ] as const)('ignore une alerte %s pour un écran qui ne suit que TABLET_SILENT', (type) => {
    // ALERT_RAISED complet, chauffeur et position compris : rien n'en est retenu.
    const feed = new AlertFeed(['TABLET_SILENT']);
    const raised = message({ ...OPEN, id: `autre-${type}`, type });
    expect(alertFromMessage(raised, ['TABLET_SILENT'])).toBeNull();
    expect(feed.accept(raised)).toBeNull();
    expect(feed.size).toBe(0);
    feed.beginRead();
    expect(feed.reconcile([], [])).toEqual([]);
  });

  it.each([
    'TABLET_SILENT',
    'OUT_OF_ZONE',
    'SAFETY',
    'DRIVER_LICENSE_EXPIRING',
    'OFF_DUTY_MOVEMENT',
    'OFF_SCHEDULE_SHIFT',
  ] as const)('ignore une alerte %s pour un écran qui ne suit que MAINTENANCE_DUE', (type) => {
    const feed = new AlertFeed(['MAINTENANCE_DUE']);
    expect(feed.accept(message({ ...OPEN, id: `autre-${type}`, type }))).toBeNull();
    expect(feed.size).toBe(0);
  });
});

describe('applyAlert', () => {
  it('ajoute une nouvelle alerte à sa place, de la plus récente à la plus ancienne', () => {
    expect(ids(applyAlert([OPEN, OLDER], NEWER).items)).toEqual(['a-2', 'a-1', 'a-0']);
    const between = silentAlert({ id: 'a-x', createdAt: '2026-11-05T10:35:00Z' });
    const outcome = applyAlert([OPEN, OLDER], between);
    expect(outcome.change).toBe('added');
    expect(ids(outcome.items)).toEqual(['a-1', 'a-x', 'a-0']);
    expect(ids(applyAlert([], OPEN).items)).toEqual(['a-1']);
  });

  it('remplace une alerte affichée et retire une alerte close', () => {
    const updated = applyAlert([NEWER, OPEN], ACKNOWLEDGED);
    expect(updated.change).toBe('updated');
    expect(updated.items[1].status).toBe('ACKNOWLEDGED');

    const removed = applyAlert([NEWER, OPEN], RESOLVED);
    expect(removed.change).toBe('removed');
    expect(ids(removed.items)).toEqual(['a-2']);

    const absent = applyAlert([NEWER], RESOLVED);
    expect(absent.change).toBe('none');
  });
});

describe('AlertFeed', () => {
  let feed: AlertFeed;

  beforeEach(() => {
    feed = new AlertFeed(['TABLET_SILENT']);
  });

  it('applique ALERT_RAISED d’une alerte inconnue, puis ALERT_UPDATED plus avancé', () => {
    expect(feed.accept(message(OPEN))?.status).toBe('OPEN');
    const acknowledged = feed.accept(message(ACKNOWLEDGED, 'ALERT_UPDATED'));
    expect(acknowledged?.status).toBe('ACKNOWLEDGED');
    expect(acknowledged?.acknowledgedBy).toEqual({ role: 'OPERATOR' });
    expect(feed.accept(message(RESOLVED, 'ALERT_UPDATED'))?.status).toBe('RESOLVED');
  });

  it('ignore un message plus ancien ou identique à l’état déjà appliqué', () => {
    feed.accept(message(ACKNOWLEDGED, 'ALERT_UPDATED'));
    // ALERT_RAISED arrivé en retard, après la prise en charge.
    expect(feed.accept(message(OPEN))).toBeNull();
    expect(feed.accept(message(ACKNOWLEDGED, 'ALERT_UPDATED'))).toBeNull();

    feed.accept(message(RESOLVED, 'ALERT_UPDATED'));
    expect(feed.accept(message(ACKNOWLEDGED, 'ALERT_UPDATED'))).toBeNull();
  });

  it('ignore les types non suivis sans rien retenir', () => {
    expect(feed.accept(message({ ...OPEN, type: 'SAFETY' }))).toBeNull();
    expect(feed.size).toBe(0);
  });

  it('prend une réponse REST au moins aussi avancée que l’état connu', () => {
    feed.accept(message(OPEN));
    feed.beginRead();
    expect(feed.reconcile([ACKNOWLEDGED], [OPEN])[0].status).toBe('ACKNOWLEDGED');
    // À statut égal, la réponse est prise telle quelle (libellé actuel du plan, contrat 3.6.0).
    feed.beginRead();
    const relabelled = { ...ACKNOWLEDGED, acknowledgementComment: 'Relu' };
    expect(feed.reconcile([relabelled], [ACKNOWLEDGED])[0].acknowledgementComment).toBe('Relu');
  });

  it('garde l’état poussé quand la réponse REST est plus ancienne, et ne fait jamais réapparaître une alerte close', () => {
    feed.beginRead();
    feed.accept(message(ACKNOWLEDGED, 'ALERT_UPDATED'));
    // Réponse construite avant la prise en charge.
    const kept = feed.reconcile([OPEN], [ACKNOWLEDGED]);
    expect(kept).toHaveLength(1);
    expect(kept[0].status).toBe('ACKNOWLEDGED');

    feed.accept(message(RESOLVED, 'ALERT_UPDATED'));
    feed.beginRead();
    expect(feed.reconcile([ACKNOWLEDGED], [])).toEqual([]);
  });

  it('ajoute une alerte poussée pendant la lecture et absente de la réponse', () => {
    feed.beginRead();
    feed.accept(message(NEWER));
    expect(ids(feed.reconcile([OPEN, OLDER], []))).toEqual(['a-2', 'a-1', 'a-0']);
  });

  it('retire une alerte affichée que la réponse ne contient plus (fermeture perdue pendant une coupure)', () => {
    feed.accept(message(OPEN));
    // Lecture commencée après le message : la réponse fait foi.
    feed.beginRead();
    expect(feed.reconcile([NEWER], [OPEN])).toEqual([projectAlert(NEWER, ['TABLET_SILENT'])]);
  });

  it('ne garde d’une alerte rendue par une action que si elle n’est pas plus ancienne', () => {
    feed.accept(message(RESOLVED, 'ALERT_UPDATED'));
    expect(feed.remember(ACKNOWLEDGED)).toBeNull();
    expect(new AlertFeed(['TABLET_SILENT']).remember(ACKNOWLEDGED)?.acknowledgedBy).toEqual({
      role: 'OPERATOR',
    });
  });

  it('borne le nombre d’alertes retenues et se vide', () => {
    const small = new AlertFeed(['TABLET_SILENT'], 2);
    for (const id of ['x-1', 'x-2', 'x-3']) {
      small.accept(message(silentAlert({ id })));
    }
    expect(small.size).toBe(2);
    // La plus ancienne a été oubliée : son état est de nouveau accepté.
    expect(small.accept(message(silentAlert({ id: 'x-1' })))).not.toBeNull();
    small.clear();
    expect(small.size).toBe(0);
    expect(KNOWN_ALERTS_LIMIT).toBeGreaterThanOrEqual(100);
  });
});

describe('projectAlert : sortie de zone (OUT_OF_ZONE)', () => {
  it('garde le premier point hors zone et son heure, ni chauffeur, ni course, ni service', () => {
    const alert = projectAlert(
      outOfZoneAlert({ rideId: 'r-1', acknowledgementComment: 'Vu (démo)' }),
      ['OUT_OF_ZONE'],
    );

    expect(alert).toMatchObject({
      type: 'OUT_OF_ZONE',
      status: 'OPEN',
      vehicle: { plateNumber: 'DEMO-ZG-02' },
      position: { lat: 12.5712, lng: -16.2005 },
      positionRecordedAt: '2026-11-05T10:37:30Z',
      acknowledgementComment: 'Vu (démo)',
    });
    const kept = JSON.stringify(alert);
    expect(kept).not.toContain('Fatou');
    expect(kept).not.toContain('r-1');
    expect(kept).not.toContain('shiftId');
  });

  it('accepte une sortie sans position', () => {
    const alert = projectAlert(outOfZoneAlert({ position: null, positionRecordedAt: null }), [
      'OUT_OF_ZONE',
    ]);

    expect(alert).toMatchObject({ position: null, positionRecordedAt: null });
  });
});

describe('projectAlert : alerte de sécurité (SAFETY)', () => {
  it('garde l’auteur, le passager, le chauffeur, la course, la position et l’escalade', () => {
    const alert = projectAlert(safetyAlert({ escalatedBySmsAt: '2026-11-05T10:44:00Z' }), [
      'SAFETY',
    ]);

    expect(alert).toMatchObject({
      type: 'SAFETY',
      rideId: '0193f0c2-0000-7000-8000-0000000000f2',
      raisedBy: { role: 'PASSENGER', displayName: 'Aminata' },
      passenger: { displayName: 'Aminata' },
      driver: { firstName: 'Fatou', lastName: 'DÉMO' },
      position: { lat: 12.5598, lng: -16.2801 },
      escalatedBySmsAt: '2026-11-05T10:44:00Z',
    });
  });

  it('ne garde ni numéro de téléphone ni identifiant du compte de l’auteur', () => {
    const alert = projectAlert(
      {
        ...safetyAlert(),
        passenger: { id: 'p-1', displayName: 'Aminata', phoneNumber: '+221770000000' },
        raisedBy: {
          userId: 'u-1',
          role: 'DRIVER',
          displayName: 'Fatou',
          phoneNumber: '+221780000000',
        },
      },
      ['SAFETY'],
    );

    expect(alert?.passenger).toEqual({ id: 'p-1', displayName: 'Aminata' });
    expect(alert?.raisedBy).toEqual({ role: 'DRIVER', displayName: 'Fatou' });
    expect(JSON.stringify(alert)).not.toMatch(/2217|phone|userId/i);
  });

  it('accepte une alerte sans passager, sans auteur ni position', () => {
    const alert = projectAlert(
      { ...safetyAlert(), passenger: null, raisedBy: null, position: null, rideId: null },
      ['SAFETY'],
    );

    expect(alert).toMatchObject({ passenger: null, raisedBy: null, position: null, rideId: null });
  });

  it('un rôle d’auteur inconnu n’est pas gardé', () => {
    const alert = projectAlert({ ...safetyAlert(), raisedBy: { role: 'ROOT' } }, ['SAFETY']);

    expect(alert?.raisedBy).toBeNull();
  });

  it('les champs propres à SAFETY ne passent pas pour une tablette silencieuse', () => {
    const alert = projectAlert(
      { ...silentAlert(), passenger: { id: 'p-1', displayName: 'Aminata' } },
      ['TABLET_SILENT'],
    );

    expect(alert).not.toHaveProperty('passenger');
    expect(alert).not.toHaveProperty('raisedBy');
  });
});

describe('AlertFeed : SMS d’escalade d’une alerte de sécurité', () => {
  const RAISED = safetyAlert({ id: 's-1', createdAt: '2026-11-05T10:42:00Z' });
  const ESCALATED = { ...RAISED, escalatedBySmsAt: '2026-11-05T10:44:00Z' };
  const ACKED = { ...ESCALATED, status: 'ACKNOWLEDGED' as const };

  it('applique l’ALERT_UPDATED d’escalade, de même statut, mais pas un message d’avant l’escalade', () => {
    const feed = new AlertFeed(['SAFETY']);
    expect(feed.accept(message(RAISED))).not.toBeNull();

    expect(feed.accept(message(ESCALATED, 'ALERT_UPDATED'))?.escalatedBySmsAt).toBe(
      '2026-11-05T10:44:00Z',
    );
    // Le message de création rejoué après l'escalade est plus ancien : ignoré.
    expect(feed.accept(message(RAISED))).toBeNull();
    // Un doublon de l'escalade est ignoré.
    expect(feed.accept(message(ESCALATED, 'ALERT_UPDATED'))).toBeNull();
  });

  it('l’accusé l’emporte sur l’escalade, quel que soit l’ordre d’arrivée', () => {
    const feed = new AlertFeed(['SAFETY']);
    feed.accept(message(RAISED));
    expect(feed.accept(message(ACKED, 'ALERT_UPDATED'))?.status).toBe('ACKNOWLEDGED');
    expect(feed.accept(message(ESCALATED, 'ALERT_UPDATED'))).toBeNull();
  });

  it('une réponse REST partie avant l’escalade garde l’alerte escaladée déjà affichée', () => {
    const feed = new AlertFeed(['SAFETY']);
    feed.beginRead();
    const escalated = feed.accept(message(ESCALATED, 'ALERT_UPDATED'));

    const kept = feed.reconcile([RAISED], escalated ? [escalated] : []);

    expect(kept.map((alert) => alert.escalatedBySmsAt)).toEqual(['2026-11-05T10:44:00Z']);
  });
});

describe('AlertFeed : actions gardées, mises à jour à statut égal', () => {
  const kept = (count: number) => heldAlert({ heldActions: [{ type: 'CASH_PAYMENT', count }] });

  it('applique le dernier message reçu, et pas une réponse d’action au même statut', () => {
    const feed = new AlertFeed(['HELD_DRIVER_ACTIONS']);
    expect(feed.accept(message(kept(1)))?.heldActions?.[0].count).toBe(1);
    expect(feed.accept(message(kept(2), 'ALERT_UPDATED'))?.heldActions?.[0].count).toBe(2);
    expect(feed.remember(kept(1))).toBeNull();
  });

  it('ignore un état d’un statut moins avancé', () => {
    const feed = new AlertFeed(['HELD_DRIVER_ACTIONS']);
    feed.accept(message({ ...kept(1), status: 'ACKNOWLEDGED' }));
    expect(feed.accept(message(kept(2), 'ALERT_UPDATED'))).toBeNull();
  });
});
