import { liveStatus } from '../../../testing/tracking-fixtures';
import { RealtimeEnvelope } from '../../realtime/realtime.service';
import {
  applyPushedPosition,
  KnownPositions,
  positionFromFleetMessage,
  reconcileFleet,
  VehiclePositionUpdate,
} from './fleet-feed';

/** Exemple de la section 3.1 de `docs/api/websocket.md` (valeurs fictives). */
function message(data: Record<string, unknown> = {}, type = 'VEHICLE_POSITION'): RealtimeEnvelope {
  return {
    type,
    messageId: '0192b6f4-8c20-7a44-b1de-5c2e9f0a7d32',
    sentAt: '2026-11-05T10:42:05Z',
    data: {
      vehicleId: 'v-1',
      fleetNumber: '01',
      driverId: '0193f0c2-0000-7000-8000-0000000000c1',
      shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
      availability: 'ON_RIDE',
      currentRideId: '0193f0c2-0000-7000-8000-0000000000f1',
      position: {
        recordedAt: '2026-11-05T10:42:02Z',
        point: { lat: 12.5702, lng: -16.2655 },
        source: 'TABLET',
        speedMetersPerSecond: 6.4,
        headingDegrees: 182.0,
        accuracyMeters: 8.0,
      },
      receivedAt: '2026-11-05T10:42:04Z',
      ...data,
    },
  };
}

const SHOWN = liveStatus({ vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' } });

function update(changes: Partial<VehiclePositionUpdate> = {}): VehiclePositionUpdate {
  const parsed = positionFromFleetMessage(message());
  if (!parsed) {
    throw new Error('message de test illisible');
  }
  return { ...parsed, ...changes };
}

describe('positionFromFleetMessage', () => {
  it('lit le message VEHICLE_POSITION du contrat, sans vitesse, cap, précision ni source', () => {
    expect(positionFromFleetMessage(message())).toEqual({
      vehicleId: 'v-1',
      fleetNumber: '01',
      driverId: '0193f0c2-0000-7000-8000-0000000000c1',
      shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
      availability: 'ON_RIDE',
      currentRideId: '0193f0c2-0000-7000-8000-0000000000f1',
      recordedAt: '2026-11-05T10:42:02Z',
      point: { lat: 12.5702, lng: -16.2655 },
      receivedAt: '2026-11-05T10:42:04Z',
    });
  });

  it('accepte les champs facultatifs absents ou nuls', () => {
    const parsed = positionFromFleetMessage(
      message({ fleetNumber: undefined, currentRideId: null, receivedAt: undefined }),
    );
    expect(parsed).toMatchObject({ fleetNumber: undefined, currentRideId: null, receivedAt: null });
  });

  it('ignore un autre type et un contenu hors du contrat', () => {
    expect(positionFromFleetMessage(message({}, 'DRIVER_POSITION'))).toBeNull();
    expect(positionFromFleetMessage(message({ vehicleId: '' }))).toBeNull();
    expect(positionFromFleetMessage(message({ availability: 'PARTI' }))).toBeNull();
    expect(positionFromFleetMessage(message({ driverId: 3 }))).toBeNull();
    expect(positionFromFleetMessage(message({ position: null }))).toBeNull();
    expect(
      positionFromFleetMessage(
        message({ position: { recordedAt: 'hier', point: { lat: 12.5, lng: -16.2 } } }),
      ),
    ).toBeNull();
    expect(
      positionFromFleetMessage(
        message({ position: { recordedAt: '2026-11-05T10:42:02Z', point: { lat: 91, lng: 0 } } }),
      ),
    ).toBeNull();
    expect(
      positionFromFleetMessage(
        message({ position: { recordedAt: '2026-11-05T10:42:02Z', point: { lat: '12', lng: 0 } } }),
      ),
    ).toBeNull();
  });
});

describe('applyPushedPosition', () => {
  it('remplace position, état, service et course d’un véhicule affiché par un point plus récent', () => {
    const outcome = applyPushedPosition([SHOWN], update({ availability: 'AVAILABLE' }));
    expect(outcome.change).toBe('updated');
    expect(outcome.resync).toBe(false);
    expect(outcome.items[0]).toMatchObject({
      availability: 'AVAILABLE',
      lastPosition: { recordedAt: '2026-11-05T10:42:02Z', point: { lat: 12.5702, lng: -16.2655 } },
      receivedAt: '2026-11-05T10:42:04Z',
      driver: SHOWN.driver,
      silent: false,
    });
  });

  it('ignore un point plus ancien ou de même heure que celui affiché', () => {
    for (const recordedAt of ['2026-11-05T10:41:00Z', SHOWN.lastPosition?.recordedAt ?? '']) {
      const outcome = applyPushedPosition([SHOWN], update({ recordedAt }));
      expect(outcome).toEqual({ items: [SHOWN], change: 'none', resync: false });
    }
  });

  it('demande une relecture pour un véhicule inconnu, un autre chauffeur ou un état hors service', () => {
    for (const changes of [
      { vehicleId: 'v-9' },
      { driverId: 'd-autre' },
      { availability: 'OFF_DUTY' as const },
    ]) {
      const outcome = applyPushedPosition([SHOWN], update(changes));
      expect(outcome).toEqual({ items: [SHOWN], change: 'none', resync: true });
    }
  });

  it('garde la tablette silencieuse de la dernière lecture', () => {
    const outcome = applyPushedPosition([{ ...SHOWN, silent: true }], update());
    expect(outcome.items[0].silent).toBe(true);
  });
});

describe('reconcileFleet et KnownPositions', () => {
  it('garde le point poussé plus récent que la réponse REST, et prend la réponse plus récente', () => {
    const known = new KnownPositions();
    known.accept(update());
    expect(reconcileFleet([SHOWN], known.values()).items[0].lastPosition?.recordedAt).toBe(
      '2026-11-05T10:42:02Z',
    );

    const fresher = {
      ...SHOWN,
      lastPosition: { recordedAt: '2026-11-05T10:42:10Z', point: { lat: 12.56, lng: -16.27 } },
    };
    expect(reconcileFleet([fresher], known.values())).toEqual({
      items: [fresher],
      incomplete: false,
    });
  });

  it('signale une réponse incomplète quand le point poussé est d’un autre chauffeur', () => {
    const known = new KnownPositions();
    known.accept(update({ driverId: 'd-autre' }));
    expect(reconcileFleet([SHOWN], known.values()).incomplete).toBe(true);
  });

  it('n’accepte que des points strictement plus récents, et reste bornée', () => {
    const known = new KnownPositions(2);
    expect(known.accept(update())).toBe(true);
    expect(known.accept(update())).toBe(false);
    expect(known.accept(update({ recordedAt: '2026-11-05T10:40:00Z' }))).toBe(false);
    known.accept(update({ vehicleId: 'v-2' }));
    known.accept(update({ vehicleId: 'v-3' }));
    expect(known.size).toBe(2);
    known.keepOnly(new Set(['v-3']));
    expect(Array.from(known.values()).map((item) => item.vehicleId)).toEqual(['v-3']);
    known.clear();
    expect(known.size).toBe(0);
  });
});
