import { TestBed } from '@angular/core/testing';
import { of, Subscription } from 'rxjs';

import { FakeAuthService, provideFakeAuth } from '../../testing/fake-auth';
import { APP_LOCATION } from '../auth/app-location';
import { BackofficeRole } from '../auth/roles';
import {
  FLEET_POSITIONS_TOPIC,
  FLEET_RIDES_TOPIC,
  parseEnvelope,
  REALTIME_TIMING,
  RealtimeEnvelope,
  RealtimeService,
  RIDE_REFUSALS_LIMIT,
  rideStatusTopic,
} from './realtime.service';
import {
  realtimeUrl,
  STOMP_CLIENT_FACTORY,
  StompClientLike,
  StompClientOptions,
  stompjsClientFactory,
} from './stomp-client';

/** Faux client STOMP : aucune connexion, le test joue les trames du serveur. */
class FakeStompClient implements StompClientLike {
  activated = 0;
  deactivated = 0;
  readonly subscriptions = new Map<string, (body: string) => void>();
  readonly unsubscribed: string[] = [];

  constructor(readonly options: StompClientOptions) {}

  activate(): void {
    this.activated += 1;
  }

  deactivate(): void {
    this.deactivated += 1;
  }

  subscribe(destination: string, onMessage: (body: string) => void) {
    this.subscriptions.set(destination, onMessage);
    return { unsubscribe: () => this.unsubscribed.push(destination) };
  }

  /** Trame `CONNECTED`. */
  connected(): void {
    this.options.onConnected();
  }

  /** Trame `ERROR` avec son code, puis fermeture par le serveur. */
  refuse(code: string): void {
    this.options.onRefused(code);
    this.options.onClosed();
  }

  /** Coupure du réseau ou battements de cœur perdus. */
  lost(): void {
    this.options.onClosed();
  }

  message(destination: string, body: unknown): void {
    this.subscriptions.get(destination)?.(typeof body === 'string' ? body : JSON.stringify(body));
  }
}

function envelope(messageId: string, data: Record<string, unknown> = { rideId: 'r-1' }) {
  return { type: 'RIDE_STATUS_CHANGED', messageId, sentAt: '2026-10-31T10:30:00Z', data };
}

