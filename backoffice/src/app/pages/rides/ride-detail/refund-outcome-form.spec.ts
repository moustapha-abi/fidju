import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome } from '../../../../testing/back-home';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Refund } from '../../../api/refund.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import fr from '../../../i18n/fr.json';
import { formatInteger } from '../../../shared/format.pipes';
import { RideDetail } from './ride-detail';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const RIDE_URL = `/api/v1/rides/${RIDE_ID}`;
const PAYMENTS_URL = `${RIDE_URL}/payments`;
const REFUNDS_URL = '/api/v1/refunds';
const OUTCOME_URL = '/api/v1/refunds/rf-1/outcome';
const KEYS = fr.rides.detail.refunds.issue;

const PAID = ride({ status: 'PAYEE', paymentStatus: 'SUCCEEDED', paymentMethod: 'WAVE' });

const WAVE = payment({
  id: 'p-1',
  status: 'SUCCEEDED',
  channel: 'ONLINE_CHECKOUT',
  revision: 2,
  pendingRefundAmountXof: 500,
});

function refund(overrides: Partial<Refund> = {}): Refund {
  return {
    id: 'rf-1',
    paymentId: 'p-1',
    rideId: RIDE_ID,
    method: 'WAVE',
    mode: 'PROVIDER',
    status: 'UNCONFIRMED',
    amountXof: 500,
    reason: 'Motif démo',
    unconfirmedReason: 'PROVIDER_TIMEOUT',
    supportCheckRequiredAt: '2026-11-08T11:37:00Z',
    requestedBy: { userId: 'u-1', role: 'SUPPORT', displayName: 'Support Démo' },
    createdAt: '2026-11-08T11:02:00Z',
    completedAt: null,
    ...overrides,
  };
}

/** Remboursement rendu par le cœur après une saisie. */
function recorded(status: 'SUCCEEDED' | 'FAILED'): Refund {
  return refund({
    status,
    unconfirmedReason: null,
    completedAt: '2026-11-08T14:10:00Z',
    providerReference: status === 'SUCCEEDED' ? 'TEST-WAVE-R-1' : null,
    failureReason: status === 'FAILED' ? 'SUPPORT_REPORTED' : null,
    outcomeRecordedBy: { userId: 'u-1', role: 'SUPPORT', displayName: 'Support Démo' },
    outcomeComment: 'Vérifié (démo) <b>texte</b>',
  });
}

const text = (node: Element | null | undefined): string =>
  (node?.textContent ?? '').replace(/[ \t\n]+/g, ' ').trim();

