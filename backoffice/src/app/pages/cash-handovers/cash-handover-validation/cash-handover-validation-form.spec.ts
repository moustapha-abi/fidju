import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { cashHandover, driver, shiftSummary } from '../../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { CashHandover } from '../../../api/driver.models';
import { BackofficeRole } from '../../../auth/roles';
import fr from '../../../i18n/fr.json';
import { provideI18n } from '../../../i18n/i18n';
import { CashHandovers } from '../cash-handovers';

const LIST_URL = '/api/v1/cash-handovers';
/** Page d'encaissements vide (`listCashHandoverPayments`). */
const NO_PAYMENTS = { items: [], nextCursor: null };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const MODOU = driver();

/** Remise à valider : 1 900 FCFA attendus. */
const PENDING = cashHandover();

/** Seconde remise à valider, pour vérifier que seule la remise validée quitte la liste. */
const OTHER = cashHandover({
  id: '0193f0c2-0000-7000-8000-0000000000f2',
  shiftId: '0193f0c2-0000-7000-8000-0000000000b1',
  createdAt: '2026-10-29T12:00:00Z',
});

/** Réponse du serveur à la validation : manque de 100 FCFA, commentaire libre fictif. */
function validated(overrides: Partial<CashHandover> = {}): CashHandover {
  return cashHandover({
    status: 'VALIDATED',
    receivedAmountXof: 1800,
    discrepancyXof: -100,
    comment: 'Monnaie rendue deux fois <b>(démo)</b>',
    validatedBy: { userId: 'u-1', role: 'FLEET_MANAGER', displayName: 'Gestionnaire démo' },
    validatedAt: '2026-10-29T16:10:00Z',
    ...overrides,
  });
}

/** Texte visible, un espace entre deux éléments. */
function text(node: Element | null | undefined): string {
  if (!node) {
    return '';
  }
  const parts: string[] = [];
  const walker = node.ownerDocument.createTreeWalker(node, NodeFilter.SHOW_TEXT);
  for (let current = walker.nextNode(); current; current = walker.nextNode()) {
    parts.push(current.textContent ?? '');
  }
  return parts.join(' ').replace(/\s+/g, ' ').trim();
}