describe('RealtimeService', () => {
  let auth: FakeAuthService;
  let clients: FakeStompClient[];
  let service: RealtimeService;
  let received: RealtimeEnvelope[];
  let sessions: number;
  let subscriptions: Subscription[];

  function setup(roles: readonly BackofficeRole[] = ['OPERATOR'], random = () => 1) {
    auth = new FakeAuthService(roles);
    clients = [];
    received = [];
    sessions = 0;
    subscriptions = [];
    TestBed.configureTestingModule({
      providers: [
        provideFakeAuth(auth),
        {
          provide: APP_LOCATION,
          useValue: { origin: 'https://recette.example', search: '', assign: vi.fn() },
        },
        {
          provide: STOMP_CLIENT_FACTORY,
          useValue: (options: StompClientOptions) => {
            const client = new FakeStompClient(options);
            clients.push(client);
            return client;
          },
        },
        {
          provide: REALTIME_TIMING,
          useValue: {
            firstRetryMs: 1_000,
            maxRetryMs: 8_000,
            downGraceMs: 5_000,
            subscribeSettleMs: 3_000,
            random,
          },
        },
      ],
    });
    service = TestBed.inject(RealtimeService);
    subscriptions.push(service.connected.subscribe(() => (sessions += 1)));
  }

  function watch(destination = FLEET_RIDES_TOPIC): Subscription {
    const subscription = service.watch(destination).subscribe((message) => received.push(message));
    subscriptions.push(subscription);
    return subscription;
  }

  function last(): FakeStompClient {
    const client = clients[clients.length - 1];
    if (!client) {
      throw new Error('Aucun client STOMP créé');
    }
    return client;
  }

  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    subscriptions.forEach((subscription) => subscription.unsubscribe());
    vi.useRealTimers();
  });

  it('ouvre /ws en wss sur l’origine de la page, jeton dans CONNECT, puis s’abonne', () => {
    setup();
    auth.accessToken.mockReturnValue(of('jeton-a'));
    watch();

    expect(clients).toHaveLength(1);
    expect(last().options.url).toBe('wss://recette.example/ws');
    expect(last().options.url).not.toContain('jeton');
    expect(last().options.accessToken).toBe('jeton-a');
    expect(last().activated).toBe(1);
    expect(service.mode()).toBe('pending');
    // Pas d'abonnement avant la trame CONNECTED.
    expect(last().subscriptions.size).toBe(0);

    last().connected();

    expect(Array.from(last().subscriptions.keys())).toEqual([FLEET_RIDES_TOPIC]);
    expect(service.mode()).toBe('live');
    expect(sessions).toBe(1);
  });

  it('prend ws:// sur une page servie en HTTP (poste de développement)', () => {
    expect(realtimeUrl('http://localhost:4200')).toBe('ws://localhost:4200/ws');
    expect(realtimeUrl('https://recette.example')).toBe('wss://recette.example/ws');
  });

  it('n’ouvre aucune connexion pour l’administrateur seul : repli tout de suite', () => {
    setup(['ADMIN']);
    watch();

    expect(clients).toHaveLength(0);
    expect(auth.accessToken).not.toHaveBeenCalled();
    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(60_000);
    expect(clients).toHaveLength(0);
  });

  it('ouvre la connexion pour le gestionnaire de flotte et le support', () => {
    setup(['FLEET_MANAGER']);
    watch();
    expect(clients).toHaveLength(1);
    subscriptions.forEach((subscription) => subscription.unsubscribe());
    TestBed.resetTestingModule();

    setup(['SUPPORT', 'ADMIN']);
    watch();
    expect(clients).toHaveLength(1);
  });

  it('ne se connecte pas sans jeton et réessaie plus tard', () => {
    setup();
    auth.accessToken.mockReturnValue(of(''));
    watch();
    expect(clients).toHaveLength(0);

    auth.accessToken.mockReturnValue(of('jeton-b'));
    vi.advanceTimersByTime(1_000);
    expect(clients).toHaveLength(1);
    expect(last().options.accessToken).toBe('jeton-b');
  });

  it('se reconnecte après une coupure avec un délai croissant, plafonné, et un jeton relu', () => {
    setup();
    watch();
    last().connected();
    auth.accessToken.mockClear();

    const delays = [1_000, 2_000, 4_000, 8_000, 8_000];
    for (const [attempt, delay] of delays.entries()) {
      last().lost();
      expect(last().deactivated).toBe(1);
      const before = clients.length;
      vi.advanceTimersByTime(delay - 1);
      expect(clients).toHaveLength(before);
      vi.advanceTimersByTime(1);
      expect(clients).toHaveLength(before + 1);
      expect(auth.accessToken).toHaveBeenCalledTimes(attempt + 1);
    }

    // Une session ouverte remet le délai à son premier palier.
    last().connected();
    last().lost();
    vi.advanceTimersByTime(1_000);
    expect(clients).toHaveLength(delays.length + 2);
  });

  it('tire une part aléatoire du délai : entre la moitié et la totalité du palier', () => {
    setup(['OPERATOR'], () => 0);
    watch();
    last().lost();
    vi.advanceTimersByTime(499);
    expect(clients).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(clients).toHaveLength(2);
  });

  it('réessaie aussitôt au retour du réseau', () => {
    setup();
    watch();
    last().lost();
    expect(clients).toHaveLength(1);

    window.dispatchEvent(new Event('online'));

    expect(clients).toHaveLength(2);
  });

  it('TOKEN_EXPIRED : renouvellement forcé, puis CONNECT avec le nouveau jeton (jamais l’ancien), puis délai si le refus se répète', () => {
    setup();
    auth.accessToken.mockReturnValue(of('jeton-ancien'));
    watch();
    last().connected();
    expect(last().options.accessToken).toBe('jeton-ancien');
    auth.accessToken.mockClear();

    auth.renewAccessToken.mockReturnValue(of('jeton-renouvele'));
    last().refuse('TOKEN_EXPIRED');

    expect(auth.renewAccessToken).toHaveBeenCalledOnce();
    // Le jeton du moment n'est pas relu : seul le jeton renouvelé part dans CONNECT.
    expect(auth.accessToken).not.toHaveBeenCalled();
    expect(clients).toHaveLength(2);
    expect(last().options.accessToken).toBe('jeton-renouvele');
    // Coupure courte : l'affichage reste en direct.
    expect(service.mode()).toBe('live');

    // Le nouveau CONNECT est refusé de même : plus de tentative immédiate ni de renouvellement.
    last().refuse('TOKEN_EXPIRED');
    expect(clients).toHaveLength(2);
    expect(auth.renewAccessToken).toHaveBeenCalledOnce();
    vi.advanceTimersByTime(1_000);
    expect(clients).toHaveLength(3);
    expect(auth.signInAgain).not.toHaveBeenCalled();

    last().connected();
    expect(sessions).toBe(2);
    expect(service.mode()).toBe('live');
  });

  it('TOKEN_EXPIRED : renouvellement en échec, retour à la connexion et plus aucune tentative', () => {
    setup();
    watch();
    last().connected();

    auth.renewAccessToken.mockReturnValue(of(null));
    last().refuse('TOKEN_EXPIRED');

    expect(auth.signInAgain).toHaveBeenCalledOnce();
    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(120_000);
    window.dispatchEvent(new Event('online'));
    expect(clients).toHaveLength(1);
  });

  it('UNAUTHENTICATED après le renouvellement forcé : retour à la connexion, plus aucune tentative', () => {
    setup();
    watch();
    last().connected();
    auth.renewAccessToken.mockReturnValue(of('jeton-renouvele'));
    last().refuse('TOKEN_EXPIRED');
    expect(clients).toHaveLength(2);

    last().refuse('UNAUTHENTICATED');

    expect(auth.signInAgain).toHaveBeenCalledOnce();
    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(120_000);
    expect(clients).toHaveLength(2);
  });

  it('UNAUTHENTICATED sans renouvellement forcé : pas de retour immédiat à la connexion', () => {
    setup();
    watch();
    last().refuse('UNAUTHENTICATED');

    expect(auth.signInAgain).not.toHaveBeenCalled();
    expect(auth.renewAccessToken).not.toHaveBeenCalled();
  });

  it('FORBIDDEN : repli tout de suite et plus aucune tentative', () => {
    setup();
    watch();
    last().refuse('FORBIDDEN');

    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(120_000);
    window.dispatchEvent(new Event('online'));
    expect(clients).toHaveLength(1);
    expect(auth.signInAgain).not.toHaveBeenCalled();
    expect(auth.renewAccessToken).not.toHaveBeenCalled();
  });

  it('ACCOUNT_DISABLED : repli, retour à la connexion et plus aucune tentative', () => {
    setup();
    watch();
    last().connected();
    last().refuse('ACCOUNT_DISABLED');

    expect(auth.markAccountDisabled).toHaveBeenCalledOnce();
    expect(auth.signInAgain).not.toHaveBeenCalled();
    expect(auth.login).not.toHaveBeenCalled();
    expect(auth.renewAccessToken).not.toHaveBeenCalled();
    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(120_000);
    window.dispatchEvent(new Event('online'));
    expect(clients).toHaveLength(1);
  });

  it('UNAUTHENTICATED deux fois de suite : plus aucune tentative', () => {
    setup();
    watch();
    last().refuse('UNAUTHENTICATED');
    vi.advanceTimersByTime(1_000);
    expect(clients).toHaveLength(2);

    last().refuse('UNAUTHENTICATED');
    expect(service.mode()).toBe('fallback');
    vi.advanceTimersByTime(120_000);
    expect(clients).toHaveLength(2);
  });

  it('RATE_LIMITED : nouvelle tentative avec le délai croissant', () => {
    setup();
    watch();
    last().refuse('RATE_LIMITED');
    vi.advanceTimersByTime(1_000);
    expect(clients).toHaveLength(2);
  });

  it('passe en repli après 5 s sans session, et revient en direct à la reconnexion', () => {
    setup();
    watch();
    // Première connexion qui n'aboutit pas.
    vi.advanceTimersByTime(4_999);
    expect(service.mode()).toBe('pending');
    vi.advanceTimersByTime(1);
    expect(service.mode()).toBe('fallback');

    clients[clients.length - 1].connected();
    expect(service.mode()).toBe('live');

    last().lost();
    vi.advanceTimersByTime(4_999);
    expect(service.mode()).toBe('live');
    vi.advanceTimersByTime(1);
    expect(service.mode()).toBe('fallback');

    last().connected();
    expect(service.mode()).toBe('live');
    expect(sessions).toBe(2);
    // Réabonnement à chaque session : le serveur ne garde rien d'une session à l'autre.
    expect(Array.from(last().subscriptions.keys())).toEqual([FLEET_RIDES_TOPIC]);
  });

  it('transmet les messages de la destination et écarte les doublons et les corps illisibles', () => {
    setup();
    watch();
    last().connected();

    last().message(FLEET_RIDES_TOPIC, envelope('m-1'));
    last().message(FLEET_RIDES_TOPIC, envelope('m-1'));
    last().message(FLEET_RIDES_TOPIC, 'pas du JSON');
    last().message(FLEET_RIDES_TOPIC, { type: 'RIDE_STATUS_CHANGED', data: {} });
    last().message(FLEET_RIDES_TOPIC, envelope('m-2'));

    expect(received.map((message) => message.messageId)).toEqual(['m-1', 'm-2']);
  });

  it('n’écrit rien dans la console : ni jeton, ni trame, ni contenu', () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) =>
      vi.spyOn(console, name).mockImplementation(() => undefined),
    );
    setup();
    auth.accessToken.mockReturnValue(of('jeton-secret'));
    watch();
    last().connected();
    last().message(FLEET_RIDES_TOPIC, envelope('m-1', { ride: { passenger: 'Client DÉMO' } }));
    last().message(FLEET_RIDES_TOPIC, '{illisible');
    last().refuse('TOKEN_EXPIRED');
    last().refuse('FORBIDDEN');

    spies.forEach((spy) => {
      expect(spy).not.toHaveBeenCalled();
      spy.mockRestore();
    });
  });

  describe('plusieurs destinations dans la session (/topic/fleet/positions et /topic/fleet/rides)', () => {
    function subscribed(): string[] {
      return Array.from(last().subscriptions.keys());
    }

    it('ouvre /topic/fleet/positions à l’administrateur, sans /topic/fleet/rides', () => {
      setup(['ADMIN']);
      watch(FLEET_RIDES_TOPIC);
      watch(FLEET_POSITIONS_TOPIC);
      last().connected();

      expect(subscribed()).toEqual([FLEET_POSITIONS_TOPIC]);
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('live');
      // Le rôle n'est pas admis sur les courses : la page reste en relecture.
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
      vi.advanceTimersByTime(3_000);
      expect(subscribed()).toEqual([FLEET_POSITIONS_TOPIC]);
    });

    it('abonne une destination pas encore acceptée à la fois, puis la suivante après le délai sans refus', () => {
      setup();
      let rideSessions = 0;
      let positionSessions = 0;
      subscriptions.push(
        service.connectedTo(FLEET_RIDES_TOPIC).subscribe(() => (rideSessions += 1)),
        service.connectedTo(FLEET_POSITIONS_TOPIC).subscribe(() => (positionSessions += 1)),
      );
      watch(FLEET_RIDES_TOPIC);
      watch(FLEET_POSITIONS_TOPIC);
      last().connected();

      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC]);
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
      // En attente de son tour : la page garde sa relecture, et ne resynchronise pas encore.
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('pending');
      expect(rideSessions).toBe(1);
      expect(positionSessions).toBe(0);

      vi.advanceTimersByTime(2_999);
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC]);
      vi.advanceTimersByTime(1);
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC, FLEET_POSITIONS_TOPIC]);
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('live');
      expect(positionSessions).toBe(1);

      // Reconnexion : les deux destinations, acceptées, sont réabonnées aussitôt.
      last().lost();
      vi.advanceTimersByTime(1_000);
      last().connected();
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC, FLEET_POSITIONS_TOPIC]);
      expect(rideSessions).toBe(2);
      expect(positionSessions).toBe(2);
    });

    it('un refus de /topic/fleet/positions ne coupe pas /topic/fleet/rides : seule la destination refusée passe en repli', () => {
      setup();
      const positions: RealtimeEnvelope[] = [];
      watch(FLEET_RIDES_TOPIC);
      // Courses déjà acceptées quand la page « Flotte en direct » s'abonne.
      last().connected();
      vi.advanceTimersByTime(3_000);
      subscriptions.push(
        service.watch(FLEET_POSITIONS_TOPIC).subscribe((message) => positions.push(message)),
      );
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC, FLEET_POSITIONS_TOPIC]);

      last().refuse('FORBIDDEN');

      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('fallback');
      // Coupure courte pour les courses : l'affichage reste en direct.
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
      vi.advanceTimersByTime(1_000);
      expect(clients).toHaveLength(2);
      last().connected();

      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC]);
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('fallback');
      last().message(FLEET_RIDES_TOPIC, envelope('m-1'));
      expect(received.map((message) => message.messageId)).toEqual(['m-1']);
      expect(positions).toHaveLength(0);

      // Plus de nouvel essai de la destination refusée tant qu'elle reste suivie.
      vi.advanceTimersByTime(60_000);
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC]);
      expect(clients).toHaveLength(2);
    });

    it('un refus de /topic/fleet/rides ne coupe pas /topic/fleet/positions', () => {
      setup();
      watch(FLEET_POSITIONS_TOPIC);
      last().connected();
      vi.advanceTimersByTime(3_000);
      watch(FLEET_RIDES_TOPIC);

      last().refuse('FORBIDDEN');
      vi.advanceTimersByTime(1_000);
      last().connected();

      expect(subscribed()).toEqual([FLEET_POSITIONS_TOPIC]);
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('live');
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
    });

    it('refus de la seule destination suivie : repli et plus aucune tentative ; une nouvelle page repart de zéro', () => {
      setup();
      const fleet = watch(FLEET_POSITIONS_TOPIC);
      last().connected();
      last().refuse('FORBIDDEN');

      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('fallback');
      vi.advanceTimersByTime(120_000);
      window.dispatchEvent(new Event('online'));
      expect(clients).toHaveLength(1);

      // Sortie de « Flotte en direct », ouverture de « Courses » : rien ne reste du refus.
      fleet.unsubscribe();
      watch(FLEET_RIDES_TOPIC);
      expect(clients).toHaveLength(2);
      last().connected();
      expect(subscribed()).toEqual([FLEET_RIDES_TOPIC]);
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
    });

    it('une destination quittée pendant son essai laisse la place à la suivante', () => {
      setup();
      const fleet = watch(FLEET_POSITIONS_TOPIC);
      watch(FLEET_RIDES_TOPIC);
      last().connected();
      expect(subscribed()).toEqual([FLEET_POSITIONS_TOPIC]);

      fleet.unsubscribe();

      expect(last().unsubscribed).toEqual([FLEET_POSITIONS_TOPIC]);
      expect(subscribed()).toContain(FLEET_RIDES_TOPIC);
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
    });

    it('transmet chaque message à la seule page de sa destination', () => {
      setup();
      const positions: RealtimeEnvelope[] = [];
      watch(FLEET_RIDES_TOPIC);
      subscriptions.push(
        service.watch(FLEET_POSITIONS_TOPIC).subscribe((message) => positions.push(message)),
      );
      last().connected();
      vi.advanceTimersByTime(3_000);

      last().message(FLEET_POSITIONS_TOPIC, {
        ...envelope('p-1', { vehicleId: 'v-1' }),
        type: 'VEHICLE_POSITION',
      });
      last().message(FLEET_RIDES_TOPIC, envelope('m-1'));

      expect(positions.map((message) => message.messageId)).toEqual(['p-1']);
      expect(received.map((message) => message.messageId)).toEqual(['m-1']);
    });

    it('FORBIDDEN du CONNECT, avant toute session : refus définitif pour toutes les destinations', () => {
      setup();
      watch(FLEET_RIDES_TOPIC);
      watch(FLEET_POSITIONS_TOPIC);

      last().refuse('FORBIDDEN');

      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
      expect(service.modeOf(FLEET_POSITIONS_TOPIC)()).toBe('fallback');
      vi.advanceTimersByTime(120_000);
      expect(clients).toHaveLength(1);
    });
  });

  describe('statut d’une course (/topic/rides/{rideId}/status, L1-RID-04)', () => {
    const TOPIC = rideStatusTopic('r-1');

    it('construit la destination de la course', () => {
      expect(TOPIC).toBe('/topic/rides/r-1/status');
      expect(rideStatusTopic('a/b')).toBe('/topic/rides/a%2Fb/status');
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
      'ouvre la destination pour le rôle %s : abonnée, en direct, messages transmis',
      (role) => {
        setup([role]);
        watch(TOPIC);
        last().connected();

        expect(Array.from(last().subscriptions.keys())).toEqual([TOPIC]);
        expect(service.modeOf(TOPIC)()).toBe('live');
        last().message(TOPIC, envelope('m-1'));
        expect(received.map((message) => message.messageId)).toEqual(['m-1']);
      },
    );

    it('n’ouvre aucune connexion pour l’administrateur seul : repli tout de suite', () => {
      setup(['ADMIN']);
      watch(TOPIC);

      expect(clients).toHaveLength(0);
      expect(auth.accessToken).not.toHaveBeenCalled();
      expect(service.modeOf(TOPIC)()).toBe('fallback');
    });

    it('n’admet que le chemin exact d’une course : un autre chemin n’est pas abonné', () => {
      setup();
      watch('/topic/rides/r-1/status/extra');
      watch('/topic/rides//status');
      watch('/topic/rides/r-1/driver-position');

      expect(clients).toHaveLength(0);
    });

    it('se désabonne à la fermeture du volet et oublie la destination', () => {
      setup();
      watch(FLEET_RIDES_TOPIC);
      const ride = watch(TOPIC);
      last().connected();
      vi.advanceTimersByTime(3_000);
      expect(Array.from(last().subscriptions.keys())).toEqual([FLEET_RIDES_TOPIC, TOPIC]);

      ride.unsubscribe();

      expect(last().unsubscribed).toEqual([TOPIC]);
      // La session reste ouverte pour les autres pages.
      expect(last().deactivated).toBe(0);
      expect(service.mode()).toBe('live');
    });

    it('un refus (ERROR FORBIDDEN) ne désigne que la course : repli de la course, session reprise pour la liste', () => {
      setup();
      watch(FLEET_RIDES_TOPIC);
      last().connected();
      vi.advanceTimersByTime(3_000);
      watch(TOPIC);
      expect(Array.from(last().subscriptions.keys())).toEqual([FLEET_RIDES_TOPIC, TOPIC]);
      expect(service.modeOf(TOPIC)()).toBe('live');

      last().refuse('FORBIDDEN');

      expect(service.modeOf(TOPIC)()).toBe('fallback');
      vi.advanceTimersByTime(1_000);
      last().connected();
      expect(Array.from(last().subscriptions.keys())).toEqual([FLEET_RIDES_TOPIC]);
      expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
    });

    describe('refus tardif, après le délai d’essai de 3 s (réseau lent)', () => {
      function keys(): string[] {
        return Array.from(last().subscriptions.keys());
      }

      it('seule la course est écartée : la session reprend, la liste reste en direct', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(TOPIC);
        vi.advanceTimersByTime(3_000);

        last().refuse('FORBIDDEN');

        expect(service.modeOf(TOPIC)()).toBe('fallback');
        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
        vi.advanceTimersByTime(1_000);
        expect(clients).toHaveLength(2);
        last().connected();
        expect(keys()).toEqual([FLEET_RIDES_TOPIC]);
        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
        vi.advanceTimersByTime(60_000);
        expect(clients).toHaveLength(2);
      });

      it('refus d’une destination qui n’est pas une course : fermeture globale inchangée', () => {
        setup();
        watch(TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(FLEET_RIDES_TOPIC);
        vi.advanceTimersByTime(3_000);

        last().refuse('FORBIDDEN');

        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        expect(service.modeOf(TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(1);
      });

      it('un nouvel essai a pris le relais : le refus est celui de la nouvelle course, pas de la précédente', () => {
        setup();
        const other = rideStatusTopic('r-2');
        watch(TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(other);

        last().refuse('FORBIDDEN');

        expect(service.modeOf(other)()).toBe('fallback');
        expect(service.modeOf(TOPIC)()).toBe('live');
        vi.advanceTimersByTime(1_000);
        last().connected();
        expect(keys()).toEqual([TOPIC]);
      });

      it('plafond atteint : au-delà, retour à la fermeture globale', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        for (let index = 1; index <= RIDE_REFUSALS_LIMIT; index += 1) {
          watch(rideStatusTopic(`c-${index}`));
          vi.advanceTimersByTime(3_000);
          last().refuse('FORBIDDEN');
          vi.advanceTimersByTime(1_000);
          expect(clients).toHaveLength(index + 1);
          last().connected();
          vi.advanceTimersByTime(3_000);
          expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
        }

        const over = rideStatusTopic('c-over');
        watch(over);
        vi.advanceTimersByTime(3_000);
        last().refuse('FORBIDDEN');

        expect(service.modeOf(over)()).toBe('fallback');
        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(RIDE_REFUSALS_LIMIT + 1);
      });

      it('(a) un autre abonnement est parti après l’acceptation : refus non attribuable, fermeture globale', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(TOPIC);
        vi.advanceTimersByTime(3_000);
        // Une nouvelle destination est abonnée à l'essai, puis quittée avant la fin du délai.
        const positions = watch(FLEET_POSITIONS_TOPIC);
        expect(keys()).toContain(FLEET_POSITIONS_TOPIC);
        positions.unsubscribe();

        last().refuse('FORBIDDEN');

        expect(service.modeOf(TOPIC)()).toBe('fallback');
        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(1);
      });

      it('(b) la reconnexion reçoit FORBIDDEN au CONNECT : direct fermé, plus de client ni de tentative', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(TOPIC);
        vi.advanceTimersByTime(3_000);
        last().refuse('FORBIDDEN');
        vi.advanceTimersByTime(1_000);
        expect(clients).toHaveLength(2);

        last().refuse('FORBIDDEN');

        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        expect(service.modeOf(TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(2);
      });

      it('(c) aucun message n’est livré à l’abonné de la course refusée après le refus', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(TOPIC);
        vi.advanceTimersByTime(3_000);
        last().message(TOPIC, envelope('m-avant'));
        expect(received.map((message) => message.messageId)).toEqual(['m-avant']);

        const refused = last();
        refused.refuse('FORBIDDEN');
        expect(refused.deactivated).toBe(1);
        vi.advanceTimersByTime(1_000);
        last().connected();
        last().message(TOPIC, envelope('m-reconnecte'));
        last().message(FLEET_RIDES_TOPIC, envelope('m-liste'));

        expect(received.map((message) => message.messageId)).toEqual(['m-avant', 'm-liste']);
      });

      it('(d) un refus reçu pendant l’essai compte dans le plafond', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        // Première course : refus pendant l'essai (avant 3 s).
        watch(rideStatusTopic('essai'));
        last().refuse('FORBIDDEN');
        vi.advanceTimersByTime(1_000);
        last().connected();
        vi.advanceTimersByTime(3_000);
        // Les suivantes : refus tardifs, jusqu'au plafond.
        for (let index = 1; index < RIDE_REFUSALS_LIMIT; index += 1) {
          watch(rideStatusTopic(`t-${index}`));
          vi.advanceTimersByTime(3_000);
          last().refuse('FORBIDDEN');
          vi.advanceTimersByTime(1_000);
          last().connected();
          vi.advanceTimersByTime(3_000);
          expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('live');
        }

        watch(rideStatusTopic('en-trop'));
        vi.advanceTimersByTime(3_000);
        last().refuse('FORBIDDEN');

        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(RIDE_REFUSALS_LIMIT + 1);
      });

      it('refus de session (TABLET_REVOKED) : fermeture globale inchangée', () => {
        setup();
        watch(FLEET_RIDES_TOPIC);
        last().connected();
        vi.advanceTimersByTime(3_000);
        watch(TOPIC);
        vi.advanceTimersByTime(3_000);

        last().refuse('TABLET_REVOKED');

        expect(service.modeOf(TOPIC)()).toBe('fallback');
        expect(service.modeOf(FLEET_RIDES_TOPIC)()).toBe('fallback');
        vi.advanceTimersByTime(120_000);
        expect(clients).toHaveLength(1);
      });
    });

    it('le même événement, de même messageId, parvient à la liste et à la course (doublon écarté par destination)', () => {
      setup();
      const fleet: RealtimeEnvelope[] = [];
      subscriptions.push(
        service.watch(FLEET_RIDES_TOPIC).subscribe((message) => fleet.push(message)),
      );
      watch(TOPIC);
      last().connected();
      vi.advanceTimersByTime(3_000);

      last().message(FLEET_RIDES_TOPIC, envelope('m-1'));
      last().message(TOPIC, envelope('m-1'));
      // Un doublon sur la même destination reste écarté.
      last().message(TOPIC, envelope('m-1'));
      last().message(FLEET_RIDES_TOPIC, envelope('m-1'));

      expect(fleet.map((message) => message.messageId)).toEqual(['m-1']);
      expect(received.map((message) => message.messageId)).toEqual(['m-1']);
    });

    it('émet à chaque abonnement de la course, y compris après une reconnexion', () => {
      setup();
      let rideSessions = 0;
      subscriptions.push(service.connectedTo(TOPIC).subscribe(() => (rideSessions += 1)));
      watch(TOPIC);
      last().connected();
      expect(rideSessions).toBe(1);

      last().lost();
      vi.advanceTimersByTime(1_000);
      last().connected();
      expect(rideSessions).toBe(2);
    });
  });

  it('ferme la session au départ du dernier abonné, sans nouvelle tentative', () => {
    setup();
    const first = watch();
    const second = watch();
    last().connected();

    first.unsubscribe();
    expect(last().deactivated).toBe(0);
    second.unsubscribe();

    expect(last().unsubscribed).toEqual([FLEET_RIDES_TOPIC]);
    expect(last().deactivated).toBe(1);
    expect(service.mode()).toBe('pending');
    // Fermeture voulue : aucun rappel de l'ancien client ne relance quoi que ce soit.
    last().lost();
    vi.advanceTimersByTime(120_000);
    expect(clients).toHaveLength(1);
  });
});