describe('Issue d’un remboursement à vérifier (L1-PAY-03)', () => {
  let fixture: ComponentFixture<RideDetail>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let busy: boolean[];
  let auth: FakeAuthService;

  const byId = <E extends HTMLElement = HTMLElement>(id: string): E | null =>
    root.querySelector<E>(`[data-testid="${id}"]`);

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function click(id: string): Promise<void> {
    byId(id)!.click();
    await settle();
  }

  const request = (url: string): TestRequest => http.expectOne((r) => r.url === url);

  async function answerSections(items: Refund[]): Promise<void> {
    request(PAYMENTS_URL).flush({ items: [WAVE], nextCursor: null });
    for (const read of http.match((r) => r.url === REFUNDS_URL)) {
      read.flush({ items, nextCursor: null });
    }
    http.match((r) => r.url === `${RIDE_URL}/events`);
    await settle();
  }

  async function render(
    items: Refund[] = [refund()],
    roles: readonly BackofficeRole[] = ['SUPPORT'],
  ): Promise<void> {
    TestBed.configureTestingModule({
      imports: [RideDetail],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth((auth = new FakeAuthService(roles))),
        provideFakeRealtime(new FakeRealtimeService()),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    busy = [];
    fixture.componentInstance.busy.subscribe((value) => busy.push(value));
    root = fixture.nativeElement as HTMLElement;
    await settle();
    request(RIDE_URL).flush(PAID);
    await settle();
    await answerSections(items);
  }

  async function type(id: string, value: string): Promise<void> {
    const field = root.querySelector<HTMLInputElement>(`#${id}`)!;
    field.value = value;
    field.dispatchEvent(new Event('input'));
    await settle();
  }

  async function choose(outcome: 'SUCCEEDED' | 'FAILED'): Promise<void> {
    root.querySelector<HTMLInputElement>(`input[value="${outcome}"]`)!.click();
    await settle();
  }

  async function confirm(outcome: 'SUCCEEDED' | 'FAILED'): Promise<void> {
    await click('ride-refund-record');
    await choose(outcome);
    if (outcome === 'SUCCEEDED') {
      await type('outcome-reference', ' TEST-WAVE-R-1 ');
    }
    await type('outcome-comment', '  Vérifié (démo)  ');
    await click('outcome-check');
  }

  describe('encadré « À vérifier »', () => {
    it('pendant les renvois : « Actualiser » seul, rien à noter', async () => {
      await render([refund({ supportCheckRequiredAt: null })]);

      const box = byId('ride-refund-unconfirmed')!;
      expect(text(box)).toContain(fr.rides.detail.refunds.unconfirmedHelp.retrying);
      expect(byId('ride-refund-record')).toBeNull();
      expect(byId('ride-refund-last-retry')).toBeNull();
      expect(box.querySelectorAll('button')).toHaveLength(1);
      expect(root.querySelectorAll('[data-testid="ride-refund-refresh"]')).toHaveLength(1);
    });

    it('renvois épuisés : « Noter l’issue » au support, avec le dernier renvoi', async () => {
      await render();

      expect(text(byId('ride-refund-unconfirmed'))).toContain(
        fr.rides.detail.refunds.unconfirmedHelp.support,
      );
      expect(byId('ride-refund-record')).not.toBeNull();
      expect(byId('ride-refund-last-retry')).not.toBeNull();
      expect(byId('ride-refund-support-only')).toBeNull();
      expect(text(byId('ride-payments') ?? root)).toContain(
        fr.rides.detail.refunds.blocked.unconfirmed,
      );
    });

    it('administrateur : voit le remboursement, « Seul le support note l’issue », sans bouton', async () => {
      await render([refund()], ['ADMIN']);

      expect(text(byId('ride-refund-support-only'))).toBe(KEYS.supportOnly);
      expect(text(byId('ride-refund-unconfirmed'))).toContain(
        fr.rides.detail.refunds.unconfirmedHelp.other,
      );
      expect(byId('ride-refund-record')).toBeNull();
    });
  });

  describe('saisie et envoi', () => {
    it('ne présélectionne rien et demande le choix et la vérification', async () => {
      await render();
      await click('ride-refund-record');

      expect(root.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
      expect(byId('outcome-form')!.querySelector('#outcome-reference')).toBeNull();
      await click('outcome-check');
      expect(text(byId('outcome-form'))).toContain(KEYS.outcomeRequired);
      expect(text(byId('outcome-form'))).toContain(KEYS.commentRequired);
      expect(byId('outcome-question')).toBeNull();
    });

    it('exige la référence pour « Wave a remboursé » seulement', async () => {
      await render();
      await click('ride-refund-record');
      await choose('SUCCEEDED');
      await type('outcome-comment', 'Vérifié (démo)');
      await click('outcome-check');

      expect(text(byId('outcome-form'))).toContain(KEYS.referenceRequired);
      expect(byId('outcome-question')).toBeNull();

      await choose('FAILED');
      expect(root.querySelector('#outcome-reference')).toBeNull();
      await click('outcome-check');
      expect(byId('outcome-warning')).not.toBeNull();
    });

    it('interdit toute donnée personnelle du passager et borne les champs', async () => {
      await render();
      await click('ride-refund-record');
      await choose('SUCCEEDED');

      expect(text(byId('outcome-form'))).toContain('aucune donnée personnelle du passager');
      expect(root.querySelector('#outcome-comment')!.getAttribute('maxlength')).toBe('1000');
      expect(root.querySelector('#outcome-reference')!.getAttribute('maxlength')).toBe('100');
    });

    it('vide la référence quand le choix passe à « Wave n’a pas remboursé »', async () => {
      await render();
      await click('ride-refund-record');
      await choose('SUCCEEDED');
      await type('outcome-reference', 'TEST-WAVE-R-1');

      await choose('FAILED');
      await choose('SUCCEEDED');

      expect(root.querySelector<HTMLInputElement>('#outcome-reference')!.value).toBe('');
    });

    it('écrit la limite de la vérification avec le séparateur des milliers', async () => {
      await render();
      await click('ride-refund-record');

      expect(byId('outcome-form')!.querySelector('#outcome-comment-help')!.textContent).toContain(
        `${formatInteger(1000)} caractères`,
      );
    });

    for (const [outcome, question] of [
      ['SUCCEEDED', KEYS.confirmSucceededNoAmount],
      ['FAILED', KEYS.confirmFailedNoAmount],
    ] as const) {
      it(`confirmation ${outcome} : un montant inexact n’est jamais affiché`, async () => {
        await render([refund({ amountXof: Number.MAX_SAFE_INTEGER + 1 })]);
        await confirm(outcome);

        const shown = text(byId('outcome-question'));
        expect(shown).toContain(question);
        expect(shown).toContain(fr.rides.amountUnavailable);
        expect(shown).not.toContain('FCFA');
        expect(shown).not.toMatch(/\d/);
      });
    }

    it('confirme puis enregistre « Effectué » avec une clé d’idempotence', async () => {
      await render();
      await confirm('SUCCEEDED');

      expect(text(byId('outcome-question'))).toContain('500');
      expect(byId('outcome-warning')).toBeNull();
      expect(byId('outcome-effects')!.querySelectorAll('li')).toHaveLength(4);
      http.expectNone(OUTCOME_URL);
      await click('outcome-send');

      const sent = request(OUTCOME_URL);
      expect(sent.request.method).toBe('POST');
      expect(sent.request.body).toEqual({
        outcome: 'SUCCEEDED',
        comment: 'Vérifié (démo)',
        providerReference: 'TEST-WAVE-R-1',
      });
      expect(sent.request.headers.get('Idempotency-Key')).toBeTruthy();
      expect(busy).toEqual([true]);
      sent.flush(recorded('SUCCEEDED'));
      await settle();
      request(RIDE_URL).flush(PAID);
      await answerSections([recorded('SUCCEEDED')]);

      expect(busy).toEqual([true, false]);
      expect(text(byId('ride-refund-outcome'))).toBe(KEYS.noted.SUCCEEDED);
      expect(text(byId('ride-refund-outcome-by'))).toBe('Support Démo');
      // Texte libre : jamais interprété.
      expect(byId('ride-refund-verification')!.textContent).toBe('Vérifié (démo) <b>texte</b>');
      expect(byId('ride-refund-unconfirmed')).toBeNull();
    });

    it('enregistre « Échec » sans référence, puis offre « Nouvelle tentative »', async () => {
      await render();
      await confirm('FAILED');
      await click('outcome-send');

      const sent = request(OUTCOME_URL);
      expect(sent.request.body).toEqual({ outcome: 'FAILED', comment: 'Vérifié (démo)' });
      sent.flush(recorded('FAILED'));
      await settle();
      request(RIDE_URL).flush(PAID);
      request(PAYMENTS_URL).flush({
        items: [{ ...WAVE, revision: 3, pendingRefundAmountXof: 0 }],
        nextCursor: null,
      });
      request(REFUNDS_URL).flush({ items: [recorded('FAILED')], nextCursor: null });
      http.match((r) => r.url === `${RIDE_URL}/events`);
      await settle();

      expect(text(byId('ride-refund-outcome'))).toBe(KEYS.noted.FAILED);
      expect(byId('ride-refund-again')).not.toBeNull();
    });
  });

  describe('refus', () => {
    async function refuse(status: number, code: string, errors?: unknown[]): Promise<void> {
      await render();
      await confirm('SUCCEEDED');
      await click('outcome-send');
      const sent = request(OUTCOME_URL);
      if (status === 0) {
        sent.error(new ProgressEvent('error'), { status: 0 });
      } else {
        sent.flush(
          { ...(problem(status, code) as object), ...(errors ? { errors } : {}) },
          { status, statusText: 'x' },
        );
      }
      await settle();
    }

    for (const [status, code, message] of [
      [409, 'REFUND_OUTCOME_NOT_ALLOWED', KEYS.refusal.notAllowed],
      [404, 'RESOURCE_NOT_FOUND', KEYS.refusal.notFound],
      [400, 'VALIDATION_ERROR', KEYS.refusal.rejected],
    ] as const) {
      it(`${status} : dit le refus et relit la course`, async () => {
        await refuse(status, code);

        expect(text(byId('outcome-refusal'))).toContain(message);
        expect(byId('outcome-resend')).toBeNull();
        await click('outcome-reread');
        request(RIDE_URL).flush(PAID);
        await answerSections([recorded('SUCCEEDED')]);
        expect(byId('ride-refund-unconfirmed')).toBeNull();
        expect(byId('ride-refund-outcome')).toBeNull();
      });
    }

    it('422 : revient à la saisie sur la référence', async () => {
      await refuse(422, 'REFUND_PROVIDER_REFERENCE_REQUIRED');

      expect(root.querySelector('#outcome-reference')!.getAttribute('aria-invalid')).toBe('true');
      expect(text(byId('outcome-form'))).toContain(KEYS.referenceRequired);
    });

    it('400 sur le commentaire : revient à la saisie, sans texte du serveur', async () => {
      await refuse(400, 'VALIDATION_ERROR', [{ field: 'comment', message: 'TEXTE SERVEUR' }]);

      expect(root.querySelector('#outcome-comment')!.getAttribute('aria-invalid')).toBe('true');
      expect(text(byId('outcome-form'))).toContain(fr.rides.detail.refunds.fieldRefused);
      expect(text(root)).not.toContain('TEXTE SERVEUR');
    });

    it('403 : accès refusé et retour à l’accueil', async () => {
      await refuse(403, 'FORBIDDEN');

      expect(text(byId('outcome-refusal'))).toContain(KEYS.refusal.forbidden);
      expectBackHome(root);
      expect(byId('outcome-resend')).toBeNull();
    });

    for (const [status, message] of [
      [0, KEYS.refusal.noResponse],
      [500, KEYS.refusal.serverError],
    ] as const) {
      it(`${status} : renvoie la même saisie avec la même clé`, async () => {
        await render();
        await confirm('SUCCEEDED');
        await click('outcome-send');
        const first = request(OUTCOME_URL);
        if (status === 0) {
          first.error(new ProgressEvent('error'), { status: 0 });
        } else {
          first.flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'x' });
        }
        await settle();

        expect(text(byId('outcome-refusal'))).toContain(message);
        await click('outcome-resend');
        const second = request(OUTCOME_URL);
        expect(second.request.body).toEqual(first.request.body);
        expect(second.request.headers.get('Idempotency-Key')).toBe(
          first.request.headers.get('Idempotency-Key'),
        );
      });
    }

    it('401 : propose de se reconnecter, sans renvoi', async () => {
      await refuse(401, 'UNAUTHENTICATED');

      expect(text(byId('outcome-refusal'))).toContain(fr.errors.unauthenticated);
      expect(byId('outcome-resend')).toBeNull();
      expect(byId('outcome-reread')).toBeNull();
      const reconnect = [...byId('outcome-form')!.querySelectorAll('button')].find(
        (button) => text(button) === fr.auth.expired.reconnect,
      )!;
      reconnect.click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });

    for (const [status, code, message] of [
      [429, 'RATE_LIMITED', fr.errors.rateLimited],
      [409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', fr.errors.requestInProgress],
    ] as const) {
      it(`${code} : renvoie la même saisie avec la même clé et le même corps`, async () => {
        await render();
        await confirm('SUCCEEDED');
        await click('outcome-send');
        const first = request(OUTCOME_URL);
        first.flush(problem(status, code), { status, statusText: 'x' });
        await settle();

        expect(text(byId('outcome-refusal'))).toContain(message);
        await click('outcome-resend');
        const second = request(OUTCOME_URL);
        expect(second.request.body).toEqual(first.request.body);
        expect(second.request.headers.get('Idempotency-Key')).toBe(
          first.request.headers.get('Idempotency-Key'),
        );
      });
    }

    it('réseau coupé : rien n’est envoyé ni mis en file', async () => {
      await render();
      await confirm('FAILED');
      const online = vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(false);
      window.dispatchEvent(new Event('offline'));
      await settle();

      expect(text(byId('outcome-offline'))).toBe(KEYS.offline);
      expect(byId<HTMLButtonElement>('outcome-send')!.disabled).toBe(true);
      online.mockReturnValue(true);
      window.dispatchEvent(new Event('online'));
      await settle();
      http.expectNone(OUTCOME_URL);
      expect(byId<HTMLButtonElement>('outcome-send')!.disabled).toBe(false);
      online.mockRestore();
    });
  });
});
