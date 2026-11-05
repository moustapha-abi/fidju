import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import { isRevoked, Tablet, Uuid, Vehicle } from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';

const STALE_CODES = [
  'TABLET_ALREADY_ASSOCIATED',
  'TABLET_NOT_ASSOCIATED',
  'TABLET_REVOKED_NOT_ASSIGNABLE',
  'RESOURCE_NOT_FOUND',
];

/**
 * Association (`assignTabletToVehicle`) ou dissociation (`unassignTabletFromVehicle`) d'une
 * tablette. Une tablette associée se dissocie d'abord : le contrat refuse de l'associer à un
 * autre véhicule (`409 TABLET_ALREADY_ASSOCIATED`). Un véhicule porte au plus une tablette
 * (`Vehicle.tabletId`) : les véhicules déjà équipés ne sont pas proposés.
 *
 * Tablette révoquée (`revokedAt`, ADR 0041 point 4) : l'association n'est plus proposée, la
 * dissociation reste possible. Si le cœur refuse une association par
 * `409 TABLET_REVOKED_NOT_ASSIGNABLE` (révocation faite entre-temps), le choix du véhicule est
 * retiré aussitôt, le message le dit, et les listes sont relues.
 */
@Component({
  selector: 'fj-tablet-association',
  imports: [FormsModule, TranslatePipe, ErrorAlert, BusyButton],
  templateUrl: './tablet-association.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TabletAssociation {
  readonly tablet = input.required<Tablet>();
  readonly vehicles = input.required<readonly Vehicle[]>();
  readonly done = output<Tablet>();
  readonly cancelled = output<void>();
  /** Refus dû à un état périmé (tablette associée ou dissociée entre-temps) : à recharger. */
  readonly stale = output<void>();
  /**
   * Enregistrement en cours : le parent garde le volet ouvert (`busy`), car la réponse doit
   * encore recharger la liste, et une nouvelle demande identique partirait avec une autre clé.
   */
  readonly busy = output<boolean>();

  private readonly api = inject(FleetApi);
  private readonly key = new IdempotencyKey();

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly selected = signal<Uuid | ''>('');
  protected readonly submitted = signal(false);
  /** Refus `409 TABLET_REVOKED_NOT_ASSIGNABLE` reçu : la tablette est révoquée. */
  private readonly refusedAsRevoked = signal(false);

  /**
   * L'association n'est plus proposée : tablette révoquée d'après la liste, ou d'après le refus du
   * cœur avant même la relecture (le message d'erreur reste ainsi au même endroit).
   */
  protected readonly revoked = computed(() => isRevoked(this.tablet()) || this.refusedAsRevoked());

  protected readonly currentVehicle = computed(() => {
    const vehicleId = this.tablet().vehicleId;
    return vehicleId ? (this.vehicles().find((vehicle) => vehicle.id === vehicleId) ?? null) : null;
  });

  protected readonly choices = computed(() =>
    this.vehicles().map((vehicle) => ({ vehicle, equipped: !!vehicle.tabletId })),
  );

  protected readonly hasFreeVehicle = computed(() =>
    this.choices().some((choice) => !choice.equipped),
  );

  protected assign(): void {
    if (this.saving() || this.revoked()) {
      return;
    }
    this.submitted.set(true);
    const vehicleId = this.selected();
    if (!vehicleId) {
      return;
    }
    const tablet = this.tablet();
    this.run(
      this.api.assignTablet(tablet.id, vehicleId, this.key.for({ tabletId: tablet.id, vehicleId })),
    );
  }

  protected unassign(): void {
    if (this.saving()) {
      return;
    }
    const tablet = this.tablet();
    this.run(
      this.api.unassignTablet(tablet.id, this.key.for({ tabletId: tablet.id, unassign: true })),
    );
  }

  private run(request: ReturnType<FleetApi['assignTablet']>): void {
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    request.subscribe({
      next: (tablet) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.done.emit(tablet);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        if (error.code === 'TABLET_REVOKED_NOT_ASSIGNABLE') {
          this.refusedAsRevoked.set(true);
        }
        this.error.set(error);
        if (STALE_CODES.includes(error.code ?? '')) {
          this.stale.emit();
        }
      },
    });
  }
}