describe('parseEnvelope', () => {
  it('lit l’enveloppe commune de la section 2', () => {
    expect(parseEnvelope(JSON.stringify(envelope('m-1')))).toEqual(envelope('m-1'));
  });

  it('refuse un corps qui n’est pas une enveloppe', () => {
    expect(parseEnvelope('null')).toBeNull();
    expect(parseEnvelope('[]')).toBeNull();
    expect(parseEnvelope(JSON.stringify({ ...envelope('m-1'), messageId: '' }))).toBeNull();
    expect(parseEnvelope(JSON.stringify({ ...envelope('m-1'), data: [] }))).toBeNull();
    expect(parseEnvelope(JSON.stringify({ ...envelope('m-1'), sentAt: 3 }))).toBeNull();
  });
});

describe('stompjsClientFactory', () => {
  /** WebSocket simulé : relève l'adresse et les trames envoyées, sans réseau. */
  class RecordingSocket {
    static last: RecordingSocket | undefined;
    readonly sent: string[] = [];
    readyState = 0;
    binaryType = 'blob';
    onopen: ((event: unknown) => void) | null = null;
    onclose: ((event: unknown) => void) | null = null;
    onerror: ((event: unknown) => void) | null = null;
    onmessage: ((event: unknown) => void) | null = null;

    constructor(
      readonly url: string,
      readonly protocols: string[],
    ) {
      RecordingSocket.last = this;
    }

    send(frame: string): void {
      this.sent.push(frame);
    }

    close(): void {
      this.readyState = 3;
    }
  }

  const original = globalThis.WebSocket;

  afterEach(() => {
    globalThis.WebSocket = original;
  });

  it('envoie le jeton dans la trame CONNECT, battements de cœur 10 s / 10 s, jamais dans l’URL', async () => {
    RecordingSocket.last = undefined;
    globalThis.WebSocket = RecordingSocket as unknown as typeof WebSocket;
    const client = stompjsClientFactory({
      url: 'wss://recette.example/ws',
      accessToken: 'jeton-de-test',
      onConnected: vi.fn(),
      onRefused: vi.fn(),
      onClosed: vi.fn(),
    });
    client.activate();
    // L'ouverture du WebSocket suit une étape asynchrone de la bibliothèque.
    await vi.waitFor(() => expect(RecordingSocket.last).toBeDefined());

    const socket = RecordingSocket.last as RecordingSocket | undefined;
    if (!socket) {
      throw new Error('WebSocket non créé');
    }
    expect(socket.url).toBe('wss://recette.example/ws');
    expect(socket.protocols).toContain('v12.stomp');
    socket.readyState = 1;
    socket.onopen?.({});

    const connect = socket.sent.join('');
    expect(connect.startsWith('CONNECT\n')).toBe(true);
    expect(connect).toContain('Authorization:Bearer jeton-de-test\n');
    expect(connect).toContain('heart-beat:10000,10000\n');
    expect(connect).toContain('accept-version:1.2');
    client.deactivate();
  });

  it('arrête l’exception d’un rappel d’abonnement : rien dans la console, session ouverte', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) =>
      vi.spyOn(console, name).mockImplementation(() => undefined),
    );
    RecordingSocket.last = undefined;
    globalThis.WebSocket = RecordingSocket as unknown as typeof WebSocket;
    const onConnected = vi.fn();
    const onClosed = vi.fn();
    const client = stompjsClientFactory({
      url: 'wss://recette.example/ws',
      accessToken: 'jeton-de-test',
      onConnected,
      onRefused: vi.fn(),
      onClosed,
    });
    client.activate();
    await vi.waitFor(() => expect(RecordingSocket.last).toBeDefined());
    const socket = RecordingSocket.last as RecordingSocket | undefined;
    if (!socket) {
      throw new Error('WebSocket non créé');
    }
    socket.readyState = 1;
    socket.onopen?.({});
    socket.onmessage?.({ data: 'CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0' });
    expect(onConnected).toHaveBeenCalledOnce();

    const onMessage = vi.fn(() => {
      throw new Error('rappel en échec');
    });
    client.subscribe('/topic/fleet/rides', onMessage);
    const subscribe = socket.sent.find((sent) => sent.startsWith('SUBSCRIBE'));
    const id = /\nid:([^\n]+)/.exec(subscribe ?? '')?.[1];
    socket.onmessage?.({
      data: `MESSAGE\ndestination:/topic/fleet/rides\nsubscription:${id}\nmessage-id:m-1\ncontent-type:application/json\n\n{"client":"Client DÉMO"}\0`,
    });

    expect(onMessage).toHaveBeenCalledOnce();
    expect(onClosed).not.toHaveBeenCalled();
    expect(socket.readyState).toBe(1);
    expect(socket.sent.some((sent) => sent.startsWith('DISCONNECT'))).toBe(false);
    spies.forEach((spy) => {
      expect(spy).not.toHaveBeenCalled();
      spy.mockRestore();
    });
    client.deactivate();
  });
});
