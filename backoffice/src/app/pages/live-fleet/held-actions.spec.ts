import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component, inject, OnInit } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { heldAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { provideI18n } from '../../i18n/i18n';
import { DRIVER_ACTIVITY_TOPIC } from '../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { HeldActions } from './held-actions';
import { HeldActionsStore } from './held-actions-store';

const URL = '/api/v1/alerts';
const NOW = new Date('2026-12-27T10:24:00Z');

const MODOU = heldAlert({ id: 'h-1' });
const PAPE = heldAlert({
  id: 'h-2',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03' },
  driver: { id: 'd-3', firstName: 'Pape', lastName: 'Démo' },
  heldActions: [{ type: 'RIDE_STATUS', count: 2 }],
  expiredActions: [{ type: 'CASH_PAYMENT', count: 2 }],
  createdAt: '2026-12-27T09:30:00Z',
});

@Component({
  imports: [HeldActions],
  providers: [HeldActionsStore],
  template: `<fj-held-actions [now]="now" />`,
})
class Host implements OnInit {
  now = NOW;
  private readonly store = inject(HeldActionsStore);
  ngOnInit(): void {
    this.store.start();
  }
}

/** Texte des nœuds, séparés par une espace : les cellules d'une liste ne sont pas collées. */
function text(node: Node | null | undefined): string {
  const parts = (item: Node): string[] =>
    item.nodeType === Node.TEXT_NODE
      ? [item.textContent ?? '']
      : Array.from(item.childNodes).flatMap(parts);
  return node ? parts(node).join(' ').replace(/\s+/g, ' ').trim() : '';
}

describe('Actions gardées sur un téléphone', () => {
  let fixture: ComponentFixture<Host>;
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let root: HTMLElement;

  afterEach(() => http.verify());

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS + 5));
    await settle();
    return text(one('held-actions-announce'));
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === URL);
  }

  async function render(alerts: Alert[] | null = [MODOU], now = NOW) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['FLEET_MANAGER'])),
        provideFakeRealtime(realtime),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Host);
    fixture.componentInstance.now = now;
    root = fixture.nativeElement as HTMLElement;
    await settle();
    if (alerts) {
      expectList().flush({ items: alerts, nextCursor: null });
      await settle();
    }
  }

  function one(testId: string): HTMLElement | null {
    return root.querySelector<HTMLElement>(`[data-testid="${testId}"]`);
  }

  function cards(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('li[data-alert]'));
  }

  async function pushActivity(alert: Alert, type = 'ALERT_UPDATED') {
    realtime.push(
      {
        type,
        messageId: `m-${Math.random()}`,
        sentAt: '2026-12-27T10:25:00Z',
        data: { alert: { ...alert } },
      },
      DRIVER_ACTIVITY_TOPIC,
    );
    await settle();
  }

  it('lit les seules alertes de ce type et suit la destination du gestionnaire', async () => {
    await render(null);
    expect(text(root)).toContain('Chargement des actions gardées…');
    const request = expectList();
    expect(request.request.params.getAll('type')).toEqual(['HELD_DRIVER_ACTIONS']);
    expect(request.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
    request.flush({ items: [], nextCursor: null });
    await settle();
    expect(realtime.watched).toEqual([DRIVER_ACTIVITY_TOPIC]);
    expect(text(one('held-actions-empty'))).toBe(
      'Aucune action gardée signalée Un téléphone sans réseau ne peut rien signaler.',
    );
  });

  it('ignore les alertes reçues sur /topic/alerts', async () => {
    await render([]);
    realtime.pushAlert(MODOU);
    await settle();
    expect(cards()).toHaveLength(0);
  });

  it('affiche chauffeur, véhicule, nombres par type, ancienneté et échéance', async () => {
    await render([
      {
        ...MODOU,
        shiftId: 'service-secret',
        tabletId: 'telephone-secret',
        position: { lat: 12.5, lng: -16.2 },
      } as Alert,
    ]);
    const card = text(cards()[0]);
    expect(card).toContain('À traiter');
    expect(card).toContain('Modou Démo');
    expect(card).toContain('DEMO-ZG-02 · N° 02');
    expect(card).toContain('Encaissement en espèces 2');
    expect(card).toContain('Étape de course 3');
    expect(card).toContain('26/12/2026 · 17:40');
    expect(card).toContain('Suppression à 72 h 29/12/2026 · 17:40');
    expect(card).toContain('Prendre en charge');
    expect(one('held-expired')).toBeNull();
    expect(root.innerHTML).not.toMatch(/secret|FCFA|passager|motif|12\.5/i);
  });

  it('dit « Véhicule inconnu » sans véhicule et lit « Autre action » un type inconnu', async () => {
    await render([
      {
        ...MODOU,
        vehicle: null,
        heldActions: [{ type: 'NOUVEAU' as never, count: 4 }],
      },
    ]);
    expect(text(one('held-vehicle'))).toBe('Véhicule inconnu');
    expect(text(one('held-kept'))).toBe('Autre action 4');
  });

  it('dit que l’échéance est dépassée sans affirmer la suppression', async () => {
    await render([MODOU], new Date('2026-12-29T18:00:00Z'));
    expect(text(one('held-overdue'))).toContain('Échéance de 72 h dépassée');
    expect(text(one('held-overdue'))).toContain("n'a pas encore signalé");
    expect(text(cards()[0])).not.toContain('Suppression à 72 h');
    expect(text(cards()[0])).not.toContain('supprimées');
  });

  it('met les actions supprimées à part, avec « Réception à accuser »', async () => {
    await render([PAPE]);
    expect(text(one('held-status'))).toBe('Réception à accuser');
    expect(text(one('held-expired'))).toContain('Actions supprimées à 72 h');
    expect(text(one('held-expired'))).toContain('Encaissement en espèces 2');
    expect(text(one('held-ack-open'))).toBe('Accuser réception');
  });

  it('change les nombres sur la même carte et annonce la plaque seule', async () => {
    await render([MODOU]);
    const card = cards()[0];
    await pushActivity({ ...MODOU, heldActions: [{ type: 'CASH_PAYMENT', count: 5 }] });
    expect(cards()[0]).toBe(card);
    expect(text(one('held-kept'))).toBe('Encaissement en espèces 5');
    expect(await announced()).toBe('DEMO-ZG-02 : actions gardées mises à jour');
  });

  it('annonce une nouvelle alerte et une suppression nouvelle', async () => {
    await render([]);
    await pushActivity(MODOU, 'ALERT_RAISED');
    expect(await announced()).toBe('DEMO-ZG-02 : actions gardées sur un téléphone');
    await pushActivity(PAPE, 'ALERT_RAISED');
    expect(await announced()).toBe('DEMO-ZG-03 : actions supprimées, réception à accuser');
  });

  it('dit pourquoi la carte disparaît, sans zone annoncée pour le nom', async () => {
    await render([MODOU]);
    await pushActivity({ ...MODOU, status: 'RESOLVED', heldActions: [] });
    const line = one('held-actions-closed');
    expect(text(line)).toBe(
      'Alerte close · DEMO-ZG-02 : le téléphone ne garde plus aucune action de Modou Démo.',
    );
    expect(line?.closest('[aria-live], [role="status"], [role="alert"]')).toBeNull();
    expect(await announced()).toBe('DEMO-ZG-02 : alerte close');
    expect(text(one('held-actions-announce'))).not.toContain('Modou');

    // La ligne reste jusqu'au changement suivant de la liste.
    await pushActivity(PAPE, 'ALERT_RAISED');
    expect(one('held-actions-closed')).toBeNull();
  });

  it('n’affirme rien quand une suppression nouvelle remplace l’alerte', async () => {
    const handled = { ...PAPE, status: 'ACKNOWLEDGED' as const };
    await render([handled]);
    await pushActivity({ ...handled, status: 'RESOLVED' });
    expect(one('held-actions-closed')).toBeNull();
    await pushActivity({ ...PAPE, id: 'h-3' }, 'ALERT_RAISED');
    expect(cards()).toHaveLength(1);
    expect(await announced()).toBe('DEMO-ZG-03 : actions supprimées, réception à accuser');
  });

  it('n’affirme rien quand le remplacement est appris par une relecture', async () => {
    const handled = { ...MODOU, status: 'ACKNOWLEDGED' as const };
    await render([handled]);
    realtime.open();
    await settle();
    const replacement = {
      ...MODOU,
      id: 'h-3',
      expiredActions: [{ type: 'CASH_PAYMENT' as const, count: 1 }],
    };
    expectList().flush({ items: [replacement], nextCursor: null });
    await settle();
    expect(cards()).toHaveLength(1);
    expect(one('held-actions-closed')).toBeNull();
    expect(await announced()).toBe('DEMO-ZG-02 : actions supprimées, réception à accuser');
  });

  it('prend en charge par le volet commun : carte « Prise en charge », sans bouton', async () => {
    await render([MODOU]);
    one('held-ack-open')!.click();
    await settle();
    expect(text(root.querySelector('.drawer-title'))).toBe("Prendre en charge l'alerte");
    expect(text(root.querySelector('.drawer-subtitle'))).toBe(
      'DEMO-ZG-02 · Modou Démo · actions gardées sur le téléphone',
    );
    expect(text(one('alert-ack-intro'))).toContain('quand le téléphone ne gardera plus rien');
    expect(text(one('alert-ack-recap'))).not.toContain('Supprimées à 72 h');
    one('alert-ack-submit')!.click();
    const done: Alert = {
      ...MODOU,
      status: 'ACKNOWLEDGED',
      acknowledgedAt: '2026-12-27T10:26:00Z',
      acknowledgedBy: { userId: 'u', role: 'FLEET_MANAGER', displayName: null },
    };
    http.expectOne(`${URL}/h-1/acknowledge`).flush(done);
    await settle();
    expectList().flush({ items: [done], nextCursor: null });
    await settle();
    expect(text(one('held-status'))).toBe('Prise en charge');
    expect(text(one('held-ack'))).toContain('Gestionnaire de flotte');
    expect(one('held-ack-open')).toBeNull();
    expect(await announced()).toBe('DEMO-ZG-02 : alerte prise en charge');
  });

  it('ferme par l’accusé quand plus rien n’est gardé', async () => {
    const nothing = { ...PAPE, heldActions: [], heldSince: null, heldExpiresAt: null };
    await render([nothing]);
    expect(text(one('held-nothing'))).toContain('ne garde plus aucune action');
    one('held-ack-open')!.click();
    await settle();
    expect(text(one('alert-ack-intro'))).toContain('Il ferme cette alerte');
    expect(text(one('alert-ack-recap'))).toContain('Encore gardées aucune');
    expect(text(one('alert-ack-submit'))).toBe('Accuser réception');
    one('alert-ack-submit')!.click();
    http.expectOne(`${URL}/h-2/acknowledge`).flush({ ...nothing, status: 'RESOLVED' });
    await settle();
    expectList().flush({ items: [], nextCursor: null });
    await settle();
    expect(cards()).toHaveLength(0);
    expect(text(one('held-actions-closed'))).toBe(
      "Réception accusée · DEMO-ZG-03 : l'alerte de Pape Démo est close.",
    );
    expect(await announced()).toBe('DEMO-ZG-03 : réception accusée, alerte close');
  });

  it('garde les messages du volet livré : accusé non confirmé, alerte déjà accusée', async () => {
    await render([PAPE]);
    one('held-ack-open')!.click();
    await settle();
    one('alert-ack-submit')!.click();
    http
      .expectOne(`${URL}/h-2/acknowledge`)
      .flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
    await settle();
    expect(text(root.querySelector('dialog'))).toContain("n'est peut-être pas enregistrée");
    one('alert-ack-submit')!.click();
    http
      .expectOne(`${URL}/h-2/acknowledge`)
      .flush(problem(409, 'ALERT_ALREADY_ACKNOWLEDGED'), { status: 409, statusText: 'Conflit' });
    await settle();
    expectList().flush({ items: [PAPE], nextCursor: null });
    await settle();
    expect(text(root.querySelector('dialog'))).toContain("n'est plus à traiter");
  });

  it('affiche la lecture en échec, puis relit à la demande', async () => {
    await render(null);
    expectList().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
    await settle();
    expect(text(one('held-actions-error'))).toContain(
      "Les actions gardées n'ont pas pu être lues.",
    );
    one('held-actions-error')!.querySelector('button')!.click();
    expectList().flush({ items: [MODOU], nextCursor: null });
    await settle();
    expect(cards()).toHaveLength(1);
  });

  it('garde la liste et le dit quand une relecture échoue', async () => {
    await render([MODOU]);
    realtime.open();
    await settle();
    expectList().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
    await settle();
    expect(cards()).toHaveLength(1);
    expect(text(one('held-actions-auto-failed'))).toContain('La dernière relecture');
  });

  it('garde les nombres reçus pendant une relecture plus ancienne', async () => {
    await render([MODOU]);
    realtime.open();
    await settle();
    const reread = expectList();
    await pushActivity({ ...MODOU, heldActions: [{ type: 'CASH_PAYMENT', count: 9 }] });
    reread.flush({ items: [MODOU], nextCursor: null });
    await settle();
    expect(text(one('held-kept'))).toBe('Encaissement en espèces 9');
  });

  describe('alerte de sécurité mise en avant (proposition 69)', () => {
    const SECURE = heldAlert({
      id: 'h-1',
      heldActions: [
        { type: 'SAFETY_ALERT', count: 1 },
        { type: 'CASH_PAYMENT', count: 2 },
      ],
      expiredActions: [],
    });

    it('gardée : bloc en tête avec le nombre, retiré de la liste des types', async () => {
      await render([SECURE]);

      expect(text(one('held-safety-kept'))).toBe(
        "Alerte de sécurité gardée 1 À suivre aussi dans les alertes de sécurité, en haut de l'écran.",
      );
      expect(text(one('held-kept'))).toBe('Encaissement en espèces 2');
      expect(one('held-safety-expired')).toBeNull();
    });

    it('supprimée : second bloc, sans compter deux fois', async () => {
      await render([
        heldAlert({
          id: 'h-1',
          expiredActions: [
            { type: 'SAFETY_ALERT', count: 1 },
            { type: 'RIDE_STATUS', count: 1 },
          ],
        }),
      ]);

      expect(text(one('held-safety-expired'))).toBe('Alerte de sécurité supprimée 1');
      expect(text(one('held-expired'))).not.toContain('Alerte de sécurité');
      expect(one('held-safety-kept')).toBeNull();
    });

    it('sans alerte de sécurité : aucun bloc', async () => {
      await render();

      expect(one('held-safety-kept')).toBeNull();
      expect(one('held-safety-expired')).toBeNull();
    });
  });

  describe('alerte de sécurité seule (proposition 70)', () => {
    const ONLY = heldAlert({
      id: 'h-1',
      heldActions: [{ type: 'SAFETY_ALERT', count: 1 }],
      expiredActions: [],
      heldSince: '2026-12-27T09:12:00Z',
      heldExpiresAt: '2026-12-30T09:12:00Z',
    });
    const TWO: Alert = { ...ONLY, heldActions: [{ type: 'SAFETY_ALERT', count: 2 }] };
    const LOST_ONLY: Alert = {
      ...PAPE,
      heldActions: [],
      heldSince: null,
      heldExpiresAt: null,
      expiredActions: [{ type: 'SAFETY_ALERT', count: 1 }],
    };

    const lists = () => root.querySelectorAll('dl.counts');
    const hint = () => text(one('held-hint'));
    const ackLabel = () => one('held-ack-open')?.getAttribute('aria-label');

    it('gardée : ni titre ni liste, bloc, dates, consigne au singulier et « Prendre en charge »', async () => {
      await render([ONLY]);

      expect(text(one('held-safety-kept'))).toContain('Alerte de sécurité gardée 1');
      expect(one('held-kept')).toBeNull();
      expect(lists()).toHaveLength(0);
      expect(text(cards()[0])).not.toContain('Encore gardées sur le téléphone');
      expect(text(one('held-dates'))).toContain('Plus ancienne 27/12/2026 · 09:12');
      expect(hint()).toBe(
        'Elle sera envoyée si ce chauffeur se reconnecte sur ce téléphone avant cette heure.',
      );
      expect(text(one('held-ack-open'))).toBe('Prendre en charge');
      expect(ackLabel()).toBe("Prendre en charge l'alerte des actions gardées de Modou Démo");
    });

    it('deux alertes gardées seules : consigne au pluriel', async () => {
      await render([TWO]);

      expect(text(one('held-safety-kept'))).toContain('Alerte de sécurité gardée 2');
      expect(lists()).toHaveLength(0);
      expect(hint()).toBe(
        'Elles seront envoyées si ce chauffeur se reconnecte sur ce téléphone avant cette heure.',
      );
    });

    it('prise en charge : plus de bouton, toujours ni titre ni liste', async () => {
      await render([{ ...ONLY, status: 'ACKNOWLEDGED' }]);

      expect(text(one('held-status'))).toBe('Prise en charge');
      expect(one('held-ack-open')).toBeNull();
      expect(lists()).toHaveLength(0);
      expect(text(cards()[0])).not.toContain('Encore gardées sur le téléphone');
      expect(hint()).toContain('Elle sera envoyée');
    });

    it.each([
      [ONLY, "Le téléphone n'a pas encore signalé ce qu'est devenue cette alerte."],
      [TWO, "Le téléphone n'a pas encore signalé ce que sont devenues ces alertes."],
    ])('échéance dépassée : parle de l’alerte', async (alert, sentence) => {
      await render([alert], new Date('2026-12-30T18:00:00Z'));

      expect(text(one('held-overdue'))).toContain(sentence);
      expect(text(one('held-overdue'))).not.toContain('actions');
      expect(one('held-hint')).toBeNull();
    });

    it.each([
      [
        1,
        "Le téléphone l'a supprimée à 72 h sans l'avoir envoyée à FIDJU.",
        "Accuser réception de l'alerte de sécurité supprimée de Pape Démo",
      ],
      [
        2,
        'Le téléphone les a supprimées à 72 h sans les avoir envoyées à FIDJU.',
        'Accuser réception des alertes de sécurité supprimées de Pape Démo',
      ],
    ])(
      'supprimée seule (%i) : pas de bloc des actions, phrase dans le bloc rouge',
      async (count, sentence, label) => {
        await render([{ ...LOST_ONLY, expiredActions: [{ type: 'SAFETY_ALERT', count }] }]);

        expect(text(one('held-safety-expired'))).toBe(
          `Alerte de sécurité supprimée ${count} ${sentence}`,
        );
        expect(one('held-expired')).toBeNull();
        expect(lists()).toHaveLength(0);
        expect(text(cards()[0])).not.toContain('Actions supprimées');
        expect(text(one('held-ack-open'))).toBe('Accuser réception');
        expect(ackLabel()).toBe(label);
        expect(one('held-safety-expired')!.nextElementSibling).toBe(one('held-ack-open'));
      },
    );

    it('supprimée seule, d’autres actions gardées : chaque partie suit sa règle', async () => {
      await render([{ ...PAPE, expiredActions: [{ type: 'SAFETY_ALERT', count: 1 }] }]);

      expect(one('held-expired')).toBeNull();
      expect(text(one('held-safety-expired'))).toContain("Le téléphone l'a supprimée");
      expect(text(one('held-kept'))).toBe('Étape de course 2');
      expect(text(cards()[0])).toContain('Encore gardées sur le téléphone');
      expect(hint()).toContain('Elles seront envoyées');
      expect(ackLabel()).toBe("Accuser réception de l'alerte de sécurité supprimée de Pape Démo");
    });

    it('gardée seule, d’autres actions supprimées : bloc des actions conservé', async () => {
      await render([{ ...PAPE, heldActions: [{ type: 'SAFETY_ALERT', count: 1 }] }]);

      expect(text(one('held-expired'))).toContain('Encaissement en espèces 2');
      expect(one('held-kept')).toBeNull();
      expect(hint()).toContain('Elle sera envoyée');
      expect(ackLabel()).toBe('Accuser réception des actions supprimées de Pape Démo');
    });
  });
});