describe('Caisse : validation d’une remise', () => {
  let fixture: ComponentFixture<CashHandovers>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Liste lue, puis détail de la première remise ouvert et lu. */
  async function openDetail(
    options: {
      roles?: readonly BackofficeRole[];
      handover?: CashHandover;
      items?: CashHandover[];
      nextCursor?: string | null;
      /** Lecture des encaissements en échec : message `role="alert"` au-dessus du formulaire. */
      paymentsFail?: boolean;
    } = {},
  ) {
    const handover = options.handover ?? PENDING;
    TestBed.configureTestingModule({
      imports: [CashHandovers],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(options.roles ?? ['FLEET_MANAGER'])),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CashHandovers);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    http.expectOne((r) => r.url === '/api/v1/drivers').flush({ items: [MODOU], nextCursor: null });
    http
      .expectOne((r) => r.method === 'GET' && r.url === LIST_URL)
      .flush({ items: options.items ?? [handover, OTHER], nextCursor: options.nextCursor ?? null });
    await settle();

    root.querySelector<HTMLButtonElement>(`[data-cash-detail="${handover.id}"]`)?.click();
    await settle();
    http.expectOne(`${LIST_URL}/${handover.id}`).flush(handover);
    await settle();
    const payments = http.expectOne((r) => r.url === `${LIST_URL}/${handover.id}/cash-payments`);
    if (options.paymentsFail) {
      payments.flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
    } else {
      payments.flush(NO_PAYMENTS);
    }
    http.expectOne(`/api/v1/shifts/${handover.shiftId}/summary`).flush(shiftSummary());
    await settle();
  }

  function el<T extends HTMLElement = HTMLElement>(selector: string): T | null {
    return root.querySelector<T>(selector);
  }

  function field(testId: string): string {
    return text(el(`[data-testid="${testId}"]`));
  }

  function amountInput(): HTMLInputElement {
    const input = el<HTMLInputElement>('#cash-validate-amount');
    if (!input) {
      throw new Error('Champ du montant remis absent');
    }
    return input;
  }

  function commentInput(): HTMLTextAreaElement {
    const input = el<HTMLTextAreaElement>('#cash-validate-comment');
    if (!input) {
      throw new Error('Champ du commentaire absent');
    }
    return input;
  }

  async function type(input: HTMLInputElement | HTMLTextAreaElement, value: string) {
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await settle();
  }

  function reviewButton(): HTMLButtonElement {
    const button = el<HTMLButtonElement>('[data-testid="cash-validate-review"]');
    if (!button) {
      throw new Error('Bouton « Valider la remise » absent');
    }
    return button;
  }

  async function review() {
    reviewButton().click();
    await settle();
  }

  async function confirm() {
    el<HTMLButtonElement>('[data-testid="cash-validate-confirm-button"]')?.click();
    await settle();
  }

  function expectValidate(): TestRequest {
    return http.expectOne(
      (r) => r.method === 'POST' && r.url === `${LIST_URL}/${PENDING.id}/validate`,
    );
  }

  /** Saisie complète avec un manque de 100 FCFA, jusqu'à la confirmation. */
  async function fillShortfall() {
    await type(amountInput(), '1800');
    await type(commentInput(), '  Monnaie rendue deux fois <b>(démo)</b>  ');
    await review();
  }

  function listRows(): string[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-cash-row]')).map(
      (row) => row.dataset['cashRow'] ?? '',
    );
  }

  afterEach(() => http.verify());

  describe('rôles', () => {
    it('montre le formulaire au gestionnaire de flotte, à la place de la note d’attente', async () => {
      await openDetail();

      expect(el('[data-testid="cash-validate"]')).not.toBeNull();
      expect(el('[data-testid="cash-detail-pending"]')).toBeNull();
    });

    it('laisse la remise en lecture seule à l’administrateur', async () => {
      await openDetail({ roles: ['ADMIN'] });

      expect(el('[data-testid="cash-validate"]')).toBeNull();
      expect(field('cash-detail-pending')).toBe(
        'Remise en attente de validation par le gestionnaire de flotte.',
      );
    });

    it('n’offre pas de validation pour une remise déjà validée', async () => {
      await openDetail({ handover: validated() });

      expect(el('[data-testid="cash-validate"]')).toBeNull();
      expect(field('cash-detail-status')).toBe('Validée');
    });
  });

  describe('saisie et écart', () => {
    it('bloque la validation tant que le montant remis n’est pas saisi, et le dit', async () => {
      await openDetail();

      expect(field('cash-validate-expected')).toBe('1 900 FCFA');
      expect(field('cash-validate-gap')).toBe('Saisissez le montant remis');
      expect(reviewButton().getAttribute('aria-disabled')).toBe('true');
      expect(reviewButton().disabled).toBe(false);
      expect(reviewButton().getAttribute('aria-describedby')).toBe('cash-validate-blocked');
      expect(field('cash-validate-blocked')).toBe(
        'Saisissez le montant remis pour valider la remise.',
      );

      await review();
      expect(document.activeElement).toBe(amountInput());
      expect(amountInput().getAttribute('aria-invalid')).toBe('true');
      expect(text(el('#cash-validate-amount-error'))).toBe('Ce champ est obligatoire.');
    });

    it('affiche sous le commentaire la consigne de ne pas écrire le nom ni le numéro du client', async () => {
      await openDetail();

      const notice = el('#cash-validate-comment-notice');
      expect(text(notice)).toBe("N'écrivez ni le nom ni le numéro du client.");
      expect(
        el('#cash-validate-comment')
          ?.getAttribute('aria-describedby')
          ?.split(' ')
          .includes('cash-validate-comment-notice'),
      ).toBe(true);
      expect(notice?.classList.contains('field-help--notice')).toBe(true);
      expect(el('#cash-validate-comment')?.getAttribute('aria-describedby')).toBe(
        'cash-validate-comment-notice cash-validate-comment-help cash-validate-comment-error',
      );
      const help = el('#cash-validate-comment-help');
      expect(help).not.toBeNull();
      // Une seule fois dans le formulaire, avant l'aide.
      expect(root.textContent?.split("N'écrivez ni le nom ni le numéro du client.").length).toBe(2);
      expect(
        notice!.compareDocumentPosition(help!) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
      expect(fr.cash.validate.commentNotice).toBe("N'écrivez ni le nom ni le numéro du client.");
    });

    it('affiche l’écart nul et laisse le commentaire facultatif', async () => {
      await openDetail();
      await type(amountInput(), '1900');

      expect(field('cash-validate-gap')).toBe('Aucun écart');
      expect(el('[data-testid="cash-validate-gap"]')?.classList.contains('gap-flag')).toBe(false);
      expect(text(el('label[for="cash-validate-comment"]'))).toBe('Commentaire (facultatif)');
      expect(reviewButton().hasAttribute('aria-disabled')).toBe(false);
      expect(el('[data-testid="cash-validate-blocked"]')).toBeNull();
    });

    it('affiche un excédent ou un manque au fil de la saisie, en FCFA à la française', async () => {
      await openDetail();

      await type(amountInput(), '12000');
      expect(field('cash-validate-gap')).toBe('Excédent de 10 100 FCFA');

      await type(amountInput(), '1800');
      expect(field('cash-validate-gap')).toBe('Manque de 100 FCFA');
      expect(el('[data-testid="cash-validate-gap"]')?.classList.contains('gap-flag')).toBe(true);
    });

    it('exige un commentaire pour un écart non nul : bouton bloqué et message clair', async () => {
      await openDetail();
      await type(amountInput(), '1800');

      expect(text(el('label[for="cash-validate-comment"]'))).toBe(
        'Commentaire (obligatoire : écart constaté)',
      );
      expect(commentInput().getAttribute('aria-required')).toBe('true');
      expect(reviewButton().getAttribute('aria-disabled')).toBe('true');
      // Raison du blocage en texte secondaire ; aucune erreur rouge avant une tentative.
      expect(field('cash-validate-blocked')).toBe('Ajoutez un commentaire pour valider la remise.');
      expect(el('[data-testid="cash-validate-blocked"]')?.className).toBe('blocked');
      expect(el('#cash-validate-comment-error')).toBeNull();
      expect(commentInput().getAttribute('aria-invalid')).toBe('false');
      expect(el('#cash-validate-comment-help')?.textContent).toContain(
        '1\u00a0000 caractères au plus.',
      );
      expect(text(el('#cash-validate-comment-help'))).toContain("Pas d'information sensible");

      await review();
      expect(el('[data-testid="cash-validate-confirm"]')).toBeNull();
      expect(document.activeElement).toBe(commentInput());
      expect(commentInput().getAttribute('aria-invalid')).toBe('true');
      expect(text(el('#cash-validate-comment-error'))).toBe(
        'Un écart est constaté : ajoutez un commentaire qui l’explique.'.replace('’', "'"),
      );

      // Un commentaire fait d'espaces ne suffit pas.
      await type(commentInput(), '   ');
      expect(reviewButton().getAttribute('aria-disabled')).toBe('true');

      await type(commentInput(), 'Monnaie rendue deux fois');
      expect(reviewButton().hasAttribute('aria-disabled')).toBe(false);
      expect(el('[data-testid="cash-validate-blocked"]')).toBeNull();
    });

    it('refuse un montant qui n’est pas un entier positif ou nul, sans rien envoyer', async () => {
      await openDetail();

      for (const [value, message] of [
        ['1800,5', 'Saisissez un nombre entier.'],
        ['1 800', 'Saisissez un nombre entier.'],
        ['-100', 'La valeur doit être au moins 0.'],
      ]) {
        await type(amountInput(), value);
        expect(field('cash-validate-gap')).toBe('Saisissez le montant remis');
        await review();
        expect(text(el('#cash-validate-amount-error'))).toBe(message);
        expect(el('[data-testid="cash-validate-confirm"]')).toBeNull();
      }
    });

    it('limite le commentaire à 1000 caractères', async () => {
      await openDetail();

      expect(commentInput().getAttribute('maxlength')).toBe('1000');
      await type(amountInput(), '1800');
      await type(commentInput(), 'x'.repeat(1001));
      await review();
      expect(text(el('#cash-validate-comment-error'))).toBe('1000 caractères au plus.');
      expect(el('[data-testid="cash-validate-confirm"]')).toBeNull();
    });

    it('accepte 0 FCFA remis, avec un commentaire', async () => {
      await openDetail();
      await type(amountInput(), '0');

      expect(field('cash-validate-gap')).toBe('Manque de 1 900 FCFA');
      await type(commentInput(), 'Rien remis (démo)');
      await review();
      await confirm();

      expect(expectValidate().request.body).toEqual({
        receivedAmountXof: 0,
        comment: 'Rien remis (démo)',
      });
    });
  });

  describe('confirmation et envoi', () => {
    it('récapitule la saisie avant l’envoi, puis permet de la modifier', async () => {
      await openDetail();
      await fillShortfall();

      expect(document.activeElement?.textContent?.trim()).toBe('Confirmer la validation');
      expect(field('cash-validate-confirm-received')).toBe('1 800 FCFA');
      expect(field('cash-validate-confirm-gap')).toBe('Manque de 100 FCFA');
      const comment = el('[data-testid="cash-validate-confirm-comment"]');
      expect(comment?.textContent).toBe('Monnaie rendue deux fois <b>(démo)</b>');
      expect(comment?.querySelector('b')).toBeNull();

      Array.from(root.querySelectorAll<HTMLButtonElement>('button'))
        .find((button) => text(button) === 'Modifier la saisie')
        ?.click();
      await settle();
      expect(amountInput().value).toBe('1800');
      expect(commentInput().value).toBe('  Monnaie rendue deux fois <b>(démo)</b>  ');
      expect(document.activeElement).toBe(amountInput());
    });

    it('envoie le montant et le commentaire nettoyé avec une Idempotency-Key, sans commentaire si l’écart est nul', async () => {
      await openDetail();
      await type(amountInput(), '1900');
      await review();
      await confirm();

      const request = expectValidate();
      expect(request.request.body).toEqual({ receivedAmountXof: 1900 });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush(validated({ receivedAmountXof: 1900, discrepancyXof: 0, comment: null }));
      await settle();

      expect(field('cash-detail-discrepancy')).toBe('Aucun écart');
    });

    it('garde le volet ouvert pendant l’envoi', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      const close = Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
        (button) => text(button) === 'Fermer',
      );
      expect(close?.disabled).toBe(true);
      expect(field('cash-validate-confirm-button')).toBe('Enregistrement en cours…');
      expectValidate().flush(validated());
      await settle();
      expect(close?.disabled).toBe(false);
    });

    it('montre la remise validée renvoyée par le serveur, et la retire de la liste à valider', async () => {
      await openDetail();
      expect(listRows()).toEqual([PENDING.id, OTHER.id]);
      await fillShortfall();
      await confirm();

      const request = expectValidate();
      expect(request.request.body).toEqual({
        receivedAmountXof: 1800,
        comment: 'Monnaie rendue deux fois <b>(démo)</b>',
      });
      request.flush(validated());
      await settle();

      expect(el('[data-testid="cash-validate"]')).toBeNull();
      expect(field('cash-validate-success')).toBe(
        'Remise validée. La validation enregistrée est affichée ci-dessous.',
      );
      expect(document.activeElement).toBe(el('[data-testid="cash-validate-success"]'));
      expect(field('cash-detail-status')).toBe('Validée');
      expect(field('cash-detail-received')).toBe('1 800 FCFA');
      expect(field('cash-detail-discrepancy')).toBe('Manque de 100 FCFA');
      expect(field('cash-detail-validated-by')).toBe('Gestionnaire démo');
      const validation = text(el('[data-testid="cash-detail-validation"]'));
      // 16:10 UTC : 16:10 à Ziguinchor (Africa/Dakar, UTC+0 toute l'année).
      expect(validation).toContain('Validée le 29/10/2026 · 16:10');
      const comment = el('[data-testid="cash-detail-comment"]');
      expect(comment?.textContent).toBe('Monnaie rendue deux fois <b>(démo)</b>');
      expect(comment?.querySelector('b')).toBeNull();

      expect(listRows()).toEqual([OTHER.id]);
      expect(field('cash-summary')).toContain('1 remise affichée');
    });

    it('relit la liste quand la dernière ligne affichée est validée et qu’une page suivante existe', async () => {
      await openDetail({ items: [PENDING], nextCursor: 'curseur-2' });
      expect(listRows()).toEqual([PENDING.id]);
      await fillShortfall();
      await confirm();
      expectValidate().flush(validated());
      await settle();

      const request = http.expectOne((r) => r.method === 'GET' && r.url === LIST_URL);
      expect(request.request.params.get('cursor')).toBeNull();
      expect(request.request.params.get('status')).toBe('PENDING_VALIDATION');
      expect(text(el('[data-testid="cash-empty"]'))).toBe('');
      request.flush({ items: [OTHER], nextCursor: null });
      await settle();

      expect(listRows()).toEqual([OTHER.id]);
      expect(root.textContent).not.toContain('Aucune remise à valider');
      // Le volet reste ouvert sur la remise validée.
      expect(field('cash-detail-status')).toBe('Validée');
    });

    it('affiche la liste vide quand la dernière remise est validée sans page suivante', async () => {
      await openDetail({ items: [PENDING] });
      await fillShortfall();
      await confirm();
      expectValidate().flush(validated());
      await settle();

      expect(listRows()).toEqual([]);
      expect(root.textContent).toContain('Aucune remise à valider');
    });

    it('remplace la ligne quand la liste montre aussi les remises validées', async () => {
      await openDetail();
      // Liste lue sans filtre de statut : la ligne reste, au statut « Validée ».
      el<HTMLButtonElement>('.drawer-head button')?.click();
      await settle();
      const status = el<HTMLSelectElement>('#cash-status');
      if (status) {
        status.value = '';
        status.dispatchEvent(new Event('change'));
      }
      el('form.filters')?.dispatchEvent(new Event('submit'));
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === LIST_URL)
        .flush({ items: [PENDING, OTHER], nextCursor: null });
      await settle();
      el<HTMLButtonElement>(`[data-cash-detail="${PENDING.id}"]`)?.click();
      await settle();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      http.expectOne((r) => r.url === `${LIST_URL}/${PENDING.id}/cash-payments`).flush(NO_PAYMENTS);
      http.expectOne(`/api/v1/shifts/${PENDING.shiftId}/summary`).flush(shiftSummary());
      await settle();

      await fillShortfall();
      await confirm();
      expectValidate().flush(validated());
      await settle();

      expect(listRows()).toEqual([PENDING.id, OTHER.id]);
      expect(text(el(`[data-cash-row="${PENDING.id}"] [data-testid="cash-status"]`))).toBe(
        'Validée',
      );
    });
  });

  describe('erreurs', () => {
    it('409 déjà validée : relit la remise et l’affiche validée, avec un message clair', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(problem(409, 'CASH_HANDOVER_ALREADY_VALIDATED'), {
        status: 409,
        statusText: 'Conflit',
      });
      await settle();
      const other = validated({
        receivedAmountXof: 1900,
        discrepancyXof: 0,
        comment: null,
        validatedBy: { userId: 'u-2', role: 'FLEET_MANAGER', displayName: 'Autre gestionnaire' },
      });
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(other);
      await settle();

      expect(el('[data-testid="cash-validate"]')).toBeNull();
      expect(field('cash-validate-superseded')).toContain(
        'Cette remise avait déjà été validée, depuis un autre poste ou par un envoi précédent',
      );
      expect(field('cash-detail-status')).toBe('Validée');
      expect(field('cash-detail-received')).toBe('1 900 FCFA');
      expect(field('cash-detail-validated-by')).toBe('Autre gestionnaire');
      expect(listRows()).toEqual([OTHER.id]);
    });

    it('409 déjà validée sans relecture possible : le dit et retire la confirmation', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(problem(409, 'CASH_HANDOVER_ALREADY_VALIDATED'), {
        status: 409,
        statusText: 'Conflit',
      });
      await settle();
      http
        .expectOne(`${LIST_URL}/${PENDING.id}`)
        .flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();

      expect(text(el('[data-fj-error-alert]'))).toContain(
        'Cette remise a déjà été validée, mais elle n',
      );
      expect(el('[data-testid="cash-validate-confirm-button"]')).toBeNull();
      expect(field('cash-validate-confirm-received')).toBe('1 800 FCFA');
    });

    it('422 commentaire exigé : relit la remise, revient à la saisie gardée et signale le commentaire', async () => {
      await openDetail();
      // Pas d'écart selon le montant attendu affiché (1 900 FCFA)…
      await type(amountInput(), '1900');
      await review();
      await confirm();

      expectValidate().flush(problem(422, 'DISCREPANCY_COMMENT_REQUIRED'), {
        status: 422,
        statusText: 'Refusé',
      });
      await settle();
      // … mais le serveur a recalculé le montant attendu entre-temps.
      http
        .expectOne(`${LIST_URL}/${PENDING.id}`)
        .flush(cashHandover({ expectedAmountXof: 2000, cashRideCount: 5 }));
      await settle();
      // Montants changés : les encaissements de la remise sont relus.
      http.expectOne((r) => r.url === `${LIST_URL}/${PENDING.id}/cash-payments`).flush(NO_PAYMENTS);
      await settle();

      expect(amountInput().value).toBe('1900');
      expect(field('cash-validate-expected')).toBe('2 000 FCFA');
      expect(field('cash-detail-expected')).toBe('2 000 FCFA');
      expect(field('cash-validate-gap')).toBe('Manque de 100 FCFA');
      expect(text(el('[data-fj-error-alert]'))).toContain(
        'un commentaire est obligatoire. Vérifiez le montant attendu',
      );
      expect(text(el('#cash-validate-comment-error'))).toContain(
        'Le serveur constate un écart avec le montant attendu',
      );
      expect(commentInput().getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement).toBe(commentInput());

      // Nouvelle clé pour la nouvelle saisie : le refus a été mémorisé par le serveur.
      await type(commentInput(), 'Manque constaté (démo)');
      await review();
      await confirm();
      const retry = expectValidate();
      expect(retry.request.body).toEqual({
        receivedAmountXof: 1900,
        comment: 'Manque constaté (démo)',
      });
      // Mêmes montants que la remise relue : les encaissements ne sont pas relus.
      retry.flush(validated({ expectedAmountXof: 2000, cashRideCount: 5 }));
      await settle();
    });

    it('coupure réseau : message clair, saisie gardée, renvoi avec la même clé', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      const first = expectValidate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();

      expect(text(el('[data-fj-error-alert]'))).toContain('Le serveur ne répond pas.');
      expect(field('cash-validate-confirm-received')).toBe('1 800 FCFA');

      await confirm();
      const second = expectValidate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      expect(second.request.body).toEqual(first.request.body);
      second.flush(validated());
      await settle();
      expect(field('cash-detail-status')).toBe('Validée');
    });

    it('erreur du serveur puis saisie modifiée : nouvelle clé', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      const first = expectValidate();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();
      expect(text(el('[data-fj-error-alert]'))).toContain('Le serveur a rencontré une erreur.');

      Array.from(root.querySelectorAll<HTMLButtonElement>('button'))
        .find((button) => text(button) === 'Modifier la saisie')
        ?.click();
      await settle();
      await type(commentInput(), 'Autre commentaire (démo)');
      await review();
      await confirm();

      const second = expectValidate();
      expect(second.request.headers.get('Idempotency-Key')).toMatch(UUID);
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
      second.flush(validated());
      await settle();
    });

    it('issue inconnue puis fermeture du volet : la liste est relue', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();
      expectValidate().error(new ProgressEvent('error'));
      await settle();

      el<HTMLButtonElement>('.drawer-head button')?.click();
      await settle();

      http
        .expectOne((r) => r.method === 'GET' && r.url === LIST_URL)
        .flush({ items: [OTHER], nextCursor: null });
      await settle();
      expect(listRows()).toEqual([OTHER.id]);
    });

    it('refus 403 : message de droits, plus de confirmation, saisie affichée', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Interdit' });
      await settle();

      expect(text(el('[data-fj-error-alert]'))).toContain('Votre compte n');
      expect(el('[data-testid="cash-validate-confirm-button"]')).toBeNull();
      expect(field('cash-validate-confirm-received')).toBe('1 800 FCFA');
      expect(listRows()).toEqual([PENDING.id, OTHER.id]);
    });

    it('remise introuvable (404) : message propre, plus de confirmation', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Introuvable',
      });
      await settle();

      expect(text(el('[data-fj-error-alert]'))).toContain(
        'Cette remise de caisse est introuvable : elle n’a pas été validée.'.replace('’', "'"),
      );
      expect(el('[data-testid="cash-validate-confirm-button"]')).toBeNull();
    });

    it('refus d’un champ (422) : revient à la saisie sur le champ refusé, sans recopier le message reçu', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(
        problem(422, 'VALIDATION_ERROR', {
          errors: [{ field: 'receivedAmountXof', message: '<i>message brut</i>' }],
        }),
        { status: 422, statusText: 'Refusé' },
      );
      await settle();

      expect(amountInput().getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement).toBe(amountInput());
      expect(text(el('#cash-validate-amount-error'))).toBe(
        'Le serveur a refusé ce montant. Vérifiez-le, puis réessayez.',
      );
      expect(root.textContent).not.toContain('message brut');
      expect(amountInput().value).toBe('1800');
    });

    it('session expirée : propose de se reconnecter', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expectValidate().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Non authentifié',
      });
      await settle();

      expect(
        Array.from(root.querySelectorAll('button')).some(
          (button) => text(button) === 'Se reconnecter',
        ),
      ).toBe(true);
    });
  });

  describe('annonces du volet (anomalie #128)', () => {
    function drawerStatus(): string {
      return text(el('[data-fj-drawer-status]'));
    }

    function validationAlert(): HTMLElement | null {
      return el('[data-testid="cash-validate"] [data-fj-error-alert]');
    }

    it('même libellé sur le bouton occupé et dans l’annonce d’attente', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();

      expect(field('cash-validate-confirm-button')).toBe('Enregistrement en cours…');
      expect(drawerStatus()).toBe(field('cash-validate-confirm-button'));
      expectValidate().flush(validated());
      await settle();
    });

    it('échec : le message de la validation prend le focus et porte seul l’annonce', async () => {
      await openDetail();
      await fillShortfall();
      await confirm();
      expectValidate().error(new ProgressEvent('error'));
      await settle();

      const alert = validationAlert();
      expect(text(alert)).toContain('Le serveur ne répond pas.');
      expect(document.activeElement).toBe(alert);
      expect(alert?.getAttribute('role')).toBe('group');
      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(drawerStatus()).toBe('');
    });

    it('encaissements en échec : le focus va au message de la validation, pas à celui des encaissements', async () => {
      await openDetail({ paymentsFail: true });
      // L'échec des encaissements s'est annoncé de lui-même, une fois.
      const paymentsAlert = el('[data-testid="cash-payments-error"] [data-fj-error-alert]');
      expect(paymentsAlert?.getAttribute('role')).toBe('alert');

      await fillShortfall();
      await confirm();
      expectValidate().error(new ProgressEvent('error'));
      await settle();

      const alert = validationAlert();
      expect(text(alert)).toContain('Le serveur ne répond pas.');
      expect(document.activeElement).toBe(alert);
      expect(document.activeElement).not.toBe(paymentsAlert);
      expect(alert?.getAttribute('role')).toBe('group');
      // Seul le message des encaissements, déjà annoncé, reste une zone d'alerte.
      expect(Array.from(root.querySelectorAll('[role="alert"]'))).toEqual([paymentsAlert]);
      expect(drawerStatus()).toBe('');
    });

    it('encaissements en échec puis validation réussie : le focus reste sur le message de succès', async () => {
      await openDetail({ paymentsFail: true });
      const paymentsAlert = el('[data-testid="cash-payments-error"] [data-fj-error-alert]');
      await fillShortfall();
      await confirm();
      expectValidate().flush(validated());
      await settle();

      expect(document.activeElement).toBe(el('[data-testid="cash-validate-success"]'));
      expect(document.activeElement).not.toBe(paymentsAlert);
    });
  });
});
