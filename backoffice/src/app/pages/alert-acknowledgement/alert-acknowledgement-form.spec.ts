import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { maintenanceDueAlert, safetyAlert, silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { provideI18n } from '../../i18n/i18n';
import { AlertAcknowledgementForm } from './alert-acknowledgement-form';

const ALERT = silentAlert({ id: 'a-1' });
const URL = `/api/v1/alerts/${ALERT.id}/acknowledge`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const NBSP = '\u00a0';

@Component({
  imports: [AlertAcknowledgementForm],
  template: `
    <fj-alert-acknowledgement-form
      [alert]="alert()"
      (acknowledged)="done.set($event)"
      (cancelled)="cancelled = cancelled + 1"
      (busy)="busy.push($event)"
      (stale)="stale = stale + 1"
      (uncertain)="uncertain = uncertain + 1"
    />
  `,
})
class Host {
  readonly alert = signal<Alert>(ALERT);
  readonly done = signal<Alert | null>(null);
  cancelled = 0;
  stale = 0;
  uncertain = 0;
  readonly busy: boolean[] = [];
}

/** Texte affiché, blancs ordinaires réduits ; les espaces insécables restent (typographie). */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\r\n]+/g, ' ').replace(/^ | $/g, '');
}

describe('Prise en charge d’une alerte : saisie', () => {
  let fixture: ComponentFixture<Host>;
  let host: Host;
  let http: HttpTestingController;
  let root: HTMLElement;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      imports: [Host],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['OPERATOR'])),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Host);
    host = fixture.componentInstance;
    root = fixture.nativeElement as HTMLElement;
    await settle();
  });

  afterEach(() => http.verify());

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  function comment(): HTMLTextAreaElement {
    const found = root.querySelector<HTMLTextAreaElement>('#alert-ack-comment');
    if (!found) {
      throw new Error('Champ du commentaire absent');
    }
    return found;
  }

  async function type(value: string) {
    comment().value = value;
    comment().dispatchEvent(new Event('input'));
    await settle();
  }

  function submitButton(): HTMLButtonElement | null {
    return root.querySelector<HTMLButtonElement>('[data-testid="alert-ack-submit"]');
  }

  async function submit() {
    submitButton()?.click();
    await settle();
  }

  function expectAcknowledge(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === URL);
  }

  function errorText(): string {
    return text(root.querySelector('fj-error-alert'));
  }

  function fieldError(): string {
    return text(root.querySelector('[data-testid="alert-ack-comment-error"]'));
  }

  it('présente le commentaire comme facultatif, avec la consigne et la limite visible', () => {
    expect(text(root.querySelector('.form-text'))).toBe(
      "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
        `Elle est enregistrée avec votre compte et l'heure${NBSP}; les autres comptes voient ` +
        "votre rôle et l'heure. L'alerte reste affichée jusqu'à sa fermeture automatique, " +
        'au retour des positions de la tablette.',
    );
    expect(text(root.querySelector('label[for="alert-ack-comment"]'))).toBe(
      'Commentaire (facultatif)',
    );
    expect(text(root.querySelector('#alert-ack-comment-help'))).toContain(
      "N'y écrivez ni numéro de téléphone ni autre donnée personnelle non nécessaire",
    );
    expect(text(root.querySelector('[data-testid="alert-ack-count"]'))).toBe(
      `0 / 1${NBSP}000 caractères`,
    );
    expect(comment().getAttribute('aria-describedby')).toContain('alert-ack-comment-help');
    expect(comment().getAttribute('aria-describedby')).toContain('alert-ack-comment-count');
    expect(text(submitButton())).toBe('Prendre en charge');
  });

  it('écrit la fermeture automatique propre à un entretien dû, sans parler de tablette', async () => {
    host.alert.set(maintenanceDueAlert({ id: 'a-1' }));
    await settle();

    expect(text(root.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
      "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
        `Elle est enregistrée avec votre compte et l'heure${NBSP}; les autres comptes voient ` +
        "votre rôle et l'heure. L'alerte reste affichée jusqu'à sa fermeture automatique, " +
        "à l'enregistrement de l'entretien ou à la désactivation du plan d'entretien.",
    );
    expect(text(root.querySelector('[data-testid="alert-ack-intro"]'))).not.toContain('tablette');
  });

  it('n’écrit aucune fermeture automatique pour un type sans texte propre', async () => {
    host.alert.set(silentAlert({ id: 'a-1', type: 'OFF_DUTY_MOVEMENT' }));
    await settle();

    expect(text(root.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
      "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
        `Elle est enregistrée avec votre compte et l'heure${NBSP}; les autres comptes voient ` +
        "votre rôle et l'heure.",
    );
  });

  it('sortie de zone : dit que la prise en charge retire l’alerte de la flotte en direct (ADR 0063)', async () => {
    host.alert.set(silentAlert({ id: 'a-1', type: 'OUT_OF_ZONE' }));
    await settle();

    const intro = text(root.querySelector('[data-testid="alert-ack-intro"]'));
    expect(intro).toContain('Elle retire cette alerte de la flotte en direct');
    expect(intro).toContain("Une nouvelle alerte n'est ouverte qu'à une nouvelle sortie");
    expect(intro).not.toContain('fermeture automatique');
    expect(intro).not.toContain('tablette');
  });

  describe('alerte de sécurité', () => {
    beforeEach(async () => {
      host.alert.set(safetyAlert({ id: 'a-1' }));
      await settle();
    });

    it('dit que l’accusé arrête l’escalade par SMS, et propose « Accuser réception »', () => {
      expect(text(root.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
        "L'accusé de réception arrête l'escalade par SMS. Il est enregistré avec votre compte " +
          `et l'heure${NBSP}; les autres comptes voient votre rôle et l'heure.`,
      );
      expect(text(submitButton())).toBe('Accuser réception');
    });

    it('écrit « Ne notez aucun détail médical. » sous le champ, relié au champ', () => {
      expect(text(root.querySelector('[data-testid="alert-ack-medical"]'))).toBe(
        'Ne notez aucun détail médical.',
      );
      expect(comment().getAttribute('aria-describedby')).toContain('alert-ack-comment-medical');
      expect(root.querySelector('#alert-ack-comment-medical')).not.toBeNull();
    });

    it('envoie l’accusé par le même appel, commentaire facultatif', async () => {
      await type('Passager rappelé (démo)');
      await submit();

      const request = expectAcknowledge();
      expect(request.request.body).toEqual({ comment: 'Passager rappelé (démo)' });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      const acknowledged = safetyAlert({ id: 'a-1', status: 'ACKNOWLEDGED' });
      request.flush(acknowledged);
      await settle();
      expect(host.done()).toEqual(acknowledged);
    });
  });

  it('n’écrit pas la consigne médicale pour une autre alerte', () => {
    expect(root.querySelector('[data-testid="alert-ack-medical"]')).toBeNull();
    expect(comment().getAttribute('aria-describedby')).not.toContain('medical');
  });

  it('prend en charge une alerte d’entretien dû par le même appel', async () => {
    host.alert.set(maintenanceDueAlert({ id: 'a-1' }));
    await settle();
    await type('Garage prévenu (démo)');
    await submit();

    const request = expectAcknowledge();
    expect(request.request.body).toEqual({ comment: 'Garage prévenu (démo)' });
    expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
    const acknowledged = maintenanceDueAlert({ id: 'a-1', status: 'ACKNOWLEDGED' });
    request.flush(acknowledged);
    await settle();
    expect(host.done()).toEqual(acknowledged);
  });

  it('envoie un corps vide sans commentaire, avec une clé d’idempotence', async () => {
    await submit();

    const request = expectAcknowledge();
    expect(request.request.body).toEqual({});
    expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
    const acknowledged = silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' });
    request.flush(acknowledged);
    await settle();

    expect(host.done()).toEqual(acknowledged);
    expect(host.busy).toEqual([true, false]);
  });

  it('tient un commentaire fait d’espaces pour absent', async () => {
    await type('   \n  ');
    await submit();

    expect(expectAcknowledge().request.body).toEqual({});
  });

  it('envoie le commentaire sans les espaces de bord', async () => {
    await type('  Chauffeur joint (démo)\n');
    expect(text(root.querySelector('[data-testid="alert-ack-count"]'))).toBe(
      `25 / 1${NBSP}000 caractères`,
    );
    await submit();

    expect(expectAcknowledge().request.body).toEqual({ comment: 'Chauffeur joint (démo)' });
  });

  it('bloque un commentaire de plus de 1 000 caractères, sans appel à l’API', async () => {
    await type('a'.repeat(1001));

    expect(fieldError()).toBe(
      `Le commentaire dépasse 1${NBSP}000 caractères${NBSP}: raccourcissez-le.`,
    );
    expect(comment().getAttribute('aria-invalid')).toBe('true');
    expect(
      root.querySelector('[data-testid="alert-ack-count"]')?.classList.contains('count-over'),
    ).toBe(true);
    await submit();
    http.expectNone(URL);
  });

  it('bloque un caractère de contrôle, signalé au premier essai', async () => {
    await type('a\u0007b');
    expect(fieldError()).toBe('');
    await submit();

    http.expectNone(URL);
    expect(fieldError()).toContain('caractère invisible non autorisé');
  });

  it('garde la même clé pour un nouvel essai après une coupure, et l’annonce comme incertaine', async () => {
    await type('Tablette redémarrée (démo)');
    await submit();
    const first = expectAcknowledge();
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    expect(errorText()).toContain("La prise en charge n'est peut-être pas enregistrée");
    expect(host.uncertain).toBe(1);
    expect(host.stale).toBe(0);
    expect(text(submitButton())).toBe('Prendre en charge');

    await submit();
    const second = expectAcknowledge();
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    expect(second.request.body).toEqual({ comment: 'Tablette redémarrée (démo)' });
    second.flush(silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' }));
    await settle();
    expect(host.done()?.status).toBe('ACKNOWLEDGED');
  });

  it('change de clé si le commentaire change après une coupure', async () => {
    await submit();
    const first = expectAcknowledge();
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    await type('Autre saisie');
    await submit();
    const second = expectAcknowledge();
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
    second.flush(silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' }));
  });

  it('409 : alerte déjà prise en charge ou close, message clair, plus d’envoi, liste à relire', async () => {
    await type('Vu');
    await submit();
    expectAcknowledge().flush(
      problem(409, 'ALERT_ALREADY_ACKNOWLEDGED', { detail: 'Texte serveur' }),
      {
        status: 409,
        statusText: 'Conflict',
      },
    );
    await settle();

    expect(errorText()).toBe(
      `Cette alerte n'est plus à traiter${NBSP}: elle a déjà été prise en charge, peut-être ` +
        "depuis un autre poste, ou elle s'est fermée automatiquement. Votre saisie n'a pas été " +
        'enregistrée. La liste des alertes est relue.',
    );
    expect(errorText()).not.toContain('Texte serveur');
    expect(host.stale).toBe(1);
    expect(host.uncertain).toBe(0);
    expect(submitButton()).toBeNull();
    expect(comment().readOnly).toBe(true);
    const close = Array.from(root.querySelectorAll('button')).find((b) => text(b) === 'Fermer');
    close?.click();
    expect(host.cancelled).toBe(1);
  });

  it('404 : alerte disparue, message clair, liste à relire', async () => {
    await submit();
    expectAcknowledge().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
      status: 404,
      statusText: 'Not Found',
    });
    await settle();

    expect(errorText()).toContain('Cette alerte est introuvable');
    expect(host.stale).toBe(1);
    expect(submitButton()).toBeNull();
  });

  it('400 : message sur le commentaire, saisie gardée, nouvel essai avec une nouvelle clé', async () => {
    await type('Commentaire refusé (démo)');
    await submit();
    const first = expectAcknowledge();
    const key = first.request.headers.get('Idempotency-Key');
    first.flush(
      problem(400, 'VALIDATION_ERROR', {
        errors: [{ field: 'comment', message: '<b>message du serveur</b>' }],
      }),
      { status: 400, statusText: 'Bad Request' },
    );
    await settle();

    expect(errorText()).toContain('le serveur a refusé le commentaire');
    expect(errorText()).not.toContain('message du serveur');
    expect(fieldError()).toBe('Le serveur a refusé ce commentaire. Vérifiez-le, puis réessayez.');
    expect(comment().getAttribute('aria-invalid')).toBe('true');
    expect(comment().value).toBe('Commentaire refusé (démo)');
    expect(host.stale).toBe(0);

    await submit();
    const second = expectAcknowledge();
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
    second.flush(silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' }));
  });

  it('403 : action interdite, plus d’envoi', async () => {
    await submit();
    expectAcknowledge().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
    await settle();

    expect(errorText()).toContain("Votre compte n'a pas le droit");
    expect(submitButton()).toBeNull();
  });

  it('« Annuler » ferme sans appel à l’API', async () => {
    Array.from(root.querySelectorAll('button'))
      .find((b) => text(b) === 'Annuler')
      ?.click();
    await settle();

    expect(host.cancelled).toBe(1);
    http.expectNone(URL);
  });
});
